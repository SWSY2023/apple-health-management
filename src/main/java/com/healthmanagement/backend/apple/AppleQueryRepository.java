package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.health.DateRange;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

import static com.healthmanagement.backend.apple.AppleActivityAggregation.Metric.ACTIVE_ENERGY;
import static com.healthmanagement.backend.apple.AppleActivityAggregation.Metric.EXERCISE;
import static com.healthmanagement.backend.jooq.tables.AppleActivitySummaries.APPLE_ACTIVITY_SUMMARIES;
import static com.healthmanagement.backend.jooq.tables.AppleDatasetSummary.APPLE_DATASET_SUMMARY;
import static com.healthmanagement.backend.jooq.tables.AppleHealthRecords.APPLE_HEALTH_RECORDS;
import static com.healthmanagement.backend.jooq.tables.AppleImportRuns.APPLE_IMPORT_RUNS;
import static com.healthmanagement.backend.jooq.tables.AppleWorkoutRoutePoints.APPLE_WORKOUT_ROUTE_POINTS;
import static com.healthmanagement.backend.jooq.tables.AppleWorkouts.APPLE_WORKOUTS;

/** Read-only queries over imported Apple data; every query is scoped to one account. */
@Repository
public class AppleQueryRepository {
    private final DSLContext dsl;

    public AppleQueryRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    /** Overview snapshot served to the dashboard/sync page; read from the settled summary row. */
    public record SummarySnapshot(long recordCount, Instant earliest, Instant latest, long workoutCount,
            com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns lastSuccessfulRun) {}

    /**
     * Reads the pre-settled {@code apple_dataset_summary} row (primary-key lookup). Counts are
     * maintained by the import flow; until the first settlement completes the snapshot reports
     * zeros rather than running a million-row scan on the request path.
     */
    public SummarySnapshot summarySnapshot(long userId) {
        var summary = dsl.selectFrom(APPLE_DATASET_SUMMARY)
                .where(APPLE_DATASET_SUMMARY.USER_ID.eq(userId))
                .fetchOneInto(com.healthmanagement.backend.jooq.tables.pojos.AppleDatasetSummary.class);
        return new SummarySnapshot(
                summary == null ? 0 : summary.getRecordCount(),
                summary == null || summary.getEarliestAt() == null ? null
                        : summary.getEarliestAt().toInstant(java.time.ZoneOffset.UTC),
                summary == null || summary.getLatestAt() == null ? null
                        : summary.getLatestAt().toInstant(java.time.ZoneOffset.UTC),
                summary == null ? 0 : summary.getWorkoutCount(),
                lastFinishedRun(userId));
    }

    public record TypeSummary(String type, String kind, long count, Instant earliest, Instant latest) {}

    /**
     * Groups only by {@code type} so MySQL can serve it from the {@code (user_id, type, start_at)}
     * index with a loose index scan; including {@code kind} would force a ~1M-row full scan on
     * small remote hosts. The kind is derived from the identifier prefix instead.
     */
    public List<TypeSummary> typeSummaries(long userId) {
        return dsl.resultQuery("""
                        SELECT type, COUNT(*) AS cnt, MIN(start_at) AS min_at, MAX(start_at) AS max_at
                        FROM apple_health_records WHERE user_id = ? GROUP BY type ORDER BY type
                        """, userId)
                .fetch(record -> new TypeSummary(
                        record.get("type", String.class),
                        record.get("type", String.class).startsWith("HKQuantity") ? "quantity" : "category",
                        record.get("cnt", Long.class),
                        instant(record.get("min_at", LocalDateTime.class)),
                        instant(record.get("max_at", LocalDateTime.class))));
    }

    public record DailyAggregate(LocalDate date, String type, BigDecimal sum, BigDecimal avg,
            BigDecimal min, BigDecimal max, long samples) {}

    /** Per Shanghai calendar day aggregation; the type list is bound as parameters. */
    @Transactional(readOnly = true)
    public List<DailyAggregate> dailyAggregates(long userId, List<String> types, DateRange range) {
        var activityMetrics = Arrays.stream(AppleActivityAggregation.Metric.values())
                .filter(metric -> types.contains(metric.type)).toList();
        if (activityMetrics.isEmpty()) {
            return quantityAggregates(userId, types, range.startInclusive(), range.endExclusive());
        }
        var activityTypes = activityMetrics.stream().map(metric -> metric.type).toList();
        var quantityTypes = types.stream().filter(type -> !activityTypes.contains(type)).toList();
        var rows = new ArrayList<>(activityAggregates(userId, activityMetrics, range));
        if (!quantityTypes.isEmpty()) {
            rows.addAll(quantityAggregates(userId, quantityTypes, range.startInclusive(), range.endExclusive()));
        }
        rows.sort(Comparator.comparing(DailyAggregate::date).thenComparing(DailyAggregate::type));
        return rows;
    }

