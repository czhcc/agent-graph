package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow.Node;
import com.czhcc.agentgraph.common.Workflow.Type;
import com.czhcc.agentgraph.app.Variables.Problem;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.expression.spel.SpelNode;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.SimpleEvaluationContext;

import java.net.URI;
import java.net.URLEncoder;
import java.util.concurrent.*;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import java.util.stream.Collectors;
import static com.czhcc.agentgraph.app.Variables.JSON;
import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static java.nio.charset.StandardCharsets.UTF_8;

final class NodeActions {
    private static final Set<String> OPTIONS = Set.of("input","operator","limit","until","separator",
            "mode","url","method","workflowId","revision","bearer");

    static void validate(Node n) {
        require(n.type()==Type.HTTP || n.option("bearer").isEmpty(),"仅 HTTP 节点支持环境凭证");
        require(n.config().entrySet().stream().allMatch(e -> OPTIONS.contains(e.getKey()) &&
                e.getValue()!=null && e.getValue().length()<=4000), "节点配置无效：" + n.label());
        require(n.text().length() <= (n.type()==Type.KNOWLEDGE || n.type()==Type.DOCUMENT ? 64000 : 4000),
                "节点参数过长：" + n.label());
        switch (n.type()) {
            case CODE -> expression(n.text());
            case HTTP -> {
                require(Set.of("GET","POST").contains(n.option("method")), "请选择 GET 或 POST");
                address(n);
                if (!n.text().isBlank()) {
                    var body = parse(Variables.REF.matcher(n.text()).replaceAll("sample"));
                    require("POST".equals(n.option("method")) || body instanceof Map,"GET 查询参数应为 JSON 对象");
                }
            }
            case KNOWLEDGE -> {
                require(!n.text().isBlank(), "请填写知识库内容");
                limit(n,3);
            }
            case LOOP, ITERATE -> {
                limit(n, n.type()==Type.LOOP ? 3 : 50);
                require(!n.text().isBlank() || !n.option("workflowId").isEmpty(),"请配置循环体模板或子工作流");
            }
            case CONDITION -> require(Set.of("","contains","equals","gt","lt","starts").contains(n.option("operator")),
                    "条件运算符无效");
            case AGGREGATE -> require(Set.of("","first","join").contains(n.option("mode")), "请选择聚合方式");
            case LIST -> require(Set.of("","unique","sort","count","join","first","last","reverse").contains(n.option("mode")),
                    "请选择列表操作");
            case EXTRACT -> require(fields(n).stream().allMatch(f -> f.matches("[\\p{L}_][\\p{L}\\d_-]{0,47}"))
                    && !fields(n).isEmpty(), "请用逗号分隔要提取的字段名");
            case CLASSIFY -> require(fields(n).size()==2 && n.text().split("[,，\\n]").length==2,"请设置两个不同的意图，按是、否顺序排列");
            case MCP -> require(parse(Variables.REF.matcher(n.text()).replaceAll("sample")) instanceof Map,
                    "请填写 JSON 对象，变量放在双引号内");
            default -> { }
        }
        if (n.type()==Type.SUBFLOW || !n.option("workflowId").isEmpty()) {
            require(Set.of(Type.SUBFLOW,Type.LOOP,Type.ITERATE).contains(n.type())
                    && n.option("workflowId").matches("[0-9a-fA-F-]{36}")
                    && n.option("revision").matches("[1-9][0-9]{0,8}"),"请选择一个已保存的工作流版本");
        }
    }

    static int limit(Node n,int fallback) {
        var raw = n.option("limit");
        if (raw.isEmpty()) return fallback;
        require(raw.matches("[1-9][0-9]?") && Integer.parseInt(raw)<=50,"次数须为 1 到 50");
        return Integer.parseInt(raw);
    }

    static List<String> fields(Node n) {
        return Arrays.stream(n.text().split("[,，\\n]")).map(String::strip).filter(s -> !s.isEmpty()).distinct().toList();
    }

    static Object parse(String value) {
        try { return JSON.readValue(value,Object.class); }
        catch (RuntimeException ex) { throw new IllegalArgumentException("需要合法的 JSON 数据"); }
    }

    static String text(Object v) { return v instanceof String s ? s : JSON.writeValueAsString(v); }

    static List<String> items(String input) {
        if (input.stripLeading().startsWith("[")) {
            if (parse(input) instanceof List<?> list) return list.stream().map(NodeActions::text).toList();
            throw new Problem("需要 JSON 数组或多行文本");
        }
        return input.lines().filter(s -> !s.isBlank()).toList();
    }

