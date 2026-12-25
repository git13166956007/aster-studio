package io.github.git13166956007.aster.skill;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;

/** Bounded, non-executing validation of an untrusted Skill archive. */
final class SkillArchive {
    private static final int MAX_ARCHIVE = 10_000_000;
    private static final int MAX_TOTAL = 20_000_000;
    private static final int MAX_FILE = 2_000_000;
    private static final int MAX_ENTRIES = 200;
    private final Map<String, byte[]> files;

    private SkillArchive(Map<String, byte[]> files) { this.files = files; }
    Map<String, byte[]> files() { return files; }

    static SkillArchive parse(byte[] archive) throws IOException {
        if (archive == null || archive.length == 0 || archive.length > MAX_ARCHIVE)
            throw new IllegalArgumentException("ZIP size must be between 1 byte and 10 MB");
        Map<String, byte[]> entries = new LinkedHashMap<>();
        int count = 0, total = 0;
        try (ZipInputStream input = new ZipInputStream(new ByteArrayInputStream(archive))) {
            java.util.zip.ZipEntry entry;
            while ((entry = input.getNextEntry()) != null) {
                if (++count > MAX_ENTRIES) throw new IllegalArgumentException("too many ZIP entries");
                String name = entry.getName();
                if (name.isBlank() || name.startsWith("/") || name.contains("\\") || name.indexOf('\0') >= 0
                        || name.matches("^[A-Za-z]:.*")) throw new IllegalArgumentException("unsafe ZIP path");
                String[] segments = name.split("/", -1);
                for (int i = 0; i < segments.length; i++) {
                    if (segments[i].equals(".") || segments[i].equals("..")
                            || (segments[i].isEmpty() && i != segments.length - 1))
                        throw new IllegalArgumentException("unsafe ZIP path");
                }
                if (entry.isDirectory()) continue;
                if (name.endsWith("/") || name.length() > 512 || entries.containsKey(name))
                    throw new IllegalArgumentException("invalid or duplicate ZIP entry");
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = input.read(buffer)) != -1) {
                    total += n;
                    if (output.size() + n > MAX_FILE || total > MAX_TOTAL)
                        throw new IllegalArgumentException("ZIP expands beyond the allowed size");
                    output.write(buffer, 0, n);
                }
                entries.put(name, output.toByteArray());
            }
        }
        List<String> descriptors = entries.keySet().stream()
                .filter(name -> name.equals("SKILL.md") || name.endsWith("/SKILL.md")).toList();
        if (descriptors.size() != 1) throw new IllegalArgumentException("ZIP must contain exactly one SKILL.md");
        String descriptor = descriptors.get(0);
        String prefix = descriptor.substring(0, descriptor.length() - "SKILL.md".length());
        if (!prefix.isEmpty() && prefix.substring(0, prefix.length() - 1).contains("/"))
            throw new IllegalArgumentException("SKILL.md must be at the root or inside one top-level folder");
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (var entry : entries.entrySet()) {
            if (!entry.getKey().startsWith(prefix)) throw new IllegalArgumentException("ZIP contains files outside the Skill folder");
            String relative = entry.getKey().substring(prefix.length());
            if (relative.isEmpty() || files.putIfAbsent(relative, entry.getValue()) != null)
                throw new IllegalArgumentException("duplicate ZIP entry");
        }
        var decoder = java.nio.charset.StandardCharsets.UTF_8.newDecoder();
        String content;
        try { content = decoder.decode(java.nio.ByteBuffer.wrap(files.get("SKILL.md"))).toString(); }
        catch (java.nio.charset.CharacterCodingException exception) { throw new IllegalArgumentException("SKILL.md must be UTF-8", exception); }
        if (content.isBlank()) throw new IllegalArgumentException("SKILL.md must not be empty");
        return new SkillArchive(files);
    }
}
