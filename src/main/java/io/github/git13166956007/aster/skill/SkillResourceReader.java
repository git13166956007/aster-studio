package io.github.git13166956007.aster.skill;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;

/** Opens each directory relative to a pinned descriptor and rejects links and non-regular files. */
final class SkillResourceReader {
    private interface LibC extends Library {
        int open(String path, int flags, Object... mode);
        int openat(int parent, String path, int flags, Object... mode);
        int fstat(int fd, Memory stat);
        int fstat$INODE64(int fd, Memory stat);
        long lseek(int fd, long offset, int whence);
        long read(int fd, byte[] data, long length);
        int close(int fd);
    }
    record Page(String base64, String text, long nextOffset, boolean hasMore, boolean truncated) { }

    static Page read(Path root, String relative, long offset, int limit) throws IOException {
        if (relative == null || relative.isBlank() || relative.startsWith("/") || relative.contains("\\")
                || relative.indexOf('\0') >= 0 || offset < 0 || offset > 2_000_000 || limit < 1 || limit > 4000)
            throw new IllegalArgumentException("invalid resource page request");
        String[] segments = relative.split("/", -1);
        for (String segment : segments) if (segment.isEmpty() || segment.equals(".") || segment.equals(".."))
            throw new IllegalArgumentException("invalid resource path");
        int directoryFlags, fileFlags, modeOffset;
        boolean shortMode;
        if (Platform.isMac()) {
            directoryFlags = 0x00100000 | 0x100 | 0x01000000;
            fileFlags = 0x4 | 0x100 | 0x01000000;
            modeOffset = 4; shortMode = true;
        } else if (Platform.isLinux() && Native.POINTER_SIZE == 8) {
            String arch = System.getProperty("os.arch", "").toLowerCase(java.util.Locale.ROOT);
            boolean arm = arch.equals("aarch64") || arch.equals("arm64");
            if (!arm && !arch.equals("amd64") && !arch.equals("x86_64"))
                throw new IOException("safe resource reads unavailable on this architecture");
            int noFollow = arm ? 0x8000 : 0x20000;
            directoryFlags = (arm ? 0x4000 : 0x10000) | noFollow | 0x80000;
            fileFlags = 0x800 | noFollow | 0x80000;
            modeOffset = arm ? 16 : 24; shortMode = false;
        } else throw new IOException("safe resource reads unavailable on this platform");
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int fd = libc.open(root.toString(), directoryFlags, 0);
        if (fd < 0) throw new IOException("cannot open Skill root safely");
        try {
            for (int i = 0; i < segments.length; i++) {
                int next = libc.openat(fd, segments[i], i == segments.length - 1 ? fileFlags : directoryFlags, 0);
                if (next < 0) throw new IOException("cannot open Skill resource safely");
                libc.close(fd);
                fd = next;
            }
            try (Memory stat = new Memory(512)) {
                int status;
                if (Platform.isMac()) {
                    try { status = libc.fstat$INODE64(fd, stat); }
                    catch (UnsatisfiedLinkError ignored) { status = libc.fstat(fd, stat); }
                } else status = libc.fstat(fd, stat);
                if (status != 0) throw new IOException("cannot inspect Skill resource");
                int mode = shortMode ? Short.toUnsignedInt(stat.getShort(modeOffset)) : stat.getInt(modeOffset);
                if ((mode & 0170000) != 0100000) throw new IOException("Skill resource must be a regular file");
            }
            if (libc.lseek(fd, offset, 0) < 0) throw new IOException("cannot seek Skill resource");
            int allowed = (int) Math.min(limit, 2_000_000 - offset);
            byte[] bytes = new byte[allowed + 1];
            int count = 0;
            while (count < bytes.length) {
                byte[] buffer = new byte[bytes.length - count];
                long n = libc.read(fd, buffer, buffer.length);
                if (n < 0) throw new IOException("cannot read Skill resource");
                if (n == 0) break;
                System.arraycopy(buffer, 0, bytes, count, (int) n);
                count += (int) n;
            }
            int returned = Math.min(count, allowed);
            String text = null;
            for (int trim = 0; trim <= 3 && returned - trim > 0; trim++) {
                try {
                    text = java.nio.charset.StandardCharsets.UTF_8.newDecoder().decode(
                            java.nio.ByteBuffer.wrap(bytes, 0, returned - trim)).toString();
                    if (trim > 0 && count <= returned) { text = null; break; }
                    returned -= trim;
                    break;
                } catch (java.nio.charset.CharacterCodingException ignored) { }
            }
            boolean truncated = offset + returned >= 2_000_000 && count > returned;
            return new Page(Base64.getEncoder().encodeToString(java.util.Arrays.copyOf(bytes, returned)), text,
                    offset + returned, count > returned && !truncated, truncated);
        } finally { libc.close(fd); }
    }
}
