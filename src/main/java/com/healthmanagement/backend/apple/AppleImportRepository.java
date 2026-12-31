package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.apple.AppleModels.AppleActivitySummaryRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRecordRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRoutePointRow;
import com.healthmanagement.backend.apple.AppleModels.AppleWorkoutRow;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static com.healthmanagement.backend.jooq.tables.AppleImportRuns.APPLE_IMPORT_RUNS;
import static com.healthmanagement.backend.jooq.tables.AppleWorkoutRoutePoints.APPLE_WORKOUT_ROUTE_POINTS;
import static com.healthmanagement.backend.jooq.tables.AppleWorkouts.APPLE_WORKOUTS;

/**
 * Batch upserts for parsed Apple export rows plus import-run bookkeeping. Bulk upserts use
 * MySQL 9 row-alias syntax {@code INSERT ... AS new ON DUPLICATE KEY UPDATE col = new.col};
 * affected rows: 1=inserted, 2=changed, 0=unchanged.
 */
@org.springframework.stereotype.Repository
public class AppleImportRepository {
    private final DSLContext dsl;

    public AppleImportRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    public int upsertRecords(long userId, List<AppleRecordRow> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        String placeholders = "(" + "?, ".repeat(11) + "?)";
        String sql = "INSERT INTO apple_health_records (user_id, record_key, type, kind, num_value, "
                + "raw_value, unit, source_name, device, start_at, end_at, creation_at) VALUES "
                + (placeholders + ", ").repeat(rows.size() - 1) + placeholders
                + " AS new ON DUPLICATE KEY UPDATE num_value = new.num_value, raw_value = new.raw_value, "
                + "unit = new.unit, source_name = new.source_name, device = new.device, "
                + "end_at = new.end_at, creation_at = new.creation_at";
        Object[] binds = new Object[rows.size() * 12];
        int index = 0;
        for (AppleRecordRow row : rows) {
            binds[index++] = userId;
            binds[index++] = row.recordKey();
            binds[index++] = row.type();
            binds[index++] = row.kind();
            binds[index++] = row.numValue();
            binds[index++] = row.rawValue();
            binds[index++] = row.unit();
            binds[index++] = row.sourceName();
            binds[index++] = row.device();
            // These raw SQL binds must bypass the driver's timestamp conversion for activity days.
            if (AppleActivityAggregation.Metric.supports(row.type())) {
                binds[index++] = utcLiteral(row.startAt());
                binds[index++] = utcLiteral(row.endAt());
                binds[index++] = utcLiteral(row.creationAt());
            } else {
                binds[index++] = utc(row.startAt());
                binds[index++] = utc(row.endAt());
                binds[index++] = utc(row.creationAt());
            }
        }
        return dsl.execute(sql, binds);
    }

