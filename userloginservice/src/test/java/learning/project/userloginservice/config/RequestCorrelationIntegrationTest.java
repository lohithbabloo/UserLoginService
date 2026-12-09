package learning.project.userloginservice.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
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
    @Autowired JwtAuthCustomFilter jwtFilter;
    @Autowired JwtService jwtService;
    @Autowired OAuthUserRepository users;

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

        HttpResponse<String> csrfDenied = send("/api/v1/user", id, "POST");
        // Existing security policy protects /error: container redispatch turns the
        // CSRF filter's 403 into 401. Correlation must span both dispatches.
        assertEquals(401, csrfDenied.statusCode());
        assertEquals(id, csrfDenied.headers().firstValue("X-Request-ID").orElseThrow());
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
    @Import({SecurityConfig.class, RequestLoggingConfig.class, ProbeController.class})
    static class TestApplication {
        @Bean JwtService jwtService() { return mock(JwtService.class); }
        @Bean OAuthUserRepository users() { return mock(OAuthUserRepository.class); }
        @Bean JwtAuthCustomFilter jwtFilter(JwtService jwt, OAuthUserRepository users) {
            return new JwtAuthCustomFilter(jwt, users);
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
        @GetMapping({"/auth/v1/correlation-test", "/api/v1/github/correlation-test"})
        String probe() { return MDC.get("requestId"); }
    }
}
