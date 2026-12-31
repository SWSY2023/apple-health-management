package com.healthmanagement.backend.fatloss;

import com.healthmanagement.backend.apple.AppleImportRepository;

import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import static com.healthmanagement.backend.jooq.tables.AppleHealthRecords.APPLE_HEALTH_RECORDS;
import static com.healthmanagement.backend.jooq.tables.AppleImportRuns.APPLE_IMPORT_RUNS;
import static com.healthmanagement.backend.jooq.tables.AppleWorkouts.APPLE_WORKOUTS;

/**
 * Read queries backing the fat-loss analysis; all queries are user-scoped. Body metrics and
 * resting heart rate volumes are small (hundreds of rows) and are aggregated in the service,
 * while day-level energy sums are pre-aggregated by MySQL.
 */
@Repository
public class FatLossRepository {
    /** MySQL DATETIME columns hold UTC instants; Shanghai calendar days are cut in SQL. */
    private static final String TYPE_BASAL = "HKQuantityTypeIdentifierBasalEnergyBurned";
    private static final String TYPE_ACTIVE = "HKQuantityTypeIdentifierActiveEnergyBurned";

    private final DSLContext dsl;

    public FatLossRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public record DailyEnergy(LocalDate date, BigDecimal basalKcal, BigDecimal activeKcal) {}

    private record EnergySource(LocalDate date, String source, BigDecimal basalKcal,
            BigDecimal activeKcal) {}

    /** Daily Move totals take precedence over records from potentially overlapping sources. */
    public List<DailyEnergy> dailyEnergy(long userId, LocalDate fromInclusive, LocalDate toInclusive) {
        List<EnergySource> raw = dsl.resultQuery("""
                        SELECT DATE(CONVERT_TZ(start_at, '+00:00', '+08:00')) AS day,
                               source_name,
                               SUM(CASE WHEN type = ? THEN num_value END) AS basal,
                               SUM(CASE WHEN type = ? THEN num_value END) AS active
                        FROM apple_health_records FORCE INDEX (idx_apple_records_user_type_time_value)
                        WHERE user_id = ? AND type IN (?, ?) AND num_value IS NOT NULL
                          AND start_at >= ? AND start_at < ?
                        GROUP BY day, source_name ORDER BY day, source_name
                        """,
                TYPE_BASAL, TYPE_ACTIVE, userId, TYPE_BASAL, TYPE_ACTIVE,
                literal(fromInclusive.atStartOfDay(FatLossService.SHANGHAI).toInstant()),
                literal(toInclusive.plusDays(1).atStartOfDay(FatLossService.SHANGHAI).toInstant()))
                .fetch(record -> new EnergySource(
                        record.get("day", LocalDate.class),
                        record.get("source_name", String.class),
                        record.get("basal", BigDecimal.class),
                        record.get("active", BigDecimal.class)));
        Map<LocalDate, List<EnergySource>> byDay = new HashMap<>();
        raw.forEach(row -> byDay.computeIfAbsent(row.date(), ignored -> new ArrayList<>()).add(row));
        Map<LocalDate, BigDecimal> moveByDay = dsl.resultQuery("""
                        SELECT summary_date AS day, active_energy_kcal
                        FROM apple_activity_summaries
                        WHERE user_id = ? AND summary_date BETWEEN ? AND ?
                          AND active_energy_kcal IS NOT NULL
                        """, userId, fromInclusive, toInclusive)
                .fetchMap(record -> record.get("day", LocalDate.class),
                        record -> record.get("active_energy_kcal", BigDecimal.class));
        TreeSet<LocalDate> dates = new TreeSet<>(byDay.keySet());
        dates.addAll(moveByDay.keySet());
        return dates.stream().map(day -> {
            List<EnergySource> rows = byDay.getOrDefault(day, List.of());
            BigDecimal basal = chooseMetric(rows, true);
            BigDecimal active = moveByDay.get(day);
            if (active == null) {
                active = chooseMetric(rows, false);
            }
            return new DailyEnergy(day, basal, active);
        }).toList();
    }

