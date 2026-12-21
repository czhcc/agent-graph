package com.czhcc.agentgraph.app;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.repository.Repository;

interface RevisionRepository extends Repository<WorkflowRevision, UUID> {
    record Summary(int revision, String name, String note, Integer restoredFrom, Instant createdAt) {}

    WorkflowRevision save(WorkflowRevision revision);
    Optional<WorkflowRevision> findByWorkflowIdAndRevision(UUID workflowId, int revision);

    // History pages exclude the graph payload, which can contain long prompts.
    Slice<Summary> findByWorkflowIdOrderByRevisionDesc(UUID workflowId, Pageable page);
}
