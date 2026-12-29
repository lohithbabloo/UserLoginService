package learning.project.userloginservice.util;

import org.springframework.http.HttpHeaders;
import java.time.Duration;
import java.time.Instant;
import learning.project.userloginservice.service.SessionStore.Grant;
import java.util.Map;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Value;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import learning.project.userloginservice.globalException.UnAuthorizedException;
import learning.project.userloginservice.service.JwtService;

@Component
public class CookieUtil {
    @Value("${app.cookies.secure:false}")
    private boolean secure;
    private JwtService jwtService;
    public CookieUtil(JwtService jwtService){
        this.jwtService = jwtService;
    }
    public static String getCookie(String cookieName, HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) {
                if (cookie.getName().equals(cookieName)) {
                    return cookie.getValue();
                }
            }
        }
        return null;
    }

    public void issueSession(String userId, HttpServletResponse response, Grant grant) {
        Duration remaining = Duration.between(Instant.now(), grant.expiry());
        if (remaining.isNegative() || remaining.isZero()) throw new IllegalStateException("Session expired");
        Duration access = Duration.ofMinutes(15);
        issue(userId, response, "JWT_TOKEN", remaining.compareTo(access) < 0 ? remaining : access, grant);
        issue(userId, response, "RETRY_TOKEN", remaining, grant);
    }

    private void issue(String userId, HttpServletResponse response, String tokenType, Duration maxAge, Grant grant) {
        Map<String, Object> claims = Map.of("type", tokenType, "sid", grant.id().toString(), "gen", grant.generation());
        String generatedToken = jwtService.generateToken(userId, claims,maxAge);
        ResponseCookie cookie = ResponseCookie.from(tokenType,generatedToken).httpOnly(true).sameSite("Lax").maxAge(maxAge).secure(secure).path("/").build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public void clearAuthenticationCookies(HttpServletResponse response) {
        for (String name : new String[] { "JWT_TOKEN", "RETRY_TOKEN" }) {
            response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(name, "").httpOnly(true)
                    .sameSite("Lax").secure(secure).path("/").maxAge(Duration.ZERO).build().toString());
        }
    }

    public String extractUserId(HttpServletRequest request){
        String jwtToken = CookieUtil.getCookie("JWT_TOKEN", request);
        boolean tokenValidation=jwtService.validateToken(jwtToken);
        if(!tokenValidation){
            throw new UnAuthorizedException("User doesnt have access to perform this operation");
        }
        String userId = jwtService.extractUsername(jwtToken);
        return userId;
    }

}
