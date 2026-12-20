CREATE TABLE notification (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    type varchar(64) NOT NULL,
    title varchar(160) NOT NULL CHECK (btrim(title) <> ''),
    body varchar(4000) NOT NULL CHECK (btrim(body) <> ''),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    read_at timestamptz
);

CREATE INDEX notification_inbox ON notification (user_id, created_at DESC, id DESC);
CREATE INDEX notification_unread ON notification (user_id, created_at DESC, id DESC) WHERE read_at IS NULL;
