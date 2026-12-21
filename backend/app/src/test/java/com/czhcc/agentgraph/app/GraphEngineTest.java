package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.net.InetSocketAddress;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import static com.czhcc.agentgraph.common.Workflow.*;
import static org.junit.jupiter.api.Assertions.*;

class GraphEngineTest {
    private final GraphEngine engine = new GraphEngine(new AgentNode("demo", "", "", ""));

    private Workflow example() throws Exception {
        try (var example = getClass().getResourceAsStream("/example.json")) {
            assertNotNull(example, "Missing shared workflow fixture");
            return JsonMapper.builder().build().readValue(example, Workflow.class);
        }
    }

    @Test
    void compilesCanvasAndRunsBothPaths() throws Exception {
        var flow = example();
        engine.validate(flow);
        var yes = engine.run(flow, "广州停机");
        var no = engine.run(flow, "广州温升");
        assertEquals(List.of("start", "route", "review", "end"),
                yes.steps().stream().map(GraphEngine.Step::id).toList());
        assertEquals("【演示回显】广州停机", yes.output());
        assertEquals("no", no.steps().get(1).branch());
        assertEquals("待排查 · 广州温升", no.output());
        assertNotEquals(yes.runId(), no.runId());
    }

    @Test
    void readsRoutesFromRequestNotFromExampleOrder() throws Exception {
        var flow = example();
        var edges = new ArrayList<>(flow.edges());
        edges.set(1, new Edge("route", "regular", "yes"));
        edges.set(2, new Edge("route", "review", "no"));
        assertEquals("待排查 · 停机", engine.run(new Workflow(1, "重接", flow.nodes().reversed(),
                edges.reversed()), "停机").output());
    }

    @Test
    void rejectsBadGraphsBeforeExecution() throws Exception {
        var flow = example();
        for (var edge : List.of(new Edge("route", "missing", "yes"),
                new Edge("route", "review", "no"), new Edge("route", "review", "unknown"),
                new Edge("route", "route", "yes"), new Edge("route", "start", "yes"),
                new Edge("route", "regular", "yes"))) {
            var edges = new ArrayList<>(flow.edges());
            edges.set(1, edge);
            assertThrows(IllegalArgumentException.class, () ->
                    engine.validate(new Workflow(1, "无效图", flow.nodes(), edges)));
        }
        assertThrows(IllegalArgumentException.class, () -> engine.validate(
                new Workflow(1, "缺少连线", flow.nodes(), flow.edges().subList(1, 5))));
        var duplicated = new ArrayList<>(flow.nodes());
        duplicated.add(duplicated.getFirst());
        assertThrows(IllegalArgumentException.class, () -> engine.validate(
                new Workflow(1, "重复 ID", duplicated, flow.edges())));
        assertThrows(IllegalArgumentException.class, () -> engine.run(flow, " "));
    }

    @Test
    void concurrentRunsAreIsolated() throws Exception {
        var flow = example();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var futures = List.of("停机 A", "停机 B", "停机 C").stream()
                    .map(input -> pool.submit(() -> engine.run(flow, input))).toList();
            var ids = new HashSet<String>();
            for (var f : futures) {
                var result = f.get();
                assertTrue(ids.add(result.runId()));
                assertEquals("【演示回显】" + result.steps().getFirst().output(), result.output());
                assertEquals(4, result.steps().size());
            }
        }
    }

    @Test
    void agentScopeUsesOpenAiProtocolAndNodePrompt() throws Exception {
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var received = new AtomicReference<String>();
        var path = new AtomicReference<String>();
        server.createContext("/", exchange -> {
            path.set(exchange.getRequestURI().getPath());
            received.set(new String(exchange.getRequestBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            var bytes = """
                    {"id":"test","object":"chat.completion","created":123,"model":"local",
                    "choices":[{"index":0,"message":{"role":"assistant","content":"已核对"},"finish_reason":"stop"}],
                    "usage":{"prompt_tokens":8,"completion_tokens":3,"total_tokens":11}}
                    """.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (var body = exchange.getResponseBody()) { body.write(bytes); }
        });
        server.start();
        try {
            String url = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
            var local = new GraphEngine(new AgentNode("openai", url, "local-test-only", "local"));
            assertEquals("已核对", local.run(example(), "设备停机").output());
            var simple = example();
            var llm = simple.nodes().stream().map(n -> n.type()!=Type.AGENT ? n :
                    new Node(n.id(),Type.LLM,n.label(),n.value(),n.x(),n.y(),null,null,null,null,
                            Map.of("input","当前工单 {{start.output}}"))).toList();
            assertEquals("已核对",local.run(new Workflow(1,"单次调用",llm,simple.edges()),"设备停机").output());
            assertTrue(received.get().contains("当前工单 设备停机"));
            assertEquals("/v1/chat/completions", path.get());
            assertTrue(received.get().contains("设备运维助手"));
            assertTrue(received.get().contains("设备停机"));
            local.run(example(), "再次停机", "test-chat", List.of(
                    new AgentNode.Exchange("首轮提问", "首轮答复")), step -> {});
            var messages = JsonMapper.builder().build().readTree(received.get()).get("messages");
            assertEquals("user", messages.get(1).get("role").asString());
            assertTrue(messages.get(1).toString().contains("首轮提问"));
            assertEquals("assistant", messages.get(2).get("role").asString());
            assertTrue(messages.get(2).toString().contains("首轮答复"));
            assertTrue(messages.get(3).toString().contains("再次停机"));
        } finally {
            server.stop(0);
        }
    }
}
