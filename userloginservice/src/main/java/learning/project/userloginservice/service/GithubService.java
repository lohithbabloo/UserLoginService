package learning.project.userloginservice.service;

import java.util.List;
import java.util.Map;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Service;
import learning.project.userloginservice.dto.CommitDto;
import learning.project.userloginservice.dto.GithubRepoDto;
import learning.project.userloginservice.model.OAuthProvider;

@Service
public class GithubService {
    private final GithubClientApi client;

    public GithubService(GithubClientApi client) {
        this.client = client;
    }

    public String getUserInfoFromGithub(OAuthProvider provider) {
        return client.get(provider, "/user", new ParameterizedTypeReference<>() {});
    }

    public List<GithubRepoDto> getUserRepoData(OAuthProvider provider) {
        return client.get(provider, "/user/repos", new ParameterizedTypeReference<>() {});
    }

    public List<CommitDto> getUserCommitData(OAuthProvider provider, String repo) {
        return client.get(provider, "/repos/{owner}/{repo}/commits?per_page=10",
                new ParameterizedTypeReference<>() {}, provider.getOAuthUser().getGithubUserName(), repo);
    }

    public CommitDto getSpecificUserCommitData(OAuthProvider provider, String repo, String sha) {
        return client.get(provider, "/repos/{owner}/{repo}/commits/{sha}",
                new ParameterizedTypeReference<>() {}, provider.getOAuthUser().getGithubUserName(), repo, sha);
    }

    public Map<String, Long> getRepositoryLanguageDensity(OAuthProvider provider, String repo) {
        return client.get(provider, "/repos/{owner}/{repo}/languages",
                new ParameterizedTypeReference<>() {}, provider.getOAuthUser().getGithubUserName(), repo);
    }
}
