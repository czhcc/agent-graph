package com.czhcc.agentgraph.common;

import java.util.List;

/** Versioned wire format. Coordinates only affect layout. */
public record Workflow(int version, String name, List<Node> nodes, List<Edge> edges) {
    public enum Type { START, TEMPLATE, CONDITION, AGENT, END }
    public record Node(String id, Type type, String label, String value, double x, double y, java.util.UUID modelId) {}
    public record Edge(String source, String target, String branch) {}
}
