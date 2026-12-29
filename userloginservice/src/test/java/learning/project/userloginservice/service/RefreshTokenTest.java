package learning.project.userloginservice.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.security.SecureRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import jakarta.servlet.http.Cookie;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.util.CookieUtil;

class RefreshTokenTest {
    private final JwtService jwt = new JwtService();
    private final OAuthUserRepository users = mock(OAuthUserRepository.class);
    private final OauthUserService service = new OauthUserService();

    @BeforeEach
    void setup() {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        ReflectionTestUtils.setField(jwt, "secret", Base64.getEncoder().encodeToString(key));
        SessionStore sessions = mock(SessionStore.class);
        when(sessions.rotate(any())).thenAnswer(call -> {
            io.jsonwebtoken.Claims claims = call.getArgument(0);
            return new SessionStore.Grant(java.util.UUID.randomUUID(), 1, claims.getExpiration().toInstant());
        });
        ReflectionTestUtils.setField(service, "sessions", sessions);
        ReflectionTestUtils.setField(service, "jwtService", jwt);
        ReflectionTestUtils.setField(service, "userRepo", users);
        ReflectionTestUtils.setField(service, "cookieUtil", new CookieUtil(jwt));
        OAuthUser user = new OAuthUser();
        user.setId("test-user");
        user.setUserStatus("Active");
        when(users.findByIdAndStatus("test-user", "Active")).thenReturn(Optional.of(user));
    }

    private String token(String type, Duration duration) {
        return jwt.generateToken("test-user", Map.of("type", type), duration);
    }

    @Test
    void validSignedRefreshIssuesAccessWithoutExtendingRefreshExpiry() {
        MockHttpServletRequest request = new MockHttpServletRequest();
        String original = token("RETRY_TOKEN", Duration.ofMinutes(5));
        request.setCookies(new Cookie("RETRY_TOKEN", original));
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertEquals(204, service.getRefreshToken(request, response).getStatusCode().value());
        assertEquals(2, response.getHeaders("Set-Cookie").size());
        var rotated = jwt.parseTokenAndRequireType(response.getCookie("RETRY_TOKEN").getValue(), "RETRY_TOKEN");
        assertEquals(1, rotated.get("gen"));
        assertEquals(jwt.extractExpiration(original), rotated.getExpiration());
        String cookie = response.getHeader("Set-Cookie");
        assertTrue(cookie.startsWith("JWT_TOKEN="));
        assertTrue(cookie.contains("HttpOnly"));
        String access = cookie.substring("JWT_TOKEN=".length()).split(";", 2)[0];
        assertEquals("test-user", jwt.parseTokenAndRequireType(access, "JWT_TOKEN").getSubject());
    }

    @Test
    void missingExpiredMalformedWrongTypeAndTamperedRefreshAreRejected() {
        String valid = token("RETRY_TOKEN", Duration.ofMinutes(5));
        String[] tokens = { null, token("RETRY_TOKEN", Duration.ofMinutes(-1)), "not-a-jwt",
            token("JWT_TOKEN", Duration.ofMinutes(5)), valid.substring(0, valid.lastIndexOf('.') + 1) + "invalid-signature" };
        for (String value : tokens) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            if (value != null) request.setCookies(new Cookie("RETRY_TOKEN", value));
            MockHttpServletResponse response = new MockHttpServletResponse();
            assertEquals(401, service.getRefreshToken(request, response).getStatusCode().value());
            assertEquals(2, response.getHeaders("Set-Cookie").size());
            assertTrue(response.getHeaders("Set-Cookie").stream().allMatch(cookie -> cookie.contains("Max-Age=0")));
        }
    }

    @Test
    void disabledOrDeletedUserCannotRefresh() {
        when(users.findByIdAndStatus("test-user", "Active")).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setCookies(new Cookie("RETRY_TOKEN", token("RETRY_TOKEN", Duration.ofMinutes(5))));
        assertEquals(401, service.getRefreshToken(request, new MockHttpServletResponse()).getStatusCode().value());
    }
}
