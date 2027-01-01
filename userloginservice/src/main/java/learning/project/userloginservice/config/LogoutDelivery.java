package learning.project.userloginservice.config;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jwt.*;
import java.net.URI;
import java.net.http.*;
import java.time.*;
import java.util.*;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.*;
import org.springframework.security.oauth2.server.authorization.settings.AuthorizationServerSettings;
import org.springframework.stereotype.Component;

@Component
@EnableScheduling
@ConditionalOnProperty("app.oidc.issuer")
public class LogoutDelivery {
    private final JdbcTemplate db;
    private final RSAKey key;
    private final String issuer;
    private final Map<String,URI> destinations;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    @org.springframework.beans.factory.annotation.Autowired
    LogoutDelivery(JdbcTemplate db, JWKSet keys, AuthorizationServerSettings settings, TrustedRedirects redirects) {
        this(db,keys,settings,Map.of("devsync",URI.create(redirects.origin()+"/logout/connect/back-channel/authify")));
    }

    LogoutDelivery(JdbcTemplate db, JWKSet keys, AuthorizationServerSettings settings, Map<String,URI> destinations) {
        this.db = db;
        this.issuer = settings.getIssuer();
        this.key = (RSAKey) keys.getKeys().stream().filter(JWK::isPrivate).findFirst().orElseThrow();
        this.destinations = Map.copyOf(destinations);
    }

    record Event(UUID id, String client, String subject, String sid, int attempts) {}

    String sign(Event event) throws JOSEException {
        Instant now = Instant.now();
        var claims = new JWTClaimsSet.Builder().issuer(issuer).audience(event.client()).subject(event.subject())
                .jwtID(event.id().toString()).issueTime(Date.from(now)).expirationTime(Date.from(now.plusSeconds(120)))
                .claim("sid",event.sid()).claim("events",Map.of("http://schemas.openid.net/event/backchannel-logout",Map.of()))
                .build();
        var token = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID())
                .type(new JOSEObjectType("logout+jwt")).build(), claims);
        token.sign(new RSASSASigner(key));
        return token.serialize();
    }

    // Claim one row at a time. A crash leaves a short lease, never a lost notification.
    @Scheduled(fixedDelayString="${app.oidc.delivery-ms:5000}", initialDelayString="${app.oidc.delivery-ms:5000}")
    public void deliver() {
        for (int i=0; i<20; i++) {
            var events = db.query("""
                update logout_outbox set attempts=attempts+1,due_at=now()+interval '30 seconds'
                where jti=(select jti from logout_outbox where delivered_at is null and due_at<=now()
                           order by due_at limit 1 for update skip locked)
                returning jti,client_id,subject,sid,attempts
                """, (rs,n)->new Event(rs.getObject(1,UUID.class),rs.getString(2),rs.getString(3),
                        rs.getString(4),rs.getInt(5)));
            if (events.isEmpty()) return;
            var event = events.get(0);
            try {
                URI destination = destinations.get(event.client());
                if (destination == null) throw new IllegalStateException("Unregistered destination");
                var request = HttpRequest.newBuilder(destination).timeout(Duration.ofSeconds(4))
                        .header("Content-Type","application/x-www-form-urlencoded")
                        .POST(HttpRequest.BodyPublishers.ofString("logout_token="+sign(event))).build();
                int status = http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
                if (status == 200 || status == 204) {
                    db.update("update logout_outbox set delivered_at=now() where jti=?",event.id());
                    continue;
                }
            } catch (InterruptedException stop) {
                Thread.currentThread().interrupt();
                return;
            } catch (Exception failure) {
                // Keep tokens, identities and remote responses out of logs.
            }
            db.update("update logout_outbox set due_at=now()+? * interval '1 second' where jti=?",
                    Math.min(300,1 << Math.min(event.attempts(),9)),event.id());
            if (event.attempts() == 5 || event.attempts()%100 == 0)
                LoggerFactory.getLogger(LogoutDelivery.class).error("Back-channel logout delivery remains pending");
        }
    }
}