    private List<DailyAggregate> activityAggregates(long userId,
            List<AppleActivityAggregation.Metric> metrics, DateRange range) {
        var records = APPLE_HEALTH_RECORDS;
        List<ActivitySummaryRow> summaries = metrics.contains(ACTIVE_ENERGY) || metrics.contains(EXERCISE)
                ? activitySummaries(userId, range.from(), range.to()) : List.of();
        var supportedMetrics = DSL.or(metrics.stream()
                .map(metric -> records.TYPE.eq(metric.type).and(records.UNIT.eq(metric.unit))
                        .and(activitySampleRanges(metric, range, summaries))).toList());
        var condition = records.USER_ID.eq(userId)
                .and(records.KIND.eq("quantity")).and(records.NUM_VALUE.ge(BigDecimal.ZERO))
                .and(supportedMetrics);
        // The export does not store Health's source ordering. Prefer Watch, then iPhone, for overlap.
        var priority = DSL.min(DSL.when(records.DEVICE.containsIgnoreCase("model:watch")
                        .or(records.SOURCE_NAME.containsIgnoreCase("watch")), 0)
                .when(records.DEVICE.containsIgnoreCase("model:iphone")
                        .or(records.SOURCE_NAME.containsIgnoreCase("iphone")), 1)
                .otherwise(2));
        // Older imports may retain one row per temporary device address. Identical intervals and
        // values represent one contribution regardless of how many copies or sources recorded them.
        // Connector/J's timestamp getter shifts a UTC DATETIME into the JVM zone. Read it as text.
        var start = DSL.field("{0}", String.class, records.START_AT);
        var end = DSL.field("{0}", String.class, records.END_AT);
        var sampleQuery = dsl.select(records.TYPE, start, end, records.NUM_VALUE, priority)
                .from(records.forceIndex("idx_apple_records_user_type_time_value"))
                .where(condition)
                .groupBy(records.TYPE, records.START_AT, records.END_AT, records.NUM_VALUE)
                .getQuery();
        // Batch base-table lookups for the device and end time instead of reading them in index order.
        sampleQuery.addHint("/*+ MRR(apple_health_records idx_apple_records_user_type_time_value) "
                + "SET_VAR(read_rnd_buffer_size=16777216) */");
        var samples = sampleQuery.fetch(row -> new AppleActivityAggregation.Sample(
                row.value1(), activityTimestamp(row.value2()), activityTimestamp(row.value3()),
                row.value4(), row.value5()));
        var rows = new ArrayList<>(AppleActivityAggregation.daily(samples));
        for (ActivitySummaryRow summary : summaries) {
            if (metrics.contains(ACTIVE_ENERGY) && summary.activeEnergy() != null) {
                rows.add(new DailyAggregate(summary.date(), ACTIVE_ENERGY.type, summary.activeEnergy(),
                        null, null, null, 0));
            }
            if (metrics.contains(EXERCISE) && summary.exerciseTimeMin() != null) {
                rows.add(new DailyAggregate(summary.date(), EXERCISE.type, summary.exerciseTimeMin(),
                        null, null, null, 0));
            }
        }
        return rows;
    }

    private static Condition activitySampleRanges(AppleActivityAggregation.Metric metric, DateRange range,
            List<ActivitySummaryRow> summaries) {
        Instant start = range.startInclusive();
        if (metric != ACTIVE_ENERGY && metric != EXERCISE) {
            return activitySampleRange(start, range.endExclusive());
        }
        // Read raw samples only for days without this metric's ring total, including days before
        // the first and after the last summary. Consecutive summary days add no extra predicates.
        List<Condition> gaps = new ArrayList<>();
        for (ActivitySummaryRow summary : summaries) {
            BigDecimal value = metric == ACTIVE_ENERGY ? summary.activeEnergy() : summary.exerciseTimeMin();
            if (value == null) {
                continue;
            }
            Instant dayStart = summary.date().atStartOfDay(DateRange.SHANGHAI).toInstant();
            if (start == null || start.isBefore(dayStart)) {
                gaps.add(activitySampleRange(start, dayStart));
            }
            start = summary.date().plusDays(1).atStartOfDay(DateRange.SHANGHAI).toInstant();
        }
        if (range.endExclusive() == null || start == null || start.isBefore(range.endExclusive())) {
            gaps.add(activitySampleRange(start, range.endExclusive()));
        }
        return gaps.isEmpty() ? DSL.falseCondition() : DSL.or(gaps);
    }

