package com.czhcc.agentgraph.app;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/skills")
class SkillController {
    record Change(Long expectedVersion) {}
    record Enable(Long expectedVersion, Boolean enabled) {}

    private final SkillCatalog catalog;

    SkillController(SkillCatalog catalog) { this.catalog = catalog; }

    @GetMapping
    List<SkillCatalog.Summary> list() { return catalog.list(); }

    @GetMapping("/{id}")
    SkillCatalog.Detail detail(@PathVariable UUID id) { return catalog.detail(id); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    SkillCatalog.Summary create(@RequestBody SkillCatalog.Edit edit) { return catalog.save(null, edit); }

    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    List<SkillCatalog.Summary> upload(@RequestParam("files") List<MultipartFile> files) {
        return catalog.createAll(SkillDocument.read(files));
    }

    @PostMapping("/{id}")
    SkillCatalog.Summary update(@PathVariable UUID id, @RequestBody SkillCatalog.Edit edit) {
        return catalog.save(id, edit);
    }

    @PostMapping("/{id}/enabled")
    SkillCatalog.Summary enable(@PathVariable UUID id, @RequestBody Enable edit) {
        WorkflowValidator.require(edit.enabled() != null, "请指定启用状态");
        return catalog.enable(id, edit.expectedVersion(), edit.enabled());
    }

    @PostMapping("/{id}/delete")
    Map<String, Boolean> delete(@PathVariable UUID id, @RequestBody Change change) {
        catalog.delete(id, change.expectedVersion());
        return Map.of("deleted", true);
    }
}
