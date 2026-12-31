package com.healthmanagement.backend.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import com.healthmanagement.backend.health.HealthExceptionHandler;
import com.healthmanagement.backend.user.TestUserRepository;
import com.healthmanagement.backend.user.UserController;
import com.healthmanagement.backend.user.UserExceptionHandler;
import com.healthmanagement.backend.user.UserManagementService;
import com.healthmanagement.backend.user.UserRepository;
import jakarta.servlet.Filter;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

/** Exercises the actual filter chains without Boot, a database, or security-test shortcuts. */
class SecurityConfigurationTest {
    private static final String PASSWORD = "test-password-1234";
    private static final String ALLOWED_ORIGIN = "http://localhost:5173";
    private static final String REJECTED_ORIGIN = "https://untrusted.example";

    private AnnotationConfigWebApplicationContext context;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(TestConfiguration.class);
        context.refresh();
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(context.getBean("springSecurityFilterChain", Filter.class))
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (context != null) {
            context.close();
        }
    }

    @Test
    void anonymousCannotReadHealthData() throws Exception {
        var result = mvc.perform(get("/api/body-composition")).andReturn();

        assertEquals(401, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentType().startsWith("application/problem+json"));
        assertTrue(result.getResponse().getContentAsString().contains("\"status\":401"));
    }

    @Test
    void authorizationHeaderDoesNotAuthenticateOrCreateASession() throws Exception {
        var read = mvc.perform(get("/api/body-composition")
                .header(HttpHeaders.AUTHORIZATION, "Bearer whatever")).andReturn();
        var session = mvc.perform(get("/api/auth/session")
                .header(HttpHeaders.AUTHORIZATION, "Bearer whatever")).andReturn();

        assertEquals(401, read.getResponse().getStatus());
        assertEquals(200, session.getResponse().getStatus());
        assertTrue(session.getResponse().getContentAsString().contains("\"authenticated\":false"));
        assertNull(session.getRequest().getSession(false));
    }

    @Test
    void loginRequiresCsrfEvenWithCorrectCredentials() throws Exception {
        var result = mvc.perform(post("/api/auth/login")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("username", "admin")
                .param("password", PASSWORD)).andReturn();

        assertEquals(403, result.getResponse().getStatus());
    }

    @Test
    void wrongCredentialsWithCsrfReturnUnauthorized() throws Exception {
        var csrf = csrf(null);
        var result = mvc.perform(post("/api/auth/login")
                .session(csrf.session())
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("username", "admin")
                .param("password", "incorrect-test-password")).andReturn();

        assertEquals(401, result.getResponse().getStatus());
        assertEquals(401, mvc.perform(get("/api/body-composition").session(csrf.session()))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void loginSessionCanReadAndReportsAuthenticatedUser() throws Exception {
        var session = login();
        var savedContext = (org.springframework.security.core.context.SecurityContext)
                session.getAttribute("SPRING_SECURITY_CONTEXT");
        assertNull(((HealthUserPrincipal) savedContext.getAuthentication().getPrincipal()).getPassword());
        var read = mvc.perform(get("/api/body-composition").session(session)).andReturn();
        var status = mvc.perform(get("/api/auth/session").session(session)).andReturn();

        assertEquals(200, read.getResponse().getStatus());
        assertTrue(read.getResponse().getContentAsString().contains("\"bodyWeight\":70.0"));
        assertEquals(200, status.getResponse().getStatus());
        assertTrue(status.getResponse().getContentAsString().contains("\"authenticated\":true"));
        assertTrue(status.getResponse().getContentAsString().contains("\"username\":\"admin\""));
    }

    @Test
    void browserWritesRequireCsrf() throws Exception {
        var csrf = csrf(login());

        assertEquals(403, mvc.perform(post("/api/health/import").session(csrf.session()))
                .andReturn().getResponse().getStatus());
        assertEquals(200, mvc.perform(post("/api/health/import")
                .session(csrf.session()).header(csrf.headerName(), csrf.token()))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void logoutWithoutCsrfIsRejectedAndLeavesSessionAuthenticated() throws Exception {
        var session = login();

        assertEquals(403, mvc.perform(post("/api/auth/logout").session(session))
                .andReturn().getResponse().getStatus());
        assertFalse(session.isInvalid());
        assertEquals(200, mvc.perform(get("/api/body-composition").session(session))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void logoutWithFreshCsrfInvalidatesSessionAndRevokesReadAccess() throws Exception {
        var csrf = csrf(login());
        var logout = mvc.perform(post("/api/auth/logout")
                .session(csrf.session()).header(csrf.headerName(), csrf.token())).andReturn();

        assertEquals(200, logout.getResponse().getStatus());
        assertTrue(logout.getResponse().getContentAsString().contains("\"authenticated\":false"));
        assertTrue(csrf.session().isInvalid());
        assertEquals(401, mvc.perform(get("/api/body-composition"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void loginInvalidatesPreLoginCsrfToken() throws Exception {
        var beforeLogin = csrf(null);
        var session = login(beforeLogin);

        assertEquals(403, mvc.perform(post("/api/auth/logout")
                .session(session).header(beforeLogin.headerName(), beforeLogin.token()))
                .andReturn().getResponse().getStatus());
        assertFalse(session.isInvalid());

        var afterLogin = csrf(session);
        assertEquals(200, mvc.perform(post("/api/auth/logout")
                .session(session).header(afterLogin.headerName(), afterLogin.token()))
                .andReturn().getResponse().getStatus());
        assertTrue(session.isInvalid());
    }

    @Test
    void allowedOriginPreflightWorks() throws Exception {
        var result = mvc.perform(options("/api/auth/login")
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS,
                        "authorization,content-type,x-csrf-token")).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        assertEquals(ALLOWED_ORIGIN, result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        assertEquals("true", result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS));
        assertNull(result.getRequest().getSession(false));
    }

    @Test
    void untrustedOriginIsRejectedEvenWhenAuthenticated() throws Exception {
        var result = mvc.perform(get("/api/body-composition")
                .session(login()).header(HttpHeaders.ORIGIN, REJECTED_ORIGIN)).andReturn();

        assertEquals(403, result.getResponse().getStatus());
        assertNull(result.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void allowedOriginCanReceiveUnauthorizedResponseAndAuthenticatedData() throws Exception {
        var anonymous = mvc.perform(get("/api/body-composition")
                .header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)).andReturn();
        var authenticated = mvc.perform(get("/api/body-composition")
                .session(login()).header(HttpHeaders.ORIGIN, ALLOWED_ORIGIN)).andReturn();

        assertEquals(401, anonymous.getResponse().getStatus());
        assertEquals(200, authenticated.getResponse().getStatus());
        assertEquals(ALLOWED_ORIGIN,
                anonymous.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
        assertEquals(ALLOWED_ORIGIN,
                authenticated.getResponse().getHeader(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN));
    }

    @Test
    void adminCanManageUsersButViewerCanOnlyAccessHealthData() throws Exception {
        var adminCsrf = csrf(login());
        var created = mvc.perform(post("/api/users").session(adminCsrf.session())
                .header(adminCsrf.headerName(), adminCsrf.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"reader\",\"password\":\"reader-password-123\",\"role\":\"VIEWER\"}"))
                .andReturn();
        assertEquals(201, created.getResponse().getStatus());
        assertFalse(created.getResponse().getContentAsString().contains("password"));
        assertFalse(created.getResponse().getContentAsString().contains("sessionVersion"));
        var list = mvc.perform(get("/api/users").session(adminCsrf.session())).andReturn();
        assertEquals(200, list.getResponse().getStatus());
        assertTrue(list.getResponse().getContentAsString().contains("reader"));
        assertFalse(list.getResponse().getContentAsString().contains("password"));

        var viewer = login(csrf(null), "reader", "reader-password-123");
        assertEquals(200, mvc.perform(get("/api/body-composition").session(viewer))
                .andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(get("/api/users").session(viewer))
                .andReturn().getResponse().getStatus());
        var viewerCsrf = csrf(viewer);
        assertEquals(403, mvc.perform(post("/api/health/import").session(viewer)
                .header(viewerCsrf.headerName(), viewerCsrf.token()))
                .andReturn().getResponse().getStatus());
        assertEquals(403, mvc.perform(post("/api/users").session(viewer)
                .header(viewerCsrf.headerName(), viewerCsrf.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"intruder\",\"password\":\"intruder-password-123\",\"role\":\"ADMIN\"}"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void disablingUserRevokesAlreadyLoggedInSession() throws Exception {
        var repository = context.getBean(UserRepository.class);
        repository.create("reader", context.getBean(PasswordEncoder.class).encode("reader-password-123"),
                com.healthmanagement.backend.user.UserRole.VIEWER);
        var viewer = login(csrf(null), "reader", "reader-password-123");
        var admin = csrf(login());
        assertEquals(200, mvc.perform(put("/api/users/2").session(admin.session())
                .header(admin.headerName(), admin.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"VIEWER\",\"enabled\":false}"))
                .andReturn().getResponse().getStatus());

        assertEquals(401, mvc.perform(get("/api/body-composition").session(viewer))
                .andReturn().getResponse().getStatus());
        assertTrue(viewer.isInvalid());
        var csrf = csrf(null);
        assertEquals(401, mvc.perform(post("/api/auth/login").session(csrf.session())
                .header(csrf.headerName(), csrf.token()).param("username", "reader")
                .param("password", "reader-password-123"))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void lastAdminAndUserWritesRequireCsrf() throws Exception {
        var admin = csrf(login());
        assertEquals(403, mvc.perform(put("/api/users/1").session(admin.session())
                .contentType(MediaType.APPLICATION_JSON).content("{\"role\":\"ADMIN\",\"enabled\":false}"))
                .andReturn().getResponse().getStatus());
        assertEquals(409, mvc.perform(put("/api/users/1").session(admin.session())
                .header(admin.headerName(), admin.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"role\":\"ADMIN\",\"enabled\":false}"))
                .andReturn().getResponse().getStatus());
        assertEquals(200, mvc.perform(get("/api/body-composition").session(admin.session()))
                .andReturn().getResponse().getStatus());
    }

    @Test
    void passwordChangeSignsOutAllSessionsAndOldPasswordCannotLogIn() throws Exception {
        var first = csrf(login());
        var second = login();
        assertEquals(204, mvc.perform(post("/api/auth/password").session(first.session())
                .header(first.headerName(), first.token()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + PASSWORD + "\",\"newPassword\":\"changed-password-1234\"}"))
                .andReturn().getResponse().getStatus());
        assertTrue(first.session().isInvalid());
        var status = mvc.perform(get("/api/auth/session").session(second)).andReturn();
        assertEquals(200, status.getResponse().getStatus());
        assertTrue(status.getResponse().getContentAsString().contains("\"authenticated\":false"));
        assertTrue(second.isInvalid());
        var token = csrf(null);
        assertEquals(401, mvc.perform(post("/api/auth/login").session(token.session())
                .header(token.headerName(), token.token()).param("username", "admin").param("password", PASSWORD))
                .andReturn().getResponse().getStatus());
        assertNotNull(login(csrf(null), "admin", "changed-password-1234"));
    }

    private MockHttpSession login() throws Exception {
        return login(csrf(null));
    }

    private MockHttpSession login(CsrfSession csrf) throws Exception {
        return login(csrf, "admin", PASSWORD);
    }

    private MockHttpSession login(CsrfSession csrf, String username, String password) throws Exception {
        var result = mvc.perform(post("/api/auth/login")
                .session(csrf.session())
                .header(csrf.headerName(), csrf.token())
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("username", username)
                .param("password", password)).andReturn();

        assertEquals(200, result.getResponse().getStatus());
        assertTrue(result.getResponse().getContentAsString().contains("\"authenticated\":true"));
        var session = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(session);
        return session;
    }

    private CsrfSession csrf(MockHttpSession session) throws Exception {
        var request = get("/api/auth/csrf");
        if (session != null) {
            request.session(session);
        }
        MvcResult result = mvc.perform(request).andReturn();
        assertEquals(200, result.getResponse().getStatus());
        String body = result.getResponse().getContentAsString();
        var csrfSession = (MockHttpSession) result.getRequest().getSession(false);
        assertNotNull(csrfSession);
        return new CsrfSession(csrfSession, jsonString(body, "token"), jsonString(body, "headerName"));
    }

    private static String jsonString(String body, String field) {
        var matcher = Pattern.compile("\"" + Pattern.quote(field) + "\"\\s*:\\s*\"([^\"]+)\"")
                .matcher(body);
        assertTrue(matcher.find(), "Expected JSON string field: " + field);
        return matcher.group(1);
    }

    private record CsrfSession(MockHttpSession session, String token, String headerName) {}

    @Configuration(proxyBeanMethods = false)
    @EnableWebSecurity
    @EnableWebMvc
    @Import({SecurityConfiguration.class, AuthController.class, StubController.class,
            UserController.class, UserExceptionHandler.class, HealthExceptionHandler.class})
    static class TestConfiguration {
        @Bean
        UserRepository userRepository() {
            return new TestUserRepository();
        }

        @Bean
        UserManagementService userManagementService(UserRepository repository, PasswordEncoder encoder,
                HealthSecurityProperties properties) {
            var service = new UserManagementService(repository, encoder);
            service.bootstrap(properties);
            return service;
        }

        @Bean
        HealthSecurityProperties healthSecurityProperties() {
            return new HealthSecurityProperties("admin", PASSWORD, List.of(ALLOWED_ORIGIN));
        }
    }

    @RestController
    static class StubController {
        @GetMapping("/api/body-composition")
        List<Map<String, Object>> bodyComposition() {
            return List.of(Map.of("date", "2026-10-21", "bodyWeight", 70.0));
        }

        @PostMapping("/api/health/import")
        Map<String, Boolean> writeHealth() {
            return Map.of("accepted", true);
        }
    }
}
