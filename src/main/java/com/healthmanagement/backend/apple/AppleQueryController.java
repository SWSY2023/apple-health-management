package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.apple.AppleQueryRepository.ActivitySummaryRow;
import com.healthmanagement.backend.apple.AppleQueryRepository.DailyAggregate;
import com.healthmanagement.backend.apple.AppleQueryRepository.InsightPoint;
import com.healthmanagement.backend.apple.AppleQueryRepository.RecordPoint;
import com.healthmanagement.backend.apple.AppleQueryRepository.RoutePoint;
import com.healthmanagement.backend.apple.AppleQueryRepository.SleepInterval;
import com.healthmanagement.backend.apple.AppleQueryRepository.TypeSummary;
import com.healthmanagement.backend.apple.AppleQueryRepository.WorkoutRow;
import com.healthmanagement.backend.health.DateRange;
import com.healthmanagement.backend.health.HealthController;
import com.healthmanagement.backend.health.HealthValidationException;
import com.healthmanagement.backend.security.HealthUserPrincipal;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Read APIs for imported Apple Health data; every response only covers the caller's own data. */
@RestController
public class AppleQueryController {
    private static final String HK_PREFIX = "HK";
    private static final int MAX_TYPES = 10;
    private static final int MAX_INSIGHT_DAYS = 366;
    private static final int DEFAULT_LIMIT = 1000;
    private static final int MAX_LIMIT = 10_000;

    private final AppleQueryRepository repository;
    private final ObjectMapper objectMapper;

