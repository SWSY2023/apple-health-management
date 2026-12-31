package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.apple.AppleQueryRepository.DailyAggregate;
import com.healthmanagement.backend.health.DateRange;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

final class AppleActivityAggregation {
    enum Metric {
        STEPS("HKQuantityTypeIdentifierStepCount", "count"),
        ACTIVE_ENERGY("HKQuantityTypeIdentifierActiveEnergyBurned", "kcal"),
        DISTANCE("HKQuantityTypeIdentifierDistanceWalkingRunning", "km"),
        EXERCISE("HKQuantityTypeIdentifierAppleExerciseTime", "min");

        private static final Set<String> TYPES = Arrays.stream(values())
                .map(metric -> metric.type).collect(Collectors.toUnmodifiableSet());
        final String type;
        final String unit;

        Metric(String type, String unit) {
            this.type = type;
            this.unit = unit;
        }

        static boolean supports(String type) {
            return TYPES.contains(type);
        }
    }

    record Sample(String type, LocalDateTime start, LocalDateTime end, BigDecimal value, int priority) {}

    private record DayMetric(LocalDate day, String type) {}

    static List<DailyAggregate> daily(List<Sample> samples) {
        var groups = new HashMap<DayMetric, List<Sample>>();
        for (Sample sample : samples) {
            LocalDate day = sample.start().toInstant(ZoneOffset.UTC).atZone(DateRange.SHANGHAI).toLocalDate();
            groups.computeIfAbsent(new DayMetric(day, sample.type()), ignored -> new ArrayList<>()).add(sample);
        }
        return groups.entrySet().stream().map(entry -> aggregate(entry.getKey(), entry.getValue())).toList();
    }

    private static DailyAggregate aggregate(DayMetric key, List<Sample> samples) {
        samples.sort(Comparator.comparingInt(Sample::priority)
                .thenComparing(Sample::start)
                .thenComparing(AppleActivityAggregation::end)
                .thenComparing(Sample::value, Comparator.reverseOrder()));
        var coverage = new TreeMap<LocalDateTime, LocalDateTime>();
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal min = null;
        BigDecimal max = null;
        long count = 0;
        for (Sample sample : samples) {
            // XML only gives the whole interval's total. A partially overlapping sample cannot
            // tell us how much occurred in its uncovered portion, so keep only disjoint samples.
            LocalDateTime start = sample.start();
            LocalDateTime end = end(sample);
            var before = coverage.floorEntry(start);
            var after = coverage.ceilingKey(start);
            if ((before != null && (before.getKey().equals(start) || before.getValue().isAfter(start)))
                    || (after != null && after.isBefore(end))) {
                continue;
            }
            coverage.put(start, end);
            BigDecimal value = sample.value();
            sum = sum.add(value);
            min = min == null ? value : min.min(value);
            max = max == null ? value : max.max(value);
            count++;
        }
        return new DailyAggregate(key.day(), key.type(), sum,
                sum.divide(BigDecimal.valueOf(count), 6, RoundingMode.HALF_UP), min, max, count);
    }

    private static LocalDateTime end(Sample sample) {
        return sample.end() == null || sample.end().isBefore(sample.start()) ? sample.start() : sample.end();
    }
}
