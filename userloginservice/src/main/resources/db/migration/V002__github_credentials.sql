-- Apply before starting the upgraded Authify version. Keep old writers offline.
ALTER TABLE oauth_provider ADD COLUMN IF NOT EXISTS encrypted_access_token text;
-- Legacy records are read only by the one-time migration. New installations
-- may have been created directly from the updated entity.
ALTER TABLE oauth_provider ADD COLUMN IF NOT EXISTS access_token text;
ALTER TABLE oauth_provider ALTER COLUMN access_token DROP NOT NULL;
