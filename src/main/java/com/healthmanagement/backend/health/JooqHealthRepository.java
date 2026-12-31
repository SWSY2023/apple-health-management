package com.healthmanagement.backend.health;

import com.healthmanagement.backend.jooq.tables.records.HealthSamplesRecord;
import com.healthmanagement.backend.jooq.tables.records.LegacyDailyMeasurementsRecord;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.impl.DSL;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import static com.healthmanagement.backend.jooq.tables.HealthSamples.HEALTH_SAMPLES;
import static com.healthmanagement.backend.jooq.tables.HealthIngestionLock.HEALTH_INGESTION_LOCK;
import static com.healthmanagement.backend.jooq.tables.LegacyDailyMeasurements.LEGACY_DAILY_MEASUREMENTS;

@Repository
public class JooqHealthRepository implements HealthRepository {
    private static final byte INGESTION_LOCK_ID = 1;

    private final DSLContext dsl;

    public JooqHealthRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void lockWrites() {
        // Every ingestion/import transaction locks this pre-created row before checking stable keys.
        dsl.select(HEALTH_INGESTION_LOCK.ID)
                .from(HEALTH_INGESTION_LOCK)
                .where(HEALTH_INGESTION_LOCK.ID.eq(INGESTION_LOCK_ID))
                .forUpdate()
                .fetchSingle();
    }

    @Override
    public WriteOutcome saveSample(long userId, HealthSample sample) {
        HealthSample existing = dsl.selectFrom(HEALTH_SAMPLES)
                .where(HEALTH_SAMPLES.USER_ID.eq(userId)
                        .and(HEALTH_SAMPLES.SAMPLE_KEY.eq(sample.sampleKey())))
                .fetchOne(JooqHealthRepository::sample);
        if (existing == null) {
            dsl.insertInto(HEALTH_SAMPLES)
                    .set(HEALTH_SAMPLES.USER_ID, userId)
                    .set(HEALTH_SAMPLES.SAMPLE_KEY, sample.sampleKey())
                    .set(HEALTH_SAMPLES.SOURCE_SAMPLE_ID, sample.sourceSampleId())
                    .set(HEALTH_SAMPLES.METRIC, sample.metric().apiValue())
                    .set(HEALTH_SAMPLES.NORMALIZED_VALUE, sample.value())
                    .set(HEALTH_SAMPLES.MEASURED_AT, utcDateTime(sample.measuredAt()))
                    .set(HEALTH_SAMPLES.SOURCE, sample.source())
                    .execute();
            return WriteOutcome.INSERTED;
        }
        if (existing.sameContent(sample)) {
            return WriteOutcome.UNCHANGED;
        }
        dsl.update(HEALTH_SAMPLES)
                .set(HEALTH_SAMPLES.SOURCE_SAMPLE_ID, sample.sourceSampleId())
                .set(HEALTH_SAMPLES.METRIC, sample.metric().apiValue())
                .set(HEALTH_SAMPLES.NORMALIZED_VALUE, sample.value())
                .set(HEALTH_SAMPLES.MEASURED_AT, utcDateTime(sample.measuredAt()))
                .set(HEALTH_SAMPLES.SOURCE, sample.source())
                .where(HEALTH_SAMPLES.USER_ID.eq(userId)
                        .and(HEALTH_SAMPLES.SAMPLE_KEY.eq(sample.sampleKey())))
                .execute();
        return WriteOutcome.UPDATED;
    }

