package learning.project.userloginservice.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.service.GithubClientApi;
import learning.project.userloginservice.service.OauthUserService;
import learning.project.userloginservice.util.DevSyncCommonCode;

@RestController
public class GithubDisconnectController {
    private final DevSyncCommonCode providers;
    private final ClientRegistrationRepository registrations;
    private final GithubClientApi github;
    private final OauthUserService sessions;

    public GithubDisconnectController(DevSyncCommonCode providers, ClientRegistrationRepository registrations,
            GithubClientApi github, OauthUserService sessions) {
        this.providers = providers;
        this.registrations = registrations;
        this.github = github;
        this.sessions = sessions;
    }

    @PostMapping("/api/v1/github/disconnect")
    public ResponseEntity<Void> disconnect(@AuthenticationPrincipal OAuthUser user,
            HttpServletRequest request, HttpServletResponse response) {
        var provider = providers.githubProvider(user);
        // Keep network I/O outside the local cleanup transaction.
        github.revokeGrant(provider, registrations.findByRegistrationId("github"));
        return sessions.disconnectGithub(provider, request, response);
    }
}
