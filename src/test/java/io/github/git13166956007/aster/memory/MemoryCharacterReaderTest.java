package io.github.git13166956007.aster.memory;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MemoryCharacterReaderTest {
    @TempDir Path root;

    @Test
    void streamedPagesMatchInMemoryPagesForUnicodeAndCrLfBoundaries() throws Exception {
        Path file = root.resolve("MEMORY.md");
        String text = "abc😀\r\n测".repeat(900) + "tail";
        Files.writeString(file, text);
        String version = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(text.getBytes(StandardCharsets.UTF_8)));
        int[] offsets = {0, 1, 3, 4, 5, 6, 7, 3998, 3999, 4000, 4094, 4095, 4096,
                text.length() - 1, text.length()};
        for (int offset : offsets) for (int limit : new int[]{1, 2, 3, 15, 4000}) {
            assertEquals(MemoryCharacterPage.of(version, text, offset, limit),
                    MemoryCharacterReader.read(file, version, offset, limit, "stale"),
                    "offset=" + offset + ", limit=" + limit);
        }
        assertThrows(IllegalArgumentException.class,
                () -> MemoryCharacterReader.read(file, "stale", 0, 1, "stale"));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryCharacterReader.read(file, null, text.length() + 1, 1, "stale"));
    }

    @Test
    void validatesTheWholeStreamEvenWhenTheRequestedPageIsSmall() throws Exception {
        Path file = root.resolve("MEMORY.md");
        Files.write(file, ("x".repeat(9000) + "\u00e9").getBytes(StandardCharsets.UTF_8));
        byte[] malformed = Files.readAllBytes(file);
        malformed[malformed.length - 1] = (byte) 0xff;
        Files.write(file, malformed);
        assertThrows(java.nio.charset.CharacterCodingException.class,
                () -> MemoryCharacterReader.read(file, null, 0, 1, "stale"));
        Files.writeString(file, "x".repeat(2_000_001));
        assertThrows(IllegalArgumentException.class,
                () -> MemoryCharacterReader.read(file, null, 0, 1, "stale"));
        Files.delete(file);
        assertEquals("", MemoryCharacterReader.read(file, null, 0, 1, "stale").content());
        Path outside = Files.writeString(root.resolve("outside"), "secret");
        Files.createSymbolicLink(file, outside);
        assertThrows(Exception.class, () -> MemoryCharacterReader.read(file, null, 0, 1, "stale"));
    }

    @Test
    void rejectsFifoWithoutWaitingForAWriter() throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(com.sun.jna.Platform.isMac() || com.sun.jna.Platform.isLinux());
        Path fifo = root.resolve("MEMORY.md");
        Process process = new ProcessBuilder("mkfifo", fifo.toString()).start();
        assertEquals(0, process.waitFor());
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(2), () ->
                assertThrows(java.io.IOException.class,
                        () -> MemoryCharacterReader.read(fifo, null, 0, 100, "stale")));
    }
}
