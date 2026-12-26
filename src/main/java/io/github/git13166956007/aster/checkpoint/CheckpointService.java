package io.github.git13166956007.aster.checkpoint;

import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Records bounded UTF-8 file snapshots around workspace writes for Diff Review and Rewind. */
public final class CheckpointService {
    private static final int MAX_SNAPSHOT_BYTES = 512 * 1024;
    private final CheckpointStore store;

    public CheckpointService(CheckpointStore store) {
        this.store = store == null ? new InMemoryCheckpointStore() : store;
    }

    public Snapshot captureBefore(Path workspaceRoot, Path targetFile) {
        if (workspaceRoot == null || targetFile == null) return null;
        try {
            Path root = workspaceRoot.toRealPath();
            Path rawTarget = targetFile.toAbsolutePath().normalize();
            Path target;
            if (Files.exists(rawTarget)) {
                target = rawTarget.toRealPath();
            } else if (rawTarget.getParent() != null && Files.exists(rawTarget.getParent())) {
                target = rawTarget.getParent().toRealPath().resolve(rawTarget.getFileName());
            } else {
                target = rawTarget;
            }
            if (!target.startsWith(root)) return null;
            boolean existed = Files.isRegularFile(target);
            String before = existed ? readBoundedUtf8(target) : null;
            if (existed && before == null) return null; // Skip oversized or binary files.
            String rel = root.relativize(target).toString().replace('\\', '/');
            return new Snapshot(root, target, rel, existed, before);
        } catch (IOException ignored) {
            return null;
        }
    }

    public void recordAfter(String runId, String workspaceId, Snapshot before) {
        if (before == null || runId == null || runId.isBlank()) return;
        try {
            String after = Files.isRegularFile(before.targetFile()) ? readBoundedUtf8(before.targetFile()) : null;
            if (before.existedBefore() && Objects.equals(before.beforeContent(), after)) return;
            store.save(TenantContext.get(), new FileChangeRecord(
                    runId, workspaceId, before.relativePath(), before.existedBefore(),
                    before.beforeContent(), after, Instant.now()));
        } catch (IOException ignored) {
            // Best-effort checkpoint capture; never fail the tool execution itself.
        }
    }

    public List<FileDiffView> diffForRun(String runId) {
        List<FileChangeRecord> records = store.listByRun(TenantContext.get(), runId);
        // Collapse multiple edits of the same file within one run into earliest-before -> latest-after.
        Map<String, FileChangeRecord> collapsed = new LinkedHashMap<>();
        for (FileChangeRecord record : records) {
            FileChangeRecord existing = collapsed.get(record.relativePath());
            if (existing == null) {
                collapsed.put(record.relativePath(), record);
            } else {
                collapsed.put(record.relativePath(), new FileChangeRecord(
                        record.runId(), record.workspaceId(), record.relativePath(),
                        existing.existedBefore(), existing.beforeContent(), record.afterContent(),
                        record.recordedAt()));
            }
        }
        List<FileDiffView> views = new ArrayList<>();
        for (FileChangeRecord rec : collapsed.values()) {
            views.add(buildDiff(rec));
        }
        return List.copyOf(views);
    }

