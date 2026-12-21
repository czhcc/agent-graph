package com.czhcc.agentgraph;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class ChatTest {
    private final HttpClient client = TestLogin.client();
    private final JsonMapper json = JsonMapper.builder().build();
    private String csrf;
    @Value("${local.server.port}") int port;

    @AfterEach
    void close() { client.close(); }

    @Test
    void protectsHistoryAndRequiresCsrfForWrites() throws Exception {
        api("chats", null, 401);
        api("workflows", null, 401);
        api("runtime", null, 401);
        TestLogin.login(client, port);
        api("chats", Map.of(), 403);
        csrf = TestLogin.token(client, port);
        api("chats", null, 200);
        api("logout", Map.of(), 204);
        api("chats", null, 401);
    }

    @Test
    void pinsVersionAndPersistsFailedNodesWithoutPoisoningNextTurn() throws Exception {
        csrf = TestLogin.login(client, port);
        var flow = json.readTree("""
                {"version":1,"name":"模板","nodes":[
                 {"id":"a","type":"START","label":"开始","value":"","x":1,"y":0},
                 {"id":"b","type":"TEMPLATE","label":"重复","value":"{{input}}{{input}}{{input}}","x":1,"y":100},
                 {"id":"c","type":"END","label":"结束","value":"","x":1,"y":200}],
                 "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"}]}
                """);
        var workflow = api("workflows", Map.of("workflow", flow), 201).get("id").asString();
        var first = api("chats", Map.of("workflowId", workflow, "revision", 1, "input", "好"), 202);
        String path = "chats/" + first.get("chat").get("id").asString();
        var success = finished(path, first);
        assertEquals("好好好", success.get("message").get("answer").asString());
        assertEquals("好", success.get("steps").get(1).get("input").asString());
        var changed = json.readTree(flow.toString().replace("{{input}}{{input}}{{input}}", "新版本"));
        api("workflows/" + workflow + "/versions", Map.of("expectedRevision", 1, "workflow", changed), 200);
        api(path + "/turns", Map.of("expectedTurn", 0, "input", "过期"), 409);
        var second = api(path + "/turns", Map.of("expectedTurn", 1, "input", "x".repeat(5500)), 202);
        var failed = finished(path, second);
        assertEquals("FAILED", failed.get("message").get("status").asString());
        assertEquals(2, failed.get("steps").size());
        assertEquals("FAILED", failed.get("steps").get(1).get("status").asString());
        var third = api(path + "/turns", Map.of("expectedTurn", 2, "input", "新"), 202);
        var reply = finished(path, third).get("message");
        assertEquals("新新新", reply.get("answer").asString());
        assertEquals(1, reply.get("contextSize").asInt());
        var restored = api(path, null, 200);
        assertEquals(3, restored.get("messages").size());
        assertEquals(1, restored.get("chat").get("revision").asInt());
        assertEquals(1, api(path + "?before=2", null, 200).get("messages").size());
        assertEquals(success, finished(path, first));
    }

    private JsonNode finished(String path, JsonNode accepted) throws Exception {
        for (int i = 0; i < 200; i++) {
            var detail = api(path + "/turns/" + accepted.get("message").get("id").asString(), null, 200);
            if (!detail.get("message").get("status").asString().equals("RUNNING")) return detail;
            Thread.sleep(25);
        }
        return fail("Timed out waiting for chat turn");
    }

    private JsonNode api(String path, Object body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(TestLogin.url(port, path));
        if (csrf != null) builder.header("X-CSRF-TOKEN", csrf);
        if (body != null) builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return status == 200 || status == 201 || status == 202 ? json.readTree(response.body()) : null;
    }
}