    /** Upserts one workout and resolves its stable numeric id. */
    public long upsertWorkout(long userId, AppleWorkoutRow row) {
        dsl.insertInto(APPLE_WORKOUTS)
                .set(APPLE_WORKOUTS.USER_ID, userId)
                .set(APPLE_WORKOUTS.WORKOUT_KEY, row.workoutKey())
                .set(APPLE_WORKOUTS.ACTIVITY_TYPE, row.activityType())
                .set(APPLE_WORKOUTS.DURATION_SEC, row.durationSec())
                .set(APPLE_WORKOUTS.TOTAL_DISTANCE_KM, row.totalDistanceKm())
                .set(APPLE_WORKOUTS.TOTAL_ENERGY_KCAL, row.totalEnergyKcal())
                .set(APPLE_WORKOUTS.ACTIVE_ENERGY_KCAL, row.activeEnergyKcal())
                .set(APPLE_WORKOUTS.BASAL_ENERGY_KCAL, row.basalEnergyKcal())
                .set(APPLE_WORKOUTS.AVG_HEART_RATE, row.avgHeartRate())
                .set(APPLE_WORKOUTS.AVG_METS, row.avgMets())
                .set(APPLE_WORKOUTS.SOURCE_NAME, row.sourceName())
                .set(APPLE_WORKOUTS.DEVICE, row.device())
                .set(APPLE_WORKOUTS.START_AT, utc(row.startAt()))
                .set(APPLE_WORKOUTS.END_AT, utc(row.endAt()))
                .set(APPLE_WORKOUTS.CREATION_AT, utc(row.creationAt()))
                .set(APPLE_WORKOUTS.STATISTICS_JSON, row.statisticsJson())
                .set(APPLE_WORKOUTS.EVENTS_JSON, row.eventsJson())
                .set(APPLE_WORKOUTS.METADATA_JSON, row.metadataJson())
                .set(APPLE_WORKOUTS.ROUTE_FILE, row.routeFile())
                .onDuplicateKeyUpdate()
                .set(APPLE_WORKOUTS.ACTIVITY_TYPE, row.activityType())
                .set(APPLE_WORKOUTS.DURATION_SEC, row.durationSec())
                .set(APPLE_WORKOUTS.TOTAL_DISTANCE_KM, row.totalDistanceKm())
                .set(APPLE_WORKOUTS.TOTAL_ENERGY_KCAL, row.totalEnergyKcal())
                .set(APPLE_WORKOUTS.ACTIVE_ENERGY_KCAL, row.activeEnergyKcal())
                .set(APPLE_WORKOUTS.BASAL_ENERGY_KCAL, row.basalEnergyKcal())
                .set(APPLE_WORKOUTS.AVG_HEART_RATE, row.avgHeartRate())
                .set(APPLE_WORKOUTS.AVG_METS, row.avgMets())
                .set(APPLE_WORKOUTS.SOURCE_NAME, row.sourceName())
                .set(APPLE_WORKOUTS.DEVICE, row.device())
                .set(APPLE_WORKOUTS.START_AT, utc(row.startAt()))
                .set(APPLE_WORKOUTS.END_AT, utc(row.endAt()))
                .set(APPLE_WORKOUTS.CREATION_AT, utc(row.creationAt()))
                .set(APPLE_WORKOUTS.STATISTICS_JSON, row.statisticsJson())
                .set(APPLE_WORKOUTS.EVENTS_JSON, row.eventsJson())
                .set(APPLE_WORKOUTS.METADATA_JSON, row.metadataJson())
                .set(APPLE_WORKOUTS.ROUTE_FILE, row.routeFile())
                .execute();
        Long id = dsl.select(APPLE_WORKOUTS.ID).from(APPLE_WORKOUTS)
                .where(APPLE_WORKOUTS.USER_ID.eq(userId).and(APPLE_WORKOUTS.WORKOUT_KEY.eq(row.workoutKey())))
                .fetchOne(APPLE_WORKOUTS.ID);
        if (id == null) {
            throw new IllegalStateException("Workout upsert did not produce a stable id");
        }
        return id;
    }

    /** Route points are replaced wholesale per workout so re-imports stay idempotent. */
    public void replaceRoutePoints(long userId, long workoutId, List<AppleRoutePointRow> rows) {
        dsl.transaction(configuration -> {
            var ctx = DSL.using(configuration);
            ctx.deleteFrom(APPLE_WORKOUT_ROUTE_POINTS)
                    .where(APPLE_WORKOUT_ROUTE_POINTS.WORKOUT_ID.eq(workoutId)).execute();
            if (rows.isEmpty()) {
                return;
            }
            String placeholders = "(" + "?, ".repeat(7) + "?)";
            String sql = "INSERT INTO apple_workout_route_points (user_id, workout_id, point_time, lon, lat, "
                    + "elevation_m, speed_mps, course_deg) VALUES "
                    + (placeholders + ", ").repeat(rows.size() - 1) + placeholders;
            Object[] binds = new Object[rows.size() * 8];
            int index = 0;
            for (AppleRoutePointRow row : rows) {
                binds[index++] = userId;
                binds[index++] = workoutId;
                binds[index++] = utc(row.time());
                binds[index++] = row.lon();
                binds[index++] = row.lat();
                binds[index++] = row.elevation();
                binds[index++] = row.speed();
                binds[index++] = row.course();
            }
            ctx.execute(sql, binds);
        });
    }

