package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "ag_skill")
class StoredSkill {
    @Id UUID id = UUID.randomUUID();
    @Column(length = 64) String name;
    @Column(length = 1024) String description;
    @Column(columnDefinition = "text") String markdown;
    @Column(columnDefinition = "text") String resourcesJson;
    int resourceCount;
    boolean enabled;
    @Version long version;
}
