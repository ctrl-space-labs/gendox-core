ALTER TABLE gendox_core.chat_thread_member
    ADD COLUMN IF NOT EXISTS conversation_status varchar(10) NOT NULL DEFAULT 'ACTIVE'
        CHECK (conversation_status IN ('ACTIVE', 'PINNED', 'SETTLED')),
    ADD COLUMN IF NOT EXISTS sort_rank numeric;
