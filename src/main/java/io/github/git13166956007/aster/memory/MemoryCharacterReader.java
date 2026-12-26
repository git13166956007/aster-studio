package io.github.git13166956007.aster.memory;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Streams a document once for its version and length, retaining only the requested page. */
final class MemoryCharacterReader {
    private static final int MAX_BYTES = 2_000_000;

    static MemoryCharacterPage read(Path file, String expectedVersion, int offset, int limit,
                                    String changedMessage) throws Exception {
        if (offset < 0) throw new IllegalArgumentException("character offset is invalid");
        int boundedLimit = Math.max(1, Math.min(limit, 4000));
        int captureStart = Math.max(0, offset - 1);
        long captureEnd = (long) offset + boundedLimit + 2;
        StringBuilder captured = new StringBuilder(boundedLimit + 3);
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        int total = 0;
        {
            try (InputStream raw = SafeMemoryInputStream.open(file);
                 InputStream counted = new LimitedInputStream(raw);
                 DigestInputStream hashed = new DigestInputStream(counted, digest);
                 InputStreamReader reader = new InputStreamReader(hashed, StandardCharsets.UTF_8.newDecoder())) {
                char[] buffer = new char[4096];
                int count;
                while ((count = reader.read(buffer)) != -1) {
                    int from = (int) Math.max(0L, Math.min((long) count, (long) captureStart - total));
                    int to = (int) Math.max(0L, Math.min((long) count, captureEnd - total));
                    if (to > from) captured.append(buffer, from, to - from);
                    total += count;
                }
            }
        }
        String version = HexFormat.of().formatHex(digest.digest());
        if (expectedVersion != null && !expectedVersion.isBlank() && !expectedVersion.equals(version))
            throw new IllegalArgumentException(changedMessage);
        if (offset > total) throw new IllegalArgumentException("character offset is invalid");
        MemoryCharacterPage local = MemoryCharacterPage.of(version, captured.toString(), offset - captureStart, boundedLimit);
        int start = captureStart + local.offset();
        int end = captureStart + local.nextOffset();
        return new MemoryCharacterPage(version, start, end, total, end < total, local.content());
    }

    private static final class LimitedInputStream extends FilterInputStream {
        private long count;
        private LimitedInputStream(InputStream input) { super(input); }
        @Override public int read() throws IOException {
            int value = in.read();
            if (value != -1) increment(1);
            return value;
        }
        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            int read = in.read(bytes, offset, length);
            if (read > 0) increment(read);
            return read;
        }
        private void increment(int amount) {
            count += amount;
            if (count > MAX_BYTES) throw new IllegalArgumentException("memory file exceeds the 2 MB limit");
        }
    }

    private MemoryCharacterReader() { }
}
