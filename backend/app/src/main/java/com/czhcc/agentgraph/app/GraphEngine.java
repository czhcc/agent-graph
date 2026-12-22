package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import com.czhcc.agentgraph.common.Workflow.*;
import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import org.springframework.beans.factory.annotation.*;
import org.springframework.stereotype.Service;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static com.czhcc.agentgraph.app.NodeActions.*;

@Service
final class GraphEngine {
    record Step(String id, String label, Type type, String input, String output,
                String branch, long elapsedMs, String status, String model, List<McpTools.Call> toolCalls,
                List<SkillSession.Load> skillLoads, String agent, List<RuntimeTrace.Event> events,
                List<Variables.Change> changes) {
        Step(String id,String label,Type type,String input,String output,String branch,long elapsedMs,String status,
             String model,List<McpTools.Call> calls,List<SkillSession.Load> loads,String agent,List<RuntimeTrace.Event> events) {
            this(id,label,type,input,output,branch,elapsedMs,status,model,calls,loads,agent,events,List.of());
        }
    }

    interface Observer extends Consumer<Step> {
        default boolean streaming() { return false; }
        default void live(Step step) {}
    }

    record Result(String runId, String mode, String output, List<Step> steps, long elapsedMs) {
        boolean waiting() { return steps.getLast().status().equals("WAITING"); }
    }
    record Resume(List<Step> trace, String reply) {
        static Resume forNode(List<Step> steps,String nodeId,String reply) {
            require(!steps.isEmpty() && steps.getLast().status().equals("WAITING") &&
                    steps.getLast().id().equals(nodeId),"等待节点已变更，请刷新");
            require(reply!=null && !reply.isBlank() && reply.length()<=8000,"请填写回复");
            if (steps.getLast().type()==Type.APPROVAL) require(Set.of("yes","no").contains(reply),"请通过或驳回");
            return new Resume(steps,reply);
        }
    }

    private final AgentNode agent;
    private final RevisionRepository revisions;
    private final String origins;
    private final EnvironmentCatalog environment;

    GraphEngine(AgentNode agent) { this(agent,null,""); }

    GraphEngine(AgentNode agent, RevisionRepository revisions,String origins) { this(agent,revisions,origins,null); }

    @Autowired
    GraphEngine(AgentNode agent, RevisionRepository revisions, @Value("${agent.http-origins:}") String origins,
                EnvironmentCatalog environment) {
        this.environment=environment;
        this.agent = agent;
        this.revisions = revisions;
        this.origins = origins;
    }

    private record Definition(WorkflowValidator.Plan plan, AgentNode.Bindings bindings, Map<String,Definition> children,
                              Workflow flow,List<EnvironmentCatalog.View> environment) {}

    private Definition prepare(Workflow flow,AgentNode.Bindings bindings) {
        var globals=new HashMap<String,EnvironmentCatalog.View>();
        if (environment!=null) for (var entry:environment.list()) globals.put(entry.name(),entry);
        return prepare(flow,bindings,0,new AtomicInteger(),globals);
    }

    private Definition prepare(Workflow flow,AgentNode.Bindings bindings,int depth,AtomicInteger count,
                               Map<String,EnvironmentCatalog.View> globals) {
        require(depth<=4 && count.incrementAndGet()<=32,"子工作流最多嵌套 4 层，总引用最多 31 个");
        var plan = WorkflowValidator.check(flow);
        var referenced=new LinkedHashSet<EnvironmentCatalog.View>();
        for (String name:plan.environment()) {
            var entry=globals.get(name);
            require(entry!=null,"环境变量不存在："+name);
            require(!entry.sensitive(),"敏感变量仅可用于 HTTP 节点的 Bearer 凭证");
            referenced.add(entry);
        }
        var children = new HashMap<String,Definition>();
        for (var node : flow.nodes()) {
            if (!node.option("bearer").isEmpty()) {
                var entry=globals.get(node.option("bearer"));
                require(entry!=null && entry.sensitive(),"请指定有效的敏感环境变量");
                referenced.add(entry);
            }
            require(depth==0 || (node.type()!=Type.APPROVAL && node.type()!=Type.INPUT),"等待交互的节点请放在主工作流中");
            if (node.option("workflowId").isEmpty()) continue;
            var row = revisions.findByWorkflowIdAndRevision(UUID.fromString(node.option("workflowId")),
                    Integer.parseInt(node.option("revision"))).orElseThrow(() -> new IllegalArgumentException("子工作流版本不存在"));
            children.put(node.id(),prepare(Variables.JSON.readValue(row.definition, Workflow.class), null, depth+1,count,globals));
        }
        return new Definition(plan,bindings==null ? agent.bind(flow) : bindings,children,flow,List.copyOf(referenced));
    }

