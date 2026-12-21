package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;

@Service
@Transactional(readOnly = true)
class WorkflowCatalog {
    record Entry(UUID id, String name, int revision, boolean archived, Instant updatedAt) {
        Entry(StoredWorkflow w) { this(w.id, w.name, w.currentRevision, w.archived, w.updatedAt); }
    }
    record Page<T>(List<T> items, boolean hasNext) {}
    record Snapshot(UUID id, int revision, Workflow workflow, String note,
                    Integer restoredFrom, Instant createdAt) {}
    record Save(Workflow workflow, Integer expectedRevision, String note) {}
    record Change(int expectedRevision, String note) {}

    static final class Problem extends RuntimeException {
        final HttpStatus status;
        Problem(HttpStatus status, String message) {
            super(message);
            this.status = status;
        }
    }

    private final WorkflowRepository workflows;
    private final RevisionRepository revisions;
    private final GraphEngine engine;
    private final ObjectMapper mapper;

    WorkflowCatalog(WorkflowRepository workflows, RevisionRepository revisions,
                    GraphEngine engine, ObjectMapper mapper) {
        this.workflows = workflows;
        this.revisions = revisions;
        this.engine = engine;
        this.mapper = mapper;
    }

    Page<Entry> list(boolean archived, int page) {
        var entries = workflows.findByArchivedOrderByUpdatedAtDescIdAsc(archived, PageRequest.of(page, 20));
        return new Page<>(entries.stream().map(Entry::new).toList(), entries.hasNext());
    }

    Page<RevisionRepository.Summary> history(UUID id, int page) {
        head(id);
        var entries = revisions.findByWorkflowIdOrderByRevisionDesc(id, PageRequest.of(page, 20));
        return new Page<>(entries.getContent(), entries.hasNext());
    }

    Snapshot read(UUID id, Integer revision) {
        int number = revision == null ? head(id).currentRevision : revision;
        var row = revisions.findByWorkflowIdAndRevision(id, number)
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "找不到指定的工作流版本"));
        return snapshot(row);
    }

    @Transactional
    public Snapshot create(Save request) {
        require(request.expectedRevision() == null, "新建时请省略 expectedRevision");
        engine.validate(request.workflow());
        var head = workflows.save(new StoredWorkflow(request.workflow().name(), now()));
        return insert(head, request.workflow(), request.note(), null);
    }

    @Transactional
    public Snapshot save(UUID id, Save request) {
        engine.validate(request.workflow());
        var head = lock(id, request.expectedRevision(), false);
        var previous = read(id, head.currentRevision);
        if (previous.workflow().equals(request.workflow())) return previous;
        return append(head, request.workflow(), request.note(), null);
    }

    @Transactional
    public Snapshot restore(UUID id, int revision, Change request) {
        var head = lock(id, request.expectedRevision(), false);
        var source = read(id, revision);
        require(revision < head.currentRevision, "已是当前版本");
        engine.validate(source.workflow());
        return append(head, source.workflow(), request.note(), revision);
    }

    @Transactional
    public Entry archive(UUID id, int expectedRevision, boolean archived) {
        var head = lock(id, expectedRevision, !archived);
        head.archived = archived;
        head.updatedAt = now();
        return new Entry(head);
    }

    private StoredWorkflow head(UUID id) {
        return workflows.findById(id).orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "工作流不存在"));
    }

    // Lock one workflow before comparing and advancing the head. The head and
    // its immutable snapshot commit together, including during a restore.
    private StoredWorkflow lock(UUID id, Integer expected, boolean archived) {
        require(expected != null && expected > 0, "请提供有效的 expectedRevision");
        var head = workflows.findLockedById(id)
                .orElseThrow(() -> new Problem(HttpStatus.NOT_FOUND, "工作流不存在"));
        if (head.archived != archived || head.currentRevision != expected) {
            throw new Problem(HttpStatus.CONFLICT, "工作流状态已变化，当前为 V" + head.currentRevision
                    + (head.archived ? "（已归档）" : "") + "。请重新打开或将草稿另存为新工作流。");
        }
        return head;
    }

    private Snapshot append(StoredWorkflow head, Workflow flow, String note, Integer source) {
        head.currentRevision++;
        head.name = flow.name();
        head.updatedAt = now();
        return insert(head, flow, note, source);
    }

    private Snapshot insert(StoredWorkflow head, Workflow flow, String note, Integer source) {
        String description = note == null ? "" : note.strip();
        require(description.length() <= 240, "版本说明不能超过 240 个字符");
        var row = new WorkflowRevision(head, mapper.writeValueAsString(flow), description, source);
        for (var node : flow.nodes()) {
            if (node.agentId() != null) row.agentIds.add(node.agentId());
            if (node.modelId() != null) row.modelIds.add(node.modelId());
            row.skillIds.addAll(node.skillIds());
            for (var ref : node.mcpTools()) row.mcpServerIds.add(ref.serverId());
        }
        return snapshot(revisions.save(row));
    }

    private Snapshot snapshot(WorkflowRevision row) {
        return new Snapshot(row.workflowId, row.revision, mapper.readValue(row.definition, Workflow.class),
                row.note, row.restoredFrom, row.createdAt);
    }

    private static Instant now() { return Instant.now().truncatedTo(ChronoUnit.MICROS); }
}
