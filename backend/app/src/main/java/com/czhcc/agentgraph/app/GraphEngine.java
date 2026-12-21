package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import com.alibaba.cloud.ai.graph.CompileConfig;
import com.alibaba.cloud.ai.graph.CompiledGraph;
import com.alibaba.cloud.ai.graph.StateGraph;
import com.alibaba.cloud.ai.graph.exception.GraphStateException;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import static com.alibaba.cloud.ai.graph.action.AsyncEdgeAction.edge_async;
import static com.alibaba.cloud.ai.graph.action.AsyncNodeAction.node_async;
import static com.czhcc.agentgraph.app.WorkflowValidator.require;

@Service
final class GraphEngine {
    record Step(String id, String label, String output, String branch, long elapsedMs) {}
    record Result(String runId, String mode, String output, List<Step> steps, long elapsedMs) {}

    private final AgentNode agent;

    GraphEngine(AgentNode agent) {
        this.agent = agent;
    }

    void validate(Workflow flow) {
        compile(flow, new Run());
    }

    Result run(Workflow flow, String input) {
        require(input != null && !input.isBlank() && input.length() <= 8000, "输入须为 1 至 8000 个字符");
        var run = new Run();
        var graph = compile(flow, run);
        try {
            var state = graph.invoke(Map.of("text", (Object) input)).orElseThrow();
            if (!state.<Boolean>value("finished").orElse(false)) {
                throw new IllegalStateException("未到达结束节点");
            }
            return new Result(run.id, agent.mode(), state.<String>value("text").orElseThrow(),
                    List.copyOf(run.steps), elapsed(run.started));
        } catch (RuntimeException ex) {
            // Provider exceptions can include HTTP bodies or credentials. Never expose them to clients.
            throw new ExecutionFailure(run.current, ex);
        }
    }

    private CompiledGraph compile(Workflow flow, Run run) {
        var plan = WorkflowValidator.check(flow);
        var graph = new StateGraph();
        try {
            for (var node : flow.nodes()) {
                if (node.type() == Workflow.Type.AGENT) {
                    // ReActAgent.call may block. Keep it off Reactor event-loop threads.
                    graph.addNode(node.id(), state -> CompletableFuture.supplyAsync(
                            () -> run.apply(node, state.<String>value("text").orElseThrow()),
                            task -> Thread.startVirtualThread(task)));
                } else {
                    graph.addNode(node.id(), node_async(state ->
                            run.apply(node, state.<String>value("text").orElseThrow())));
                }
            }
            graph.addEdge(StateGraph.START, plan.start());
            for (var node : flow.nodes()) {
                var routes = plan.routes().get(node.id());
                switch (node.type()) {
                    case END -> graph.addEdge(node.id(), StateGraph.END);
                    case CONDITION -> graph.addConditionalEdges(node.id(),
                            edge_async(state -> state.<String>value("branch").orElseThrow()), routes);
                    default -> graph.addEdge(node.id(), routes.get(""));
                }
            }
            return graph.compile(CompileConfig.builder().recursionLimit(40).build());
        } catch (GraphStateException ex) {
            throw new IllegalArgumentException("Graph Core 编译失败，请检查图结构", ex);
        }
    }

    // A single run follows one path. Neither the graph nor its trace is shared across requests.
    private final class Run {
        final String id = UUID.randomUUID().toString();
        final long started = System.nanoTime();
        final List<Step> steps = new ArrayList<>();
        volatile String current = "graph";

        Map<String, Object> apply(Workflow.Node node, String text) {
            current = node.id();
            long before = System.nanoTime();
            String branch = "";
            String output = text;
            switch (node.type()) {
                case CONDITION -> branch = text.contains(node.value()) ? "yes" : "no";
                case TEMPLATE -> output = node.value().replace("{{input}}", text);
                case AGENT -> output = agent.execute(node, text, id);
                case START, END -> { }
            }
            if (output.length() > 16000) throw new IllegalStateException("节点输出过长");
            steps.add(new Step(node.id(), node.label(), output, branch, elapsed(before)));
            return Map.of("text", output, "branch", branch, "finished", node.type() == Workflow.Type.END);
        }
    }

    private static long elapsed(long start) {
        return Duration.ofNanos(System.nanoTime() - start).toMillis();
    }

    static final class ExecutionFailure extends RuntimeException {
        ExecutionFailure(String id, Throwable cause) {
            super("执行失败，请检查节点 " + id + " 的模型配置、连接和输出长度", cause);
        }
    }
}
