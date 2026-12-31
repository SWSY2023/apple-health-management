package com.healthmanagement.backend.health;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public final class HealthDtos {
    private HealthDtos() {}

    public record ImportRequest(
            @NotNull @Size(min = 1, max = 10000) List<@NotNull @Valid LegacyInput> measurements) {}

    public record LegacyInput(
            @NotNull LocalDate date,
            @NotNull BigDecimal bodyWeight,
            BigDecimal bodyFatPercentage) {}

    public record WriteResult(int received, int inserted, int updated, int unchanged) {}

    public record DailyMeasurement(
            LocalDate date,
            BigDecimal bodyWeight,
            BigDecimal bodyFatPercentage,
            BigDecimal leanBodyMass,
            String source,
            Instant measuredAt) {}
}
