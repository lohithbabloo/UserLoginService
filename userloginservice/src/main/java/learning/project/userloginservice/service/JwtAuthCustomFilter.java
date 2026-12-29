package learning.project.userloginservice.service;

import java.io.IOException;
import java.util.List;
import java.util.Optional;

import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.ObjectUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.repository.OAuthUserRepository;
import learning.project.userloginservice.util.CookieUtil;
import learning.project.userloginservice.util.Constants;
import learning.project.userloginservice.config.SecurityResponses;

@Component
public class JwtAuthCustomFilter extends OncePerRequestFilter{
    private final JwtService jwtService;
    private final OAuthUserRepository oAuthUserRepository;


    private final SessionStore sessions;

    public JwtAuthCustomFilter(JwtService jwtService,OAuthUserRepository oAuthUserRepository, SessionStore sessions) {
        this.sessions = sessions;
        this.jwtService = jwtService;
        this.oAuthUserRepository = oAuthUserRepository;
    }
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !path.startsWith("/api/") || "OPTIONS".equals(request.getMethod());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String token = CookieUtil.getCookie("JWT_TOKEN", request);
        if(ObjectUtils.isEmpty(token)){
            reject(response, "ACCESS_TOKEN_MISSING");
            return;
        }
        Claims claims;
        try {
            claims = jwtService.parseTokenAndRequireType(token, "JWT_TOKEN");
            if (ObjectUtils.isEmpty(claims.getSubject())) {
                reject(response, "ACCESS_TOKEN_INVALID");
                return;
            }
        } catch (ExpiredJwtException exception) {
            reject(response, "ACCESS_TOKEN_EXPIRED");
            return;
        } catch (JwtException | IllegalArgumentException exception) {
            reject(response, "ACCESS_TOKEN_INVALID");
            return;
        }
        if (!sessions.active(claims)) {
            reject(response, "SESSION_REVOKED");
            return;
        }
        Optional<OAuthUser> oAuthUser = oAuthUserRepository.findById(claims.getSubject());
        if (oAuthUser.isEmpty() || !Constants.STATUS_ACTIVE.equals(oAuthUser.get().getUserStatus())) {
            reject(response, "ACCOUNT_UNAVAILABLE");
            return;
        }

        UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(oAuthUser.get(), null,List.of(new SimpleGrantedAuthority("ROLE_USER")));

        auth.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));

        SecurityContextHolder.getContext().setAuthentication(auth);
        
        filterChain.doFilter(request, response);
    }


    private void reject(HttpServletResponse response, String code) throws IOException {
        SecurityContextHolder.clearContext();
        // This is the only replay authorization: no controller or CSRF filter has run.
        SecurityResponses.write(response, 401, code, true);
    }
}