    private static BigDecimal chooseMetric(List<EnergySource> rows, boolean basal) {
        List<EnergySource> ordered = rows.stream()
                .sorted(Comparator.comparingInt((EnergySource row) -> isWatch(row.source()) ? 0 : 1)
                        .thenComparing(EnergySource::source, Comparator.nullsLast(String::compareTo)))
                .toList();
        List<BigDecimal> values = ordered.stream()
                .map(row -> basal ? row.basalKcal() : row.activeKcal())
                .filter(value -> value != null)
                .toList();
        if (values.isEmpty()) {
            return null;
        }
        for (EnergySource row : ordered) {
            if (!isWatch(row.source())) {
                break;
            }
            BigDecimal watchValue = basal ? row.basalKcal() : row.activeKcal();
            if (watchValue != null) {
                return watchValue;
            }
        }
        List<BigDecimal> sortedValues = new ArrayList<>(values);
        sortedValues.sort(BigDecimal::compareTo);
        int middle = sortedValues.size() / 2;
        return sortedValues.size() % 2 == 1 ? sortedValues.get(middle)
                : sortedValues.get(middle - 1).add(sortedValues.get(middle))
                        .divide(BigDecimal.valueOf(2));
    }

    private static boolean isWatch(String source) {
        return source != null && source.toLowerCase(java.util.Locale.ROOT).contains("watch");
    }

    public record BodyPoint(String metric, String sourceName, Instant startAt, BigDecimal value) {}

    /** All body-composition samples; small enough to normalize in the service. */
    public List<BodyPoint> bodyPoints(long userId, LocalDate fromInclusive, LocalDate toInclusive) {
        return dsl.select(APPLE_HEALTH_RECORDS.TYPE, APPLE_HEALTH_RECORDS.SOURCE_NAME,
                        APPLE_HEALTH_RECORDS.START_AT, APPLE_HEALTH_RECORDS.NUM_VALUE)
                .from(APPLE_HEALTH_RECORDS)
                .where(APPLE_HEALTH_RECORDS.USER_ID.eq(userId)
                        .and(APPLE_HEALTH_RECORDS.TYPE.in(
                                "HKQuantityTypeIdentifierBodyMass",
                                "HKQuantityTypeIdentifierBodyFatPercentage",
                                "HKQuantityTypeIdentifierLeanBodyMass"))
                        .and(APPLE_HEALTH_RECORDS.NUM_VALUE.isNotNull())
                        .and(APPLE_HEALTH_RECORDS.START_AT.ge(DSL.cast(
                                literal(fromInclusive.atStartOfDay(FatLossService.SHANGHAI).toInstant()),
                                APPLE_HEALTH_RECORDS.START_AT.getDataType()))
                                .and(APPLE_HEALTH_RECORDS.START_AT.lt(DSL.cast(
                                        literal(toInclusive.plusDays(1).atStartOfDay(FatLossService.SHANGHAI)
                                                .toInstant()),
                                        APPLE_HEALTH_RECORDS.START_AT.getDataType())))))
                .orderBy(APPLE_HEALTH_RECORDS.START_AT)
                .fetch(record -> new BodyPoint(
                        record.get(APPLE_HEALTH_RECORDS.TYPE),
                        record.get(APPLE_HEALTH_RECORDS.SOURCE_NAME),
                        instant(record.get(APPLE_HEALTH_RECORDS.START_AT)),
                        record.get(APPLE_HEALTH_RECORDS.NUM_VALUE)));
    }

    /** Earliest and latest body-composition dates regardless of range (for coverage display). */
    public record BodyRange(LocalDate from, LocalDate to) {}

    public BodyRange bodyRange(long userId) {
        return dsl.resultQuery("""
                        SELECT MIN(DATE(CONVERT_TZ(start_at, '+00:00', '+08:00'))) AS min_day,
                               MAX(DATE(CONVERT_TZ(start_at, '+00:00', '+08:00'))) AS max_day
                        FROM apple_health_records
                        WHERE user_id = ? AND type IN ('HKQuantityTypeIdentifierBodyMass',
                            'HKQuantityTypeIdentifierBodyFatPercentage',
                            'HKQuantityTypeIdentifierLeanBodyMass')
                        """, userId)
                .fetchSingle(record -> new BodyRange(
                        record.get("min_day", LocalDate.class), record.get("max_day", LocalDate.class)));
    }

