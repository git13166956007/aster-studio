package io.github.git13166956007.aster.memory;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceMember;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * The user-visible, workspace-scoped long-term memory document.
 * The document is deliberately a single MEMORY.md file at the workspace root.
 */
public final class WorkspaceMemoryDocument {
    public static final String FILE_NAME = "MEMORY.md";
    public static final String INDEX_FILE_NAME = ".MEMORY.index.jsonl";
    public static final String OUTBOX_FILE_NAME = ".MEMORY.outbox.json";
    public static final int DEFAULT_READ_LIMIT = 1200;

    private final WorkspaceRegistry workspaces;

    public WorkspaceMemoryDocument(WorkspaceRegistry workspaces) {
        this.workspaces = workspaces;
    }

    public MemoryDocument read(int limit) throws Exception {
        return read(null, 0, Math.max(1, Math.min(limit, 20_000)));
    }

    public MemoryDocument read(String workspaceId, int offset, int limit) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId);
        Path file = file(workspace);
        String content = readSafe(file);
        String version = hash(content);
        List<String> lines = content.lines().toList();
        int start = Math.max(0, Math.min(offset, lines.size()));
        int end = Math.min(lines.size(), start + Math.max(1, Math.min(limit, 20_000)));
        String page = String.join("\n", lines.subList(start, end));
        return new MemoryDocument(workspace.id(), FILE_NAME, version, content.length(), lines.size(),
                start + 1, end, end < lines.size(), page);
    }

    public MemoryDocument readVersion(String workspaceId, String expectedVersion, int offset, int limit)
            throws Exception {
        MemoryDocument current = read(workspaceId, offset, limit);
        if (expectedVersion != null && !expectedVersion.isBlank() && !expectedVersion.equals(current.version())) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read; re-read before continuing");
        }
        return current;
    }

    public MemoryCharacterPage readCharacters(String workspaceId, String expectedVersion, int offset, int limit)
            throws Exception {
        return MemoryCharacterReader.read(file(workspace(workspaceId)), expectedVersion, offset, limit,
                "MEMORY.md changed since it was read; re-read before continuing");
    }

    public synchronized MemoryCharacterPage replaceCharacters(String workspaceId, String expectedVersion,
                                                               int start, int end, String replacement) throws Exception {
        Path file = file(workspace(workspaceId, true));
        String current = readSafe(file);
        if (expectedVersion == null || expectedVersion.isBlank() || !expectedVersion.equals(hash(current)))
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        validateCharacterRange(current, start, end, replacement);
        if (current.substring(start, end).equals(replacement))
            return MemoryCharacterPage.of(hash(current), current, start, 4000);
        String next = current.substring(0, start) + replacement + current.substring(end);
        requireSize(next);
        writeAtomic(file, next);
        return MemoryCharacterPage.of(hash(next), next, Math.min(start, next.length()), 4000);
    }

    static void validateCharacterRange(String current, int start, int end, String replacement) {
        if (replacement == null || start < 0 || end < start || end > current.length()
                || splitsSurrogate(current, start) || splitsSurrogate(current, end)
                || splitsNewline(current, start) || splitsNewline(current, end))
            throw new IllegalArgumentException("MEMORY.md character range is invalid");
    }

    private static boolean splitsSurrogate(String value, int offset) {
        return offset > 0 && offset < value.length() && Character.isHighSurrogate(value.charAt(offset - 1))
                && Character.isLowSurrogate(value.charAt(offset));
    }

    private static boolean splitsNewline(String value, int offset) {
        return offset > 0 && offset < value.length() && value.charAt(offset - 1) == '\r' && value.charAt(offset) == '\n';
    }

    public synchronized MemoryDocument append(String workspaceId, String expectedVersion, String addition) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        String currentVersion = hash(current);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(currentVersion)) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        }
        boolean hasBlock = addition != null && !addition.isBlank();
        String block = hasBlock ? addition.trim() : "";
        if (block.isEmpty()) throw new IllegalArgumentException("memory addition must not be blank");
        String next = current.isBlank() ? "# Memory\n\n" + block + "\n"
                : current + (current.endsWith("\n") ? "\n" : "\n\n") + block + "\n";
        requireSize(next);
        writeAtomic(file, next);
        return read(workspaceId, 0, 20_000);
    }

    public synchronized MemoryDocument appendIndexed(String workspaceId, long memoryId, String content,
                                                     double importance, java.time.Instant createdAt)
            throws Exception {
        if (!WorkspaceMemoryPolicy.acceptable(content)) {
            throw new IllegalArgumentException("memory entry is not acceptable");
        }
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        String next = current.isBlank() ? "# Memory\n\n" + indexedLine(memoryId, content, importance, createdAt) + "\n"
                : current + (current.endsWith("\n") ? "\n" : "\n\n")
                        + indexedLine(memoryId, content, importance, createdAt) + "\n";
        requireSize(next);
        writeAtomic(file, next);
        return read(workspaceId, 0, 20_000);
    }

    public synchronized MemoryDocument write(String workspaceId, String expectedVersion, String content) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank() && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        }
        if (content == null) throw new IllegalArgumentException("MEMORY.md content must not be null");
        requireSize(content);
        writeAtomic(file, content);
        return read(workspaceId, 0, 20_000);
    }

    /**
     * Replaces one zero-based, half-open line range and leaves every other
     * line untouched. Used by the paged MEMORY.md editor for large files.
     */
    public synchronized MemoryDocument replaceRange(String workspaceId, String expectedVersion,
                                                    int startLine, int endLine, String replacement)
            throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        }
        List<String> lines = new java.util.ArrayList<String>(current.lines().toList());
        if (startLine < 0 || endLine < startLine || endLine > lines.size()) {
            throw new IllegalArgumentException("MEMORY.md line range is invalid");
        }
        if (replacement == null) throw new IllegalArgumentException("replacement must not be null");
        List<String> inserted = replacement.isEmpty() ? List.of() : replacement.lines().toList();
        lines.subList(startLine, endLine).clear();
        lines.addAll(startLine, inserted);
        String next = lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
        requireSize(next);
        writeAtomic(file, next);
        return read(workspaceId, startLine, 20_000);
    }

    /**
     * Applies a small validated set of durable facts. Existing normalized lines
     * are not duplicated and a 2,000-character per-entry limit keeps MEMORY.md
     * useful for progressive loading.
     */
    public synchronized MemoryDocument merge(String workspaceId, String expectedVersion, List<String> entries) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        }
        java.util.Set<String> existing = new java.util.HashSet<String>();
        for (String line : current.lines().toList()) existing.add(WorkspaceMemoryPolicy.normalize(line));
        StringBuilder next = new StringBuilder(current);
        for (String entry : entries == null ? List.<String>of() : entries) {
            if (!WorkspaceMemoryPolicy.acceptable(entry)) continue;
            String normalized = WorkspaceMemoryPolicy.normalize(entry);
            if (existing.contains(normalized)) continue;
            if (next.length() == 0) next.append("# Memory\n");
            if (next.length() > 0 && next.charAt(next.length() - 1) != '\n') next.append('\n');
            next.append("\n- ").append(entry.trim()).append('\n');
            existing.add(normalized);
        }
        if (next.toString().equals(current)) return read(workspaceId, 0, 20_000);
        requireSize(next.toString());
        writeAtomic(file, next.toString());
        return read(workspaceId, 0, 20_000);
    }

    /** Replaces one indexed entry while preserving the rest of the human-edited file. */
    public synchronized MemoryDocument replaceEntry(String workspaceId, String expectedVersion,
                                                    String oldEntry, String newEntry) throws Exception {
        if (!WorkspaceMemoryPolicy.acceptable(newEntry)) {
            throw new IllegalArgumentException("replacement memory entry is not acceptable");
        }
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        }
        List<String> lines = new java.util.ArrayList<String>(current.lines().toList());
        boolean replaced = false;
        for (int index = 0; index < lines.size(); index++) {
            if (matchesEntry(lines.get(index), oldEntry)) {
                int markerIndex = -1;
                for (int next = index + 1; next < lines.size(); next++) {
                    if (lines.get(next).contains("<!-- aster:memory:id=")) {
                        markerIndex = next;
                        break;
                    }
                }
                if (markerIndex >= 0) {
                    String id = java.util.regex.Pattern.compile("id=(\\d+)")
                            .matcher(lines.get(markerIndex)).results().findFirst()
                            .map(match -> match.group(1)).orElse(null);
                    lines.set(index, "- " + newEntry.trim());
                    replaced = true;
                    if (id != null) {
                        lines.set(markerIndex, "<!-- aster:memory:id=" + id + " confidence=0.50 created="
                                + java.time.Instant.now() + " -->");
                    }
                    break;
                }
            }
        }
        if (!replaced) lines.add("- " + newEntry.trim());
        String next = String.join("\n", lines) + "\n";
        requireSize(next);
        writeAtomic(file, next);
        return read(workspaceId, 0, 20_000);
    }

    /** Removes all exact normalized copies of an entry from MEMORY.md. */
    public synchronized MemoryDocument removeEntry(String workspaceId, String expectedVersion,
                                                   String entry) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        if (!safeExists(file)) return read(workspaceId, 0, 20_000);
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("MEMORY.md changed since it was read");
        }
        List<String> lines = new java.util.ArrayList<String>(current.lines().toList());
        boolean changed = lines.removeIf(line -> matchesEntry(line, entry));
        if (!changed) return read(workspaceId, 0, 20_000);
        String next = String.join("\n", lines) + "\n";
        writeAtomic(file, next);
        return read(workspaceId, 0, 20_000);
    }

    public String path(String workspaceId) {
        return file(workspace(workspaceId)).toString();
    }

    public Path outboxPath(String workspaceId) {
        return file(workspace(workspaceId)).resolveSibling(OUTBOX_FILE_NAME);
    }

    /** Stores source/memory IDs and content hashes without duplicating MEMORY.md body. */
    public synchronized void indexMetadata(String workspaceId, long memoryId, String namespace,
                                           String content, double importance) throws Exception {
        Path index = file(workspace(workspaceId)).resolveSibling(INDEX_FILE_NAME);
        java.nio.file.Files.writeString(index,
                new tools.jackson.databind.ObjectMapper().writeValueAsString(java.util.Map.of(
                        "memoryId", memoryId, "namespace", namespace,
                        "hash", hash(WorkspaceMemoryPolicy.normalize(entryValue(content))),
                        "importance", importance)) + "\n",
                StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.APPEND, LinkOption.NOFOLLOW_LINKS);
    }

    public synchronized String contentForMemoryId(String workspaceId, long memoryId) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId);
        Path index = file(workspace).resolveSibling(INDEX_FILE_NAME);
        Path file = file(workspace);
        if (safeExists(file)) {
            List<String> lines = readLinesSafe(file);
            for (int i = 0; i < lines.size(); i++) {
                if (!lines.get(i).contains("<!-- aster:memory:start=" + memoryId + " -->")) continue;
                int end = managedBlockEnd(lines, i, memoryId);
                StringBuilder value = new StringBuilder();
                for (int j = i + 1; j < end; j++) {
                    if (lines.get(j).contains("<!-- aster:memory:id=" + memoryId + " ")) break;
                    value.append(lines.get(j)).append('\n');
                }
                return entryValue(value.toString());
            }
        }
        if (!safeExists(index)) return "";
        String expectedHash = null;
        var mapper = new tools.jackson.databind.ObjectMapper();
        for (String line : readLinesSafe(index)) {
            if (line.isBlank()) continue;
            var node = mapper.readTree(line);
            if (node.path("memoryId").asLong(-1) == memoryId) expectedHash = node.path("hash").asText(null);
        }
        if (expectedHash == null) return "";
        if (!safeExists(file)) return "";
        for (String line : readLinesSafe(file)) {
            if (!(line.startsWith("- ") || line.startsWith("* "))) continue;
            if (expectedHash.equals(hash(WorkspaceMemoryPolicy.normalize(entryValue(line))))) {
                return entryValue(line);
            }
        }
        return "";
    }

    public synchronized List<String> entries(String workspaceId) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId);
        Path file = file(workspace);
        if (!safeExists(file)) return List.of();
        List<String> result = new java.util.ArrayList<String>();
        for (String line : readLinesSafe(file)) {
            if (line.startsWith("- ") || line.startsWith("* ")) result.add(entryValue(line));
        }
        return List.copyOf(result);
    }

    /** Replaces the managed entry lines from a durable outbox snapshot. */
    public synchronized MemoryDocument replaceEntries(String workspaceId, List<String> entries) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        String current = readSafe(file);
        List<String> retained = new java.util.ArrayList<String>();
        boolean inManaged = false;
        for (String line : current.lines().toList()) {
            if ("<!-- aster:managed-memory -->".equals(line.trim())) {
                inManaged = true;
                retained.add(line);
            } else if ("<!-- /aster:managed-memory -->".equals(line.trim())) {
                inManaged = false;
                retained.add(line);
            } else if (!inManaged) {
                retained.add(line);
            }
        }
        if (!retained.contains("<!-- aster:managed-memory -->")) {
            if (!retained.isEmpty() && !retained.get(retained.size() - 1).isBlank()) retained.add("");
            retained.add("<!-- aster:managed-memory -->");
            retained.add("<!-- /aster:managed-memory -->");
        }
        int start = retained.indexOf("<!-- aster:managed-memory -->") + 1;
        int end = retained.indexOf("<!-- /aster:managed-memory -->");
        retained.subList(start, end).clear();
        for (String entry : entries == null ? List.<String>of() : entries) {
            if (WorkspaceMemoryPolicy.acceptable(entry)) retained.add(start++, "- " + entry.trim());
        }
        String next = String.join("\n", retained) + "\n";
        requireSize(next);
        writeAtomic(file, next);
        return read(workspaceId, 0, 20_000);
    }

    public synchronized MemoryDocument replaceEntryById(String workspaceId, long memoryId,
                                                        String newEntry, double importance,
                                                        java.time.Instant createdAt) throws Exception {
        String markerId = "<!-- aster:memory:id=" + memoryId + " ";
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        if (safeExists(file)) {
            List<String> lines = new java.util.ArrayList<String>(readLinesSafe(file));
            for (int index = 0; index < lines.size(); index++) {
                if (lines.get(index).contains("<!-- aster:memory:start=" + memoryId + " -->")) {
                    int end = managedBlockEnd(lines, index, memoryId) + 1;
                    List<String> replacement = java.util.List.of(indexedLine(memoryId, newEntry,
                            importance, createdAt).split("\\n"));
                    lines.subList(index, end).clear();
                    lines.addAll(index, replacement);
                    String next = String.join("\n", lines) + "\n";
                    requireSize(next);
                    writeAtomic(file, next);
                    return read(workspaceId, 0, 20_000);
                }
            }
        }
        String old = contentForMemoryId(workspaceId, memoryId);
        if (old.isBlank()) {
            throw new IllegalArgumentException(
                    "MEMORY.md entry could not be located; restore the memory marker or run reindex");
        }
        return replaceEntry(workspaceId, null, old, newEntry);
    }

    public synchronized MemoryDocument removeEntryById(String workspaceId, long memoryId) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        if (!safeExists(file)) return read(workspaceId, 0, 20_000);
        List<String> lines = new java.util.ArrayList<String>(readLinesSafe(file));
        boolean changed = false;
        for (int i = 0; i < lines.size(); i++) {
            if (!lines.get(i).contains("<!-- aster:memory:start=" + memoryId + " -->")) continue;
            int end = managedBlockEnd(lines, i, memoryId) + 1;
            lines.subList(i, end).clear();
            changed = true;
            break;
        }
        if (!changed) {
            String old = contentForMemoryId(workspaceId, memoryId);
            if (!old.isBlank()) return removeEntry(workspaceId, null, old);
            throw new IllegalArgumentException(
                    "MEMORY.md entry could not be located; restore the memory marker or run reindex");
        }
        writeAtomic(file, lines.isEmpty() ? "" : String.join("\n", lines) + "\n");
        return read(workspaceId, 0, 20_000);
    }

    public synchronized int rebuildIndex(String workspaceId) throws Exception {
        WorkspaceProfile workspace = workspace(workspaceId);
        Path file = file(workspace);
        if (!safeExists(file)) {
            Files.deleteIfExists(file(workspace).resolveSibling(INDEX_FILE_NAME));
            return 0;
        }
        Path index = file.resolveSibling(INDEX_FILE_NAME);
        StringBuilder rebuilt = new StringBuilder();
        int count = 0;
        var mapper = new tools.jackson.databind.ObjectMapper();
        List<String> lines = readLinesSafe(file);
        java.util.regex.Pattern start = java.util.regex.Pattern.compile("<!-- aster:memory:start=(\\d+) -->");
        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            var match = start.matcher(lines.get(lineIndex));
            if (!match.find()) continue;
            long memoryId = Long.parseLong(match.group(1));
            StringBuilder block = new StringBuilder();
            int cursor = lineIndex + 1;
            while (cursor < lines.size()
                    && !lines.get(cursor).contains("<!-- /aster:memory:" + memoryId + " -->")) {
                if (!lines.get(cursor).contains("<!-- aster:memory:id=" + memoryId + " ")) {
                    block.append(lines.get(cursor)).append('\n');
                }
                cursor++;
            }
            rebuilt.append(mapper.writeValueAsString(java.util.Map.of(
                    "memoryId", memoryId, "hash",
                    hash(WorkspaceMemoryPolicy.normalize(entryValue(block.toString())))))).append('\n');
            count++;
            lineIndex = cursor;
        }
        writeAtomic(index, rebuilt.toString());
        return count;
    }

    /** Prunes only managed, low-confidence markers; curated knowledge remains intact. */
    public synchronized int pruneManaged(String workspaceId, java.time.Duration maxAge,
                                         double minimumConfidence) throws Exception {
        return pruneManagedIds(workspaceId, maxAge, minimumConfidence).size();
    }

    /** Identifies eligible managed blocks without changing the document. */
    public synchronized List<Long> expiredManagedIds(String workspaceId, java.time.Duration maxAge,
                                                       double minimumConfidence) throws Exception {
        if (maxAge == null || maxAge.isZero() || maxAge.isNegative()
                || !Double.isFinite(minimumConfidence) || minimumConfidence < 0 || minimumConfidence > 1) {
            throw new IllegalArgumentException("invalid workspace memory maintenance policy");
        }
        Path file = file(workspace(workspaceId));
        if (!safeExists(file)) return List.of();
        java.time.Instant cutoff = java.time.Instant.now().minus(maxAge);
        var start = java.util.regex.Pattern.compile("<!-- aster:memory:start=(\\d+) -->");
        var marker = java.util.regex.Pattern.compile(
                "<!-- aster:memory:id=(\\d+) confidence=([0-9.]+) created=([^ ]+) -->");
        List<String> lines = readLinesSafe(file);
        List<Long> result = new java.util.ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            var begin = start.matcher(lines.get(i));
            if (!begin.find()) continue;
            long id = Long.parseLong(begin.group(1));
            boolean expired = false;
            for (int j = i + 1; j < lines.size(); j++) {
                if (lines.get(j).contains("<!-- /aster:memory:" + id + " -->")) {
                    if (expired) result.add(id);
                    i = j;
                    break;
                }
                var match = marker.matcher(lines.get(j));
                if (!match.find() || !match.group(1).equals(Long.toString(id))) continue;
                try {
                    if (Double.parseDouble(match.group(2)) < minimumConfidence
                            && java.time.Instant.parse(match.group(3)).isBefore(cutoff)) expired = true;
                } catch (RuntimeException ignored) { }
            }
        }
        return List.copyOf(result);
    }

    public synchronized List<Long> pruneManagedIds(String workspaceId, java.time.Duration maxAge,
                                                   double minimumConfidence) throws Exception {
        if (maxAge == null || maxAge.isZero() || maxAge.isNegative()
                || minimumConfidence < 0 || minimumConfidence > 1) {
            throw new IllegalArgumentException("invalid workspace memory maintenance policy");
        }
        WorkspaceProfile workspace = workspace(workspaceId, true);
        Path file = file(workspace);
        if (!safeExists(file)) return List.of();
        java.time.Instant cutoff = java.time.Instant.now().minus(maxAge);
        java.util.List<String> lines = new java.util.ArrayList<String>(
                readLinesSafe(file));
        java.util.regex.Pattern marker = java.util.regex.Pattern.compile(
                "<!-- aster:memory:id=(\\d+) confidence=([0-9.]+) created=([^ ]+) -->");
        List<Long> removed = new java.util.ArrayList<Long>();
        java.util.Set<Integer> remove = new java.util.HashSet<Integer>();
        java.util.regex.Pattern start = java.util.regex.Pattern.compile("<!-- aster:memory:start=(\\d+) -->");
        for (int index = 0; index < lines.size(); index++) {
            var startMatch = start.matcher(lines.get(index));
            if (!startMatch.find()) continue;
            long memoryId = Long.parseLong(startMatch.group(1));
            int end = index + 1;
            var match = marker.matcher("");
            while (end < lines.size()
                    && !lines.get(end).contains("<!-- /aster:memory:" + memoryId + " -->")) {
                match.reset(lines.get(end));
                if (!match.find()) { end++; continue; }
                try {
                    double confidence = Double.parseDouble(match.group(2));
                    java.time.Instant created = java.time.Instant.parse(match.group(3));
                    if (confidence < minimumConfidence && created.isBefore(cutoff)) {
                        for (int removeIndex = index; removeIndex <= Math.min(end + 1, lines.size() - 1); removeIndex++) {
                            remove.add(removeIndex);
                        }
                        removed.add(memoryId);
                    }
                } catch (RuntimeException ignored) { }
                break;
            }
        }
        if (removed.isEmpty()) return List.of();
        List<String> retained = new java.util.ArrayList<String>();
        for (int index = 0; index < lines.size(); index++) {
            if (!remove.contains(index)) retained.add(lines.get(index));
        }
        lines = retained;
        writeAtomic(file, lines.isEmpty() ? "" : String.join("\n", lines) + "\n");
        rebuildIndex(workspaceId);
        return List.copyOf(removed);
    }

    public String context(String query) throws Exception {
        return context(null, query);
    }

    public String context(String workspaceId, String query) throws Exception {
        MemoryDocument document = read(workspaceId, 0, 1200);
        if (document.content().isBlank()) return "";
        if (document.totalLines() <= 1200) return document.content();
        String normalized = query == null ? "" : query.toLowerCase(java.util.Locale.ROOT);
        List<String> lines = document.content().lines().toList();
        StringBuilder selected = new StringBuilder();
        for (int index = 0; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.toLowerCase(java.util.Locale.ROOT).contains(normalized)
                    || (index > 0 && lines.get(index - 1).startsWith("#"))) {
                selected.append(line).append('\n');
            }
        }
        return selected.length() == 0 ? "" : "[partial MEMORY.md; read more with memory_read]\n" + selected;
    }

    private WorkspaceProfile workspace(String workspaceId) {
        return workspace(workspaceId, false);
    }

    private WorkspaceProfile workspace(String workspaceId, boolean write) {
        WorkspaceProfile profile = workspaceId == null || workspaceId.isBlank()
                ? workspaces.current() : workspaces.requireAccessible(workspaceId);
        if (write) {
            WorkspaceMember member = workspaces.membership(profile.id());
            if (member == null || !member.canWrite()) {
                throw new IllegalArgumentException("current user cannot write this workspace MEMORY.md");
            }
        }
        return profile;
    }

    private static Path file(WorkspaceProfile profile) {
        Path root = Path.of(profile.directory()).toAbsolutePath().normalize();
        Path file = root.resolve(FILE_NAME).normalize();
        if (!file.getParent().equals(root)) throw new IllegalArgumentException("invalid MEMORY.md path");
        return file;
    }

    private static void requireSize(String content) {
        if (content.getBytes(StandardCharsets.UTF_8).length > 2_000_000) {
            throw new IllegalArgumentException("MEMORY.md exceeds the 2 MB workspace-memory limit");
        }
    }

    private static boolean safeExists(Path file) throws Exception {
        try {
            var attributes = Files.readAttributes(file, java.nio.file.attribute.BasicFileAttributes.class,
                    LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isRegularFile()) {
                throw new IllegalArgumentException("memory file must be a regular file, not a symbolic link");
            }
            return true;
        } catch (java.nio.file.NoSuchFileException exception) {
            return false;
        }
    }

    private static String readSafe(Path file) throws Exception {
        try (var input = SafeMemoryInputStream.open(file)) {
            byte[] bytes = input.readNBytes(2_000_001);
            if (bytes.length > 2_000_000) throw new IllegalArgumentException("memory file exceeds the 2 MB limit");
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        }
    }

    private static List<String> readLinesSafe(Path file) throws Exception {
        return readSafe(file).lines().toList();
    }

    private static int managedBlockEnd(List<String> lines, int start, long memoryId) {
        String startMarker = "<!-- aster:memory:start=" + memoryId + " -->";
        String endMarker = "<!-- /aster:memory:" + memoryId + " -->";
        int starts = 0;
        int ends = 0;
        int end = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).contains(startMarker)) starts++;
            if (lines.get(i).contains(endMarker)) { ends++; end = i; }
        }
        if (starts != 1 || ends != 1 || end <= start) {
            throw new IllegalArgumentException("MEMORY.md contains a damaged or duplicate memory block: " + memoryId);
        }
        for (int i = start + 1; i < end; i++) {
            if (lines.get(i).contains("<!-- aster:memory:start=")) {
                throw new IllegalArgumentException("MEMORY.md contains overlapping memory blocks: " + memoryId);
            }
        }
        return end;
    }

    private static void enforceQuota(Path file, long replacementBytes) throws Exception {
        String configured = System.getProperty("aster.workspace.max-total-bytes");
        if (configured == null || configured.isBlank()) return;
        long max = Long.parseLong(configured);
        long total = 0L;
        try (var walk = Files.walk(file.getParent())) {
            for (Path path : (Iterable<Path>) walk::iterator) {
                if (Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) total += Files.size(path);
            }
        }
        long previous = Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Files.size(file) : 0;
        long projected = total - previous + replacementBytes;
        if (projected > max && projected > total) {
            throw new IllegalStateException("workspace storage quota exceeded");
        }
    }

    private static void writeAtomic(Path file, String content) throws Exception {
        Path root = file.getParent();
        enforceQuota(file, content.getBytes(StandardCharsets.UTF_8).length);
        Path temporary = Files.createTempFile(root, ".aster-memory-", ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static String hash(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean matchesEntry(String line, String entry) {
        String normalizedLine = WorkspaceMemoryPolicy.normalize(line);
        String normalizedEntry = WorkspaceMemoryPolicy.normalize(entry);
        return normalizedLine.equals(normalizedEntry)
                || normalizedLine.equals("- " + normalizedEntry)
                || normalizedLine.equals("* " + normalizedEntry);
    }

    private static String entryValue(String line) {
        String value = line == null ? "" : line.trim();
        if (value.startsWith("- ") || value.startsWith("* ")) value = value.substring(2).trim();
        value = value.replaceAll("(?s)\\s*<!-- aster:memory:(?:start|id)=\\d+\\b.*?-->", "").trim();
        return value.replaceAll("(?s)\\s*<!-- \\/aster:memory:\\d+ -->", "").trim();
    }

    private static String marker(long memoryId, double importance, java.time.Instant createdAt) {
        return "<!-- aster:memory:id=" + memoryId + " confidence="
                + String.format(java.util.Locale.ROOT, "%.2f", importance)
                + " created=" + (createdAt == null ? java.time.Instant.now() : createdAt) + " -->";
    }

    private static String indexedLine(long memoryId, String content, double importance,
                                      java.time.Instant createdAt) {
        return "<!-- aster:memory:start=" + memoryId + " -->\n- " + content.trim() + "\n"
                + "<!-- aster:memory:id=" + memoryId + " confidence="
                + String.format(java.util.Locale.ROOT, "%.2f", importance)
                + " created=" + (createdAt == null ? java.time.Instant.now() : createdAt)
                + " -->\n<!-- /aster:memory:" + memoryId + " -->";
    }

    public record MemoryDocument(String workspaceId, String path, String version, int characters,
                                 int totalLines, int startLine, int endLine, boolean hasMore,
                                 String content) {
    }
}
