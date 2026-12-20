-- V1 is an initial snapshot. Its rows must not trigger new notifications.
ALTER TABLE chat ADD COLUMN last_position bigint NOT NULL DEFAULT 0 CHECK (last_position >= 0);
ALTER TABLE message
    ADD COLUMN created_position bigint,
    ADD COLUMN version bigint NOT NULL DEFAULT 1 CHECK (version > 0);

WITH ordered AS (
    SELECT id, row_number() OVER (PARTITION BY chat_id ORDER BY sent_at, id) AS position
    FROM message
)
UPDATE message m SET created_position = ordered.position
FROM ordered WHERE m.id = ordered.id;

UPDATE chat c SET last_position = initial.last_position
FROM (
    SELECT chat_id, max(created_position) AS last_position FROM message GROUP BY chat_id
) initial WHERE c.id = initial.chat_id;

ALTER TABLE message
    ALTER COLUMN version DROP DEFAULT,
    ALTER COLUMN created_position SET NOT NULL,
    ADD CHECK (created_position > 0),
    ADD UNIQUE (chat_id, created_position);

-- Both streams outlive the source rows and have independent retention.
CREATE TABLE message_change (
    event_id uuid PRIMARY KEY,
    chat_id bigint NOT NULL,
    message_id bigint NOT NULL,
    position bigint NOT NULL CHECK (position > 0),
    version bigint NOT NULL CHECK (version > 0),
    type text NOT NULL CHECK (type IN ('message.created', 'message.updated', 'message.deleted')),
    recorded_at timestamptz(6) NOT NULL,
    user_id bigint,
    content varchar(10000),
    sent_at timestamptz(6),
    updated_at timestamptz(6),
    created_position bigint,
    UNIQUE (chat_id, position),
    UNIQUE (message_id, version),
    CHECK (CASE WHEN type = 'message.deleted' THEN
        user_id IS NULL AND content IS NULL AND sent_at IS NULL AND updated_at IS NULL AND created_position IS NULL
    ELSE
        user_id IS NOT NULL AND content IS NOT NULL AND sent_at IS NOT NULL AND created_position IS NOT NULL
        AND created_position BETWEEN 1 AND position
    END)
);

CREATE TABLE message_outbox (
    event_id uuid PRIMARY KEY,
    chat_id bigint NOT NULL,
    message_id bigint NOT NULL,
    position bigint NOT NULL CHECK (position > 0),
    version bigint NOT NULL CHECK (version > 0),
    type text NOT NULL CHECK (type IN ('message.created', 'message.updated', 'message.deleted')),
    recorded_at timestamptz(6) NOT NULL,
    published_at timestamptz(6),
    indexed_at timestamptz(6)
);
