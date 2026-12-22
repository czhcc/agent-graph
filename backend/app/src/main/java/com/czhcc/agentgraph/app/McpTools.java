package com.czhcc.agentgraph.app;

import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.tool.AgentTool;
import io.agentscope.core.tool.ToolCallParam;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.mcp.McpContentConverter;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.json.McpJsonMapper;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import java.io.IOException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

// One toolkit per agent invocation. Never register a whole server in the agent's toolkit.
final class McpTools implements AutoCloseable {
    record Call(String server, String tool, String status, long elapsedMs) {}

    private final Map<UUID, McpSyncClient> clients = new ConcurrentHashMap<>();
    private final List<Call> log;
    private final RuntimeTrace trace;
    private final Toolkit toolkit = new Toolkit();

    McpTools(List<McpCatalog.Grant> grants, List<Call> log, boolean hasSkills, RuntimeTrace trace) {
        this.trace = trace;
        this.log = log;
        var names = new HashMap<String, Integer>();
        for (var grant : grants) names.merge(grant.tool().name(), 1, Integer::sum);
        var reserved = new HashSet<>(names.keySet());
        int index = 0;
        for (var grant : grants) {
            String name = grant.tool().name();
            String alias = name;
            if ((hasSkills && SkillSession.LOADER.equals(name)) || names.get(name) > 1 || !name.matches("[A-Za-z0-9_-]{1,64}")) {
                String clean = name.replaceAll("[^A-Za-z0-9_-]", "_");
                do {
                    String candidate = "mcp_" + (++index) + "_" + clean;
                    alias = candidate.substring(0, Math.min(64, candidate.length()));
                } while (!reserved.add(alias));
            }
            toolkit.registerAgentTool(new BoundTool(alias, grant));
        }
    }

    Toolkit toolkit() { return toolkit; }

    private final class BoundTool implements AgentTool {
        private final String alias;
        private final McpCatalog.Grant grant;

        BoundTool(String alias, McpCatalog.Grant grant) {
            this.alias = alias;
            this.grant = grant;
        }

        public String getName() { return alias; }
        public String getDescription() {
            return "[" + grant.access().server().name() + " / " + grant.tool().name() + "] " + grant.tool().description();
        }
        public Map<String, Object> getParameters() { return grant.tool().inputSchema(); }

        public Mono<ToolResultBlock> callAsync(ToolCallParam param) {
            return Mono.fromCallable(() -> invoke(param.getInput())).subscribeOn(Schedulers.boundedElastic());
        }

        private ToolResultBlock invoke(Map<String, Object> args) {
            var server = grant.access().server();
            var name = grant.tool().name();
            long start = System.nanoTime();
            String status = "FAILED";
            var call = trace.start("MCP", server.name()+" / "+name, RuntimeTrace.preview(args, grant));
            String preview = "调用失败，请检查服务状态、参数或认证配置";
            try {
                var client = clients.computeIfAbsent(server.id(), id -> McpConnection.open(grant.access()));
                var result = client.callTool(new McpSchema.CallToolRequest(name, args == null ? Map.of() : args));
                preview = RuntimeTrace.result(result, grant);
                if (Boolean.TRUE.equals(result.isError())) return ToolResultBlock.error("MCP 工具返回错误");
                // Some servers only populate structuredContent. AgentScope 2.0.5 reads the content blocks.
                var output = result.structuredContent() != null && (result.content() == null || result.content().isEmpty())
                        ? ToolResultBlock.text(McpJsonMapper.getDefault().writeValueAsString(result.structuredContent()))
                        : McpContentConverter.convertCallToolResult(result);
                status = "SUCCEEDED";
                return output;
            } catch (RuntimeException | IOException ex) {
                return ToolResultBlock.error("MCP 工具调用失败，请检查服务状态、参数或认证配置");
            } finally {
                call.end("SUCCEEDED".equals(status), preview);
                log.add(new Call(server.name(), name, status, Duration.ofNanos(System.nanoTime() - start).toMillis()));
            }
        }
    }

    @Override
    public void close() {
        for (var client : clients.values()) client.close();
    }
}
