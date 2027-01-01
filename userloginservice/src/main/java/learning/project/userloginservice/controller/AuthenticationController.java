package learning.project.userloginservice.controller;

import org.springframework.web.bind.annotation.RequestMapping;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.security.web.csrf.CsrfToken;
import java.util.Map;

import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import learning.project.userloginservice.service.OauthUserService;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

@RestController
@RequestMapping("/auth/v1")
public class AuthenticationController {

    @Autowired
    private OauthUserService oauthUserService;
    

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        return oauthUserService.logout(request, response);
    }

    @PostMapping("/refreshToken")
    public ResponseEntity<?> getRefreshToken(HttpServletRequest request, HttpServletResponse response) {
        return oauthUserService.getRefreshToken(request, response);
    }

    @GetMapping("/refreshToken")
    public ResponseEntity<?> refreshRequiresPost() {
        return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header("Allow", "POST")
                .body(Map.of("code", "REFRESH_REQUIRES_POST"));
    }

    @GetMapping("/csrf")
    public ResponseEntity<?> csrf(CsrfToken token) {
        return ResponseEntity.ok().header("Cache-Control", "no-store")
                .body(Map.of("token", token.getToken(), "headerName", token.getHeaderName()));
    }

    @GetMapping("/health")
    public ResponseEntity<String> getServiceStatus(){
        return new ResponseEntity<>("Service Up",HttpStatus.OK);
    }
    
}
