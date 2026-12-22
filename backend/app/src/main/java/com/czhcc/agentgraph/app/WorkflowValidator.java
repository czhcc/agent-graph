package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import java.util.*;
import java.util.regex.Pattern;
import static com.czhcc.agentgraph.common.Workflow.*;

final class WorkflowValidator {
    private static final Pattern ID = Pattern.compile("[a-zA-Z][a-zA-Z0-9_-]{0,47}");

    record Fork(List<Node> left, List<Node> right, String join) {}
    record Plan(String start, String end, Map<String, Map<String, String>> routes, Map<String,Fork> forks,
                Set<String> arms,Map<String,Variable> definitions,Set<String> environment) {}

    static boolean split(Type type) {
        return switch (type) {
            case CONDITION, CLASSIFY, APPROVAL, PARALLEL -> true;
            default -> false;
        };
    }

    static Plan check(Workflow flow) {
        require(flow != null && flow.version() == 1, "仅支持版本 1 的工作流");
        require(present(flow.name(), 80), "工作流名称须为 1 至 80 个字符");
        require(flow.nodes() != null && flow.nodes().size() >= 2 && flow.nodes().size() <= 32,
                "工作流须包含 2 至 32 个节点");
        require(flow.edges() != null && flow.edges().size() <= 64, "连线缺失或过多");

        var nodes = new LinkedHashMap<String, Node>();
        var routes = new HashMap<String, Map<String, String>>();
        var names = new HashMap<String,String>();
        var definitions=VariableTypes.definitions(flow.variables());
        var environment=new TreeSet<String>();
        var reads=new HashMap<String,Set<String>>();
        String start = null;
        String end = null;
        for (Node n : flow.nodes()) {
            require(n != null && n.id() != null && ID.matcher(n.id()).matches(), "节点 ID 格式错误");
            require(nodes.putIfAbsent(n.id(), n) == null, "节点 ID 重复：" + n.id());
            require(n.type() != null && present(n.label(), 48), "节点类型或名称无效：" + n.id());
            if (n.agentId() != null) {
                require(n.type() == Type.AGENT, "仅智能体节点可以引用智能体");
                require(n.modelId() == null && n.mcpTools().isEmpty() && n.skillIds().isEmpty()
                        && (n.value() == null || n.value().isEmpty()), "引用智能体时不能叠加节点独立配置：" + n.label());
            } else if (n.type() == Type.AGENT) {
                checkAccess(n.skillIds(), n.mcpTools(), n.label());
            } else if (n.type()==Type.MCP) {
                checkAccess(n.skillIds(), n.mcpTools(), n.label());
                require(n.modelId()==null && n.skillIds().isEmpty() && n.mcpTools().size()==1, "请指定一个 MCP 工具");
            } else if (Set.of(Type.LLM,Type.CLASSIFY,Type.EXTRACT).contains(n.type())) {
                require(n.skillIds().isEmpty() && n.mcpTools().isEmpty(), "模型节点不能绑定工具或 Skill");
            } else {
                require(n.modelId() == null && n.mcpTools().isEmpty() && n.skillIds().isEmpty(),
                        "该类型不能绑定模型、MCP 工具或 Skill");
            }
            require(Math.abs(n.x()) <= 100000 && Math.abs(n.y()) <= 100000, "节点坐标无效");
            routes.put(n.id(), new LinkedHashMap<>());
            NodeActions.validate(n);
            require(n.assignments().isEmpty() || n.type()==Type.ASSIGN,"只有变量赋值节点可以设置赋值操作");
            if (!n.assignments().isEmpty()) {
                require(n.text().isEmpty() && n.assignments().size()<=16,"每节点最多 16 个赋值操作，不能混用旧版变量名");
                for (var rule:n.assignments()) VariableTypes.checkAssignment(rule,definitions);
            } else if (n.type()==Type.ASSIGN) {
                require(ID.matcher(n.text()).matches() && !Set.of("input","output","branch").contains(n.text())
                        && !definitions.containsKey("vars."+n.text())
                        && names.putIfAbsent(n.text(),n.id())==null, "变量名无效、保留或重复：" + n.label());
            }
            switch (n.type()) {
                case START -> {
                    require(start == null, "只能有一个开始节点");
                    start = n.id();
                }
                case END -> {
                    require(end == null, "只能有一个结束节点");
                    end = n.id();
                }
                case AGENT, CONDITION, TEMPLATE, CLASSIFY, EXTRACT, LLM, INPUT, APPROVAL, OUTPUT, CODE, AGGREGATE, MCP ->
                    require(n.agentId()!=null || present(n.value(),4000), "请设置节点参数：" + n.label());
                default -> { }
            }
        }
        require(start != null && end != null, "需要一个开始节点和一个结束节点");
        for (Edge e : flow.edges()) {
            require(e != null && nodes.containsKey(e.source()) && nodes.containsKey(e.target()),
                    "连线引用了不存在的节点");
            require(!e.target().equals(start) && !e.source().equals(end), "开始不能有入边，结束不能有出边");
            var node = nodes.get(e.source());
            var branch = Objects.requireNonNullElse(e.branch(), "");
            require(split(node.type()) ? Set.of("yes", "no").contains(branch) : branch.isEmpty(),
                    "连线分支无效：" + node.label());
            require(routes.get(e.source()).putIfAbsent(branch, e.target()) == null,
                    "每个输出端口只能接一条线：" + node.label());
        }
        for (Node n : nodes.values()) {
            int expected = switch (n.type()) {
                case END -> 0;
                case CONDITION, APPROVAL, CLASSIFY, PARALLEL -> 2;
                default -> 1;
            };
            require(routes.get(n.id()).size() == expected, "请连接所有输出端口：" + n.label());
        }
        var visited = new LinkedHashSet<String>();
        visit(start, routes, new HashSet<>(), visited);
        for (Node n : nodes.values()) {
            require(visited.contains(n.id()), "无法从开始到达：" + n.label());
        }
        var parents = new HashMap<String,List<String>>();
        for (var e : flow.edges()) parents.computeIfAbsent(e.target(), key -> new ArrayList<>()).add(e.source());
        var forks = new HashMap<String,Fork>();
        var arms = new HashSet<String>();
        var joins = new HashSet<String>();
        for (var n : nodes.values()) {
            if (n.type()!=Type.PARALLEL) continue;
            var left = new ArrayList<Node>();
            var right = new ArrayList<Node>();
            String join = null;
            for (String port : List.of("yes","no")) {
                var next = nodes.get(routes.get(n.id()).get(port));
                var arm = port.equals("yes") ? left : right;
                while (next.type()!=Type.JOIN) {
                    require(parents.get(next.id()).size()==1 && !split(next.type())
                            && next.type()!=Type.INPUT && next.type()!=Type.END && arms.add(next.id()),
                            "并行分支须为独立直线路径，并连接同一汇聚节点：" + next.label());
                    arm.add(next);
                    next = nodes.get(routes.get(next.id()).get(""));
                }
                require(!arm.isEmpty() && (join==null || join.equals(next.id())), "两条并行路径各需至少一个节点并连接同一汇聚");
                join = next.id();
            }
            require(joins.add(join) && parents.get(join).size()==2, "汇聚只能接收一组并行分支");
            forks.put(n.id(),new Fork(left,right,join));
        }
        var upstream = new HashMap<String,Set<String>>();
        var guaranteed = new HashMap<String,Set<String>>();
        for (String id : new ArrayList<>(visited).reversed()) {
            var n = nodes.get(id);
            require(n.type()!=Type.JOIN || joins.contains(id), "汇聚必须与并行配对：" + n.label());
            var any = new HashSet<String>();
            var all = new HashSet<String>();
            for (String parent : parents.getOrDefault(id,List.of())) {
                if (any.isEmpty() || n.type()==Type.JOIN) all.addAll(guaranteed.get(parent));
                else all.retainAll(guaranteed.get(parent));
                any.addAll(upstream.get(parent));
            }
            var refs=new HashSet<String>();
            Variables.check(n,any,all,names,definitions,environment,refs);
            reads.put(id,refs);
            any.add(id);
            all.add(id);
            upstream.put(id,any);
            guaranteed.put(id,all);
        }
        for (Fork fork:forks.values()) {
            checkIsolation(fork.left(),fork.right(),reads);
            checkIsolation(fork.right(),fork.left(),reads);
        }
        return new Plan(start, end, routes, forks, arms,definitions,environment);
    }

