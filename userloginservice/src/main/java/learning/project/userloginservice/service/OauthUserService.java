package learning.project.userloginservice.service;

import org.springframework.security.core.context.SecurityContextHolder;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.util.ObjectUtils;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.transaction.Transactional;
import learning.project.userloginservice.dto.OAuthUserInfo;
import learning.project.userloginservice.model.OAuthProvider;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthProviderRepository;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.util.Constants;
import learning.project.userloginservice.util.CookieUtil;

@Service
public class OauthUserService {

    @Autowired
    private OAuthProviderRepository providerRepo;

    @Autowired
    private OAuthUserRepository userRepo;

    @Autowired
    private CookieUtil cookieUtil;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private SessionStore sessions;

    @Autowired
    private GithubTokenCipher githubTokens;

    @Transactional
    public void saveOauthUser(OAuthUserInfo userDetails,HttpServletResponse response){
        if (!"github".equals(userDetails.getOAuthProvider())) throw new GithubTokenCipher.CredentialUnavailable();
        OAuthProvider provider = resolveGithub(userDetails.getId(), userDetails.getUserName(), userDetails.getEmailAddress());
        String user = provider.getOAuthUser().getId();
        provider.setTokenStatus(Constants.STATUS_ACTIVE);
        provider.setEncryptedAccessToken(githubTokens.encrypt(user, provider.getProviderId(), userDetails.getAccessToken()));
        providerRepo.save(provider);
        cookieUtil.issueSession(user, response, sessions.open(user));
    }

    @Transactional
    public String signIn(String githubId) {
        return resolveGithub(githubId, null, null).getOAuthUser().getId();
    }

    private OAuthProvider resolveGithub(String id, String login, String email) {
        if (id == null || !id.matches("[1-9][0-9]{0,19}")) throw new GithubTokenCipher.CredentialUnavailable();
        OAuthProvider provider = providerRepo.identity(id, "github");
        if (provider == null) {
            OAuthUser user = new OAuthUser();
            user.setEmailAddress(email);
            user.setUserStatus(Constants.STATUS_ACTIVE);
            user.setDevSyncUserOnboarded(false);
            provider = new OAuthProvider();
            provider.setOAuthProvider("github");
            provider.setProviderId(id);
            provider.setTokenStatus("Inactive");
            provider.setOAuthUser(userRepo.save(user));
            providerRepo.save(provider);
        }
        if (!Constants.STATUS_ACTIVE.equals(provider.getOAuthUser().getUserStatus())) {
            throw new org.springframework.security.authentication.DisabledException("Inactive account");
        }
        if (login != null) provider.getOAuthUser().setGithubUserName(login);
        return provider;
    }
 

    @Transactional
    public ResponseEntity<?> getRefreshToken(HttpServletRequest request, HttpServletResponse response) {
        String retryToken = CookieUtil.getCookie("RETRY_TOKEN", request);
        response.setHeader("Cache-Control", "no-store");
        if (ObjectUtils.isEmpty(retryToken)) return refreshFailure(response, "REFRESH_TOKEN_MISSING");
        Claims claims;
        try {
            claims = jwtService.parseTokenAndRequireType(retryToken, "RETRY_TOKEN");
        } catch (ExpiredJwtException exception) {
            return refreshFailure(response, "REFRESH_TOKEN_EXPIRED");
        } catch (JwtException | IllegalArgumentException exception) {
            return refreshFailure(response, "REFRESH_TOKEN_INVALID");
        }
        if (ObjectUtils.isEmpty(claims.getSubject()) || userRepo.findByIdAndStatus(
                claims.getSubject(), Constants.STATUS_ACTIVE).isEmpty()) {
            return refreshFailure(response, "REFRESH_TOKEN_INVALID");
        }
        SessionStore.Grant grant = sessions.rotate(claims);
        if (grant == null) return refreshFailure(response, "SESSION_REVOKED");
        cookieUtil.issueSession(claims.getSubject(), response, grant);
        return ResponseEntity.noContent().build();
    }

    @Transactional
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        // An expired access cookie must not prevent logout via the refresh cookie.
        for (String type : new String[] {"JWT_TOKEN", "RETRY_TOKEN"}) {
            String token = CookieUtil.getCookie(type, request);
            if (ObjectUtils.isEmpty(token)) continue;
            Claims claims;
            try {
                claims = jwtService.parseTokenAndRequireType(token, type);
            } catch (JwtException | IllegalArgumentException invalid) {
                continue;
            }
            sessions.revoke(claims);
        }
        return finishLogout(request, response);
    }

    @Transactional
    public ResponseEntity<Void> disconnectGithub(OAuthProvider provider, HttpServletRequest request,
            HttpServletResponse response) {
        // A newer OAuth login must never lose its replacement token to an older request.
        if (providerRepo.clearCredential(provider.getId(), provider.getEncryptedAccessToken()) != 1) {
            return ResponseEntity.status(HttpStatus.CONFLICT).build();
        }
        return logoutAll(provider.getOAuthUser().getId(), request, response);
    }

    @Transactional
    public ResponseEntity<Void> logoutAll(String user, HttpServletRequest request, HttpServletResponse response) {
        sessions.revokeAll(user);
        return finishLogout(request, response);
    }

    private ResponseEntity<Void> finishLogout(HttpServletRequest request, HttpServletResponse response) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        SecurityContextHolder.clearContext();
        cookieUtil.clearAuthenticationCookies(response);
        return ResponseEntity.noContent().header("Cache-Control", "no-store").build();
    }

    private ResponseEntity<?> refreshFailure(HttpServletResponse response, String code) {
        response.setHeader("X-Auth-Error", code);
        cookieUtil.clearAuthenticationCookies(response);
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("code", code, "status", 401));
    }
}