    void validate(Workflow flow) {
        var execution = new Execution(RunContext.preview("", "", "", null),List.of(),s -> {},null);
        validate(execution,prepare(flow,null));
    }

    private void validate(Execution execution,Definition def) {
        new Run(execution,def,"").compile();
        for (var child : def.children().values()) validate(execution,child);
    }

    Result run(Workflow flow, String input) {
        return run(flow,input,UUID.randomUUID().toString(),List.of(),step -> {});
    }

    Result run(Workflow flow,String input,String id,List<AgentNode.Exchange> history,Observer observer) {
        return run(flow,RunContext.preview(input, id, "", null),history,null,observer,null);
    }

    Result run(Workflow flow,RunContext context,List<AgentNode.Exchange> history,
               AgentNode.Bindings bindings,Observer observer,Resume resume) {
        var input = context.query();
        require(input!=null && !input.isBlank() && input.length()<=8000,"输入须为 1 至 8000 个字符");
        var execution = new Execution(context,history,observer,resume);
        var def = prepare(flow,bindings);
        var main = new Run(execution,def,"");
        try {
            String output = main.invoke(input);
            return new Result(context.runId(),def.bindings.mode(),output,List.copyOf(execution.steps.values()),elapsed(execution.started));
        } catch (RuntimeException ex) {
            throw new ExecutionFailure(execution.failure == null ? "graph" : execution.failure,ex);
        }
    }

    // Direct chat executes one ReAct agent without compiling or saving a workflow.
    Result runAgent(AgentNode.Direct direct, String input, String id, List<AgentNode.Exchange> history,
                    Observer observer) {
        var selected = direct.selection();
        var calls = new CopyOnWriteArrayList<McpTools.Call>();
        var loads = new CopyOnWriteArrayList<SkillSession.Load>();
        var model = selected.model().label();
        long started = System.nanoTime();
        var initial = new Step("agent", direct.name(), Type.AGENT, input, "", "", 0, "RUNNING",
                model, List.of(), List.of(), selected.agentLabel(), List.of());
        observer.accept(initial);
        var trace = new RuntimeTrace(initial, observer);
        String answer;
        try {
            answer = agent.execute(trace.observe(selected.model().model()), selected.prompt(), input, id, history,
                    selected.grants(), calls, selected.skills(), loads, trace);
            Variables.limit(answer.length());
        } catch (RuntimeException ex) {
            observer.accept(new Step("agent", direct.name(), Type.AGENT, input, "", "", elapsed(started),
                    "FAILED", model, List.copyOf(calls), List.copyOf(loads), selected.agentLabel(), trace.finish()));
            throw new ExecutionFailure("agent", ex);
        }
        var step = new Step("agent", direct.name(), Type.AGENT, input, answer, "", elapsed(started),
                "SUCCEEDED", model, List.copyOf(calls), List.copyOf(loads), selected.agentLabel(), trace.finish());
        return new Result(id, direct.mode(), answer, List.of(step), step.elapsedMs());
    }

    // An immutable revision and server-owned completed steps form the checkpoint.
    private static final class Execution {
        final long started = System.nanoTime();
        final RunContext context;
        final List<AgentNode.Exchange> history;
        final Observer observer;
        final Resume resume;
        final Map<String,Step> steps = new LinkedHashMap<>();
        final AtomicInteger budget = new AtomicInteger(256);
        volatile String failure;

        Execution(RunContext context,List<AgentNode.Exchange> history,Observer observer,Resume resume) {
            this.context=context;
            this.history=history;
            this.observer=observer;
            this.resume=resume;
            if (resume!=null) {
                for (var s : resume.trace) steps.put(s.id,s);
                budget.addAndGet(1-steps.size());
            }
        }

        synchronized void record(Step step) {
            steps.put(step.id,step);
            observer.accept(step);
        }
        synchronized Step previous(String key) { return steps.get(key); }
    }

    private final class Run {
        final Execution exec;
        final Definition def;
        final String prefix;
        final Variables vars;

        Run(Execution exec,Definition def,String prefix) {
            this(exec,def,prefix,exec.context);
        }

        Run(Execution exec,Definition def,String prefix,RunContext context) {
            this.exec=exec;
            this.def=def;
            this.prefix=prefix;
            this.vars=new Variables(context,def.plan.definitions());
        }

