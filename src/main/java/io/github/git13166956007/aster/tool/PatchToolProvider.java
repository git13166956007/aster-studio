package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import io.github.git13166956007.aster.workspace.WorkspaceMember;
import io.github.git13166956007.aster.maintenance.WorkspaceQuotaGuard;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Registers a structured patch editing tool.
 * Tool: workspace_patch
 *
 * <p>Applies line-based patches expressed as hunks with optional context matching.
 * Supports add, delete, and replace hunks. All paths are relative to the active workspace directory.</p>
 */
public final class PatchToolProvider {
    // The runtime is single-instance; serialize application-managed patches through validation and rename.
    private static final Object PATCH_LOCK = new Object();
    private final WorkspaceRegistry workspaces;
    private final ObjectMapper objectMapper;
    private final WorkspaceQuotaGuard quota;
    private final WorkspaceToolProvider files;

    public PatchToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper) {
        this(workspaces, objectMapper, null);
    }

    public PatchToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper,
                             WorkspaceQuotaGuard quota) {
        this.workspaces = workspaces;
        this.objectMapper = objectMapper;
        this.quota = quota;
        this.files = new WorkspaceToolProvider(workspaces, objectMapper, quota);
    }

    public void register(ToolRegistry registry) {
        ObjectNode schema = objectMapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode props = schema.putObject("properties");

        ObjectNode fileProp = props.putObject("file");
        fileProp.put("type", "string");
        fileProp.put("description", "Path to the file to edit, relative to the workspace root.");

        ObjectNode hunksProp = props.putObject("hunks");
        hunksProp.put("type", "array");
        hunksProp.put("description", "List of patch hunks to apply.");
        ObjectNode hunkItem = hunksProp.putObject("items");
        hunkItem.put("type", "object");
        ObjectNode hunkProps = hunkItem.putObject("properties");
        ObjectNode hunkType = hunkProps.putObject("type");
        hunkType.put("type", "string");
        hunkType.put("description", "add, delete, or replace");
        hunkType.set("enum", objectMapper.createArrayNode().add("add").add("delete").add("replace"));
        ObjectNode contextProp = hunkProps.putObject("context");
        contextProp.put("type", "array");
        contextProp.put("description", "Lines of context to locate the edit site (for delete and replace hunks).");
        contextProp.putObject("items").put("type", "string");
        ObjectNode contentProp = hunkProps.putObject("content");
        contentProp.put("type", "array");
        contentProp.put("description", "Lines to insert (for add and replace hunks).");
        contentProp.putObject("items").put("type", "string");
        hunkItem.putArray("required").add("type");

        ArrayNode required = schema.putArray("required");
        required.add("file");
        required.add("hunks");

        registry.register(new ToolDefinition(
                "workspace_patch",
                "Apply structured line-based edits to a file in the active workspace. "
                        + "Each hunk specifies a type (add, delete, replace), optional context lines "
                        + "to locate the edit, and content lines to insert. "
                        + "Context matching is exact (ignoring leading/trailing whitespace). "
                        + "If multiple context matches exist, the first one is used. "
                        + "Returns a summary of changes applied.",
                schema), arguments -> {
            String filePath = arguments.path("file").asText();
            if (filePath == null || filePath.isBlank()) return "error: file path is required";
            JsonNode hunks = arguments.path("hunks");
            if (!hunks.isArray() || hunks.size() == 0) return "error: at least one hunk is required";
            return applyPatch(filePath, hunks);
        });
    }

    private String applyPatch(String filePath, JsonNode hunks) {
        synchronized (PATCH_LOCK) {
            return applyPatchLocked(filePath, hunks);
        }
    }

    private String applyPatchLocked(String filePath, JsonNode hunks) {
        WorkspaceProfile active = workspaces.current();
        if (active == null) return "error: no active workspace";
        WorkspaceMember member = workspaces.membership(active.id());
        if (member == null || !member.canWrite()) return "error: current user cannot write this workspace";
        if (!active.writeEnabled()) return "error: workspace write is disabled";

        Path root = Path.of(active.directory()).toAbsolutePath().normalize();
        if (Path.of(filePath).isAbsolute()) return "error: absolute paths are not allowed";
        Path target = root.resolve(filePath).normalize();
        if (!target.startsWith(root)) return "error: path escapes workspace";

        try {
            java.nio.channels.SeekableByteChannel opened;
            try {
                opened = files.openWorkspaceChannel(active, target, java.util.Set.of(StandardOpenOption.READ,
                        StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS));
            } catch (java.nio.file.NoSuchFileException missing) {
                // Only add hunks make sense for new files
                boolean allAdds = true;
                for (JsonNode hunk : hunks) {
                    if (!"add".equals(hunk.path("type").asText())) {
                        allAdds = false;
                        break;
                    }
                }
                if (!allAdds) return "error: file does not exist and hunks contain non-add operations";
                List<String> newLines = new ArrayList<>();
                for (JsonNode hunk : hunks) {
                    JsonNode content = hunk.path("content");
                    if (content.isArray()) {
                        for (JsonNode line : content) {
                            if (line.asText().contains("\n") || line.asText().contains("\r"))
                                return "error: hunk lines must not contain newline characters";
                            newLines.add(line.asText());
                        }
                    }
                }
                byte[] encoded = (String.join("\n", newLines) + "\n").getBytes(StandardCharsets.UTF_8);
                long bytes = encoded.length;
                if (bytes > active.maxWriteBytes()) return "error: result would exceed max write size";
                if (quota != null) quota.assertAvailableFor(bytes);
                try (var created = files.openWorkspaceChannel(active, target, java.util.Set.of(
                        StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS))) {
                    var buffer = java.nio.ByteBuffer.wrap(encoded);
                    while (buffer.hasRemaining()) created.write(buffer);
                }
                return "created " + filePath + " (" + newLines.size() + " lines)";
            }
            try (var channel = opened) {
            if (channel.size() > active.maxReadBytes()) {
                return "error: file exceeds max read size (" + active.maxReadBytes() + " bytes)";
            }
            var buffer = java.nio.ByteBuffer.allocate((int) active.maxReadBytes() + 1);
            while (buffer.hasRemaining() && channel.read(buffer) != -1) { }
            if (buffer.position() > active.maxReadBytes()) return "error: file exceeds max read size";
            buffer.flip();
            byte[] original = new byte[buffer.remaining()];
            buffer.duplicate().get(original);
            String originalText = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                    .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT).decode(buffer).toString();
            String separator = originalText.contains("\r\n") ? "\r\n" : "\n";
            String withoutCrLf = originalText.replace("\r\n", "");
            if (withoutCrLf.contains("\r") || (separator.equals("\r\n") && withoutCrLf.contains("\n")))
                return "error: mixed or unsupported line endings";
            boolean endedWithNewline = originalText.endsWith("\n");
            List<String> lines = new ArrayList<>(originalText.lines().toList());
            if (lines.size() + 1000 > active.maxWriteBytes() / 100) {
                return "error: file too large for patching";
            }

            int adds = 0, deletes = 0, replaces = 0;

            for (JsonNode hunk : hunks) {
                String type = hunk.path("type").asText("add");
                JsonNode context = hunk.path("context");
                JsonNode content = hunk.path("content");

                List<String> contextLines = readStringList(context);
                List<String> contentLines = readStringList(content);
                if (java.util.stream.Stream.concat(contextLines.stream(), contentLines.stream())
                        .anyMatch(line -> line.contains("\n") || line.contains("\r")))
                    return "error: hunk lines must not contain newline characters";

                switch (type) {
                    case "add" -> {
                        if (contextLines.isEmpty()) {
                            lines.addAll(contentLines);
                        } else {
                            int pos = findContext(lines, contextLines);
                            if (pos < 0) return "error: context not found for add hunk: " + String.join(" | ", contextLines);
                            lines.addAll(pos + contextLines.size(), contentLines);
                        }
                        adds++;
                    }
                    case "delete" -> {
                        if (contextLines.isEmpty()) return "error: delete hunk requires context lines";
                        int pos = findContext(lines, contextLines);
                        if (pos < 0) return "error: context not found for delete hunk: " + String.join(" | ", contextLines);
                        int deleteCount = contextLines.size();
                        for (int i = 0; i < deleteCount && pos < lines.size(); i++) {
                            lines.remove(pos);
                        }
                        deletes++;
                    }
                    case "replace" -> {
                        if (contextLines.isEmpty()) return "error: replace hunk requires context lines";
                        int pos = findContext(lines, contextLines);
                        if (pos < 0) return "error: context not found for replace hunk: " + String.join(" | ", contextLines);
                        int removeCount = contextLines.size();
                        for (int i = 0; i < removeCount && pos < lines.size(); i++) {
                            lines.remove(pos);
                        }
                        lines.addAll(pos, contentLines);
                        replaces++;
                    }
                    default -> { return "error: unknown hunk type: " + type; }
                }
            }

            byte[] result = (lines.isEmpty() ? "" : String.join(separator, lines)
                    + (endedWithNewline ? separator : "")).getBytes(StandardCharsets.UTF_8);
            int newSize = result.length;
            if (newSize > active.maxWriteBytes()) {
                return "error: result would exceed max write size (" + active.maxWriteBytes() + " bytes)";
            }
            if (quota != null) {
                long currentBytes = channel.size();
                quota.assertAvailableFor(Math.max(0L, newSize - currentBytes));
            }

            files.atomicReplace(active, target, original, result);
            return "patched " + filePath + " (added=" + adds + " deleted=" + deletes + " replaced=" + replaces + " lines=" + lines.size() + ")";
            }

        } catch (Exception e) {
            return "error applying patch: " + e.getMessage();
        }
    }

    private int findContext(List<String> lines, List<String> contextLines) {
        for (int i = 0; i <= lines.size() - contextLines.size(); i++) {
            boolean match = true;
            for (int j = 0; j < contextLines.size(); j++) {
                if (!lines.get(i + j).trim().equals(contextLines.get(j).trim())) {
                    match = false;
                    break;
                }
            }
            if (match) return i;
        }
        return -1;
    }

    private static List<String> readStringList(JsonNode node) {
        List<String> result = new ArrayList<>();
        if (node != null && node.isArray()) {
            for (JsonNode item : node) {
                result.add(item.asText());
            }
        }
        return result;
    }
}
