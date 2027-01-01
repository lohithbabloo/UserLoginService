package learning.project.userloginservice.config;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClientService;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import learning.project.userloginservice.service.OauthSuccessHandler;
import learning.project.userloginservice.service.OauthUserService;

class OAuthReturnFlowTest {
    @Test
    void denialNeverRedirectsOrEchoesProviderDetails() throws Exception {
        var response = new MockHttpServletResponse();
        new learning.project.userloginservice.service.OauthFailureHandler().onAuthenticationFailure(
                new MockHttpServletRequest(), response,
                new org.springframework.security.authentication.BadCredentialsException("upstream detail"));
        assertEquals(401, response.getStatus());
        assertNull(response.getRedirectedUrl());
        assertFalse(response.getContentAsString().contains("upstream detail"));
    }

    private final TrustedRedirects redirects = new TrustedRedirects("http://localhost:3001");
    private final ReturnToAuthorizationRequestRepository repository = new ReturnToAuthorizationRequestRepository(redirects);
    private final String target = "http://localhost:3001/repo.name/commits/abc1234?branch=feature%2Fone#file-2";

    @ParameterizedTest
    @ValueSource(strings = {"https://evil.test/repo/commits", "//evil.test/repo/commits", "javascript:alert(1)",
        "http://user@localhost:3001/repo/commits", "http://localhost:3001.evil.test/repo/commits",
        "http://localhost:3001/oauth2/authorization/github", "http://localhost:3001/repo%2Fother/commits",
        "http://localhost:3001/../commits", "http://localhost:3001/repo/commits?x=%0d%0aLocation:evil",
        "http://localhost:3001/\\evil.test", "http://localhost:3002/repo/commits"})
    void maliciousRedirectsFallBackToConfiguredRoot(String destination) {
        assertEquals("http://localhost:3001/", redirects.destination(destination));
    }

    @Test
    void configurationRequiresAnOrigin() {
        assertThrows(IllegalArgumentException.class, () -> new TrustedRedirects("javascript:alert(1)"));
        assertThrows(IllegalArgumentException.class, () -> new TrustedRedirects("https://devsync.test/path"));
        assertEquals(target, redirects.destination(target));
    }

    @Test
    void stateValidatedReturnTargetSurvivesCallbackAndCannotBeReplaced() throws Exception {
        MockHttpServletRequest start = new MockHttpServletRequest();
        start.setParameter("returnTo", target);
        OAuth2AuthorizationRequest authorization = OAuth2AuthorizationRequest.authorizationCode()
                .authorizationUri("https://example.invalid/authorize").clientId("test-client")
                .redirectUri("http://localhost:8080/login/oauth2/code/github").state("expected-state").build();
        repository.saveAuthorizationRequest(authorization, start, new MockHttpServletResponse());

        MockHttpServletRequest wrong = new MockHttpServletRequest();
        wrong.setSession(start.getSession());
        wrong.setParameter("state", "attacker-state");
        assertNull(repository.removeAuthorizationRequest(wrong, new MockHttpServletResponse()));
        assertNull(wrong.getAttribute(ReturnToAuthorizationRequestRepository.RETURN_TO));

        MockHttpServletRequest callback = new MockHttpServletRequest();
        callback.setSession(start.getSession());
        callback.setParameter("state", "expected-state");
        callback.setParameter("returnTo", "https://evil.test/");
        assertNotNull(repository.removeAuthorizationRequest(callback, new MockHttpServletResponse()));
        assertEquals(target, callback.getAttribute(ReturnToAuthorizationRequestRepository.RETURN_TO));

        OAuth2AuthorizedClientService clients = mock(OAuth2AuthorizedClientService.class);
        OauthUserService users = mock(OauthUserService.class);
        ClientRegistration registration = ClientRegistration.withRegistrationId("github").clientId("test-client")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("https://example.invalid/callback")
                .authorizationUri("https://example.invalid/authorize").tokenUri("https://example.invalid/token")
                .userInfoUri("https://example.invalid/user").userNameAttributeName("id").build();
        when(clients.loadAuthorizedClient("github", "42")).thenReturn(new OAuth2AuthorizedClient(registration, "42",
                new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "test-only-provider-token",
                        Instant.now(), Instant.now().plusSeconds(60))));
        DefaultOAuth2User principal = new DefaultOAuth2User(List.of(new SimpleGrantedAuthority("ROLE_USER")),
                Map.of("id", "42", "login", "test-user"), "id");
        callback.getSession().setAttribute("SPRING_SECURITY_CONTEXT", "obsolete-context");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new OauthSuccessHandler(clients, users, redirects).onAuthenticationSuccess(callback, response,
                new OAuth2AuthenticationToken(principal, principal.getAuthorities(), "github"));
        assertEquals(target, response.getRedirectedUrl());
        assertNull(callback.getSession().getAttribute("SPRING_SECURITY_CONTEXT"));
        verify(users).saveOauthUser(any(), eq(response));
        verify(clients).removeAuthorizedClient("github", "42");
    }
}
