package com.czhcc.agentgraph.app;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.Principal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.UUID;

@RestController
@RequestMapping("/api/chats")
class ChatController {
    record Start(UUID workflowId, int revision, String input) {}
    record Send(int expectedTurn, String input) {}
    record Accepted(ChatStore.Summary chat, ChatStore.Message message) {}

    private final ChatStore store;
    private final GraphEngine engine;
    private final TaskExecutor executor;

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

    @GetMapping("/{id}/turns/{turnId}")
    ChatStore.Detail detail(Principal user, @PathVariable UUID id, @PathVariable UUID turnId) {
        return store.detail(user.getName(), id, turnId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted create(Principal user, @RequestBody Start start) {
        return submit(store.create(user.getName(), start.workflowId(), start.revision(), start.input()));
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
        // The message has committed before the worker starts, so polling and refresh are safe.
        executor.execute(() -> execute(job));
        return new Accepted(job.chat(), job.message());
    }

    private void execute(ChatStore.Job job) {
        var trace = new LinkedHashMap<String,GraphEngine.Step>();
        if (job.resume()!=null) for (var s : job.resume().trace()) trace.put(s.id(),s);
        var id = job.message().id();
        try {
            var result = engine.run(job.workflow(), job.message().question(), id.toString(), job.context(), job.bindings(), step -> {
                trace.put(step.id(),step);
                store.progress(id,new ArrayList<>(trace.values()),"","RUNNING");
            },job.resume());
            store.progress(id,result.steps(),result.output(),result.waiting() ? "WAITING" : "SUCCEEDED");
        } catch (GraphEngine.ExecutionFailure error) {
            store.progress(id, new ArrayList<>(trace.values()), error.getMessage(), "FAILED");
        } catch (RuntimeException error) {
            store.progress(id, new ArrayList<>(trace.values()), "执行失败，请检查工作流配置。", "FAILED");
        }
    }
}
