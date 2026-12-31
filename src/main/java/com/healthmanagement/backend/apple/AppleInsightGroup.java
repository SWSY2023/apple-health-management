package com.healthmanagement.backend.apple;

import com.healthmanagement.backend.health.HealthValidationException;

import java.util.List;

enum AppleInsightGroup {
    HEART(
            metric("HeartRate", "count/min"),
            metric("RestingHeartRate", "count/min"),
            metric("WalkingHeartRateAverage", "count/min"),
            metric("HeartRateVariabilitySDNN", "ms"),
            metric("HeartRateRecoveryOneMinute", "count/min"),
            metric("VO2Max", "mL/min·kg"),
            metric("RespiratoryRate", "count/min"),
            metric("AppleSleepingWristTemperature", "degC")),
    MOBILITY(
            metric("WalkingSpeed", "km/hr"),
            metric("WalkingStepLength", "cm"),
            metric("WalkingDoubleSupportPercentage", "%"),
            metric("WalkingAsymmetryPercentage", "%"),
            metric("AppleWalkingSteadiness", "%"),
            metric("SixMinuteWalkTestDistance", "m"),
            metric("StairAscentSpeed", "m/s"),
            metric("StairDescentSpeed", "m/s")),
    RUNNING(
            metric("RunningSpeed", "km/hr"),
            metric("RunningPower", "W"),
            metric("RunningGroundContactTime", "ms"),
            metric("RunningStrideLength", "m"),
            metric("RunningVerticalOscillation", "cm")),
    HEARING(
            metric("EnvironmentalAudioExposure", "dBASPL"),
            metric("HeadphoneAudioExposure", "dBASPL"));

    private final List<Metric> metrics;

    AppleInsightGroup(Metric... metrics) {
        this.metrics = List.of(metrics);
    }

    List<Metric> metrics() {
        return metrics;
    }

    static AppleInsightGroup parse(String group) {
        return switch (group) {
            case "heart" -> HEART;
            case "mobility" -> MOBILITY;
            case "running" -> RUNNING;
            case "hearing" -> HEARING;
            default -> throw new HealthValidationException("group must be heart, mobility, running or hearing");
        };
    }

    private static Metric metric(String identifier, String unit) {
        return new Metric("HKQuantityTypeIdentifier" + identifier, unit);
    }

    record Metric(String type, String unit) {}
}
