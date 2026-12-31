package com.healthmanagement.backend.persistence;

import com.healthmanagement.backend.apple.AppleImportRepository;
import com.healthmanagement.backend.apple.AppleModels.AppleActivitySummaryRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRecordRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRoutePointRow;
import com.healthmanagement.backend.apple.AppleModels.AppleWorkoutRow;
import com.healthmanagement.backend.apple.AppleQueryController;
import com.healthmanagement.backend.apple.AppleQueryRepository;
import com.healthmanagement.backend.fatloss.FatLossRepository;
import com.healthmanagement.backend.health.DateRange;
import com.healthmanagement.backend.health.HealthDtos.ImportRequest;
import com.healthmanagement.backend.health.HealthDtos.LegacyInput;
import com.healthmanagement.backend.health.HealthRepository;
import com.healthmanagement.backend.health.HealthSample;
import com.healthmanagement.backend.health.HealthService;
import com.healthmanagement.backend.health.JooqHealthRepository;
import com.healthmanagement.backend.health.Metric;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import com.healthmanagement.backend.user.UserAccount;
import com.healthmanagement.backend.user.UserRole;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.jooq.DSLContext;
import org.jooq.SQLDialect;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

import static com.healthmanagement.backend.jooq.tables.HealthSamples.HEALTH_SAMPLES;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Opt-in real MySQL tests. The explicitly named test schema is reset before each test. */
@EnabledIfEnvironmentVariable(named = "HEALTH_TEST_DB_URL", matches = ".+")
class MySqlPersistenceTest {
    private static final long USER_ID = 1;
    private AnnotationConfigApplicationContext context;
    private HealthService service;
    private HealthRepository repository;

    @BeforeEach
    void initializeIsolatedDatabase() throws Exception {
        var dataSource = MySqlTestDatabase.reset();
        context = new AnnotationConfigApplicationContext();
        context.registerBean(DataSource.class, () -> dataSource);
        context.register(PersistenceConfiguration.class);
        context.refresh();
        service = context.getBean(HealthService.class);
        repository = context.getBean(HealthRepository.class);
    }

    @AfterEach
    void closeContext() {
        if (context != null) context.close();
    }

    @Test
    void mysqlRoundTripsMicrosecondsAndUsesShanghaiQueryBoundaries() {
        saveSample("a".repeat(63) + "1", "71.25", Instant.parse("2026-10-20T16:01:00.123456Z"));
        var records = service.bodyComposition(USER_ID, LocalDate.parse("2026-10-21"), LocalDate.parse("2026-10-21"));
        assertEquals(1, records.size());
        assertEquals("2026-10-20T16:01:00.123456Z", records.getFirst().measuredAt().toString());
        assertEquals(0, service.bodyComposition(USER_ID, LocalDate.parse("2026-10-20"), LocalDate.parse("2026-10-20")).size());
        // Read the stored UTC value as text so a reverse JDBC time-zone conversion cannot mask a shifted write.
        assertEquals("2026-10-20 16:01:00.123456", context.getBean(DSLContext.class)
                .select(HEALTH_SAMPLES.MEASURED_AT.cast(String.class)).from(HEALTH_SAMPLES)
                .fetchSingle(0, String.class));
    }

    @Test
    void mysqlRepeatedSavesAndCorrectionsPreserveOneSample() {
        String key = "b".repeat(63) + "1";
        assertEquals(HealthRepository.WriteOutcome.INSERTED,
                saveSample(key, "71.25", Instant.parse("2026-10-21T00:00:00Z")));
        assertEquals(HealthRepository.WriteOutcome.UNCHANGED,
                saveSample(key, "71.25", Instant.parse("2026-10-21T00:00:00Z")));
        assertEquals(HealthRepository.WriteOutcome.UPDATED,
                saveSample(key, "71.5", Instant.parse("2026-10-21T00:00:00Z")));
        assertEquals(1, repository.sampleCount(USER_ID));
        assertEquals(0, service.bodyComposition(USER_ID, null, null).getFirst()
                .bodyWeight().compareTo(new BigDecimal("71.5")));
    }

