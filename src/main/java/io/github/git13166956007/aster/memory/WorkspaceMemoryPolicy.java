package io.github.git13166956007.aster.memory;

import java.util.Locale;
import java.util.regex.Pattern;

/** Conservative validation for facts that may be written to MEMORY.md. */
public final class WorkspaceMemoryPolicy {
    private static final Pattern SENSITIVE = Pattern.compile(
            "(?is).*(?:sk-|api[_ -]?key\\s*[:=]|password\\s*[:=]|secret\\s*[:=]|"
                    + "authorization\\s*[:=]|bearer\\s+[a-z0-9._-]{8,}|-----BEGIN [A-Z ]*PRIVATE KEY-----).*");
    private static final Pattern TRANSIENT = Pattern.compile(
            "(?is).*(?:temporary task|for this turn|this session only|临时任务|本次会话|仅此次|"
                    + "step\\s+\\d+\\s*:\\s*(?:todo|in progress)).*");

    private WorkspaceMemoryPolicy() {
    }

    public static boolean acceptable(String content) {
        if (content == null || content.isBlank() || content.length() > 2000) return false;
        String normalized = content.trim();
        if (SENSITIVE.matcher(normalized).matches()) return false;
        if (TRANSIENT.matcher(normalized).matches()) return false;
        return true;
    }

    public static String normalize(String content) {
        return content == null ? "" : content.trim().replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }
}
