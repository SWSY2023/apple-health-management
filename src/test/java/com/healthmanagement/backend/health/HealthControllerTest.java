package com.healthmanagement.backend.health;

import com.healthmanagement.backend.security.HealthUserPrincipal;
import com.healthmanagement.backend.user.UserAccount;
import com.healthmanagement.backend.user.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** HTTP binding/validation only; authentication is covered by the separate security tests. */
class HealthControllerTest {
    private static final long USER_ID = 7;

    private FakeRepository repository;
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        repository = new FakeRepository();
        HealthService service = new HealthService(repository);
        mvc = MockMvcBuilders.standaloneSetup(new HealthController(service))
                .setControllerAdvice(new HealthExceptionHandler())
                // Standalone MockMvc does not register the security argument resolver on its own.
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void rejectsInvalidAndReversedDateRangesAs400() throws Exception {
        asBrowserUser();
        assertProblem(mvc.perform(get("/api/body-composition").param("from", "2026-02-30"))
                .andExpect(status().isBadRequest()).andReturn().getResponse());
        assertProblem(mvc.perform(get("/api/body-composition").param("from", "2026-10-22").param("to", "2026-10-21"))
                .andExpect(status().isBadRequest()).andReturn().getResponse());
        assertEquals(0, repository.calls);
    }

    @Test
    void returnsAnEmptyArrayWhenNoMeasurementExists() throws Exception {
        asBrowserUser();
        String body = mvc.perform(get("/api/body-composition"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals("[]", body);
    }

    @Test
    void requestsWithoutAnAuthenticatedActorAreRejected() throws Exception {
        MockHttpServletResponse read = mvc.perform(get("/api/body-composition"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        MockHttpServletResponse legacy = mvc.perform(post("/api/health/import").contentType(MediaType.APPLICATION_JSON)
                .content("{\"measurements\":[{\"date\":\"2026-10-21\",\"bodyWeight\":80}]}"))
                .andExpect(status().isUnauthorized()).andReturn().getResponse();
        assertTrue(read.getContentType().startsWith("application/problem+json"));
        assertTrue(legacy.getContentType().startsWith("application/problem+json"));
        assertEquals(0, repository.calls);
    }

    private static void asBrowserUser() {
        var account = new UserAccount(USER_ID, "admin", "hash", UserRole.ADMIN, true, 0,
                LocalDateTime.of(2026, 10, 21, 0, 0), LocalDateTime.of(2026, 10, 21, 0, 0));
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new HealthUserPrincipal(account), null, List.of()));
    }

    private static void assertProblem(MockHttpServletResponse response) throws Exception {
        assertEquals(400, response.getStatus());
        assertTrue(response.getContentType().startsWith("application/problem+json"));
        assertTrue(response.getContentAsString().contains("\"status\":400"));
    }

    private static final class FakeRepository implements HealthRepository {
        private int calls;

        @Override
        public void lockWrites() {
            calls++;
        }

        @Override
        public WriteOutcome saveSample(long userId, HealthSample sample) {
            calls++;
            return WriteOutcome.INSERTED;
        }

        @Override
        public WriteOutcome saveLegacyMeasurement(long userId, LegacyMeasurement measurement) {
            calls++;
            return WriteOutcome.INSERTED;
        }

        @Override
        public List<HealthSample> findSamples(long userId, DateRange range) {
            calls++;
            return List.of();
        }

        @Override
        public List<LegacyMeasurement> findLegacyMeasurements(long userId, DateRange range) {
            calls++;
            return List.of();
        }

        @Override
        public Instant latestMeasurementAt(long userId) {
            calls++;
            return null;
        }

        @Override
        public long sampleCount(long userId) {
            calls++;
            return 0;
        }
    }
}