    public int upsertActivitySummaries(long userId, List<AppleActivitySummaryRow> rows) {
        if (rows.isEmpty()) {
            return 0;
        }
        String placeholders = "(" + "?, ".repeat(9) + "?)";
        String sql = "INSERT INTO apple_activity_summaries (user_id, summary_date, active_energy_kcal, "
                + "active_energy_goal_kcal, apple_move_time_min, apple_move_time_goal_min, apple_exercise_time_min, "
                + "apple_exercise_time_goal_min, apple_stand_hours, apple_stand_hours_goal) VALUES "
                + (placeholders + ", ").repeat(rows.size() - 1) + placeholders
                + " AS new ON DUPLICATE KEY UPDATE active_energy_kcal = new.active_energy_kcal, "
                + "active_energy_goal_kcal = new.active_energy_goal_kcal, "
                + "apple_move_time_min = new.apple_move_time_min, "
                + "apple_move_time_goal_min = new.apple_move_time_goal_min, "
                + "apple_exercise_time_min = new.apple_exercise_time_min, "
                + "apple_exercise_time_goal_min = new.apple_exercise_time_goal_min, "
                + "apple_stand_hours = new.apple_stand_hours, "
                + "apple_stand_hours_goal = new.apple_stand_hours_goal";
        Object[] binds = new Object[rows.size() * 10];
        int index = 0;
        for (AppleActivitySummaryRow row : rows) {
            binds[index++] = userId;
            binds[index++] = row.date();
            binds[index++] = row.activeEnergyKcal();
            binds[index++] = row.activeEnergyGoalKcal();
            binds[index++] = row.appleMoveTimeMin();
            binds[index++] = row.appleMoveTimeGoalMin();
            binds[index++] = row.appleExerciseTimeMin();
            binds[index++] = row.appleExerciseTimeGoalMin();
            binds[index++] = row.appleStandHours();
            binds[index++] = row.appleStandHoursGoal();
        }
        return dsl.execute(sql, binds);
    }

    public long createRun(long userId, String fileName, long fileSizeBytes, Instant startedAt) {
        Long id = dsl.transactionResult(configuration -> {
            var ctx = DSL.using(configuration);
            ctx.insertInto(APPLE_IMPORT_RUNS)
                    .set(APPLE_IMPORT_RUNS.USER_ID, userId)
                    .set(APPLE_IMPORT_RUNS.FILE_NAME, fileName)
                    .set(APPLE_IMPORT_RUNS.FILE_SIZE_BYTES, fileSizeBytes)
                    .set(APPLE_IMPORT_RUNS.STATUS, "RUNNING")
                    .set(APPLE_IMPORT_RUNS.STARTED_AT, LocalDateTime.ofInstant(startedAt, ZoneOffset.UTC))
                    .execute();
            // LAST_INSERT_ID must run on the same connection as the insert, hence the transaction.
            return ctx.resultQuery("SELECT LAST_INSERT_ID()").fetchSingle(0, Long.class);
        });
        if (id == null) {
            throw new IllegalStateException("Import run insert did not return an id");
        }
        return id;
    }

    public void updateRunHeader(long runId, Instant exportDate, String meInfoJson) {
        dsl.update(APPLE_IMPORT_RUNS)
                .set(APPLE_IMPORT_RUNS.EXPORT_DATE, utc(exportDate))
                .set(APPLE_IMPORT_RUNS.ME_INFO_JSON, meInfoJson)
                .where(APPLE_IMPORT_RUNS.ID.eq(runId))
                .execute();
    }

    public void updateRunProgress(long runId, String countsJson) {
        dsl.update(APPLE_IMPORT_RUNS)
                .set(APPLE_IMPORT_RUNS.COUNTS_JSON, countsJson)
                .where(APPLE_IMPORT_RUNS.ID.eq(runId))
                .execute();
    }

    public void finishRun(long runId, String status, String countsJson, String errorMessage) {
        dsl.update(APPLE_IMPORT_RUNS)
                .set(APPLE_IMPORT_RUNS.STATUS, status)
                .set(APPLE_IMPORT_RUNS.COUNTS_JSON, countsJson)
                .set(APPLE_IMPORT_RUNS.ERROR_MESSAGE, errorMessage == null ? null
                        : errorMessage.substring(0, Math.min(errorMessage.length(), 1000)))
                .set(APPLE_IMPORT_RUNS.FINISHED_AT, utc(Instant.now()))
                .where(APPLE_IMPORT_RUNS.ID.eq(runId))
                .execute();
    }

