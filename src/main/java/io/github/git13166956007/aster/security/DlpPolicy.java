package io.github.git13166956007.aster.security;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/** Per-tenant Data Loss Prevention policy applied to model inputs and tool outputs. */
public record DlpPolicy(
        String tenantId,
        String mode,
        boolean detectSecrets,
        boolean detectPii,
        List<String> customPatterns,
        Instant updatedAt
) {
    public static final String MODE_OFF = "OFF";
    public static final String MODE_REDACT = "REDACT";
    public static final String MODE_BLOCK = "BLOCK";

    public DlpPolicy {
        if (tenantId == null || tenantId.isBlank()) tenantId = "default";
        mode = normalizeMode(mode);
        customPatterns = customPatterns == null ? List.of() : List.copyOf(customPatterns);
        if (updatedAt == null) updatedAt = Instant.now();
    }

    public static DlpPolicy defaults(String tenantId) {
        return new DlpPolicy(tenantId, MODE_OFF, true, true, List.of(), Instant.now());
    }

    public static String normalizeMode(String value) {
        if (value == null || value.isBlank()) return MODE_OFF;
        String upper = value.trim().toUpperCase(Locale.ROOT);
        if (MODE_OFF.equals(upper) || MODE_REDACT.equals(upper) || MODE_BLOCK.equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("DLP mode must be OFF, REDACT, or BLOCK");
    }
}