        String invoke(String input) {
            var state = compile().invoke(Map.of("text",(Object)input)).orElseThrow();
            if (!state.<Boolean>value("finished").orElse(false)) throw new IllegalStateException("未到达结束节点");
            return state.<String>value("text").orElseThrow();
        }

        CompiledGraph compile() {
            var graph = new StateGraph();
            try {
                graph.addEdge(StateGraph.START,def.plan.start());
                for (var node : def.flow.nodes()) {
                    if (def.plan.arms().contains(node.id())) continue;
                    graph.addNode(node.id(),state -> CompletableFuture.supplyAsync(
                            () -> apply(node,state.<String>value("text").orElseThrow()),Thread::startVirtualThread));
                }
                for (var node : def.flow.nodes()) {
                    if (def.plan.arms().contains(node.id())) continue;
                    var routes = new LinkedHashMap<>(def.plan.routes().get(node.id()));
                    switch (node.type()) {
                        case END -> graph.addEdge(node.id(),StateGraph.END);
                        case PARALLEL -> graph.addEdge(node.id(),def.plan.forks().get(node.id()).join());
                        case INPUT, APPROVAL, CONDITION, CLASSIFY -> {
                            if (node.type()==Type.INPUT) routes.put("next",routes.remove(""));
                            if (node.type()==Type.INPUT || node.type()==Type.APPROVAL) routes.put("wait",StateGraph.END);
                            graph.addConditionalEdges(node.id(),edge_async(state ->
                                    state.<String>value("branch").orElseThrow()),routes);
                        }
                        default -> graph.addEdge(node.id(),routes.get(""));
                    }
                }
                return graph.compile(CompileConfig.builder().recursionLimit(40).build());
            } catch (GraphStateException ex) {
                throw new IllegalArgumentException("Graph Core 编译失败，请检查图结构",ex);
            }
        }

        Map<String,Object> apply(Node n, String text) {
            Step step = execute(n,text);
            String next = step.output();
            if (n.type()==Type.PARALLEL) {
                var fork = def.plan.forks().get(n.id());
                try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                    var left = CompletableFuture.supplyAsync(() -> arm(fork.left(),step.output()),pool);
                    var right = CompletableFuture.supplyAsync(() -> arm(fork.right(),step.output()),pool);
                    next = left.thenCombine(right,(a,b) -> text(List.of(a,b))).join();
                }
            }
            boolean waiting = step.status().equals("WAITING");
            return Map.of("text",next,"branch",waiting ? "wait" : n.type()==Type.INPUT ? "next" : step.branch(),
                    "finished",waiting || n.type()==Type.END);
        }

        String arm(List<Node> nodes,String input) {
            for (var n : nodes) input = execute(n,input).output();
            return input;
        }

        String body(Node n,String input,int index) {
            var child = exec.context.child(UUID.fromString(n.option("workflowId")));
            return new Run(exec,def.children.get(n.id()),prefix+n.id()+"/"+index+"/",child).invoke(input);
        }

        String repeat(Node n,String input) {
            boolean loop=n.type()==Type.LOOP;
            int count=limit(n,loop ? 3 : 50);
            var values = loop ? Collections.nCopies(count,input) : items(input);
            if (values.size()>count) throw new Variables.Problem("迭代列表超过上限");
            var results = new ArrayList<String>();
            String previous = input;
            for (int i=0;i<values.size();i++) {
                var locals = Map.of("item",values.get(i),"index",String.valueOf(i+1),"previous",previous);
                var mapped = vars.render(n.text().isEmpty() ? (loop ? "{{previous}}" : "{{item}}") : n.text(),input,locals,false);
                previous = def.children.containsKey(n.id()) ? body(n,mapped,i+1) : mapped;
                Variables.limit(previous.length());
                if (!loop) results.add(previous);
                if (loop && !n.option("until").isEmpty() && previous.contains(vars.render(n.option("until"),input,locals,false))) break;
            }
            return loop ? previous : text(results);
        }

