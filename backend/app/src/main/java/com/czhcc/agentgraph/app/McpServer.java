package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "ag_mcp_server")
class McpServer {
    enum Transport { STREAMABLE_HTTP, SSE }
    enum Auth { NONE, BEARER, X_API_KEY }

    @Id UUID id = UUID.randomUUID();
    @Column(length = 80) String name;
    @Column(length = 1024) String endpoint;
    @Enumerated(EnumType.STRING) @Column(length = 32) Transport transport;
    @Enumerated(EnumType.STRING) @Column(length = 24) Auth authType;
    @Column(columnDefinition = "text") String encryptedToken;
    boolean enabled;
    @Column(columnDefinition = "text") String toolsJson = "[]";
    Instant refreshedAt;
    @Version long version;

    String credentialBinding() {
        return "mcp:" + id + ":" + transport + ":" + authType + ":" + endpoint;
    }
}
