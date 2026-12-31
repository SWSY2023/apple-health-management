package com.healthmanagement.backend.apple;

import java.time.Instant;
import java.util.Map;

public final class AppleDtos {
    private AppleDtos() {}

    public record ImportRunView(
            long id,
            String fileName,
            long fileSizeBytes,
            Instant exportDate,
            String status,
            String errorMessage,
            Map<String, Object> counts,
            Map<String, Object> meInfo,
            Instant startedAt,
            Instant finishedAt) {}
}
