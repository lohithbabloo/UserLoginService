package learning.project.userloginservice.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnProperty("app.oidc.issuer")
public class Revocations {
    private final JdbcTemplate db;

    Revocations(JdbcTemplate db) { this.db = db; }

    public record Status(boolean active, long verifyBefore) {}

    public Status status(String client, String subject, String sid) {
        long now = System.currentTimeMillis();
        Long expiry = db.queryForObject("""
            select max(s.expiry_time) from oidc_session_link l
            join spring_session s on s.session_id=l.provider_session and s.principal_name=l.subject
            join oauth_user u on u.id=l.subject and u.user_status='Active'
            where l.client_id=? and l.subject=? and l.sid=?
            and not exists(select 1 from revoked_sso where provider_session=l.provider_session)
            """, Long.class, client, subject, sid);
        return expiry == null || expiry <= now ? new Status(false, now)
                : new Status(true, Math.min(expiry, now + 300_000));
    }

    // Serialize grant creation, exchange and sign-out for the same account on every replica.
    static void lock(JdbcTemplate db, String subject) {
        db.queryForObject("select id from oauth_user where id=? for update", String.class, subject);
    }

    @Transactional
    public void end(String subject, String session, boolean all) {
        lock(db, subject);
        var targets = db.queryForList("""
            select session_id from spring_session where principal_name=? and (? or session_id=?)
            union select provider_session from oidc_session_link where subject=? and (? or provider_session=?)
            """, String.class, subject, all, session, subject, all, session);
        for (String id : targets) {
            db.update("insert into revoked_sso(provider_session) values (?) on conflict do nothing", id);
            db.update("""
                insert into logout_outbox(client_id,subject,sid)
                select distinct client_id,subject,sid from oidc_session_link
                where provider_session=? and subject=? on conflict do nothing
                """, id, subject);
            db.update("""
                delete from oauth2_authorization where id in
                (select authorization_id from oidc_session_link where provider_session=? and subject=?)
                """, id, subject);
            db.update("delete from spring_session where session_id=? and principal_name=?", id, subject);
        }
        if (all) db.update("delete from auth_session where user_id=?", subject);
    }
}