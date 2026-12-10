package learning.project.userloginservice.service;

import java.time.Duration;
import java.util.Arrays;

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

    public void saveOauthUser(OAuthUserInfo userDetails,HttpServletResponse response){
        //check if user exists in db based on the internal user id
        OAuthProvider provider = getOauthProviderIfExists(userDetails.getId(), userDetails.getOAuthProvider());
        if(ObjectUtils.isEmpty(provider)){
            //user data
            OAuthUser oAuthUser = new OAuthUser();
            oAuthUser.setGithubUserName(userDetails.getUserName());
            oAuthUser.setEmailAddress(userDetails.getEmailAddress());
            oAuthUser.setUserStatus(Constants.STATUS_ACTIVE);
            oAuthUser.setDevSyncUserOnboarded(false);
            //provider data
            provider = new OAuthProvider();
            provider.setOAuthProvider(userDetails.getOAuthProvider());
            provider.setProviderId(userDetails.getId());
            provider.setAccessToken(userDetails.getAccessToken());
            provider.setTokenStatus(Constants.STATUS_ACTIVE);
            provider.setOAuthUser(oAuthUser);
            oAuthUser.setOAuthProviders(Arrays.asList(provider));
            userRepo.save(oAuthUser);
            providerRepo.save(provider);
            //now generate jwt token and add it in cookies
            cookieUtil.generateTokenAddItToResponse(oAuthUser.getId(), response, "JWT_TOKEN", Duration.ofMinutes(15));
            cookieUtil.generateTokenAddItToResponse(oAuthUser.getId(), response, "RETRY_TOKEN", Duration.ofMinutes(60));
        }else{
            provider.setAccessToken(userDetails.getAccessToken());
            cookieUtil.generateTokenAddItToResponse(provider.getOAuthUser().getId(), response, "JWT_TOKEN", Duration.ofMinutes(15));
            cookieUtil.generateTokenAddItToResponse(provider.getOAuthUser().getId(), response, "RETRY_TOKEN", Duration.ofMinutes(60));
            providerRepo.save(provider);
        }
       
    }

    private OAuthProvider getOauthProviderIfExists(String providerId,String provider){
        return providerRepo.findByProviderIdAndOAuthProviderAndTokenStatus(providerId, provider, Constants.STATUS_ACTIVE);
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
        // Keep the refresh cookie's original absolute expiry; do not extend it on each refresh.
        cookieUtil.generateTokenAddItToResponse(claims.getSubject(), response, "JWT_TOKEN", Duration.ofMinutes(15));
        return ResponseEntity.noContent().build();
    }

    private ResponseEntity<?> refreshFailure(HttpServletResponse response, String code) {
        response.setHeader("X-Auth-Error", code);
        cookieUtil.clearAuthenticationCookies(response);
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("code", code, "status", 401));
    }
}

