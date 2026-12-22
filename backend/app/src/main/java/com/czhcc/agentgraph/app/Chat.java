package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ag_chat")
class Chat {
    @Id UUID id;
    @Column(length = 80) String ownerName;
    UUID workflowId;
    Integer revision;
    @Column(length = 80) String workflowName;
    UUID agentId;
    @Column(length = 80) String agentName;
    @Column(length = 160) String title;
    int turnCount;
    @Column(columnDefinition = "text") String variableState;
    Instant updatedAt;

    protected Chat() {}

    Chat(String owner, WorkflowCatalog.Snapshot snapshot, String input) {
        this(owner, input);
        workflowId = snapshot.id();
        revision = snapshot.revision();
        workflowName = snapshot.workflow().name();
    }

    Chat(String owner, UUID agentId, String agentName, String input) {
        this(owner, input);
        this.agentId = agentId;
        this.agentName = agentName;
    }

    private Chat(String owner, String input) {
        id = UUID.randomUUID();
        ownerName = owner;
        title = input.strip().lines().findFirst().orElseThrow();
        title = title.substring(0, title.offsetByCodePoints(0, Math.min(48, title.codePointCount(0, title.length()))));
        updatedAt = Instant.now();
    }
}
