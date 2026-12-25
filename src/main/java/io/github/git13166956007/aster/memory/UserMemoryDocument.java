package io.github.git13166956007.aster.memory;

import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** User-scoped long-term preferences, independent of any workspace. */
public final class UserMemoryDocument {
    private final Path root;
    private final ObjectMapper mapper;

    public UserMemoryDocument(Path root, ObjectMapper mapper) {
        this.root = root.toAbsolutePath().normalize();
        this.mapper = mapper == null ? new ObjectMapper() : mapper;
    }

    public synchronized MemoryDocument read(int offset, int limit) throws Exception {
        Path file = file();
        String content = readSafe(file);
        List<String> lines = content.lines().toList();
        int start = Math.max(0, Math.min(offset, lines.size()));
        int end = Math.min(lines.size(), start + Math.max(1, Math.min(limit, 20_000)));
        return new MemoryDocument(tenant(), user(), hash(content), start + 1, end, lines.size(),
                end < lines.size(), String.join("\n", lines.subList(start, end)));
    }

    public synchronized MemoryCharacterPage readCharacters(String expectedVersion, int offset, int limit)
            throws Exception {
        return MemoryCharacterReader.read(file(), expectedVersion, offset, limit,
                "user MEMORY.md changed since it was read");
    }

    public synchronized MemoryCharacterPage replaceCharacters(String expectedVersion, int start, int end,
                                                               String replacement) throws Exception {
        Path file = file();
        String current = readSafe(file);
        if (expectedVersion == null || expectedVersion.isBlank() || !expectedVersion.equals(hash(current)))
            throw new IllegalArgumentException("user MEMORY.md changed since it was read");
        WorkspaceMemoryDocument.validateCharacterRange(current, start, end, replacement);
        if (current.substring(start, end).equals(replacement))
            return MemoryCharacterPage.of(hash(current), current, start, 4000);
        String next = current.substring(0, start) + replacement + current.substring(end);
        if (next.getBytes(StandardCharsets.UTF_8).length > 2_000_000)
            throw new IllegalArgumentException("user MEMORY.md exceeds 2 MB");
        atomic(file, next);
        return MemoryCharacterPage.of(hash(next), next, Math.min(start, next.length()), 4000);
    }

