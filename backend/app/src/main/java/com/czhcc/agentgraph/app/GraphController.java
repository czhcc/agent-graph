package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class GraphController {
    record RunRequest(Workflow workflow, String input) {}

    private final GraphEngine engine;
    private final AgentNode agent;

    GraphController(GraphEngine engine, AgentNode agent) {
        this.engine = engine;
        this.agent = agent;
    }

    @GetMapping("/runtime")
    Map<String, String> runtime() {
        return Map.of("mode", agent.mode());
    }

    @PostMapping("/workflows/validate")
    Map<String, Boolean> validate(@RequestBody Workflow workflow) {
        engine.validate(workflow);
        return Map.of("valid", true);
    }

    @PostMapping("/runs")
    GraphEngine.Result run(@RequestBody RunRequest request) {
        return engine.run(request.workflow(), request.input());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException ex) {
        return Map.of("message", ex.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> malformed() {
        return Map.of("message", "JSON 格式或节点字段无效");
    }

    @ExceptionHandler(GraphEngine.ExecutionFailure.class)
    @ResponseStatus(HttpStatus.BAD_GATEWAY)
    Map<String, String> failed(GraphEngine.ExecutionFailure ex) {
        return Map.of("message", ex.getMessage());
    }
}
