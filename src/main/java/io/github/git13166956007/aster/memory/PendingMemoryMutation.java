package io.github.git13166956007.aster.memory;

import java.time.Instant;

/** A durable intent to bring a workspace document into line with committed metadata. */
public record PendingMemoryMutation(String operationId, String tenantId, String workspaceId, long memoryId,
                                    String action, String content, String expectedContent,
                                    double importance, Instant createdAt) {
}
