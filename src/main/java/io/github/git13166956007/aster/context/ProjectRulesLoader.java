package io.github.git13166956007.aster.context;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Auto-discovers workspace instruction files (ASTER.md, AGENTS.md, CLAUDE.md, .aster/rules/*.md). */
public final class ProjectRulesLoader {
    public static final int MAX_TOTAL_BYTES = 16_384;
    private static final List<String> ROOT_RULE_FILES = List.of("ASTER.md", "AGENTS.md", "CLAUDE.md");

    private ProjectRulesLoader() {}

    public record RuleEntry(String path, String scope, int sizeBytes, String content, boolean truncated) {}

    public static List<RuleEntry> discover(Path workspaceRoot) {
        if (workspaceRoot == null || !Files.isDirectory(workspaceRoot)) {
            return List.of();
        }
        Path canonicalRoot;
        try {
            canonicalRoot = workspaceRoot.toRealPath();
        } catch (IOException ignored) {
            return List.of();
        }

        List<RuleEntry> entries = new ArrayList<>();
        int remaining = MAX_TOTAL_BYTES;

        for (String fileName : ROOT_RULE_FILES) {
            if (remaining <= 0) break;
            Path candidate = canonicalRoot.resolve(fileName);
            RuleEntry entry = readRuleEntry(canonicalRoot, candidate, fileName, remaining);
            if (entry != null) {
                entries.add(entry);
                remaining = Math.max(0, remaining - entry.sizeBytes());
            }
        }

        Path rulesDir = canonicalRoot.resolve(".aster").resolve("rules");
        if (remaining > 0 && Files.isDirectory(rulesDir) && !Files.isSymbolicLink(rulesDir)) {
            List<Path> ruleFiles = new ArrayList<>();
            try (Stream<Path> stream = Files.list(rulesDir)) {
                stream.filter(p -> p.getFileName().toString().endsWith(".md"))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                        .forEach(ruleFiles::add);
            } catch (IOException ignored) {
                // Skip unreadable rules directory.
            }
            for (Path ruleFile : ruleFiles) {
                if (remaining <= 0) break;
                String label = ".aster/rules/" + ruleFile.getFileName();
                RuleEntry entry = readRuleEntry(canonicalRoot, ruleFile, label, remaining);
                if (entry != null) {
                    entries.add(entry);
                    remaining = Math.max(0, remaining - entry.sizeBytes());
                }
            }
        }

        return List.copyOf(entries);
    }

    public static String load(Path workspaceRoot) {
        List<RuleEntry> entries = discover(workspaceRoot);
        if (entries.isEmpty()) {
            return "";
        }
        StringBuilder sections = new StringBuilder();
        for (RuleEntry entry : entries) {
            if (!sections.isEmpty()) {
                sections.append("\n\n");
            }
            sections.append("### ").append(entry.path());
            if (entry.scope() != null && !entry.scope().isBlank()) {
                sections.append(" (scope: ").append(entry.scope()).append(')');
            }
            sections.append('\n').append(entry.content());
            if (entry.truncated()) {
                sections.append("\n...[truncated]");
            }
        }
        return "\n\nProject rules (auto-loaded from workspace):\n" + sections;
    }

    private static RuleEntry readRuleEntry(Path canonicalRoot, Path candidate, String label, int remaining) {
        try {
            if (!Files.isRegularFile(candidate) || Files.isSymbolicLink(candidate)) {
                return null;
            }
            Path realFile = candidate.toRealPath();
            if (!realFile.startsWith(canonicalRoot)) {
                return null;
            }
            String raw = Files.readString(realFile, StandardCharsets.UTF_8);
            ParsedRule parsed = parseFrontmatter(raw);
            String body = parsed.body().trim();
            if (body.isEmpty()) {
                return null;
            }
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            boolean truncated = bytes.length > remaining;
            String content = truncated ? truncateUtf8(body, remaining) : body;
            int sizeBytes = content.getBytes(StandardCharsets.UTF_8).length;
            return new RuleEntry(label, parsed.scope(), sizeBytes, content, truncated);
        } catch (IOException ignored) {
            return null;
        }
    }

    private record ParsedRule(String scope, String body) {}

    private static ParsedRule parseFrontmatter(String raw) {
        if (raw == null) return new ParsedRule(null, "");
        String normalized = raw.replace("\r\n", "\n");
        if (!normalized.startsWith("---\n")) {
            return new ParsedRule(null, raw);
        }
        int end = normalized.indexOf("\n---\n", 4);
        if (end < 0) {
            return new ParsedRule(null, raw);
        }
        String header = normalized.substring(4, end);
        String body = normalized.substring(end + 5);
        List<String> scopes = new ArrayList<>();
        for (String line : header.split("\n")) {
            String trimmed = line.trim();
            String lower = trimmed.toLowerCase(Locale.ROOT);
            if (lower.startsWith("globs:") || lower.startsWith("paths:")) {
                String value = trimmed.substring(trimmed.indexOf(':') + 1).trim();
                value = value.replaceAll("^[\"']|[\"']$", "").trim();
                if (!value.isEmpty()) {
                    scopes.add(value);
                }
            }
        }
        String scope = scopes.isEmpty() ? null : String.join(", ", scopes);
        return new ParsedRule(scope, body);
    }

    private static String truncateUtf8(String text, int maxBytes) {
        if (maxBytes <= 0) return "";
        int end = text.length();
        while (end > 0 && text.substring(0, end).getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            end = Math.max(0, end - 32);
        }
        return text.substring(0, end);
    }
}
