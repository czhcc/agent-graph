package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow.Node;
import com.czhcc.agentgraph.common.Workflow.Variable;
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
    private final Map<String,Variable> definitions;
    private final Set<String> cleared = java.util.concurrent.ConcurrentHashMap.newKeySet();
    record Change(String key, String type, String operation, String before, String after) {}
    private final Map<String,String> values = new java.util.concurrent.ConcurrentHashMap<>();

    Variables(RunContext context) {
        this(context,Map.of());
    }

    Variables(RunContext context,Map<String,Variable> definitions) {
        this.context = context;
        this.definitions = definitions;
    }

    List<Change> initial(String prefix, List<EnvironmentCatalog.View> environment) {
        var changes=new ArrayList<Change>();
        for (var v:definitions.values()) {
            var initial=VariableTypes.normalize(v.type(),v.defaultValue());
            var value=context.conversation().getOrDefault(prefix+v.key(),initial);
            changes.add(new Change(v.key(),v.type(),"INIT",null,value));
        }
        for (var entry:environment) {
            changes.add(new Change("env."+entry.name(),entry.type(),"INIT",null,
                    entry.sensitive() ? "••••••" : entry.value()));
        }
        return changes;
    }

    // Evaluate sequentially on a copy. Only successful nodes publish writes to the live scope.
    List<Change> assign(Node node,String input) {
        if (node.assignments().isEmpty()) return List.of(new Change("vars."+node.text(),"String","SET",null,input));
        var local=new Variables(context,definitions);
        local.values.putAll(values);
        local.cleared.addAll(cleared);
        var changes=new ArrayList<Change>();
        for (var rule:node.assignments()) {
            var target=definitions.get(rule.target());
            String operand=switch(rule.operation()) {
                case "CLEAR","RESET" -> "";
                default -> local.render(rule.value(),input);
            };
            var before=local.values.get(rule.target());
            var after=VariableTypes.apply(target,rule.operation(),before,operand);
            var change=new Change(rule.target(),target.type(),rule.operation(),before,after);
            changes.add(change);
            local.write(change);
        }
        return changes;
    }

    private void write(Change change) {
        if (change.after()==null) {
            values.remove(change.key());
            cleared.add(change.key());
        } else {
            cleared.remove(change.key());
            values.put(change.key(),change.after());
        }
    }

    static final class Problem extends RuntimeException {
        Problem(String message) { super(message); }
    }

    static void check(Node node, Set<String> ancestors, Set<String> guaranteed, Map<String,String> names,
                      Map<String,Variable> definitions,Set<String> environment,Set<String> reads) {
        var texts = new ArrayList<>(List.of(node.option("input"), node.option("until")));
        for (var rule:node.assignments()) texts.add(rule.value());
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
                var root=path[0]+"."+path[1];
                if (definitions.containsKey(root)) {
                    reads.add(root);
                    continue;
                }
                if (path[0].equals("env") && !Set.of("input","output","branch").contains(path[1])) {
                    VariableTypes.checkName(path[1]);
                    environment.add(path[1]);
                    continue;
                }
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
        if (step.changes()!=null) step.changes().forEach(this::write);
        if (node.type()==ASSIGN && node.assignments().isEmpty()) values.put("vars."+node.text(),step.output());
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
        String root=path[0]+"."+path[1];
        if (path.length==2 && cleared.contains(root)) return "";
        var value = values.get(root);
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
