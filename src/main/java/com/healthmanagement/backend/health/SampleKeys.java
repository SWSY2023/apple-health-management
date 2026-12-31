package com.healthmanagement.backend.health;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;

/** Stable sample keys for {@code health_samples}; same scheme the phone-upload API used. */
public final class SampleKeys {
    private SampleKeys() {}

    public static String forSample(String source, String metricApiValue, String sampleId, Instant measuredAt) {
        // Length-prefixed fields avoid ambiguous keys when sources or IDs contain separators.
        String identity = sampleId == null ? "time:" + measuredAt : "id:" + sampleId;
        return sha256(framed(source) + framed(metricApiValue) + framed(identity));
    }

    private static String framed(String value) {
        return value.length() + ":" + value;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
