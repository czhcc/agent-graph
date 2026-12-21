package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "ag_model_profile")
class ModelProfile {
    @Id UUID id = UUID.randomUUID();
    @Column(length = 80) String name;
    @Column(length = 512) String baseUrl;
    @Column(length = 200) String modelName;
    @Column(columnDefinition = "text") String encryptedKey;
    boolean enabled;
    @Version long version;
}
