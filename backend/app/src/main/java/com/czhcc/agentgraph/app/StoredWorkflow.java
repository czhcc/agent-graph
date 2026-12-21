package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ag_workflow")
class StoredWorkflow {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    UUID id;

    @Column(nullable = false, length = 80)
    String name;
    int currentRevision;
    boolean archived;
    Instant createdAt;
    Instant updatedAt;

    protected StoredWorkflow() {}

    StoredWorkflow(String name, Instant now) {
        this.name = name;
        currentRevision = 1;
        createdAt = updatedAt = now;
    }
}
