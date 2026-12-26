package io.github.git13166956007.aster.context;

import java.time.Instant;
import java.util.Locale;

public record ConversationInfo(String id, String title, int messageCount,
                               Instant createdAt, Instant updatedAt, String workspaceId,
                               String ownerUserId, String visibility) {
    public static final String VISIBILITY_PRIVATE = "PRIVATE";
    public static final String VISIBILITY_WORKSPACE = "WORKSPACE";
    public static final String VISIBILITY_TENANT = "TENANT";

    public ConversationInfo(String id, String title, int messageCount,
                            Instant createdAt, Instant updatedAt) {
        this(id, title, messageCount, createdAt, updatedAt, null, null, VISIBILITY_WORKSPACE);
    }

    public ConversationInfo(String id, String title, int messageCount,
                            Instant createdAt, Instant updatedAt, String workspaceId) {
        this(id, title, messageCount, createdAt, updatedAt, workspaceId, null, VISIBILITY_WORKSPACE);
    }

    public ConversationInfo {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("conversation id must not be blank");
        if (title == null || title.isBlank()) throw new IllegalArgumentException("conversation title must not be blank");
        if (messageCount < 0) throw new IllegalArgumentException("messageCount must not be negative");
        if (createdAt == null || updatedAt == null) throw new IllegalArgumentException("conversation timestamps are required");
        visibility = normalizeVisibility(visibility);
    }

    public static String normalizeVisibility(String value) {
        if (value == null || value.isBlank()) return VISIBILITY_WORKSPACE;
        String upper = value.trim().toUpperCase(Locale.ROOT);
        if (VISIBILITY_PRIVATE.equals(upper) || VISIBILITY_WORKSPACE.equals(upper) || VISIBILITY_TENANT.equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("visibility must be PRIVATE, WORKSPACE, or TENANT");
    }
}
