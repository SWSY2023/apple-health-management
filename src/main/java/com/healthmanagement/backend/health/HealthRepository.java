package com.healthmanagement.backend.health;

import java.time.Instant;
import java.util.List;

/** All reads and writes are scoped to one account; callers pass the owning user id. */
public interface HealthRepository {
    enum WriteOutcome { INSERTED, UPDATED, UNCHANGED }

    /** Lock the singleton ingestion row until transaction commit, serializing ingestion and imports. */
    void lockWrites();

    WriteOutcome saveSample(long userId, HealthSample sample);

    WriteOutcome saveLegacyMeasurement(long userId, LegacyMeasurement measurement);

    List<HealthSample> findSamples(long userId, DateRange range);

    List<LegacyMeasurement> findLegacyMeasurements(long userId, DateRange range);

    Instant latestMeasurementAt(long userId);

    long sampleCount(long userId);
}