    @Test
    void missingBodyFatRemainsNullInMysql() {
        saveSample("c".repeat(63) + "1", "71", Instant.parse("2026-10-21T00:00:00Z"));
        assertEquals(Instant.parse("2026-10-21T00:00:00Z"), repository.latestMeasurementAt(USER_ID));
        var day = service.bodyComposition(USER_ID, null, null).getFirst();
        assertNull(day.bodyFatPercentage());
        assertNull(day.leanBodyMass());
    }

    @Test
    void legacyImportsRemainIdempotentAndSupportNullableCorrectionsAndDateBounds() {
        LocalDate date = LocalDate.parse("2026-10-20");
        var initial = new ImportRequest(List.of(new LegacyInput(date, new BigDecimal("72"), new BigDecimal("20"))));
        assertEquals(1, service.importLegacy(USER_ID, initial).inserted());
        assertEquals(1, service.importLegacy(USER_ID, initial).unchanged());
        assertEquals(1, service.importLegacy(USER_ID, new ImportRequest(List.of(
                new LegacyInput(date, new BigDecimal("71.5"), null)))).updated());
        var measurements = service.bodyComposition(USER_ID, date, date);
        assertEquals(1, measurements.size());
        assertEquals(0, measurements.getFirst().bodyWeight().compareTo(new BigDecimal("71.5")));
        assertNull(measurements.getFirst().bodyFatPercentage());
        assertEquals(0, service.bodyComposition(USER_ID, date.plusDays(1), null).size());
        assertEquals(0, service.bodyComposition(USER_ID, null, date.minusDays(1)).size());
    }

    @Test
    void jooqWritesRollBackWithTheSpringTransaction() {
        var transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        Instant time = Instant.parse("2026-10-21T00:00:00.123456Z");
        assertThrows(IllegalStateException.class, () -> transactions.executeWithoutResult(status -> {
            repository.lockWrites();
            repository.saveSample(USER_ID, new HealthSample("d".repeat(64), "rollback-id", Metric.BODY_WEIGHT,
                    new BigDecimal("71"), time, "test-scale"));
            assertEquals(1, repository.sampleCount(USER_ID));
            throw new IllegalStateException("Abort ingestion after its database writes");
        }));
        assertEquals(0, repository.sampleCount(USER_ID));
    }

