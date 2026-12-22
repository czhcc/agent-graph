package com.czhcc.agentgraph.app;

import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;

// One channel per active turn. Slow readers skip superseded partial text, never block the agent.
// A new connection starts with all current steps, then only receives changed steps.
final class ChatStream implements GraphEngine.Observer {
    record Frame(List<GraphEngine.Step> steps, ChatStore.Message message) {}

    private final Map<String, GraphEngine.Step> steps = new LinkedHashMap<>();
    private final ChatStore store;
    private final UUID id;
    private ChatStore.Detail terminal;
    private long version;
    private boolean closed;

    ChatStream(ChatStore store, ChatStore.Job job) {
        this.store = store;
        id = job.message().id();
        if (job.resume() != null) for (var s : job.resume().trace()) steps.put(s.id(), s);
    }

    @Override public boolean streaming() { return true; }

    @Override
    public synchronized void live(GraphEngine.Step step) {
        if (closed) return;
        var current = steps.get(step.id());
        if (current == null || !"RUNNING".equals(current.status())) return;
        update(step);
    }

    private void update(GraphEngine.Step step) {
        steps.put(step.id(), step);
        version++;
        notifyAll();
    }

    @Override
    public void accept(GraphEngine.Step step) {
        List<GraphEngine.Step> snapshot;
        synchronized (this) {
            update(step);
            snapshot = List.copyOf(steps.values());
        }
        store.progress(id, snapshot, "", "RUNNING");
    }

    synchronized List<GraphEngine.Step> snapshot() { return List.copyOf(steps.values()); }

    synchronized void close(ChatStore.Detail result) {
        closed = true;
        terminal = result;
        notifyAll();
    }

    void follow(SseEmitter emitter) {
        var sent = new HashMap<String, GraphEngine.Step>();
        long cursor = -1;
        try {
            while (true) {
                Frame frame;
                synchronized (this) {
                    if (!closed && version == cursor) wait(10000);
                    if (closed) {
                        if (terminal == null) break;
                        frame = new Frame(terminal.steps(), terminal.message());
                    } else {
                        cursor = version;
                        var changes = new ArrayList<GraphEngine.Step>();
                        for (var s : steps.values()) {
                            if (sent.put(s.id(), s) != s) changes.add(s);
                        }
                        frame = new Frame(changes, null);
                    }
                }
                if (frame.message() == null && frame.steps().isEmpty()) {
                    emitter.send(SseEmitter.event().comment("live"));
                } else {
                    emitter.send(SseEmitter.event().name("turn").data(frame));
                }
                if (frame.message() != null) break;
                TimeUnit.MILLISECONDS.sleep(40);
            }
            emitter.complete();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | IllegalStateException disconnected) {
            // The servlet container owns disconnect cleanup. Execution continues independently.
        }
    }
}
