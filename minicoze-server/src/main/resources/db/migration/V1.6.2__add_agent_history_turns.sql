ALTER TABLE agent_version
    ADD COLUMN history_turns INTEGER;

ALTER TABLE agent_version
    ADD CONSTRAINT ck_agent_history_turns
        CHECK (history_turns IS NULL OR history_turns >= 0);