    private static Condition activitySampleRange(Instant start, Instant end) {
        var field = APPLE_HEALTH_RECORDS.START_AT;
        Condition condition = DSL.noCondition();
        if (start != null) {
            condition = condition.and(field.ge(DSL.cast(AppleImportRepository.utcLiteral(start), field.getDataType())));
        }
        if (end != null) {
            condition = condition.and(field.lt(DSL.cast(AppleImportRepository.utcLiteral(end), field.getDataType())));
        }
        return condition;
    }

    private static LocalDateTime activityTimestamp(String text) {
        return text == null ? null : LocalDateTime.parse(text.replace(' ', 'T'));
    }

    private List<DailyAggregate> quantityAggregates(long userId, List<String> types, Instant fromInclusive,
            Instant toExclusive) {
        StringBuilder sql = new StringBuilder("""
                SELECT DATE(CONVERT_TZ(start_at, '+00:00', '+08:00')) AS day, type,
                       SUM(num_value) AS total, AVG(num_value) AS avg_value, MIN(num_value) AS min_value,
                       MAX(num_value) AS max_value, COUNT(*) AS samples
                FROM apple_health_records FORCE INDEX (idx_apple_records_user_type_time_value)
                WHERE user_id = ? AND kind = 'quantity' AND num_value IS NOT NULL AND type IN (""");
        sql.append("?, ".repeat(types.size() - 1)).append("?)");
        if (fromInclusive != null) {
            sql.append(" AND start_at >= ?");
        }
        if (toExclusive != null) {
            sql.append(" AND start_at < ?");
        }
        sql.append(" GROUP BY day, type ORDER BY day, type");
        var binds = new ArrayList<Object>();
        binds.add(userId);
        binds.addAll(types);
        if (fromInclusive != null) {
            binds.add(AppleImportRepository.utcLiteral(fromInclusive));
        }
        if (toExclusive != null) {
            binds.add(AppleImportRepository.utcLiteral(toExclusive));
        }
        return dsl.resultQuery(sql.toString(), binds.toArray())
                .fetch(record -> new DailyAggregate(
                        record.get("day", LocalDate.class),
                        record.get("type", String.class),
                        record.get("total", BigDecimal.class),
                        record.get("avg_value", BigDecimal.class),
                        record.get("min_value", BigDecimal.class),
                        record.get("max_value", BigDecimal.class),
                        record.get("samples", Long.class)));
    }

    public record InsightPoint(String type, LocalDate date, BigDecimal value, long samples) {}

    List<InsightPoint> insightPoints(long userId, AppleInsightGroup group, DateRange range) {
        var records = APPLE_HEALTH_RECORDS;
        var day = DSL.field("date(convert_tz({0}, '+00:00', '+08:00'))", LocalDate.class, records.START_AT);
        var supportedUnits = DSL.or(group.metrics().stream()
                .map(metric -> records.TYPE.eq(metric.type()).and(records.UNIT.eq(metric.unit())))
                .toList());
        // Keep user, type and start time as index range predicates and use the same UTC binds as other reads.
        var condition = records.USER_ID.eq(userId)
                .and(records.TYPE.in(group.metrics().stream().map(AppleInsightGroup.Metric::type).toList()))
                .and(records.START_AT.ge(DSL.cast(AppleImportRepository.utcLiteral(range.startInclusive()),
                        records.START_AT.getDataType())))
                .and(records.KIND.eq("quantity"))
                .and(records.NUM_VALUE.isNotNull())
                .and(supportedUnits);
        Instant endExclusive = range.endExclusive();
        if (endExclusive != null) {
            condition = condition.and(records.START_AT.lt(DSL.cast(
                    AppleImportRepository.utcLiteral(endExclusive), records.START_AT.getDataType())));
        }

        // HealthKit exports these gait percentages as fractions. The API uses percentage points.
        var normalizedValue = DSL.when(records.UNIT.eq("%"), records.NUM_VALUE.mul(BigDecimal.valueOf(100)))
                .otherwise(records.NUM_VALUE);
        var value = group == AppleInsightGroup.HEARING ? DSL.max(normalizedValue) : DSL.avg(normalizedValue);
        var samples = DSL.count().cast(Long.class);
        return dsl.select(records.TYPE, day, value, samples)
                .from(records.forceIndex("idx_apple_records_user_type_time_value"))
                .where(condition)
                .groupBy(day, records.TYPE)
                .orderBy(day, records.TYPE)
                .fetch(record -> new InsightPoint(record.value1(), record.value2(), record.value3(), record.value4()));
    }

