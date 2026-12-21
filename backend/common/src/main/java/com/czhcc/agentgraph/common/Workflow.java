package com.czhcc.agentgraph.common;

import java.util.List;
import java.util.UUID;

/** Versioned wire format. Coordinates only affect layout. */
public record Workflow(int version, String name, List<Node> nodes, List<Edge> edges) {
    public enum Type { START, TEMPLATE, CONDITION, AGENT, END }
    public record ToolRef(UUID serverId, String name) {}
    public record Node(String id, Type type, String label, String value, double x, double y,
                       UUID modelId, List<ToolRef> mcpTools, List<UUID> skillIds, UUID agentId) {
        public Node {
            if (skillIds == null) skillIds = List.of();
            if (mcpTools == null) mcpTools = List.of();
        }
    }
    public record Edge(String source, String target, String branch) {}
}
