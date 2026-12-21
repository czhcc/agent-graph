package com.czhcc.agentgraph;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayOutputStream;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.*;

@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"agent.mode=demo", "server.address=127.0.0.1"})
class SkillTest {
    private final HttpClient client = TestLogin.client();
    private final JsonMapper json = JsonMapper.builder().build();
    private String csrf;
    @Value("${local.server.port}") int port;

    @AfterEach void close() { client.close(); }

    private String doc(String name) {
        return "---\nname: " + name + "\ndescription: |\n  处理工单\n---\n\nprivate-instructions";
    }

    @Test
    void validatesMetadataAccessAndConcurrentEdits() throws Exception {
        api("skills", null, 401);
        csrf = TestLogin.login(client, port);
        api("skills", Map.of("markdown", "# no metadata"), 400);
        api("skills", Map.of("markdown", doc("bad").replace("name: bad", "name: bad\nname: again")), 400);
        var request = Map.of("markdown", doc("ticket-test"), "enabled", true);
        var skill = api("skills", request, 201);
        String path = "skills/" + skill.get("id").asString();
        assertFalse(skill.has("markdown"));
        assertFalse(api("skills", null, 200).toString().contains("private-instructions"));
        api("skills", request, 409);
        var change = Map.of("expectedVersion", skill.get("version").asLong(), "markdown", doc("ticket-edited"), "enabled", true);
        var updated = api(path, change, 200);
        api(path, change, 409);
        api(path + "/delete", Map.of("expectedVersion", updated.get("version").asLong()), 200);
        api(path, null, 404);
    }

    @Test
    void importsResourcesAndRollsBackDuplicateBatch() throws Exception {
        csrf = TestLogin.login(client, port);
        upload(Map.of("a/SKILL.md", doc("duplicate"), "b/SKILL.md", doc("duplicate")), 409);
        assertFalse(api("skills", null, 200).toString().contains("duplicate"));
        var rows = upload(Map.of("a/SKILL.md", doc("packed"), "a/references/guide.md", "指南",
                "b/SKILL.md", doc("second")), 201);
        assertEquals(2, rows.size());
        for (var row : rows) {
            String path = "skills/" + row.get("id").asString();
            var detail = api(path, null, 200);
            if (row.get("name").asString().equals("packed")) {
                assertEquals("指南", detail.get("resources").get("references/guide.md").asString());
            } else assertTrue(detail.get("resources").isEmpty());
            api(path + "/delete", Map.of("expectedVersion", row.get("version").asLong()), 200);
        }
    }

    @Test
    void rejectsUnsafeArchiveEntriesAndLargeFiles() throws Exception {
        csrf = TestLogin.login(client, port);
        upload(Map.of("SKILL.md", doc("bad"), "../outside.md", "invalid"), 400);
        upload(Map.of("SKILL.md", doc("bad"), "huge.txt", "x".repeat(131073)), 400);
        upload(Map.of("SKILL.md", doc("bad"), "bin", "\0"), 400);
        upload(Map.of("not-a-skill.md", doc("bad")), 400);
    }

    @Test
    void missingSkillBlocksValidationSavingAndExecution() throws Exception {
        csrf = TestLogin.login(client, port);
        var flow = json.readTree("""
                {"version":1,"name":"Skill 缺失","nodes":[
                 {"id":"a","type":"START","label":"开始","value":"","x":1,"y":0},
                 {"id":"b","type":"AGENT","label":"研判","value":"test","x":1,"y":100,
                  "skillIds":["70000000-0000-0000-0000-000000000321"]},
                 {"id":"c","type":"END","label":"结束","value":"","x":1,"y":200}],
                 "edges":[{"source":"a","target":"b"},{"source":"b","target":"c"}]}
                """);
        api("workflows/validate", flow, 400);
        api("workflows", Map.of("workflow", flow), 400);
        api("runs", Map.of("workflow", flow, "input", "测试"), 400);
    }

    private JsonNode upload(Map<String, String> files, int status) throws Exception {
        var body = new ByteArrayOutputStream();
        body.write(("--BOUNDARY\r\nContent-Disposition: form-data; name=\"files\"; filename=\"skills.zip\"\r\n"
                + "Content-Type: application/zip\r\n\r\n").getBytes(UTF_8));
        try (var zip = new ZipOutputStream(body)) {
            for (var item : files.entrySet()) {
                zip.putNextEntry(new ZipEntry(item.getKey()));
                zip.write(item.getValue().getBytes(UTF_8));
                zip.closeEntry();
            }
        }
        body.write("\r\n--BOUNDARY--\r\n".getBytes(UTF_8));
        return api("skills/import", body.toByteArray(), status);
    }

    private JsonNode api(String path, Object body, int status) throws Exception {
        var builder = HttpRequest.newBuilder(TestLogin.url(port, path));
        if (csrf != null) builder.header("X-CSRF-TOKEN", csrf);
        if (body instanceof byte[] bytes) builder.header("Content-Type", "multipart/form-data; boundary=BOUNDARY")
                .POST(HttpRequest.BodyPublishers.ofByteArray(bytes));
        else if (body != null) builder.header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(status, response.statusCode(), response.body());
        return status < 300 ? json.readTree(response.body()) : null;
    }
}
