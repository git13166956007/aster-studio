package io.github.git13166956007.aster.memory;

/** A bounded UTF-16 character page with a stable document version. */
public record MemoryCharacterPage(String version, int offset, int nextOffset, int totalCharacters,
                                  boolean hasMore, String content) {
    public static MemoryCharacterPage of(String version, String value, int offset, int limit) {
        if (offset < 0 || offset > value.length()) throw new IllegalArgumentException("character offset is invalid");
        int start = offset;
        if (start > 0 && start < value.length() && Character.isLowSurrogate(value.charAt(start))
                && Character.isHighSurrogate(value.charAt(start - 1))) start--;
        if (start > 0 && start < value.length() && value.charAt(start - 1) == '\r' && value.charAt(start) == '\n') start--;
        int end = Math.min(value.length(), start + Math.max(1, Math.min(limit, 4000)));
        if (end < value.length() && end > start && Character.isHighSurrogate(value.charAt(end - 1))
                && Character.isLowSurrogate(value.charAt(end))) end--;
        if (end < value.length() && end > start && value.charAt(end - 1) == '\r' && value.charAt(end) == '\n') end--;
        if (end == start && end < value.length()) end = Math.min(value.length(), start + 2);
        return new MemoryCharacterPage(version, start, end, value.length(), end < value.length(),
                value.substring(start, end));
    }
}
