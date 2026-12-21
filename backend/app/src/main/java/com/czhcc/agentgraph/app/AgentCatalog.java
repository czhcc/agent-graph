package com.czhcc.agentgraph.app;

import com.czhcc.agentgraph.common.Workflow.ToolRef;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional(readOnly = true)
class AgentCatalog {
    record Edit(String name, UUID modelId, String systemPrompt, List<ToolRef> mcpTools,
                List<UUID> skillIds, boolean enabled, Long expectedVersion) {
        Edit {
            if (mcpTools == null) mcpTools = List.of();
            if (skillIds == null) skillIds = List.of();
        }
    }
    record View(UUID id, String name, UUID modelId, String systemPrompt, List<ToolRef> mcpTools,
                List<UUID> skillIds, boolean enabled, long version) {
        View(AgentProfile row) {
            this(row.id, row.name, row.modelId, row.systemPrompt,
                    row.tools.stream().map(t -> new ToolRef(t.serverId(), t.toolName())).toList(),
                    List.copyOf(row.skillIds), row.enabled, row.version);
        }
    }

    private final EntityManager em;
    private final ModelCatalog models;
    private final McpCatalog mcp;
    private final SkillCatalog skills;

    AgentCatalog(EntityManager em, ModelCatalog models, McpCatalog mcp, SkillCatalog skills) {
        this.em = em;
        this.models = models;
        this.mcp = mcp;
        this.skills = skills;
    }

    public List<View> list() {
        return em.createQuery("from AgentProfile order by name", AgentProfile.class)
                .getResultList().stream().map(View::new).toList();
    }

    public View resolve(UUID id) {
        var row = em.find(AgentProfile.class, id);
        require(row != null, "找不到智能体，请重新选择");
        require(row.enabled, "智能体已停用：" + row.name);
        return new View(row);
    }

    private AgentProfile locked(UUID id, Long version) {
        var row = em.find(AgentProfile.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (row == null) throw new WorkflowCatalog.Problem(NOT_FOUND, "智能体不存在");
        if (version == null || version != row.version)
            throw new WorkflowCatalog.Problem(CONFLICT, "智能体已变更，请重新打开后编辑");
        return row;
    }

    private void checkDependencies(UUID model, List<ToolRef> tools, List<UUID> skillIds) {
        if (model != null) models.resolve(model);
        if (!tools.isEmpty()) mcp.grants(tools);
        for (UUID skillId : skillIds) skills.resolve(skillId);
    }

    @Transactional
    public View save(UUID id, Edit edit) {
        require(edit.name() != null && !edit.name().isBlank() && edit.name().length() <= 80
                && edit.name().chars().noneMatch(Character::isISOControl), "请输入 1 至 80 个字符的智能体名称");
        require(edit.systemPrompt() != null && !edit.systemPrompt().isBlank() && edit.systemPrompt().length() <= 4000,
                "系统提示词须为 1 至 4000 个字符");
        WorkflowValidator.checkAccess(edit.skillIds(), edit.mcpTools(), edit.name());
        var row = id == null ? new AgentProfile() : locked(id, edit.expectedVersion());
        String name = edit.name().strip();
        if (!em.createQuery("select id from AgentProfile where name=:name and id<>:id", UUID.class)
                .setParameter("name", name).setParameter("id", row.id).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "智能体名称已存在，请更换名称");
        }
        checkDependencies(edit.modelId(), edit.mcpTools(), edit.skillIds());
        row.name = name;
        row.systemPrompt = edit.systemPrompt();
        row.modelId = edit.modelId();
        row.enabled = edit.enabled();
        var tools = edit.mcpTools().stream().map(t -> new AgentProfile.Tool(t.serverId(), t.name())).toList();
        if (!row.tools.equals(tools)) {
            row.tools.clear();
            row.tools.addAll(tools);
        }
        if (!row.skillIds.equals(edit.skillIds())) {
            row.skillIds.clear();
            row.skillIds.addAll(edit.skillIds());
        }
        if (id == null) em.persist(row);
        em.flush();
        return new View(row);
    }

    @Transactional
    public View enable(UUID id, Long version, boolean enabled) {
        var row = locked(id, version);
        if (enabled) checkDependencies(row.modelId, new View(row).mcpTools(), row.skillIds);
        row.enabled = enabled;
        em.flush();
        return new View(row);
    }

    @Transactional
    public void delete(UUID id, Long version) {
        var row = locked(id, version);
        if (!em.createNativeQuery("select 1 from ag_revision_agent where agent_id=?1")
                .setParameter(1, id).setMaxResults(1).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "工作流版本仍引用此智能体，可停用但不能删除");
        }
        em.remove(row);
    }
}
