package com.healthmanagement.backend.apple;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;

/** Parsed rows from an Apple Health export; one importer batch item per record. */
public final class AppleModels {
    private AppleModels() {}

    public record AppleRecordRow(
            String recordKey,
            String type,
            String kind,
            BigDecimal numValue,
            String rawValue,
            String unit,
            String sourceName,
            String device,
            Instant startAt,
            Instant endAt,
            Instant creationAt) {}

    public record AppleWorkoutRow(
            String workoutKey,
            String activityType,
            BigDecimal durationSec,
            BigDecimal totalDistanceKm,
            BigDecimal totalEnergyKcal,
            BigDecimal activeEnergyKcal,
            BigDecimal basalEnergyKcal,
            BigDecimal avgHeartRate,
            BigDecimal avgMets,
            String sourceName,
            String device,
            Instant startAt,
            Instant endAt,
            Instant creationAt,
            String statisticsJson,
            String eventsJson,
            String metadataJson,
            String routeFile) {}

    public record AppleRoutePointRow(
            Instant time,
            BigDecimal lon,
            BigDecimal lat,
            BigDecimal elevation,
            BigDecimal speed,
            BigDecimal course) {}

    public record AppleActivitySummaryRow(
            LocalDate date,
            BigDecimal activeEnergyKcal,
            BigDecimal activeEnergyGoalKcal,
            BigDecimal appleMoveTimeMin,
            BigDecimal appleMoveTimeGoalMin,
            BigDecimal appleExerciseTimeMin,
            BigDecimal appleExerciseTimeGoalMin,
            BigDecimal appleStandHours,
            BigDecimal appleStandHoursGoal) {}

    /** Listener receives streamed elements; parsers never materialize the whole export. */
    public interface Listener {
        default void onExportDate(Instant exportDate) {}

        default void onMe(Map<String, String> attributes) {}

        default void onRecord(AppleRecordRow record) {}

        default void onWorkout(AppleWorkoutRow workout) {}

        default void onActivitySummary(AppleActivitySummaryRow summary) {}
    }
}
