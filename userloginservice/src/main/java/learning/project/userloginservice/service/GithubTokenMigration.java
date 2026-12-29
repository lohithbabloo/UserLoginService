package learning.project.userloginservice.service;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class GithubTokenMigration implements ApplicationRunner {
    private final JdbcTemplate db;
    private final GithubTokenCipher cipher;
    private final boolean migrate;

    public GithubTokenMigration(JdbcTemplate db, GithubTokenCipher cipher,
            @Value("${GITHUB_TOKEN_MIGRATE:false}") boolean migrate) {
        this.migrate = migrate;
        this.db = db;
        this.cipher = cipher;
    }

    // Run once with traffic drained. Any unreadable row rolls back the entire cutover.
    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!migrate) {
            if (Boolean.TRUE.equals(db.queryForObject("""
                    select exists(select 1 from oauth_provider
                    where oauth_provider = 'github' and access_token is not null)
                    """, Boolean.class))) {
                throw new IllegalStateException("GitHub credentials require migration before serving traffic");
            }
            return;
        }
        db.query("""
                select id, oauth_user_id, provider_id, access_token, encrypted_access_token
                from oauth_provider where oauth_provider = 'github'
                and (access_token is not null or encrypted_access_token is not null)
                order by id for update
                """, rs -> {
            String user = rs.getString("oauth_user_id");
            String provider = rs.getString("provider_id");
            String legacy = rs.getString("access_token");
            String encrypted = rs.getString("encrypted_access_token");
            if (legacy != null && encrypted != null) {
                throw new IllegalStateException("Conflicting GitHub credential columns");
            }
            String token = encrypted == null ? legacy : cipher.decrypt(user, provider, encrypted);
            String replacement = cipher.encrypt(user, provider, token);
            db.update("update oauth_provider set encrypted_access_token = ?, access_token = null where id = ?",
                    replacement, rs.getString("id"));
        });
    }
}
