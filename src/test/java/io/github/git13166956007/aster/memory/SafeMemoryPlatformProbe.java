package io.github.git13166956007.aster.memory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Standalone probe for running the real JNA implementation in Linux runtime containers. */
public final class SafeMemoryPlatformProbe {
    public static void main(String[] args) throws Exception {
        Path directory = Files.createTempDirectory("aster-memory-probe-");
        Path file = directory.resolve("MEMORY.md");
        Path target = directory.resolve("target");
        try {
            if (!MemoryCharacterReader.read(file, null, 0, 10, "stale").content().isEmpty()) throw new AssertionError();
            Files.writeString(file, "hello 😀\r\nworld");
            if (!MemoryCharacterReader.read(file, null, 0, 4000, "stale").content().equals("hello 😀\r\nworld"))
                throw new AssertionError("regular file read failed");
            Files.delete(file);
            if (new ProcessBuilder("mkfifo", file.toString()).start().waitFor() != 0) throw new AssertionError("mkfifo failed");
            try {
                MemoryCharacterReader.read(file, null, 0, 10, "stale");
                throw new AssertionError("FIFO accepted");
            } catch (IOException expected) { }
            Files.delete(file);
            Files.writeString(target, "private");
            Files.createSymbolicLink(file, target);
            try {
                MemoryCharacterReader.read(file, null, 0, 10, "stale");
                throw new AssertionError("symbolic link accepted");
            } catch (IOException expected) { }
            System.out.println("safe memory read probe passed: " + System.getProperty("os.arch"));
        } finally {
            Files.deleteIfExists(file);
            Files.deleteIfExists(target);
            Files.deleteIfExists(directory);
        }
    }
}
