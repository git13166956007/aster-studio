package io.github.git13166956007.aster.agent;

import java.time.Instant;

public record SubAgentSession(
        String id,
        String tenantId,
        String profileId,
        String conversationId,
        SubAgentSessionStatus status,
        Instant createdAt,
        Instant updatedAt) {
    static SubAgentSession from(SubAgentSessionData data) {
        return new SubAgentSession(data.id(), data.tenantId(), data.profileId(), data.conversationId(), data.status(),
                data.createdAt(), data.updatedAt());
    }
}