    static String list(Node n, String input) {
        var values = items(input);
        return switch(n.option("mode")) {
            case "count" -> String.valueOf(values.size());
            case "join" -> String.join(separator(n), values);
            case "first" -> values.isEmpty() ? "" : values.getFirst();
            case "last" -> values.isEmpty() ? "" : values.getLast();
            case "sort" -> text(values.stream().sorted().toList());
            case "reverse" -> text(values.reversed());
            default -> text(values.stream().distinct().toList());
        };
    }

    static String separator(Node n) {
        var s = n.option("separator");
        return s.isEmpty() ? "\n" : s.replace("\\n","\n");
    }

    static boolean matches(Node n, String input, String match) {
        return switch(n.option("operator")) {
            case "equals" -> input.equals(match);
            case "starts" -> input.startsWith(match);
            case "gt" -> Double.parseDouble(input)>Double.parseDouble(match);
            case "lt" -> Double.parseDouble(input)<Double.parseDouble(match);
            default -> input.contains(match);
        };
    }

    // In-workflow corpus, one passage per line. Match whole words and adjacent Chinese characters.
    static String retrieve(Node n, String input) {
        var query = tokens(input);
        record Hit(String passage, long score) {}
        return n.text().lines().filter(s -> !s.isBlank())
                .map(s -> new Hit(s,tokens(s).stream().filter(query::contains).count()))
                .filter(h -> h.score>0).sorted(Comparator.comparingLong(Hit::score).reversed())
                .limit(limit(n,3)).map(Hit::passage).collect(Collectors.joining("\n"));
    }

