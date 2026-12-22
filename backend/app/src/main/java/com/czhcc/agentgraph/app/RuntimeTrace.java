package com.czhcc.agentgraph.app;

import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.*;
import io.modelcontextprotocol.spec.McpSchema;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static com.czhcc.agentgraph.app.Variables.JSON;

/** Per-invocation timeline. Only public text blocks are streamed, never prompts or reasoning. */
final class RuntimeTrace {
    record Event(String kind, String name, String status, long elapsedMs, String arguments, String result,
                 Integer inputTokens, Integer outputTokens) {
        Event settled() {
            return status.equals("RUNNING") ? new Event(kind, name, "FAILED", elapsedMs, arguments, null, null, null) : this;
        }
    }

    private final GraphEngine.Step node;
    private final GraphEngine.Observer observer;
    private final long started = System.nanoTime();
    private final List<Event> events = new ArrayList<>();
    private final StringBuilder text = new StringBuilder();
    private int remaining = 32768;
    private boolean finished;

    RuntimeTrace(GraphEngine.Step node, GraphEngine.Observer observer) {
        this.node = node;
        this.observer = observer;
    }

    final class Call {
        private final int index;
        private final long begin = System.nanoTime();
        private ChatUsage usage;

        Call(int index) { this.index = index; }

        void chunk(ChatResponse part) {
            synchronized (RuntimeTrace.this) {
                if (finished) return;
                if (part.getUsage() != null) usage = part.getUsage();
                if (part.getContent() == null) return;
                for (var block : part.getContent()) {
                    if (block instanceof TextBlock piece && piece.getText() != null) {
                        text.append(piece.getText());
                        Variables.limit(text.length());
                    }
                }
                publish();
            }
        }

        void end(boolean ok, String result) {
            synchronized (RuntimeTrace.this) {
                var event = events.get(index);
                if (finished || !event.status.equals("RUNNING")) return;
                events.set(index, new Event(event.kind, event.name, ok ? "SUCCEEDED" : "FAILED",
                        elapsed(begin), event.arguments, clip(result),
                        usage == null ? null : usage.getInputTokens(), usage == null ? null : usage.getOutputTokens()));
                publish();
            }
        }
    }

    synchronized Call start(String kind, String name, String args) {
        var call = new Call(events.size());
        if (kind.equals("MODEL")) text.setLength(0);
        events.add(new Event(kind, name, "RUNNING", 0, clip(args), null, null, null));
        publish();
        return call;
    }

    private String clip(String value) {
        if (value == null) return null;
        int length = Math.min(Math.min(4096, remaining), value.length());
        if (length > 0 && Character.isHighSurrogate(value.charAt(length-1))) length--;
        remaining -= length;
        return length == value.length() ? value : value.substring(0, length) + "…（已截断）";
    }

    private static long elapsed(long start) { return Duration.ofNanos(System.nanoTime() - start).toMillis(); }

    private void publish() {
        if (finished || !observer.streaming()) return;
        observer.live(new GraphEngine.Step(node.id(), node.label(), node.type(), node.input(), text.toString(), "",
                elapsed(started), "RUNNING", node.model(), List.of(), List.of(), node.agent(), List.copyOf(events)));
    }

    synchronized List<Event> finish() {
        finished = true;
        return events.stream().map(Event::settled).toList();
    }

    Model observe(Model delegate) {
        if (!observer.streaming()) return delegate;
        return new Model() {
            @Override public String getModelName() { return delegate.getModelName(); }
            @Override public int getContextWindowSize() { return delegate.getContextWindowSize(); }
            @Override public boolean supportsNativeStructuredOutput() { return delegate.supportsNativeStructuredOutput(); }
            @Override public boolean supportsNativeStructuredOutputWithTools() { return delegate.supportsNativeStructuredOutputWithTools(); }
            @Override public boolean supportsToolChoiceSpecific() { return delegate.supportsToolChoiceSpecific(); }

            @Override public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                var streaming = GenerateOptions.mergeOptions(GenerateOptions.builder().stream(true).build(), options);
                return Flux.defer(() -> {
                    var call = start("MODEL", getModelName(), null);
                    return Flux.defer(() -> delegate.stream(messages, tools, streaming))
                            .switchIfEmpty(Flux.error(new IllegalStateException("模型未返回数据")))
                            .doOnNext(call::chunk)
                            .doOnComplete(() -> call.end(true, null))
                            .doOnError(ex -> call.end(false, null))
                            .doOnCancel(() -> call.end(false, null));
                });
            }
        };
    }

    private static final Pattern SECRET = Pattern.compile(
            "(?i)(password|passwd|secret|token|api[-_]?key|authorization|cookie|credential|private[-_]?key|密钥|密码|令牌)");
    private static final Pattern INLINE = Pattern.compile(
            "(?i)((?:bearer|basic)\\s+|(?:api[-_]?key|password|passwd|secret|token|authorization|cookie|密钥|密码|令牌)"
            + "[\"']?\\s*[:=：]\\s*(?:(?:bearer|basic)\\s+)?)(?:\"[^\"]*\"|'[^']*'|[^\\s,;&]+)");

    private static Object redact(Object value, String token, int depth) {
        if (depth > 10) return "…";
        if (value instanceof Map<?,?> map) {
            Map<String,Object> result = new LinkedHashMap<>();
            map.forEach((k,v) -> result.put(String.valueOf(k), SECRET.matcher(String.valueOf(k)).find()
                    ? "[已隐藏]" : redact(v, token, depth+1)));
            return result;
        }
        if (value instanceof List<?> list) return list.stream().map(v -> redact(v, token, depth+1)).toList();
        if (value instanceof String s) {
            if (token != null && !token.isEmpty()) s = s.replace(token, "[已隐藏]");
            if (s.stripLeading().startsWith("{") || s.stripLeading().startsWith("[")) {
                try { return redact(JSON.readValue(s, Object.class), token, depth+1); }
                catch (RuntimeException ignored) { /* plain text */ }
            }
            return INLINE.matcher(s).replaceAll("$1[已隐藏]");
        }
        return value;
    }

    static String preview(Object value, McpCatalog.Grant grant) {
        try {
            Object safe = redact(value, grant.access().token(), 0);
            return safe instanceof String text ? text : JSON.writerWithDefaultPrettyPrinter().writeValueAsString(safe);
        } catch (RuntimeException ignored) { return "无法展示此内容"; }
    }

    static String result(McpSchema.CallToolResult result, McpCatalog.Grant grant) {
        if (result.structuredContent() != null) return preview(result.structuredContent(), grant);
        if (result.content() == null) return "";
        return result.content().stream().map(block -> block instanceof McpSchema.TextContent text
                ? preview(text.text(), grant) : "（非文本内容）").collect(Collectors.joining("\n"));
    }
}