    @Test
    void concurrentSavesSerializeStableKeyChecks() throws Exception {
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        var transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        String key = "e".repeat(63) + "1";
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return transactions.execute(status -> {
                    repository.lockWrites();
                    return repository.saveSample(USER_ID, sample(key, "71.25"));
                });
            });
            var second = executor.submit(() -> {
                ready.countDown();
                assertTrue(start.await(10, TimeUnit.SECONDS));
                return transactions.execute(status -> {
                    repository.lockWrites();
                    return repository.saveSample(USER_ID, sample(key, "71.25"));
                });
            });
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            var firstOutcome = first.get(30, TimeUnit.SECONDS);
            var secondOutcome = second.get(30, TimeUnit.SECONDS);
            assertTrue(firstOutcome == HealthRepository.WriteOutcome.INSERTED
                    || secondOutcome == HealthRepository.WriteOutcome.INSERTED);
            assertTrue(firstOutcome == HealthRepository.WriteOutcome.UNCHANGED
                    || secondOutcome == HealthRepository.WriteOutcome.UNCHANGED);
            assertEquals(1, repository.sampleCount(USER_ID));
        }
    }

    private HealthRepository.WriteOutcome saveSample(String key, String weight, Instant time) {
        var transactions = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));
        return transactions.execute(status -> repository.saveSample(USER_ID, sample(key, weight, time)));
    }

    @Test
    void appleUpsertsAreIdempotentAndAggregationsUseShanghaiDays() {
        var apple = new AppleImportRepository(context.getBean(DSLContext.class));
        var queries = new AppleQueryRepository(context.getBean(DSLContext.class));
        Instant day = Instant.parse("2026-01-01T03:00:00Z"); // 11:00 Shanghai
        var record = recordRow("HKQuantityTypeIdentifierStepCount", "10", day);
        var night = Instant.parse("2026-01-01T17:00:00Z"); // 01:00 Shanghai next calendar day
        var sleep = recordRow("HKCategoryTypeIdentifierSleepAnalysis", null, night);

        assertEquals(2, apple.upsertRecords(USER_ID, List.of(record, sleep)));
        // Re-running the same batch is a no-op (affected rows 0 for unchanged duplicates).
        assertEquals(0, apple.upsertRecords(USER_ID, List.of(record, sleep)));
        assertEquals(2, queries.recordTotals(USER_ID).recordCount());

        var daily = queries.dailyAggregates(USER_ID,
                List.of("HKQuantityTypeIdentifierStepCount"), new DateRange(null, null));
        assertEquals(1, daily.size());
        assertEquals(LocalDate.of(2026, 1, 1), daily.getFirst().date());
        assertEquals(0, new BigDecimal("10").compareTo(daily.getFirst().sum()));

        var sleepRows = queries.sleepIntervals(USER_ID, null, null);
        assertEquals(1, sleepRows.size());
        assertEquals(LocalDate.of(2026, 1, 1), sleepRows.getFirst().night());

        var workout = new AppleWorkoutRow("key-1", "HKWorkoutActivityTypeWalking",
                new BigDecimal("600"), new BigDecimal("1.5"), new BigDecimal("80"),
                new BigDecimal("60"), new BigDecimal("10"), new BigDecimal("120"),
                new BigDecimal("4.5"), "Watch", null,
                day, day.plusSeconds(600), null, "[]", "[]", "{}", null);
        assertEquals(1, apple.upsertWorkout(USER_ID, workout));
        assertEquals(1, apple.upsertWorkout(USER_ID, workout));
        var workouts = queries.workouts(USER_ID, null, null, null, 10, 0);
        assertEquals(1, workouts.size());
        long workoutId = workouts.getFirst().id();
        assertEquals(0, new BigDecimal("600").compareTo(workouts.getFirst().durationSec()));

        apple.replaceRoutePoints(USER_ID, workoutId, List.of(new AppleRoutePointRow(day,
                new BigDecimal("121.5"), new BigDecimal("38.8"), null, null, null)));
        apple.replaceRoutePoints(USER_ID, workoutId, List.of(new AppleRoutePointRow(day,
                new BigDecimal("121.6"), new BigDecimal("38.9"), null, null, null)));
        assertEquals(1, queries.routePoints(USER_ID, workoutId).size());

        assertEquals(1, apple.upsertActivitySummaries(USER_ID, List.of(summaryRow(LocalDate.of(2026, 1, 1)))));
        assertEquals(0, apple.upsertActivitySummaries(USER_ID, List.of(summaryRow(LocalDate.of(2026, 1, 1)))));
        assertEquals(1, queries.activitySummaries(USER_ID, null, null).size());
    }

    @Test
    void appleInsightsUseAcceptedUnitsAndOnlyTheCallersSamplesWithinTheShanghaiDay() {
        var dsl = context.getBean(DSLContext.class);
        var apple = new AppleImportRepository(dsl);
        var controller = new AppleQueryController(new AppleQueryRepository(dsl), JsonMapper.builder().build());
        var createdAt = LocalDateTime.of(2026, 1, 1, 0, 0);
        var actor = new HealthUserPrincipal(new UserAccount(USER_ID, "reader", "hash", UserRole.VIEWER, true, 0,
                createdAt, createdAt));
        LocalDate day = LocalDate.of(2026, 1, 2);
        Instant start = Instant.parse("2026-01-01T16:00:00Z");
        String walking = "HKQuantityTypeIdentifierWalkingAsymmetryPercentage";
        String hearing = "HKQuantityTypeIdentifierEnvironmentalAudioExposure";
        apple.upsertRecords(USER_ID, List.of(
                insightRecord(walking, "0.8", "%", start.minusSeconds(1)),
                insightRecord(walking, "0", "%", start),
                insightRecord(walking, "0.2", "%", start.plusSeconds(60)),
                insightRecord(walking, "0.9", "%", start.plusSeconds(86_400)),
                insightRecord(walking, "75", "count", start),
                insightRecord(hearing, "72", "dBASPL", start),
                insightRecord(hearing, "84", "dBASPL", start.plusSeconds(60)),
                insightRecord(hearing, "100", "count", start)));
        apple.upsertRecords(USER_ID + 1, List.of(
                insightRecord(walking, "0.7", "%", start),
                insightRecord(hearing, "90", "dBASPL", start)));

        var mobility = controller.insights(actor, "mobility", day, day);
        assertEquals(1, mobility.size());
        assertEquals(walking, mobility.getFirst().type());
        assertEquals(day, mobility.getFirst().date());
        assertEquals(0, new BigDecimal("10").compareTo(mobility.getFirst().value()));
        assertEquals(2, mobility.getFirst().samples());

        var exposure = controller.insights(actor, "hearing", day, day);
        assertEquals(1, exposure.size());
        assertEquals(hearing, exposure.getFirst().type());
        assertEquals(0, new BigDecimal("84").compareTo(exposure.getFirst().value()));
        assertEquals(2, exposure.getFirst().samples());
        assertTrue(controller.insights(actor, "running", day, day).isEmpty());
    }

    @Test
    void dailyEnergyAvoidsSummingOverlappingSources() {
        var apple = new AppleImportRepository(context.getBean(DSLContext.class));
        var fatLoss = new FatLossRepository(context.getBean(DSLContext.class));
        LocalDate summaryDay = LocalDate.of(2026, 2, 1);
        Instant morning = Instant.parse("2026-02-01T01:00:00Z");
        var watchActive = energyRecord("watch-active", "HKQuantityTypeIdentifierActiveEnergyBurned",
                "Apple Watch", "500", morning);
        var watchBasal = energyRecord("watch-basal", "HKQuantityTypeIdentifierBasalEnergyBurned",
                "Apple Watch", "1600", morning);
        var phoneActive = energyRecord("phone-active", "HKQuantityTypeIdentifierActiveEnergyBurned",
                "iPhone", "300", morning);
        var phoneBasal = energyRecord("phone-basal", "HKQuantityTypeIdentifierBasalEnergyBurned",
                "iPhone", "1400", morning);
        apple.upsertRecords(USER_ID, List.of(watchActive, watchBasal, phoneActive, phoneBasal));
        apple.upsertActivitySummaries(USER_ID, List.of(new AppleActivitySummaryRow(summaryDay,
                new BigDecimal("450"), new BigDecimal("500"), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));

        var rows = fatLoss.dailyEnergy(USER_ID, summaryDay, summaryDay);
        assertEquals(1, rows.size());
        assertEquals(0, new BigDecimal("1600").compareTo(rows.getFirst().basalKcal()));
        assertEquals(0, new BigDecimal("450").compareTo(rows.getFirst().activeKcal()));

        LocalDate fallbackDay = summaryDay.plusDays(1);
        Instant nextMorning = morning.plusSeconds(86_400);
        apple.upsertRecords(USER_ID, List.of(
                energyRecord("watch-active-2", "HKQuantityTypeIdentifierActiveEnergyBurned",
                        "Apple Watch", "550", nextMorning),
                energyRecord("phone-active-2", "HKQuantityTypeIdentifierActiveEnergyBurned",
                        "iPhone", "350", nextMorning)));
        var fallbackRows = fatLoss.dailyEnergy(USER_ID, fallbackDay, fallbackDay);
        assertEquals(1, fallbackRows.size());
        assertEquals(0, new BigDecimal("550").compareTo(fallbackRows.getFirst().activeKcal()));
    }

    @Test
    void dailyActivityDeduplicatesLegacyRowsAndPrefersRingSummaryToEnergySamples() {
        var dsl = context.getBean(DSLContext.class);
        var apple = new AppleImportRepository(dsl);
        var queries = new AppleQueryRepository(dsl);
        var day = LocalDate.of(2026, 12, 2);
        var start = Instant.parse("2026-12-01T16:00:00Z");
        String steps = "HKQuantityTypeIdentifierStepCount";
        String energy = "HKQuantityTypeIdentifierActiveEnergyBurned";
        String exercise = "HKQuantityTypeIdentifierAppleExerciseTime";
        var watch = new AppleRecordRow("old-address-1", steps, "quantity", BigDecimal.TEN, "10",
                "count", "Wearable", "<<HKDevice: 0x1234>, model:Watch>", start, start.plusSeconds(60), start);
        var watchDuplicate = new AppleRecordRow("old-address-2", steps, "quantity", BigDecimal.TEN, "10",
                "count", "Wearable", "<<HKDevice: 0x5678>, model:Watch>", start, start.plusSeconds(60), start);
        var overlappingPhone = new AppleRecordRow("phone-overlap", steps, "quantity", new BigDecimal("25"), "25",
                "count", "iPhone", null, start, start.plusSeconds(120), start);
        var disjointPhone = new AppleRecordRow("phone-disjoint", steps, "quantity", new BigDecimal("5"), "5",
                "count", "iPhone", null, start.plusSeconds(60), start.plusSeconds(120), start);
        apple.upsertRecords(USER_ID, List.of(watch, watchDuplicate, overlappingPhone, disjointPhone,
                energyRecord("energy-with-summary", energy, "Watch", "900", start),
                energyRecord("energy-no-summary", energy, "Watch", "60", start.plusSeconds(86_400))));
        apple.upsertActivitySummaries(USER_ID, List.of(new AppleActivitySummaryRow(day, BigDecimal.ZERO,
                null, null, null, new BigDecimal("20"), null, null, null)));

        var rows = queries.dailyAggregates(USER_ID, List.of(steps, energy, exercise), new DateRange(day, day.plusDays(1)));
        assertEquals(4, rows.size());
        var stepRow = rows.stream().filter(row -> row.type().equals(steps)).findFirst().orElseThrow();
        assertEquals(0, new BigDecimal("15").compareTo(stepRow.sum()));
        assertEquals(2L, stepRow.samples());
        assertEquals(0, BigDecimal.ZERO.compareTo(rows.get(0).sum()));
        assertEquals(0, new BigDecimal("20").compareTo(rows.get(1).sum()));
        assertEquals(0, new BigDecimal("60").compareTo(rows.getLast().sum()));
    }

    private static AppleRecordRow energyRecord(String key, String type, String source,
            String value, Instant time) {
        return new AppleRecordRow(key, type, "quantity", new BigDecimal(value), value,
                "kcal", source, null, time, time.plusSeconds(60), time);
    }

    private static AppleRecordRow insightRecord(String type, String value, String unit, Instant time) {
        return new AppleRecordRow(type.substring("HKQuantityTypeIdentifier".length()) + "-" + value, type,
                "quantity", new BigDecimal(value), value, unit, "Watch", null, time, time.plusSeconds(60), time);
    }

    private static AppleRecordRow recordRow(String type, String value, Instant start) {
        return new AppleRecordRow("key-" + type + "-" + value, type,
                type.startsWith("HKQuantity") ? "quantity" : "category",
                value == null ? null : new BigDecimal(value),
                value == null ? "HKCategoryValueSleepAnalysisAsleepCore" : value,
                value == null ? null : "count", "Watch", null, start, start.plusSeconds(1800), start);
    }

    private static AppleActivitySummaryRow summaryRow(LocalDate date) {
        return new AppleActivitySummaryRow(date, new BigDecimal("200"), new BigDecimal("390"),
                new BigDecimal("12"), new BigDecimal("30"), new BigDecimal("20"), new BigDecimal("30"),
                new BigDecimal("8"), new BigDecimal("12"));
    }

    private static HealthSample sample(String key, String weight) {
        return sample(key, weight, Instant.parse("2026-10-21T00:00:00Z"));
    }

    private static HealthSample sample(String key, String weight, Instant time) {
        return new HealthSample(key, null, Metric.BODY_WEIGHT, new BigDecimal(weight), time, "test-scale");
    }

    @Configuration
    @EnableTransactionManagement
    static class PersistenceConfiguration {
        @Bean
        DSLContext dslContext(DataSource source) {
            return DSL.using(new TransactionAwareDataSourceProxy(source), SQLDialect.MYSQL);
        }
        @Bean
        HealthRepository repository(DSLContext dsl) { return new JooqHealthRepository(dsl); }
        @Bean
        HealthService healthService(HealthRepository repository) { return new HealthService(repository); }
        @Bean
        PlatformTransactionManager transactionManager(DataSource source) {
            return new DataSourceTransactionManager(source);
        }
    }
}
