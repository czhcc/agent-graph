package com.czhcc.agentgraph.app;

import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.*;

import static com.czhcc.agentgraph.app.WorkflowCatalog.*;

@RestController
@RequestMapping("/api/workflows")
class WorkflowController {
    private final WorkflowCatalog catalog;

    WorkflowController(WorkflowCatalog catalog) {
        this.catalog = catalog;
    }

    @GetMapping
    Page<Entry> list(@RequestParam(defaultValue = "false") boolean archived,
                     @RequestParam(defaultValue = "0") int page) {
        return catalog.list(archived, page);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Snapshot create(@RequestBody Save request) {
        return catalog.create(request);
    }

    @GetMapping("/{id}")
    Snapshot current(@PathVariable UUID id) {
        return catalog.read(id, null);
    }

    @PostMapping("/{id}/versions")
    Snapshot save(@PathVariable UUID id, @RequestBody Save request) {
        return catalog.save(id, request);
    }

    @GetMapping("/{id}/versions")
    Page<RevisionRepository.Summary> history(@PathVariable UUID id, @RequestParam(defaultValue = "0") int page) {
        return catalog.history(id, page);
    }

    @GetMapping("/{id}/versions/{revision}")
    Snapshot version(@PathVariable UUID id, @PathVariable int revision) {
        return catalog.read(id, revision);
    }

    @PostMapping("/{id}/versions/{revision}/restore")
    Snapshot restore(@PathVariable UUID id, @PathVariable int revision, @RequestBody Change request) {
        return catalog.restore(id, revision, request);
    }

    @PostMapping("/{id}/archive")
    Entry archive(@PathVariable UUID id, @RequestBody Change request) {
        return catalog.archive(id, request.expectedRevision(), true);
    }

    @PostMapping("/{id}/unarchive")
    Entry unarchive(@PathVariable UUID id, @RequestBody Change request) {
        return catalog.archive(id, request.expectedRevision(), false);
    }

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
        return Map.of("message", "请检查工作流和版本参数");
    }
}