        Step execute(Node node,String text) {
            String key = prefix+node.id();
            Step prior = exec.previous(key);
            if (prior!=null && prior.status.equals("SUCCEEDED")) {
                vars.publish(node,prior);
                return prior;
            }

            var selection = def.bindings.byNode().get(node.id());
            String model = selection==null || selection.model()==null ? null : selection.model().label();
            String agentLabel = selection==null ? null : selection.agentLabel();
            var loads = new CopyOnWriteArrayList<SkillSession.Load>();
            var calls = new CopyOnWriteArrayList<McpTools.Call>();
            RuntimeTrace trace = null;
            String input = text;
            long before = System.nanoTime();
            try {
                if (exec.budget.decrementAndGet()<0) throw new Variables.Problem("节点执行次数超过 256");
                if (!node.option("input").isEmpty()) input = vars.render(node.option("input"),text);
                Variables.limit(input.length());
                var initial = new Step(key,node.label(),node.type(),input,"","",0,"RUNNING",model,List.of(),List.of(),agentLabel,List.of());
                exec.record(initial);
                trace = new RuntimeTrace(initial, exec.observer);
                if (selection != null && selection.model() != null && exec.observer.streaming()) {
                    var traced = new ModelCatalog.Selection(model, trace.observe(selection.model().model()));
                    selection = new AgentNode.Selection(agentLabel, selection.prompt(), traced, selection.grants(), selection.skills());
                }
                String value = node.text();
                String branch = "";
                String output = input;
                String status = "SUCCEEDED";
                List<Variables.Change> changes=List.of();
                switch (node.type()) {
                    case CONDITION -> branch = matches(node,input,vars.render(value,input)) ? "yes" : "no";
                    case TEMPLATE, OUTPUT -> output = vars.render(value,input);
                    case AGENT -> output = agent.execute(selection.model().model(),node.agentId()==null ?
                            vars.render(selection.prompt(),input) : selection.prompt(),input,exec.context.runId()+"-"+key,exec.history,
                            selection.grants(),calls,selection.skills(),loads,trace);
                    case LLM -> output = agent.complete(selection.model().model(),vars.render(value,input),input);
                    case CLASSIFY -> {
                        output = classify(agent,selection,node,input);
                        branch = output.equals(fields(node).getFirst()) ? "yes" : "no";
                    }
                    case EXTRACT -> output = extract(agent,selection,node,input);
                    case KNOWLEDGE -> output = retrieve(node,input);
                    case DOCUMENT -> output = document(value.isBlank() ? input : value);
                    case LOOP, ITERATE -> output = repeat(node,input);
                    case JOIN -> output = value.isEmpty() ? String.join(separator(node),items(input)) : vars.render(value,input);
                    case AGGREGATE -> {
                        String source = input;
                        var parts = value.lines().map(line -> vars.render(line,source))
                                .filter(s -> !s.isBlank()).toList();
                        output = node.option("mode").equals("first") ? parts.stream().findFirst().orElse("") :
                                String.join(separator(node),parts);
                    }
                    case LIST -> output = list(node,input);
                    case MCP -> output = mcp(selection.grants().getFirst(),vars.render(value,input,Map.of(),true),calls,trace);
                    case HTTP -> {
                        String payload = value.isBlank() ? ("GET".equals(node.option("method")) ? "" : input)
                                : vars.render(value,input,Map.of(),true);
                        output = http(node,payload,origins,environment);
                    }
                    case CODE -> output = code(value,input);
                    case INPUT, APPROVAL -> {
                        if (prior==null) {
                            status = "WAITING";
                            output = vars.render(value,input);
                        } else if (node.type()==Type.INPUT) output = exec.resume.reply;
                        else branch = exec.resume.reply;
                    }
                    case SUBFLOW -> output = body(node,input,1);
                    case START -> changes=vars.initial(prefix,def.environment);
                    case ASSIGN -> changes=vars.assign(node,input);
                    case END, PARALLEL -> { }
                }
                Variables.limit(output.length());
                var step = new Step(key,node.label(),node.type(),input,output,branch,elapsed(before),status,model,
                        List.copyOf(calls),List.copyOf(loads),agentLabel,trace.finish(),changes);
                vars.publish(node,step);
                exec.record(step);
                return step;
            } catch (RuntimeException ex) {
                if (exec.failure==null) exec.failure=key + (ex instanceof Variables.Problem ? "，"+ex.getMessage() : "");
                exec.record(new Step(key,node.label(),node.type(),input,"","",elapsed(before),"FAILED",model,
                        List.copyOf(calls),List.copyOf(loads),agentLabel,trace==null ? List.of() : trace.finish()));
                throw ex;
            }
        }
    }

    private static long elapsed(long start) { return Duration.ofNanos(System.nanoTime()-start).toMillis(); }

    static final class ExecutionFailure extends RuntimeException {
        ExecutionFailure(String id,Throwable cause) {
            super("执行失败，请检查节点 " + id + " 的输入、配置或连接",cause);
        }
    }
}
