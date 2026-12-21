package com.czhcc.agentgraph.app;

import jakarta.persistence.*;
import java.util.*;

@Entity
@Table(name = "ag_agent_profile")
class AgentProfile {
    @Id UUID id = UUID.randomUUID();
    @Column(length = 80) String name;
    UUID modelId;
    @Column(columnDefinition = "text") String systemPrompt;
    boolean enabled;
    @Version long version;

    @Embeddable
    record Tool(UUID serverId, @Column(length = 256) String toolName) {}

    @ElementCollection
    @CollectionTable(name = "ag_agent_tool", joinColumns = @JoinColumn(name = "agent_id"))
    @OrderColumn(name = "ordinal_no")
    List<Tool> tools = new ArrayList<>();

    @ElementCollection
    @CollectionTable(name = "ag_agent_skill", joinColumns = @JoinColumn(name = "agent_id"))
    @OrderColumn(name = "ordinal_no")
    @Column(name = "skill_id")
    List<UUID> skillIds = new ArrayList<>();
}
