-- For a NEW empty Authify PostgreSQL schema only. Existing deployments start at their next migration.
CREATE TABLE oauth_user (
    id varchar(255) PRIMARY KEY,
    username varchar(255),
    github_username varchar(255),
    email_address varchar(255),
    create_date timestamp,
    devsync_user_onboarded boolean,
    user_status varchar(255) NOT NULL
);
CREATE TABLE oauth_provider (
    id varchar(255) PRIMARY KEY,
    oauth_provider varchar(255) NOT NULL,
    provider_id varchar(255) NOT NULL,
    create_date timestamp,
    token_status varchar(255),
    oauth_user_id varchar(255) NOT NULL REFERENCES oauth_user(id)
);