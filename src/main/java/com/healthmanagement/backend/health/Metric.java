package com.healthmanagement.backend.health;

public enum Metric {
    BODY_WEIGHT("bodyWeight"),
    BODY_FAT_PERCENTAGE("bodyFatPercentage");

    private final String apiValue;

    Metric(String apiValue) {
        this.apiValue = apiValue;
    }

    public String apiValue() {
        return apiValue;
    }

    public static Metric fromApiValue(String value) {
        for (Metric metric : values()) {
            if (metric.apiValue.equals(value)) {
                return metric;
            }
        }
        throw new HealthValidationException("metric must be bodyWeight or bodyFatPercentage");
    }
}
