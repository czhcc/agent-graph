package com.czhcc.agentgraph;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class WorkflowHistoryTest {
    private final JsonMapper json = JsonMapper.builder().build();
    private final HttpClient client = TestLogin.client();
    private String csrf;

    @BeforeEach
    void login() throws Exception {
        csrf = TestLogin.login(client, port);
    }

    @Value("${local.server.port}")
    int port;

    @AfterEach
    void close() {
        client.close();
    }

    @Test
    void restoreAppendsSnapshotAndArchivePreservesHistory() throws Exception {
        String path = create();
        var v1 = get(path);
        var change = Map.of("workflow", flow("新版"), "expectedRevision", 1);
        assertEquals(2, post(path + "/versions", change, 200).get("revision").asInt());
        post(path + "/versions/1/restore", Map.of("expectedRevision", 1), 409);
        var restored = post(path + "/versions/1/restore", Map.of("expectedRevision", 2), 200);
        assertEquals(3, restored.get("revision").asInt());
        assertEquals(1, restored.get("restoredFrom").asInt());
        assertEquals(v1.get("workflow"), restored.get("workflow"));
        assertEquals(v1, get(path + "/versions/1"));
        assertEquals("新版", get(path + "/versions/2").get("workflow").get("name").asString());
        var history = get(path + "/versions").get("items");
        assertEquals(3, history.size());
        assertEquals(3, history.get(0).get("revision").asInt());
        assertEquals("初版", history.get(2).get("note").asString());

        var current = Map.of("expectedRevision", 3);
        assertTrue(post(path + "/archive", current, 200).get("archived").asBoolean());
        post(path + "/versions", Map.of("workflow", flow("改名"), "expectedRevision", 3), 409);
        assertFalse(post(path + "/unarchive", current, 200).get("archived").asBoolean());
        assertEquals(restored, get(path));
    }

    @Test
    void unchangedInvalidAndFailedWritesDoNotAdvanceHead() throws Exception {
        String path = create();
        var original = get(path);
        assertEquals(original, post(path + "/versions", Map.of("expectedRevision", 1,
                "workflow", flow("原版")), 200));
        post(path + "/versions", Map.of("expectedRevision", 1, "workflow", flow("")), 400);
        post(path + "/versions", Map.of("expectedRevision", 1, "workflow", flow("改名"),
                "note", "x".repeat(241)), 400);
        post(path + "/versions", Map.of("workflow", flow("改名")), 400);
        assertEquals(404, request(path + "/versions/9", null).statusCode());
        assertEquals(original, get(path));
        assertEquals(1, get(path + "/versions").get("items").size());
    }

    @Test
    void onlyOneWriterCanAdvanceTheSameRevision() throws Exception {
        String path = create();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var first = pool.submit(() -> request(path + "/versions",
                    Map.of("expectedRevision", 1, "workflow", flow("甲"))).statusCode());
            var second = pool.submit(() -> request(path + "/versions",
                    Map.of("expectedRevision", 1, "workflow", flow("乙"))).statusCode());
            assertEquals(java.util.List.of(200, 409),
                    java.util.stream.Stream.of(first.get(), second.get()).sorted().toList());
        }
        assertEquals(2, get(path).get("revision").asInt());
        assertEquals(2, get(path + "/versions").get("items").size());
    }

    private String create() throws Exception {
        var snapshot = post("", Map.of("workflow", flow("原版"), "note", "初版"), 201);
        return "/" + snapshot.get("id").asString();
    }

    private JsonNode flow(String name) {
        return json.readTree("""
                {"version":1,"name":"%s","nodes":[
                  {"id":"a","type":"START","label":"开始","value":"","x":0,"y":0},
                  {"id":"b","type":"END","label":"结束","value":"","x":0,"y":100}],
                "edges":[{"source":"a","target":"b"}]}
                """.formatted(name));
    }

    private JsonNode get(String path) throws Exception {
        var response = request(path, null);
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private JsonNode post(String path, Object payload, int expected) throws Exception {
        var response = request(path, payload);
        assertEquals(expected, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    private HttpResponse<String> request(String path, Object payload) throws Exception {
        var builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/workflows" + path));
        if (payload != null) {
            builder.header("X-CSRF-TOKEN", csrf).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(payload)));
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }
}
