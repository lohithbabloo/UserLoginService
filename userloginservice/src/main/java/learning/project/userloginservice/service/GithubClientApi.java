package learning.project.userloginservice.service;

import java.time.Duration;
import java.util.Map;
import org.springframework.http.HttpMethod;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import org.springframework.web.reactive.function.client.WebClient;
import learning.project.userloginservice.model.OAuthProvider;
import reactor.core.publisher.Mono;

@Service
public class GithubClientApi {
    private final WebClient client;
    private final GithubTokenCipher tokens;
    private final String origin;

    public GithubClientApi(WebClient client, GithubTokenCipher tokens,
            @Value("${services.authify.githuburl:https://api.github.com}") String baseUrl) {
        this.client = client;
        this.tokens = tokens;
        if (!"https://api.github.com".equals(baseUrl) && !"https://api.github.com/".equals(baseUrl)) {
            throw new IllegalStateException("Authify requires the public GitHub HTTPS API origin");
        }
        this.origin = "https://api.github.com";
    }

    <T> T get(OAuthProvider provider, String path, ParameterizedTypeReference<T> responseType, String... params) {
        String token = tokens.decrypt(provider.getOAuthUser().getId(), provider.getProviderId(),
                provider.getEncryptedAccessToken());
        try {
            return client.get().uri(origin + path, (Object[]) params)
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchangeToMono(response -> {
                        if (response.statusCode().is2xxSuccessful()) return response.bodyToMono(responseType);
                        return Mono.error(new GithubUnavailable(response.statusCode().value() == 401));
                    })
                    .timeout(Duration.ofSeconds(20))
                    .onErrorMap(error -> !(error instanceof GithubUnavailable), error -> new GithubUnavailable(false))
                    .block();
        } catch (GithubUnavailable failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new GithubUnavailable(false);
        }
    }

    public void revokeGrant(OAuthProvider provider, ClientRegistration registration) {
        String token = tokens.decrypt(provider.getOAuthUser().getId(), provider.getProviderId(),
                provider.getEncryptedAccessToken());
        try {
            client.method(HttpMethod.DELETE).uri(origin + "/applications/{clientId}/grant", registration.getClientId())
                    .headers(headers -> headers.setBasicAuth(registration.getClientId(), registration.getClientSecret()))
                    .bodyValue(Map.of("access_token", token))
                    .exchangeToMono(response -> response.statusCode().value() == 204
                            ? response.releaseBody() : Mono.error(new GithubUnavailable(false)))
                    .timeout(Duration.ofSeconds(10)).block();
        } catch (RuntimeException failure) {
            throw new GithubUnavailable(false);
        }
    }

    public static final class GithubUnavailable extends RuntimeException {
        GithubUnavailable(boolean denied) {
            super(denied ? "GITHUB_REAUTH_REQUIRED" : "GITHUB_UNAVAILABLE");
        }
    }
}