    public record WorkoutSample(long id, String activityType, Instant startAt, BigDecimal durationSec,
            BigDecimal activeKcal, BigDecimal basalKcal, BigDecimal avgHeartRate, BigDecimal avgMets) {}

    public List<WorkoutSample> workouts(long userId, LocalDate fromInclusive, LocalDate toInclusive) {
        return dsl.select(APPLE_WORKOUTS.ID, APPLE_WORKOUTS.ACTIVITY_TYPE, APPLE_WORKOUTS.START_AT,
                        APPLE_WORKOUTS.DURATION_SEC, APPLE_WORKOUTS.ACTIVE_ENERGY_KCAL,
                        APPLE_WORKOUTS.BASAL_ENERGY_KCAL, APPLE_WORKOUTS.AVG_HEART_RATE,
                        APPLE_WORKOUTS.AVG_METS)
                .from(APPLE_WORKOUTS)
                .where(APPLE_WORKOUTS.USER_ID.eq(userId)
                        .and(APPLE_WORKOUTS.START_AT.ge(DSL.cast(
                                literal(fromInclusive.atStartOfDay(FatLossService.SHANGHAI).toInstant()),
                                APPLE_WORKOUTS.START_AT.getDataType()))
                                .and(APPLE_WORKOUTS.START_AT.lt(DSL.cast(
                                        literal(toInclusive.plusDays(1).atStartOfDay(FatLossService.SHANGHAI)
                                                .toInstant()),
                                        APPLE_WORKOUTS.START_AT.getDataType())))))
                .orderBy(APPLE_WORKOUTS.START_AT)
                .fetch(record -> new WorkoutSample(
                        record.get(APPLE_WORKOUTS.ID),
                        record.get(APPLE_WORKOUTS.ACTIVITY_TYPE),
                        instant(record.get(APPLE_WORKOUTS.START_AT)),
                        record.get(APPLE_WORKOUTS.DURATION_SEC),
                        record.get(APPLE_WORKOUTS.ACTIVE_ENERGY_KCAL),
                        record.get(APPLE_WORKOUTS.BASAL_ENERGY_KCAL),
                        record.get(APPLE_WORKOUTS.AVG_HEART_RATE),
                        record.get(APPLE_WORKOUTS.AVG_METS)));
    }

    /** Resting heart rate samples of the trailing window, ascending. */
    public List<BigDecimal> restingHeartRates(long userId, LocalDate fromInclusive) {
        return dsl.select(APPLE_HEALTH_RECORDS.NUM_VALUE)
                .from(APPLE_HEALTH_RECORDS)
                .where(APPLE_HEALTH_RECORDS.USER_ID.eq(userId)
                        .and(APPLE_HEALTH_RECORDS.TYPE.eq("HKQuantityTypeIdentifierRestingHeartRate"))
                        .and(APPLE_HEALTH_RECORDS.NUM_VALUE.isNotNull())
                        .and(APPLE_HEALTH_RECORDS.START_AT.ge(DSL.cast(
                                literal(fromInclusive.atStartOfDay(FatLossService.SHANGHAI).toInstant()),
                                APPLE_HEALTH_RECORDS.START_AT.getDataType()))))
                .orderBy(APPLE_HEALTH_RECORDS.START_AT)
                .fetch(record -> record.get(APPLE_HEALTH_RECORDS.NUM_VALUE));
    }

    /** Me/profile JSON of the latest successful import (holds date of birth). */
    public String lastMeInfoJson(long userId) {
        return dsl.select(APPLE_IMPORT_RUNS.ME_INFO_JSON)
                .from(APPLE_IMPORT_RUNS)
                .where(APPLE_IMPORT_RUNS.USER_ID.eq(userId)
                        .and(APPLE_IMPORT_RUNS.STATUS.eq("SUCCEEDED"))
                        .and(APPLE_IMPORT_RUNS.ME_INFO_JSON.isNotNull()))
                .orderBy(APPLE_IMPORT_RUNS.ID.desc())
                .limit(1)
                .fetchOne(record -> record.get(APPLE_IMPORT_RUNS.ME_INFO_JSON));
    }

    private static String literal(Instant time) {
        return AppleImportRepository.utcLiteral(time);
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