    private static void checkIsolation(List<Node> writers,List<Node> others,Map<String,Set<String>> reads) {
        var accessed=new HashSet<String>();
        for (var node:others) {
            accessed.addAll(reads.get(node.id()));
            for (var rule:node.assignments()) accessed.add(rule.target());
        }
        for (var node:writers) for (var rule:node.assignments()) {
            require(!accessed.contains(rule.target()),"并行分支不能同时读写或修改 "+rule.target()+"，请在汇聚后赋值");
        }
    }

    static void checkAccess(List<UUID> skillIds, List<ToolRef> tools, String label) {
        require(skillIds.size() <= 32 && skillIds.stream().noneMatch(Objects::isNull)
                && new HashSet<>(skillIds).size() == skillIds.size(), "每个智能体最多选择 32 个不同的 Skill");
        require(tools.size() <= 128, "单个智能体最多可选择 128 个工具");
        var unique = new HashSet<ToolRef>();
        for (var tool : tools) {
            require(tool != null && tool.serverId() != null && present(tool.name(), 256) && unique.add(tool),
                    "MCP 工具引用无效或重复：" + label);
        }
    }

    private static void visit(String id, Map<String, Map<String, String>> routes,
                              Set<String> active, Set<String> visited) {
        if (visited.contains(id)) return;
        require(active.add(id), "当前版本不支持环路：" + id);
        for (String child : routes.get(id).values()) visit(child, routes, active, visited);
        active.remove(id);
        visited.add(id);
    }

    private static boolean present(String value, int limit) {
        return value != null && !value.isBlank() && value.length() <= limit;
    }

    static void require(boolean valid, String message) {
        if (!valid) throw new IllegalArgumentException(message);
    }
}
