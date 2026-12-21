package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.*;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.time.Duration;
import java.util.*;
import io.agentscope.core.message.MsgRole;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

@Component
final class AgentNode {
    private final Model model;
    private final String mode;
    private final ModelCatalog catalog;
    private final McpCatalog mcp;
    private final SkillCatalog skills;

    @org.springframework.beans.factory.annotation.Autowired
    AgentNode(ModelCatalog catalog, McpCatalog mcp, SkillCatalog skills, @Value("${agent.mode:demo}") String mode,
              @Value("${agent.base-url:https://api.openai.com/v1}") String url,
              @Value("${agent.api-key:}") String key,
              @Value("${agent.model:}") String modelName) {
        this.catalog = catalog;
        this.mcp = mcp;
        this.skills = skills;
        this.mode = mode;
        model = switch (mode) {
            case "demo" -> new DemoModel();
            case "openai" -> {
                if (key.isBlank() || modelName.isBlank() || url.isBlank()) {
                    throw new IllegalStateException("请设置 AGENT_API_KEY、AGENT_MODEL 和有效的 AGENT_BASE_URL");
                }
                yield OpenAIChatModel.builder().apiKey(key).baseUrl(url)
                        .modelName(modelName).stream(false).build();
            }
            default -> throw new IllegalStateException("AGENT_MODE 只支持 demo 或 openai");
        };
    }

    AgentNode(String mode, String url, String key, String modelName) {
        this(null, null, null, mode, url, key, modelName);
    }

    record Bindings(Map<String, ModelCatalog.Selection> byNode, String mode,
                    Map<String, List<McpCatalog.Grant>> grants,
                    Map<String, List<SkillCatalog.Selection>> skills) {}

    // Share a selection within this run only. Later edits take effect on the next invocation.
    Bindings bind(Workflow flow) {
        var byNode = new HashMap<String, ModelCatalog.Selection>();
        var byId = new HashMap<UUID, ModelCatalog.Selection>();
        var grants = new HashMap<String, List<McpCatalog.Grant>>();
        var selected = new HashMap<String, List<SkillCatalog.Selection>>();
        var resolved = new HashMap<UUID, SkillCatalog.Selection>();
        String effective = mode;
        for (var node : flow.nodes()) {
            if (node.type() != Workflow.Type.AGENT) continue;
            try {
                if (!node.skillIds().isEmpty()) {
                    selected.put(node.id(), node.skillIds().stream()
                            .map(id -> resolved.computeIfAbsent(id, skills::resolve)).toList());
                }
                if (!node.mcpTools().isEmpty()) grants.put(node.id(), mcp.grants(node.mcpTools()));
                if (node.modelId() == null) {
                    byNode.put(node.id(), new ModelCatalog.Selection("系统默认 · " + model.getModelName(), model));
                } else {
                    effective = "openai";
                    byNode.put(node.id(), byId.computeIfAbsent(node.modelId(), catalog::resolve));
                }
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("节点“" + node.label() + "”：" + ex.getMessage());
            }
        }
        return new Bindings(Map.copyOf(byNode), effective, Map.copyOf(grants), Map.copyOf(selected));
    }

    String mode() { return mode; }

    record Exchange(String question, String answer) {}

    String execute(Model selected, String prompt, String input, String session, List<Exchange> history) {
        return execute(selected, prompt, input, session, history, List.of(), List.of(), List.of(), List.of());
    }

    String execute(Model selected, String prompt, String input, String session, List<Exchange> history,
                   List<McpCatalog.Grant> grants, List<McpTools.Call> calls,
                   List<SkillCatalog.Selection> selectedSkills, List<SkillSession.Load> loads) {
        var context = RuntimeContext.builder().sessionId(session).userId("local").build();
        try (var tools = new McpTools(grants, calls, !selectedSkills.isEmpty())) {
            var builder = ReActAgent.builder().name("worker").sysPrompt(prompt)
                    .model(selected).toolkit(tools.toolkit()).maxIters(grants.isEmpty() && selectedSkills.isEmpty() ? 2 : 6);
            if (!selectedSkills.isEmpty()) new SkillSession(selectedSkills, loads).configure(builder, tools.toolkit());
            try (var agent = builder.build()) {
                return respond(agent, input, history, context);
            }
        }
    }

    private String respond(ReActAgent agent, String input, List<Exchange> history, RuntimeContext context) {
        var messages = new ArrayList<Msg>();
        for (var past : history) {
            messages.add(Msg.builderForRole(MsgRole.USER).name("user").textContent(past.question()).build());
            messages.add(Msg.builderForRole(MsgRole.ASSISTANT).name("worker").textContent(past.answer()).build());
        }
        messages.add(Msg.builderForRole(MsgRole.USER).name("user").textContent(input).build());
        Msg answer = agent.call(messages, context).block(Duration.ofSeconds(45));
        if (answer == null || answer.getTextContent() == null || answer.getTextContent().isBlank()) {
            throw new IllegalStateException("模型未返回文本");
        }
        return answer.getTextContent();
    }

    // Keeps the real ReAct execution path, replacing only the outbound model request.
    private static final class DemoModel implements Model {
        @Override public String getModelName() { return "offline-echo"; }

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            String text = "【演示回显】" + messages.getLast().getTextContent();
            return Flux.just(ChatResponse.builder().finishReason("stop")
                    .content(List.of(TextBlock.builder().text(text).build())).build());
        }
    }
}
