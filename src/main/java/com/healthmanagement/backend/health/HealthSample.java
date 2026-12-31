package com.healthmanagement.backend.health;

import java.math.BigDecimal;
import java.time.Instant;

/** Values are stored as kilograms or percentage points (24 means 24%). */
public record HealthSample(
        String sampleKey,
        String sourceSampleId,
        Metric metric,
        BigDecimal value,
        Instant measuredAt,
        String source) {

    public boolean sameContent(HealthSample other) {
        return sampleKey.equals(other.sampleKey)
                && java.util.Objects.equals(sourceSampleId, other.sourceSampleId)
                && metric == other.metric
                && value.compareTo(other.value) == 0
                && measuredAt.equals(other.measuredAt)
                && source.equals(other.source);
    }
}
