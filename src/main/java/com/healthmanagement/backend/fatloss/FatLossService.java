package com.healthmanagement.backend.fatloss;

import com.healthmanagement.backend.fatloss.FatLossModels.Advice;
import com.healthmanagement.backend.fatloss.FatLossModels.Analysis;
import com.healthmanagement.backend.fatloss.FatLossModels.AnalysisSummary;
import com.healthmanagement.backend.fatloss.FatLossModels.CompositionDelta;
import com.healthmanagement.backend.fatloss.FatLossModels.CompositionSnapshot;
import com.healthmanagement.backend.fatloss.FatLossModels.Dashboard;
import com.healthmanagement.backend.fatloss.FatLossModels.DailyLedger;
import com.healthmanagement.backend.fatloss.FatLossModels.DailyLedgers;
import com.healthmanagement.backend.fatloss.FatLossModels.FuelAggregate;
import com.healthmanagement.backend.fatloss.FatLossModels.FuelSplit;
import com.healthmanagement.backend.fatloss.FatLossModels.NormalizationReport;
import com.healthmanagement.backend.fatloss.FatLossModels.Overview;
import com.healthmanagement.backend.fatloss.FatLossModels.SourceOffset;
import com.healthmanagement.backend.fatloss.FatLossModels.WeeklyPeriod;
import com.healthmanagement.backend.fatloss.FatLossModels.WindowStats;
import com.healthmanagement.backend.fatloss.FatLossModels.WorkoutFuelItem;
import com.healthmanagement.backend.fatloss.FatLossModels.WorkoutFuelResponse;
import com.healthmanagement.backend.fatloss.FatLossRepository.BodyPoint;
import com.healthmanagement.backend.fatloss.FatLossRepository.DailyEnergy;
import com.healthmanagement.backend.fatloss.FatLossRepository.WorkoutSample;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Fat-loss analytics over the imported Apple Health history.
 *
 * <p>Composition trends use source calibration and robust local linear fits. The energy ledger
 * estimates mean intake from mean expenditure and a 28-day weight trend. Body-fat measurements
 * contribute to the basal expenditure model through lean mass.
 */
@Service
public class FatLossService {
    static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final DateTimeFormatter DOB_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /** 米家体脂作为参照，Keep 使用用户确认的 +2 个百分点个人校准值作为稀疏配对先验。 */
    static final String REFERENCE_SOURCE = "米家";
    private static final String KEEP_SOURCE = "Keep";
    private static final double KEEP_FAT_FALLBACK_OFFSET_PP = 2.0;
    /** Preference for the canonical daily reading when multiple calibrated sources exist. */
    private static final List<String> SOURCE_PRIORITY = List.of(REFERENCE_SOURCE, "小米", KEEP_SOURCE, "Zepp Life", "健康");
    private static final int FAT_TREND_RADIUS_DAYS = 7;
    private static final int WEIGHT_TREND_RADIUS_DAYS = 3;
    private static final int MIN_CALIBRATION_PAIRS = 5;
    private static final int INTAKE_WINDOW_DAYS = 28;
    private static final int MIN_INTAKE_WEIGHT_DAYS = 14;
    private static final int MIN_INTAKE_WEIGHT_SPAN_DAYS = 21;
    private static final int MIN_INTAKE_ENERGY_DAYS = 21;
    /** CALERIE's approximate conversion for multiweek weight change (Racette et al., 2012). */
    private static final double WEIGHT_CHANGE_KCAL_PER_KG = 7400;
    /** Adipose tissue ≈ 9500 kcal/kg (≈87% lipid at ≈9.4 kcal/g). */
    static final BigDecimal FAT_KCAL_PER_KG = new BigDecimal("9500");
    /** Lean mass ≈ 750 kcal/kg tissue energy plus synthesis cost ≈ 1100. */
    static final BigDecimal LEAN_KCAL_PER_KG = new BigDecimal("1100");
    /** Katch-McArdle BMR = 370 + 21.6 × lean mass (kg) — 与米家体脂秤的基础代谢率口径一致. */
    static final double KATCH_MCARDLE_INTERCEPT = 370;
    static final double KATCH_MCARDLE_LEAN_COEFF = 21.6;
    private static final double KCAL_PER_G_FAT = 9;
    private static final double KCAL_PER_G_CARB = 4;
    private static final double KCAL_PER_G_PROTEIN = 4;
    private static final int DEFAULT_AGE = 28;
    private static final int DEFAULT_RESTING_HR = 60;

    /** Fat-fuel share of energy by heart-rate reserve (Romijn/Sidossis style curve). */
    private static final double[][] FAT_CURVE = {
            {0.15, 0.65}, {0.30, 0.58}, {0.40, 0.51}, {0.50, 0.43}, {0.60, 0.35},
            {0.70, 0.26}, {0.80, 0.18}, {0.90, 0.11}, {1.00, 0.07}};
    private static final Map<String, Double> TYPE_INTENSITY = Map.ofEntries(
            Map.entry("HKWorkoutActivityTypeWalking", 0.35),
            Map.entry("HKWorkoutActivityTypeStairs", 0.45),
            Map.entry("HKWorkoutActivityTypeStairClimbing", 0.45),
            Map.entry("HKWorkoutActivityTypeRunning", 0.65),
            Map.entry("HKWorkoutActivityTypeCycling", 0.55),
            Map.entry("HKWorkoutActivityTypeTraditionalStrengthTraining", 0.42),
            Map.entry("HKWorkoutActivityTypeFunctionalStrengthTraining", 0.42),
            Map.entry("HKWorkoutActivityTypeCoreTraining", 0.38),
            Map.entry("HKWorkoutActivityTypeElliptical", 0.50),
            Map.entry("HKWorkoutActivityTypeHiking", 0.50),
            Map.entry("HKWorkoutActivityTypeSwimming", 0.60),
            Map.entry("HKWorkoutActivityTypeJumpRope", 0.72),
            Map.entry("HKWorkoutActivityTypeBoxing", 0.60),
            Map.entry("HKWorkoutActivityTypeCrossTraining", 0.55),
            Map.entry("HKWorkoutActivityTypeDownhillSkiing", 0.45));
    private static final List<String> STRENGTH_TYPES = List.of(
            "HKWorkoutActivityTypeTraditionalStrengthTraining",
            "HKWorkoutActivityTypeFunctionalStrengthTraining",
            "HKWorkoutActivityTypeCoreTraining");

    /** One normalized measurement of a metric channel. */
    record DayValue(double value, String source) {}

    /** Per metric channel: source -> day -> median daily value. */
    private record RawChannel(Map<String, Map<LocalDate, Double>> bySource) {}

    private record Calibration(double fatPctOffset, double weightKgOffset, double leanKgOffset,
            long overlapDays) {}

    private enum BodyChannel {
        WEIGHT, FAT, LEAN
    }

    /** Fully prepared analytics context for one user and range. */
    private final class Context {
        final NormalizationReport normalization;
        final TreeMap<LocalDate, DayValue> canonicalWeight;
        final TreeMap<LocalDate, double[]> composition;
        final Map<LocalDate, DailyEnergy> energy;
        final Map<LocalDate, List<WorkoutSample>> workouts;
        private final long userId;
        private Double restingHr; // lazily fetched+memoized; overview never needs it
        private Integer maxHr;

