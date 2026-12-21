package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow;
import java.util.*;
import java.security.Principal;
import java.time.Instant;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class GraphController {
    record RunRequest(Workflow workflow, String input) {}

    // Preview checkpoints are transient. Chat checkpoints live in the database.
    private record Preview(String owner, RunRequest request, GraphEngine.Result result, Instant expires) {}
    private final Map<String,Preview> previews = new LinkedHashMap<>();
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
    GraphEngine.Result run(Principal owner,@RequestBody RunRequest request) {
        return checkpoint(owner,request,engine.run(request.workflow(),request.input()));
    }

    private synchronized GraphEngine.Result checkpoint(Principal user,RunRequest request,GraphEngine.Result result) {
        previews.values().removeIf(p -> p.expires.isBefore(Instant.now()));
        if (result.waiting()) {
            if (previews.size()>=32) previews.remove(previews.keySet().iterator().next());
            previews.put(result.runId(),new Preview(user.getName(),request,result,Instant.now().plusSeconds(900)));
        }
        return result;
    }

    @PostMapping("/runs/{id}/resume")
    GraphEngine.Result resume(Principal owner,@PathVariable String id,@RequestBody ChatController.Reply answer) {
        Preview preview;
        GraphEngine.Resume resume;
        synchronized (this) {
            preview = previews.get(id);
            WorkflowValidator.require(preview!=null && preview.owner.equals(owner.getName()) &&
                    preview.expires.isAfter(Instant.now()),"试运行已结束或过期，请重新运行");
            resume = GraphEngine.Resume.forNode(preview.result.steps(),answer.nodeId(),answer.reply());
            previews.remove(id);
        }
        var request = preview.request;
        return checkpoint(owner,request,engine.run(request.workflow(),request.input(),id,List.of(),null,s -> {},resume));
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
