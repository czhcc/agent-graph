package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow.ToolRef;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.Instant;
import java.util.*;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static com.czhcc.agentgraph.app.McpServer.*;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional(readOnly = true)
class McpCatalog {
    record Edit(String name, String endpoint, Transport transport, Auth authType,
                String token, boolean enabled, Long expectedVersion) {
        @Override public String toString() { return "MCP configuration [redacted]"; }
    }
    record Tool(String name, String description, Map<String, Object> inputSchema) {}
    record View(UUID id, String name, String endpoint, Transport transport, Auth authType,
                boolean enabled, long version, Instant refreshedAt, List<Tool> tools) {}
    record Access(View server, String token) {
        @Override public String toString() { return "MCP service " + server.id(); }
    }
    record Grant(Access access, Tool tool) {}

    private final EntityManager em;
    private final ObjectMapper mapper;
    private final ModelSecrets secrets;

    McpCatalog(EntityManager em, ObjectMapper mapper, ModelSecrets secrets) {
        this.em = em;
        this.mapper = mapper;
        this.secrets = secrets;
    }

    private View view(McpServer row) {
        return new View(row.id, row.name, row.endpoint, row.transport, row.authType, row.enabled, row.version,
                row.refreshedAt, List.of(mapper.readValue(row.toolsJson, Tool[].class)));
    }

    public List<View> list() {
        return em.createQuery("from McpServer order by name", McpServer.class)
                .getResultList().stream().map(this::view).toList();
    }

    private McpServer locked(UUID id, Long expected) {
        var row = em.find(McpServer.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (row == null) throw new WorkflowCatalog.Problem(NOT_FOUND, "MCP 服务不存在");
        if (expected == null || expected != row.version) {
            throw new WorkflowCatalog.Problem(CONFLICT, "MCP 配置已变更，请重新打开服务管理");
        }
        return row;
    }

    private void requireUnused(UUID id) {
        if (!em.createNativeQuery("select 1 from ag_agent_tool where server_id=?1")
                .setParameter(1, id).setMaxResults(1).getResultList().isEmpty())
            throw new WorkflowCatalog.Problem(CONFLICT, "智能体仍引用此服务，不能删除或更换地址、协议");
        if (!em.createNativeQuery("select 1 from ag_revision_mcp where server_id = ?1")
                .setParameter(1, id).setMaxResults(1).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "工作流版本仍引用此服务，不能删除或更换地址、协议。可停用或新增服务。");
        }
    }

    @Transactional
    public View save(UUID id, Edit edit) {
        require(edit.name() != null && !edit.name().isBlank() && edit.name().length() <= 80, "服务名称须为 1 至 80 个字符");
        require(edit.authType() != null && edit.transport() != null, "请选择传输协议和认证方式");
        String endpoint = endpoint(edit.endpoint());
        var row = id == null ? new McpServer() : locked(id, edit.expectedVersion());
        String name = edit.name().strip();
        if (!em.createQuery("select id from McpServer where name=:name and id<>:id", UUID.class)
                .setParameter("name", name).setParameter("id", row.id).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "MCP 服务名称已存在，请更换名称");
        }
        boolean moved = !endpoint.equals(row.endpoint) || row.transport != edit.transport();
        if (id != null && moved) requireUnused(id);
        boolean changed = moved || row.authType != edit.authType();
        row.name = name;
        row.transport = edit.transport();
        row.endpoint = endpoint;
        row.authType = edit.authType();
        row.enabled = edit.enabled();
        boolean newToken = edit.token() != null && !edit.token().isBlank();
        if (row.authType == Auth.NONE) {
            row.encryptedToken = null;
        } else if (newToken) {
            require(edit.token().length() <= 4096 && edit.token().chars().allMatch(c -> c >= 33 && c <= 126),
                    "认证凭证须为不含空格的可打印 ASCII 字符，最多 4096 位");
            row.encryptedToken = secrets.encrypt(row.credentialBinding(), edit.token());
        } else {
            require(!changed && row.encryptedToken != null, "新增或变更地址、协议、认证方式时须填写新凭证");
        }
        if (changed || newToken) {
            row.toolsJson = "[]";
            row.refreshedAt = null;
        }
        if (id == null) em.persist(row);
        em.flush();
        return view(row);
    }

    @Transactional
    public void delete(UUID id, Long expected) {
        var row = locked(id, expected);
        requireUnused(id);
        em.remove(row);
    }

    public Access access(UUID id) {
        var row = em.find(McpServer.class, id);
        require(row != null, "找不到 MCP 服务，请重新选择工具");
        require(row.enabled, "MCP 服务已停用：" + row.name);
        return new Access(view(row), row.authType == Auth.NONE ? null :
                secrets.decrypt(row.credentialBinding(), row.encryptedToken));
    }

    @Transactional
    public View cache(View source, List<Tool> tools) {
        var row = locked(source.id(), source.version());
        require(row.enabled, "MCP 服务已停用");
        row.toolsJson = mapper.writeValueAsString(tools);
        row.refreshedAt = Instant.now();
        em.flush();
        return view(row);
    }

    public List<Grant> grants(List<ToolRef> refs) {
        var access = new HashMap<UUID, Access>();
        var grants = new ArrayList<Grant>();
        for (var ref : refs) {
            var target = access.computeIfAbsent(ref.serverId(), this::access);
            var tool = target.server().tools().stream().filter(t -> t.name().equals(ref.name())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("工具不可用，请刷新并重新选择："
                            + target.server().name() + " / " + ref.name()));
            grants.add(new Grant(target, tool));
        }
        return List.copyOf(grants);
    }

    private static String endpoint(String value) {
        require(value != null && !value.isBlank() && value.length() <= 1024, "请填写完整的 MCP 服务地址");
        URI uri;
        try { uri = URI.create(value.strip()); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("MCP 服务地址格式无效"); }
        require(uri.getHost() != null && uri.getUserInfo() == null && uri.getRawQuery() == null
                && uri.getFragment() == null && uri.getPort() != 0 && uri.getPort() <= 65535
                && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())),
                "请填写 HTTP(S) 地址，不要包含账号、查询参数或锚点");
        return uri.toASCIIString();
    }
}
