package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/memory")
public final class MemoryTopicController {
    private static final Pattern TOPIC_PATTERN = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    private static final int MAX_CONTENT_BYTES = 512 * 1024;
    private static final int MAX_SEARCH_RESULTS = 100;

    private final WorkspaceRegistry workspaces;

    public MemoryTopicController(WorkspaceRegistry workspaces) {
        this.workspaces = workspaces;
    }

    public record TopicSummary(String topic, long sizeBytes, Instant updatedAt) {}

    public record TopicDocument(String workspaceId, String topic, String content, Instant updatedAt) {}

    public record SearchMatch(String topic, int line, String snippet) {}

    @GetMapping("/topics")
    public List<TopicSummary> listTopics(@PathVariable String workspaceId) {
        Path dir = resolveMemoryDir(workspaceId);
        if (!Files.isDirectory(dir)) {
            return List.of();
        }
        try (Stream<Path> stream = Files.list(dir)) {
            List<TopicSummary> result = new ArrayList<>();
            stream.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".md"))
                    .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                    .forEach(p -> {
                        try {
                            String name = p.getFileName().toString();
                            String topic = name.substring(0, name.length() - 3);
                            result.add(new TopicSummary(
                                    topic,
                                    Files.size(p),
                                    Files.getLastModifiedTime(p).toInstant()));
                        } catch (IOException ignored) {
                            // Skip unreadable entry.
                        }
                    });
            return List.copyOf(result);
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "failed to list memory topics", e);
        }
    }

    @GetMapping("/topics/{topic}")
    public TopicDocument getTopic(@PathVariable String workspaceId, @PathVariable String topic) {
        validateTopic(topic);
        Path dir = resolveMemoryDir(workspaceId);
        Path file = resolveTopicFile(dir, topic);
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "memory topic not found: " + topic);
        }
        try {
            return new TopicDocument(
                    workspaceId,
                    topic,
                    Files.readString(file, StandardCharsets.UTF_8),
                    Files.getLastModifiedTime(file).toInstant());
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "failed to read memory topic", e);
        }
    }

    @PutMapping("/topics/{topic}")
    public TopicDocument putTopic(@PathVariable String workspaceId,
                                  @PathVariable String topic,
                                  @RequestBody Map<String, String> body) {
        validateTopic(topic);
        String content = body == null || body.get("content") == null ? "" : body.get("content");
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_CONTENT_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "memory topic exceeds 512KB limit");
        }
        Path dir = resolveMemoryDir(workspaceId);
        try {
            Files.createDirectories(dir);
            Path realDir = dir.toRealPath();
            Path target = realDir.resolve(topic + ".md").normalize();
            if (!target.startsWith(realDir)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid topic path");
            }
            if (Files.isSymbolicLink(target)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "symlink topic files are not allowed");
            }
            Path temp = Files.createTempFile(realDir, ".topic-", ".tmp");
            try {
                Files.write(temp, bytes);
                try {
                    Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException ignored) {
                    Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            return new TopicDocument(workspaceId, topic, content, Files.getLastModifiedTime(target).toInstant());
        } catch (ResponseStatusException e) {
            throw e;
        } catch (IOException e) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "failed to save memory topic", e);
        }
    }

    @GetMapping("/search")
    public List<SearchMatch> search(@PathVariable String workspaceId,
                                    @RequestParam(value = "q", defaultValue = "") String query) {
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) {
            return List.of();
        }
        Path root = resolveWorkspaceRoot(workspaceId);
        List<SearchMatch> matches = new ArrayList<>();
        Path rootMemory = root.resolve("MEMORY.md");
        if (Files.isRegularFile(rootMemory) && !Files.isSymbolicLink(rootMemory)) {
            searchFile("MEMORY", rootMemory, needle, matches);
        }
        Path topicsDir = root.resolve(".aster").resolve("memory");
        if (Files.isDirectory(topicsDir)) {
            try (Stream<Path> stream = Files.list(topicsDir)) {
                stream.filter(Files::isRegularFile)
                        .filter(p -> !Files.isSymbolicLink(p))
                        .filter(p -> p.getFileName().toString().endsWith(".md"))
                        .sorted(Comparator.comparing(p -> p.getFileName().toString()))
                        .forEach(p -> {
                            if (matches.size() < MAX_SEARCH_RESULTS) {
                                String fileName = p.getFileName().toString();
                                String topic = fileName.substring(0, fileName.length() - 3);
                                searchFile(topic, p, needle, matches);
                            }
                        });
            } catch (IOException e) {
                throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "failed to search memory topics", e);
            }
        }
        return List.copyOf(matches);
    }

    private void searchFile(String topic, Path file, String needle, List<SearchMatch> matches) {
        try {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size() && matches.size() < MAX_SEARCH_RESULTS; i++) {
                String line = lines.get(i);
                if (line.toLowerCase(Locale.ROOT).contains(needle)) {
                    String snippet = line.length() > 200 ? line.substring(0, 200) + "..." : line;
                    matches.add(new SearchMatch(topic, i + 1, snippet));
                }
            }
        } catch (IOException ignored) {
            // Skip unreadable files.
        }
    }

    private Path resolveWorkspaceRoot(String workspaceId) {
        try {
            WorkspaceProfile profile = workspaces.requireAccessible(workspaceId);
            return Path.of(profile.directory()).toAbsolutePath().normalize();
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
    }

    private Path resolveMemoryDir(String workspaceId) {
        return resolveWorkspaceRoot(workspaceId).resolve(".aster").resolve("memory").normalize();
    }

    private static Path resolveTopicFile(Path dir, String topic) {
        Path candidate = dir.resolve(topic + ".md").normalize();
        if (!candidate.startsWith(dir)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "invalid topic path");
        }
        return candidate;
    }

    private static void validateTopic(String topic) {
        if (topic == null || !TOPIC_PATTERN.matcher(topic).matches() || topic.contains("..")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "topic must match [A-Za-z0-9._-]{1,64} and must not contain '..'");
        }
    }
}
