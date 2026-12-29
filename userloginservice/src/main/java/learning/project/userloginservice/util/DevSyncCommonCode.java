package learning.project.userloginservice.util;

import org.springframework.stereotype.Component;
import learning.project.userloginservice.model.OAuthProvider;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthProviderRepository;
import learning.project.userloginservice.service.GithubTokenCipher.CredentialUnavailable;

@Component
public class DevSyncCommonCode {
    private final OAuthProviderRepository providers;

    public DevSyncCommonCode(OAuthProviderRepository providers) {
        this.providers = providers;
    }

    public OAuthProvider githubProvider(OAuthUser user) {
        if (user == null || user.getId() == null) throw new CredentialUnavailable();
        OAuthProvider provider = providers.findActiveProvider(user.getId(), "github", Constants.STATUS_ACTIVE);
        if (provider == null) throw new CredentialUnavailable();
        return provider;
    }
}
