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
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class AgentProfileTest {
    private final HttpClient client = TestLogin.client();
    private final JsonMapper json = JsonMapper.builder().build();
    private String csrf;
    @Value("${local.server.port}") int port;

    @AfterEach
    void close() { client.close(); }

    private Map<String, Object> flow(String id) {
        return Map.of("version", 1, "name", "测试智能体",
                "nodes", List.of(Map.of("id", "a", "type", "START", "label", "开始", "value", "", "x", 0, "y", 0),
                        Map.of("id", "b", "type", "AGENT", "label", "研判", "value", "", "x", 0, "y", 100, "agentId", id),
                        Map.of("id", "c", "type", "END", "label", "结束", "value", "", "x", 0, "y", 200)),
                "edges", List.of(Map.of("source", "a", "target", "b"), Map.of("source", "b", "target", "c")));
    }

    @Test
    void checksAccessNamesAndVersions() throws Exception {
        api("agents", null, 401);
        csrf = TestLogin.login(client, port);
        var input = Map.of("name", "测试配置", "systemPrompt", "整理工单", "enabled", true);
        api("agents", Map.of("name", "缺少提示词", "enabled", true), 400);
        var agent = api("agents", input, 201);
        api("agents", input, 409);
        String path = "agents/" + agent.get("id").asString();
        var edit = Map.of("name", "修改后的配置", "systemPrompt", "汇总工单", "enabled", true,
                "expectedVersion", agent.get("version").asLong());
        var updated = api(path, edit, 200);
        api(path, edit, 409);
        api(path + "/delete", Map.of(), 409);
        api(path + "/delete", Map.of("expectedVersion", updated.get("version").asLong()), 200);
        api(path, edit, 404);
    }

    @Test
    void validatesGrantsAndRejectsMissingAgentWithoutFallingBack() throws Exception {
        csrf = TestLogin.login(client, port);
        String id = java.util.UUID.randomUUID().toString();
        var edit = new java.util.HashMap<String, Object>();
        edit.put("name", "不可用配置");
        edit.put("systemPrompt", "汇总");
        edit.put("enabled", true);
        edit.put("modelId", id);
        api("agents", edit, 400);
        edit.remove("modelId");
        edit.put("skillIds", List.of(id));
        api("agents", edit, 400);
        edit.remove("skillIds");
        edit.put("mcpTools", List.of(Map.of("serverId", id, "name", "lookup")));
        api("agents", edit, 400);
        api("workflows/validate", flow(id), 400);
        api("workflows", Map.of("workflow", flow(id)), 400);
        api("runs", Map.of("workflow", flow(id), "input", "test"), 400);
    }

    @Test
    void savesOnlyTheReferenceAndAppliesLiveChangesToExistingRevisions() throws Exception {
        csrf = TestLogin.login(client, port);
        var data = new java.util.HashMap<String, Object>();
        data.put("name", "共享配置");
        data.put("systemPrompt", "private-instructions");
        data.put("enabled", true);
        var agent = api("agents", data, 201);
        String id = agent.get("id").asString();
        String path = "agents/" + id;
        String raw = json.writeValueAsString(flow(id));
        for (String override : List.of("value", "modelId", "mcpTools", "skillIds")) {
            var mixed = json.readTree(raw);
            var node = (tools.jackson.databind.node.ObjectNode) mixed.get("nodes").get(1);
            switch (override) {
                case "value" -> node.put("value", "override");
                case "modelId" -> node.put("modelId", id);
                case "mcpTools" -> node.putArray("mcpTools").addObject().put("serverId", id).put("name", "run");
                case "skillIds" -> node.putArray("skillIds").add(id);
            }
            api("workflows/validate", mixed, 400);
        }
        var saved = api("workflows", Map.of("workflow", flow(id)), 201);
        assertFalse(saved.toString().contains("private-instructions"));
        var request = Map.of("workflow", saved.get("workflow"), "input", "hello");
        var result = api("runs", request, 200);
        assertEquals("共享配置 v1", result.get("steps").get(1).get("agent").asString());
        api(path + "/delete", Map.of("expectedVersion", 0), 409);
        data.put("expectedVersion", 0);
        data.put("name", "新版共享配置");
        api(path, data, 200);
        assertEquals("新版共享配置 v2", api("runs", request, 200).get("steps").get(1).get("agent").asString());
        api(path + "/enabled", Map.of("expectedVersion", 1, "enabled", false), 200);
        api("runs", request, 400);
        api("chats", Map.of("workflowId", saved.get("id").asString(), "revision", 1, "input", "test"), 400);
        api(path + "/enabled", Map.of("expectedVersion", 2, "enabled", true), 200);
        api("runs", request, 200);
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
