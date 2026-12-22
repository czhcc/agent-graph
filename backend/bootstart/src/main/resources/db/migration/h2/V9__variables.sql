ALTER TABLE ag_chat ADD COLUMN variable_state TEXT;
CREATE TABLE ag_environment (
    name VARCHAR(48) PRIMARY KEY,
    value_type VARCHAR(12) NOT NULL,
    description VARCHAR(240) NOT NULL,
    sensitive BOOLEAN NOT NULL,
    stored_value TEXT NOT NULL,
    version BIGINT NOT NULL
);
