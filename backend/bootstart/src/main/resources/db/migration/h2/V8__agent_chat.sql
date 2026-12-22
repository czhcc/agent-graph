-- Keep existing workflow chats pinned to their revision. Retain the agent ID
-- and last used name even after a profile is removed, so traces stay readable.
ALTER TABLE ag_chat ALTER COLUMN workflow_id DROP NOT NULL;
ALTER TABLE ag_chat ALTER COLUMN revision DROP NOT NULL;
ALTER TABLE ag_chat ALTER COLUMN workflow_name DROP NOT NULL;
ALTER TABLE ag_chat ADD COLUMN agent_id UUID;
ALTER TABLE ag_chat ADD COLUMN agent_name VARCHAR(80);
ALTER TABLE ag_chat ADD CONSTRAINT ck_chat_target CHECK (
    (workflow_id IS NOT NULL AND revision IS NOT NULL AND workflow_name IS NOT NULL
        AND agent_id IS NULL AND agent_name IS NULL)
    OR
    (workflow_id IS NULL AND revision IS NULL AND workflow_name IS NULL
        AND agent_id IS NOT NULL AND agent_name IS NOT NULL)
);
