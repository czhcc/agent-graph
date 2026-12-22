package com.czhcc.agentgraph.app;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.MediaType;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/chats")
class ChatController {
    record Start(UUID workflowId, Integer revision, UUID agentId, String input) {}
    record Send(int expectedTurn, String input) {}
    record Delete(int expectedTurn) {}
    record Accepted(ChatStore.Summary chat, ChatStore.Message message) {}

    private final ChatStore store;
    private final GraphEngine engine;
    private final TaskExecutor executor;
    private final ConcurrentHashMap<UUID, ChatStream> streams = new ConcurrentHashMap<>();

    ChatController(ChatStore store, GraphEngine engine, @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.store = store;
        this.engine = engine;
        this.executor = executor;
    }

    @GetMapping
    WorkflowCatalog.Page<ChatStore.Summary> list(Principal user, @RequestParam(defaultValue = "0") int page) {
        return store.list(user.getName(), page);
    }

    @GetMapping("/{id}")
    ChatStore.History history(Principal user, @PathVariable UUID id, @RequestParam(required = false) Integer before) {
        return store.history(user.getName(), id, before);
    }

    @PostMapping("/{id}/delete")
    Map<String, Boolean> delete(Principal user, @PathVariable UUID id, @RequestBody Delete request) {
        store.delete(user.getName(), id, request.expectedTurn());
        return Map.of("deleted", true);
    }

    @GetMapping("/{id}/turns/{turnId}")
    ChatStore.Detail detail(Principal user, @PathVariable UUID id, @PathVariable UUID turnId) {
        return store.detail(user.getName(), id, turnId);
    }

    @GetMapping(value = "/{id}/turns/{turnId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    SseEmitter events(Principal user, @PathVariable UUID id, @PathVariable UUID turnId,
                      HttpServletResponse response) throws java.io.IOException {
        // Authorize both IDs before subscribing. Capture the channel before the DB read
        // so a concurrent completion is available either in the channel or on disk.
        var stream = streams.get(turnId);
        var detail = store.detail(user.getName(), id, turnId);
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("X-Accel-Buffering", "no");
        var emitter = new SseEmitter(180000L);
        if (stream == null || !"RUNNING".equals(detail.message().status())) {
            emitter.send(SseEmitter.event().name("turn").data(detail));
            emitter.complete();
        } else {
            Thread worker = Thread.ofVirtual().unstarted(() -> stream.follow(emitter));
            emitter.onCompletion(worker::interrupt);
            worker.start();
        }
        return emitter;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted create(Principal user, @RequestBody Start start) {
        return submit(store.create(user.getName(), start.workflowId(), start.revision(), start.agentId(), start.input()));
    }

    @PostMapping("/{id}/turns")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted send(Principal user, @PathVariable UUID id, @RequestBody Send send) {
        return submit(store.append(user.getName(), id, send.expectedTurn(), send.input()));
    }

    record Reply(String nodeId, String reply) {}

    @PostMapping("/{id}/turns/{turnId}/resume")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted resume(Principal user, @PathVariable UUID id, @PathVariable UUID turnId, @RequestBody Reply reply) {
        return submit(store.resume(user.getName(),id,turnId,reply.nodeId(),reply.reply()));
    }

    private Accepted submit(ChatStore.Job job) {
        var stream = new ChatStream(store, job);
        streams.put(job.message().id(), stream);
        executor.execute(() -> execute(job, stream));
        return new Accepted(job.chat(), job.message());
    }

    private void execute(ChatStore.Job job, ChatStream stream) {
        var id = job.message().id();
        ChatStore.Detail terminal = null;
        try {
            var result = job.task().run(engine, stream);
            terminal = store.progress(id, result.steps(), result.output(), result.waiting() ? "WAITING" : "SUCCEEDED");
        } catch (GraphEngine.ExecutionFailure error) {
            terminal = store.progress(id, stream.snapshot(), error.getMessage(), "FAILED");
        } catch (RuntimeException error) {
            terminal = store.progress(id, stream.snapshot(), "执行失败，请检查对话配置。", "FAILED");
        } finally {
            stream.close(terminal);
            streams.remove(id, stream);
        }
    }
}
