package learning.project.userloginservice.operation;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import learning.project.userloginservice.dto.CommitDto;
import learning.project.userloginservice.dto.GithubRepoDto;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.service.GithubService;
import learning.project.userloginservice.util.DevSyncCommonCode;

@Service
public class GithubOperation {
    private final GithubService github;
    private final DevSyncCommonCode providers;

    public GithubOperation(GithubService github, DevSyncCommonCode providers) {
        this.github = github;
        this.providers = providers;
    }

    public ResponseEntity<String> getUserInfoFromGithub(OAuthUser user) {
        return ResponseEntity.ok(github.getUserInfoFromGithub(providers.githubProvider(user)));
    }

    public List<GithubRepoDto> getUserRepositoryData(OAuthUser user) {
        return github.getUserRepoData(providers.githubProvider(user));
    }

    public List<CommitDto> getRepoCommitDetails(OAuthUser user, String repoName) {
        return github.getUserCommitData(providers.githubProvider(user), repoName);
    }

    public List<CommitDto> getcommitData(OAuthUser user, String repoName, List<String> shas) {
        var provider = providers.githubProvider(user);
        List<CommitDto> details = new ArrayList<>();
        for (String sha : shas) {
            details.add(github.getSpecificUserCommitData(provider, repoName, sha));
        }
        return details;
    }

    public Map<String, Long> getRepoLanguageDensity(String repoName, OAuthUser user) {
        return github.getRepositoryLanguageDensity(providers.githubProvider(user), repoName);
    }
}
