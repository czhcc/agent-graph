package com.czhcc.agentgraph;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class TestLogin {
    static HttpClient client() {
        return HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
    }

    static String token(HttpClient client, int port) throws Exception {
        var response = client.send(HttpRequest.newBuilder(url(port, "session")).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        return JsonMapper.builder().build().readTree(response.body()).get("csrf").asString();
    }

    static String login(HttpClient client, int port) throws Exception {
        var request = HttpRequest.newBuilder(url(port, "login"))
                .header("X-CSRF-TOKEN", token(client, port))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("username=admin&password=123456")).build();
        assertEquals(204, client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        return token(client, port);
    }

    static URI url(int port, String path) {
        return URI.create("http://127.0.0.1:" + port + "/api/" + path);
    }
}
