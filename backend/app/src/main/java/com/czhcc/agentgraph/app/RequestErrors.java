package com.czhcc.agentgraph.app;

import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;
import com.czhcc.agentgraph.app.WorkflowCatalog.Problem;

@RestControllerAdvice(assignableTypes = {WorkflowController.class, ChatController.class})
class RequestErrors {
    @ExceptionHandler(Problem.class)
    ResponseEntity<Map<String, String>> problem(Problem ex) {
        return ResponseEntity.status(ex.status).body(Map.of("message", ex.getMessage()));
    }

    @ExceptionHandler(IllegalArgumentException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> invalid(IllegalArgumentException ex) {
        return Map.of("message", ex.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    Map<String, String> malformed() {
        return Map.of("message", "请检查请求格式和参数");
    }
}
