package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.apple.AppleActivityAggregation.Sample;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static com.healthmanagement.backend.apple.AppleActivityAggregation.Metric.STEPS;
import static org.junit.jupiter.api.Assertions.assertEquals;

class AppleActivityAggregationTest {
    private static final LocalDateTime MIDNIGHT_IN_SHANGHAI = LocalDateTime.parse("2026-01-01T16:00:00");

    @Test
    void countsOnlyDisjointRecordsAfterChoosingThePreferredSource() {
        var result = AppleActivityAggregation.daily(List.of(
                steps(0, 5, 90, 1),
                steps(4, 8, 120, 0),
                steps(6, 9, 110, 0),
                steps(8, 10, 20, 1),
                steps(8, 10, 20, 1),
                steps(10, 11, 0, 1))).getFirst();

        assertEquals(new BigDecimal("140"), result.sum());
        assertEquals(3L, result.samples());
        assertEquals(BigDecimal.ZERO, result.min());
        assertEquals(LocalDate.of(2026, 1, 2), result.date());
    }

    @Test
    void groupsByShanghaiStartDayAndKeepsPointSamples() {
        var rows = AppleActivityAggregation.daily(List.of(
                steps(-1, 1, 10, 0),
                new Sample(STEPS.type, MIDNIGHT_IN_SHANGHAI, null, BigDecimal.valueOf(2), 1)));

        assertEquals(2, rows.size());
        assertEquals(new BigDecimal("10"), rows.stream()
                .filter(row -> row.date().equals(LocalDate.of(2026, 1, 1))).findFirst().orElseThrow().sum());
        assertEquals(BigDecimal.valueOf(2), rows.stream()
                .filter(row -> row.date().equals(LocalDate.of(2026, 1, 2))).findFirst().orElseThrow().sum());
    }

    private static Sample steps(int fromMinute, int toMinute, long value, int priority) {
        return new Sample(STEPS.type, MIDNIGHT_IN_SHANGHAI.plusMinutes(fromMinute),
                MIDNIGHT_IN_SHANGHAI.plusMinutes(toMinute), BigDecimal.valueOf(value), priority);
    }
}
