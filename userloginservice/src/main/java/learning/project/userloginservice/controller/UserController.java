package learning.project.userloginservice.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import learning.project.userloginservice.model.OAuthUser;
import learning.project.userloginservice.service.OauthUserService;
import learning.project.userloginservice.dto.UserDto;
import learning.project.userloginservice.operation.UserOperation;

@RestController
@RequestMapping("/api/v1/user")
public class UserController {

    @Autowired
    private UserOperation userOperation;
    @Autowired
    private OauthUserService sessions;

    @PostMapping("/logout-all")
    public ResponseEntity<Void> logoutAll(@AuthenticationPrincipal OAuthUser user,
            HttpServletRequest request, HttpServletResponse response) {
        return sessions.logoutAll(user.getId(), request, response);
    }

    @GetMapping("/me")
    public ResponseEntity<UserDto> getAuthenticatedUserData(HttpServletRequest request) throws Exception{
        return new ResponseEntity<>(userOperation.getLoggedInUserData(request),HttpStatus.OK);
    }

    @PostMapping
    public ResponseEntity<UserDto> updateUserNameAndEmail(@RequestBody UserDto userDto,HttpServletRequest request) throws Exception{
        return new ResponseEntity<>(userOperation.updateUserOnBoardingData(userDto,request),HttpStatus.OK);
    }
}