    /** Marks runs left RUNNING by a previous process as failed during startup. */
    public void interruptOrphanedRuns() {
        dsl.update(APPLE_IMPORT_RUNS)
                .set(APPLE_IMPORT_RUNS.STATUS, "FAILED")
                .set(APPLE_IMPORT_RUNS.ERROR_MESSAGE, "Interrupted by service restart")
                .set(APPLE_IMPORT_RUNS.FINISHED_AT, utc(Instant.now()))
                .where(APPLE_IMPORT_RUNS.STATUS.eq("RUNNING"))
                .execute();
    }

    public List<com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns> listRuns(long userId, int limit) {
        return dsl.selectFrom(APPLE_IMPORT_RUNS)
                .where(APPLE_IMPORT_RUNS.USER_ID.eq(userId))
                .orderBy(APPLE_IMPORT_RUNS.ID.desc())
                .limit(limit)
                .fetchInto(com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns.class);
    }

    public com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns findRun(long userId, long runId) {
        return dsl.selectFrom(APPLE_IMPORT_RUNS)
                .where(APPLE_IMPORT_RUNS.USER_ID.eq(userId).and(APPLE_IMPORT_RUNS.ID.eq(runId)))
                .fetchOneInto(com.healthmanagement.backend.jooq.tables.pojos.AppleImportRuns.class);
    }

    public static LocalDateTime utc(Instant time) {
        // MySQL DATETIME has no zone: consistently store UTC, independent of JVM or session zones.
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    /**
     * UTC bind value for read predicates. Connector/J rewrites {@code setTimestamp} through the
     * JVM default zone (an Asia/Shanghai JVM shifted a 16:00 UTC literal to 08:00, silently
     * truncating the last day of every range query), while string literals pass through as-is.
     * Write paths keep {@link #utc(Instant)}; jOOQ's insert binding uses setObject(LocalDateTime)
     * which is also zone-safe.
     */
    public static String utcLiteral(Instant time) {
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC)
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSSSSS"));
    }

    /**
     * Settles the per-user dataset snapshot ({@code apple_dataset_summary}): a ~600k-entry index
     * scan on weak remote hosts, so it runs once after each import instead of on every read.
     */
    public void refreshDatasetSummary(long userId) {
        var totals = dsl.resultQuery("""
                        SELECT COUNT(*) AS cnt, MIN(start_at) AS min_at, MAX(start_at) AS max_at
                        FROM apple_health_records WHERE user_id = ?
                        """, userId)
                .fetchSingle();
        Long workouts = dsl.select(DSL.count()).from(APPLE_WORKOUTS)
                .where(APPLE_WORKOUTS.USER_ID.eq(userId)).fetchSingle(0, Long.class);
        dsl.execute("""
                INSERT INTO apple_dataset_summary (user_id, record_count, earliest_at, latest_at,
                    workout_count, refreshed_at)
                VALUES (?, ?, ?, ?, ?, ?)
                AS new ON DUPLICATE KEY UPDATE record_count = new.record_count,
                    earliest_at = new.earliest_at, latest_at = new.latest_at,
                    workout_count = new.workout_count, refreshed_at = new.refreshed_at
                """,
                userId, totals.get("cnt", Long.class), totals.get("min_at", LocalDateTime.class),
                totals.get("max_at", LocalDateTime.class), workouts == null ? 0 : workouts,
                LocalDateTime.ofInstant(Instant.now(), ZoneOffset.UTC));
    }

    /** True when no snapshot exists yet or it predates the latest finished import. */
    public boolean datasetSummaryStale(long userId) {
        return dsl.resultQuery("""
                        SELECT 1 FROM apple_dataset_summary s
                        WHERE s.user_id = ?
                          AND EXISTS (SELECT 1 FROM apple_import_runs r
                                      WHERE r.user_id = s.user_id AND r.status = 'SUCCEEDED'
                                        AND (s.refreshed_at IS NULL OR r.finished_at IS NULL
                                             OR r.finished_at > s.refreshed_at))
                        """, userId).fetch().size() > 0
                || dsl.resultQuery("SELECT 1 FROM apple_dataset_summary WHERE user_id = ?", userId)
                        .fetch().isEmpty();
    }
}
