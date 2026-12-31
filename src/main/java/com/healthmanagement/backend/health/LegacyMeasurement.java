package com.healthmanagement.backend.health;

import java.math.BigDecimal;
import java.time.LocalDate;

public record LegacyMeasurement(LocalDate date, BigDecimal bodyWeight, BigDecimal bodyFatPercentage) {
    public boolean sameContent(LegacyMeasurement other) {
        return date.equals(other.date)
                && bodyWeight.compareTo(other.bodyWeight) == 0
                && (bodyFatPercentage == null ? other.bodyFatPercentage == null
                    : other.bodyFatPercentage != null && bodyFatPercentage.compareTo(other.bodyFatPercentage) == 0);
    }
}