    public synchronized MemoryDocument write(String expectedVersion, String content) throws Exception {
        Path file = file();
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("user MEMORY.md changed since it was read");
        }
        if (content == null) throw new IllegalArgumentException("content is required");
        if (content.getBytes(StandardCharsets.UTF_8).length > 2_000_000) {
            throw new IllegalArgumentException("user MEMORY.md exceeds 2 MB");
        }
        atomic(file, content);
        return read(0, 20_000);
    }

    public synchronized MemoryDocument append(String value) throws Exception {
        Path file = file();
        String current = readSafe(file);
        if (current.lines().map(String::trim).anyMatch(line -> line.equalsIgnoreCase("- " + value.trim()))) {
            return read(0, 20_000);
        }
        String next = current.isBlank() ? "# User memory\n\n- " + value.trim() + "\n"
                : current + (current.endsWith("\n") ? "\n" : "\n\n") + "- " + value.trim() + "\n";
        if (next.getBytes(StandardCharsets.UTF_8).length > 2_000_000) {
            throw new IllegalArgumentException("user MEMORY.md exceeds 2 MB");
        }
        atomic(file, next);
        return read(0, 20_000);
    }

    public synchronized MemoryDocument replaceRange(String expectedVersion, int startLine, int endLine,
                                                    String replacement) throws Exception {
        Path file = file();
        String current = readSafe(file);
        if (expectedVersion != null && !expectedVersion.isBlank()
                && !expectedVersion.equals(hash(current))) {
            throw new IllegalArgumentException("user MEMORY.md changed since it was read");
        }
        List<String> lines = new java.util.ArrayList<String>(current.lines().toList());
        if (startLine < 0 || endLine < startLine || endLine > lines.size()) {
            throw new IllegalArgumentException("user MEMORY.md line range is invalid");
        }
        if (replacement == null) throw new IllegalArgumentException("replacement is required");
        List<String> inserted = replacement.isEmpty() ? List.of() : replacement.lines().toList();
        lines.subList(startLine, endLine).clear();
        lines.addAll(startLine, inserted);
        String next = lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
        if (next.getBytes(StandardCharsets.UTF_8).length > 2_000_000) {
            throw new IllegalArgumentException("user MEMORY.md exceeds 2 MB");
        }
        atomic(file, next);
        return read(startLine, 20_000);
    }

    public String context(String query) throws Exception {
        var document = read(0, 1200);
        if (document.content().isBlank()) return "";
        if (document.totalLines() <= 1200) return document.content();
        String needle = query == null ? "" : query.toLowerCase(java.util.Locale.ROOT);
        StringBuilder selected = new StringBuilder();
        for (String line : document.content().lines().toList()) {
            if (line.toLowerCase(java.util.Locale.ROOT).contains(needle)
                    || line.startsWith("#")) selected.append(line).append('\n');
        }
        return "[partial user MEMORY.md]\n" + selected.toString().trim();
    }

    public void registerTools(ToolRegistry registry) {
        registry.register(new ToolDefinition("user_memory_read",
                "Read a character page of the current user's MEMORY.md; continue with nextOffset and version.",
                schema(false)), this::toolRead);
        registry.register(new ToolDefinition("user_memory_search",
                "Search the current user's tenant-scoped MEMORY.md preferences.",
                schema(true)), this::toolSearch);
    }

    private String toolRead(JsonNode arguments) throws Exception {
        int offset = arguments == null ? 0 : Math.max(0, arguments.path("offset").asInt(0));
        int limit = arguments == null ? 2000 : Math.max(1, Math.min(arguments.path("limit").asInt(2000), 4000));
        String version = arguments == null ? null : arguments.path("version").asText(null);
        return mapper.writeValueAsString(readCharacters(version, offset, limit));
    }

    private String toolSearch(JsonNode arguments) throws Exception {
        String query = arguments == null ? "" : arguments.path("query").asText("");
        if (query.isBlank()) throw new IllegalArgumentException("query is required");
        String needle = query.toLowerCase(java.util.Locale.ROOT);
        var document = read(0, 20_000);
        int lineNumber = 0;
        ObjectNode result = mapper.createObjectNode();
        result.put("version", document.version());
        result.put("truncated", document.hasMore());
        var matches = result.putArray("matches");
        for (String line : document.content().lines().toList()) {
            lineNumber++;
            int match = line.toLowerCase(java.util.Locale.ROOT).indexOf(needle);
            if (match >= 0) {
                int start = Math.max(0, match - 120);
                int end = Math.min(line.length(), start + 400);
                matches.addObject().put("line", lineNumber).put("lineOffset", start)
                        .put("content", line.substring(start, end)).put("lineTruncated", end < line.length() || start > 0);
                if (matches.size() >= 10) break;
            }
        }
        if (matches.size() >= 10) result.put("truncated", true);
        return mapper.writeValueAsString(result);
    }

    private ObjectNode schema(boolean query) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        if (query) {
            properties.putObject("query").put("type", "string");
        } else {
            properties.putObject("offset").put("type", "integer").put("minimum", 0);
            properties.putObject("limit").put("type", "integer").put("minimum", 1).put("maximum", 4000);
            properties.putObject("version").put("type", "string");
        }
        return schema;
    }

    private Path file() throws Exception {
        String tenant = digest(TenantContext.get());
        String user = digest(user());
        Path directory = root.resolve(tenant).resolve(user);
        Files.createDirectories(directory);
        return directory.resolve("MEMORY.md");
    }

    private static String tenant() {
        return TenantContext.get();
    }

    private static String user() {
        var principal = SecurityContext.get();
        return principal == null || principal.userId().isBlank() ? "local" : principal.userId();
    }

    private static String digest(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }

    private static String hash(String value) throws Exception {
        return digest(value);
    }

    private static String readSafe(Path file) throws Exception {
        try (var input = SafeMemoryInputStream.open(file)) {
            byte[] bytes = input.readNBytes(2_000_001);
            if (bytes.length > 2_000_000) throw new IllegalArgumentException("user MEMORY.md exceeds 2 MB");
            return StandardCharsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString();
        }
    }

    private static void atomic(Path file, String content) throws Exception {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), ".user-memory-", ".tmp");
        try {
            Files.writeString(temporary, content, StandardCharsets.UTF_8,
                    StandardOpenOption.TRUNCATE_EXISTING);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public record MemoryDocument(String tenantId, String userId, String version, int startLine,
                                 int endLine, int totalLines, boolean hasMore, String content) {
    }
}
