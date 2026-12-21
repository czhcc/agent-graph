package com.czhcc.agentgraph.app;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/mcp/servers")
class McpController {
    record Change(Long expectedVersion) {}

    private final McpCatalog catalog;

    McpController(McpCatalog catalog) { this.catalog = catalog; }

    @GetMapping
    List<McpCatalog.View> list() { return catalog.list(); }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    McpCatalog.View create(@RequestBody McpCatalog.Edit request) {
        return catalog.save(null, request);
    }

    @PostMapping("/{id}")
    McpCatalog.View update(@PathVariable UUID id, @RequestBody McpCatalog.Edit request) {
        return catalog.save(id, request);
    }

    @PostMapping("/{id}/delete")
    Map<String, Boolean> delete(@PathVariable UUID id, @RequestBody Change change) {
        catalog.delete(id, change.expectedVersion());
        return Map.of("deleted", true);
    }

    @PostMapping("/{id}/refresh")
    McpCatalog.View refresh(@PathVariable UUID id) {
        var access = catalog.access(id);
        List<McpCatalog.Tool> tools;
        try {
            // Discovery is external I/O. Do not hold a database transaction while fetching pages.
            tools = McpConnection.discover(access);
        } catch (RuntimeException e) {
            throw new WorkflowCatalog.Problem(HttpStatus.BAD_GATEWAY,
                    "获取工具失败，请检查服务地址、协议、凭证及工具定义。未覆盖上次成功获取的列表。");
        }
        return catalog.cache(access.server(), tools);
    }
}
