package com.healthmanagement.backend.user;

import com.healthmanagement.backend.security.HealthUserPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class UserController {
    private final UserManagementService users;

    public UserController(UserManagementService users) {
        this.users = users;
    }

    @GetMapping("/api/users")
    public List<UserDtos.UserResponse> list(@AuthenticationPrincipal HealthUserPrincipal actor) {
        return users.list(actor);
    }

    @PostMapping("/api/users")
    @ResponseStatus(HttpStatus.CREATED)
    public UserDtos.UserResponse create(@AuthenticationPrincipal HealthUserPrincipal actor,
            @Valid @RequestBody UserDtos.CreateUserRequest request) {
        return users.create(actor, request);
    }

    @PutMapping("/api/users/{id}")
    public UserDtos.UserResponse updateAccess(@AuthenticationPrincipal HealthUserPrincipal actor,
            @PathVariable long id, @Valid @RequestBody UserDtos.UpdateAccessRequest request) {
        return users.updateAccess(actor, id, request);
    }

    @PostMapping("/api/auth/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal HealthUserPrincipal actor,
            @Valid @RequestBody UserDtos.ChangePasswordRequest request, HttpServletRequest servletRequest) {
        users.changePassword(actor, request);
        var session = servletRequest.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
    }
}
