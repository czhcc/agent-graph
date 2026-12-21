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
    int revision;
    @Column(length = 80) String workflowName;
    @Column(length = 160) String title;
    int turnCount;
    Instant updatedAt;

    protected Chat() {}

    Chat(String owner, WorkflowCatalog.Snapshot snapshot, String input) {
        id = UUID.randomUUID();
        ownerName = owner;
        workflowId = snapshot.id();
        revision = snapshot.revision();
        workflowName = snapshot.workflow().name();
        title = input.strip().lines().findFirst().orElseThrow();
        title = title.substring(0, title.offsetByCodePoints(0, Math.min(48, title.codePointCount(0, title.length()))));
        updatedAt = Instant.now();
    }
}
