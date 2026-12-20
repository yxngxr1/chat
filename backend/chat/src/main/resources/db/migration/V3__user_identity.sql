-- Local users keep their ids. OIDC names and email addresses are display data.
ALTER TABLE app_user
    DROP CONSTRAINT app_user_username_key,
    DROP CONSTRAINT app_user_email_key,
    ALTER COLUMN username TYPE varchar(255),
    ALTER COLUMN username DROP NOT NULL,
    ALTER COLUMN email DROP NOT NULL,
    ALTER COLUMN password DROP NOT NULL,
    ALTER COLUMN role DROP NOT NULL,
    ADD COLUMN issuer text,
    ADD COLUMN subject text,
    ADD COLUMN profile_iat bigint,
    ADD COLUMN state varchar(20) NOT NULL DEFAULT 'ACTIVE',
    ADD COLUMN delete_attempts integer NOT NULL DEFAULT 0,
    ADD COLUMN retry_at timestamptz(6),
    ADD UNIQUE (issuer, subject),
    ADD CHECK ((issuer IS NULL AND subject IS NULL AND profile_iat IS NULL)
        OR (issuer IS NOT NULL AND issuer <> '' AND subject IS NOT NULL AND subject <> '' AND profile_iat IS NOT NULL)),
    ADD CHECK (state IN ('ACTIVE', 'DELETE_PENDING', 'DELETED')),
    ADD CHECK (CASE WHEN state = 'ACTIVE' THEN username IS NOT NULL AND email IS NOT NULL
        ELSE username IS NULL AND email IS NULL END),
    ADD CHECK (CASE WHEN state = 'ACTIVE' AND issuer IS NULL THEN password IS NOT NULL AND role IS NOT NULL
        ELSE password IS NULL AND role IS NULL END),
    ADD CHECK (CASE WHEN state = 'DELETE_PENDING' THEN issuer IS NOT NULL AND retry_at IS NOT NULL
        ELSE retry_at IS NULL END);

CREATE UNIQUE INDEX uq_local_username ON app_user(username) WHERE issuer IS NULL AND state = 'ACTIVE';
CREATE UNIQUE INDEX uq_local_email ON app_user(email) WHERE issuer IS NULL AND state = 'ACTIVE';
CREATE INDEX idx_pending_deletion ON app_user(retry_at, id) WHERE state = 'DELETE_PENDING';
