package com.healthmanagement.backend.health;

import com.healthmanagement.backend.health.HealthDtos.DailyMeasurement;
import com.healthmanagement.backend.health.HealthDtos.ImportRequest;
import com.healthmanagement.backend.health.HealthDtos.LegacyInput;
import com.healthmanagement.backend.health.HealthDtos.WriteResult;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Service
public class HealthService {
    private static final BigDecimal ONE_HUNDRED = new BigDecimal("100");
    private static final BigDecimal MAX_WEIGHT = new BigDecimal("1000");
    private static final BigDecimal POUNDS_TO_KILOGRAMS = new BigDecimal("0.45359237");
    private static final Duration PAIRING_WINDOW = Duration.ofMinutes(5);
    private static final Comparator<HealthSample> SAMPLE_ORDER = Comparator
            .comparing(HealthSample::measuredAt).thenComparing(HealthSample::sampleKey);

    private final HealthRepository repository;

    @Autowired
    public HealthService(HealthRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public WriteResult importLegacy(long userId, ImportRequest request) {
        if (request == null || request.measurements() == null || request.measurements().isEmpty()
                || request.measurements().size() > 10000) {
            throw new HealthValidationException("measurements must contain between 1 and 10000 items");
        }
        List<LegacyMeasurement> measurements = new ArrayList<>(request.measurements().size());
        for (int index = 0; index < request.measurements().size(); index++) {
            LegacyInput input = request.measurements().get(index);
            try {
                if (input == null || input.date() == null) {
                    throw new HealthValidationException("date is required");
                }
                new DateRange(input.date(), input.date());
                BigDecimal weight = normalizeValue(Metric.BODY_WEIGHT, input.bodyWeight(), "kg");
                BigDecimal bodyFat = input.bodyFatPercentage() == null ? null
                        : normalizeValue(Metric.BODY_FAT_PERCENTAGE, input.bodyFatPercentage(), "%");
                measurements.add(new LegacyMeasurement(input.date(), weight, bodyFat));
            } catch (HealthValidationException exception) {
                throw new HealthValidationException("measurements[" + index + "]: " + exception.getMessage());
            }
        }
        repository.lockWrites();
        int[] counts = new int[HealthRepository.WriteOutcome.values().length];
        for (LegacyMeasurement measurement : measurements) {
            counts[repository.saveLegacyMeasurement(userId, measurement).ordinal()]++;
        }
        return new WriteResult(measurements.size(), counts[0], counts[1], counts[2]);
    }

    @Transactional(readOnly = true)
    public List<DailyMeasurement> bodyComposition(long userId, LocalDate from, LocalDate to) {
        return dailyMeasurements(userId, new DateRange(from, to));
    }

    private List<DailyMeasurement> dailyMeasurements(long userId, DateRange range) {
        List<HealthSample> samples = repository.findSamples(userId, range);
        Map<LocalDate, DailyMeasurement> merged = new TreeMap<>();
        for (LegacyMeasurement legacy : repository.findLegacyMeasurements(userId, range)) {
            merged.put(legacy.date(), daily(legacy.date(), legacy.bodyWeight(), legacy.bodyFatPercentage(),
                    "legacy_manual", null));
        }

        Map<LocalDate, HealthSample> lastWeightByDay = new HashMap<>();
        Map<LocalDate, List<HealthSample>> bodyFatByDay = new HashMap<>();
        for (HealthSample sample : samples) {
            LocalDate day = sample.measuredAt().atZone(DateRange.SHANGHAI).toLocalDate();
            if (!range.contains(day)) {
                continue;
            }
            if (sample.metric() == Metric.BODY_WEIGHT) {
                lastWeightByDay.merge(day, sample,
                        (first, second) -> SAMPLE_ORDER.compare(first, second) >= 0 ? first : second);
            } else {
                bodyFatByDay.computeIfAbsent(day, ignored -> new ArrayList<>()).add(sample);
            }
        }
        for (Map.Entry<LocalDate, HealthSample> entry : lastWeightByDay.entrySet()) {
            LocalDate day = entry.getKey();
            HealthSample weight = entry.getValue();
            BigDecimal bodyFat = bodyFatByDay.getOrDefault(day, List.of()).stream()
                    .filter(sample -> sample.source().equals(weight.source()))
                    .filter(sample -> distance(weight, sample).compareTo(PAIRING_WINDOW) <= 0)
                    .min(Comparator.comparing((HealthSample sample) -> distance(weight, sample))
                            .thenComparing(SAMPLE_ORDER.reversed()))
                    .map(HealthSample::value).orElse(null);
            merged.put(day, daily(day, weight.value(), bodyFat, weight.source(), weight.measuredAt()));
        }
        return List.copyOf(merged.values());
    }

    private static Duration distance(HealthSample weight, HealthSample bodyFat) {
        return Duration.between(weight.measuredAt(), bodyFat.measuredAt()).abs();
    }

    private static DailyMeasurement daily(LocalDate date, BigDecimal weight, BigDecimal fat,
                                           String source, Instant measuredAt) {
        BigDecimal lean = fat == null ? null : weight.multiply(BigDecimal.ONE.subtract(fat.movePointLeft(2)))
                .setScale(2, RoundingMode.HALF_UP);
        return new DailyMeasurement(date, weight, fat, lean, source, measuredAt);
    }

    public static BigDecimal normalizeValue(Metric metric, BigDecimal input, String unit) {
        if (input == null) {
            throw new HealthValidationException("value is required");
        }
        // Bound decimal work before conversion/rounding; extreme exponents must never allocate huge arrays.
        if (input.precision() > 18 || input.scale() > 12 || input.scale() < -6) {
            throw new HealthValidationException("value has unsupported numeric precision or exponent");
        }
        BigDecimal value;
        if (metric == Metric.BODY_WEIGHT) {
            if ("kg".equals(unit)) {
                value = input;
            } else if ("lb".equals(unit)) {
                value = input.multiply(POUNDS_TO_KILOGRAMS);
            } else {
                throw new HealthValidationException("bodyWeight unit must be kg or lb");
            }
            if (value.signum() <= 0 || value.compareTo(MAX_WEIGHT) > 0) {
                throw new HealthValidationException("bodyWeight must be greater than 0 and at most 1000 kg");
            }
        } else {
            if ("%".equals(unit)) {
                value = input;
            } else if ("ratio".equals(unit)) {
                value = input.multiply(ONE_HUNDRED);
            } else {
                throw new HealthValidationException("bodyFatPercentage unit must be % or ratio");
            }
            if (value.signum() < 0 || value.compareTo(ONE_HUNDRED) > 0) {
                throw new HealthValidationException("bodyFatPercentage must be between 0 and 100 percent");
            }
        }
        value = value.setScale(6, RoundingMode.HALF_UP);
        if (metric == Metric.BODY_WEIGHT && value.signum() == 0) {
            throw new HealthValidationException("bodyWeight is below the supported precision of 0.000001 kg");
        }
        return value;
    }
}
