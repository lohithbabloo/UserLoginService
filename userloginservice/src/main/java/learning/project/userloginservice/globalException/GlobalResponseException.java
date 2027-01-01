package learning.project.userloginservice.globalException;

import java.util.Map;
import learning.project.userloginservice.service.GithubTokenCipher.CredentialUnavailable;
import learning.project.userloginservice.service.GithubClientApi.GithubUnavailable;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalResponseException {
    @ExceptionHandler(CredentialUnavailable.class)
    public ResponseEntity<?> credentialUnavailable() {
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .body(Map.of("code", "GITHUB_CREDENTIAL_UNAVAILABLE"));
    }

    @ExceptionHandler(GithubUnavailable.class)
    public ResponseEntity<?> githubUnavailable(GithubUnavailable failure) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body(Map.of("code", failure.getMessage()));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<?> handleException(Exception ex) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(Map.of("error", ex.getMessage()));
    }

    @ExceptionHandler(UnAuthorizedException.class)
    public ResponseEntity<?> NoAuthorizationException(Exception ex){
        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error",ex.getLocalizedMessage()));
    }
}
