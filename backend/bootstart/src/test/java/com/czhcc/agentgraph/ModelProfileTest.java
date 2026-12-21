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
class ModelProfileTest {
    private final HttpClient client = TestLogin.client();
    private final JsonMapper json = JsonMapper.builder().build();
    private String csrf;
    @Value("${local.server.port}") int port;

    @AfterEach
    void close() { client.close(); }

    @Test
    void hidesKeysAndGuardsProfileChanges() throws Exception {
        api("models", null, 401);
        csrf = TestLogin.login(client, port);
        var data = new java.util.HashMap<String, Object>();
        data.put("name", "测试模型");
        data.put("modelName", "local");
        data.put("baseUrl", "http://localhost:19001/v1");
        data.put("enabled", true);
        api("models", data, 400);
        data.put("apiKey", "local-test-credential");
        var profile = api("models", data, 201);
        String path = "models/" + profile.get("id").asString();
        assertFalse(profile.has("apiKey"));
        assertFalse(profile.has("encryptedKey"));
        assertFalse(api("models", null, 200).toString().contains("local-test-credential"));
        api("models", data, 409);
        data.put("expectedVersion", profile.get("version").asLong());
        data.put("apiKey", "");
        data.put("baseUrl", "http://localhost:19002/v1");
        api(path, data, 400);
        data.put("apiKey", "replacement");
        data.put("enabled", false);
        var disabled = api(path, data, 200);
        assertFalse(disabled.get("enabled").asBoolean());
        api(path, data, 409);
        api(path + "/test", Map.of(), 400);
        api(path + "/delete", Map.of("expectedVersion", disabled.get("version").asLong()), 200);
    }

    @Test
    void missingProfileNeverFallsBackToDemo() throws Exception {
        csrf = TestLogin.login(client, port);
        var flow = json.readTree("""
                {"version":1,"name":"模型缺失","nodes":[
                 {"id":"a","type":"START","label":"开始","value":"","x":1,"y":0},
                 {"id":"b","type":"AGENT","label":"研判","value":"test","x":1,"y":100,
                  "modelId":"70000000-0000-0000-0000-000000000321"},
                 {"id":"c","type":"END","label":"结束","value":"","x":1,"y":200}],
                 "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"}]}
                """);
        api("workflows/validate", flow, 400);
        api("workflows", Map.of("workflow",flow), 400);
        api("runs", Map.of("workflow",flow,"input","测试"), 400);
    }

    @Test
    void protectsMcpCredentialsAndRejectsStaleChanges() throws Exception {
        String base = "mcp/servers";
        api(base, null, 401);
        csrf = TestLogin.login(client, port);
        var data = new java.util.HashMap<String, Object>();
        data.put("name", "台账");
        data.put("transport", "STREAMABLE_HTTP");
        data.put("authType", "BEARER");
        data.put("endpoint", "https://example.org/mcp");
        data.put("enabled", true);
        api(base, data, 400);
        data.put("token", "temporary-test-token");
        data.put("endpoint", "https://example.org/mcp?token=invalid");
        api(base, data, 400);
        data.put("endpoint", "https://example.org/mcp");
        var server = api(base, data, 201);
        assertFalse(server.has("token"));
        assertFalse(server.has("encryptedToken"));
        assertFalse(api(base, null, 200).toString().contains("temporary-test-token"));
        api(base, data, 409);
        String path = base + "/" + server.get("id").asString();
        api(path + "/delete", Map.of(), 409);
        data.put("expectedVersion", server.get("version").asLong());
        data.put("token", "");
        data.put("endpoint", "https://example.net/mcp");
        api(path, data, 400);
        data.put("endpoint", server.get("endpoint").asString());
        data.put("enabled", false);
        var disabled = api(path, data, 200);
        api(path, data, 409);
        api(path + "/refresh", Map.of(), 400);
        api(path + "/delete", Map.of("expectedVersion", disabled.get("version").asLong()), 200);
    }

    @Test
    void rejectsUnknownMcpToolsBeforeExecuting() throws Exception {
        csrf = TestLogin.login(client, port);
        var flow = json.readTree("""
                {"version":1,"name":"服务缺失","nodes":[
                 {"id":"a","type":"START","label":"开始","value":"","x":1,"y":0},
                 {"id":"b","type":"AGENT","label":"研判","value":"test","x":1,"y":100,
                  "mcpTools":[{"serverId":"70000000-0000-0000-0000-000000000321","name":"lookup"}]},
                 {"id":"c","type":"END","label":"结束","value":"","x":1,"y":200}],
                 "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"}]}
                """);
        api("workflows/validate", flow, 400);
        api("workflows", Map.of("workflow",flow), 400);
        api("runs", Map.of("workflow",flow,"input","测试"), 400);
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
