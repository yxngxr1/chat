ALTER TABLE chat_user ADD COLUMN read_position bigint NOT NULL DEFAULT 0 CHECK (read_position >= 0);

ALTER TABLE message_outbox
    ALTER COLUMN message_id DROP NOT NULL,
    ALTER COLUMN position DROP NOT NULL,
    ALTER COLUMN version DROP NOT NULL,
    DROP CONSTRAINT message_outbox_type_check,
    ADD COLUMN read_position bigint,
    ADD CONSTRAINT message_outbox_payload_check CHECK (
        CASE WHEN type = 'read' THEN
            read_position IS NOT NULL AND read_position > 0
            AND message_id IS NULL AND position IS NULL AND version IS NULL
        ELSE
            type IN ('message.created', 'message.updated', 'message.deleted')
            AND message_id IS NOT NULL AND position IS NOT NULL AND version IS NOT NULL
            AND read_position IS NULL
        END
    );
