package learning.project.userloginservice.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.SignatureAlgorithm;
import io.jsonwebtoken.security.Keys;
import jakarta.servlet.http.Cookie;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthUserRepository;

class JwtAuthCustomFilterTest {
    private final JwtService jwt = new JwtService();
    private final OAuthUserRepository users = mock(OAuthUserRepository.class);
    private final SessionStore sessions = mock(SessionStore.class);
    private final JwtAuthCustomFilter filter = new JwtAuthCustomFilter(jwt, users, sessions);
    private byte[] key;

    @BeforeEach
    void setup() {
        when(sessions.active(any())).thenReturn(true);
        key = new byte[32];
        new SecureRandom().nextBytes(key);
        ReflectionTestUtils.setField(jwt, "secret", Base64.getEncoder().encodeToString(key));
        OAuthUser user = new OAuthUser();
        user.setId("test-user");
        user.setUserStatus("Active");
        when(users.findById("test-user")).thenReturn(Optional.of(user));
    }

    @AfterEach
    void cleanup() { SecurityContextHolder.clearContext(); }

    private String token(String type, Duration duration) {
        return jwt.generateToken("test-user", Map.of("type", type), duration);
    }

    @Test
    void validSignedAccessAuthenticatesNormalApiAccess() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/github/repos");
        request.setCookies(new Cookie("JWT_TOKEN", token("JWT_TOKEN", Duration.ofMinutes(5))));
        AtomicInteger operations = new AtomicInteger();
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertTrue(SecurityContextHolder.getContext().getAuthentication().isAuthenticated());
            assertEquals("test-user", ((OAuthUser) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getId());
            operations.incrementAndGet();
        });
        assertEquals(1, operations.get());
    }

    @Test
    void expiredMissingWrongTypeMalformedAndNonExpiringTokensCannotReachOperations() throws Exception {
        String withoutExpiry = Jwts.builder().setSubject("test-user").claim("type", "JWT_TOKEN")
                .signWith(Keys.hmacShaKeyFor(key), SignatureAlgorithm.HS256).compact();
        String[] tokens = { token("JWT_TOKEN", Duration.ofMinutes(-1)), null, "invalid-jwt",
            token("RETRY_TOKEN", Duration.ofMinutes(5)), withoutExpiry };
        String[] codes = { "ACCESS_TOKEN_EXPIRED", "ACCESS_TOKEN_MISSING", "ACCESS_TOKEN_INVALID",
            "ACCESS_TOKEN_INVALID", "ACCESS_TOKEN_INVALID" };
        AtomicInteger operations = new AtomicInteger();
        for (int i = 0; i < tokens.length; i++) {
            MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/user");
            if (tokens[i] != null) request.setCookies(new Cookie("JWT_TOKEN", tokens[i]));
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, (req, res) -> operations.incrementAndGet());
            assertEquals(401, response.getStatus());
            assertTrue(response.getContentAsString().contains(codes[i]));
            assertTrue(response.getContentAsString().contains("\"rejectedBeforeExecution\":true"));
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
        assertEquals(0, operations.get());
    }

    @Test
    void revokedSessionCannotReachOperation() throws Exception {
        when(sessions.active(any())).thenReturn(false);
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/user");
        request.setCookies(new Cookie("JWT_TOKEN", token("JWT_TOKEN", Duration.ofMinutes(5))));
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> fail("Revoked session reached operation"));
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("SESSION_REVOKED"));
    }

    @Test
    void disabledUsersAreRejectedEvenWithValidTokens() throws Exception {
        OAuthUser disabled = new OAuthUser();
        disabled.setUserStatus("Disabled");
        when(users.findById("test-user")).thenReturn(Optional.of(disabled));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/github/repos");
        request.setCookies(new Cookie("JWT_TOKEN", token("JWT_TOKEN", Duration.ofMinutes(5))));
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> fail("Disabled user reached operation"));
        assertEquals(401, response.getStatus());
        assertTrue(response.getContentAsString().contains("ACCOUNT_UNAVAILABLE"));
    }
}