        Context(NormalizationReport normalization, TreeMap<LocalDate, DayValue> canonicalWeight,
                TreeMap<LocalDate, double[]> composition,
                Map<LocalDate, DailyEnergy> energy, Map<LocalDate, List<WorkoutSample>> workouts,
                long userId) {
            this.normalization = normalization;
            this.canonicalWeight = canonicalWeight;
            this.composition = composition;
            this.energy = energy;
            this.workouts = workouts;
            this.userId = userId;
        }

        synchronized double restingHr() {
            if (restingHr == null) {
                restingHr = cachedRestingHeartRate(userId);
            }
            return restingHr;
        }

        synchronized int maxHr() {
            if (maxHr == null) {
                maxHr = cachedMaxHeartRate(userId);
            }
            return maxHr;
        }
    }

    // Fuel-metric caches: the SPA fires overview/daily/analysis in parallel against a remote
    // MySQL, and these change at most daily, so a short TTL removes repeated round trips.
    private static final long RHR_TTL_MILLIS = 60_000;
    private static final long MAX_HR_TTL_MILLIS = 600_000;
    private final Map<Long, double[]> rhrCache = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<Long, CachedMaxHr> maxHrCache = new java.util.concurrent.ConcurrentHashMap<>();

    private record CachedMaxHr(long cachedAtMillis, int maxHr) {}

    private double cachedRestingHeartRate(long userId) {
        long now = System.currentTimeMillis();
        double[] cached = rhrCache.get(userId);
        if (cached != null && now - (long) cached[1] < RHR_TTL_MILLIS) {
            return cached[0];
        }
        List<BigDecimal> samples = repository.restingHeartRates(userId,
                LocalDate.now(SHANGHAI).minusDays(90));
        double value = samples.isEmpty() ? DEFAULT_RESTING_HR
                : Math.max(40, median(samples.stream().map(BigDecimal::doubleValue).toList()));
        rhrCache.put(userId, new double[] {value, now});
        return value;
    }

    private int cachedMaxHeartRate(long userId) {
        long now = System.currentTimeMillis();
        CachedMaxHr cached = maxHrCache.get(userId);
        if (cached != null && now - cached.cachedAtMillis() < MAX_HR_TTL_MILLIS) {
            return cached.maxHr();
        }
        int value = maxHeartRate(userId);
        maxHrCache.put(userId, new CachedMaxHr(now, value));
        return value;
    }

    private final FatLossRepository repository;
    private final ObjectMapper objectMapper;

    public FatLossService(FatLossRepository repository, ObjectMapper objectMapper) {
        this.repository = repository;
        this.objectMapper = objectMapper;
    }

    // ------------------------------------------------------------------ normalization

    /**
     * Median reference-minus-source offset, using paired days first and monthly medians when
     * pairing is sparse. The Keep channel may specify a personal calibration fallback.
     */
    private static double medianOffset(Map<LocalDate, Double> reference, Map<LocalDate, Double> source,
            int pairingRadius, double fallback) {
        if (reference == null || source == null) {
            return fallback;
        }
        List<Double> dailyDiffs = new ArrayList<>();
        for (var entry : source.entrySet()) {
            Double refValue = nearestWithin(reference, entry.getKey(), pairingRadius);
            if (refValue != null) {
                dailyDiffs.add(refValue - entry.getValue());
            }
        }
        if (dailyDiffs.size() >= MIN_CALIBRATION_PAIRS) {
            return median(dailyDiffs);
        }
        if (pairingRadius == 0) {
            return fallback;
        }
        Map<String, List<Double>> refMonths = byMonth(reference);
        Map<String, List<Double>> sourceMonths = byMonth(source);
        List<Double> monthlyDiffs = new ArrayList<>();
        for (var entry : sourceMonths.entrySet()) {
            List<Double> refValues = refMonths.get(entry.getKey());
            if (refValues != null && refValues.size() >= 4 && entry.getValue().size() >= 4) {
                monthlyDiffs.add(median(refValues) - median(entry.getValue()));
            }
        }
        return monthlyDiffs.size() >= 2 ? median(monthlyDiffs) : fallback;
    }

    /** Reference value of the same day, else the nearest within the given day window. */
    private static Double nearestWithin(Map<LocalDate, Double> reference, LocalDate day, int window) {
        Double value = reference.get(day);
        if (value != null || window == 0) {
            return value;
        }
        for (int offset = 1; offset <= window; offset++) {
            Double before = reference.get(day.minusDays(offset));
            if (before != null) {
                return before;
            }
            Double after = reference.get(day.plusDays(offset));
            if (after != null) {
                return after;
            }
        }
        return null;
    }

    private static Map<String, List<Double>> byMonth(Map<LocalDate, Double> channel) {
        Map<String, List<Double>> months = new TreeMap<>();
        channel.forEach((day, value) -> months
                .computeIfAbsent(day.getYear() + "-" + day.getMonthValue(), ignored -> new ArrayList<>())
                .add(value));
        return months;
    }

    private static long countSameDays(Map<LocalDate, Double> reference, Map<LocalDate, Double> source) {
        return source.keySet().stream().filter(reference::containsKey).count();
    }

    private static int sourceRank(String source) {
        int index = SOURCE_PRIORITY.indexOf(source);
        return index < 0 ? SOURCE_PRIORITY.size() : index;
    }

    /** Applies offsets and folds all sources into one canonical measurement per day and channel. */
    private static TreeMap<LocalDate, DayValue> canonicalize(RawChannel raw,
            Map<String, Calibration> offsets, BodyChannel channel) {
        TreeMap<LocalDate, DayValue> canonical = new TreeMap<>();
        for (String source : raw.bySource().keySet().stream()
                .sorted(Comparator.comparingInt(FatLossService::sourceRank).thenComparing(Comparator.naturalOrder()))
                .toList()) {
            Calibration calibration = offsets.get(source);
            double offset = switch (channel) {
                case WEIGHT -> calibration.weightKgOffset();
                case FAT -> calibration.fatPctOffset();
                case LEAN -> calibration.leanKgOffset();
            };
            raw.bySource().get(source).forEach((day, value) -> {
                double adjusted = value + offset;
                if (channel == BodyChannel.FAT ? adjusted > 0 && adjusted < 100 : adjusted > 0) {
                    canonical.merge(day, new DayValue(adjusted, source),
                            (left, right) -> combineReadings(left, right, channel));
                }
            });
        }
        return canonical;
    }

    private static DayValue combineReadings(DayValue left, DayValue right, BodyChannel channel) {
        DayValue preferred = sourceRank(left.source()) <= sourceRank(right.source()) ? left : right;
        DayValue other = preferred == left ? right : left;
        if (channel == BodyChannel.FAT && preferred.source().equals(REFERENCE_SOURCE)
                && other.source().equals(KEEP_SOURCE)) {
            return new DayValue((preferred.value() + other.value()) / 2, preferred.source());
        }
        return preferred;
    }

