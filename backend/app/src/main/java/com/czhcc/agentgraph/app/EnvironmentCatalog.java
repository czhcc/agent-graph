package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

import static com.czhcc.agentgraph.app.WorkflowValidator.require;

@Entity
@Table(name = "ag_environment")
class EnvironmentEntry {
    @Id @Column(length=48) String name;
    @Column(length=12) String valueType;
    @Column(length=240) String description;
    boolean sensitive;
    @Column(columnDefinition="text") String storedValue;
    @Version long version;
    protected EnvironmentEntry() {}
}

@Service
@Transactional
class EnvironmentCatalog {
    record View(String name, String type, String description, boolean sensitive, String value, long version) {
        View(EnvironmentEntry e) {
            this(e.name,e.valueType,e.description,e.sensitive,e.sensitive ? null : e.storedValue,e.version);
        }
    }
    record Edit(String name, String type, String description, boolean sensitive, String value, Long expectedVersion) {}

    private final EntityManager em;
    private final ModelSecrets secrets;

    EnvironmentCatalog(EntityManager em, ModelSecrets secrets) {
        this.em = em;
        this.secrets = secrets;
    }

    @Transactional(readOnly=true)
    public List<View> list() {
        return em.createQuery("from EnvironmentEntry order by name",EnvironmentEntry.class)
                .getResultList().stream().map(View::new).toList();
    }

    private EnvironmentEntry locked(String name, Long version) {
        var entry = em.find(EnvironmentEntry.class,name,LockModeType.PESSIMISTIC_WRITE);
        if (entry==null || version==null || version!=entry.version)
            throw new WorkflowCatalog.Problem(HttpStatus.CONFLICT,"环境变量已变化，请刷新后重试");
        return entry;
    }

    public View save(Edit edit) {
        VariableTypes.checkName(edit.name());
        require(edit.description()==null || edit.description().length()<=240,"描述过长");
        boolean create = edit.expectedVersion()==null;
        var entry = create ? new EnvironmentEntry() : locked(edit.name(),edit.expectedVersion());
        if (create) {
            require(em.find(EnvironmentEntry.class,edit.name())==null,"环境变量已存在");
            require(em.createQuery("select count(e) from EnvironmentEntry e",Long.class).getSingleResult()<128,
                    "环境变量最多 128 个");
            entry.name=edit.name();
            entry.valueType=edit.type();
            entry.sensitive=edit.sensitive();
        } else {
            require(entry.valueType.equals(edit.type()) && entry.sensitive==edit.sensitive(),"不能更改环境变量的类型和敏感性");
        }
        entry.description=Objects.toString(edit.description(),"");
        if (entry.sensitive) {
            require("String".equals(edit.type()),"敏感凭证必须使用 String 类型");
            if (create || edit.value()!=null) {
                require(edit.value()!=null && edit.value().matches("[!-~]{1,4000}"),"请提供有效的 Bearer 令牌");
                entry.storedValue=secrets.encrypt("env:"+entry.name,edit.value());
            }
        } else {
            entry.storedValue=VariableTypes.normalize(edit.type(),edit.value());
        }
        if (create) em.persist(entry);
        em.flush();
        return new View(entry);
    }

    public void remove(String name, Long version) {
        var entry=locked(name,version);
        em.remove(entry);
    }

    // Decrypt only at the HTTP boundary. Generic rendering and snapshots never see a secret.
    @Transactional(readOnly=true)
    public String bearer(String name) {
        var entry=em.find(EnvironmentEntry.class,name);
        require(entry!=null && entry.sensitive,"敏感环境变量不可用");
        return secrets.decrypt("env:"+name,entry.storedValue);
    }
}
