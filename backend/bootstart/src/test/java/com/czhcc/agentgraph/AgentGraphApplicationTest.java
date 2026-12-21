package com.czhcc.agentgraph;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class AgentGraphApplicationTest {

    @Test
    void resolvesProjectRootForClassesAndJar(@TempDir Path root) throws IOException {
        var module = Files.createDirectories(root.resolve("backend/bootstart"));
        Files.createFile(module.resolve("pom.xml"));
        assertEquals(root, AgentGraphApplication.projectDirectory(module.resolve("target/classes")));
        assertEquals(root, AgentGraphApplication.projectDirectory(module.resolve("target")));
    }

    @Test
    void testProfileUsesInMemoryH2AndOnlyH2Migrations(@Autowired Flyway flyway,
                                                       @Value("${spring.datasource.url}") String url) {
        assertTrue(url.startsWith("jdbc:h2:mem:"));
        var locations = flyway.getConfiguration().getLocations();
        assertEquals(1, locations.length);
        assertEquals("classpath:db/migration/h2", locations[0].getDescriptor());
    }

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
        try (var client = TestLogin.client()) {
            var request = HttpRequest.newBuilder(TestLogin.url(port, "runs"))
                .header("X-CSRF-TOKEN", TestLogin.login(client, port))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode(), response.body());
            var json = JsonMapper.builder().build().readTree(response.body());
            assertEquals("【演示回显】hello", json.get("output").asString());
            assertEquals(3, json.get("steps").size());
        }
    }
}
