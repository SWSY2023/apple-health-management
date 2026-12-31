package com.healthmanagement.backend.apple;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.healthmanagement.backend.apple.AppleModels.AppleActivitySummaryRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRecordRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRoutePointRow;
import com.healthmanagement.backend.apple.AppleModels.AppleWorkoutRow;
import com.healthmanagement.backend.health.HealthRepository;
import com.healthmanagement.backend.health.HealthSample;
import com.healthmanagement.backend.health.LegacyMeasurement;
import com.healthmanagement.backend.health.DateRange;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class AppleImportServiceTest {
    private static final long USER = 5;

    @TempDir
    Path tempDir;

    private RecordingImportRepository repository;
    private InMemoryHealthRepository healthRepository;
    private AppleImportService service;

    @BeforeEach
    void setUp() {
        repository = new RecordingImportRepository();
        healthRepository = new InMemoryHealthRepository();
        service = new AppleImportService(new AppleExportParser(), repository, healthRepository,
                JsonMapper.builder().build());
    }

    @Test
    void importsZipEndToEndMappingRoutesAndBodyComposition() throws IOException {
        Path zip = zipOf(Map.of(
                "apple_health_export/导出.xml", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <HealthData locale="zh_CN">
                         <ExportDate value="2026-01-02 09:00:00 +0800"/>
                         <Me HKCharacteristicTypeIdentifierDateOfBirth="2000-01-01"/>
                         <Record type="HKQuantityTypeIdentifierBodyMass" sourceName="Keep" unit="kg"
                            startDate="2025-12-30 08:15:00 +0800" endDate="2025-12-30 08:15:00 +0800" value="70.25"/>
                         <Record type="HKQuantityTypeIdentifierBodyFatPercentage" sourceName="Keep" unit="%"
                            startDate="2025-12-29 20:30:00 +0800" endDate="2025-12-29 20:30:00 +0800" value="0.205"/>
                         <Record type="HKQuantityTypeIdentifierHeartRate" sourceName="Watch" unit="count/min"
                            startDate="2025-12-29 18:00:00 +0800" endDate="2025-12-29 18:00:00 +0800" value="85"/>
                         <Workout workoutActivityType="HKWorkoutActivityTypeWalking" duration="10" durationUnit="min"
                            sourceName="Watch" startDate="2026-01-01 00:10:00 +0800" endDate="2026-01-01 00:20:00 +0800">
                          <WorkoutRoute sourceName="Watch" startDate="2026-01-01 00:10:00 +0800"
                            endDate="2026-01-01 00:19:00 +0800">
                           <FileReference path="/workout-routes/route.gpx"/>
                          </WorkoutRoute>
                         </Workout>
                         <ActivitySummary dateComponents="2026-01-01" activeEnergyBurned="200"
                            activeEnergyBurnedGoal="390" appleExerciseTime="20" appleExerciseTimeGoal="30"
                            appleStandHours="8" appleStandHoursGoal="12"/>
                        </HealthData>
                        """,
                "apple_health_export/workout-routes/route.gpx", """
                        <?xml version="1.0" encoding="UTF-8"?>
                        <gpx version="1.1" creator="Apple Health Export" xmlns="http://www.topografix.com/GPX/1/1">
                          <trk><trkseg>
                            <trkpt lon="0.123456" lat="-0.654321"><ele>0</ele><time>2025-12-31T16:17:01Z</time></trkpt>
                          </trkseg></trk>
                        </gpx>
                        """));

        service.runImport(9, USER, zip);

        assertEquals(3, repository.records.size());
        assertEquals("HKQuantityTypeIdentifierHeartRate", repository.records.get(2).type());
        assertEquals("HKWorkoutActivityTypeWalking", repository.workout.activityType());
        assertEquals(1, repository.points.size());
        assertEquals(LocalDate.of(2026, 1, 1), repository.summaries.getFirst().date());
        assertEquals(Instant.parse("2026-01-02T01:00:00Z"), repository.headerExportDate);
        assertEquals("SUCCEEDED", repository.finishedStatus);
        assertNull(repository.finishedError);

        // Body composition mirrors into health_samples; Keep's ratio body fat becomes percent points.
        assertEquals(2, healthRepository.samples.size());
        HealthSample fat = healthRepository.samples.get("BODY_FAT_PERCENTAGE");
        assertEquals(0, new BigDecimal("20.5").compareTo(fat.value()));
        HealthSample mass = healthRepository.samples.get("BODY_WEIGHT");
        assertEquals(0, new BigDecimal("70.25").compareTo(mass.value()));
    }

    @Test
    void missingRouteFileIsCountedAndImportStillSucceeds() throws IOException {
        Path zip = zipOf(Map.of("apple_health_export/export.xml", """
                <?xml version="1.0" encoding="UTF-8"?>
                <HealthData locale="zh_CN">
                 <Workout workoutActivityType="HKWorkoutActivityTypeRunning" duration="5" durationUnit="min"
                    sourceName="Keep" startDate="2026-01-01 19:18:00 +0800" endDate="2026-01-01 19:23:00 +0800">
                  <WorkoutRoute sourceName="Watch" startDate="2026-01-01 19:19:00 +0800"
                    endDate="2026-01-01 19:23:00 +0800">
                   <FileReference path="/workout-routes/missing.gpx"/>
                  </WorkoutRoute>
                 </Workout>
                </HealthData>
                """));

        service.runImport(1, USER, zip);

        // Missing routes are counted; no route write happens and the import still succeeds.
        assertNull(repository.points);
        assertEquals("SUCCEEDED", repository.finishedStatus);
    }

    @Test
    void zipWithoutExportXmlFailsTheRun() throws IOException {
        Path zip = zipOf(Map.of("apple_health_export/workout-routes/route.gpx", "<gpx/>"));

        Logger logger = (Logger) LoggerFactory.getLogger(AppleImportService.class);
        boolean originalAdditivity = logger.isAdditive();
        ListAppender<ILoggingEvent> capturedLogs = new ListAppender<>();
        capturedLogs.start();
        logger.addAppender(capturedLogs);
        logger.setAdditive(false);
        try {
            service.runImport(2, USER, zip);
        } finally {
            logger.setAdditive(originalAdditivity);
            logger.detachAppender(capturedLogs);
            capturedLogs.stop();
        }

        assertEquals("FAILED", repository.finishedStatus);
        assertEquals("archive does not contain an Apple Health export xml (导出.xml / export.xml)",
                repository.finishedError);
        assertNull(repository.records);
        assertEquals(List.of("Apple export import 2 failed"), capturedLogs.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .map(ILoggingEvent::getFormattedMessage)
                .toList());
    }

    private static Path zipOf(Map<String, String> entries) throws IOException {
        Path zip = Files.createTempFile("test-export", ".zip");
        try (ZipOutputStream out = new ZipOutputStream(Files.newOutputStream(zip))) {
            for (Map.Entry<String, String> entry : entries.entrySet()) {
                out.putNextEntry(new ZipEntry(entry.getKey()));
                out.write(entry.getValue().getBytes(StandardCharsets.UTF_8));
                out.closeEntry();
            }
        }
        return zip;
    }

    /** Captures every persisted row; the DSL context is never touched by these overrides. */
    private static final class RecordingImportRepository extends AppleImportRepository {
        List<AppleRecordRow> records;
        AppleWorkoutRow workout;
        List<AppleRoutePointRow> points;
        List<AppleActivitySummaryRow> summaries;
        Instant headerExportDate;
        String finishedStatus;
        String finishedError;

        RecordingImportRepository() {
            super(null);
        }

        @Override
        public int upsertRecords(long userId, List<AppleRecordRow> rows) {
            if (records == null) {
                records = new ArrayList<>(rows);
            } else {
                records.addAll(rows);
            }
            return rows.size();
        }

        @Override
        public long upsertWorkout(long userId, AppleWorkoutRow row) {
            workout = row;
            return 42;
        }

        @Override
        public void replaceRoutePoints(long userId, long workoutId, List<AppleRoutePointRow> rows) {
            points = new ArrayList<>(rows);
        }

        @Override
        public int upsertActivitySummaries(long userId, List<AppleActivitySummaryRow> rows) {
            if (summaries == null) {
                summaries = new ArrayList<>(rows);
            } else {
                summaries.addAll(rows);
            }
            return rows.size();
        }

        @Override
        public void updateRunHeader(long runId, Instant exportDate, String meInfoJson) {
            headerExportDate = exportDate;
        }

        @Override
        public void updateRunProgress(long runId, String countsJson) {}

        @Override
        public void finishRun(long runId, String status, String countsJson, String errorMessage) {
            finishedStatus = status;
            finishedError = errorMessage;
        }
    }

    private static final class InMemoryHealthRepository implements HealthRepository {
        final Map<String, HealthSample> samples = new LinkedHashMap<>();

        @Override
        public void lockWrites() {}

        @Override
        public WriteOutcome saveSample(long userId, HealthSample sample) {
            samples.put(sample.metric().name(), sample);
            return WriteOutcome.INSERTED;
        }

        @Override
        public WriteOutcome saveLegacyMeasurement(long userId, LegacyMeasurement measurement) {
            return WriteOutcome.INSERTED;
        }

        @Override
        public List<HealthSample> findSamples(long userId, DateRange range) {
            return List.copyOf(samples.values());
        }

        @Override
        public List<LegacyMeasurement> findLegacyMeasurements(long userId, DateRange range) {
            return List.of();
        }

        @Override
        public Instant latestMeasurementAt(long userId) {
            return null;
        }

        @Override
        public long sampleCount(long userId) {
            return samples.size();
        }
    }
}