    private static Map<String, Calibration> calibrate(RawChannel fat, RawChannel weight, RawChannel lean) {
        Map<LocalDate, Double> refFat = fat.bySource().getOrDefault(REFERENCE_SOURCE, Map.of());
        Map<LocalDate, Double> refWeight = weight.bySource().getOrDefault(REFERENCE_SOURCE, Map.of());
        Map<LocalDate, Double> refLean = lean.bySource().getOrDefault(REFERENCE_SOURCE, Map.of());
        var sources = new TreeSet<>(fat.bySource().keySet());
        sources.addAll(weight.bySource().keySet());
        sources.addAll(lean.bySource().keySet());
        Map<String, Calibration> calibrations = new LinkedHashMap<>();
        for (String source : sources) {
            Map<LocalDate, Double> sourceFat = fat.bySource().getOrDefault(source, Map.of());
            Map<LocalDate, Double> sourceWeight = weight.bySource().getOrDefault(source, Map.of());
            Map<LocalDate, Double> sourceLean = lean.bySource().getOrDefault(source, Map.of());
            boolean reference = source.equals(REFERENCE_SOURCE);
            boolean keep = source.equals(KEEP_SOURCE);
            long overlapDays = Math.max(countSameDays(refFat, sourceFat),
                    Math.max(countSameDays(refWeight, sourceWeight), countSameDays(refLean, sourceLean)));
            double fatOffset = reference || sourceFat.isEmpty() ? 0
                    : medianOffset(refFat, sourceFat, keep ? 0 : 2, keep ? KEEP_FAT_FALLBACK_OFFSET_PP : 0);
            double weightOffset = reference ? 0 : medianOffset(refWeight, sourceWeight, 2, 0);
            double leanOffset = reference ? 0 : medianOffset(refLean, sourceLean, 2, 0);
            calibrations.put(source, new Calibration(fatOffset, weightOffset, leanOffset, overlapDays));
        }
        return calibrations;
    }

    private static NormalizationReport normalizationReport(Map<String, Calibration> calibrations) {
        List<SourceOffset> offsets = calibrations.entrySet().stream()
                .map(entry -> new SourceOffset(entry.getKey(),
                        scale1(entry.getValue().fatPctOffset()), scale1(entry.getValue().weightKgOffset()),
                        scale1(entry.getValue().leanKgOffset()), entry.getValue().overlapDays()))
                .toList();
        String note = "以米家为体脂参照。Keep 有足够的同日对照时按中位差校正，否则按 +2 个百分点校正。"
                + "体脂曲线显示 15 天窗口内的稳健趋势。";
        return new NormalizationReport(REFERENCE_SOURCE, offsets, note);
    }

    /** Builds the trend series on measurement days: weight (kg), fat (%) and lean mass (kg). */
    private static TreeMap<LocalDate, double[]> compositionSeries(TreeMap<LocalDate, DayValue> weight,
            TreeMap<LocalDate, DayValue> fatPct, TreeMap<LocalDate, DayValue> leanMeasured) {
        Map<LocalDate, Double> weightSmoothed = smoothChannel(weight, WEIGHT_TREND_RADIUS_DAYS);
        Map<LocalDate, Double> fatSmoothed = smoothFatChannel(fatPct);
        Map<LocalDate, Double> leanSmoothed = smoothChannel(leanMeasured, FAT_TREND_RADIUS_DAYS);
        var days = new TreeSet<>(weightSmoothed.keySet());
        days.addAll(fatSmoothed.keySet());
        days.addAll(leanSmoothed.keySet());
        TreeMap<LocalDate, double[]> series = new TreeMap<>();
        for (LocalDate day : days) {
            double weightKg = weightSmoothed.getOrDefault(day, Double.NaN);
            double fatP = Math.clamp(fatSmoothed.getOrDefault(day, Double.NaN), 0, 100);
            double leanKg = leanSmoothed.getOrDefault(day, Double.NaN);
            if (!Double.isFinite(leanKg) && Double.isFinite(weightKg) && Double.isFinite(fatP)) {
                leanKg = weightKg * (1 - fatP / 100);
            }
            series.put(day, new double[] {weightKg, fatP, leanKg});
        }
        return series;
    }

    private static Map<LocalDate, Double> smoothChannel(TreeMap<LocalDate, DayValue> channel, int radius) {
        Map<LocalDate, Double> smoothed = new TreeMap<>();
        for (LocalDate day : channel.keySet()) {
            List<double[]> points = trendPoints(channel, day.minusDays(radius), day.plusDays(radius), day);
            double slope = theilSenSlope(points);
            double trend = median(points.stream().map(point -> point[1] - slope * point[0]).toList());
            smoothed.put(day, trend);
        }
        return smoothed;
    }

    /** Robust fat trend level from a 15-day slope and a five-day detrended median. */
    private static Map<LocalDate, Double> smoothFatChannel(TreeMap<LocalDate, DayValue> channel) {
        Map<LocalDate, Double> smoothed = new TreeMap<>();
        for (LocalDate day : channel.keySet()) {
            double slope = theilSenSlope(trendPoints(channel,
                    day.minusDays(FAT_TREND_RADIUS_DAYS), day.plusDays(FAT_TREND_RADIUS_DAYS), day));
            List<double[]> nearby = trendPoints(channel, day.minusDays(2), day.plusDays(2), day);
            double level = median(nearby.stream().map(point -> point[1] - slope * point[0]).toList());
            smoothed.put(day, level);
        }
        return smoothed;
    }

    private static List<double[]> trendPoints(TreeMap<LocalDate, DayValue> channel,
            LocalDate from, LocalDate to, LocalDate origin) {
        List<double[]> points = new ArrayList<>();
        channel.subMap(from, true, to, true).forEach((day, value) ->
                points.add(new double[] {day.toEpochDay() - origin.toEpochDay(), value.value()}));
        return points;
    }

    /** Median of pairwise slopes. Fewer than three observations support only a local level. */
    private static double theilSenSlope(List<double[]> points) {
        if (points.size() < 3) {
            return 0;
        }
        List<Double> slopes = new ArrayList<>();
        for (int i = 0; i < points.size() - 1; i++) {
            double[] first = points.get(i);
            for (int j = i + 1; j < points.size(); j++) {
                double[] last = points.get(j);
                slopes.add((last[1] - first[1]) / (last[0] - first[0]));
            }
        }
        return median(slopes);
    }

    // ------------------------------------------------------------------ preparation

    private Context prepare(long userId, LocalDate from, LocalDate to) {
        List<BodyPoint> points = repository.bodyPoints(userId, from.minusDays(400), to);
        RawChannel weight = dailyMedians(points, "HKQuantityTypeIdentifierBodyMass", false);
        RawChannel fat = dailyMedians(points, "HKQuantityTypeIdentifierBodyFatPercentage", true);
        RawChannel lean = dailyMedians(points, "HKQuantityTypeIdentifierLeanBodyMass", false);
        Map<String, Calibration> calibrations = calibrate(fat, weight, lean);
        TreeMap<LocalDate, DayValue> canonicalWeight = canonicalize(weight, calibrations, BodyChannel.WEIGHT);
        TreeMap<LocalDate, DayValue> canonicalFat = canonicalize(fat, calibrations, BodyChannel.FAT);
        TreeMap<LocalDate, DayValue> canonicalLean = canonicalize(lean, calibrations, BodyChannel.LEAN);
        TreeMap<LocalDate, double[]> composition = compositionSeries(canonicalWeight, canonicalFat, canonicalLean);

        Map<LocalDate, DailyEnergy> energy = new TreeMap<>();
        for (DailyEnergy row : repository.dailyEnergy(userId, from.minusDays(INTAKE_WINDOW_DAYS - 1),
                to)) {
            energy.put(row.date(), row);
        }
        Map<LocalDate, List<WorkoutSample>> workoutsByDay = new TreeMap<>();
        for (WorkoutSample sample : repository.workouts(userId, from.minusDays(1), to)) {
            workoutsByDay.computeIfAbsent(localDate(sample.startAt()), ignored -> new ArrayList<>())
                    .add(sample);
        }
        return new Context(normalizationReport(calibrations), canonicalWeight, composition,
                energy, workoutsByDay, userId);
    }