    public record RecordPoint(String type, String kind, BigDecimal value, String rawValue, String unit,
            String sourceName, String device, Instant startAt, Instant endAt) {}

    public List<RecordPoint> records(long userId, String type, Instant fromInclusive, Instant toExclusive,
            int limit, int offset) {
        var condition = APPLE_HEALTH_RECORDS.USER_ID.eq(userId).and(APPLE_HEALTH_RECORDS.TYPE.eq(type));
        if (fromInclusive != null) {
            condition = condition.and(APPLE_HEALTH_RECORDS.START_AT
                    .ge(DSL.cast(AppleImportRepository.utcLiteral(fromInclusive),
                            APPLE_HEALTH_RECORDS.START_AT.getDataType())));
        }
        if (toExclusive != null) {
            condition = condition.and(APPLE_HEALTH_RECORDS.START_AT.lt(DSL.cast(
                    AppleImportRepository.utcLiteral(toExclusive),
                    APPLE_HEALTH_RECORDS.START_AT.getDataType())));
        }
        return dsl.selectFrom(APPLE_HEALTH_RECORDS)
                .where(condition)
                .orderBy(APPLE_HEALTH_RECORDS.START_AT, APPLE_HEALTH_RECORDS.RECORD_KEY)
                .limit(limit)
                .offset(offset)
                .fetch(record -> new RecordPoint(
                        record.get(APPLE_HEALTH_RECORDS.TYPE),
                        record.get(APPLE_HEALTH_RECORDS.KIND),
                        record.get(APPLE_HEALTH_RECORDS.NUM_VALUE),
                        record.get(APPLE_HEALTH_RECORDS.RAW_VALUE),
                        record.get(APPLE_HEALTH_RECORDS.UNIT),
                        record.get(APPLE_HEALTH_RECORDS.SOURCE_NAME),
                        record.get(APPLE_HEALTH_RECORDS.DEVICE),
                        instant(record.get(APPLE_HEALTH_RECORDS.START_AT)),
                        instant(record.get(APPLE_HEALTH_RECORDS.END_AT))));
    }

    public record SleepInterval(LocalDate night, String stage, long seconds, long intervals) {}

    /** Sleep stage seconds grouped by Shanghai "night" (interval start shifted back 12 hours). */
    public List<SleepInterval> sleepIntervals(long userId, Instant fromInclusive, Instant toExclusive) {
        StringBuilder sql = new StringBuilder("""
                SELECT DATE(CONVERT_TZ(start_at, '+00:00', '+08:00') - INTERVAL 12 HOUR) AS night,
                       raw_value AS stage, SUM(TIMESTAMPDIFF(SECOND, start_at, end_at)) AS seconds,
                       COUNT(*) AS intervals
                FROM apple_health_records FORCE INDEX (idx_apple_records_user_type_time_value)
                WHERE user_id = ? AND type = 'HKCategoryTypeIdentifierSleepAnalysis' AND end_at IS NOT NULL
                """);
        if (fromInclusive != null) {
            sql.append(" AND start_at >= ?");
        }
        if (toExclusive != null) {
            sql.append(" AND start_at < ?");
        }
        sql.append(" GROUP BY night, stage ORDER BY night");
        var binds = new java.util.ArrayList<Object>();
        binds.add(userId);
        if (fromInclusive != null) {
            binds.add(AppleImportRepository.utcLiteral(fromInclusive));
        }
        if (toExclusive != null) {
            binds.add(AppleImportRepository.utcLiteral(toExclusive));
        }
        return dsl.resultQuery(sql.toString(), binds.toArray())
                .fetch(record -> new SleepInterval(
                        record.get("night", LocalDate.class),
                        record.get("stage", String.class),
                        record.get("seconds", Long.class) == null ? 0 : record.get("seconds", Long.class),
                        record.get("intervals", Long.class)));
    }

