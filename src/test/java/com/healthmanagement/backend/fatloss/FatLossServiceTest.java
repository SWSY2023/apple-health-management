package com.healthmanagement.backend.fatloss;

import com.healthmanagement.backend.fatloss.FatLossModels.Advice;
import com.healthmanagement.backend.fatloss.FatLossModels.Analysis;
import com.healthmanagement.backend.fatloss.FatLossModels.DailyLedger;
import com.healthmanagement.backend.fatloss.FatLossModels.DailyLedgers;
import com.healthmanagement.backend.fatloss.FatLossModels.Dashboard;
import com.healthmanagement.backend.fatloss.FatLossModels.FuelSplit;
import com.healthmanagement.backend.fatloss.FatLossModels.NormalizationReport;
import com.healthmanagement.backend.fatloss.FatLossModels.Overview;
import com.healthmanagement.backend.fatloss.FatLossModels.WorkoutFuelResponse;
import com.healthmanagement.backend.fatloss.FatLossRepository.BodyPoint;
import com.healthmanagement.backend.fatloss.FatLossRepository.BodyRange;
import com.healthmanagement.backend.fatloss.FatLossRepository.DailyEnergy;
import com.healthmanagement.backend.fatloss.FatLossRepository.WorkoutSample;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Verifies the fat-loss math: source normalization, intake reverse-estimation and fuel split. */
class FatLossServiceTest {
    private static final LocalDate BASE = LocalDate.of(2026, 6, 1);
    private static final LocalDate LAST_DAY = BASE.plusDays(41);
    private static final long USER = 1L;

    private StubRepository repository;
    private FatLossService service;

    @BeforeEach
    void setUp() {
        repository = new StubRepository();
        service = new FatLossService(repository, JsonMapper.builder().build());
    }

    @Test
    void normalizesBodyFatAcrossSourcesOntoReferenceScale() {
        repository.losingFat = false;
        // Keep reads exactly 1.5 percentage points lower than 米家 every day.
        DailyLedgers ledgers = service.daily(USER, BASE.plusDays(10), BASE.plusDays(13));
        NormalizationReport report = ledgers.normalization();
        assertThat(report.referenceSource()).isEqualTo("米家");
        var keep = report.offsets().stream()
                .filter(offset -> offset.sourceName().equals("Keep")).findFirst().orElseThrow();
        assertThat(keep.fatPctOffset().doubleValue()).isCloseTo(1.5, within(0.01));
        assertThat(ledgers.days().getFirst().fatPct().doubleValue()).isCloseTo(25.0, within(0.01));
    }

    @Test
    void estimatesIntakeAsExpenditureWhenWeightIsStable() {
        repository.losingFat = false; // body composition frozen
        DailyLedger last = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        // 基础代谢 = Katch-McArdle(370+21.6×去脂60) = 1666；活动消耗 = 手表传感器原值 400；
        // 总消耗 = 2066（手表的静息模型被弃用，不参与账本）。
        assertThat(last.basalKcal().doubleValue()).isCloseTo(1666, within(2.0));
        assertThat(last.activeKcal().doubleValue()).isCloseTo(400, within(1.0));
        assertThat(last.expenditureKcal().doubleValue()).isCloseTo(2066, within(2.0));
        assertThat(last.estimatedIntakeKcal().doubleValue()).isCloseTo(2066, within(30.0));
        assertThat(last.balanceKcal().doubleValue()).isCloseTo(0, within(30.0));
    }

    @Test
    void estimatesDeficitFromTheWeightTrendOverTheFullWindow() {
        // A loss of 0.4 kg per week gives 7400 × (−0.4 / 7) ≈ −423 kcal/day.
        DailyLedger last = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        assertThat(last.estimatedIntakeKcal().doubleValue()).isCloseTo(2066 - 423, within(2.0));
        assertThat(last.balanceKcal().doubleValue()).isCloseTo(-423, within(1.0));
    }