    private static RawChannel dailyMedians(List<BodyPoint> points, String metric, boolean fatPercent) {
        Map<String, Map<LocalDate, List<Double>>> values = new HashMap<>();
        for (BodyPoint point : points) {
            if (!metric.equals(point.metric())) {
                continue;
            }
            double value = point.value().doubleValue();
            if (fatPercent && value <= 1) {
                value *= 100; // Apple Health exports percentages as 0–1 ratios.
            }
            if (!Double.isFinite(value) || value <= 0 || (fatPercent && value >= 100)) {
                continue;
            }
            values.computeIfAbsent(point.sourceName(), ignored -> new TreeMap<>())
                    .computeIfAbsent(localDate(point.startAt()), ignored -> new ArrayList<>()).add(value);
        }
        Map<String, Map<LocalDate, Double>> medians = new HashMap<>();
        values.forEach((source, days) -> {
            Map<LocalDate, Double> daily = new TreeMap<>();
            days.forEach((day, samples) -> daily.put(day, median(samples)));
            medians.put(source, daily);
        });
        return new RawChannel(medians);
    }

    /** Tanaka max-heart-rate from the date of birth in the latest export profile. */
    private int maxHeartRate(long userId) {
        String meJson = repository.lastMeInfoJson(userId);
        if (meJson != null) {
            try {
                Map<String, Object> me = objectMapper.readValue(meJson,
                        new TypeReference<Map<String, Object>>() {});
                Object dob = me.get("HKCharacteristicTypeIdentifierDateOfBirth");
                if (dob instanceof String text && text.length() >= 10) {
                    LocalDate birth = LocalDate.parse(text.substring(0, 10), DOB_FORMAT);
                    long age = ChronoUnit.YEARS.between(birth, LocalDate.now(SHANGHAI));
                    return (int) Math.round(208 - 0.7 * Math.clamp(age, 10, 100));
                }
            } catch (RuntimeException ignored) {
                // malformed profile falls back to the default age
            }
        }
        return (int) Math.round(208 - 0.7 * DEFAULT_AGE);
    }

    static LocalDate localDate(Instant time) {
        return LocalDate.ofInstant(time, SHANGHAI);
    }

    // ------------------------------------------------------------------ public analytics

    public Overview overview(long userId, LocalDate today) {
        // Anchor windows on the last day with body data: between exports "today" has nothing.
        var range = repository.bodyRange(userId);
        if (range != null && range.to() != null && range.to().isBefore(today)) {
            today = range.to();
        }
        Context context = prepare(userId, today.minusDays(59), today);
        return overview(context, range, today);
    }

    public Dashboard dashboard(long userId, int days, boolean all) {
        var range = repository.bodyRange(userId);
        LocalDate to = range == null || range.to() == null
                ? LocalDate.now(SHANGHAI) : range.to();
        LocalDate from = all
                ? range == null || range.from() == null ? to : range.from()
                : to.minusDays(days - 1L);
        LocalDate overviewFrom = to.minusDays(59);
        LocalDate contextFrom = from.isBefore(overviewFrom) ? from : overviewFrom;
        Context context = prepare(userId, contextFrom, to);
        return new Dashboard(overview(context, range, to), daily(context, from, to),
                analysis(context, from, to));
    }

    private Overview overview(Context context, FatLossRepository.BodyRange range, LocalDate today) {
        LocalDate from30 = today.minusDays(29);
        List<DailyLedger> ledgers = buildLedgers(context, from30, today);
        Map<LocalDate, double[]> fatMass = context.composition;
        CompositionSnapshot latest = latestSnapshot(fatMass, context.canonicalWeight.size() > 0
                ? lastSource(context.canonicalWeight) : null);
        CompositionSnapshot seven = boundarySnapshot(fatMass, today.minusDays(6), today);
        CompositionSnapshot thirty = boundarySnapshot(fatMass, from30, today);
        return new Overview(latest,
                seven, delta(latest, seven),
                thirty, delta(latest, thirty),
                windowStats(ledgers, today.minusDays(6), today),
                windowStats(ledgers, from30, today),
                context.normalization,
                range == null ? null : range.from(), range == null ? null : range.to());
    }

    public DailyLedgers daily(long userId, LocalDate from, LocalDate to) {
        Context context = prepare(userId, from, to);
        return daily(context, from, to);
    }

    private DailyLedgers daily(Context context, LocalDate from, LocalDate to) {
        return new DailyLedgers(buildLedgers(context, from, to), context.normalization,
                BigDecimal.valueOf(Math.round(context.restingHr())));
    }

    public WorkoutFuelResponse workoutFuel(long userId, LocalDate from, LocalDate to, int limit) {
        Context context = prepare(userId, from, to);
        return workoutFuel(context, from, to, limit);
    }

    private WorkoutFuelResponse workoutFuel(Context context, LocalDate from, LocalDate to, int limit) {
        List<WorkoutFuelItem> items = new ArrayList<>();
        Map<String, FuelSplit> typeSplits = new LinkedHashMap<>();
        Map<String, double[]> typeTotals = new LinkedHashMap<>(); // type -> {kcal, minutes}
        double totalKcal = 0, totalMinutes = 0;
        double fatKcal = 0, carbKcal = 0, proteinKcal = 0;
        List<WorkoutSample> samples = new ArrayList<>();
        context.workouts.forEach((day, daySamples) -> {
            if (!day.isBefore(from) && !day.isAfter(to)) {
                samples.addAll(daySamples);
            }
        });
        samples.sort(Comparator.comparing(WorkoutSample::startAt).reversed());
        long count = 0;
        for (WorkoutSample sample : samples) {
            FuelSplit fuel = fuelSplit(sample, context.restingHr(), context.maxHr());
            if (fuel == null) {
                continue;
            }
            count++;
            double kcal = fuel.fatKcal().doubleValue() + fuel.carbKcal().doubleValue()
                    + fuel.proteinKcal().doubleValue();
            totalKcal += kcal;
            double minutes = sample.durationSec() == null ? 0
                    : sample.durationSec().doubleValue() / 60;
            totalMinutes += minutes;
            fatKcal += fuel.fatKcal().doubleValue();
            carbKcal += fuel.carbKcal().doubleValue();
            proteinKcal += fuel.proteinKcal().doubleValue();
            double[] totals = typeTotals.computeIfAbsent(sample.activityType(),
                    ignored -> new double[2]);
            totals[0] += kcal;
            totals[1] += minutes;
            typeSplits.merge(sample.activityType(), fuel, FatLossService::addFuel);
            if (items.size() < limit) {
                items.add(new WorkoutFuelItem(sample.id(), localDate(sample.startAt()),
                        sample.activityType(), sample.startAt(),
                        (int) Math.round(minutes),
                        BigDecimal.valueOf(Math.round(kcal)),
                        relativeIntensity(sample, context.restingHr(), context.maxHr()),
                        intensityBasis(sample), fuel));
            }
        }
        double fuelTotal = fatKcal + carbKcal + proteinKcal;
        FuelSplit totals = new FuelSplit(scale0(fatKcal), scale0(carbKcal), scale0(proteinKcal),
                scale1(fatKcal / KCAL_PER_G_FAT), scale0(carbKcal / KCAL_PER_G_CARB),
                scale0(proteinKcal / KCAL_PER_G_PROTEIN), share(fatKcal, fuelTotal),
                share(carbKcal, fuelTotal), share(proteinKcal, fuelTotal));
        List<Map<String, Object>> byType = new ArrayList<>();
        typeSplits.entrySet().stream()
                .sorted((left, right) -> Double.compare(typeTotals.get(right.getKey())[0],
                        typeTotals.get(left.getKey())[0]))
                .forEach(entry -> {
                    double[] row = typeTotals.get(entry.getKey());
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("activityType", entry.getKey());
                    item.put("totalKcal", scale0(row[0]));
                    item.put("totalMinutes", scale0(row[1]));
                    item.put("fuel", entry.getValue());
                    byType.add(item);
                });
        return new WorkoutFuelResponse(items,
                new FuelAggregate(scale0(totalKcal), scale0(totalMinutes), count, totals, byType),
                BigDecimal.valueOf(Math.round(context.restingHr())), context.maxHr());
    }

