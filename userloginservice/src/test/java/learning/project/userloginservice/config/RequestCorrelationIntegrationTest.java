package learning.project.userloginservice.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import learning.project.userloginservice.service.SessionStore;
import learning.project.userloginservice.service.GithubTokenCipher;
import learning.project.userloginservice.controller.UserController;
import learning.project.userloginservice.operation.UserOperation;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.web.servlet.DelegatingFilterProxyRegistrationBean;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import learning.project.userloginservice.controller.AuthenticationController;
import learning.project.userloginservice.service.OauthUserService;
import learning.project.userloginservice.util.CookieUtil;
import learning.project.userloginservice.repository.OAuthProviderRepository;
import io.jsonwebtoken.ExpiredJwtException;
import java.util.concurrent.atomic.AtomicInteger;
import java.net.CookieManager;
import java.net.CookiePolicy;
import tools.jackson.databind.json.JsonMapper;
import java.util.Map;

import io.jsonwebtoken.Jwts;
import jakarta.servlet.ServletContext;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.service.JwtAuthCustomFilter;
import learning.project.userloginservice.service.JwtService;
import learning.project.userloginservice.service.OauthFailureHandler;
import learning.project.userloginservice.service.OauthSuccessHandler;

// Real embedded servlet/security chains, isolated from local secrets, DB and GitHub.
@SpringBootTest(classes = RequestCorrelationIntegrationTest.TestApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.location=optional:classpath:/correlation-test-not-present.properties",
            "app.jwt.secret=test-only-unused-by-mock",
            "app.jwt.expiration-minutes=15"
        })
class RequestCorrelationIntegrationTest {
    @Value("${local.server.port}")
    int port;
    @Autowired ServletContext servletContext;
    @Autowired RequestLoggingConfig registrations;
    @Autowired DelegatingFilterProxyRegistrationBean securityRegistration;
    @Autowired SessionStore sessions;
    @Autowired JwtAuthCustomFilter jwtFilter;
    @Autowired JwtService jwtService;
    @Autowired OAuthUserRepository users;
    @Autowired OauthSuccessHandler successHandler;
    @Autowired OauthFailureHandler failureHandler;

    @Test
    void actuatorIsClosedAndProviderRequiresExplicitConfiguration() throws Exception {
        assertEquals(401, send("/actuator/env", "test-closed", "GET").statusCode());
        assertEquals(401, send("/.well-known/openid-configuration", "test-closed", "GET").statusCode());
    }

    @BeforeEach
    void resetTestState() {
        reset(jwtService, users, successHandler, failureHandler, sessions);
        when(sessions.active(any())).thenReturn(true);
        when(sessions.rotate(any())).thenReturn(new SessionStore.Grant(UUID.randomUUID(), 1,
                java.time.Instant.now().plusSeconds(600)));
        ProbeController.WRITES.set(0);
    }

    private HttpResponse<String> send(String path, String id, String method) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("X-Request-ID", id);
        if (method.equals("POST")) builder.POST(HttpRequest.BodyPublishers.noBody());
        return HttpClient.newHttpClient().send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void realServletRegistrationIsSingleAndPrecedesSecurity() {
        assertTrue(registrations.correlationIdFilterRegistration().getOrder() < securityRegistration.getOrder());
        assertFalse(registrations.jwtFilterServletRegistration(jwtFilter).isEnabled());
        assertEquals(1, servletContext.getFilterRegistrations().values().stream()
                .filter(filter -> filter.getClassName().equals(CorrelationIdFilter.class.getName())).count());
        assertTrue(servletContext.getFilterRegistrations().values().stream()
                .noneMatch(filter -> filter.getClassName().equals(JwtAuthCustomFilter.class.getName())));
    }

