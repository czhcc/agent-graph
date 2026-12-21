package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "ag_workflow_revision")
class WorkflowRevision {
    @Id @GeneratedValue(strategy = GenerationType.UUID)
    UUID id;

    UUID workflowId;
    int revision;
    @Column(nullable = false, length = 80)
    String name;
    @Column(nullable = false, columnDefinition = "text")
    String definition;
    @Column(nullable = false, length = 240)
    String note;
    Integer restoredFrom;
    Instant createdAt;

    @ElementCollection
    @CollectionTable(name = "ag_revision_model", joinColumns = @JoinColumn(name = "revision_id"))
    @Column(name = "model_id")
    Set<UUID> modelIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "ag_revision_mcp", joinColumns = @JoinColumn(name = "revision_id"))
    @Column(name = "server_id")
    Set<UUID> mcpServerIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "ag_revision_skill", joinColumns = @JoinColumn(name = "revision_id"))
    @Column(name = "skill_id")
    Set<UUID> skillIds = new HashSet<>();

    @ElementCollection
    @CollectionTable(name = "ag_revision_agent", joinColumns = @JoinColumn(name = "revision_id"))
    @Column(name = "agent_id")
    Set<UUID> agentIds = new HashSet<>();

    protected WorkflowRevision() {}

    WorkflowRevision(StoredWorkflow head, String definition, String note, Integer restoredFrom) {
        workflowId = head.id;
        revision = head.currentRevision;
        name = head.name;
        this.definition = definition;
        this.note = note;
        this.restoredFrom = restoredFrom;
        createdAt = head.updatedAt;
    }
}