    private static Set<String> tokens(String text) {
        var result = new HashSet<String>();
        for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\d]+")) {
            if (word.isEmpty()) continue;
            result.add(word);
            for (int i=0;i+1<word.length();i++) {
                if (Character.isIdeographic(word.charAt(i)) || Character.isIdeographic(word.charAt(i+1)))
                    result.add(word.substring(i,i+2));
            }
        }
        return result;
    }

    static String document(String input) {
        var s = input.strip().replace("\r\n","\n");
        if (s.startsWith("{") || s.startsWith("[")) return text(parse(s));
        if (s.startsWith("<")) s = s.replaceAll("(?s)<[^>]{1,512}>"," ").replace("&nbsp;"," ");
        return s.replaceAll("(?m)^#{1,6} +","").replace("**","").strip();
    }

    static String classify(AgentNode agent, AgentNode.Selection selected, Node n, String input) {
        var labels = fields(n);
        if (agent.mode().equals("demo") && n.modelId()==null)
            return labels.get(input.contains(labels.getFirst()) ? 0 : 1);
        String result = agent.complete(selected.model().model(),"请从以下两个意图中选择一项，仅返回意图名称：" + n.text(),input).strip();
        if (!labels.contains(result)) throw new Problem("模型没有返回指定意图");
        return result;
    }

    static String extract(AgentNode agent, AgentNode.Selection selected, Node n, String input) {
        String response = agent.mode().equals("demo") && n.modelId()==null ? input :
                agent.complete(selected.model().model(),"仅输出 JSON 对象，字段为 " + n.text() + "，缺失值写 null。",input);
        if (!(parse(response.strip().replaceFirst("^```(?:json)?","")
                .replaceFirst("```$","")) instanceof Map<?,?> map))
            throw new Problem("参数提取需要 JSON 对象");
        var result = new LinkedHashMap<String,Object>();
        for (String name : fields(n)) result.put(name,map.get(name));
        return text(result);
    }

    static String mcp(McpCatalog.Grant grant, String args, List<McpTools.Call> log, RuntimeTrace trace) {
        var params = JSON.readValue(args, new tools.jackson.core.type.TypeReference<Map<String,Object>>(){});
        var name = grant.tool().name();
        long start = System.nanoTime();
        String status = "FAILED";
        var call = trace.start("MCP", grant.access().server().name()+" / "+name, RuntimeTrace.preview(params, grant));
        String preview = "调用失败，请检查服务状态、参数或认证配置";
        try (var client = McpConnection.open(grant.access())) {
            var result = client.callTool(new McpSchema.CallToolRequest(name,params));
            preview = RuntimeTrace.result(result, grant);
            if (Boolean.TRUE.equals(result.isError())) throw new Problem("MCP 工具返回错误");
            String output = result.structuredContent()!=null ? text(result.structuredContent()) :
                    result.content().stream().filter(McpSchema.TextContent.class::isInstance)
                            .map(c -> ((McpSchema.TextContent)c).text()).collect(Collectors.joining("\n"));
            status = "SUCCEEDED";
            return output;
        } finally {
            call.end("SUCCEEDED".equals(status), preview);
            log.add(new McpTools.Call(grant.access().server().name(),name,status,Duration.ofNanos(System.nanoTime()-start).toMillis()));
        }
    }

    static URI address(Node n) {
        URI uri;
        try { uri = URI.create(n.option("url")); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("HTTP 地址无效"); }
        require(uri.getHost()!=null && uri.getUserInfo()==null && uri.getFragment()==null
                && Set.of("http","https").contains(uri.getScheme()),"请使用固定的 HTTP(S) 地址，不能包含账号或锚点");
        return uri;
    }

    static String http(Node n,String body,String origins,EnvironmentCatalog environment) {
        var uri = address(n);
        String origin = uri.getScheme()+"://"+uri.getRawAuthority();
        if (Arrays.stream(origins.split(",")).map(String::strip).noneMatch(origin::equalsIgnoreCase))
            throw new Problem("HTTP 目标未列入 AGENT_GRAPH_HTTP_ORIGINS");
        if ("GET".equals(n.option("method")) && !body.isBlank()) {
            if (!(parse(body) instanceof Map<?,?> query)) throw new Problem("GET 查询参数需为 JSON 对象");
            String params = query.entrySet().stream().map(e -> URLEncoder.encode(e.getKey().toString(),UTF_8)
                    + "=" + URLEncoder.encode(text(e.getValue()),UTF_8)).collect(Collectors.joining("&"));
            if (!params.isEmpty()) uri=URI.create(uri.toASCIIString()+(uri.getRawQuery()==null ? "?" : "&")+params);
        }
        var builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(12));
        String bearer=n.option("bearer").isEmpty() ? null : environment.bearer(n.option("bearer"));
        if (bearer!=null) builder.header("Authorization","Bearer "+bearer);
        if ("POST".equals(n.option("method"))) builder.header("Content-Type","application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        try (var client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4))
                .followRedirects(HttpClient.Redirect.NEVER).build()) {
            var response = client.send(builder.build(),HttpResponse.BodyHandlers.ofInputStream());
            try (var stream = response.body()) {
                if (response.statusCode()/100!=2) throw new Problem("HTTP 请求未成功，状态码 " + response.statusCode());
                // ofInputStream completes at headers. Also bound the wait for the body.
                var read = new FutureTask<>(() -> stream.readNBytes(64001));
                Thread.startVirtualThread(read);
                var bytes = read.get(12,TimeUnit.SECONDS);
                if (bytes.length>64000) throw new Problem("HTTP 响应超过 64 KB");
                var result=new String(bytes,UTF_8);
                return bearer==null ? result : result.replace(bearer,"[已隐藏]");
            }
        } catch (java.io.IOException | InterruptedException | TimeoutException | ExecutionException ex) {
            throw new Problem("HTTP 连接失败或超时");
        }
    }

    // Accept expressions only. No property access, calls, assignments, constructors or type resolution.
    private static final Set<String> SAFE = Set.of("VariableReference","IntLiteral","StringLiteral","RealLiteral",
            "BooleanLiteral","LongLiteral","NullLiteral","OpPlus","OpMinus","OpDivide","OpModulus","OpMultiply",
            "OpGT","OpLT","OpEQ","OpNE","OpGE","OpLE","OpAnd","OpOr","OperatorNot","Ternary","Elvis");

    static org.springframework.expression.Expression expression(String source) {
        require(!source.isBlank() && source.length()<=256, "代码表达式长度须为 1 到 256");
        try {
            var expr = new SpelExpressionParser().parseRaw(source);
            check(expr.getAST());
            return expr;
        } catch (RuntimeException ex) { throw new IllegalArgumentException("仅支持受限表达式，请检查语法和变量"); }
    }

    private static void check(SpelNode node) {
        String kind = node.getClass().getSimpleName();
        require(SAFE.contains(kind),"不支持此操作");
        if (kind.equals("VariableReference")) require(Set.of("#input","#number","#length").contains(node.toStringAST()),"变量无效");
        if (kind.equals("OpMultiply")) for (int i=0;i<2;i++) {
            var operand = node.getChild(i);
            require(Set.of("IntLiteral","RealLiteral","LongLiteral").contains(operand.getClass().getSimpleName())
                    || Set.of("#number","#length").contains(operand.toStringAST()),"仅支持数字乘法");
        }
        for (int i=0;i<node.getChildCount();i++) check(node.getChild(i));
    }

    static String code(String source,String input) {
        var context = SimpleEvaluationContext.forReadOnlyDataBinding().build();
        context.setVariable("input", input);
        context.setVariable("length", input.length());
        if (source.contains("#number")) context.setVariable("number",Double.parseDouble(input));
        return text(expression(source).getValue(context));
    }
}
