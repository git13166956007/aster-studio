package io.github.git13166956007.aster.model;

import java.time.Instant;

public record ModelUsage(
        String modelId,
        long requestCount,
        long promptTokens,
        long completionTokens,
        long totalTokens,
        double estimatedCostUsd,
        Instant lastUsedAt,
        long cachedPromptTokens) {
    public ModelUsage(String modelId, long requestCount, long promptTokens, long completionTokens,
                      long totalTokens, double estimatedCostUsd, Instant lastUsedAt) {
        this(modelId, requestCount, promptTokens, completionTokens, totalTokens, estimatedCostUsd, lastUsedAt, 0);
    }

    public static ModelUsage unknown(String modelId) {
        return new ModelUsage(modelId, 0, 0, 0, 0, 0, null, 0);
    }

    static ModelUsage from(ModelUsageData data) {
        return new ModelUsage(data.modelId(), data.requestCount(), data.promptTokens(), data.completionTokens(),
                data.totalTokens(), data.estimatedCostUsd(), data.lastUsedAt(), data.cachedPromptTokens());
    }
}
