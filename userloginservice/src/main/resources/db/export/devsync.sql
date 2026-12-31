-- Run once via psql with -v issuer=https://... -v ticket=... after V003.
-- Protect stdout as private data. The fixed key prevents accidental repeated exports.
\set ON_ERROR_STOP on
BEGIN ISOLATION LEVEL REPEATABLE READ;
CREATE TABLE IF NOT EXISTS devsync_export_audit (
    batch text PRIMARY KEY, issuer text NOT NULL, ticket text NOT NULL,
    operator_name text DEFAULT current_user, exported_at timestamptz DEFAULT now(),
    exported_count bigint NOT NULL
);
CREATE TEMP TABLE verified_mapping ON COMMIT DROP AS
SELECT :'issuer'::text AS issuer, u.id AS subject,
       nullif(trim(u.username), '') AS display_name,
       coalesce(u.devsync_user_onboarded, false) AS onboarding_complete
FROM oauth_user u JOIN oauth_provider p ON p.oauth_user_id=u.id
WHERE u.user_status='Active' AND p.oauth_provider='github'
  AND p.provider_id ~ '^[1-9][0-9]{0,19}$'
  AND (SELECT count(*) FROM oauth_provider q
       WHERE q.oauth_user_id=u.id AND q.oauth_provider='github')=1;
INSERT INTO devsync_export_audit(batch,issuer,ticket,exported_count)
SELECT 'devsync-v1', :'issuer', :'ticket', count(*) FROM verified_mapping;
COPY verified_mapping TO STDOUT WITH CSV HEADER;
COMMIT;
