package learning.project.userloginservice.config;

import static org.junit.jupiter.api.Assertions.*;
import java.net.*;
import java.net.http.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import com.sun.net.httpserver.HttpServer;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.*;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.SignedJWT;
import learning.project.userloginservice.UserloginserviceApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

@EnabledIfEnvironmentVariable(named="AUTH_TEST_JDBC_URL", matches="jdbc:postgresql://.+")
class ProviderFlowTest {
    final HttpClient browser = HttpClient.newHttpClient();
    final JsonMapper json = new JsonMapper();
    final String verifier = "a".repeat(64);
    final String secret = UUID.randomUUID().toString();
    final String hash = "{bcrypt}" + new BCryptPasswordEncoder().encode(secret);
    final AtomicInteger logins = new AtomicInteger();
    final String secondSecret = UUID.randomUUID().toString();
    String clientName = "devsync";
    String cookie, issuer, callback, github, schema, authorize;
    int port;

    HttpResponse<String> send(String path, String form) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Forwarded-Host", URI.create(issuer).getHost()).header("X-Forwarded-Proto","https");
        if (form != null) {
            request.header("Authorization","Basic " + Base64.getEncoder().encodeToString((clientName + ":" + (clientName.equals("second") ? secondSecret : secret)).getBytes()))
                    .header("Content-Type","application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form));
        } else if (cookie != null) request.header("Cookie",cookie);
        var response = browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
        for (String header : response.headers().allValues("set-cookie")) {
            if (header.startsWith("SESSION=")) cookie = header.split(";")[0];
            assertFalse(header.startsWith("JWT_TOKEN="));
        }
        return response;
    }

    String redirect(String path) throws Exception {
        var response = send(path, null);
        assertEquals(302, response.statusCode(), path.split("[?]")[0]);
        return response.headers().firstValue("Location").orElseThrow();
    }

    String param(String url, String name) {
        return UriComponentsBuilder.fromUriString(url).build().getQueryParams().getFirst(name);
    }

    String start() throws Exception {
        String next = redirect(authorize);
        assertTrue(next.endsWith("/oauth2/authorization/github-sso"));
        String upstream = redirect("/oauth2/authorization/github-sso");
        assertTrue(upstream.startsWith(github));
        return param(upstream, "state");
    }

    String code(String url) {
        assertTrue(url.startsWith(callback + "?"));
        assertEquals("test-state", param(url, "state"));
        return Objects.requireNonNull(param(url,"code"));
    }

    HttpResponse<String> exchange(String code, String proof) throws Exception {
        return send("/oauth2/token", "grant_type=authorization_code&code=" + code
                + "&redirect_uri=" + callback + "&code_verifier=" + proof);
    }

    SignedJWT token(String code, RSAKey key) throws Exception {
        var response = exchange(code, verifier);
        assertEquals(200, response.statusCode());
        var tokens = json.readTree(response.body());
        assertFalse(tokens.has("refresh_token"));
        var jwt = SignedJWT.parse(tokens.get("id_token").asString());
        assertTrue(jwt.verify(new RSASSAVerifier(key.toPublicJWK())));
        var claims = jwt.getJWTClaimsSet();
        assertEquals(issuer, claims.getIssuer());
        assertEquals(List.of(clientName), claims.getAudience());
        assertEquals("test-nonce", claims.getStringClaim("nonce"));
        assertNotNull(claims.getStringClaim("sid"));
        assertFalse(cookie.contains(claims.getStringClaim("sid")));
        return jwt;
    }

    void verifyDelivery(JdbcTemplate db, org.springframework.context.ConfigurableApplicationContext app,
            RSAKey key) throws Exception {
        var receiver = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        var seen = new java.util.concurrent.ConcurrentHashMap<String,Integer>();
        receiver.createContext("/", exchange -> {
            try {
                String body = new String(exchange.getRequestBody().readAllBytes());
                var token = SignedJWT.parse(body.substring("logout_token=".length()));
                var claims = token.getJWTClaimsSet();
                if (!token.verify(new RSASSAVerifier(key.toPublicJWK())) ||
                        !claims.getAudience().equals(List.of(exchange.getRequestURI().getPath().substring(1))) ||
                        !issuer.equals(claims.getIssuer()) || claims.getClaim("nonce") != null ||
                        claims.getClaim("events")==null) throw new IllegalStateException();
                int attempt = seen.merge(claims.getJWTID(),1,Integer::sum);
                exchange.sendResponseHeaders(attempt==1 ? 503 : 200,-1);
            } catch (Exception invalid) { exchange.sendResponseHeaders(400,-1); }
            finally { exchange.close(); }
        });
        receiver.start();
        try {
            String base = "http://127.0.0.1:"+receiver.getAddress().getPort();
            var destinations = Map.of("devsync",URI.create(base+"/devsync"),"second",URI.create(base+"/second"));
            for (int i=0;i<2;i++) {
                db.update("update logout_outbox set due_at=now()");
                new LogoutDelivery(db,new JWKSet(key),app.getBean(org.springframework.security.oauth2.server
                        .authorization.settings.AuthorizationServerSettings.class),destinations).deliver();
                assertEquals(i*4,db.queryForObject(
                        "select count(*) from logout_outbox where delivered_at is not null",Integer.class));
            }
            assertEquals(4,seen.size());
        } finally { receiver.stop(0); }
    }

