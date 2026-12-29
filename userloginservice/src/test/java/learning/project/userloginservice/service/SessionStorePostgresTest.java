package learning.project.userloginservice.service;

import static org.junit.jupiter.api.Assertions.*;

import static org.mockito.Mockito.*;
import java.util.UUID;
import java.util.Optional;
import java.util.Base64;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import learning.project.userloginservice.dto.OAuthUserInfo;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.repository.OAuthProviderRepository;
import learning.project.userloginservice.util.CookieUtil;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;

@EnabledIfEnvironmentVariable(named = "AUTH_TEST_JDBC_URL", matches = "jdbc:postgresql://.+")
class SessionStorePostgresTest {
    private Claims claims(String user, SessionStore.Grant grant) {
        Claims claims = Jwts.claims().setSubject(user);
        claims.put("sid", grant.id().toString());
        claims.put("gen", grant.generation());
        return claims;
    }

    private void verifyLoginLifecycle(SessionStore store, TransactionTemplate tx) {
        var jwt = new JwtService();
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        ReflectionTestUtils.setField(jwt, "secret", Base64.getEncoder().encodeToString(key));
        var service = new OauthUserService();
        var users = mock(OAuthUserRepository.class);
        var profile = mock(OAuthUserInfo.class);
        when(profile.getOAuthProvider()).thenReturn("github");
        when(profile.getId()).thenReturn("42");
        when(profile.getAccessToken()).thenReturn("synthetic");
        byte[] providerKey = new byte[32];
        new java.security.SecureRandom().nextBytes(providerKey);
        ReflectionTestUtils.setField(service, "githubTokens",
                new GithubTokenCipher(Base64.getEncoder().encodeToString(providerKey), ""));
        when(users.save(any(OAuthUser.class))).thenAnswer(call -> {
            OAuthUser user = call.getArgument(0);
            user.setId("login-user");
            when(users.findByIdAndStatus("login-user", "Active")).thenReturn(Optional.of(user));
            return user;
        });
        ReflectionTestUtils.setField(service, "userRepo", users);
        ReflectionTestUtils.setField(service, "providerRepo", mock(OAuthProviderRepository.class));
        ReflectionTestUtils.setField(service, "jwtService", jwt);
        ReflectionTestUtils.setField(service, "cookieUtil", new CookieUtil(jwt));
        ReflectionTestUtils.setField(service, "sessions", store);
        var login = new MockHttpServletResponse();
        tx.executeWithoutResult(status -> service.saveOauthUser(profile, login));
        var original = jwt.parseTokenAndRequireType(login.getCookie("JWT_TOKEN").getValue(), "JWT_TOKEN");
        assertTrue(store.active(original));
        var request = new MockHttpServletRequest();
        request.setCookies(login.getCookie("RETRY_TOKEN"));
        var renewed = new MockHttpServletResponse();
        assertEquals(204, tx.execute(status -> service.getRefreshToken(request, renewed)).getStatusCode().value());
        var access = jwt.parseTokenAndRequireType(renewed.getCookie("JWT_TOKEN").getValue(), "JWT_TOKEN");
        assertEquals(original.get("sid"), access.get("sid"));
        assertEquals(1, access.get("gen"));
        request.setCookies(renewed.getCookie("RETRY_TOKEN"));
        tx.executeWithoutResult(status -> service.logout(request, new MockHttpServletResponse()));
        assertFalse(store.active(original));
        assertFalse(store.active(access));
        assertEquals(401, tx.execute(status -> service.getRefreshToken(request, new MockHttpServletResponse()))
                .getStatusCode().value());
    }

    @Test
    void rotationRacesReuseRevocationAndExpiry() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("AUTH_TEST_JDBC_URL"),
                System.getenv("AUTH_TEST_USER"), System.getenv("AUTH_TEST_PASSWORD"));
        var db = new JdbcTemplate(source);
        String schema = "session_test_" + UUID.randomUUID().toString().replace("-", "");
        db.execute("create schema " + schema);
        try {
            source.setSchema(schema);
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V001__auth_sessions.sql")).execute(source);
            var store = new SessionStore(db);
            var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
            verifyLoginLifecycle(store, tx);
            var first = store.open("a");
            var original = claims("a", first);
            var second = claims("a", store.open("a"));
            var unrelated = claims("b", store.open("b"));
            assertFalse(store.active(claims("b", first)));
            assertFalse(store.active(Jwts.claims().setSubject("a")));
            var pool = Executors.newFixedThreadPool(2);
            SessionStore.Grant rotated;
            try {
                var one = pool.submit(() -> tx.execute(status -> store.rotate(original)));
                var two = pool.submit(() -> tx.execute(status -> store.rotate(original)));
                rotated = one.get(10, TimeUnit.SECONDS);
                assertEquals(rotated, two.get(10, TimeUnit.SECONDS));
                assertEquals(1, rotated.generation());
                assertEquals(first.expiry(), rotated.expiry());
            } finally {
                pool.shutdownNow();
            }
            db.update("update auth_session set rotated_at = now() - interval '30 seconds' where session_id = ?", first.id());
            assertNull(tx.execute(status -> store.rotate(original)));
            assertFalse(store.active(claims("a", rotated)));
            assertTrue(store.active(second));
            store.revoke(second);
            assertFalse(store.active(second));
            assertNull(store.rotate(second));
            var third = claims("a", store.open("a"));
            var fourth = claims("a", store.open("a"));
            store.revokeAll("a");
            assertFalse(store.active(third));
            assertFalse(store.active(fourth));
            assertTrue(store.active(unrelated));
            db.update("update auth_session set expires_at = now() - interval '1 minute'");
            assertFalse(store.active(unrelated));
            assertNull(store.rotate(unrelated));
        } finally {
            source.setSchema(null);
            db.execute("drop schema " + schema + " cascade");
        }
    }
}
