package com.czhcc.agentgraph.common;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Versioned wire format. Coordinates only affect layout. */
public record Workflow(int version, String name, List<Node> nodes, List<Edge> edges) {
    public enum Type { START, END, AGENT, LLM, CLASSIFY, EXTRACT, KNOWLEDGE, DOCUMENT,
        CONDITION, LOOP, ITERATE, PARALLEL, JOIN, ASSIGN, AGGREGATE, TEMPLATE, LIST,
        MCP, HTTP, CODE, INPUT, OUTPUT, APPROVAL, SUBFLOW }
    public record ToolRef(UUID serverId, String name) {}
    public record Node(String id, Type type, String label, String value, double x, double y,
                       UUID modelId, List<ToolRef> mcpTools, List<UUID> skillIds, UUID agentId,
                       Map<String, String> config) {
        public String option(String key) { return config.getOrDefault(key, ""); }
        public String text() { return value == null ? "" : value; }
        public Node {
            if (config == null) config = Map.of();
            if (skillIds == null) skillIds = List.of();
            if (mcpTools == null) mcpTools = List.of();
        }
    }
    public record Edge(String source, String target, String branch) {}
}
