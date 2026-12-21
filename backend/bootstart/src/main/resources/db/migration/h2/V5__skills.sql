CREATE TABLE ag_skill (
    id UUID PRIMARY KEY,
    name VARCHAR(64) NOT NULL UNIQUE,
    description VARCHAR(1024) NOT NULL,
    markdown TEXT NOT NULL,
    resources_json TEXT NOT NULL,
    resource_count INTEGER NOT NULL,
    enabled BOOLEAN NOT NULL,
    version BIGINT NOT NULL
);

CREATE TABLE ag_revision_skill (
    revision_id UUID NOT NULL REFERENCES ag_workflow_revision(id),
    skill_id UUID NOT NULL REFERENCES ag_skill(id),
    PRIMARY KEY (revision_id, skill_id)
);
CREATE INDEX ix_revision_skill ON ag_revision_skill(skill_id);
