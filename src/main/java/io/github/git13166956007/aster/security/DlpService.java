package io.github.git13166956007.aster.security;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** Inspects outbound prompts and tool outputs against a tenant's DLP policy. */
public final class DlpService {
    private static final int MAX_CUSTOM_PATTERNS = 20;
    private static final int MAX_PATTERN_LENGTH = 256;

    private static final List<NamedPattern> SECRET_PATTERNS = List.of(
            new NamedPattern("PEM_PRIVATE_KEY", Pattern.compile("-----BEGIN (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----[\\s\\S]*?-----END (?:RSA |EC |OPENSSH |DSA )?PRIVATE KEY-----")),
            new NamedPattern("AWS_ACCESS_KEY", Pattern.compile("\\bAKIA[0-9A-Z]{16}\\b")),
            new NamedPattern("API_KEY", Pattern.compile("\\b(?:sk|xai|ghp|gho|glpat)-[A-Za-z0-9_-]{16,}\\b"))
    );

    private static final List<NamedPattern> PII_PATTERNS = List.of(
            new NamedPattern("CN_ID_CARD", Pattern.compile("(?<!\\d)[1-9]\\d{5}(?:19|20)\\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\\d|3[01])\\d{3}[0-9Xx](?!\\d)")),
            new NamedPattern("CN_MOBILE", Pattern.compile("(?<!\\d)1[3-9]\\d{9}(?!\\d)")),
            new NamedPattern("EMAIL", Pattern.compile("\\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}\\b")),
            new NamedPattern("BANK_CARD", Pattern.compile("(?<!\\d)(?:62|4\\d|5[1-5])\\d{14,17}(?!\\d)"))
    );

    private final DlpPolicyStore store;

    public DlpService(DlpPolicyStore store) {
        this.store = store;
    }

    public DlpPolicy getPolicy(String tenantId) {
        String key = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        DlpPolicy found = store.find(key);
        return found == null ? DlpPolicy.defaults(key) : found;
    }

    public DlpPolicy updatePolicy(String tenantId, DlpPolicy incoming) {
        String key = tenantId == null || tenantId.isBlank() ? "default" : tenantId;
        List<String> validated = validateCustomPatterns(incoming.customPatterns());
        DlpPolicy saved = new DlpPolicy(
                key,
                incoming.mode(),
                incoming.detectSecrets(),
                incoming.detectPii(),
                validated,
                Instant.now());
        store.save(saved);
        return saved;
    }

    public DlpResult inspect(String tenantId, String text) {
        if (text == null || text.isEmpty()) {
            return new DlpResult(false, false, text, List.of());
        }
        DlpPolicy policy = getPolicy(tenantId);
        if (DlpPolicy.MODE_OFF.equals(policy.mode())) {
            return new DlpResult(false, false, text, List.of());
        }
        Set<String> matched = new LinkedHashSet<>();
        String sanitized = text;
        if (policy.detectSecrets()) {
            for (NamedPattern np : SECRET_PATTERNS) {
                sanitized = apply(np, sanitized, policy.mode(), matched);
            }
        }
        if (policy.detectPii()) {
            for (NamedPattern np : PII_PATTERNS) {
                sanitized = apply(np, sanitized, policy.mode(), matched);
            }
        }
        for (int i = 0; i < policy.customPatterns().size(); i++) {
            String raw = policy.customPatterns().get(i);
            if (raw == null || raw.isBlank()) continue;
            try {
                Pattern pattern = Pattern.compile(raw);
                sanitized = apply(new NamedPattern("CUSTOM_" + (i + 1), pattern), sanitized, policy.mode(), matched);
            } catch (PatternSyntaxException ignored) {
                // Invalid patterns are rejected on save; skip defensively here.
            }
        }
        if (matched.isEmpty()) {
            return new DlpResult(false, false, text, List.of());
        }
        boolean blocked = DlpPolicy.MODE_BLOCK.equals(policy.mode());
        boolean modified = !blocked && !sanitized.equals(text);
        return new DlpResult(blocked, modified, blocked ? text : sanitized, List.copyOf(matched));
    }

    private static String apply(NamedPattern np, String input, String mode, Set<String> matched) {
        Matcher matcher = np.pattern().matcher(input);
        if (!matcher.find()) return input;
        matched.add(np.category());
        if (DlpPolicy.MODE_BLOCK.equals(mode)) return input;
        return matcher.replaceAll("[REDACTED:" + np.category() + "]");
    }

    public static List<String> validateCustomPatterns(List<String> patterns) {
        if (patterns == null || patterns.isEmpty()) return List.of();
        if (patterns.size() > MAX_CUSTOM_PATTERNS) {
            throw new IllegalArgumentException("customPatterns cannot exceed " + MAX_CUSTOM_PATTERNS + " entries");
        }
        List<String> result = new ArrayList<>();
        for (String raw : patterns) {
            if (raw == null || raw.isBlank()) continue;
            String trimmed = raw.trim();
            if (trimmed.length() > MAX_PATTERN_LENGTH) {
                throw new IllegalArgumentException("custom pattern exceeds " + MAX_PATTERN_LENGTH + " characters");
            }
            try {
                Pattern.compile(trimmed);
            } catch (PatternSyntaxException e) {
                throw new IllegalArgumentException("invalid regex pattern: " + trimmed, e);
            }
            result.add(trimmed);
        }
        return List.copyOf(result);
    }

    private record NamedPattern(String category, Pattern pattern) {}

    public record DlpResult(boolean blocked, boolean modified, String sanitizedText, List<String> matchedCategories) {}
}