    @Test
    void leavesEstimatesBlankForShortOrPoorlyCoveredWindows() {
        LocalDate early = BASE.plusDays(13);
        DailyLedger shortWindow = service.daily(USER, early, early).days().getFirst();
        assertThat(shortWindow.estimatedIntakeKcal()).isNull();
        assertThat(shortWindow.balanceKcal()).isNull();

        repository.weightFrom = LAST_DAY.minusDays(15);
        DailyLedger clusteredWeights = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        assertThat(clusteredWeights.estimatedIntakeKcal()).isNull();

        repository.weightFrom = BASE;
        repository.energyFrom = LAST_DAY.minusDays(18);
        DailyLedger sparseEnergy = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        assertThat(sparseEnergy.estimatedIntakeKcal()).isNull();
    }

    @Test
    void keepsTheEstimateStableAfterSeveralDaysOfLowerScaleReadings() {
        repository.losingFat = false;
        repository.temporaryWeightDropFrom = LAST_DAY.minusDays(3);

        DailyLedger last = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        assertThat(last.estimatedIntakeKcal()).isNotNull();
        assertThat(last.estimatedIntakeKcal().doubleValue()).isCloseTo(2066, within(15.0));
        assertThat(last.balanceKcal()).isZero();
    }

    @Test
    void usesTheSameWindowForBalanceWhenAnchorExpenditureSpikes() {
        repository.losingFat = false;
        repository.highActivityDay = LAST_DAY;
        DailyLedger last = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        assertThat(last.expenditureKcal().doubleValue()).isEqualTo(3466);
        assertThat(last.estimatedIntakeKcal().doubleValue()).isEqualTo(2116);
        assertThat(last.balanceKcal().doubleValue()).isZero();

        repository.highActivityDay = LAST_DAY.minusDays(28);
        DailyLedger afterSpike = service.daily(USER, LAST_DAY, LAST_DAY).days().getFirst();
        assertThat(afterSpike.estimatedIntakeKcal().doubleValue()).isEqualTo(2066);
    }

    @Test
    void usesReportedKeepOffsetWithInsufficientSameDayPairs() {
        repository.losingFat = false;
        repository.keepOnlyAfter = LAST_DAY.minusDays(20);
        DailyLedgers ledgers = service.daily(USER, LAST_DAY, LAST_DAY);
        assertThat(ledgers.normalization().offsets().stream()
                .filter(offset -> offset.sourceName().equals("Keep"))
                .findFirst().orElseThrow().fatPctOffset().doubleValue()).isEqualTo(2.0);
        assertThat(ledgers.days().getFirst().fatPct().doubleValue()).isEqualTo(25.0);
    }

    @Test
    void splitsWorkoutFuelByActivityIntensity() {
        WorkoutFuelResponse fuel = service.workoutFuel(USER, BASE, BASE.plusDays(13), 10);
        assertThat(fuel.aggregate().workouts()).isEqualTo(1);
        FuelSplit split = fuel.workouts().getFirst().fuel();
        double total = split.fatKcal().doubleValue() + split.carbKcal().doubleValue()
                + split.proteinKcal().doubleValue();
        assertThat(total).isCloseTo(300, within(1.0));
        // Walking defaults to relative intensity 0.35 → fat share ≈ 54.5%.
        assertThat(split.fatShare().doubleValue()).isCloseTo(55, within(2.0));
        assertThat(split.proteinShare().doubleValue()).isEqualTo(2);
        assertThat(split.fatGrams().doubleValue()).isCloseTo(300 * 0.545 / 9, within(0.5));
        assertThat(fuel.restingHeartRate().doubleValue()).isEqualTo(55);
    }