    public Analysis analysis(long userId, LocalDate from, LocalDate to) {
        // Anchor on the last day with body data so recent empty weeks don't dilute the period.
        var range = repository.bodyRange(userId);
        if (range != null && range.to() != null && range.to().isBefore(to)) {
            to = range.to();
            if (to.isBefore(from)) {
                from = to.minusDays(13);
            }
        }
        final LocalDate rangeFrom = from;
        final LocalDate rangeTo = to;
        Context context = prepare(userId, from, to);
        return analysis(context, rangeFrom, rangeTo);
    }

    private Analysis analysis(Context context, LocalDate from, LocalDate to) {
        final LocalDate rangeFrom = from;
        final LocalDate rangeTo = to;
        List<DailyLedger> ledgers = buildLedgers(context, from, to);
        Map<LocalDate, double[]> fatMass = context.composition;

        List<WeeklyPeriod> weeks = new ArrayList<>();
        LocalDate weekStart = from;
        while (!weekStart.isAfter(to)) {
            LocalDate weekEnd = weekStart.plusDays(6).isAfter(to) ? to : weekStart.plusDays(6);
            weeks.add(weekPeriod(weekStart, weekEnd, ledgers, fatMass, context));
            weekStart = weekEnd.plusDays(1);
        }

        double tdeeSum = 0, intakeSum = 0, balanceSum = 0;
        int energyDays = 0, intakeDays = 0;
        for (DailyLedger ledger : ledgers) {
            if (ledger.expenditureKcal() != null) {
                tdeeSum += ledger.expenditureKcal().doubleValue();
                energyDays++;
            }
            if (ledger.estimatedIntakeKcal() != null) {
                intakeSum += ledger.estimatedIntakeKcal().doubleValue();
                balanceSum += ledger.balanceKcal() == null ? 0 : ledger.balanceKcal().doubleValue();
                intakeDays++;
            }
        }
        double recentTdee = 0;
        int recentDays = 0;
        for (DailyLedger ledger : ledgers.subList(Math.max(0, ledgers.size() - 14), ledgers.size())) {
            if (ledger.expenditureKcal() != null) {
                recentTdee += ledger.expenditureKcal().doubleValue();
                recentDays++;
            }
        }

        double[] first = boundaryValues(fatMass, from, to, true);
        double[] last = boundaryValues(fatMass, from, to, false);
        double weightChange = last[0] - first[0];
        double fatMassFirst = first[0] * first[1] / 100;
        double fatMassLast = last[0] * last[1] / 100;
        double fatMassChange = fatMassLast - fatMassFirst;
        double leanChange = (last[0] - fatMassLast) - (first[0] - fatMassFirst);
        double weeklyFatSlope = weeklySlope(fatMass, from, to, true);
        double weeklyLeanSlope = weeklySlope(fatMass, from, to, false);

        WorkoutFuelResponse fuelResponse = workoutFuel(context, from, to, 1);
        FuelAggregate aggregate = fuelResponse.aggregate();

        double fatEnergy = Math.max(0, -fatMassChange) * FAT_KCAL_PER_KG.doubleValue();
        double leanEnergy = Math.max(0, -leanChange) * LEAN_KCAL_PER_KG.doubleValue();
        Double fatShare = fatEnergy + leanEnergy > 0 ? fatEnergy / (fatEnergy + leanEnergy) * 100
                : null;

        long bodyFatDays = fatMass.entrySet().stream()
                .filter(entry -> !entry.getKey().isBefore(rangeFrom)
                        && !entry.getKey().isAfter(rangeTo)
                        && !Double.isNaN(entry.getValue()[1]))
                .count();

        AnalysisSummary summary = new AnalysisSummary(from, to,
                energyDays == 0 ? null : scale0(tdeeSum / energyDays),
                recentDays == 0 ? null : scale0(recentTdee / recentDays),
                intakeDays == 0 ? null : scale0(intakeSum / intakeDays),
                intakeDays == 0 ? null : scale0(balanceSum / intakeDays),
                scale1(weightChange), scale2(fatMassChange), scale2(leanChange),
                scale1(last[1] - first[1]),
                Double.isNaN(weeklyFatSlope) ? null : scale2(weeklyFatSlope),
                Double.isNaN(weeklyLeanSlope) ? null : scale2(weeklyLeanSlope),
                fatShare == null ? null : scale1(fatShare),
                aggregate.totalKcal(), aggregate.totalMinutes(), aggregate.workouts(),
                aggregate.totals(), ledgers.size(), energyDays, intakeDays, bodyFatDays);

        return new Analysis(summary, weeks, context.normalization,
                advice(summary, fatMass, from, to, aggregate));
    }

    // ------------------------------------------------------------------ ledger internals

