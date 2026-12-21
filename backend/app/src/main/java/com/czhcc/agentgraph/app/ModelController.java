package com.czhcc.agentgraph.app;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/models")
class ModelController {
    record Delete(Long expectedVersion) {}

    private final ModelCatalog models;
    private final AgentNode agent;

    ModelController(ModelCatalog models, AgentNode agent) {
        this.models = models;
        this.agent = agent;
    }

    @GetMapping
    List<ModelCatalog.View> list() {
        return models.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    ModelCatalog.View create(@RequestBody ModelCatalog.Edit request) {
        return models.save(null, request);
    }

    @PostMapping("/{id}")
    ModelCatalog.View update(@PathVariable UUID id, @RequestBody ModelCatalog.Edit request) {
        return models.save(id, request);
    }

    @PostMapping("/{id}/delete")
    Map<String, Boolean> delete(@PathVariable UUID id, @RequestBody Delete request) {
        models.delete(id, request.expectedVersion());
        return Map.of("deleted", true);
    }

    @PostMapping("/{id}/test")
    Map<String, Long> test(@PathVariable UUID id) {
        var selected = models.resolve(id);
        long start = System.nanoTime();
        try {
            agent.execute(selected.model(), "Reply with OK only.", "ping", UUID.randomUUID().toString(), List.of());
            return Map.of("elapsedMs", Duration.ofNanos(System.nanoTime() - start).toMillis());
        } catch (RuntimeException ex) {
            throw new WorkflowCatalog.Problem(HttpStatus.BAD_GATEWAY, "连接测试失败，请检查服务地址、模型标识、密钥和网络");
        }
    }
}
