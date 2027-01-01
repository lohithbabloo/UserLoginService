package learning.project.userloginservice.service;

import java.io.IOException;

import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

@Component
public class OauthFailureHandler implements AuthenticationFailureHandler{

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        if (String.valueOf(request.getHeader("Accept")).contains("text/html")) {
            response.setStatus(401);
            response.setHeader("Cache-Control","no-store");
            response.setHeader("Referrer-Policy","no-referrer");
            response.setContentType("text/html;charset=UTF-8");
            response.getWriter().write("<!doctype html><title>Authify</title><h1>Sign-in did not finish</h1>"
                    + "<p>Return to the application and choose sign in to try again.</p>");
            return;
        }
        learning.project.userloginservice.config.SecurityResponses.write(response, 401, "LOGIN_FAILED", false);
    }

}