    @Test
    void heartRateBeatsMetsAndTypeDefaultsForIntensity() {
        WorkoutSample hrBased = workout(LocalDateTime.of(BASE.plusDays(4), LocalTime.of(7, 0)),
                new BigDecimal("150"));
        assertThat(service.intensityBasis(hrBased)).isEqualTo("heart-rate");
        double intensity = service.relativeIntensity(hrBased, 55, 188);
        assertThat(intensity).isCloseTo((150 - 55) / (double) (188 - 55), within(0.001));

        WorkoutSample typeOnly = workout(LocalDateTime.of(BASE.plusDays(4), LocalTime.of(7, 0)), null);
        assertThat(service.intensityBasis(typeOnly)).isEqualTo("activity-type");
        assertThat(service.relativeIntensity(typeOnly, 55, 188)).isEqualTo(0.35);
    }

    @Test
    void analysisProducesAdviceAndWeeklyPeriods() {
        repository.losingFat = true;
        Analysis analysis = service.analysis(USER, BASE, BASE.plusDays(13));
        assertThat(analysis.weeks()).hasSize(2);
        assertThat(analysis.summary().maintenanceTdeeKcal().doubleValue()).isCloseTo(2066, within(1.0));
        // 局部稳健线性趋势基本保留区间脂肪变化量。
        assertThat(analysis.summary().fatMassChangeKg().doubleValue()).isCloseTo(-0.743, within(0.03));
        assertThat(analysis.summary().leanChangeKg().doubleValue()).isCloseTo(0, within(0.03));
        assertThat(analysis.advice()).extracting(Advice::level).contains("good");
        assertThat(analysis.advice()).isNotEmpty();
    }

    @Test
    void overviewExposesWindowStatsAndDeltas() {
        repository.losingFat = false;
        Overview overview = service.overview(USER, BASE.plusDays(13));
        assertThat(overview.latest().weightKg().doubleValue()).isCloseTo(80, within(0.01));
        assertThat(overview.latest().fatPct().doubleValue()).isCloseTo(25, within(0.01));
        assertThat(overview.last7().avgTdeeKcal().doubleValue()).isCloseTo(2066, within(1.0));
        assertThat(overview.delta7().weightKg().doubleValue()).isCloseTo(0, within(0.01));
    }

    @Test
    void dashboardReturnsSelectedRangeAndAllHistoryFromOneSharedContext() {
        repository.losingFat = false;

        Dashboard recent = service.dashboard(USER, 30, false);
        assertThat(recent.daily().days()).hasSize(30);
        assertThat(recent.analysis().summary().analysisDays()).isEqualTo(30);

        Dashboard all = service.dashboard(USER, 90, true);
        assertThat(all.daily().days()).hasSize(42);
        assertThat(all.analysis().summary().analysisDays()).isEqualTo(42);
        assertThat(all.overview().latest().date()).isEqualTo(LAST_DAY);
    }

    @Test
    void smoothsScaleJitterInCompositionSeries() {
        // Repeatable noise and one isolated extreme reading at the end of the range.
        repository.losingFat = false;
        repository.jitter = true;
        repository.fatSpikeDay = LAST_DAY;
        repository.weightSpikeDay = LAST_DAY;
        DailyLedgers ledgers = service.daily(USER, LAST_DAY.minusDays(6), LAST_DAY);
        for (DailyLedger ledger : ledgers.days()) {
            assertThat(ledger.fatPct().doubleValue()).isCloseTo(25.0, within(0.4));
        }
        DailyLedger last = ledgers.days().getLast();
        assertThat(last.estimatedIntakeKcal().doubleValue()).isCloseTo(2066, within(10.0));
        assertThat(last.balanceKcal().doubleValue()).isZero();
    }

    // ------------------------------------------------------------------ fixture

    /** In-memory repository with six weeks of body measurements and steady active energy. */
    private static final class StubRepository extends FatLossRepository {
        /** Pure-fat-loss mode: −0.4 kg fat mass per week, lean mass constant at 60 kg. */
        boolean losingFat = true;
        /** Jitter mode: repeats a seven-day pattern around the reference trend. */
        boolean jitter = false;
        LocalDate weightFrom = BASE;
        LocalDate temporaryWeightDropFrom;
        LocalDate energyFrom = BASE;
        LocalDate keepOnlyAfter;
        LocalDate highActivityDay;
        LocalDate fatSpikeDay;
        LocalDate weightSpikeDay;

