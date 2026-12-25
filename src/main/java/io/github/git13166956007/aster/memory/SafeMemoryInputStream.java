package io.github.git13166956007.aster.memory;

import com.sun.jna.Library;
import com.sun.jna.Memory;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;

/** Opens without following links, then checks the opened descriptor is a regular file. */
final class SafeMemoryInputStream extends InputStream {
    private interface LibC extends Library {
        int open(String path, int flags, Object... mode);
        int fstat(int descriptor, Memory stat);
        int fstat$INODE64(int descriptor, Memory stat);
        long read(int descriptor, byte[] bytes, long count);
        int close(int descriptor);
    }

    private final LibC libc;
    private final int descriptor;
    private boolean closed;

    static InputStream open(Path path) throws IOException {
        int flags;
        int modeOffset;
        boolean shortMode;
        if (Platform.isMac()) {
            flags = 0x4 | 0x100 | 0x01000000; // NONBLOCK | NOFOLLOW | CLOEXEC
            modeOffset = 4;
            shortMode = true;
        } else if (Platform.isLinux() && Native.POINTER_SIZE == 8) {
            String arch = System.getProperty("os.arch", "").toLowerCase(java.util.Locale.ROOT);
            int noFollow;
            if (arch.equals("amd64") || arch.equals("x86_64")) { modeOffset = 24; noFollow = 0x20000; }
            else if (arch.equals("aarch64") || arch.equals("arm64")) { modeOffset = 16; noFollow = 0x8000; }
            else throw new IOException("safe memory reads are unavailable on this Linux architecture");
            flags = 0x800 | noFollow | 0x80000;
            shortMode = false;
        } else {
            throw new IOException("safe memory reads are unavailable on this platform");
        }
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int descriptor = libc.open(path.toString(), flags, 0);
        if (descriptor < 0) {
            int error = Native.getLastError();
            if (error == 2) return InputStream.nullInputStream();
            throw new IOException("unable to open memory file safely (errno " + error + ")");
        }
        try (Memory stat = new Memory(512)) {
            int result;
            if (Platform.isMac()) {
                try { result = libc.fstat$INODE64(descriptor, stat); }
                catch (UnsatisfiedLinkError ignored) { result = libc.fstat(descriptor, stat); }
            } else result = libc.fstat(descriptor, stat);
            if (result != 0) throw new IOException("unable to inspect opened memory file (errno " + Native.getLastError() + ")");
            int mode = shortMode ? Short.toUnsignedInt(stat.getShort(modeOffset)) : stat.getInt(modeOffset);
            if ((mode & 0170000) != 0100000) throw new IOException("memory file must be a regular file");
            return new SafeMemoryInputStream(libc, descriptor);
        } catch (IOException | RuntimeException | Error error) {
            libc.close(descriptor);
            throw error;
        }
    }

    private SafeMemoryInputStream(LibC libc, int descriptor) {
        this.libc = libc;
        this.descriptor = descriptor;
    }

    @Override public int read() throws IOException {
        byte[] one = new byte[1];
        int count = read(one, 0, 1);
        return count < 0 ? -1 : Byte.toUnsignedInt(one[0]);
    }

    @Override public int read(byte[] bytes, int offset, int length) throws IOException {
        java.util.Objects.checkFromIndexSize(offset, length, bytes.length);
        if (closed) throw new IOException("memory stream is closed");
        if (length == 0) return 0;
        byte[] buffer = new byte[Math.min(length, 8192)];
        long count;
        do { count = libc.read(descriptor, buffer, buffer.length); }
        while (count < 0 && Native.getLastError() == 4); // EINTR
        if (count < 0) throw new IOException("unable to read memory file (errno " + Native.getLastError() + ")");
        if (count == 0) return -1;
        System.arraycopy(buffer, 0, bytes, offset, (int) count);
        return (int) count;
    }

    @Override public void close() throws IOException {
        if (!closed) {
            closed = true;
            if (libc.close(descriptor) != 0) throw new IOException("unable to close memory file");
        }
    }
}
