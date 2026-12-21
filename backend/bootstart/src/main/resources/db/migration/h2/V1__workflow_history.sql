CREATE TABLE ag_workflow (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL,
    current_revision INTEGER NOT NULL CHECK (current_revision > 0),
    archived BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    updated_at TIMESTAMP(6) WITH TIME ZONE NOT NULL
);

CREATE INDEX ix_workflow_list ON ag_workflow (archived, updated_at DESC, id);

CREATE TABLE ag_workflow_revision (
    id UUID PRIMARY KEY,
    workflow_id UUID NOT NULL REFERENCES ag_workflow(id),
    revision INTEGER NOT NULL CHECK (revision > 0),
    name VARCHAR(80) NOT NULL,
    definition TEXT NOT NULL,
    note VARCHAR(240) NOT NULL,
    restored_from INTEGER,
    created_at TIMESTAMP(6) WITH TIME ZONE NOT NULL,
    CONSTRAINT uq_workflow_revision UNIQUE (workflow_id, revision),
    CONSTRAINT fk_restore_source FOREIGN KEY (workflow_id, restored_from)
        REFERENCES ag_workflow_revision (workflow_id, revision),
    CONSTRAINT ck_restore_order CHECK (restored_from IS NULL OR restored_from < revision)
);
