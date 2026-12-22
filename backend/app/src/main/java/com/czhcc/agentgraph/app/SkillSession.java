package com.czhcc.agentgraph.app;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.hook.Hook;
import io.agentscope.core.hook.HookEvent;
import io.agentscope.core.hook.ActingEvent;
import io.agentscope.core.hook.PreActingEvent;
import io.agentscope.core.hook.PostActingEvent;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.skill.SkillBox;
import io.agentscope.core.tool.Toolkit;
import reactor.core.publisher.Mono;

import java.util.*;

// A fresh native SkillBox for this node only. Do not expose a repository, host paths or code execution.
final class SkillSession implements Hook {
    static final String LOADER = "load_skill_through_path";
    record Load(String name, long version, String path, String status) {}

    private final Map<String, SkillCatalog.Selection> allowed = new HashMap<>();
    private final List<Load> loads;
    private final RuntimeTrace trace;
    private final Map<String, RuntimeTrace.Call> active = new java.util.concurrent.ConcurrentHashMap<>();

    SkillSession(List<SkillCatalog.Selection> skills, List<Load> loads, RuntimeTrace trace) {
        this.trace = trace;
        this.loads = loads;
        for (var item : skills) allowed.put(item.skill().getSkillId(), item);
    }

    void configure(ReActAgent.Builder builder, Toolkit toolkit) {
        var box = new SkillBox(toolkit);
        box.setAutoUploadSkill(false);
        allowed.values().forEach(item -> box.registerSkill(item.skill()));
        builder.skillBox(box).skillCodeExecutionEnabled(false).dynamicSkillsEnabled(false).hook(this);
    }

    @Override
    public <T extends HookEvent> Mono<T> onEvent(T event) {
        if (event instanceof ActingEvent acting && LOADER.equals(acting.getToolUse().getName())) {
            var args = acting.getToolUse().getInput();
            var id = Objects.toString(acting.getToolUse().getId(), "");
            var item = args == null ? null : allowed.get(args.get("skillId"));
            if (item != null) {
                String path = Objects.toString(args.get("path"), "");
                boolean known = path.equals("SKILL.md") || item.skill().getResources().containsKey(path);
                String label = item.skill().getName()+" v"+(item.version()+1)+" / "+(known ? path : "未知资源");
                if (event instanceof PreActingEvent) active.put(id, trace.start("SKILL", label, null));
                if (!(event instanceof PostActingEvent post)) return Mono.just(event);
                boolean success = known && post.getToolResult() != null && post.getToolResult().getState() == ToolResultState.SUCCESS;
                var call = active.remove(id);
                if (call == null) call = trace.start("SKILL", label, null);
                call.end(success, null);
                loads.add(new Load(item.skill().getName(), item.version(), known ? path : "未知资源",
                        success ? "SUCCEEDED" : "FAILED"));
            }
        }
        return Mono.just(event);
    }
}
