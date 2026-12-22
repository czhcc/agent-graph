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
    private final AgentCatalog agents;

    @org.springframework.beans.factory.annotation.Autowired
    AgentNode(ModelCatalog catalog, McpCatalog mcp, SkillCatalog skills, AgentCatalog agents,
              @Value("${agent.mode:demo}") String mode,
              @Value("${agent.base-url:https://api.openai.com/v1}") String url,
              @Value("${agent.api-key:}") String key,
              @Value("${agent.model:}") String modelName) {
        this.catalog = catalog;
        this.mcp = mcp;
        this.skills = skills;
        this.agents = agents;
        this.mode = mode;
        model = switch (mode) {
            case "demo" -> new DemoModel();
            case "openai" -> {
                if (key.isBlank() || modelName.isBlank() || url.isBlank()) {
                    throw new IllegalStateException("请设置 AGENT_API_KEY、AGENT_MODEL 和有效的 AGENT_BASE_URL");
                }
                yield OpenAIChatModel.builder().apiKey(key).baseUrl(url)
                        .modelName(modelName).httpTransport(ChatTransport.INSTANCE).stream(false).build();
            }
            default -> throw new IllegalStateException("AGENT_MODE 只支持 demo 或 openai");
        };
    }

    AgentNode(String mode, String url, String key, String modelName) {
        this(null, null, null, null, mode, url, key, modelName);
    }

    record Selection(String agentLabel, String prompt, ModelCatalog.Selection model,
                     List<McpCatalog.Grant> grants, List<SkillCatalog.Selection> skills) {}
    record Bindings(Map<String, Selection> byNode, String mode) {}

    record Direct(String name, String mode, Selection selection) {}

    Direct bindDirect(UUID id) {
        var profile = agents.resolve(id);
        return new Direct(profile.name(), profile.modelId() == null ? mode : "openai",
                select(profile, null, new HashMap<>(), new HashMap<>()));
    }

    private Selection select(AgentCatalog.View profile, Workflow.Node node,
                             Map<UUID, ModelCatalog.Selection> modelsById,
                             Map<UUID, SkillCatalog.Selection> skillsById) {
        var modelId = profile == null ? node.modelId() : profile.modelId();
        var tools = profile == null ? node.mcpTools() : profile.mcpTools();
        var skillIds = profile == null ? node.skillIds() : profile.skillIds();
        var prompt = profile == null ? node.value() : profile.systemPrompt();
        var label = profile == null ? null : profile.name() + " v" + (profile.version() + 1);
        var selected = modelId == null ? new ModelCatalog.Selection("系统默认 · " + model.getModelName(), model)
                : modelsById.computeIfAbsent(modelId, catalog::resolve);
        return new Selection(label, prompt, selected,
                tools.isEmpty() ? List.of() : mcp.grants(tools),
                skillIds.stream().map(id -> skillsById.computeIfAbsent(id, skills::resolve)).toList());
    }

    // Resolve each shared profile once per invocation, then give each node its own runtime.
    Bindings bind(Workflow flow) {
        var byNode = new HashMap<String, Selection>();
        var modelsById = new HashMap<UUID, ModelCatalog.Selection>();
        var skillsById = new HashMap<UUID, SkillCatalog.Selection>();
        var agentsById = new HashMap<UUID, AgentCatalog.View>();
        String effective = mode;
        for (var node : flow.nodes()) {
            if (!Set.of(Workflow.Type.AGENT, Workflow.Type.LLM, Workflow.Type.CLASSIFY,
                    Workflow.Type.EXTRACT, Workflow.Type.MCP).contains(node.type())) continue;
            if (node.type() == Workflow.Type.MCP) {
                byNode.put(node.id(), new Selection(null, "", null, mcp.grants(node.mcpTools()), List.of()));
                continue;
            }
            try {
                var profile = node.agentId() == null ? null : agentsById.computeIfAbsent(node.agentId(), agents::resolve);
                if ((profile == null ? node.modelId() : profile.modelId()) != null) effective = "openai";
                byNode.put(node.id(), select(profile, node, modelsById, skillsById));
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException("节点“" + node.label() + "”：" + ex.getMessage());
            }
        }
        return new Bindings(Map.copyOf(byNode), effective);
    }

    // One inference, no ReAct loop, tools or implicit chat history.
    String complete(Model selected, String prompt, String input) {
        var messages = List.of(Msg.builderForRole(MsgRole.SYSTEM).name("system").textContent(prompt).build(),
                Msg.builderForRole(MsgRole.USER).name("user").textContent(input).build());
        var answer = new StringBuilder();
        selected.stream(messages, List.of(), GenerateOptions.builder().build())
                .doOnNext(response -> {
                    if (response.getContent() == null) return;
                    for (var block : response.getContent()) if (block instanceof TextBlock text) answer.append(text.getText());
                    Variables.limit(answer.length());
                }).then().block(Duration.ofSeconds(45));
        if (answer.toString().isBlank()) throw new IllegalStateException();
        return answer.toString();
    }

    String mode() { return mode; }

    record Exchange(String question, String answer) {}

    String execute(Model selected, String prompt, String input, String session, List<Exchange> history) {
        return execute(selected, prompt, input, session, history, List.of(), List.of(), List.of(), List.of(), null);
    }

    String execute(Model selected, String prompt, String input, String session, List<Exchange> history,
                   List<McpCatalog.Grant> grants, List<McpTools.Call> calls,
                   List<SkillCatalog.Selection> selectedSkills, List<SkillSession.Load> loads, RuntimeTrace trace) {
        var context = RuntimeContext.builder().sessionId(session).userId("local").build();
        try (var tools = new McpTools(grants, calls, !selectedSkills.isEmpty(), trace)) {
            var builder = ReActAgent.builder().name("worker").sysPrompt(prompt)
                    .model(selected).toolkit(tools.toolkit()).maxIters(grants.isEmpty() && selectedSkills.isEmpty() ? 2 : 6);
            if (!selectedSkills.isEmpty()) new SkillSession(selectedSkills, loads, trace).configure(builder, tools.toolkit());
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
