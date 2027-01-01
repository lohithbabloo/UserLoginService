package learning.project.userloginservice.config;

import jakarta.servlet.http.*;
import java.io.IOException;
import java.util.Base64;
import java.nio.charset.StandardCharsets;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.util.HtmlUtils;

@RestController
@ConditionalOnProperty("app.oidc.issuer")
class LogoutEndpoints {
    private final Revocations sessions;
    private final RegisteredClientRepository clients;
    private final PasswordEncoder encoder;

    LogoutEndpoints(Revocations sessions, RegisteredClientRepository clients, PasswordEncoder encoder) {
        this.sessions = sessions;
        this.clients = clients;
        this.encoder = encoder;
    }

    @Bean
    @Order(0)
    SecurityFilterChain logoutRoutes(HttpSecurity http) {
        return http.securityMatcher("/internal/v1/session-status","/connect/logout","/connect/logout-all")
                .logout(l -> l.disable())
                .csrf(c -> c.ignoringRequestMatchers("/internal/v1/session-status"))
                .authorizeHttpRequests(a -> a.requestMatchers("/internal/v1/session-status").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e.authenticationEntryPoint((r,s,x) -> s.setStatus(401))).build();
    }

    record Probe(String subject, String sid) {}

    @PostMapping("/internal/v1/session-status")
    Revocations.Status status(@RequestBody Probe probe, HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        String header = request.getHeader("Authorization");
        if (header != null && header.startsWith("Basic ") && header.length() < 2048) {
            try {
                String[] pair = new String(Base64.getDecoder().decode(header.substring(6)),
                        StandardCharsets.UTF_8).split(":",2);
                var client = clients.findByClientId(pair[0]);
                if (pair.length == 2 && client != null && client.getClientSecret() != null
                        && encoder.matches(pair[1],client.getClientSecret())) {
                    return sessions.status(client.getId(),probe.subject(),probe.sid());
                }
            } catch (IllegalArgumentException malformed) {
                // Do not return decoder details.
            }
        }
        response.setStatus(401);
        return null;
    }

    private boolean valid(HttpServletRequest request, String clientId, String hint, String target) {
        var client = clients.findByClientId(clientId);
        return client != null && client.getPostLogoutRedirectUris().contains(target)
                && hint.equals(request.getSession().getAttribute("authify.sid"))
                && sessions.status(client.getId(),request.getUserPrincipal().getName(),hint).active();
    }

    @GetMapping(value="/connect/logout", produces="text/html")
    String confirm(@RequestParam("client_id") String client, @RequestParam("logout_hint") String hint,
            @RequestParam("post_logout_redirect_uri") String target, CsrfToken csrf,
            HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Referrer-Policy","no-referrer");
        response.setHeader("Content-Security-Policy","default-src 'none'; form-action 'self'; frame-ancestors 'none'");
        if (!valid(request,client,hint,target)) {
            response.setStatus(400);
            return "This sign-out request does not match your current session.";
        }
        return """
            <!doctype html><title>Authify sign out</title><h1>Sign out of Authify?</h1>
            <form method="post" action="/connect/logout">
            <input type="hidden" name="_csrf" value="%s">
            <input type="hidden" name="client_id" value="%s">
            <input type="hidden" name="logout_hint" value="%s">
            <input type="hidden" name="post_logout_redirect_uri" value="%s">
            <button>Sign out on this device</button>
            <button formaction="/connect/logout-all">Sign out on every device</button></form>
            """.formatted(csrf.getToken(),HtmlUtils.htmlEscape(client),HtmlUtils.htmlEscape(hint),HtmlUtils.htmlEscape(target));
    }

    @PostMapping({"/connect/logout","/connect/logout-all"})
    void finish(@RequestParam("client_id") String client, @RequestParam("logout_hint") String hint,
            @RequestParam("post_logout_redirect_uri") String target,
            HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (!valid(request,client,hint,target)) {
            response.setStatus(400);
            return;
        }
        boolean all = request.getServletPath().equals("/connect/logout-all");
        var session = request.getSession();
        sessions.end(request.getUserPrincipal().getName(),session.getId(),all);
        session.invalidate();
        response.setStatus(303);
        response.setHeader("Location",target);
    }
}