    public AppleQueryController(AppleQueryRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    /** Dataset overview: totals and the latest successful import (settled per import). */
    @GetMapping("/api/apple/summary")
    public Map<String, Object> summary(@AuthenticationPrincipal HealthUserPrincipal actor) {
        long userId = requireActor(actor);
        var snapshot = repository.summarySnapshot(userId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("recordCount", snapshot.recordCount());
        result.put("earliestAt", snapshot.earliest());
        result.put("latestAt", snapshot.latest());
        result.put("workoutCount", snapshot.workoutCount());
        if (snapshot.lastSuccessfulRun() == null) {
            result.put("lastSuccessfulImport", null);
        } else {
            var run = snapshot.lastSuccessfulRun();
            Map<String, Object> lastRun = new LinkedHashMap<>();
            lastRun.put("id", run.getId());
            lastRun.put("finishedAt", run.getFinishedAt() == null ? null
                    : run.getFinishedAt().toInstant(java.time.ZoneOffset.UTC));
            lastRun.put("exportDate", run.getExportDate() == null ? null
                    : run.getExportDate().toInstant(java.time.ZoneOffset.UTC));
            result.put("lastSuccessfulImport", lastRun);
        }
        return result;
    }

    /** Daily aggregation per metric (Shanghai calendar day): ?types=HKQuantityTypeIdentifierStepCount,... */
    @GetMapping("/api/apple/daily")
    public List<Map<String, Object>> daily(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(name = "types") String types,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        long userId = requireActor(actor);
        List<String> typeList = parseTypes(types);
        DateRange range = new DateRange(from, to);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (DailyAggregate aggregate : repository.dailyAggregates(userId, typeList, range)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("date", aggregate.date());
            row.put("type", aggregate.type());
            row.put("sum", aggregate.sum());
            row.put("avg", scale(aggregate.avg()));
            row.put("min", aggregate.min());
            row.put("max", aggregate.max());
            row.put("samples", aggregate.samples());
            rows.add(row);
        }
        return rows;
    }

    @GetMapping("/api/apple/insights")
    public List<InsightPoint> insights(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam String group,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate from,
            @RequestParam @DateTimeFormat(pattern = "yyyy-MM-dd") LocalDate to) {
        long userId = requireActor(actor);
        AppleInsightGroup insightGroup = AppleInsightGroup.parse(group);
        DateRange range = new DateRange(from, to);
        if (ChronoUnit.DAYS.between(from, to) >= MAX_INSIGHT_DAYS) {
            throw new HealthValidationException("from and to may span at most " + MAX_INSIGHT_DAYS + " days");
        }
        return repository.insightPoints(userId, insightGroup, range);
    }

    /** Raw record series for one metric, ascending by measurement time. */
    @GetMapping("/api/apple/records")
    public Map<String, Object> records(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam String type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "1000") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        long userId = requireActor(actor);
        String metric = singleType(type);
        DateRange range = new DateRange(from, to);
        int boundedLimit = Math.clamp(limit, 1, MAX_LIMIT);
        int boundedOffset = Math.clamp(offset, 0, Integer.MAX_VALUE);
        List<Object> points = repository.records(userId, metric, range.startInclusive(),
                range.endExclusive(), boundedLimit, boundedOffset).stream()
                .map(point -> {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("type", point.type());
                    item.put("kind", point.kind());
                    item.put("value", point.value());
                    item.put("rawValue", point.rawValue());
                    item.put("unit", point.unit());
                    item.put("source", point.sourceName());
                    item.put("device", point.device());
                    item.put("startAt", point.startAt());
                    item.put("endAt", point.endAt());
                    return (Object) item;
                })
                .toList();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("limit", boundedLimit);
        response.put("offset", boundedOffset);
        response.put("points", points);
        return response;
    }

    /** Per-night sleep stage minutes; a night is the Shanghai date 12 hours before interval start. */
    @GetMapping("/api/apple/sleep")
    public List<Map<String, Object>> sleep(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        long userId = requireActor(actor);
        DateRange range = new DateRange(from, to);
        Map<LocalDate, Map<String, Object>> nights = new LinkedHashMap<>();
        for (SleepInterval interval : repository.sleepIntervals(userId, range.startInclusive(),
                range.endExclusive())) {
            Map<String, Object> night = nights.computeIfAbsent(interval.night(), ignored -> {
                Map<String, Object> created = new LinkedHashMap<>();
                created.put("date", interval.night());
                created.put("stages", new LinkedHashMap<String, Long>());
                created.put("asleepMinutes", 0L);
                created.put("totalMinutes", 0L);
                created.put("intervals", 0L);
                return created;
            });
            @SuppressWarnings("unchecked")
            Map<String, Long> stages = (Map<String, Long>) night.get("stages");
            long minutes = interval.seconds() / 60;
            stages.put(stageName(interval.stage()), stages.getOrDefault(stageName(interval.stage()), 0L)
                    + minutes);
            if (interval.stage().toLowerCase(Locale.ROOT).contains("asleep")) {
                night.put("asleepMinutes", (Long) night.get("asleepMinutes") + minutes);
            }
            night.put("totalMinutes", (Long) night.get("totalMinutes") + minutes);
            night.put("intervals", (Long) night.get("intervals") + interval.intervals());
        }
        return List.copyOf(nights.values());
    }

    @GetMapping("/api/apple/workouts")
    public Map<String, Object> workouts(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(required = false) String type,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "50") int limit,
            @RequestParam(defaultValue = "0") int offset) {
        long userId = requireActor(actor);
        DateRange range = new DateRange(from, to);
        String activityType = type == null || type.isBlank() ? null : singleType(type);
        int boundedLimit = Math.clamp(limit, 1, 200);
        int boundedOffset = Math.clamp(offset, 0, Integer.MAX_VALUE);
        List<Object> items = repository.workouts(userId, activityType,
                        range.startInclusive(), range.endExclusive(), boundedLimit, boundedOffset).stream()
                .map(workout -> {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("id", workout.id());
                    item.put("activityType", workout.activityType());
                    item.put("durationSec", workout.durationSec());
                    item.put("totalDistanceKm", workout.totalDistanceKm());
                    item.put("totalEnergyKcal", workout.totalEnergyKcal());
                    item.put("source", workout.sourceName());
                    item.put("device", workout.device());
                    item.put("startAt", workout.startAt());
                    item.put("endAt", workout.endAt());
                    item.put("routePointCount", workout.routePointCount());
                    item.put("routeFile", workout.routeFile());
                    return (Object) item;
                })
                .toList();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("limit", boundedLimit);
        response.put("offset", boundedOffset);
        response.put("items", items);
        return response;
    }

