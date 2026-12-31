package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.apple.AppleQueryRepository.InsightPoint;
import com.healthmanagement.backend.health.DateRange;
import com.healthmanagement.backend.health.HealthExceptionHandler;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import com.healthmanagement.backend.user.UserAccount;
import com.healthmanagement.backend.user.UserRole;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AppleQueryControllerTest {
    private static final String ENDPOINT = "/api/apple/insights";
    private static final long USER_ID = 7;

    private final StubRepository repository = new StubRepository();
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new AppleQueryController(repository, JsonMapper.builder().build()))
                .setControllerAdvice(new HealthExceptionHandler())
                .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
                .build();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returnsMetricPointsForTheAuthenticatedUserOnAnInclusive366DayRange() throws Exception {
        authenticate();

        mvc.perform(get(ENDPOINT).param("group", "mobility").param("from", "2024-01-01").param("to", "2024-12-31"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].type").value("HKQuantityTypeIdentifierWalkingSpeed"))
                .andExpect(jsonPath("$[0].date").value("2024-01-01"))
                .andExpect(jsonPath("$[0].value").value(4.5))
                .andExpect(jsonPath("$[0].samples").value(3));
        assertEquals(USER_ID, repository.userId);
        assertEquals(AppleInsightGroup.MOBILITY, repository.group);
        assertEquals(new DateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2024, 12, 31)), repository.range);
    }

    @ParameterizedTest
    @CsvSource({
            "heart, , 2024-12-31",
            "heart, 2024-01-01, ",
            ", 2024-01-01, 2024-12-31",
            "other, 2024-01-01, 2024-12-31",
            "heart, 2024-01-01, 2025-01-01",
            "heart, 2024-01-02, 2024-01-01",
            "heart, 2024-02-30, 2024-12-31",
            "heart, 2024-01-01+08:00, 2024-12-31",
            "heart, 0999-12-31, 1000-01-01"
    })
    void rejectsInvalidQueryParametersBeforeReadingData(String group, String from, String to) throws Exception {
        authenticate();
        var request = get(ENDPOINT);
        if (group != null) {
            request.param("group", group);
        }
        if (from != null) {
            request.param("from", from);
        }
        if (to != null) {
            request.param("to", to);
        }

        mvc.perform(request).andExpect(status().isBadRequest());
        assertEquals(0, repository.userId);
    }

    @Test
    void rejectsAnonymousRequestsBeforeReadingData() throws Exception {
        mvc.perform(get(ENDPOINT).param("group", "heart").param("from", "2024-01-01").param("to", "2024-12-31"))
                .andExpect(status().isUnauthorized());
        assertEquals(0, repository.userId);
    }

    private static void authenticate() {
        var createdAt = LocalDateTime.of(2024, 1, 1, 0, 0);
        var account = new UserAccount(USER_ID, "reader", "hash", UserRole.VIEWER, true, 0, createdAt, createdAt);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(
                new HealthUserPrincipal(account), null, List.of()));
    }

    private static final class StubRepository extends AppleQueryRepository {
        private long userId;
        private AppleInsightGroup group;
        private DateRange range;

        private StubRepository() {
            super(null);
        }

        @Override
        List<InsightPoint> insightPoints(long userId, AppleInsightGroup group, DateRange range) {
            this.userId = userId;
            this.group = group;
            this.range = range;
            return List.of(new InsightPoint("HKQuantityTypeIdentifierWalkingSpeed", range.from(),
                    new BigDecimal("4.5"), 3));
        }
    }
}
