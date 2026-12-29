package learning.project.userloginservice.service;

import java.io.IOException;

import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Service;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import learning.project.userloginservice.dto.GithubUserInfo;

import learning.project.userloginservice.config.TrustedRedirects;
import learning.project.userloginservice.config.ReturnToAuthorizationRequestRepository;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;

@Service
public class OauthSuccessHandler implements AuthenticationSuccessHandler {
    private final OAuth2AuthorizedClientService oAuth2AuthorizedClientService;
    private final OauthUserService oauthUserService;
    private final TrustedRedirects redirects;

    public OauthSuccessHandler(OAuth2AuthorizedClientService oAuth2AuthorizedClientService,OauthUserService oauthUserService,
            TrustedRedirects redirects){
        this.oAuth2AuthorizedClientService = oAuth2AuthorizedClientService;
        this.oauthUserService = oauthUserService;
        this.redirects = redirects;
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException, ServletException {
        OAuth2AuthenticationToken auth = (OAuth2AuthenticationToken) authentication;
        String registration = auth.getAuthorizedClientRegistrationId();
        String principal = auth.getPrincipal().getName();
        try {
            OAuth2AuthorizedClient client = oAuth2AuthorizedClientService.loadAuthorizedClient(registration, principal);
            if (client == null || !"github".equals(registration)) {
                throw new GithubTokenCipher.CredentialUnavailable();
            }
            oauthUserService.saveOauthUser(new GithubUserInfo(auth.getPrincipal().getAttributes(),
                    registration, client.getAccessToken().getTokenValue()), response);
        } finally {
            // PostgreSQL is the only credential store after the callback.
            oAuth2AuthorizedClientService.removeAuthorizedClient(registration, principal);
        }
        if (request.getSession(false) != null) {
            request.getSession(false).removeAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY);
        }
        String destination = (String) request.getAttribute(ReturnToAuthorizationRequestRepository.RETURN_TO);
        response.setHeader("Cache-Control", "no-store");
        response.sendRedirect(redirects.destination(destination));
    }

}
