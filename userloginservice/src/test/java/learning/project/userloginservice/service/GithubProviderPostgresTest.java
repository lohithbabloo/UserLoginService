package learning.project.userloginservice.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import learning.project.userloginservice.config.TrustedRedirects;
import learning.project.userloginservice.controller.GithubController;
import learning.project.userloginservice.controller.GithubDisconnectController;
import org.springframework.mock.http.client.reactive.MockClientHttpRequest;
import org.springframework.web.reactive.function.client.ExchangeStrategies;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.operation.GithubOperation;
import learning.project.userloginservice.repository.OAuthProviderRepository;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.util.CookieUtil;
import learning.project.userloginservice.util.DevSyncCommonCode;
import reactor.core.publisher.Mono;

@EnabledIfEnvironmentVariable(named = "AUTH_TEST_JDBC_URL", matches = "jdbc:postgresql://.+")
class GithubProviderPostgresTest {
    @Test
    void loginReloginApiCallsMigrationAndRotation() throws Exception {
        var source = new DriverManagerDataSource(System.getenv("AUTH_TEST_JDBC_URL"),
                System.getenv("AUTH_TEST_USER"), System.getenv("AUTH_TEST_PASSWORD"));
        var db = new JdbcTemplate(source);
        String schema = "github_test_" + UUID.randomUUID().toString().replace("-", "");
        db.execute("create schema " + schema);
        var factory = new LocalContainerEntityManagerFactoryBean();
        try {
            source.setSchema(schema);
            factory.setDataSource(source);
            factory.setPackagesToScan("learning.project.userloginservice.model");
            factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
            factory.setJpaPropertyMap(Map.of("hibernate.hbm2ddl.auto", "create",
                    "hibernate.default_schema", schema));
            factory.afterPropertiesSet();
            var emf = factory.getObject();
            var repositories = new JpaRepositoryFactory(SharedEntityManagerCreator.createSharedEntityManager(emf));
            var tx = new TransactionTemplate(new JpaTransactionManager(emf));
            new ResourceDatabasePopulator(new ClassPathResource("db/migration/V001__auth_sessions.sql"),
                    new ClassPathResource("db/migration/V002__github_credentials.sql")).execute(source);
            verifyFlow(db, repositories, tx);
        } finally {
            factory.destroy();
            source.setSchema(null);
            db.execute("drop schema " + schema + " cascade");
        }
    }

