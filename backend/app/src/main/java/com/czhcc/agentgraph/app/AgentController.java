package com.czhcc.agentgraph.app;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/agents")
class AgentController {
    record Change(Long expectedVersion) {}
    record Enable(Long expectedVersion, Boolean enabled) {}
    private final AgentCatalog catalog;

    AgentController(AgentCatalog catalog) { this.catalog = catalog; }

    @GetMapping
    List<AgentCatalog.View> list() { return catalog.list(); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    AgentCatalog.View create(@RequestBody AgentCatalog.Edit edit) { return catalog.save(null, edit); }

    @PostMapping("/{id}")
    AgentCatalog.View update(@PathVariable UUID id, @RequestBody AgentCatalog.Edit edit) {
        return catalog.save(id, edit);
    }

    @PostMapping("/{id}/enabled")
    AgentCatalog.View enable(@PathVariable UUID id, @RequestBody Enable edit) {
        WorkflowValidator.require(edit.enabled() != null, "请指定启用状态");
        return catalog.enable(id, edit.expectedVersion(), edit.enabled());
    }

    @PostMapping("/{id}/delete")
    Map<String, Boolean> delete(@PathVariable UUID id, @RequestBody Change change) {
        catalog.delete(id, change.expectedVersion());
        return Map.of("deleted", true);
    }
}
