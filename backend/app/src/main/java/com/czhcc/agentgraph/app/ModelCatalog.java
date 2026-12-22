package com.czhcc.agentgraph.app;

import io.agentscope.core.model.Model;
import io.agentscope.extensions.model.openai.OpenAIChatModel;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.util.List;
import java.util.UUID;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;
import static org.springframework.http.HttpStatus.*;

@Service
@Transactional(readOnly = true)
class ModelCatalog {
    record View(UUID id, String name, String modelName, String baseUrl, boolean enabled, long version) {
        View(ModelProfile row) {
            this(row.id, row.name, row.modelName, row.baseUrl, row.enabled, row.version);
        }
    }

    record Edit(String name, String modelName, String baseUrl, String apiKey, boolean enabled, Long expectedVersion) {
        @Override public String toString() { return "Model configuration [redacted]"; }
    }
    record Selection(String label, Model model) {}

    private final EntityManager em;
    private final ModelSecrets secrets;

    ModelCatalog(EntityManager em, ModelSecrets secrets) {
        this.em = em;
        this.secrets = secrets;
    }

    public List<View> list() {
        return em.createQuery("from ModelProfile order by name", ModelProfile.class)
                .getResultStream().map(View::new).toList();
    }

    private ModelProfile locked(UUID id, Long expected) {
        var row = em.find(ModelProfile.class, id, LockModeType.PESSIMISTIC_WRITE);
        if (row == null) throw new WorkflowCatalog.Problem(NOT_FOUND, "模型配置不存在");
        if (expected == null || expected != row.version) {
            throw new WorkflowCatalog.Problem(CONFLICT, "模型配置已变更，请重新打开模型管理");
        }
        return row;
    }

    @Transactional
    public View save(UUID id, Edit edit) {
        String name = clean(edit.name(), 80, "显示名称");
        String modelName = clean(edit.modelName(), 200, "模型标识");
        String url = url(edit.baseUrl());
        var row = id == null ? new ModelProfile() : locked(id, edit.expectedVersion());
        if (!em.createQuery("from ModelProfile where name=:name and id<>:id", ModelProfile.class)
                .setParameter("name", name).setParameter("id", row.id).getResultList().isEmpty()) {
            throw new WorkflowCatalog.Problem(CONFLICT, "显示名称已存在");
        }
        boolean newKey = edit.apiKey() != null && !edit.apiKey().isBlank();
        require(newKey || url.equals(row.baseUrl), "新增模型或修改服务地址时须填写 API Key");
        row.name = name;
        row.modelName = modelName;
        row.baseUrl = url;
        row.enabled = edit.enabled();
        if (newKey) row.encryptedKey = secrets.encrypt(row, clean(edit.apiKey(), 4096, "API Key"));
        if (id == null) em.persist(row);
        em.flush();
        return new View(row);
    }

    @Transactional
    public void delete(UUID id, Long expected) {
        var row = locked(id, expected);
        if (!em.createNativeQuery("select 1 from ag_agent_profile where model_id=?1")
                .setParameter(1, id).setMaxResults(1).getResultList().isEmpty())
            throw new WorkflowCatalog.Problem(CONFLICT, "智能体仍引用这个模型，请先修改智能体配置");
        var used = em.createNativeQuery("select 1 from ag_revision_model where model_id = ?1")
                .setParameter(1, id).setMaxResults(1).getResultList();
        if (!used.isEmpty()) throw new WorkflowCatalog.Problem(CONFLICT, "历史版本仍引用这个模型，可将它停用");
        em.remove(row);
    }

    public Selection resolve(UUID id) {
        var row = em.find(ModelProfile.class, id);
        require(row != null, "模型配置不存在，请在智能体节点重新选择");
        require(row.enabled, "模型已停用，请重新选择或启用“" + row.name + "”");
        var model = OpenAIChatModel.builder().modelName(row.modelName).baseUrl(row.baseUrl)
                .apiKey(secrets.decrypt(row)).httpTransport(ChatTransport.INSTANCE).stream(false).build();
        return new Selection(row.name + " · " + row.modelName, model);
    }

    private static String clean(String value, int limit, String field) {
        require(value != null && !value.isBlank() && value.length() <= limit
                && value.chars().noneMatch(Character::isISOControl), "请检查" + field + "，最多 " + limit + " 个字符");
        return value.strip();
    }

    private static String url(String value) {
        String text = clean(value, 512, "服务地址").replaceFirst("/+$", "");
        URI uri;
        try { uri = URI.create(text); }
        catch (IllegalArgumentException ex) { throw new IllegalArgumentException("服务地址格式无效"); }
        require(uri.getHost() != null && uri.getUserInfo() == null && uri.getQuery() == null
                && uri.getFragment() == null && uri.getPort() != 0 && uri.getPort() <= 65535
                && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme())),
                "请填写 HTTP(S) 服务根地址，不要包含账号、查询参数或锚点");
        require(!uri.getPath().endsWith("/chat/completions"), "请填写服务根地址，去掉 /chat/completions");
        return text;
    }
}
