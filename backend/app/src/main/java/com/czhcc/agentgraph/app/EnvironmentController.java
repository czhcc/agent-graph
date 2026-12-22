package com.czhcc.agentgraph.app;

import org.springframework.web.bind.annotation.*;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/environment")
class EnvironmentController {
    private final EnvironmentCatalog catalog;

    EnvironmentController(EnvironmentCatalog catalog) { this.catalog=catalog; }

    @GetMapping
    List<EnvironmentCatalog.View> list() { return catalog.list(); }

    @PostMapping
    EnvironmentCatalog.View save(@RequestBody EnvironmentCatalog.Edit edit) { return catalog.save(edit); }

    record Delete(Long expectedVersion) {}

    @PostMapping("/{name}/delete")
    Map<String,Boolean> remove(@PathVariable String name,@RequestBody Delete edit) {
        catalog.remove(name,edit.expectedVersion());
        return Map.of("deleted",true);
    }
}
