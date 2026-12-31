package com.healthmanagement.backend.security;

import com.healthmanagement.backend.user.UserRole;
import java.util.Map;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AuthController {
    @GetMapping("/api/auth/csrf")
    public CsrfResponse csrf(CsrfToken token) {
        return new CsrfResponse(token.getToken(), token.getHeaderName());
    }

    @GetMapping("/api/auth/session")
    public SessionResponse session(Authentication authentication) {
        boolean authenticated = authentication != null && authentication.isAuthenticated()
                && !(authentication instanceof AnonymousAuthenticationToken);
        UserRole role = authenticated && authentication.getPrincipal() instanceof HealthUserPrincipal principal
                ? principal.role() : null;
        return new SessionResponse(authenticated, authenticated ? authentication.getName() : null, role);
    }

    @GetMapping("/api/status")
    public Map<String, String> status() {
        return Map.of("status", "up");
    }

    public record CsrfResponse(String token, String headerName) {}
    public record SessionResponse(boolean authenticated, String username, UserRole role) {}
}
