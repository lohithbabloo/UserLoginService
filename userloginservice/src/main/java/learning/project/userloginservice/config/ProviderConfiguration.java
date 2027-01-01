package learning.project.userloginservice.config;

import java.nio.file.*;
import java.net.URI;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.source.JWKSource;
import com.nimbusds.jose.proc.SecurityContext;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.service.OauthUserService;
import learning.project.userloginservice.util.Constants;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.*;
import org.springframework.security.oauth2.server.authorization.settings.*;
import org.springframework.security.oauth2.server.authorization.token.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;
import static org.springframework.security.config.Customizer.withDefaults;

@Configuration
@ConditionalOnProperty("app.oidc.issuer")
class ProviderConfiguration {
    @Bean
    org.springframework.security.core.session.SessionRegistry sessionRegistry(
            org.springframework.session.jdbc.JdbcIndexedSessionRepository sessions) {
        return new org.springframework.session.security.SpringSessionBackedSessionRegistry<>(sessions);
    }

    @Bean
    ProviderLogin providerLogin(OauthUserService users, OAuth2AuthorizedClientService clients,
            AuthorizationServerSettings settings) {
        return new ProviderLogin(users, clients, settings.getIssuer());
    }

    @Bean
    @Order(1)
    SecurityFilterChain protocol(HttpSecurity http) {
        var server = new OAuth2AuthorizationServerConfigurer();
        var cache = new HttpSessionRequestCache();
        cache.setRequestMatcher(r -> "GET".equals(r.getMethod()) && "/oauth2/authorize".equals(r.getRequestURI()));
        http.securityMatcher(server.getEndpointsMatcher())
            .with(server, s -> s.oidc(withDefaults()))
            .requestCache(c -> c.requestCache(cache))
            .authorizeHttpRequests(a -> a.anyRequest().authenticated())
            .exceptionHandling(e -> e.authenticationEntryPoint(
                    new LoginUrlAuthenticationEntryPoint("/oauth2/authorization/github-sso")));
        return http.build();
    }

    @Bean
    AuthorizationServerSettings settings(Environment env, TrustedRedirects redirects) {
        String issuer = env.getRequiredProperty("app.oidc.issuer");
        URI uri = URI.create(issuer);
        if (!"https".equals(uri.getScheme()) || uri.getHost() == null || uri.getUserInfo() != null
                || !issuer.equals("https://" + uri.getRawAuthority())
                || !redirects.origin().startsWith("https://") || redirects.origin().equalsIgnoreCase(issuer)) {
            throw new IllegalArgumentException("Separate HTTPS origins required");
        }
        return AuthorizationServerSettings.builder().issuer(issuer).build();
    }

    @Bean
    JWKSet signingSet(Environment env) throws Exception {
        var keys = JWKSet.parse(Files.readString(Path.of(env.getRequiredProperty("app.oidc.key-file"))));
        if (keys.getKeys().stream().filter(JWK::isPrivate).count() != 1 ||
                keys.getKeys().stream().anyMatch(k -> !(k instanceof RSAKey) || k.getKeyID() == null || k.size() < 2048)
                || keys.getKeys().stream().map(JWK::getKeyID).distinct().count() != keys.getKeys().size()) {
            throw new IllegalArgumentException("Invalid signing key set");
        }
        return keys;
    }

    @Bean
    JWKSource<SecurityContext> keys(JWKSet keys) {
        return (selector, context) -> selector.select(keys);
    }

    @Bean
    RegisteredClientRepository clients(JdbcTemplate db, TrustedRedirects redirects, Environment env,
            org.springframework.transaction.support.TransactionTemplate transaction) {
        String hash = env.getRequiredProperty("app.oidc.client-hash");
        if (!hash.startsWith("{bcrypt}$2")) throw new IllegalArgumentException("Expected encoded client secret");
        var repo = new JdbcRegisteredClientRepository(db);
        var client = RegisteredClient.withId("devsync").clientId("devsync").clientSecret(hash)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirects.origin() + "/login/oauth2/code/authify")
                .postLogoutRedirectUri(redirects.origin() + "/").scope("openid")
                .clientSettings(ClientSettings.builder().requireProofKey(true).build()).build();
        transaction.executeWithoutResult(status -> {
            db.execute("select pg_advisory_xact_lock(741023)");
            repo.save(client);
        });
        return repo;
    }

    @Bean
    OAuth2AuthorizationConsentService consents(JdbcTemplate db, RegisteredClientRepository clients) {
        return new JdbcOAuth2AuthorizationConsentService(db, clients);
    }

    @Bean
    OAuth2AuthorizationService authorizations(JdbcTemplate db, RegisteredClientRepository clients) {
        return new LinkedAuthorizations(db, clients);
    }

    @Bean
    OAuth2TokenCustomizer<JwtEncodingContext> sessionClaims(JdbcTemplate db, OAuthUserRepository users, JWKSet keys) {
        String kid = keys.getKeys().stream().filter(JWK::isPrivate).findFirst().orElseThrow().getKeyID();
        return context -> {
            context.getJwsHeader().keyId(kid);
            if (!"id_token".equals(context.getTokenType().getValue())) return;
            String subject = context.getPrincipal().getName();
            var matches = db.queryForList("""
                    select l.sid from oidc_session_link l join spring_session s on s.session_id=l.provider_session
                    where l.authorization_id=? and l.subject=? and l.client_id=? and s.principal_name=l.subject
                    and not exists(select 1 from revoked_sso where provider_session=l.provider_session) and s.expiry_time>?
                    """, String.class, context.getAuthorization().getId(), subject,
                    context.getRegisteredClient().getClientId(), System.currentTimeMillis());
            if (matches.size() != 1 || users.findByIdAndStatus(subject, Constants.STATUS_ACTIVE).isEmpty()) {
                throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
            }
            context.getClaims().subject(subject).claim("sid", matches.get(0));
        };
    }
}
