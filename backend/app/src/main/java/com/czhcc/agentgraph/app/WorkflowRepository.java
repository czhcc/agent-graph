package com.czhcc.agentgraph.app;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.repository.Repository;

interface WorkflowRepository extends Repository<StoredWorkflow, UUID> {
    StoredWorkflow save(StoredWorkflow workflow);
    Optional<StoredWorkflow> findById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<StoredWorkflow> findLockedById(UUID id);

    Slice<StoredWorkflow> findByArchivedOrderByUpdatedAtDescIdAsc(boolean archived, Pageable page);
}
