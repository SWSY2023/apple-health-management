package com.healthmanagement.backend.health;

import com.healthmanagement.backend.health.HealthDtos.DailyMeasurement;
import com.healthmanagement.backend.health.HealthDtos.ImportRequest;
import com.healthmanagement.backend.health.HealthDtos.LegacyInput;
import com.healthmanagement.backend.health.HealthDtos.WriteResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HealthServiceTest {
    private static final long USER = 1;
    private static final long OTHER_USER = 2;
    private static final AtomicLong KEY_SEQUENCE = new AtomicLong();

    private FakeRepository repository;
    private HealthService service;

    @BeforeEach
    void setUp() {
        repository = new FakeRepository();
        service = new HealthService(repository);
    }

    @Test
    void calculatesLeanMassFromWeightAndBodyFat() {
        seed(USER, weight("2026-10-21T08:00:00Z", "80"));
        seed(USER, fat("2026-10-21T08:00:20Z", "24", "Mi Home"));

        DailyMeasurement result = all().getFirst();
        assertNumber("80", result.bodyWeight());
        assertNumber("24", result.bodyFatPercentage());
        assertNumber("60.80", result.leanBodyMass());
        assertEquals(Instant.parse("2026-10-21T08:00:00Z"), result.measuredAt());
    }

    @Test
    void choosesLastDailyWeightAndNearestBodyFatFromTheSameSource() {
        seed(USER, weight("2026-10-21T07:00:00Z", "81"));
        seed(USER, weight("2026-10-21T09:00:00Z", "80"));
        seed(USER, fat("2026-10-21T07:58:00Z", "25", "Mi Home"));
        seed(USER, fat("2026-10-21T09:01:00Z", "24", "Mi Home"));
        seed(USER, fat("2026-10-21T09:00:00Z", "22", "Other app"));
        seed(USER, fat("2026-10-21T09:10:00Z", "23", "Mi Home"));
        assertEquals(1, all().size());
        assertNumber("80", all().getFirst().bodyWeight());
        assertNumber("24", all().getFirst().bodyFatPercentage());
    }

    @Test
    void doesNotBorrowBodyFatAcrossMidnightEvenWithinFiveMinutes() {
        seed(USER, weight("2026-10-21T15:59:00Z", "80"));
        seed(USER, fat("2026-10-21T16:00:00Z", "24", "Mi Home"));
        assertEquals(1, all().size());
        assertNull(all().getFirst().bodyFatPercentage());
        assertNull(all().getFirst().leanBodyMass());
    }

    @Test
    void fiveMinuteWindowIsInclusiveAndPartialRecordsRemainNull() {
        seed(USER, weight("2026-10-21T00:00:00Z", "80"));
        seed(USER, fat("2026-10-21T00:05:00Z", "24", "Mi Home"));
        seed(USER, weight("2026-10-22T00:00:00Z", "79"));
        seed(USER, fat("2026-10-22T00:05:00.000001Z", "23", "Mi Home"));
        assertNumber("24", all().getFirst().bodyFatPercentage());
        assertNull(all().get(1).bodyFatPercentage());
        assertNull(all().get(1).leanBodyMass());
    }

    @Test
    void aggregatesAndFiltersByShanghaiDateRatherThanUtcDate() {
        seed(USER, weight("2026-10-20T15:59:00Z", "80"));
        seed(USER, weight("2026-10-20T16:01:00Z", "79"));
        seed(USER, weight("2026-10-21T16:00:00Z", "78"));
        List<DailyMeasurement> result = service.bodyComposition(USER,
                LocalDate.of(2026, 10, 21), LocalDate.of(2026, 10, 21));
        assertEquals(1, result.size());
        assertEquals(LocalDate.of(2026, 10, 21), result.getFirst().date());
        assertNumber("79", result.getFirst().bodyWeight());
        assertThrows(HealthValidationException.class,
                () -> service.bodyComposition(USER, LocalDate.of(2026, 10, 22), LocalDate.of(2026, 10, 21)));
    }

    @Test
    void preservesHistoricalDaysButHealthWeightOverridesEntireOverlappingDay() {
        service.importLegacy(USER, new ImportRequest(List.of(
                legacy("2026-10-20", "81", "25"), legacy("2026-10-21", "80", "24"))));
        seed(USER, weight("2026-10-21T00:00:00Z", "79"));
        List<DailyMeasurement> result = all();
        assertEquals(2, result.size());
        assertEquals("legacy_manual", result.getFirst().source());
        assertNull(result.getFirst().measuredAt());
        assertNumber("81", result.getFirst().bodyWeight());
        assertEquals("Mi Home", result.get(1).source());
        assertNumber("79", result.get(1).bodyWeight());
        assertNull(result.get(1).bodyFatPercentage());
        assertEquals(1, repository.sampleCount(USER));
    }

    @Test
    void historicalImportIsIdempotentAndCanCorrectExistingDay() {
        ImportRequest original = new ImportRequest(List.of(legacy("2026-10-20", "81", "25")));
        assertEquals(new WriteResult(1, 1, 0, 0), service.importLegacy(USER, original));
        assertEquals(new WriteResult(1, 0, 0, 1), service.importLegacy(USER, original));
        assertEquals(new WriteResult(1, 0, 1, 0), service.importLegacy(USER,
                new ImportRequest(List.of(legacy("2026-10-20", "80", null)))));
        assertNumber("80", all().getFirst().bodyWeight());
        assertNull(all().getFirst().bodyFatPercentage());
    }

    @Test
    void validatesWholeHistoricalBatchBeforeWriting() {
        assertThrows(HealthValidationException.class, () -> service.importLegacy(USER, new ImportRequest(List.of(
                legacy("2026-10-20", "81", "25"), legacy("2026-10-21", "0", "24")))));
        assertTrue(repository.legacyFor(USER).isEmpty());
        assertFalse(repository.locked);
    }

    @Test
    void eachAccountOnlySeesItsOwnMeasurements() {
        seed(USER, weight("2026-10-21T00:00:00Z", "80"));
        seed(OTHER_USER, weight("2026-10-21T00:00:00Z", "70"));
        seed(OTHER_USER, weight("2026-10-22T00:00:00Z", "71"));
        service.importLegacy(OTHER_USER, new ImportRequest(List.of(legacy("2026-10-20", "69", "20"))));

        List<DailyMeasurement> mine = service.bodyComposition(USER, null, null);
        assertEquals(1, mine.size());
        assertNumber("80", mine.getFirst().bodyWeight());
        assertEquals(3, service.bodyComposition(OTHER_USER, null, null).size());
        assertEquals(1, repository.sampleCount(USER));
        assertEquals(2, repository.sampleCount(OTHER_USER));
    }

    private List<DailyMeasurement> all() {
        return service.bodyComposition(USER, null, null);
    }

    private void seed(long userId, HealthSample sample) {
        repository.saveSample(userId, sample);
    }

    private static HealthSample weight(String time, String value) {
        return sample(Metric.BODY_WEIGHT, new BigDecimal(value), Instant.parse(time), "Mi Home");
    }

    private static HealthSample fat(String time, String value, String source) {
        return sample(Metric.BODY_FAT_PERCENTAGE, new BigDecimal(value), Instant.parse(time), source);
    }

    private static HealthSample sample(Metric metric, BigDecimal value, Instant measuredAt, String source) {
        String key = "key-" + KEY_SEQUENCE.incrementAndGet();
        return new HealthSample(key, null, metric, value, measuredAt, source);
    }

    private static LegacyInput legacy(String date, String weight, String fat) {
        return new LegacyInput(LocalDate.parse(date), new BigDecimal(weight), fat == null ? null : new BigDecimal(fat));
    }

    private static void assertNumber(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), () -> "Expected " + expected + " but got " + actual);
    }

    private static final class FakeRepository implements HealthRepository {
        private final Map<Long, Map<String, HealthSample>> samples = new LinkedHashMap<>();
        private final Map<Long, Map<LocalDate, LegacyMeasurement>> legacy = new LinkedHashMap<>();
        private boolean locked;

        Map<LocalDate, LegacyMeasurement> legacyFor(long userId) {
            return legacy.getOrDefault(userId, Map.of());
        }

        @Override
        public void lockWrites() {
            locked = true;
        }

        @Override
        public WriteOutcome saveSample(long userId, HealthSample sample) {
            HealthSample previous = samples.computeIfAbsent(userId, ignored -> new LinkedHashMap<>())
                    .put(sample.sampleKey(), sample);
            return previous == null ? WriteOutcome.INSERTED
                    : previous.sameContent(sample) ? WriteOutcome.UNCHANGED : WriteOutcome.UPDATED;
        }

        @Override
        public WriteOutcome saveLegacyMeasurement(long userId, LegacyMeasurement measurement) {
            LegacyMeasurement previous = legacy.computeIfAbsent(userId, ignored -> new LinkedHashMap<>())
                    .put(measurement.date(), measurement);
            return previous == null ? WriteOutcome.INSERTED
                    : previous.sameContent(measurement) ? WriteOutcome.UNCHANGED : WriteOutcome.UPDATED;
        }

        @Override
        public List<HealthSample> findSamples(long userId, DateRange range) {
            return samples.getOrDefault(userId, Map.of()).values().stream()
                    .filter(sample -> range.contains(sample.measuredAt().atZone(DateRange.SHANGHAI).toLocalDate()))
                    .sorted(java.util.Comparator.comparing(HealthSample::measuredAt))
                    .toList();
        }

        @Override
        public List<LegacyMeasurement> findLegacyMeasurements(long userId, DateRange range) {
            return legacyFor(userId).values().stream().filter(measurement -> range.contains(measurement.date())).toList();
        }

        @Override
        public Instant latestMeasurementAt(long userId) {
            return samples.getOrDefault(userId, Map.of()).values().stream().map(HealthSample::measuredAt)
                    .max(Instant::compareTo).orElse(null);
        }

        @Override
        public long sampleCount(long userId) {
            return samples.getOrDefault(userId, Map.of()).size();
        }
    }
}
