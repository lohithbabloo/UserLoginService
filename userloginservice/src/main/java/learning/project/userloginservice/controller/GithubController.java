package learning.project.userloginservice.controller;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.dto.CommitDto;
import learning.project.userloginservice.dto.GithubRepoDto;
import learning.project.userloginservice.operation.GithubOperation;

@RestController
@RequestMapping("/api/v1/github")
public class GithubController {
    
    @Autowired
    private GithubOperation githubOperation;

    
    @GetMapping("/user")
    public ResponseEntity<?> getUserInfo(@AuthenticationPrincipal OAuthUser user){
        return githubOperation.getUserInfoFromGithub(user);
    }

    @GetMapping("/repos")
    public ResponseEntity<List<GithubRepoDto>> getUserRepositoriesData(@AuthenticationPrincipal OAuthUser user){
        return new ResponseEntity<>(githubOperation.getUserRepositoryData(user),HttpStatus.OK);
    }

    @GetMapping("/{repoName}/commits")
    public ResponseEntity<List<CommitDto>> getRepoCommitDto(@AuthenticationPrincipal OAuthUser user,@PathVariable(required = true) String repoName){
        return new ResponseEntity<>(githubOperation.getRepoCommitDetails(user, repoName),HttpStatus.OK);
    }

    @PostMapping("/{repoName}/commits")
    public ResponseEntity<List<CommitDto>> getFileChangesForCommit(@AuthenticationPrincipal OAuthUser user,@PathVariable(required = true) String repoName,@RequestBody List<String> sha){
        return new ResponseEntity<>(githubOperation.getcommitData(user, repoName,sha),HttpStatus.OK);
    }

    @GetMapping("/{repoName}/languages")
    public ResponseEntity<?> getRepoLanguageDensity(@AuthenticationPrincipal OAuthUser user,@PathVariable String repoName){
        return new ResponseEntity<>(githubOperation.getRepoLanguageDensity(repoName,user),HttpStatus.OK);
    }

    //one more to get the struture of the repo

}
