package learning.project.userloginservice.config;

import java.io.IOException;
import java.util.List;
import jakarta.servlet.http.*;
import learning.project.userloginservice.service.OauthUserService;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.savedrequest.HttpSessionRequestCache;

record ProviderLogin(OauthUserService users, OAuth2AuthorizedClientService clients, String issuer) {
    void complete(HttpServletRequest request, HttpServletResponse response, OAuth2AuthenticationToken auth)
            throws IOException {
        clients.removeAuthorizedClient("github-sso", auth.getName());
        var cache = new HttpSessionRequestCache();
        var saved = cache.getRequest(request, response);
        cache.removeRequest(request, response);
        response.setHeader("Cache-Control", "no-store");
        if (saved == null || !saved.getRedirectUrl().startsWith(issuer + "/oauth2/authorize?")) {
            response.setStatus(400);
            return;
        }
        try {
            Object githubId = auth.getPrincipal().getAttribute("id");
            String subject = users.signIn(String.valueOf(githubId));
            request.getSession().setAttribute("authify.sid", java.util.UUID.randomUUID().toString());
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                    subject, null, List.of(new SimpleGrantedAuthority("ROLE_USER"))));
            new HttpSessionSecurityContextRepository().saveContext(context, request, response);
            response.sendRedirect(saved.getRedirectUrl());
        } catch (DisabledException disabled) {
            response.setStatus(403);
        }
    }
}