    public record WorkoutRow(long id, String activityType, java.math.BigDecimal durationSec,
            java.math.BigDecimal totalDistanceKm, java.math.BigDecimal totalEnergyKcal, String sourceName,
            String device, Instant startAt, Instant endAt, String routeFile, long routePointCount) {}

    public List<WorkoutRow> workouts(long userId, String activityType, Instant fromInclusive,
            Instant toExclusive, int limit, int offset) {
        var condition = APPLE_WORKOUTS.USER_ID.eq(userId);
        if (activityType != null && !activityType.isBlank()) {
            condition = condition.and(APPLE_WORKOUTS.ACTIVITY_TYPE.eq(activityType));
        }
        if (fromInclusive != null) {
            condition = condition.and(APPLE_WORKOUTS.START_AT.ge(DSL.cast(
                    AppleImportRepository.utcLiteral(fromInclusive),
                    APPLE_WORKOUTS.START_AT.getDataType())));
        }
        if (toExclusive != null) {
            condition = condition.and(APPLE_WORKOUTS.START_AT.lt(DSL.cast(
                    AppleImportRepository.utcLiteral(toExclusive),
                    APPLE_WORKOUTS.START_AT.getDataType())));
        }
        return dsl.select(APPLE_WORKOUTS.ID, APPLE_WORKOUTS.ACTIVITY_TYPE, APPLE_WORKOUTS.DURATION_SEC,
                        APPLE_WORKOUTS.TOTAL_DISTANCE_KM, APPLE_WORKOUTS.TOTAL_ENERGY_KCAL,
                        APPLE_WORKOUTS.SOURCE_NAME, APPLE_WORKOUTS.DEVICE, APPLE_WORKOUTS.START_AT,
                        APPLE_WORKOUTS.END_AT, APPLE_WORKOUTS.ROUTE_FILE,
                        DSL.count(APPLE_WORKOUT_ROUTE_POINTS.ID).cast(Long.class))
                .from(APPLE_WORKOUTS)
                .leftJoin(APPLE_WORKOUT_ROUTE_POINTS)
                .on(APPLE_WORKOUT_ROUTE_POINTS.WORKOUT_ID.eq(APPLE_WORKOUTS.ID))
                .where(condition)
                .groupBy(APPLE_WORKOUTS.ID)
                .orderBy(APPLE_WORKOUTS.START_AT.desc(), APPLE_WORKOUTS.ID.desc())
                .limit(limit)
                .offset(offset)
                .fetch(record -> new WorkoutRow(
                        record.get(APPLE_WORKOUTS.ID),
                        record.get(APPLE_WORKOUTS.ACTIVITY_TYPE),
                        record.get(APPLE_WORKOUTS.DURATION_SEC),
                        record.get(APPLE_WORKOUTS.TOTAL_DISTANCE_KM),
                        record.get(APPLE_WORKOUTS.TOTAL_ENERGY_KCAL),
                        record.get(APPLE_WORKOUTS.SOURCE_NAME),
                        record.get(APPLE_WORKOUTS.DEVICE),
                        instant(record.get(APPLE_WORKOUTS.START_AT)),
                        instant(record.get(APPLE_WORKOUTS.END_AT)),
                        record.get(APPLE_WORKOUTS.ROUTE_FILE),
                        record.get(DSL.count(APPLE_WORKOUT_ROUTE_POINTS.ID).cast(Long.class))));
    }

    public com.healthmanagement.backend.jooq.tables.pojos.AppleWorkouts findWorkout(long userId, long workoutId) {
        return dsl.selectFrom(APPLE_WORKOUTS)
                .where(APPLE_WORKOUTS.USER_ID.eq(userId).and(APPLE_WORKOUTS.ID.eq(workoutId)))
                .fetchOneInto(com.healthmanagement.backend.jooq.tables.pojos.AppleWorkouts.class);
    }

    public record RoutePoint(Instant time, BigDecimal lon, BigDecimal lat, BigDecimal elevation,
            BigDecimal speed, BigDecimal course) {}