    void logout(String sid, boolean all, String origin) throws Exception {
        String params = "client_id=devsync&logout_hint="+sid+"&post_logout_redirect_uri="+origin+"/";
        var confirm = send("/connect/logout?"+params,null);
        assertEquals(200,confirm.statusCode());
        var match = java.util.regex.Pattern.compile("name=\"_csrf\" value=\"([^\"]+)").matcher(confirm.body());
        assertTrue(match.find());
        var uri = URI.create("http://127.0.0.1:"+port+"/connect/logout"+(all?"-all":""));
        for (boolean valid : List.of(false,true)) {
            var req = HttpRequest.newBuilder(uri).header("Cookie",cookie)
                    .header("Content-Type","application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(params+(valid?"&_csrf="+match.group(1):""))).build();
            var result = browser.send(req,HttpResponse.BodyHandlers.discarding());
            assertEquals(valid?303:403,result.statusCode());
        }
    }

    @Test
    void loginAndRestart(@TempDir Path temp) throws Exception {
        var fixture = json.readTree(new ClassPathResource("authify-contract.json").getInputStream());
        issuer = fixture.get("issuer").asString();
        String origin = fixture.get("origin").asString();
        callback = origin + fixture.get("callback").asString();
        String challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(verifier.getBytes()));
        authorize = "/oauth2/authorize?response_type=code&scope=openid&client_id=devsync&redirect_uri=" + callback
                + "&state=test-state&nonce=test-nonce&code_challenge_method=S256&code_challenge=" + challenge;
        var mock = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        github = "http://127.0.0.1:" + mock.getAddress().getPort();
        mock.createContext("/", e -> {
            boolean token = e.getRequestURI().getPath().equals("/token");
            if (token) logins.incrementAndGet();
            byte[] body = (token ? "{\"access_token\":\"mock-only\",\"token_type\":\"Bearer\"}"
                    : "{\"id\":42101,\"login\":\"fixture\"}").getBytes();
            e.getResponseHeaders().set("Content-Type","application/json");
            e.sendResponseHeaders(200, body.length);
            e.getResponseBody().write(body);
            e.close();
        });
        String url = System.getenv("AUTH_TEST_JDBC_URL");
        var source = new DriverManagerDataSource(url,System.getenv("AUTH_TEST_USER"),System.getenv("AUTH_TEST_PASSWORD"));
        var db = new JdbcTemplate(source);
        schema = "provider_" + UUID.randomUUID().toString().replace("-","");
        db.execute("create schema " + schema);
        mock.start();
        var replicas = new ArrayList<org.springframework.context.ConfigurableApplicationContext>();
        try {
            source.setSchema(schema);
            db.execute("create table oauth_user(id text primary key, username text, github_username text, email_address text,"
                    + "create_date timestamp, devsync_user_onboarded boolean, user_status text)");
            db.execute("create table oauth_provider(id text primary key, oauth_provider text, provider_id text,"
                    + "create_date timestamp, token_status text, oauth_user_id text)");
            for (String migration : List.of("V001__auth_sessions","V002__github_credentials","V003__oidc","V004__logout")) {
                db.execute(new String(new ClassPathResource("db/migration/" + migration + ".sql").getContentAsByteArray()));
            }
            var first = new RSAKeyGenerator(2048).keyID("first").generate();
            var second = new RSAKeyGenerator(2048).keyID("second").generate();
            var file = temp.resolve("keys.json");
            String sid = null, subject = null;
            for (int pass=0; pass<3; pass++) {
                var key = pass == 0 ? first : second;
                var set = pass == 0 ? new JWKSet(first) : new JWKSet(List.of(second, first.toPublicJWK()));
                Files.writeString(file, set.toString(false));
                if (pass == 2) replicas.forEach(org.springframework.context.ConfigurableApplicationContext::close);
                var app = new SpringApplicationBuilder(UserloginserviceApplication.class).run(
                        "--spring.config.location=optional:classpath:/no-local-settings.properties",
                        "--server.address=127.0.0.1","--server.port=0","--server.forward-headers-strategy=framework",
                        "--spring.datasource.hikari.maximum-pool-size=3",
                        "--spring.datasource.url=" + url, "--spring.datasource.hikari.schema=" + schema,
                        "--spring.datasource.username=" + System.getenv("AUTH_TEST_USER"),
                        "--spring.datasource.password=" + Objects.toString(System.getenv("AUTH_TEST_PASSWORD"),""),
                        "--spring.session.jdbc.initialize-schema=never","--spring.jpa.hibernate.ddl-auto=none",
                        "--app.jwt.secret=fixture","--app.jwt.expiration-minutes=15",
                        "--GITHUB_TOKEN_KEY=" + Base64.getEncoder().encodeToString(new byte[32]),
                        "--GITHUB_TOKEN_PREVIOUS_KEY=","--GITHUB_TOKEN_MIGRATE=false",
                        "--app.oidc.delivery-ms=3600000","--app.oidc.issuer=" + issuer,"--app.devsync.origin=" + origin,
                        "--app.oidc.client-hash=" + hash,"--app.oidc.key-file=" + file,
                        "--spring.security.oauth2.client.registration.github-sso.provider=mock",
                        "--spring.security.oauth2.client.registration.github-sso.client-id=mock",
                        "--spring.security.oauth2.client.registration.github-sso.client-secret=mock",
                        "--spring.security.oauth2.client.registration.github-sso.authorization-grant-type=authorization_code",
                        "--spring.security.oauth2.client.registration.github-sso.redirect-uri=" + issuer + "/login/oauth2/code/github",
                        "--spring.security.oauth2.client.provider.mock.authorization-uri=" + github + "/authorize",
                        "--spring.security.oauth2.client.provider.mock.token-uri=" + github + "/token",
                        "--spring.security.oauth2.client.provider.mock.user-info-uri=" + github + "/user",
                        "--spring.security.oauth2.client.provider.mock.user-name-attribute=id");
                replicas.add(app);
                port = app.getEnvironment().getProperty("local.server.port",Integer.class);
                var discovery = json.readTree(send("/.well-known/openid-configuration",null).body());
                assertEquals(issuer, discovery.get("issuer").asString());
                assertEquals(issuer + "/oauth2/authorize", discovery.get("authorization_endpoint").asString());
                assertEquals(issuer + "/oauth2/token", discovery.get("token_endpoint").asString());
                assertEquals(issuer + "/oauth2/jwks", discovery.get("jwks_uri").asString());
                var client = app.getBean(org.springframework.security.oauth2.server.authorization.client
                        .RegisteredClientRepository.class).findByClientId(fixture.get("client").asString());
                assertEquals(Set.of(callback), client.getRedirectUris());
                assertEquals(Set.of(origin + fixture.get("postLogout").asString()),client.getPostLogoutRedirectUris());
                assertTrue(client.getClientSettings().isRequireProofKey());
                assertEquals(Set.of("openid"),client.getScopes());
                var jwks = JWKSet.parse(send("/oauth2/jwks",null).body());
                assertEquals(pass == 0 ? 1 : 2, jwks.getKeys().size());
                assertFalse(jwks.getKeys().stream().anyMatch(JWK::isPrivate));
                if (pass == 0) {
                    assertEquals(401,send("/login/oauth2/code/github?error=access_denied&state=" + start(),null).statusCode());
                    String pending = start();
                    assertEquals(401,send("/login/oauth2/code/github?code=mock&state=wrong",null).statusCode());
                    String resume = redirect("/login/oauth2/code/github?code=mock&state=" + pending);
                    assertTrue(resume.startsWith(issuer + "/oauth2/authorize?"));
                    authorize = resume.substring(issuer.length());
                }
                String code = code(redirect(authorize));
                var claims = token(code,key).getJWTClaimsSet();
                if (pass == 0) {
                    subject = claims.getSubject();
                    sid = claims.getStringClaim("sid");
                    assertEquals(400,exchange(code,verifier).statusCode());
                }
                assertEquals(sid,claims.getStringClaim("sid"));
                assertEquals(subject,claims.getSubject());
                assertEquals(1,logins.get());
                assertEquals(pass + 1, db.queryForObject(
                        "select count(*) from oidc_session_link where sid=? and subject=? and client_id='devsync'",
                        Integer.class, sid, subject));
                assertNotEquals(sid, db.queryForObject(
                        "select distinct provider_session from oidc_session_link", String.class));
                assertEquals(1, app.getBean(org.springframework.security.core.session.SessionRegistry.class)
                        .getAllSessions(subject, false).size());
                assertEquals(401,send("/api/v1/github/repos",null).statusCode());
                assertEquals(0,db.queryForObject("select count(*) from auth_session",Integer.class));
                assertEquals(0,db.queryForObject("select count(*) from oauth_provider where encrypted_access_token is not null",Integer.class));
                if (pass == 2) {
                    assertEquals(400,exchange(code(redirect(authorize)),"b".repeat(64)).statusCode());
                    var wrong = send(authorize.replace(callback,callback + "/wrong"),null);
                    assertEquals(400,wrong.statusCode());
                    assertTrue(wrong.headers().firstValue("Location").isEmpty());
                    var identity = app.getBean(learning.project.userloginservice.service.OauthUserService.class);
                    db.update("update oauth_provider set token_status='Inactive', encrypted_access_token=null");
                    assertEquals(subject, identity.signIn(fixture.get("githubId").asString()));
                    assertNull(db.queryForObject("select username from oauth_user",String.class));
                    assertNotEquals(subject, identity.signIn(fixture.get("otherGithubId").asString()));
                    var service = app.getBean(Revocations.class);
                    assertTrue(service.status("devsync",subject,sid).active());
                    assertFalse(service.status("other",subject,sid).active());
                    var probe = HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/internal/v1/session-status"))
                            .header("Content-Type","application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(
                                    Map.of("subject",subject,"sid",sid))));
                    assertEquals(401,browser.send(probe.build(),HttpResponse.BodyHandlers.discarding()).statusCode());
                    probe.header("Authorization","Basic "+Base64.getEncoder().encodeToString(("devsync:"+secret).getBytes()));
                    assertTrue(json.readTree(browser.send(probe.build(),HttpResponse.BodyHandlers.ofString())
                            .body()).get("active").asBoolean());
                    var repo = app.getBean(org.springframework.security.oauth2.server.authorization.client
                            .RegisteredClientRepository.class);
                    repo.save(org.springframework.security.oauth2.server.authorization.client.RegisteredClient
                            .from(client).id("second").clientId("second")
                            .clientSecret("{bcrypt}" + new BCryptPasswordEncoder().encode(secondSecret)).build());
                    clientName = "second";
                    token(code(redirect(authorize.replace("client_id=devsync","client_id=second"))),key);
                    clientName = "devsync";
                    assertTrue(service.status("second",subject,sid).active());
                    String firstCookie = cookie;
                    cookie = null;
                    String next = redirect("/login/oauth2/code/github?code=mock&state=" + start());
                    var otherClaims = token(code(redirect(next.substring(issuer.length()))),key).getJWTClaimsSet();
                    String otherSid = otherClaims.getStringClaim("sid");
                    assertNotEquals(sid, otherSid);
                    String otherCookie = cookie;
                    cookie = firstCookie;
                    String outstanding = code(redirect(authorize));
                    logout(sid,false,origin);
                    assertEquals(400,exchange(outstanding,verifier).statusCode());
                    assertFalse(service.status("devsync",subject,sid).active());
                    assertTrue(service.status("devsync",subject,otherSid).active());
                    assertEquals(2,db.queryForObject("select count(*) from logout_outbox",Integer.class));
                    cookie = otherCookie;
                    String disabledCode = code(redirect(authorize));
                    db.update("update oauth_user set user_status='Disabled' where id=?",subject);
                    assertEquals(400,exchange(disabledCode, verifier).statusCode());
                    assertThrows(org.springframework.security.authentication.DisabledException.class,
                            () -> identity.signIn(fixture.get("githubId").asString()));
                    db.update("update oauth_user set user_status='Active' where id=?",subject);
                    cookie = null;
                    String third = redirect("/login/oauth2/code/github?code=mock&state=" + start());
                    String thirdSid = token(code(redirect(third.substring(issuer.length()))),key)
                            .getJWTClaimsSet().getStringClaim("sid");
                    cookie = otherCookie;
                    logout(otherSid,true,origin);
                    assertFalse(service.status("devsync",subject,thirdSid).active());
                    verifyDelivery(db, app, key);
                    assertEquals(4,db.queryForObject("select count(*) from logout_outbox",Integer.class));
                    assertFalse(service.status("devsync",subject,otherSid).active());

                }
            }
        } finally {
            replicas.forEach(org.springframework.context.ConfigurableApplicationContext::close);
            mock.stop(0);
            source.setSchema(null);
            db.execute("drop schema " + schema + " cascade");
        }
    }
}
