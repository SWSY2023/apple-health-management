package com.healthmanagement.backend.apple;

import tools.jackson.databind.ObjectMapper;
import com.healthmanagement.backend.apple.AppleModels.AppleActivitySummaryRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRecordRow;
import com.healthmanagement.backend.apple.AppleModels.AppleRoutePointRow;
import com.healthmanagement.backend.apple.AppleModels.AppleWorkoutRow;
import com.healthmanagement.backend.health.HealthRepository;
import com.healthmanagement.backend.health.HealthSample;
import com.healthmanagement.backend.health.HealthService;
import com.healthmanagement.backend.health.HealthValidationException;
import com.healthmanagement.backend.health.Metric;
import com.healthmanagement.backend.health.SampleKeys;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Accepts an Apple Health export archive, streams every element into MySQL and mirrors
 * body composition into {@code health_samples} so existing dashboards keep working.
 * Imports run on a single background thread and are re-runnable (all writes are upserts).
 */
@Service
public class AppleImportService {
    private static final Logger log = LoggerFactory.getLogger(AppleImportService.class);
    private static final int RECORD_BATCH = 1000;
    private static final int SUMMARY_BATCH = 500;
    private static final int PROGRESS_EVERY_RECORDS = 50_000;

    private final AppleExportParser parser;
    private final AppleImportRepository repository;
    private final HealthRepository healthRepository;
    private final ObjectMapper objectMapper;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "apple-health-import");
        thread.setDaemon(true);
        return thread;
    });

    @Autowired
    public AppleImportService(AppleExportParser parser, AppleImportRepository repository,
            HealthRepository healthRepository, ObjectMapper objectMapper) {
        this.parser = parser;
        this.repository = repository;
        this.healthRepository = healthRepository;
        this.objectMapper = objectMapper;
    }

    @PostConstruct
    void interruptOrphanedRuns() {
        try {
            repository.interruptOrphanedRuns();
        } catch (RuntimeException exception) {
            log.warn("Could not mark orphaned import runs as failed: {}", exception.getMessage());
        }
    }

    /**
     * Stores the uploaded archive and starts the asynchronous import; the returned run id
     * is used to poll progress.
     */
    public long startImport(long userId, String fileName, long fileSizeBytes, InputStream content) {
        if (fileName == null || !fileName.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            throw new HealthValidationException("file must be an Apple Health export .zip archive");
        }
        Path zip;
        try {
            zip = Files.createTempFile("apple-health-export-", ".zip");
            try (InputStream in = new BufferedInputStream(content); var out = Files.newOutputStream(zip)) {
                in.transferTo(out);
            }
        } catch (IOException exception) {
            throw new HealthValidationException("uploaded archive could not be stored: " + exception.getMessage());
        }
        long runId = repository.createRun(userId, fileName, fileSizeBytes, Instant.now());
        executor.execute(() -> runImport(runId, userId, zip));
        return runId;
    }

    void runImport(long runId, long userId, Path zip) {
        Path extractDir = null;
        Counts counts = new Counts();
        try {
            extractDir = Files.createTempDirectory("apple-health-extract-");
            Path exportXml = unzip(zip, extractDir);
            // FileReference paths in workouts are relative to the export root (导出.xml's directory).
            ImportListener listener = new ImportListener(userId, runId, counts, exportXml.getParent());
            parser.parseExportXml(exportXml, listener);
            listener.finish();
            if (listener.exportDate != null || listener.meAttributes != null) {
                repository.updateRunHeader(runId, listener.exportDate,
                        listener.meAttributes == null ? null : writeJson(listener.meAttributes));
            }
            repository.finishRun(runId, "SUCCEEDED", counts.json(objectMapper), null);
            // Settle the dashboard dataset snapshot now that this import is final; it is a
            // heavyweight scan that must not run per read on weak remote hosts.
            try {
                repository.refreshDatasetSummary(userId);
            } catch (RuntimeException suppressed) {
                log.warn("Dataset summary refresh failed after import {}: {}", runId,
                        suppressed.getMessage());
            }
            log.info("Apple export import {} succeeded: {}", runId, counts.json(objectMapper));
        } catch (Exception exception) {
            log.error("Apple export import {} failed", runId, exception);
            try {
                repository.finishRun(runId, "FAILED", counts.json(objectMapper), exception.getMessage());
            } catch (RuntimeException suppressed) {
                log.error("Could not persist failure status for import {}", runId, suppressed);
            }
        } finally {
            deleteRecursively(zip);
            if (extractDir != null) {
                deleteRecursively(extractDir);
            }
        }
    }

    /** Extracts the archive and returns the export XML (导出.xml / export.xml). */
    private Path unzip(Path zip, Path targetDir) throws IOException {
        Path exportXml = null;
        try (ZipInputStream zipStream = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zip)),
                StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zipStream.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = entry.getName();
                if (name.startsWith("__MACOSX") || name.endsWith(".DS_Store") || name.endsWith("export_cda.xml")) {
                    continue;
                }
                Path target = safeResolve(targetDir, name);
                if (name.endsWith(".gpx") || isExportXml(name)) {
                    Files.createDirectories(target.getParent());
                    try (var out = Files.newOutputStream(target)) {
                        zipStream.transferTo(out);
                    }
                    if (isExportXml(name) && (exportXml == null
                            || name.toLowerCase(Locale.ROOT).endsWith("导出.xml"))) {
                        exportXml = target;
                    }
                }
            }
        }
        if (exportXml == null) {
            throw new IOException("archive does not contain an Apple Health export xml (导出.xml / export.xml)");
        }
        return exportXml;
    }

    private static boolean isExportXml(String entryName) {
        String name = entryName.toLowerCase(Locale.ROOT);
        return (name.endsWith("导出.xml") || name.endsWith("export.xml"))
                && name.contains("apple_health_export");
    }

    private static Path safeResolve(Path base, String entryName) throws IOException {
        Path resolved = base.resolve(entryName).normalize();
        if (!resolved.startsWith(base)) {
            throw new IOException("archive entry escapes the extraction directory: " + entryName);
        }
        return resolved;
    }

    private final class ImportListener implements AppleModels.Listener {
        private final long userId;
        private final long runId;
        private final Counts counts;
        private final Path routeBase;
        private final List<AppleRecordRow> recordBatch = new ArrayList<>(RECORD_BATCH);
        private final List<AppleActivitySummaryRow> summaryBatch = new ArrayList<>(SUMMARY_BATCH);
        private Instant exportDate;
        private Map<String, String> meAttributes;

        ImportListener(long userId, long runId, Counts counts, Path routeBase) {
            this.userId = userId;
            this.runId = runId;
            this.counts = counts;
            this.routeBase = routeBase;
        }

        @Override
        public void onExportDate(Instant exportDate) {
            this.exportDate = exportDate;
        }

        @Override
        public void onMe(Map<String, String> attributes) {
            meAttributes = attributes;
        }

        @Override
        public void onRecord(AppleRecordRow record) {
            counts.recordsParsed++;
            recordBatch.add(record);
            if (recordBatch.size() >= RECORD_BATCH) {
                flushRecords();
            }
            mirrorBodyComposition(record);
            if (counts.recordsParsed % PROGRESS_EVERY_RECORDS == 0) {
                repository.updateRunProgress(runId, counts.json(objectMapper));
            }
        }

        @Override
        public void onWorkout(AppleWorkoutRow workout) {
            flushRecords();
            counts.workoutsParsed++;
            long workoutId = repository.upsertWorkout(userId, workout);
            if (workout.routeFile() != null) {
                importRoute(workoutId, workout.routeFile());
            }
        }

        @Override
        public void onActivitySummary(AppleActivitySummaryRow summary) {
            counts.summariesParsed++;
            summaryBatch.add(summary);
            if (summaryBatch.size() >= SUMMARY_BATCH) {
                flushSummaries();
            }
        }

        void finish() {
            flushRecords();
            flushSummaries();
        }

        private void flushRecords() {
            if (recordBatch.isEmpty()) {
                return;
            }
            counts.recordsAffected += repository.upsertRecords(userId, List.copyOf(recordBatch));
            recordBatch.clear();
        }

        private void flushSummaries() {
            if (summaryBatch.isEmpty()) {
                return;
            }
            counts.summariesAffected += repository.upsertActivitySummaries(userId, List.copyOf(summaryBatch));
            summaryBatch.clear();
        }

        private void importRoute(long workoutId, String routeFile) {
            // FileReference paths are absolute inside apple_health_export/, e.g. /workout-routes/route_x.gpx.
            Path gpx;
            try {
                gpx = safeResolve(routeBase, routeFile.startsWith("/")
                        ? routeFile.substring(1) : routeFile);
            } catch (IOException exception) {
                counts.routeFilesMissing++;
                return;
            }
            if (!Files.exists(gpx)) {
                counts.routeFilesMissing++;
                return;
            }
            List<AppleRoutePointRow> points = new ArrayList<>(2048);
            try {
                parser.parseRoute(gpx, points::add);
            } catch (IOException exception) {
                // One broken route must not fail a 900k-record import.
                log.warn("Skipping unreadable route {}: {}", routeFile, exception.getMessage());
                counts.routeFilesFailed++;
                return;
            }
            repository.replaceRoutePoints(userId, workoutId, points);
            counts.routeFiles++;
            counts.routePoints += points.size();
        }

        private void mirrorBodyComposition(AppleRecordRow record) {
            Metric metric;
            switch (record.type()) {
                case "HKQuantityTypeIdentifierBodyMass" -> metric = Metric.BODY_WEIGHT;
                case "HKQuantityTypeIdentifierBodyFatPercentage" -> metric = Metric.BODY_FAT_PERCENTAGE;
                default -> {
                    return;
                }
            }
            try {
                Instant measuredAt = record.startAt().truncatedTo(ChronoUnit.MICROS);
                HealthSample sample = new HealthSample(
                        SampleKeys.forSample(record.sourceName(), metric.apiValue(), null, measuredAt),
                        null, metric, bodyCompositionValue(metric, record), measuredAt, record.sourceName());
                switch (healthRepository.saveSample(userId, sample)) {
                    case INSERTED -> counts.bodySamplesInserted++;
                    case UPDATED -> counts.bodySamplesUpdated++;
                    case UNCHANGED -> counts.bodySamplesUnchanged++;
                }
            } catch (HealthValidationException exception) {
                counts.bodySamplesSkipped++;
            }
        }

        private BigDecimal bodyCompositionValue(Metric metric, AppleRecordRow record) {
            if (metric == Metric.BODY_WEIGHT) {
                return HealthService.normalizeValue(metric, record.numValue(),
                        record.unit() == null ? "kg" : record.unit());
            }
            BigDecimal raw = record.numValue();
            // Keep exports body fat as a 0-1 ratio even when the unit says "%"; humans are never below 1%.
            if (raw != null && raw.compareTo(BigDecimal.ONE) <= 0) {
                raw = raw.multiply(BigDecimal.valueOf(100));
            }
            return HealthService.normalizeValue(metric, raw, "%");
        }
    }

    private static final class Counts {
        long recordsParsed;
        long recordsAffected;
        long workoutsParsed;
        long routeFiles;
        long routePoints;
        long routeFilesMissing;
        long routeFilesFailed;
        long summariesParsed;
        long summariesAffected;
        long bodySamplesInserted;
        long bodySamplesUpdated;
        long bodySamplesUnchanged;
        long bodySamplesSkipped;

        String json(ObjectMapper mapper) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("recordsParsed", recordsParsed);
            map.put("recordsAffected", recordsAffected);
            map.put("workoutsParsed", workoutsParsed);
            map.put("routeFiles", routeFiles);
            map.put("routePoints", routePoints);
            map.put("routeFilesMissing", routeFilesMissing);
            map.put("routeFilesFailed", routeFilesFailed);
            map.put("summariesParsed", summariesParsed);
            map.put("summariesAffected", summariesAffected);
            map.put("bodySamplesInserted", bodySamplesInserted);
            map.put("bodySamplesUpdated", bodySamplesUpdated);
            map.put("bodySamplesUnchanged", bodySamplesUnchanged);
            map.put("bodySamplesSkipped", bodySamplesSkipped);
            return mapper.writeValueAsString(map);
        }
    }

    private String writeJson(Map<String, String> attributes) {
        return objectMapper.writeValueAsString(attributes);
    }

    private static void deleteRecursively(Path path) {
        try (var stream = Files.walk(path)) {
            stream.sorted(Comparator.reverseOrder()).forEach(file -> {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException ignored) {
                    // Temp cleanup is best-effort.
                }
            });
        } catch (IOException ignored) {
            // Temp cleanup is best-effort.
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(30, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException exception) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
