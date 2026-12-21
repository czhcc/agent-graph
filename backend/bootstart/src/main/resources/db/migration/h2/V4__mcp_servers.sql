CREATE TABLE ag_mcp_server (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL UNIQUE,
    endpoint VARCHAR(1024) NOT NULL,
    transport VARCHAR(32) NOT NULL,
    auth_type VARCHAR(24) NOT NULL,
    encrypted_token TEXT,
    enabled BOOLEAN NOT NULL,
    tools_json TEXT NOT NULL,
    refreshed_at TIMESTAMP(6) WITH TIME ZONE,
    version BIGINT NOT NULL
);

CREATE TABLE ag_revision_mcp (
    revision_id UUID NOT NULL REFERENCES ag_workflow_revision(id),
    server_id UUID NOT NULL REFERENCES ag_mcp_server(id),
    PRIMARY KEY (revision_id, server_id)
);
CREATE INDEX ix_revision_mcp ON ag_revision_mcp(server_id);
