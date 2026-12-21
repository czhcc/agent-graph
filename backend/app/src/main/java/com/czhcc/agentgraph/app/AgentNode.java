package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.*;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import java.time.Duration;
import java.util.List;
import java.util.ArrayList;
import io.agentscope.core.message.MsgRole;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;

@Component
final class AgentNode {
    private final Model model;
    private final String mode;

    AgentNode(@Value("${agent.mode:demo}") String mode,
              @Value("${agent.base-url:https://api.openai.com/v1}") String url,
              @Value("${agent.api-key:}") String key,
              @Value("${agent.model:}") String modelName) {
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

    String mode() { return mode; }

    record Exchange(String question, String answer) {}

    String execute(Workflow.Node node, String input, String runId, List<Exchange> history) {
        var context = RuntimeContext.builder().sessionId(runId + "-" + node.id()).userId("local").build();
        try (var agent = ReActAgent.builder().name("worker").sysPrompt(node.value())
                .model(model).maxIters(2).build()) {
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
