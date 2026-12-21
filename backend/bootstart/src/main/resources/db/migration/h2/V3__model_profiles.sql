CREATE TABLE ag_model_profile (
    id UUID PRIMARY KEY,
    name VARCHAR(80) NOT NULL UNIQUE,
    base_url VARCHAR(512) NOT NULL,
    model_name VARCHAR(200) NOT NULL,
    encrypted_key TEXT NOT NULL,
    enabled BOOLEAN NOT NULL,
    version BIGINT NOT NULL
);

CREATE TABLE ag_revision_model (
    revision_id UUID NOT NULL REFERENCES ag_workflow_revision(id),
    model_id UUID NOT NULL REFERENCES ag_model_profile(id),
    PRIMARY KEY (revision_id, model_id)
);
CREATE INDEX ix_revision_model ON ag_revision_model(model_id);
