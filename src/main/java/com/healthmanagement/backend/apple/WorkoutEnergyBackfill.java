package com.healthmanagement.backend.apple;

import org.jooq.DSLContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Backfills the V5 workout energy columns from the persisted statistics/metadata JSON for rows
 * imported before those columns existed. Runs once per startup, is idempotent and only touches
 * rows where the parsed value is still missing.
 */
@Component
public class WorkoutEnergyBackfill implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(WorkoutEnergyBackfill.class);

    /** MySQL 9 JSON_TABLE rewrite; skips rows already carrying parsed values. */
    private static final String BACKFILL_SQL = """
            UPDATE apple_workouts w
            JOIN (
                SELECT w2.id,
                       MAX(CASE WHEN j.stat_type = 'HKQuantityTypeIdentifierActiveEnergyBurned'
                                THEN j.stat_sum END) AS active_kcal,
                       MAX(CASE WHEN j.stat_type = 'HKQuantityTypeIdentifierBasalEnergyBurned'
                                THEN j.stat_sum END) AS basal_kcal,
                       MAX(CASE WHEN j.stat_type = 'HKQuantityTypeIdentifierHeartRate'
                                THEN j.stat_avg END) AS avg_hr
                FROM apple_workouts w2,
                     JSON_TABLE(w2.statistics_json, '$[*]' COLUMNS (
                         stat_type VARCHAR(150) PATH '$.type',
                         stat_sum  VARCHAR(64)  PATH '$.sum',
                         stat_avg  VARCHAR(64)  PATH '$.average')) j
                WHERE w2.statistics_json IS NOT NULL
                  AND (w2.active_energy_kcal IS NULL OR w2.basal_energy_kcal IS NULL
                       OR w2.avg_heart_rate IS NULL)
                GROUP BY w2.id
            ) parsed ON parsed.id = w.id
            SET w.active_energy_kcal = COALESCE(w.active_energy_kcal, parsed.active_kcal),
                w.basal_energy_kcal  = COALESCE(w.basal_energy_kcal, parsed.basal_kcal),
                w.avg_heart_rate     = COALESCE(w.avg_heart_rate, parsed.avg_hr)
            """;

    private static final String METS_BACKFILL_SQL = """
            UPDATE apple_workouts
            SET avg_mets = CAST(JSON_UNQUOTE(JSON_EXTRACT(metadata_json, '$."HKAverageMETs"')) AS DECIMAL(10, 4))
            WHERE avg_mets IS NULL
              AND metadata_json IS NOT NULL
              AND JSON_EXTRACT(metadata_json, '$."HKAverageMETs"') IS NOT NULL
            """;

    private final DSLContext dsl;
    private final AppleImportRepository importRepository;

    public WorkoutEnergyBackfill(DSLContext dsl, AppleImportRepository importRepository) {
        this.dsl = dsl;
        this.importRepository = importRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            int energyRows = dsl.execute(BACKFILL_SQL);
            int metsRows = dsl.execute(METS_BACKFILL_SQL);
            if (energyRows > 0 || metsRows > 0) {
                log.info("Backfilled workout energy columns: {} energy rows, {} METs rows",
                        energyRows, metsRows);
            }
        } catch (RuntimeException exception) {
            // Analysis still works from raw JSON sources if the backfill cannot run.
            log.warn("Workout energy backfill skipped: {}", exception.getMessage());
        }
        // Settle missing dataset snapshots asynchronously: the settlement scan is heavyweight on
        // remote hosts and must not block startup or the first dashboard request.
        for (Long userId : usersWithImports()) {
            Thread.ofPlatform().name("dataset-summary-refresh-" + userId).daemon().start(() -> {
                try {
                    if (importRepository.datasetSummaryStale(userId)) {
                        importRepository.refreshDatasetSummary(userId);
                        log.info("Refreshed dataset summary for user {}", userId);
                    }
                } catch (RuntimeException exception) {
                    log.warn("Dataset summary refresh failed for user {}: {}", userId,
                            exception.getMessage());
                }
            });
        }
    }

    private List<Long> usersWithImports() {
        return dsl.resultQuery(
                        "SELECT DISTINCT user_id FROM apple_import_runs WHERE status = 'SUCCEEDED'")
                .fetch(record -> record.get("user_id", Long.class));
    }
}
