package io.github.git13166956007.aster.model;

import java.time.Instant;

record ModelUsageData(
        String modelId,
        long requestCount,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        double estimatedCostUsd,
        Instant lastUsedAt,
        long cachedPromptTokens) {
    ModelUsageData(String modelId, long requestCount, long promptTokens, long completionTokens,
                   long totalTokens, double estimatedCostUsd, Instant lastUsedAt) {
        this(modelId, requestCount, promptTokens, completionTokens, totalTokens, estimatedCostUsd, lastUsedAt, 0);
    }
}
