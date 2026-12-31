package com.healthmanagement.backend.fatloss;

import com.healthmanagement.backend.fatloss.FatLossModels.Analysis;
import com.healthmanagement.backend.fatloss.FatLossModels.Dashboard;
import com.healthmanagement.backend.fatloss.FatLossModels.DailyLedgers;
import com.healthmanagement.backend.fatloss.FatLossModels.Overview;
import com.healthmanagement.backend.fatloss.FatLossModels.WorkoutFuelResponse;
import com.healthmanagement.backend.health.HealthController;
import com.healthmanagement.backend.health.HealthValidationException;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.ZoneId;

/** Fat-loss management APIs; every response only covers the caller's own data. */
@RestController
public class FatLossController {
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final int MAX_RANGE_DAYS = 366;
    private static final int DEFAULT_ANALYSIS_DAYS = 90;

    private final FatLossService service;

    public FatLossController(FatLossService service) {
        this.service = service;
    }

    /** Combined page data using one normalized data context for faster range switching. */
    @GetMapping("/api/fatloss/dashboard")
    public Dashboard dashboard(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(required = false) Integer days,
            @RequestParam(defaultValue = "false") boolean all) {
        long userId = requireActor(actor);
        int bounded = days == null ? DEFAULT_ANALYSIS_DAYS : Math.clamp(days, 14, MAX_RANGE_DAYS);
        return service.dashboard(userId, bounded, all);
    }

    /** Headline numbers: latest composition, 7/30-day energy balance, normalization report. */
    @GetMapping("/api/fatloss/overview")
    public Overview overview(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate today) {
        long userId = requireActor(actor);
        LocalDate effectiveToday = today == null ? LocalDate.now(SHANGHAI) : today;
        return service.overview(userId, effectiveToday);
    }

    /** Daily energy ledger: expenditure split, estimated intake, balance and body composition. */
    @GetMapping("/api/fatloss/daily")
    public DailyLedgers daily(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        long userId = requireActor(actor);
        validateRange(from, to);
        return service.daily(userId, from, to);
    }

    /** Per-workout fat/carb/protein fuel split plus range aggregates. */
    @GetMapping("/api/fatloss/workout-fuel")
    public WorkoutFuelResponse workoutFuel(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "60") int limit) {
        long userId = requireActor(actor);
        validateRange(from, to);
        return service.workoutFuel(userId, from, to, Math.clamp(limit, 1, 500));
    }

    /** Period analysis: weekly breakdown, summary metrics and rule-based advice. */
    @GetMapping("/api/fatloss/analysis")
    public Analysis analysis(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(defaultValue = "" + DEFAULT_ANALYSIS_DAYS) int days) {
        long userId = requireActor(actor);
        int bounded = Math.clamp(days, 14, MAX_RANGE_DAYS);
        LocalDate today = LocalDate.now(SHANGHAI);
        return service.analysis(userId, today.minusDays(bounded - 1L), today);
    }

    private static void validateRange(LocalDate from, LocalDate to) {
        if (from == null || to == null) {
            throw new HealthValidationException("from and to dates are required");
        }
        if (to.isBefore(from)) {
            throw new HealthValidationException("to must not be before from");
        }
        if (!from.plusDays(MAX_RANGE_DAYS).isAfter(to)) {
            throw new HealthValidationException("range must stay within " + MAX_RANGE_DAYS + " days");
        }
    }

    private static long requireActor(HealthUserPrincipal actor) {
        return HealthController.requireActor(actor == null ? null : actor.id());
    }
}
