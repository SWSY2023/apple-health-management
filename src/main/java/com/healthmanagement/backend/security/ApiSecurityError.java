package com.healthmanagement.backend.security;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

final class ApiSecurityError {
    private ApiSecurityError() {}

    static void unauthorized(HttpServletResponse response) throws IOException {
        write(response, 401, "Unauthorized", "Authentication is required or credentials are invalid.");
    }

    static void forbidden(HttpServletResponse response) throws IOException {
        write(response, 403, "Forbidden", "Access denied. Check permissions and refresh the CSRF token.");
    }

    private static void write(HttpServletResponse response, int status, String title, String detail)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/problem+json");
        response.setCharacterEncoding("UTF-8");
        response.setHeader("Cache-Control", "no-store");
        // All arguments are server-owned constants, never user input.
        response.getWriter().write("{\"type\":\"about:blank\",\"status\":" + status
                + ",\"title\":\"" + title + "\",\"detail\":\"" + detail + "\"}");
    }
}
