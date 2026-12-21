CREATE TABLE ag_chat (
    id UUID PRIMARY KEY,
    owner_name VARCHAR(80) NOT NULL,
    workflow_id UUID NOT NULL,
    revision INTEGER NOT NULL,
    workflow_name VARCHAR(80) NOT NULL,
    title VARCHAR(160) NOT NULL,
    turn_count INTEGER NOT NULL CHECK (turn_count >= 0),
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT fk_chat_version FOREIGN KEY (workflow_id, revision)
        REFERENCES ag_workflow_revision(workflow_id, revision)
);
CREATE INDEX ix_chat_owner ON ag_chat(owner_name, updated_at DESC, id);

CREATE TABLE ag_chat_turn (
    id UUID PRIMARY KEY,
    chat_id UUID NOT NULL REFERENCES ag_chat(id),
    turn_number INTEGER NOT NULL CHECK (turn_number > 0),
    question TEXT NOT NULL,
    answer TEXT NOT NULL,
    mode VARCHAR(24) NOT NULL,
    status VARCHAR(16) NOT NULL CHECK (status IN ('RUNNING', 'SUCCEEDED', 'FAILED')),
    context_size INTEGER NOT NULL,
    trace TEXT NOT NULL,
    elapsed_ms BIGINT NOT NULL,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_chat_turn UNIQUE(chat_id, turn_number)
);
