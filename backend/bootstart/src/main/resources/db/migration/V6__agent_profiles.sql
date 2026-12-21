CREATE TABLE ag_agent_profile (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL UNIQUE,
    model_id UUID REFERENCES ag_model_profile(id),
    system_prompt TEXT NOT NULL,
    enabled BOOLEAN NOT NULL,
    version BIGINT NOT NULL
);
CREATE INDEX ix_agent_model ON ag_agent_profile(model_id);

CREATE TABLE ag_agent_tool (
    agent_id UUID NOT NULL REFERENCES ag_agent_profile(id),
    ordinal_no INTEGER NOT NULL,
    server_id UUID NOT NULL REFERENCES ag_mcp_server(id),
    tool_name VARCHAR(256) NOT NULL,
    PRIMARY KEY (agent_id, ordinal_no)
);
CREATE INDEX ix_agent_tool_server ON ag_agent_tool(server_id);

CREATE TABLE ag_agent_skill (
    agent_id UUID NOT NULL REFERENCES ag_agent_profile(id),
    ordinal_no INTEGER NOT NULL,
    skill_id UUID NOT NULL REFERENCES ag_skill(id),
    PRIMARY KEY (agent_id, ordinal_no)
);
CREATE INDEX ix_agent_skill ON ag_agent_skill(skill_id);

CREATE TABLE ag_revision_agent (
    revision_id UUID NOT NULL REFERENCES ag_workflow_revision(id),
    agent_id UUID NOT NULL REFERENCES ag_agent_profile(id),
    PRIMARY KEY (revision_id, agent_id)
);
CREATE INDEX ix_revision_agent ON ag_revision_agent(agent_id);