    @GetMapping("/api/apple/workouts/{id}")
    public Map<String, Object> workoutDetail(@AuthenticationPrincipal HealthUserPrincipal actor,
            @PathVariable long id) {
        long userId = requireActor(actor);
        var workout = repository.findWorkout(userId, id);
        if (workout == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workout not found.");
        }
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", workout.getId());
        item.put("activityType", workout.getActivityType());
        item.put("durationSec", workout.getDurationSec());
        item.put("totalDistanceKm", workout.getTotalDistanceKm());
        item.put("totalEnergyKcal", workout.getTotalEnergyKcal());
        item.put("source", workout.getSourceName());
        item.put("device", workout.getDevice());
        item.put("startAt", instant(workout.getStartAt()));
        item.put("endAt", instant(workout.getEndAt()));
        item.put("createdAt", instant(workout.getCreationAt()));
        item.put("statistics", parseJson(workout.getStatisticsJson()));
        item.put("events", parseJson(workout.getEventsJson()));
        item.put("metadata", parseJson(workout.getMetadataJson()));
        item.put("routeFile", workout.getRouteFile());
        return item;
    }

    @GetMapping("/api/apple/workouts/{id}/route")
    public Map<String, Object> workoutRoute(@AuthenticationPrincipal HealthUserPrincipal actor,
            @PathVariable long id) {
        long userId = requireActor(actor);
        if (repository.findWorkout(userId, id) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Workout not found.");
        }
        List<Object> points = repository.routePoints(userId, id).stream()
                .map(point -> {
                    Map<String, Object> item = new LinkedHashMap<String, Object>();
                    item.put("time", point.time());
                    item.put("lon", point.lon());
                    item.put("lat", point.lat());
                    item.put("elevation", point.elevation());
                    item.put("speed", point.speed());
                    item.put("course", point.course());
                    return (Object) item;
                })
                .toList();
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("workoutId", id);
        response.put("pointCount", points.size());
        response.put("points", points);
        return response;
    }

    @GetMapping("/api/apple/activity-summaries")
    public List<ActivitySummaryRow> activitySummaries(@AuthenticationPrincipal HealthUserPrincipal actor,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        long userId = requireActor(actor);
        new DateRange(from, to);
        return repository.activitySummaries(userId, from, to);
    }

    private List<String> parseTypes(String types) {
        String[] parts = types == null ? new String[0] : types.split(",");
        List<String> result = new ArrayList<>();
        for (String part : parts) {
            String type = part.trim();
            if (!type.isEmpty()) {
                result.add(singleType(type));
            }
        }
        if (result.isEmpty()) {
            throw new HealthValidationException("types must list at least one HK metric identifier");
        }
        if (result.size() > MAX_TYPES) {
            throw new HealthValidationException("types accepts at most " + MAX_TYPES + " metrics per query");
        }
        return result;
    }

    private static String singleType(String type) {
        String value = type.trim();
        if (!value.startsWith(HK_PREFIX) || !value.matches("[A-Za-z0-9]+") || value.length() > 150) {
            throw new HealthValidationException(
                    "type must be a HealthKit identifier such as HKQuantityTypeIdentifierHeartRate");
        }
        return value;
    }

    private static String stageName(String rawValue) {
        String prefix = "HKCategoryValueSleepAnalysis";
        String value = rawValue.startsWith(prefix) ? rawValue.substring(prefix.length()) : rawValue;
        return Character.toLowerCase(value.charAt(0)) + value.substring(1);
    }

    private static BigDecimal scale(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private Object parseJson(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readValue(json, new TypeReference<Object>() {});
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static Instant instant(java.time.LocalDateTime time) {
        return time == null ? null : time.toInstant(java.time.ZoneOffset.UTC);
    }

    private static long requireActor(HealthUserPrincipal actor) {
        return HealthController.requireActor(actor == null ? null : actor.id());
    }
}
