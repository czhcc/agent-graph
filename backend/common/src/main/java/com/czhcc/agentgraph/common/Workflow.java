package com.czhcc.agentgraph.common;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Versioned wire format. Coordinates only affect layout. */
public record Workflow(int version, String name, List<Node> nodes, List<Edge> edges, List<Variable> variables) {
    public Workflow(int version, String name, List<Node> nodes, List<Edge> edges) {
        this(version, name, nodes, edges, List.of());
    }
    public Workflow {
        if (variables == null) variables = List.of();
    }
    public record Variable(String scope, String name, String type, String defaultValue, String description) {
        public String key() { return scope + "." + name; }
    }
    public record Assignment(String target, String operation, String value) {}
    public enum Type { START, END, AGENT, LLM, CLASSIFY, EXTRACT, KNOWLEDGE, DOCUMENT,
        CONDITION, LOOP, ITERATE, PARALLEL, JOIN, ASSIGN, AGGREGATE, TEMPLATE, LIST,
        MCP, HTTP, CODE, INPUT, OUTPUT, APPROVAL, SUBFLOW }
    public record ToolRef(UUID serverId, String name) {}
    public record Node(String id, Type type, String label, String value, double x, double y,
                       UUID modelId, List<ToolRef> mcpTools, List<UUID> skillIds, UUID agentId,
                       Map<String, String> config, List<Assignment> assignments) {
        public Node(String id, Type type, String label, String value, double x, double y,
                    UUID modelId, List<ToolRef> mcpTools, List<UUID> skillIds, UUID agentId, Map<String,String> config) {
            this(id,type,label,value,x,y,modelId,mcpTools,skillIds,agentId,config,List.of());
        }
        public String option(String key) { return config.getOrDefault(key, ""); }
        public String text() { return value == null ? "" : value; }
        public Node {
            if (assignments == null) assignments = List.of();
            if (config == null) config = Map.of();
            if (skillIds == null) skillIds = List.of();
            if (mcpTools == null) mcpTools = List.of();
        }
    }
    public record Edge(String source, String target, String branch) {}
}