    @Test
    void publicRequestsSeeMdcAndSecurityRejectionsRetainHeader() throws Exception {
        String id = UUID.randomUUID().toString();
        HttpResponse<String> allowed = send("/auth/v1/correlation-test", id, "GET");
        assertEquals(200, allowed.statusCode());
        assertEquals(id, allowed.body());
        assertEquals(id, allowed.headers().firstValue("X-Request-ID").orElseThrow());

        HttpResponse<String> unauthorized = send("/api/v1/github/repos", id, "GET");
        assertEquals(401, unauthorized.statusCode());
        assertEquals(id, unauthorized.headers().firstValue("X-Request-ID").orElseThrow());
        HttpResponse<String> head = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create("http://localhost:" + port + "/api/v1/github/repos"))
                .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, head.statusCode());
        assertEquals("ACCESS_TOKEN_MISSING", head.headers().firstValue("X-Auth-Error").orElseThrow());
        assertTrue(head.body().isEmpty());

        HttpResponse<String> csrfDenied = send("/api/v1/user", id, "POST");
        assertEquals(401, csrfDenied.statusCode());
        assertTrue(csrfDenied.body().contains("ACCESS_TOKEN_MISSING"));
        assertEquals(id, csrfDenied.headers().firstValue("X-Request-ID").orElseThrow());
    }

    private String endpoint(String path) { return "http://localhost:" + port + path; }

    private void activeAccess(String token, String userId) {
        when(jwtService.parseTokenAndRequireType(token, "JWT_TOKEN"))
                .thenReturn(Jwts.claims().setSubject(userId));
        OAuthUser user = new OAuthUser();
        user.setId(userId);
        user.setUserStatus("Active");
        when(users.findById(userId)).thenReturn(Optional.of(user));
        when(users.findByIdAndStatus(userId, "Active")).thenReturn(Optional.of(user));
    }

    @SuppressWarnings("unchecked")
    private String[] csrf() throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/auth/v1/csrf"))).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        Map<String, Object> body = JsonMapper.builder().build().readValue(response.body(), Map.class);
        String cookie = response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.startsWith("XSRF-TOKEN=")).findFirst().orElseThrow().split(";", 2)[0];
        return new String[] { (String) body.get("token"), cookie };
    }

    @Test
    void logoutRequiresCsrfAndClearsCookiesEvenWhenRepeated() throws Exception {
        var client = HttpClient.newHttpClient();
        var url = URI.create(endpoint("/auth/v1/logout"));
        var denied = client.send(HttpRequest.newBuilder(url).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(403, denied.statusCode());
        verify(sessions, never()).revoke(any());
        String[] csrf = csrf();
        var claims = Jwts.claims().setSubject("logout-user");
        when(jwtService.parseTokenAndRequireType("refresh", "RETRY_TOKEN")).thenReturn(claims);
        for (String cookies : new String[]{csrf[1] + "; RETRY_TOKEN=refresh", csrf[1]}) {
            var result = client.send(HttpRequest.newBuilder(url).header("Cookie", cookies)
                    .header("X-XSRF-TOKEN", csrf[0]).header("X-Request-ID", "185810ca-f241-4fb3-996e-3a0766b91235")
                    .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(204, result.statusCode());
            assertEquals("185810ca-f241-4fb3-996e-3a0766b91235", result.headers().firstValue("X-Request-ID").orElseThrow());
            for (String name : new String[]{"JWT_TOKEN", "RETRY_TOKEN"}) {
                assertTrue(result.headers().allValues("Set-Cookie").stream().anyMatch(value ->
                        value.startsWith(name + "=") && value.contains("Max-Age=0") && value.contains("HttpOnly")));
            }
        }
        verify(sessions).revoke(claims);
    }

    @Test
    void logoutAllUsesAuthenticatedPrincipal() throws Exception {
        String[] csrf = csrf();
        activeAccess("access", "current-user");
        var url = URI.create(endpoint("/api/v1/user/logout-all"));
        var result = HttpClient.newHttpClient().send(HttpRequest.newBuilder(url)
                .header("Cookie", csrf[1] + "; JWT_TOKEN=access").header("X-XSRF-TOKEN", csrf[0])
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(204, result.statusCode());
        verify(sessions).revokeAll("current-user");
    }

    @Test
    void expiredAccessIsDistinguishableAndRefreshIsCsrfProtectedAndBypassesAccessValidation() throws Exception {
        when(jwtService.parseTokenAndRequireType("expired-access", "JWT_TOKEN"))
                .thenThrow(new ExpiredJwtException(null, Jwts.claims(), "test-expiry"));
        HttpResponse<String> expired = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/api/v1/write-test"))).header("Cookie", "JWT_TOKEN=expired-access")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, expired.statusCode());
        assertTrue(expired.body().contains("ACCESS_TOKEN_EXPIRED"));
        assertTrue(expired.body().contains("\"rejectedBeforeExecution\":true"));
        assertEquals(0, ProbeController.WRITES.get());

        String[] csrf = csrf();
        activeAccess("renewed-access", "refresh-user");
        when(jwtService.parseTokenAndRequireType("valid-refresh", "RETRY_TOKEN"))
                .thenReturn(Jwts.claims().setSubject("refresh-user"));
        when(jwtService.generateToken(eq("refresh-user"), anyMap(), any())).thenReturn("renewed-access");
        HttpResponse<String> refreshed = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/auth/v1/refreshToken")))
                .header("Cookie", csrf[1] + "; RETRY_TOKEN=valid-refresh; JWT_TOKEN=expired-access")
                .header("X-XSRF-TOKEN", csrf[0]).POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(204, refreshed.statusCode());
        assertTrue(refreshed.headers().allValues("Set-Cookie").stream()
                .anyMatch(value -> value.startsWith("JWT_TOKEN=renewed-access") && value.contains("HttpOnly")));
        verify(jwtService, times(1)).parseTokenAndRequireType("expired-access", "JWT_TOKEN");

        HttpResponse<String> noCsrf = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/auth/v1/refreshToken"))).header("Cookie", "RETRY_TOKEN=valid-refresh")
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, noCsrf.statusCode());
        assertTrue(noCsrf.body().contains("CSRF_INVALID"));

        HttpResponse<String> replay = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/api/v1/write-test")))
                .header("Cookie", csrf[1] + "; JWT_TOKEN=renewed-access").header("X-XSRF-TOKEN", csrf[0])
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(200, replay.statusCode());
        assertEquals(1, ProbeController.WRITES.get());
    }

    @Test
    void authorizationAndCsrfFailuresHaveDifferentCodes() throws Exception {
        activeAccess("normal-access", "normal-user");
        HttpClient client = HttpClient.newHttpClient();
        HttpResponse<String> forbidden = client.send(HttpRequest.newBuilder(URI.create(endpoint("/api/v1/admin-test")))
                .header("Cookie", "JWT_TOKEN=normal-access").build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(403, forbidden.statusCode());
        assertTrue(forbidden.body().contains("ACCESS_DENIED"));
        HttpResponse<String> noCsrf = client.send(HttpRequest.newBuilder(URI.create(endpoint("/api/v1/write-test")))
                .header("Cookie", "JWT_TOKEN=normal-access").POST(HttpRequest.BodyPublishers.noBody()).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(403, noCsrf.statusCode());
        assertTrue(noCsrf.body().contains("CSRF_INVALID"));
        assertEquals(0, ProbeController.WRITES.get());
    }

    @Test
    void expiredRefreshProduces401AndGetCannotIssueTokens() throws Exception {
        String[] csrf = csrf();
        when(jwtService.parseTokenAndRequireType("expired-refresh", "RETRY_TOKEN"))
                .thenThrow(new ExpiredJwtException(null, Jwts.claims(), "test-expiry"));
        HttpResponse<String> response = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/auth/v1/refreshToken")))
                .header("Cookie", csrf[1] + "; RETRY_TOKEN=expired-refresh").header("X-XSRF-TOKEN", csrf[0])
                .POST(HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, response.statusCode());
        assertTrue(response.body().contains("REFRESH_TOKEN_EXPIRED"));
        assertEquals(2, response.headers().allValues("Set-Cookie").stream()
                .filter(value -> value.contains("Max-Age=0")).count());
        HttpResponse<String> get = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(endpoint("/auth/v1/refreshToken"))).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(405, get.statusCode());
        verify(jwtService, never()).generateToken(anyString(), anyMap(), any());
    }

    @Test
    void oauthStateMismatchCannotReachSuccessHandler() throws Exception {
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        HttpResponse<String> start = client.send(HttpRequest.newBuilder(URI.create(endpoint(
                "/oauth2/authorization/github?returnTo=http%3A%2F%2Flocalhost%3A3001%2Frepo%2Fcommits")))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(302, start.statusCode());
        doAnswer(invocation -> { ((jakarta.servlet.http.HttpServletResponse) invocation.getArgument(1)).setStatus(401); return null; })
                .when(failureHandler).onAuthenticationFailure(any(), any(), any());
        HttpResponse<String> callback = client.send(HttpRequest.newBuilder(URI.create(endpoint(
                "/login/oauth2/code/github?code=test-code&state=incorrect-state"))).build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, callback.statusCode());
        verify(failureHandler).onAuthenticationFailure(any(), any(), any());
        verify(successHandler, never()).onAuthenticationSuccess(any(), any(), any());
    }

    @Test
    void anExistingHttpSessionCannotAuthenticateApiOrOtherProtectedRoutes() throws Exception {
        HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager(null, CookiePolicy.ACCEPT_ALL)).build();
        client.send(HttpRequest.newBuilder(URI.create(endpoint("/auth/v1/test-session"))).build(), HttpResponse.BodyHandlers.ofString());
        HttpResponse<String> response = client.send(HttpRequest.newBuilder(URI.create(endpoint("/private-test")))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertEquals(401, response.statusCode());
        assertTrue(response.body().contains("AUTHENTICATION_REQUIRED"));
    }

    @Test
    void mdcExistsInsideActualJwtFilterAndAuthenticatedRoutesStillWork() throws Exception {
        String id = UUID.randomUUID().toString();
        when(jwtService.parseTokenAndRequireType("test-access-token", "JWT_TOKEN")).thenAnswer(invocation -> {
            assertEquals(id, MDC.get("requestId"));
            return Jwts.claims().setSubject("test-user");
        });
        OAuthUser user = new OAuthUser();
        user.setId("test-user");
        user.setUserStatus("Active");
        when(users.findById("test-user")).thenReturn(Optional.of(user));
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/github/correlation-test"))
                .header("X-Request-ID", id).header("Cookie", "JWT_TOKEN=test-access-token").build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertEquals(id, response.body());
        verify(jwtService, times(1)).parseTokenAndRequireType("test-access-token", "JWT_TOKEN");
    }

    @Test
    void corsPreflightAllowsRequestIdAndResponsesExposeIt() throws Exception {
        HttpRequest preflight = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/github/repos"))
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "http://localhost:3001")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "X-Request-ID").build();
        HttpResponse<String> response = HttpClient.newHttpClient().send(preflight, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode());
        assertTrue(response.headers().firstValue("Access-Control-Allow-Headers").orElseThrow()
                .toLowerCase().contains("x-request-id"));
        assertDoesNotThrow(() -> UUID.fromString(response.headers().firstValue("X-Request-ID").orElseThrow()));

        HttpRequest actual = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/auth/v1/correlation-test"))
                .header("Origin", "http://localhost:3001").build();
        HttpResponse<String> actualResponse = HttpClient.newHttpClient().send(actual, HttpResponse.BodyHandlers.ofString());
        assertEquals(200, actualResponse.statusCode());
        assertTrue(actualResponse.headers().firstValue("Access-Control-Expose-Headers").orElseThrow()
                .toLowerCase().contains("x-request-id"));
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration(excludeName = {
        "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
        "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
        "org.springframework.boot.data.jpa.autoconfigure.DataJpaRepositoriesAutoConfiguration"
    })
    @EnableMethodSecurity
    @Import({SecurityConfig.class, RequestLoggingConfig.class, TrustedRedirects.class, ProbeController.class,
        AuthenticationController.class, UserController.class, OauthUserService.class, CookieUtil.class})
    static class TestApplication {
        @Bean SessionStore sessions() { return mock(SessionStore.class); }
        @Bean UserOperation operation() { return mock(UserOperation.class); }
        @Bean GithubTokenCipher githubTokens() { return mock(GithubTokenCipher.class); }
        @Bean JwtService jwtService() { return mock(JwtService.class); }
        @Bean OAuthUserRepository users() { return mock(OAuthUserRepository.class); }
        @Bean OAuthProviderRepository providers() { return mock(OAuthProviderRepository.class); }
        @Bean JwtAuthCustomFilter jwtFilter(JwtService jwt, OAuthUserRepository users, SessionStore store) {
            return new JwtAuthCustomFilter(jwt, users, store);
        }
        @Bean OauthSuccessHandler successHandler() { return mock(OauthSuccessHandler.class); }
        @Bean OauthFailureHandler failureHandler() { return mock(OauthFailureHandler.class); }
        @Bean ClientRegistrationRepository clientRegistrations() {
            return new InMemoryClientRegistrationRepository(ClientRegistration.withRegistrationId("github")
                    .clientId("test-client").clientSecret("test-only")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("{baseUrl}/login/oauth2/code/{registrationId}")
                    .authorizationUri("https://example.invalid/authorize")
                    .tokenUri("https://example.invalid/token")
                    .userInfoUri("https://example.invalid/user").userNameAttributeName("id").build());
        }
    }

    @RestController
    static class ProbeController {
        static final AtomicInteger WRITES = new AtomicInteger();
        @GetMapping({"/auth/v1/correlation-test", "/api/v1/github/correlation-test"})
        String probe() { return MDC.get("requestId"); }
        @PostMapping("/api/v1/write-test")
        String write() { WRITES.incrementAndGet(); return "written"; }
        @GetMapping("/api/v1/admin-test")
        @PreAuthorize("hasRole('ADMIN')")
        String admin() { return "admin"; }
        @GetMapping("/auth/v1/test-session")
        String oldSession(jakarta.servlet.http.HttpServletRequest request) {
            request.getSession().setAttribute("SPRING_SECURITY_CONTEXT", new org.springframework.security.core.context.SecurityContextImpl(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("old-session", null,
                    java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_USER")))));
            return "session-created";
        }
        @GetMapping("/private-test")
        String privateRoute() { return "should-require-jwt"; }
    }
}
