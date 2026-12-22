package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow.Node;
import tools.jackson.databind.json.JsonMapper;
import java.util.*;
import java.util.function.Function;
import java.util.regex.Pattern;
import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static com.czhcc.agentgraph.common.Workflow.Type.*;

/** One scope per invocation. Only completed steps publish variables. No recursive evaluation. */
final class Variables {
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final Pattern REF = Pattern.compile("\\{\\{\\s*([^{}]*?)\\s*}}");
    // Match exact keys only. Old workflows may have an ordinary node named "sys".
    private static final Map<String,Function<RunContext,String>> SYSTEM = Map.of(
            "sys.query", RunContext::query,
            "sys.user_id", RunContext::userId,
            "sys.conversation_id", c -> Objects.toString(c.conversationId(), ""),
            "sys.workflow_id", c -> Objects.toString(c.workflowId(), ""),
            "sys.run_id", RunContext::runId,
            "sys.turn_number", c -> Integer.toString(c.turnNumber()));
    private final RunContext context;
    private final Map<String,String> values = new java.util.concurrent.ConcurrentHashMap<>();

    Variables(RunContext context) {
        this.context = context;
    }

    static final class Problem extends RuntimeException {
        Problem(String message) { super(message); }
    }

    static void check(Node node, Set<String> ancestors, Set<String> guaranteed, Map<String,String> names) {
        var texts = new ArrayList<>(List.of(node.option("input"), node.option("until")));
        switch (node.type()) {
            case CODE, KNOWLEDGE, DOCUMENT, ASSIGN, LIST, EXTRACT, CLASSIFY, SUBFLOW, START -> { }
            default -> texts.add(node.text());
        }
        for (int i = 0; i < texts.size(); i++) {
            var text = texts.get(i);
            var matcher = REF.matcher(text);
            while (matcher.find()) {
                String key = matcher.group(1);
                if (key.equals("input")) continue;
                if (Set.of("item","index","previous").contains(key) && (node.type()==ITERATE || node.type()==LOOP)
                        && i > 0) continue;
                String reference = key.replaceFirst("\\?$","");
                if (SYSTEM.containsKey(reference)) continue;
                var path = reference.split("\\.", -1);
                String error = node.label() + " 的变量 " + matcher.group() + " 无效";
                require(path.length >= 2 && path.length <= 18 && Arrays.stream(path).noneMatch(String::isBlank), error);
                boolean named = path[0].equals("vars") && names.containsKey(path[1]);
                var source = named ? names.get(path[1]) : path[0];
                require(named || Set.of("input","output","branch").contains(path[1]), error);
                require(ancestors.contains(source), error + "，请连接上游节点");
                require(guaranteed.contains(source) || key.endsWith("?"),
                        error + "，分支可能未执行，请在变量末尾加 ? 允许空值");
            }
        }
    }

    void publish(Node node, GraphEngine.Step step) {
        values.put(node.id()+".input",step.input());
        values.put(node.id()+".output",step.output());
        values.put(node.id()+".branch",step.branch());
        if (node.type()==ASSIGN) values.put("vars."+node.text(),step.output());
    }

    String render(String template, String input) {
        return render(template, input, Map.of(), false);
    }

    String render(String template, String input, Map<String,String> locals, boolean escapeJson) {
        var matcher = REF.matcher(template);
        var result = new StringBuilder();
        int last = 0;
        while (matcher.find()) {
            String key = matcher.group(1);
            var value = switch (key) {
                case "input" -> input;
                case "index","item","previous" -> locals.get(key);
                default -> lookup(key.replaceFirst("\\?$",""));
            };
            if (value == null && !key.endsWith("?")) throw new Problem("未找到变量 " + key);
            if (value == null) value = "";
            if (escapeJson) {
                var quoted = JSON.writeValueAsString(value);
                value = quoted.substring(1,quoted.length()-1);
            }
            result.append(template,last,matcher.start()).append(value);
            limit(result.length());
            last = matcher.end();
        }
        result.append(template,last,template.length());
        limit(result.length());
        return result.toString();
    }

    static void limit(int length) {
        if (length > 16000) throw new Problem("输入或输出超过 16000 个字符");
    }

    private String lookup(String key) {
        var system = SYSTEM.get(key);
        if (system != null) return system.apply(context);
        var path = key.split("\\.");
        var value = values.get(path[0]+"."+path[1]);
        if (value == null || path.length==2) return value;
        try {
            var current = JSON.readTree(value);
            for (int i=2; i<path.length; i++) {
                current = current.isArray() ? current.get(Integer.parseInt(path[i])) : current.get(path[i]);
                if (current == null || current.isNull()) return null;
            }
            return current.isString() ? current.asString() : current.toString();
        } catch (RuntimeException ex) { return null; }
    }
}