    private void verifyFlow(JdbcTemplate db, JpaRepositoryFactory repositories, TransactionTemplate tx) {
        String key = GithubTokenCipherTest.key();
        var cipher = new GithubTokenCipher(key, "");
        var jwt = new JwtService();
        ReflectionTestUtils.setField(jwt, "secret", GithubTokenCipherTest.key());
        var service = new OauthUserService();
        var users = repositories.getRepository(OAuthUserRepository.class);
        var providers = repositories.getRepository(OAuthProviderRepository.class);
        ReflectionTestUtils.setField(service, "userRepo", users);
        ReflectionTestUtils.setField(service, "providerRepo", providers);
        ReflectionTestUtils.setField(service, "githubTokens", cipher);
        ReflectionTestUtils.setField(service, "sessions", new SessionStore(db));
        ReflectionTestUtils.setField(service, "cookieUtil", new CookieUtil(jwt));
        var clients = mock(OAuth2AuthorizedClientService.class);
        var handler = new OauthSuccessHandler(clients, service, new TrustedRedirects("http://localhost:3001"));
        var registration = ClientRegistration.withRegistrationId("github").clientId("test").clientSecret("synthetic-client-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://example.invalid/callback").authorizationUri("https://example.invalid/login")
                .tokenUri("https://example.invalid/token").build();
        var principal = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", 42, "login", "alice"), "id");
        var auth = new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "github");
        var expected = new AtomicReference<String>();
        var calls = new AtomicInteger();
        var client = WebClient.builder().exchangeFunction(request -> {
            assertEquals("https", request.url().getScheme());
            assertEquals("api.github.com", request.url().getHost());
            assertTrue(("Bearer " + expected.get()).equals(request.headers().getFirst(HttpHeaders.AUTHORIZATION)));
            calls.incrementAndGet();
            String body = switch (request.url().getPath()) {
                case "/user" -> "{\"login\":\"alice\"}";
                case "/user/repos" -> "[{\"name\":\"repo\"}]";
                case "/repos/alice/repo/commits" -> "[{\"sha\":\"abcdef0\"}]";
                case "/repos/alice/repo/commits/abcdef0" -> "{\"sha\":\"abcdef0\"}";
                case "/repos/alice/repo/languages" -> "{\"Java\":12}";
                default -> throw new AssertionError("Unexpected provider path");
            };
            return Mono.just(ClientResponse.create(HttpStatus.OK)
                    .header("Content-Type", "application/json").body(body).build());
        }).build();
        var github = new GithubService(new GithubClientApi(client, cipher, "https://api.github.com"));
        var controller = new GithubController();
        ReflectionTestUtils.setField(controller, "githubOperation",
                new GithubOperation(github, new DevSyncCommonCode(providers)));
        String userId = null;
        for (String fixture : List.of("first-fixture", "second-fixture")) {
            expected.set(fixture);
            when(clients.loadAuthorizedClient("github", "42")).thenReturn(new OAuth2AuthorizedClient(registration,
                    "42", new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, fixture,
                            Instant.now(), Instant.now().plusSeconds(600))));
            var response = new MockHttpServletResponse();
            tx.executeWithoutResult(status -> assertDoesNotThrow(() -> handler.onAuthenticationSuccess(
                    new MockHttpServletRequest(), response, auth)));
            assertEquals(302, response.getStatus());
            assertNotNull(response.getCookie("RETRY_TOKEN"));
            var subject = jwt.parseTokenAndRequireType(response.getCookie("JWT_TOKEN").getValue(), "JWT_TOKEN").getSubject();
            if (userId != null) assertEquals(userId, subject);
            userId = subject;
            assertEquals(1, db.queryForObject("select count(*) from oauth_provider", Integer.class));
            assertNull(db.queryForObject("select access_token from oauth_provider", String.class));
            var envelope = db.queryForObject("select encrypted_access_token from oauth_provider", String.class);
            assertFalse(envelope.contains(fixture));
            var user = users.findById(subject).orElseThrow();
            assertTrue(controller.getUserInfo(user).getBody().toString().contains("alice"));
            assertEquals("repo", controller.getUserRepositoriesData(user).getBody().get(0).getName());
            assertEquals("abcdef0", controller.getRepoCommitDto(user, "repo").getBody().get(0).getSha());
            assertEquals("abcdef0", controller.getFileChangesForCommit(user, "repo", List.of("abcdef0")).getBody().get(0).getSha());
            assertEquals(12L, ((Map<?, ?>) controller.getRepoLanguageDensity(user, "repo").getBody()).get("Java"));
        }
        assertEquals(10, calls.get());
        var user = users.findById(userId).orElseThrow();
        db.update("update oauth_provider set encrypted_access_token=null, access_token=?", "legacy-fixture");
        assertThrows(GithubTokenCipher.CredentialUnavailable.class, () -> controller.getUserRepositoriesData(user));
        assertEquals(10, calls.get());
        db.update("""
                insert into oauth_provider(id, oauth_user_id, oauth_provider, provider_id, encrypted_access_token)
                values ('zzz', ?, 'github', '43', 'invalid')
                """, userId);
        var check = new GithubTokenMigration(db, cipher, false);
        assertThrows(IllegalStateException.class, () -> check.run(null));
        var migration = new GithubTokenMigration(db, cipher, true);
        assertThrows(GithubTokenCipher.CredentialUnavailable.class,
                () -> tx.executeWithoutResult(status -> migration.run(null)));
        assertEquals(1, db.queryForObject("select count(*) from oauth_provider where access_token is not null", Integer.class));
        db.update("delete from oauth_provider where id='zzz'");
        tx.executeWithoutResult(status -> migration.run(null));
        assertNull(db.queryForObject("select access_token from oauth_provider", String.class));
        check.run(null);
        expected.set("legacy-fixture");
        assertEquals("repo", controller.getUserRepositoriesData(user).getBody().get(0).getName());
        String next = GithubTokenCipherTest.key();
        var rotation = new GithubTokenMigration(db, new GithubTokenCipher(next, key), true);
        tx.executeWithoutResult(status -> rotation.run(null));
        String stored = db.queryForObject("select encrypted_access_token from oauth_provider", String.class);
        var rotated = new GithubTokenCipher(next, "");
        assertEquals("legacy-fixture", rotated.decrypt(userId, "42", stored));
        verifyDisconnect(db, tx, service, registration, user, rotated, providers);
    }

    private void verifyDisconnect(JdbcTemplate db, TransactionTemplate tx, OauthUserService service,
            ClientRegistration registration, OAuthUser user, GithubTokenCipher rotated, OAuthProviderRepository providers) {
        var status = new AtomicReference<>(HttpStatus.BAD_GATEWAY);
        var client = WebClient.builder().exchangeFunction(request -> {
            assertEquals("DELETE", request.method().name());
            assertEquals("https://api.github.com/applications/test/grant", request.url().toString());
            assertTrue(request.headers().getFirst(HttpHeaders.AUTHORIZATION).startsWith("Basic "));
            var output = new MockClientHttpRequest(request.method(), request.url());
            return request.writeTo(output, ExchangeStrategies.withDefaults())
                    .then(Mono.defer(output::getBodyAsString)).doOnError(error -> {
                        throw new AssertionError(error.getClass().getName());
                    }).map(body -> {
                        assertTrue(body.contains("access_token") && body.contains("legacy-fixture"));
                        return ClientResponse.create(status.get()).build();
                    });
        }).build();
        var disconnect = new GithubDisconnectController(new DevSyncCommonCode(providers), id -> registration,
                new GithubClientApi(client, rotated, "https://api.github.com"), service);
        var request = new MockHttpServletRequest();
        var response = new MockHttpServletResponse();
        assertThrows(GithubClientApi.GithubUnavailable.class, () -> disconnect.disconnect(user, request, response));
        assertEquals(2, db.queryForObject("select count(*) from auth_session", Integer.class));
        assertNotNull(db.queryForObject("select encrypted_access_token from oauth_provider", String.class));
        status.set(HttpStatus.NO_CONTENT);
        var result = tx.execute(ignored -> disconnect.disconnect(user, request, response));
        assertEquals(204, result.getStatusCode().value());
        assertEquals(0, db.queryForObject("select count(*) from auth_session", Integer.class));
        assertNull(db.queryForObject("select encrypted_access_token from oauth_provider", String.class));
        assertEquals(0, response.getCookie("JWT_TOKEN").getMaxAge());
        assertEquals(0, response.getCookie("RETRY_TOKEN").getMaxAge());
    }
}