    public List<RoutePoint> routePoints(long userId, long workoutId) {
        return dsl.selectFrom(APPLE_WORKOUT_ROUTE_POINTS)
                .where(APPLE_WORKOUT_ROUTE_POINTS.USER_ID.eq(userId)
                        .and(APPLE_WORKOUT_ROUTE_POINTS.WORKOUT_ID.eq(workoutId)))
                .orderBy(APPLE_WORKOUT_ROUTE_POINTS.POINT_TIME, APPLE_WORKOUT_ROUTE_POINTS.ID)
                .fetch(record -> new RoutePoint(
                        instant(record.get(APPLE_WORKOUT_ROUTE_POINTS.POINT_TIME)),
                        record.get(APPLE_WORKOUT_ROUTE_POINTS.LON),
                        record.get(APPLE_WORKOUT_ROUTE_POINTS.LAT),
                        record.get(APPLE_WORKOUT_ROUTE_POINTS.ELEVATION_M),
                        record.get(APPLE_WORKOUT_ROUTE_POINTS.SPEED_MPS),
                        record.get(APPLE_WORKOUT_ROUTE_POINTS.COURSE_DEG)));
    }

    public record ActivitySummaryRow(LocalDate date, BigDecimal activeEnergy, BigDecimal activeEnergyGoal,
            BigDecimal moveTimeMin, BigDecimal moveTimeGoalMin, BigDecimal exerciseTimeMin,
            BigDecimal exerciseTimeGoalMin, BigDecimal standHours, BigDecimal standHoursGoal) {}

    public List<ActivitySummaryRow> activitySummaries(long userId, LocalDate from, LocalDate to) {
        var condition = APPLE_ACTIVITY_SUMMARIES.USER_ID.eq(userId);
        if (from != null) {
            condition = condition.and(APPLE_ACTIVITY_SUMMARIES.SUMMARY_DATE.ge(from));
        }
        if (to != null) {
            condition = condition.and(APPLE_ACTIVITY_SUMMARIES.SUMMARY_DATE.le(to));
        }
        return dsl.selectFrom(APPLE_ACTIVITY_SUMMARIES)
                .where(condition)
                .orderBy(APPLE_ACTIVITY_SUMMARIES.SUMMARY_DATE)
                .fetch(record -> new ActivitySummaryRow(
                        record.get(APPLE_ACTIVITY_SUMMARIES.SUMMARY_DATE),
                        record.get(APPLE_ACTIVITY_SUMMARIES.ACTIVE_ENERGY_KCAL),
                        record.get(APPLE_ACTIVITY_SUMMARIES.ACTIVE_ENERGY_GOAL_KCAL),
                        record.get(APPLE_ACTIVITY_SUMMARIES.APPLE_MOVE_TIME_MIN),
                        record.get(APPLE_ACTIVITY_SUMMARIES.APPLE_MOVE_TIME_GOAL_MIN),
                        record.get(APPLE_ACTIVITY_SUMMARIES.APPLE_EXERCISE_TIME_MIN),
                        record.get(APPLE_ACTIVITY_SUMMARIES.APPLE_EXERCISE_TIME_GOAL_MIN),
                        record.get(APPLE_ACTIVITY_SUMMARIES.APPLE_STAND_HOURS),
                        record.get(APPLE_ACTIVITY_SUMMARIES.APPLE_STAND_HOURS_GOAL)));
    }

    public long workoutCount(long userId) {
        return dsl.select(DSL.count().cast(Long.class)).from(APPLE_WORKOUTS)
                .where(APPLE_WORKOUTS.USER_ID.eq(userId)).fetchSingle(0, Long.class);
    }

    public com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns lastFinishedRun(long userId) {
        return dsl.selectFrom(APPLE_IMPORT_RUNS)
                .where(APPLE_IMPORT_RUNS.USER_ID.eq(userId).and(APPLE_IMPORT_RUNS.STATUS.eq("SUCCEEDED")))
                .orderBy(APPLE_IMPORT_RUNS.ID.desc())
                .limit(1)
                .fetchOneInto(com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns.class);
    }

    public record Total(long recordCount, Instant earliest, Instant latest) {}

    public Total recordTotals(long userId) {
        return dsl.resultQuery("""
                        SELECT COUNT(*) AS cnt, MIN(start_at) AS min_at, MAX(start_at) AS max_at
                        FROM apple_health_records WHERE user_id = ?
                        """, userId)
                .fetchSingle(record -> new Total(
                        record.get("cnt", Long.class),
                        instant(record.get("min_at", LocalDateTime.class)),
                        instant(record.get("max_at", LocalDateTime.class))));
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