    public Map<String, Object> rewindRun(String runId, WorkspaceRegistry workspaces, AuditLogger auditLogger) {
        List<FileChangeRecord> records = store.listByRun(TenantContext.get(), runId);
        if (records.isEmpty()) {
            return Map.of("runId", runId, "restoredFiles", List.of(), "deletedFiles", List.of());
        }
        List<String> restored = new ArrayList<>();
        List<String> deleted = new ArrayList<>();
        for (int i = records.size() - 1; i >= 0; i--) {
            FileChangeRecord rec = records.get(i);
            Path root = resolveWorkspaceRoot(workspaces, rec.workspaceId());
            if (root == null) continue;
            try {
                Path canonicalRoot = root.toRealPath();
                Path target = canonicalRoot.resolve(rec.relativePath()).normalize();
                if (!target.startsWith(canonicalRoot)) {
                    throw new SecurityException("checkpoint path escapes workspace root: " + rec.relativePath());
                }
                if (rec.existedBefore()) {
                    if (target.getParent() != null) Files.createDirectories(target.getParent());
                    Files.writeString(target, rec.beforeContent() == null ? "" : rec.beforeContent(), StandardCharsets.UTF_8);
                    if (!restored.contains(rec.relativePath())) restored.add(rec.relativePath());
                } else {
                    if (Files.deleteIfExists(target) && !deleted.contains(rec.relativePath())) {
                        deleted.add(rec.relativePath());
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("failed to rewind file " + rec.relativePath(), e);
            }
        }
        if (auditLogger != null) {
            auditLogger.logAllowed(SecurityContext.get(), "CHECKPOINT_REWIND", "run", runId,
                    "restored=" + restored.size() + ",deleted=" + deleted.size());
        }
        return Map.of("runId", runId, "restoredFiles", restored, "deletedFiles", deleted);
    }

    public Map<String, Object> rewindFile(String runId, String relativePath,
                                          WorkspaceRegistry workspaces, AuditLogger auditLogger) {
        if (relativePath == null || relativePath.isBlank()) {
            return rewindRun(runId, workspaces, auditLogger);
        }
        String normalizedTarget = relativePath.trim().replace('\\', '/');
        List<FileChangeRecord> matches = store.listByRun(TenantContext.get(), runId).stream()
                .filter(rec -> normalizedTarget.equals(rec.relativePath()))
                .toList();
        if (matches.isEmpty()) {
            return Map.of("runId", runId, "relativePath", normalizedTarget,
                    "restoredFiles", List.of(), "deletedFiles", List.of());
        }
        FileChangeRecord earliest = matches.get(0);
        List<String> restored = new ArrayList<>();
        List<String> deleted = new ArrayList<>();
        Path root = resolveWorkspaceRoot(workspaces, earliest.workspaceId());
        if (root != null) {
            try {
                Path canonicalRoot = root.toRealPath();
                Path target = canonicalRoot.resolve(earliest.relativePath()).normalize();
                if (!target.startsWith(canonicalRoot)) {
                    throw new SecurityException("checkpoint path escapes workspace root: " + earliest.relativePath());
                }
                if (earliest.existedBefore()) {
                    if (target.getParent() != null) Files.createDirectories(target.getParent());
                    Files.writeString(target, earliest.beforeContent() == null ? "" : earliest.beforeContent(),
                            StandardCharsets.UTF_8);
                    restored.add(earliest.relativePath());
                } else {
                    if (Files.deleteIfExists(target)) {
                        deleted.add(earliest.relativePath());
                    }
                }
            } catch (IOException e) {
                throw new IllegalStateException("failed to rewind file " + earliest.relativePath(), e);
            }
        }
        if (auditLogger != null) {
            auditLogger.logAllowed(SecurityContext.get(), "CHECKPOINT_REWIND_FILE", "run", runId,
                    "path=" + earliest.relativePath());
        }
        return Map.of("runId", runId, "relativePath", earliest.relativePath(),
                "restoredFiles", restored, "deletedFiles", deleted);
    }

    private static Path resolveWorkspaceRoot(WorkspaceRegistry workspaces, String workspaceId) {
        if (workspaces == null) return null;
        if (workspaceId != null && !workspaceId.isBlank()) {
            var ws = workspaces.find(workspaceId);
            if (ws != null && ws.directory() != null && !ws.directory().isBlank()) {
                return Path.of(ws.directory());
            }
        }
        var active = workspaces.active();
        if (active != null && active.directory() != null && !active.directory().isBlank()) {
            return Path.of(active.directory());
        }
        return null;
    }

    private static FileDiffView buildDiff(FileChangeRecord rec) {
        List<String> before = splitLines(rec.beforeContent());
        List<String> after = splitLines(rec.afterContent());
        StringBuilder diff = new StringBuilder();
        diff.append("--- ").append(rec.existedBefore() ? "a/" + rec.relativePath() : "/dev/null").append('\n');
        diff.append("+++ ").append(rec.afterContent() != null ? "b/" + rec.relativePath() : "/dev/null").append('\n');
        int added = 0;
        int removed = 0;
        int max = Math.max(before.size(), after.size());
        for (int i = 0; i < max; i++) {
            String b = i < before.size() ? before.get(i) : null;
            String a = i < after.size() ? after.get(i) : null;
            if (Objects.equals(b, a)) {
                if (b != null) diff.append("  ").append(b).append('\n');
            } else {
                if (b != null) {
                    diff.append("- ").append(b).append('\n');
                    removed++;
                }
                if (a != null) {
                    diff.append("+ ").append(a).append('\n');
                    added++;
                }
            }
        }
        return new FileDiffView(rec.relativePath(), rec.existedBefore(), added, removed, diff.toString());
    }

    private static List<String> splitLines(String text) {
        if (text == null || text.isEmpty()) return List.of();
        return Arrays.asList(text.split("\\r?\\n", -1));
    }

    private static String readBoundedUtf8(Path file) throws IOException {
        if (Files.size(file) > MAX_SNAPSHOT_BYTES) return null;
        byte[] bytes = Files.readAllBytes(file);
        for (byte b : bytes) {
            if (b == 0) return null; // Likely binary file.
        }
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static final class Objects {
        static boolean equals(Object a, Object b) {
            return java.util.Objects.equals(a, b);
        }
    }

    public record Snapshot(Path workspaceRoot, Path targetFile, String relativePath,
                           boolean existedBefore, String beforeContent) {}

    public record FileDiffView(String relativePath, boolean existedBefore,
                               int addedLines, int removedLines, String unifiedDiff) {}
}
