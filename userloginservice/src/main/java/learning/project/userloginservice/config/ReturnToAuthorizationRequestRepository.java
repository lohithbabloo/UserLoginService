package learning.project.userloginservice.config;

import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.HttpSessionOAuth2AuthorizationRequestRepository;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/** Bind the return destination to Spring's own state-validated authorization request. */
public class ReturnToAuthorizationRequestRepository implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {
    public static final String RETURN_TO = ReturnToAuthorizationRequestRepository.class.getName() + ".returnTo";
    private final HttpSessionOAuth2AuthorizationRequestRepository delegate = new HttpSessionOAuth2AuthorizationRequestRepository();
    private final TrustedRedirects redirects;

    public ReturnToAuthorizationRequestRepository(TrustedRedirects redirects) { this.redirects = redirects; }

    @Override
    public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
        return delegate.loadAuthorizationRequest(request);
    }

    @Override
    public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
            HttpServletRequest request, HttpServletResponse response) {
        OAuth2AuthorizationRequest saved = authorizationRequest == null ? null
                : OAuth2AuthorizationRequest.from(authorizationRequest).attributes(attributes ->
                    attributes.put(RETURN_TO, redirects.destination(request.getParameter("returnTo")))).build();
        delegate.saveAuthorizationRequest(saved, request, response);
    }

    @Override
    public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request, HttpServletResponse response) {
        OAuth2AuthorizationRequest saved = delegate.removeAuthorizationRequest(request, response);
        if (saved != null) request.setAttribute(RETURN_TO, saved.getAttribute(RETURN_TO));
        return saved;
    }
}
