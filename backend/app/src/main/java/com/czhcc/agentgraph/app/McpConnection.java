package com.czhcc.agentgraph.app;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientSseClientTransport;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.customizer.McpSyncHttpClientRequestCustomizer;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.*;

final class McpConnection {
    private McpConnection() {}

    static McpSyncClient open(McpCatalog.Access access) {
        var server = access.server();
        URI uri = URI.create(server.endpoint());
        String origin = uri.getScheme() + "://" + uri.getRawAuthority();
        String path = uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        McpSyncHttpClientRequestCustomizer auth = (request, method, target, body, context) -> {
            // A legacy SSE server advertises its own POST endpoint. Never forward credentials off-origin.
            if (!uri.getScheme().equalsIgnoreCase(target.getScheme())
                    || !uri.getRawAuthority().equalsIgnoreCase(target.getRawAuthority())) {
                throw new IllegalArgumentException("MCP 消息地址与服务地址不同源");
            }
            switch (server.authType()) {
                case BEARER -> request.setHeader("Authorization", "Bearer " + access.token());
                case X_API_KEY -> request.setHeader("X-API-Key", access.token());
                case NONE -> { }
            }
        };
        var http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER);
        McpClientTransport transport = switch (server.transport()) {
            case STREAMABLE_HTTP -> HttpClientStreamableHttpTransport.builder(origin)
                    .endpoint(path).clientBuilder(http).openConnectionOnStartup(false)
                    .httpRequestCustomizer(auth).build();
            case SSE -> HttpClientSseClientTransport.builder(origin).sseEndpoint(path)
                    .clientBuilder(http).httpRequestCustomizer(auth).build();
        };
        var client = McpClient.sync(transport).initializationTimeout(Duration.ofSeconds(10))
                .requestTimeout(Duration.ofSeconds(15)).enableCallToolSchemaCaching(false).build();
        try {
            client.initialize();
            return client;
        } catch (RuntimeException ex) {
            client.close();
            throw ex;
        }
    }

    static List<McpCatalog.Tool> discover(McpCatalog.Access access) {
        var tools = new ArrayList<McpCatalog.Tool>();
        var names = new HashSet<String>();
        var cursors = new HashSet<String>();
        try (var client = open(access)) {
            if (client.getServerCapabilities().tools() == null) return List.of();
            String cursor = null;
            do {
                var page = client.listTools(cursor);
                for (var tool : page.tools()) {
                    if (tool.name() == null || tool.name().isBlank() || tool.name().length() > 256
                            || !names.add(tool.name()) || tools.size() >= 2000) {
                        throw new IllegalArgumentException("工具名称无效、重复或总数超限");
                    }
                    tools.add(new McpCatalog.Tool(tool.name(), Objects.toString(tool.description(), ""),
                            parameters(tool.inputSchema())));
                }
                cursor = page.nextCursor();
                if (cursor != null && (!cursors.add(cursor) || cursors.size() > 100)) {
                    throw new IllegalArgumentException("工具分页异常");
                }
            } while (cursor != null && !cursor.isBlank());
        }
        return tools;
    }

    private static Map<String, Object> parameters(McpSchema.JsonSchema schema) {
        if (schema == null || !"object".equals(schema.type())) throw new IllegalArgumentException("工具参数须为对象");
        var result = new LinkedHashMap<String, Object>();
        result.put("type", "object");
        result.put("properties", schema.properties() == null ? Map.of() : schema.properties());
        if (schema.required() != null) result.put("required", schema.required());
        if (schema.additionalProperties() != null) result.put("additionalProperties", schema.additionalProperties());
        if (schema.defs() != null) result.put("$defs", schema.defs());
        if (schema.definitions() != null) result.put("definitions", schema.definitions());
        return result;
    }
}
