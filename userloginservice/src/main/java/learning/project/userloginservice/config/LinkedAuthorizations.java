package learning.project.userloginservice.config;

import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.authorization.*;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.*;

public class LinkedAuthorizations implements OAuth2AuthorizationService {
    private final JdbcOAuth2AuthorizationService delegate;
    private final JdbcTemplate db;

    LinkedAuthorizations(JdbcTemplate db, RegisteredClientRepository clients) {
        delegate = new JdbcOAuth2AuthorizationService(db, clients);
        this.db = db;
    }

    @Override
    public OAuth2Authorization findById(String id) {
        return delegate.findById(id);
    }

    @Override
    public OAuth2Authorization findByToken(String token, OAuth2TokenType type) {
        return delegate.findByToken(token, type);
    }

    @Override
    public void remove(OAuth2Authorization authorization) {
        delegate.remove(authorization);
    }

    @Override
    @Transactional
    public void save(OAuth2Authorization authorization) {
        delegate.save(authorization);
        if (authorization.getToken(OAuth2AuthorizationCode.class) == null || authorization.getAccessToken() != null) return;
        // Bind the exact browser that authorized this code, even when the subject has several sessions.
        var request = ((ServletRequestAttributes) RequestContextHolder.currentRequestAttributes()).getRequest();
        var session = request.getSession(false);
        String sid = (String) session.getAttribute("authify.sid");
        if (sid == null) throw new OAuth2AuthenticationException(OAuth2ErrorCodes.INVALID_GRANT);
        db.update("""
                insert into oidc_session_link(authorization_id, client_id, subject, provider_session, sid)
                values (?, ?, ?, ?, ?) on conflict (authorization_id) do nothing
                """, authorization.getId(), authorization.getRegisteredClientId(),
                authorization.getPrincipalName(), session.getId(), sid);
    }
}
