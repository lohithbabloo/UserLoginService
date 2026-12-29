CREATE TABLE IF NOT EXISTS auth_session (
    session_id uuid PRIMARY KEY,
    user_id text NOT NULL,
    generation integer NOT NULL DEFAULT 0,
    rotated_at timestamptz,
    expires_at timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS auth_session_user_idx ON auth_session (user_id);
CREATE INDEX IF NOT EXISTS auth_session_expiry_idx ON auth_session (expires_at);