    List<DailyLedger> buildLedgers(Context context, LocalDate from, LocalDate to) {
        TreeMap<LocalDate, double[]> fatMass = context.composition;
        Map<LocalDate, DailyEnergy> energy = context.energy;
        // 基础代谢＝公式（由稳健平滑去脂体重推算，缓慢变化）；活动消耗优先使用 Apple
        // ActivitySummary 的 Move 总量，再回退到单一来源的活动能耗，避免多个来源重叠求和。
        // 手表自带的静息能耗模型不参与账本。
        Map<LocalDate, BigDecimal> basalByDay = new TreeMap<>();
        Map<LocalDate, Double> expenditureByDay = new TreeMap<>();
        for (LocalDate day = from.minusDays(INTAKE_WINDOW_DAYS - 1); !day.isAfter(to);
                day = day.plusDays(1)) {
            double leanKg = nearestLean(fatMass, day);
            if (Double.isNaN(leanKg)) {
                continue;
            }
            BigDecimal basal = BigDecimal.valueOf(Math.round(
                    KATCH_MCARDLE_INTERCEPT + KATCH_MCARDLE_LEAN_COEFF * leanKg));
            basalByDay.put(day, basal);
            DailyEnergy dayEnergy = energy.get(day);
            if (dayEnergy != null && dayEnergy.activeKcal() != null) {
                BigDecimal active = dayEnergy.activeKcal().setScale(0, RoundingMode.HALF_UP);
                expenditureByDay.put(day, basal.add(active).doubleValue());
            }
        }
        List<DailyLedger> ledgers = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            BigDecimal basal = basalByDay.get(day);
            DailyEnergy dayEnergy = energy.get(day);
            BigDecimal active = dayEnergy == null || dayEnergy.activeKcal() == null ? null
                    : dayEnergy.activeKcal().setScale(0, RoundingMode.HALF_UP);
            BigDecimal expenditure = basal == null || active == null ? null : basal.add(active);
            List<WorkoutSample> dayWorkouts = context.workouts.get(day);
            BigDecimal workoutKcal = null;
            if (dayWorkouts != null) {
                workoutKcal = BigDecimal.ZERO;
                for (WorkoutSample sample : dayWorkouts) {
                    if (sample.activeKcal() != null) {
                        workoutKcal = workoutKcal.add(sample.activeKcal());
                    }
                }
            }
            double[] composition = fatMass.get(day);
            IntakeEstimate estimate = rollingIntake(day, context.canonicalWeight, expenditureByDay);
            ledgers.add(new DailyLedger(day, basal, active, expenditure,
                    workoutKcal == null ? null
                            : workoutKcal.setScale(0, RoundingMode.HALF_UP),
                    dayWorkouts == null ? 0 : dayWorkouts.size(),
                    composition == null || Double.isNaN(composition[0]) ? null : scale1(composition[0]),
                    composition == null || Double.isNaN(composition[1]) ? null : scale1(composition[1]),
                    composition == null || Double.isNaN(composition[2]) ? null : scale1(composition[2]),
                    estimate == null ? null : scale0(estimate.intakeKcal()),
                    estimate == null ? null : scale0(estimate.balanceKcal())));
        }
        return ledgers;
    }

    /** Smoothed lean mass of the day, else the most recent earlier value (floor entry). */
    private static double nearestLean(TreeMap<LocalDate, double[]> series, LocalDate day) {
        var floor = series.floorEntry(day);
        if (floor != null && !Double.isNaN(floor.getValue()[2])) {
            return floor.getValue()[2];
        }
        var ceiling = series.ceilingEntry(day);
        return ceiling == null ? Double.NaN : ceiling.getValue()[2];
    }

    private record IntakeEstimate(double intakeKcal, double balanceKcal) {}

    /** Mean expenditure and robust weight slope over the same trailing 28 calendar days. */
    private static IntakeEstimate rollingIntake(LocalDate anchor, TreeMap<LocalDate, DayValue> weight,
            Map<LocalDate, Double> expenditureByDay) {
        LocalDate windowStart = anchor.minusDays(INTAKE_WINDOW_DAYS - 1);
        List<double[]> points = trendPoints(weight, windowStart, anchor, windowStart);
        if (points.size() < MIN_INTAKE_WEIGHT_DAYS
                || points.getLast()[0] - points.getFirst()[0] < MIN_INTAKE_WEIGHT_SPAN_DAYS) {
            return null;
        }
        double expenditureSum = 0;
        int energyDays = 0;
        for (LocalDate day = windowStart; !day.isAfter(anchor); day = day.plusDays(1)) {
            Double dayExpenditure = expenditureByDay.get(day);
            if (dayExpenditure != null) {
                expenditureSum += dayExpenditure;
                energyDays++;
            }
        }
        if (energyDays < MIN_INTAKE_ENERGY_DAYS) {
            return null;
        }
        double balance = WEIGHT_CHANGE_KCAL_PER_KG * theilSenSlope(points);
        double intake = expenditureSum / energyDays + balance;
        return intake > 0 ? new IntakeEstimate(intake, balance) : null;
    }

    private static double slope(List<double[]> points) {
        double meanX = 0, meanY = 0;
        for (double[] point : points) {
            meanX += point[0];
            meanY += point[1];
        }
        meanX /= points.size();
        meanY /= points.size();
        double numerator = 0, denominator = 0;
        for (double[] point : points) {
            numerator += (point[0] - meanX) * (point[1] - meanY);
            denominator += (point[0] - meanX) * (point[0] - meanX);
        }
        return denominator == 0 ? 0 : numerator / denominator;
    }

    // ------------------------------------------------------------------ fuel split

    double relativeIntensity(WorkoutSample sample, double restingHr, int maxHr) {
        if (sample.avgHeartRate() != null && sample.avgHeartRate().doubleValue() > 60) {
            double reserve = Math.max(1, maxHr - restingHr);
            return Math.clamp((sample.avgHeartRate().doubleValue() - restingHr) / reserve, 0.05, 1);
        }
        if (sample.avgMets() != null && sample.avgMets().doubleValue() > 0) {
            return Math.clamp((sample.avgMets().doubleValue() - 1) / 10, 0.05, 1);
        }
        return TYPE_INTENSITY.getOrDefault(sample.activityType(), 0.5);
    }

    String intensityBasis(WorkoutSample sample) {
        if (sample.avgHeartRate() != null && sample.avgHeartRate().doubleValue() > 60) {
            return "heart-rate";
        }
        return sample.avgMets() != null && sample.avgMets().doubleValue() > 0 ? "mets"
                : "activity-type";
    }

    /** Splits one workout's calories into fat/carb/protein fuel; null when calories are missing. */
    FuelSplit fuelSplit(WorkoutSample sample, double restingHr, int maxHr) {
        BigDecimal kcal = sample.activeKcal();
        if (kcal == null || kcal.doubleValue() <= 0) {
            return null;
        }
        double total = kcal.doubleValue();
        double intensity = relativeIntensity(sample, restingHr, maxHr);
        double fatShare = interpolateFatShare(intensity);
        boolean strength = STRENGTH_TYPES.contains(sample.activityType());
        double minutes = sample.durationSec() == null ? 0 : sample.durationSec().doubleValue() / 60;
        double proteinShare = strength ? 0.06 : minutes > 90 ? 0.05 : minutes > 60 ? 0.04 : 0.02;
        double carbShare = Math.max(0.05, 1 - fatShare - proteinShare);
        double fatKcal = total * fatShare;
        double carbKcal = total * carbShare;
        double proteinKcal = total * proteinShare;
        return new FuelSplit(scale0(fatKcal), scale0(carbKcal), scale0(proteinKcal),
                scale1(fatKcal / KCAL_PER_G_FAT), scale0(carbKcal / KCAL_PER_G_CARB),
                scale0(proteinKcal / KCAL_PER_G_PROTEIN),
                BigDecimal.valueOf(Math.round(fatShare * 100)),
                BigDecimal.valueOf(Math.round(carbShare * 100)),
                BigDecimal.valueOf(Math.round(proteinShare * 100)));
    }

    private static double interpolateFatShare(double hrr) {
        if (hrr <= FAT_CURVE[0][0]) {
            return FAT_CURVE[0][1];
        }
        for (int i = 1; i < FAT_CURVE.length; i++) {
            if (hrr <= FAT_CURVE[i][0]) {
                double span = FAT_CURVE[i][0] - FAT_CURVE[i - 1][0];
                double weight = (hrr - FAT_CURVE[i - 1][0]) / span;
                return FAT_CURVE[i - 1][1] + weight * (FAT_CURVE[i][1] - FAT_CURVE[i - 1][1]);
            }
        }
        return FAT_CURVE[FAT_CURVE.length - 1][1];
    }

    private static FuelSplit addFuel(FuelSplit left, FuelSplit right) {
        double fat = left.fatKcal().doubleValue() + right.fatKcal().doubleValue();
        double carb = left.carbKcal().doubleValue() + right.carbKcal().doubleValue();
        double protein = left.proteinKcal().doubleValue() + right.proteinKcal().doubleValue();
        double total = fat + carb + protein;
        return new FuelSplit(scale0(fat), scale0(carb), scale0(protein),
                left.fatGrams().add(right.fatGrams()), left.carbGrams().add(right.carbGrams()),
                left.proteinGrams().add(right.proteinGrams()),
                share(fat, total), share(carb, total), share(protein, total));
    }

    // ------------------------------------------------------------------ analysis internals

    private WeeklyPeriod weekPeriod(LocalDate from, LocalDate to, List<DailyLedger> ledgers,
            Map<LocalDate, double[]> fatMass, Context context) {
        double tdee = 0, intake = 0, balance = 0;
        int energyDays = 0, intakeDays = 0;
        double workoutKcal = 0, workoutMinutes = 0;
        long workoutCount = 0;
        double fatKcal = 0, carbKcal = 0, proteinKcal = 0;
        for (DailyLedger ledger : ledgers) {
            if (ledger.date().isBefore(from) || ledger.date().isAfter(to)) {
                continue;
            }
            if (ledger.expenditureKcal() != null) {
                tdee += ledger.expenditureKcal().doubleValue();
                energyDays++;
            }
            if (ledger.estimatedIntakeKcal() != null) {
                intake += ledger.estimatedIntakeKcal().doubleValue();
                balance += ledger.balanceKcal() == null ? 0 : ledger.balanceKcal().doubleValue();
                intakeDays++;
            }
            if (ledger.workoutKcal() != null) {
                workoutKcal += ledger.workoutKcal().doubleValue();
            }
            workoutCount += ledger.workoutCount();
            List<WorkoutSample> samples = context.workouts.get(ledger.date());
            if (samples != null) {
                for (WorkoutSample sample : samples) {
                    FuelSplit fuel = fuelSplit(sample, context.restingHr(), context.maxHr());
                    if (fuel == null) {
                        continue;
                    }
                    fatKcal += fuel.fatKcal().doubleValue();
                    carbKcal += fuel.carbKcal().doubleValue();
                    proteinKcal += fuel.proteinKcal().doubleValue();
                    workoutMinutes += sample.durationSec() == null ? 0
                            : sample.durationSec().doubleValue() / 60;
                }
            }
        }
        double[] first = boundaryValues(fatMass, from, to, true);
        double[] last = boundaryValues(fatMass, from, to, false);
        double fatMassFirst = first[0] * first[1] / 100;
        double fatMassLast = last[0] * last[1] / 100;
        double total = fatKcal + carbKcal + proteinKcal;
        return new WeeklyPeriod(from, to,
                energyDays == 0 ? null : scale0(tdee / energyDays),
                intakeDays == 0 ? null : scale0(intake / intakeDays),
                intakeDays == 0 ? null : scale0(balance / intakeDays),
                Double.isNaN(first[0]) ? null : scale1(first[0]),
                Double.isNaN(last[0]) ? null : scale1(last[0]),
                Double.isNaN(first[1]) ? null : scale1(first[1]),
                Double.isNaN(last[1]) ? null : scale1(last[1]),
                Double.isNaN(first[0]) || Double.isNaN(last[0]) ? null
                        : scale2(fatMassLast - fatMassFirst),
                Double.isNaN(first[0]) || Double.isNaN(last[0]) ? null
                        : scale2((last[0] - fatMassLast) - (first[0] - fatMassFirst)),
                scale0(workoutKcal), scale0(workoutMinutes), workoutCount,
                new FuelSplit(scale0(fatKcal), scale0(carbKcal), scale0(proteinKcal),
                        scale1(fatKcal / KCAL_PER_G_FAT), scale0(carbKcal / KCAL_PER_G_CARB),
                        scale0(proteinKcal / KCAL_PER_G_PROTEIN),
                        total > 0 ? BigDecimal.valueOf(Math.round(fatKcal / total * 100)) : null,
                        total > 0 ? BigDecimal.valueOf(Math.round(carbKcal / total * 100)) : null,
                        total > 0 ? BigDecimal.valueOf(Math.round(proteinKcal / total * 100)) : null));
    }

    private List<Advice> advice(AnalysisSummary summary, Map<LocalDate, double[]> fatMass,
            LocalDate from, LocalDate to, FuelAggregate aggregate) {
        List<Advice> result = new ArrayList<>();
        double[] last = boundaryValues(fatMass, from, to, false);
        if (summary.energyDays() == 0) {
            result.add(new Advice("info", "数据不足",
                    "还没有足够的基础/活动能耗记录，先佩戴 Apple Watch 并同步几天数据再来分析。"));
            return result;
        }
        double tdee = summary.maintenanceTdeeKcal() == null ? 0
                : summary.maintenanceTdeeKcal().doubleValue();
        if (summary.avgBalanceKcal() != null) {
            double balance = summary.avgBalanceKcal().doubleValue();
            if (balance > 150) {
                double cut = Math.min(700, Math.max(300, balance + 200));
                result.add(new Advice("warn", "热量长期盈余",
                        "区间内日均热量盈余约 %s kcal：估计摄入高于总消耗，这是减脂不显著的直接原因。建议把每日摄入压到 TDEE−%d kcal（约 %s kcal）。"
                                .formatted(scale0(balance), (int) cut, scale0(tdee - cut))));
            } else if (balance < -700) {
                result.add(new Advice("warn", "缺口偏大",
                        "日均缺口约 %s kcal，明显超过安全线，容易掉肌肉并压低代谢。建议回落到 TDEE−300~500 kcal。"
                                .formatted(scale0(Math.abs(balance)))));
            } else if (balance < -100) {
                result.add(new Advice("good", "热量缺口合适",
                        "日均缺口约 %s kcal，处于推荐的 300~500 kcal 区间，坚持下去体脂会稳步下降。"
                                .formatted(scale0(Math.abs(balance)))));
            } else {
                result.add(new Advice("warn", "热量基本持平",
                        "日均热量接近收支平衡（%s kcal）。运动量充足体重却不降，说明饮食把运动消耗吃了回去——重点不是加练，而是管理摄入。"
                                .formatted(scale0(balance))));
            }
        }
        double weeklyLean = summary.weeklyLeanSlopeKg() == null ? Double.NaN
                : summary.weeklyLeanSlopeKg().doubleValue();
        double weeklyFat = summary.weeklyFatMassSlopeKg() == null ? Double.NaN
                : summary.weeklyFatMassSlopeKg().doubleValue();
        if (!Double.isNaN(weeklyLean) && weeklyLean < -0.15 && !Double.isNaN(weeklyFat)
                && weeklyFat < 0) {
            result.add(new Advice("alert", "减脂同时丢失肌肉",
                    "去脂体重以约 %s kg/周的速度下降。有氧占比偏高或蛋白质不足时会优先掉肌肉：把蛋白质提到 1.6~2.2 g/kg 体重，每周安排 2~3 次力量训练，有氧多留在 Zone 2。"
                            .formatted(scale2(Math.abs(weeklyLean)))));
        } else if (!Double.isNaN(weeklyLean) && weeklyLean >= 0 && !Double.isNaN(weeklyFat)
                && weeklyFat < 0) {
            result.add(new Advice("good", "肌肉保持良好",
                    "减脂期间去脂体重稳定（%s kg/周）而脂肪在下降，这是最理想的纯减脂状态，继续保持力量训练和蛋白质摄入。"
                            .formatted(scale2(weeklyLean))));
        }
        if (aggregate.workouts() > 0 && aggregate.totals().fatShare() != null
                && aggregate.totals().proteinShare() != null) {
            int fatShare = aggregate.totals().fatShare().intValue();
            if (fatShare < 30) {
                result.add(new Advice("info", "运动强度偏高，脂肪供能占比低",
                        "运动消耗中脂肪供能仅约 %d%%。高强度训练主要消耗糖原，对总赤字依然有效；若想最大化脂肪氧化，可把部分训练换成 Zone 2 有氧（能边运动边完整说话的强度）。"
                                .formatted(fatShare)));
            } else {
                result.add(new Advice("good", "脂肪供能结构健康",
                        "运动消耗中脂肪供能约 %d%%，强度结构合理；配合热量缺口，脂肪动员效率较高。"
                                .formatted(fatShare)));
            }
            double proteinGrams = aggregate.totals().proteinGrams() == null ? 0
                    : aggregate.totals().proteinGrams().doubleValue();
            if (proteinGrams > 0) {
                result.add(new Advice("info", "运动蛋白供能拆解",
                        "区间内运动供能中蛋白质约 %s g（占比 %s%%），这是运动中不可避免的氨基酸氧化；力量训练日把它当作必须补回的份额，练后 2 小时内补 25~40 g 优质蛋白。"
                                .formatted(scale0(proteinGrams),
                                        aggregate.totals().proteinShare())));
            }
        }
        if (!Double.isNaN(last[2])) {
            result.add(new Advice("info", "蛋白质目标",
                    "按当前去脂体重 %s kg，蛋白质建议每日 %s~%s g（1.6~2.2 g/kg 去脂体重），既保护肌肉又增强饱腹感。"
                            .formatted(scale1(last[2]), scale0(last[2] * 1.6), scale0(last[2] * 2.2))));
        }
        double targetDeficit = Math.min(500, Math.max(300, tdee * 0.2));
        result.add(new Advice("info", "建议摄入目标",
                "按近期维持热量 TDEE ≈ %s kcal/日，建议目标摄入 %s kcal/日（缺口 %d kcal），预计每周减脂约 %s kg。"
                        .formatted(scale0(tdee), scale0(tdee - targetDeficit), (int) targetDeficit,
                                scale2(targetDeficit * 7 / FAT_KCAL_PER_KG.doubleValue()))));
        if (summary.bodyFatDays() < summary.analysisDays() / 3.0) {
            result.add(new Advice("info", "体脂数据偏稀",
                    "区间内仅 %d 天有体脂测量，体成分趋势的置信度下降。建议每天固定时间（晨起空腹）用同一台体脂秤测量。"
                            .formatted(summary.bodyFatDays())));
        }
        return result;
    }

    // ------------------------------------------------------------------ helpers

    private WindowStats windowStats(List<DailyLedger> ledgers, LocalDate from, LocalDate to) {
        double tdee = 0, intake = 0, balance = 0, workout = 0;
        int energyDays = 0, intakeDays = 0;
        for (DailyLedger ledger : ledgers) {
            if (ledger.date().isBefore(from) || ledger.date().isAfter(to)) {
                continue;
            }
            if (ledger.expenditureKcal() != null) {
                tdee += ledger.expenditureKcal().doubleValue();
                energyDays++;
            }
            if (ledger.estimatedIntakeKcal() != null) {
                intake += ledger.estimatedIntakeKcal().doubleValue();
                balance += ledger.balanceKcal() == null ? 0 : ledger.balanceKcal().doubleValue();
                intakeDays++;
            }
            if (ledger.workoutKcal() != null) {
                workout += ledger.workoutKcal().doubleValue();
            }
        }
        return new WindowStats(
                energyDays == 0 ? null : scale0(tdee / energyDays),
                intakeDays == 0 ? null : scale0(intake / intakeDays),
                intakeDays == 0 ? null : scale0(balance / intakeDays),
                workout == 0 ? null : scale0(workout), energyDays, intakeDays);
    }

    private static String lastSource(Map<LocalDate, DayValue> channel) {
        DayValue last = null;
        for (DayValue value : channel.values()) {
            last = value;
        }
        return last == null ? null : last.source();
    }

    private static CompositionSnapshot snapshot(LocalDate day, double[] values, String source) {
        return new CompositionSnapshot(day,
                Double.isNaN(values[0]) ? null : scale1(values[0]),
                Double.isNaN(values[1]) ? null : scale1(values[1]),
                Double.isNaN(values[2]) ? null : scale1(values[2]),
                source, null);
    }

    private static CompositionSnapshot latestSnapshot(Map<LocalDate, double[]> fatMass,
            String source) {
        LocalDate lastDay = null;
        for (var entry : fatMass.entrySet()) {
            if (!Double.isNaN(entry.getValue()[0]) || !Double.isNaN(entry.getValue()[1])) {
                lastDay = entry.getKey();
            }
        }
        return lastDay == null ? null : snapshot(lastDay, fatMass.get(lastDay), source);
    }

    private static CompositionSnapshot boundarySnapshot(Map<LocalDate, double[]> fatMass,
            LocalDate from, LocalDate to) {
        for (var entry : fatMass.entrySet()) {
            if (!entry.getKey().isBefore(from) && !entry.getKey().isAfter(to)) {
                return snapshot(entry.getKey(), entry.getValue(), null);
            }
        }
        return null;
    }

    /** {weight, fatPct, lean} at the window boundary; NaN array when nothing usable exists. */
    private static double[] boundaryValues(Map<LocalDate, double[]> fatMass, LocalDate from,
            LocalDate to, boolean first) {
        double[] result = {Double.NaN, Double.NaN, Double.NaN};
        for (var entry : fatMass.entrySet()) {
            if (!entry.getKey().isBefore(from) && !entry.getKey().isAfter(to)
                    && !Double.isNaN(entry.getValue()[0]) && !Double.isNaN(entry.getValue()[1])) {
                result = entry.getValue();
                if (first) {
                    return result;
                }
            }
        }
        return result;
    }

    private static CompositionDelta delta(CompositionSnapshot latest, CompositionSnapshot before) {
        if (latest == null || before == null) {
            return null;
        }
        return new CompositionDelta(
                latest.weightKg() == null || before.weightKg() == null ? null
                        : scale1(latest.weightKg().doubleValue() - before.weightKg().doubleValue()),
                latest.fatPct() == null || before.fatPct() == null ? null
                        : scale1(latest.fatPct().doubleValue() - before.fatPct().doubleValue()),
                latest.leanKg() == null || before.leanKg() == null ? null
                        : scale1(latest.leanKg().doubleValue() - before.leanKg().doubleValue()));
    }

    /** Weekly slope (kg/week) of fat mass or lean mass over the canonical series. */
    private double weeklySlope(Map<LocalDate, double[]> fatMass, LocalDate from, LocalDate to,
            boolean fatChannel) {
        List<double[]> points = new ArrayList<>();
        long base = from.toEpochDay();
        long usable = fatMass.entrySet().stream()
                .filter(entry -> !entry.getKey().isBefore(from) && !entry.getKey().isAfter(to)
                        && !Double.isNaN(entry.getValue()[0]) && !Double.isNaN(entry.getValue()[1]))
                .count();
        for (var entry : fatMass.entrySet()) {
            double weight = entry.getValue()[0];
            double fatPct = entry.getValue()[1];
            if (entry.getKey().isBefore(from) || entry.getKey().isAfter(to)
                    || Double.isNaN(weight) || Double.isNaN(fatPct)) {
                continue;
            }
            double value = fatChannel ? weight * fatPct / 100 : weight * (1 - fatPct / 100);
            points.add(new double[] {entry.getKey().toEpochDay() - base, value});
        }
        if (usable < 5) {
            return Double.NaN;
        }
        return slope(points) * 7;
    }

    private static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(Comparator.naturalOrder());
        int middle = sorted.size() / 2;
        return sorted.size() % 2 == 1 ? sorted.get(middle)
                : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
    }

    private static BigDecimal scale0(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return null;
        }
        return BigDecimal.valueOf(value).setScale(0, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale1(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return null;
        }
        return BigDecimal.valueOf(value).setScale(1, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale2(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return null;
        }
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal share(double part, double total) {
        return total <= 0 ? null : BigDecimal.valueOf(Math.round(part / total * 100));
    }
}
