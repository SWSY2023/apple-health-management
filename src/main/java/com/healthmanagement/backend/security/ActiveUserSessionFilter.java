package com.healthmanagement.backend.security;

import com.healthmanagement.backend.user.UserManagementService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Database check on each browser request revokes sessions after disabling, role or password changes. */
final class ActiveUserSessionFilter extends OncePerRequestFilter {
    private final UserManagementService users;

    ActiveUserSessionFilter(UserManagementService users) {
        this.users = users;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof HealthUserPrincipal principal
                && !users.isCurrentSession(principal)) {
            var session = request.getSession(false);
            if (session != null) {
                session.invalidate();
            }
            SecurityContextHolder.clearContext();
            if (!request.getRequestURI().equals(request.getContextPath() + "/api/auth/session")
                    && !request.getRequestURI().equals(request.getContextPath() + "/api/auth/csrf")) {
                ApiSecurityError.unauthorized(response);
                return;
            }
        }
        chain.doFilter(request, response);
    }
}
