package com.czhcc.agentgraph;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class AgentGraphApplicationTest {

    @Test
    void runsWorkflowAcrossModules(@Value("${local.server.port}") int port) throws Exception {
        String body = """
                {"workflow":{"version":1,"name":"smoke","nodes":[
                  {"id":"a","type":"START","label":"start","value":"","x":0,"y":0},
                  {"id":"b","type":"AGENT","label":"agent","value":"echo","x":0,"y":100},
                  {"id":"c","type":"END","label":"end","value":"","x":0,"y":200}],
                  "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"}]},
                 "input":"hello"}
                """;
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/api/runs"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
        try (var client = HttpClient.newHttpClient()) {
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            var json = JsonMapper.builder().build().readTree(response.body());
            assertEquals("【演示回显】hello", json.get("output").asString());
            assertEquals(3, json.get("steps").size());
        }
    }
}
