package com.healthmanagement.backend.health;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

public record DateRange(LocalDate from, LocalDate to) {
    public static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    public DateRange {
        if (from != null && to != null && from.isAfter(to)) {
            throw new HealthValidationException("from must be on or before to");
        }
        if ((from != null && (from.getYear() < 1000 || from.getYear() > 9999))
                || (to != null && (to.getYear() < 1000 || to.getYear() > 9999))) {
            throw new HealthValidationException("dates must be between 1000-01-01 and 9999-12-31");
        }
    }

    public Instant startInclusive() {
        if (from == null) {
            return null;
        }
        Instant start = from.atStartOfDay(SHANGHAI).toInstant();
        Instant databaseMinimum = Instant.parse("1000-01-01T00:00:00Z");
        return start.isBefore(databaseMinimum) ? databaseMinimum : start;
    }

    public Instant endExclusive() {
        return to == null || to.equals(LocalDate.of(9999, 12, 31))
                ? null : to.plusDays(1).atStartOfDay(SHANGHAI).toInstant();
    }

    public boolean contains(LocalDate date) {
        return (from == null || !date.isBefore(from)) && (to == null || !date.isAfter(to));
    }
}
