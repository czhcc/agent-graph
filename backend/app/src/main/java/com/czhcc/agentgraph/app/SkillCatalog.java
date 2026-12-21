package com.czhcc.agentgraph.app;

import io.agentscope.core.skill.AgentSkill;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional(readOnly = true)
class SkillCatalog {
    record Summary(UUID id, String name, String description, boolean enabled, int resourceCount, long version) {}
    record Detail(Summary skill, String markdown, Map<String, String> resources) {}
    record Edit(String markdown, Map<String, String> resources, boolean enabled, Long expectedVersion) {}
    record Selection(AgentSkill skill, long version) {}

    private final EntityManager em;
    private final ObjectMapper mapper;

    SkillCatalog(EntityManager em, ObjectMapper mapper) {
        this.em = em;
        this.mapper = mapper;
    }

    public List<Summary> list() {
        return em.createQuery("""
                select id, name, description, enabled, resourceCount, version
                from StoredSkill order by name
                """, Summary.class).getResultList();
    }

    private StoredSkill find(UUID id) {
        var row = em.find(StoredSkill.class, id);
        if (row == null) throw new WorkflowCatalog.Problem(NOT_FOUND, "Skill 不存在");
        return row;
    }

    private StoredSkill locked(UUID id, Long version) {
        var row = em.find(StoredSkill.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (row == null) throw new WorkflowCatalog.Problem(NOT_FOUND, "Skill 不存在");
        if (version == null || version != row.version)
            throw new WorkflowCatalog.Problem(CONFLICT, "Skill 已被修改，请重新打开后编辑");
        return row;
    }

    private Summary summary(StoredSkill row) {
        return new Summary(row.id, row.name, row.description, row.enabled, row.resourceCount, row.version);
    }

    private Map<String, String> resources(StoredSkill row) {
        return mapper.readValue(row.resourcesJson, new TypeReference<>() {});
    }

    public Detail detail(UUID id) {
        var row = find(id);
        return new Detail(summary(row), row.markdown, resources(row));
    }

    @Transactional
    public Summary save(UUID id, Edit edit) {
        var row = id == null ? new StoredSkill() : locked(id, edit.expectedVersion());
        var files = id != null && edit.resources() == null ? resources(row) : edit.resources();
        return store(row, SkillDocument.parse(edit.markdown(), files), edit.enabled());
    }

    @Transactional
    public List<Summary> createAll(List<SkillDocument> docs) {
        return docs.stream().map(doc -> store(new StoredSkill(), doc, true)).toList();
    }

    private Summary store(StoredSkill row, SkillDocument doc, boolean enabled) {
        if (!em.createQuery("select id from StoredSkill where name=:name and id<>:id", UUID.class)
                .setParameter("name", doc.name()).setParameter("id", row.id).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "Skill 名称已存在：" + doc.name() + "。请编辑原配置或修改 name。");
        }
        row.name = doc.name();
        row.description = doc.description();
        row.markdown = doc.markdown();
        row.resourcesJson = mapper.writeValueAsString(doc.resources());
        row.resourceCount = doc.resources().size();
        row.enabled = enabled;
        if (!em.contains(row)) em.persist(row);
        em.flush();
        return summary(row);
    }

    @Transactional
    public Summary enable(UUID id, Long version, boolean enabled) {
        var row = locked(id, version);
        row.enabled = enabled;
        em.flush();
        return summary(row);
    }

    @Transactional
    public void delete(UUID id, Long version) {
        var row = locked(id, version);
        if (!em.createNativeQuery("select 1 from ag_agent_skill where skill_id=?1")
                .setParameter(1, id).setMaxResults(1).getResultList().isEmpty())
            throw new WorkflowCatalog.Problem(CONFLICT, "智能体仍引用此 Skill，请先修改智能体配置");
        if (!em.createNativeQuery("select 1 from ag_revision_skill where skill_id=?1")
                .setParameter(1, id).setMaxResults(1).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "工作流版本仍引用此 Skill，可停用但不能删除");
        }
        em.remove(row);
    }

    public Selection resolve(UUID id) {
        var row = em.find(StoredSkill.class, id);
        require(row != null, "找不到 Skill，请重新选择");
        require(row.enabled, "Skill 已停用：" + row.name);
        var doc = SkillDocument.parse(row.markdown, resources(row));
        var skill = AgentSkill.builder().name(doc.name()).description(doc.description())
                .skillContent(doc.body()).source("graph").resources(doc.resources()).build();
        return new Selection(skill, row.version);
    }
}
