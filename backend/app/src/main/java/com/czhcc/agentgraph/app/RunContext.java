package com.czhcc.agentgraph.app;

import java.util.UUID;
import java.util.Map;

/** Immutable, server-bound values shared by all branches of one workflow turn. */
record RunContext(String query, String runId, String userId, UUID workflowId, UUID conversationId, int turnNumber,
                  Map<String,String> conversation) {
    static RunContext preview(String input, String id, String user, UUID workflowId) {
        return new RunContext(input, id, user, workflowId, null, 1, Map.of());
    }

    RunContext child(UUID childId) {
        return new RunContext(query, runId, userId, childId, conversationId, turnNumber, conversation);
    }
}