        StubRepository() {
            super(null);
        }

        @Override
        public List<BodyPoint> bodyPoints(long userId, LocalDate fromInclusive, LocalDate toInclusive) {
            List<BodyPoint> points = new ArrayList<>();
            for (int day = 0; !BASE.plusDays(day).isAfter(LAST_DAY); day++) {
                LocalDate date = BASE.plusDays(day);
                if (date.isBefore(fromInclusive) || date.isAfter(toInclusive)) {
                    continue;
                }
                Instant morning = LocalDateTime.of(BASE.plusDays(day), LocalTime.of(7, 0))
                        .toInstant(ZoneOffset.UTC);
                Instant later = LocalDateTime.of(BASE.plusDays(day), LocalTime.of(8, 0))
                        .toInstant(ZoneOffset.UTC);
                double fatMassKg = losingFat ? 20 - 0.4 / 7 * day : 20;
                double weightKg = 60 + fatMassKg;
                double fatPct = fatMassKg / weightKg * 100;
                double disturbance = jitter ? ((day * 3) % 7 - 3) * 0.25 : 0;
                if (date.equals(fatSpikeDay)) {
                    disturbance += 6;
                }
                if (!date.isBefore(weightFrom)) {
                    double measuredWeight = date.equals(weightSpikeDay) ? weightKg + 4 : weightKg;
                    if (temporaryWeightDropFrom != null && !date.isBefore(temporaryWeightDropFrom)) {
                        measuredWeight -= 1.5;
                    }
                    points.add(new BodyPoint("HKQuantityTypeIdentifierBodyMass", "米家", later,
                            BigDecimal.valueOf(measuredWeight)));
                }
                if (keepOnlyAfter == null || !date.isAfter(keepOnlyAfter)) {
                    points.add(new BodyPoint("HKQuantityTypeIdentifierBodyFatPercentage", "米家", later,
                            BigDecimal.valueOf((fatPct + disturbance) / 100)));
                }
                if (keepOnlyAfter == null || date.isAfter(keepOnlyAfter)) {
                    double offset = keepOnlyAfter == null ? 1.5 : 2;
                    points.add(new BodyPoint("HKQuantityTypeIdentifierBodyFatPercentage", "Keep", morning,
                            BigDecimal.valueOf((fatPct - offset) / 100)));
                }
            }
            return points;
        }

        @Override
        public List<DailyEnergy> dailyEnergy(long userId, LocalDate fromInclusive,
                LocalDate toInclusive) {
            List<DailyEnergy> rows = new ArrayList<>();
            for (LocalDate day = fromInclusive; !day.isAfter(toInclusive); day = day.plusDays(1)) {
                if (day.isBefore(energyFrom) || day.isAfter(LAST_DAY)) {
                    continue;
                }
                rows.add(new DailyEnergy(day, new BigDecimal("1600"),
                        BigDecimal.valueOf(day.equals(highActivityDay) ? 1800 : 400)));
            }
            return rows;
        }

        @Override
        public List<WorkoutSample> workouts(long userId, LocalDate fromInclusive,
                LocalDate toInclusive) {
            return List.of(workout(LocalDateTime.of(BASE.plusDays(4), LocalTime.of(7, 0)), null));
        }

        @Override
        public List<BigDecimal> restingHeartRates(long userId, LocalDate fromInclusive) {
            return List.of(new BigDecimal("55"));
        }

        @Override
        public String lastMeInfoJson(long userId) {
            return null;
        }

        @Override
        public BodyRange bodyRange(long userId) {
            return new BodyRange(BASE, LAST_DAY);
        }
    }

    private static WorkoutSample workout(LocalDateTime start, BigDecimal heartRate) {
        return new WorkoutSample(7L, "HKWorkoutActivityTypeWalking", start.toInstant(ZoneOffset.UTC),
                new BigDecimal("3600"), new BigDecimal("300"), null, heartRate, null);
    }
}