    @Override
    public WriteOutcome saveLegacyMeasurement(long userId, LegacyMeasurement measurement) {
        LegacyMeasurement existing = dsl.selectFrom(LEGACY_DAILY_MEASUREMENTS)
                .where(LEGACY_DAILY_MEASUREMENTS.USER_ID.eq(userId)
                        .and(LEGACY_DAILY_MEASUREMENTS.MEASUREMENT_DATE.eq(measurement.date())))
                .fetchOne(JooqHealthRepository::legacyMeasurement);
        if (existing == null) {
            dsl.insertInto(LEGACY_DAILY_MEASUREMENTS)
                    .set(LEGACY_DAILY_MEASUREMENTS.USER_ID, userId)
                    .set(LEGACY_DAILY_MEASUREMENTS.MEASUREMENT_DATE, measurement.date())
                    .set(LEGACY_DAILY_MEASUREMENTS.BODY_WEIGHT, measurement.bodyWeight())
                    .set(LEGACY_DAILY_MEASUREMENTS.BODY_FAT_PERCENTAGE, measurement.bodyFatPercentage())
                    .execute();
            return WriteOutcome.INSERTED;
        }
        if (existing.sameContent(measurement)) {
            return WriteOutcome.UNCHANGED;
        }
        dsl.update(LEGACY_DAILY_MEASUREMENTS)
                .set(LEGACY_DAILY_MEASUREMENTS.BODY_WEIGHT, measurement.bodyWeight())
                .set(LEGACY_DAILY_MEASUREMENTS.BODY_FAT_PERCENTAGE, measurement.bodyFatPercentage())
                .where(LEGACY_DAILY_MEASUREMENTS.USER_ID.eq(userId)
                        .and(LEGACY_DAILY_MEASUREMENTS.MEASUREMENT_DATE.eq(measurement.date())))
                .execute();
        return WriteOutcome.UPDATED;
    }

    @Override
    public List<HealthSample> findSamples(long userId, DateRange range) {
        Condition condition = HEALTH_SAMPLES.USER_ID.eq(userId);
        if (range.startInclusive() != null) {
            condition = condition.and(HEALTH_SAMPLES.MEASURED_AT.ge(utcDateTime(range.startInclusive())));
        }
        if (range.endExclusive() != null) {
            condition = condition.and(HEALTH_SAMPLES.MEASURED_AT.lt(utcDateTime(range.endExclusive())));
        }
        return dsl.selectFrom(HEALTH_SAMPLES)
                .where(condition)
                .orderBy(HEALTH_SAMPLES.MEASURED_AT, HEALTH_SAMPLES.SAMPLE_KEY)
                .fetch(JooqHealthRepository::sample);
    }

    @Override
    public List<LegacyMeasurement> findLegacyMeasurements(long userId, DateRange range) {
        Condition condition = LEGACY_DAILY_MEASUREMENTS.USER_ID.eq(userId);
        if (range.from() != null) {
            condition = condition.and(LEGACY_DAILY_MEASUREMENTS.MEASUREMENT_DATE.ge(range.from()));
        }
        if (range.to() != null) {
            condition = condition.and(LEGACY_DAILY_MEASUREMENTS.MEASUREMENT_DATE.le(range.to()));
        }
        return dsl.selectFrom(LEGACY_DAILY_MEASUREMENTS)
                .where(condition)
                .orderBy(LEGACY_DAILY_MEASUREMENTS.MEASUREMENT_DATE)
                .fetch(JooqHealthRepository::legacyMeasurement);
    }

    @Override
    public Instant latestMeasurementAt(long userId) {
        return instant(dsl.select(DSL.max(HEALTH_SAMPLES.MEASURED_AT))
                .from(HEALTH_SAMPLES)
                .where(HEALTH_SAMPLES.USER_ID.eq(userId))
                .fetchSingle(0, LocalDateTime.class));
    }

    @Override
    public long sampleCount(long userId) {
        return dsl.select(DSL.count().cast(Long.class)).from(HEALTH_SAMPLES)
                .where(HEALTH_SAMPLES.USER_ID.eq(userId)).fetchSingle(0, Long.class);
    }

    private static HealthSample sample(HealthSamplesRecord record) {
        return new HealthSample(record.getSampleKey(), record.getSourceSampleId(),
                Metric.fromApiValue(record.getMetric()), record.getNormalizedValue(),
                instant(record.getMeasuredAt()), record.getSource());
    }

    private static LegacyMeasurement legacyMeasurement(LegacyDailyMeasurementsRecord record) {
        return new LegacyMeasurement(record.getMeasurementDate(), record.getBodyWeight(),
                record.getBodyFatPercentage());
    }

    private static LocalDateTime utcDateTime(Instant time) {
        // MySQL DATETIME has no zone: consistently store UTC, independent of JVM or session zones.
        return time == null ? null : LocalDateTime.ofInstant(time, ZoneOffset.UTC);
    }

    private static Instant instant(LocalDateTime time) {
        return time == null ? null : time.toInstant(ZoneOffset.UTC);
    }
}
