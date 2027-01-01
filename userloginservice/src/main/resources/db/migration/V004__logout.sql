-- Apply after V003 before starting the new issuer.
CREATE INDEX oidc_subject_session ON oidc_session_link(subject,provider_session);
CREATE TABLE revoked_sso (
    provider_session text PRIMARY KEY,
    revoked_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE logout_outbox (
    jti uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    client_id text NOT NULL,
    subject text NOT NULL,
    sid text NOT NULL,
    attempts integer NOT NULL DEFAULT 0,
    due_at timestamptz NOT NULL DEFAULT now(),
    delivered_at timestamptz,
    UNIQUE(client_id,subject,sid)
);
CREATE INDEX pending_logout ON logout_outbox(due_at) WHERE delivered_at IS NULL;