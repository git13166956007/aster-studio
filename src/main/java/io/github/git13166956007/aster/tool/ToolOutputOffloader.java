package io.github.git13166956007.aster.tool;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/** Offloads oversized tool outputs to disk and returns a bounded head/tail preview to the model. */
public final class ToolOutputOffloader {
    public static final int MAX_INLINE_CHARS = 12_000;
    public static final int MAX_INLINE_LINES = 250;
    public static final int HEAD_LINES = 80;
    public static final int TAIL_LINES = 40;

    private static final AtomicLong SEQUENCE = new AtomicLong(0L);

    private ToolOutputOffloader() {}

    public static String offloadIfLarge(String toolName, String output, Path outputDir, String runId) {
        if (output == null || output.isEmpty()) {
            return output;
        }
        String[] lines = output.split("\\r?\\n", -1);
        if (output.length() <= MAX_INLINE_CHARS && lines.length <= MAX_INLINE_LINES) {
            return output;
        }

        String safeRun = sanitize(runId == null || runId.isBlank() ? "run" : runId);
        String safeTool = sanitize(toolName == null || toolName.isBlank() ? "tool" : toolName);
        String fileName = safeRun + "-" + safeTool + "-" + SEQUENCE.incrementAndGet() + ".log";
        Path savedPath = null;
        try {
            Path targetDir = outputDir != null ? outputDir : Files.createTempDirectory("aster-tool-outputs");
            Files.createDirectories(targetDir);
            savedPath = targetDir.resolve(fileName);
            Files.writeString(savedPath, output, StandardCharsets.UTF_8);
        } catch (IOException ignored) {
            // Fall back to returning the truncated preview even if disk offloading fails.
        }

        String location = savedPath != null ? savedPath.toAbsolutePath().normalize().toString() : "(save failed)";
        String notice = "\n... [output truncated: " + lines.length + " lines, " + output.length()
                + " chars; full output saved to " + location + "] ...\n";

        if (lines.length <= HEAD_LINES + TAIL_LINES) {
            int headChars = Math.min(output.length(), MAX_INLINE_CHARS / 2);
            int tailChars = Math.min(Math.max(0, output.length() - headChars), MAX_INLINE_CHARS / 4);
            String head = output.substring(0, headChars);
            String tail = tailChars > 0 ? output.substring(output.length() - tailChars) : "";
            return head + notice + tail;
        }

        List<String> head = Arrays.asList(lines).subList(0, HEAD_LINES);
        List<String> tail = Arrays.asList(lines).subList(lines.length - TAIL_LINES, lines.length);
        return String.join("\n", head) + notice + String.join("\n", tail);
    }

    private static String sanitize(String raw) {
        String cleaned = raw.replaceAll("[^A-Za-z0-9._-]", "_");
        return cleaned.length() > 48 ? cleaned.substring(0, 48) : cleaned;
    }
}
