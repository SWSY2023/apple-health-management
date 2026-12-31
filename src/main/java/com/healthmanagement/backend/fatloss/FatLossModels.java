package com.healthmanagement.backend.fatloss;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Response payloads of the fat-loss management module. */
public final class FatLossModels {
    private FatLossModels() {}

    public record SourceOffset(String sourceName, BigDecimal fatPctOffset, BigDecimal weightKgOffset,
            BigDecimal leanKgOffset, long overlapDays) {}

    public record NormalizationReport(String referenceSource, List<SourceOffset> offsets, String note) {}

    public record CompositionSnapshot(LocalDate date, BigDecimal weightKg, BigDecimal fatPct,
            BigDecimal leanKg, String source, Instant measuredAt) {}

    public record CompositionDelta(BigDecimal weightKg, BigDecimal fatPct, BigDecimal leanKg) {}

    public record WindowStats(BigDecimal avgTdeeKcal, BigDecimal avgIntakeKcal, BigDecimal avgBalanceKcal,
            BigDecimal workoutKcal, long energyDays, long intakeDays) {}

    public record Overview(
            CompositionSnapshot latest,
            CompositionSnapshot sevenDaysAgo,
            CompositionDelta delta7,
            CompositionSnapshot thirtyDaysAgo,
            CompositionDelta delta30,
            WindowStats last7,
            WindowStats last30,
            NormalizationReport normalization,
            LocalDate dataFrom,
            LocalDate dataTo) {}

    public record DailyLedger(LocalDate date, BigDecimal basalKcal, BigDecimal activeKcal,
            BigDecimal expenditureKcal, BigDecimal workoutKcal, long workoutCount,
            BigDecimal weightKg, BigDecimal fatPct, BigDecimal leanKg,
            BigDecimal estimatedIntakeKcal, BigDecimal balanceKcal) {}

    public record DailyLedgers(List<DailyLedger> days, NormalizationReport normalization,
            BigDecimal restingHeartRate) {}

    public record FuelSplit(BigDecimal fatKcal, BigDecimal carbKcal, BigDecimal proteinKcal,
            BigDecimal fatGrams, BigDecimal carbGrams, BigDecimal proteinGrams,
            BigDecimal fatShare, BigDecimal carbShare, BigDecimal proteinShare) {}

    public record WorkoutFuelItem(long id, LocalDate date, String activityType, Instant startAt,
            int durationMin, BigDecimal kcal, double relativeIntensity, String intensitySource,
            FuelSplit fuel) {}

    public record FuelAggregate(BigDecimal totalKcal, BigDecimal totalMinutes, long workouts,
            FuelSplit totals, List<Map<String, Object>> byType) {}

    public record WorkoutFuelResponse(List<WorkoutFuelItem> workouts, FuelAggregate aggregate,
            BigDecimal restingHeartRate, Integer maxHeartRate) {}

    public record WeeklyPeriod(LocalDate weekStart, LocalDate weekEnd, BigDecimal avgTdeeKcal,
            BigDecimal avgIntakeKcal, BigDecimal avgBalanceKcal, BigDecimal weightStartKg,
            BigDecimal weightEndKg, BigDecimal fatStartPct, BigDecimal fatEndPct,
            BigDecimal fatMassDeltaKg, BigDecimal leanDeltaKg, BigDecimal workoutKcal,
            BigDecimal workoutMinutes, long workoutCount, FuelSplit fuel) {}

    public record AnalysisSummary(LocalDate from, LocalDate to, BigDecimal maintenanceTdeeKcal,
            BigDecimal recentTdeeKcal, BigDecimal avgIntakeKcal, BigDecimal avgBalanceKcal,
            BigDecimal weightChangeKg, BigDecimal fatMassChangeKg, BigDecimal leanChangeKg,
            BigDecimal fatPctChange, BigDecimal weeklyFatMassSlopeKg, BigDecimal weeklyLeanSlopeKg,
            BigDecimal fatLossEnergyShare, BigDecimal workoutKcal, BigDecimal workoutMinutes,
            long workoutCount, FuelSplit fuel, long analysisDays, long energyDays,
            long intakeEstimateDays, long bodyFatDays) {}

    public record Advice(String level, String title, String detail) {}

    public record Analysis(AnalysisSummary summary, List<WeeklyPeriod> weeks,
            NormalizationReport normalization, List<Advice> advice) {}

    public record Dashboard(Overview overview, DailyLedgers daily, Analysis analysis) {}
}
