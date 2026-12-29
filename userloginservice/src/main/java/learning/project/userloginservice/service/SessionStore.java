package learning.project.userloginservice.service;

import java.time.Instant;
import java.util.UUID;

import io.jsonwebtoken.Claims;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SessionStore {
    private final JdbcTemplate db;

    public SessionStore(JdbcTemplate db) {
        this.db = db;
    }

    public record Grant(UUID id, int generation, Instant expiry) {}

    @Transactional
    public Grant open(String user) {
        db.update("delete from auth_session where expires_at <= now()");
        UUID id = UUID.randomUUID();
        return db.queryForObject("""
                insert into auth_session(session_id, user_id, expires_at)
                values (?, ?, date_trunc('second', now()) + interval '1 hour')
                returning expires_at
                """, (rs, i) -> new Grant(id, 0, rs.getTimestamp(1).toInstant()), id, user);
    }

    private UUID id(Claims claims) {
        if (!(claims.get("sid") instanceof String value)) return null;
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    public boolean active(Claims claims) {
        UUID sid = id(claims);
        return sid != null && Boolean.TRUE.equals(db.queryForObject("""
                select exists(select 1 from auth_session
                    where session_id = ? and user_id = ? and expires_at > now())
                """, Boolean.class, sid, claims.getSubject()));
    }

    @Transactional
    public Grant rotate(Claims claims) {
        UUID sid = id(claims);
        if (sid == null || !(claims.get("gen") instanceof Integer generation)) return null;
        var rows = db.query("""
                select generation, expires_at, rotated_at > clock_timestamp() - interval '10 seconds' as recent
                from auth_session where session_id = ? and user_id = ? and expires_at > now()
                for update
                """, (rs, i) -> new Locked(rs.getInt(1), rs.getTimestamp(2).toInstant(),
                        rs.getBoolean(3)), sid, claims.getSubject());
        if (rows.isEmpty()) return null;
        Locked row = rows.get(0);
        // Concurrent tabs may present the same cookie. Return the same generation
        // without moving the overlap window or extending the session.
        if (row.recent() && (generation == row.generation() || generation == row.generation() - 1)) {
            return new Grant(sid, row.generation(), row.expiry());
        }
        if (generation != row.generation()) {
            revoke(claims);
            return null;
        }
        db.update("update auth_session set generation = generation + 1, rotated_at = clock_timestamp() where session_id = ?", sid);
        return new Grant(sid, generation + 1, row.expiry());
    }

    private record Locked(int generation, Instant expiry, boolean recent) {}

    public void revoke(Claims claims) {
        UUID sid = id(claims);
        if (sid != null) db.update("delete from auth_session where session_id = ? and user_id = ?", sid, claims.getSubject());
    }

    public void revokeAll(String user) {
        db.update("delete from auth_session where user_id = ?", user);
    }
}
