package io.github.git13166956007.aster.tool;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.channels.NonReadableChannelException;
import java.nio.channels.NonWritableChannelException;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileSystemException;
import java.nio.file.NoSuchFileException;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;

/** macOS fallback for filesystems without Java SecureDirectoryStream support. */
final class MacSafeFileChannel implements SeekableByteChannel {
    private interface LibC extends Library {
        int open(String path, int flags, Object... mode);
        int openat(int parentFd, String path, int flags, Object... mode);
        long read(int fd, byte[] data, long count);
        long write(int fd, byte[] data, long count);
        long lseek(int fd, long offset, int whence);
        int ftruncate(int fd, long length);
        int fsync(int fd);
        int fchmod(int fd, int mode);
        int renameat(int fromDirectory, String from, int toDirectory, String to);
        int unlinkat(int directory, String name, int flags);
        int fstatat(int directory, String name, MacSafeDirectory.Stat64 stat, int flags);
        int fstatat$INODE64(int directory, String name, MacSafeDirectory.Stat64 stat, int flags);
        int close(int fd);
    }

    private static final int O_NOFOLLOW = 0x00000100;
    private static final int O_CREAT = 0x00000200;
    private static final int O_TRUNC = 0x00000400;
    private static final int O_EXCL = 0x00000800;
    private static final int O_CLOEXEC = 0x01000000;
    private static final int O_DIRECTORY = 0x00100000;
    private static final int SEEK_SET = 0;
    private static final int SEEK_CUR = 1;
    private static final int SEEK_END = 2;

    private final LibC libc;
    private final int fd;
    private final Path path;
    private final boolean readable;
    private final boolean writable;
    private boolean open = true;

    static boolean supported() { return Platform.isMac(); }

    /** Replace an existing regular file through a pinned parent directory, without truncating it. */
    static void atomicReplace(Path root, Path relative, byte[] expected, byte[] replacement) throws IOException {
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int directory = libc.open(root.toString(), O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC, 0);
        if (directory < 0) throw failure(root, Native.getLastError());
        String temporary = ".aster-patch-" + java.util.UUID.randomUUID();
        boolean created = false;
        try {
            for (int i = 0; i < relative.getNameCount() - 1; i++) {
                int next = libc.openat(directory, relative.getName(i).toString(), O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC, 0);
                if (next < 0) throw failure(root.resolve(relative), Native.getLastError());
                libc.close(directory);
                directory = next;
            }
            String name = relative.getFileName().toString();
            MacSafeDirectory.Stat64 stat = new MacSafeDirectory.Stat64();
            int status;
            try { status = libc.fstatat$INODE64(directory, name, stat, 0x20); }
            catch (UnsatisfiedLinkError ignored) { status = libc.fstatat(directory, name, stat, 0x20); }
            if (status != 0 || (Short.toUnsignedInt(stat.mode) & 0170000) != 0100000)
                throw new IOException("patch target is not a regular file");
            int fd = libc.openat(directory, temporary, 1 | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
            if (fd < 0) throw failure(root.resolve(relative), Native.getLastError());
            created = true;
            try (var output = new MacSafeFileChannel(libc, fd, root.resolve(relative), false, true)) {
                if (libc.fchmod(fd, Short.toUnsignedInt(stat.mode) & 0777) != 0)
                    throw failure(root.resolve(relative), Native.getLastError());
                ByteBuffer bytes = ByteBuffer.wrap(replacement);
                while (bytes.hasRemaining()) output.write(bytes);
                if (libc.fsync(fd) != 0) throw failure(root.resolve(relative), Native.getLastError());
            }
            int original = libc.openat(directory, name, O_NOFOLLOW | O_CLOEXEC, 0);
            if (original < 0) throw failure(root.resolve(relative), Native.getLastError());
            try (var input = new MacSafeFileChannel(libc, original, root.resolve(relative), true, false)) {
                if (input.size() != expected.length) throw new IOException("patch target changed during edit");
                ByteBuffer current = ByteBuffer.allocate(expected.length + 1);
                while (current.hasRemaining() && input.read(current) != -1) { }
                if (!java.util.Arrays.equals(expected, java.util.Arrays.copyOf(current.array(), current.position())))
                    throw new IOException("patch target changed during edit");
            }
            if (libc.renameat(directory, temporary, directory, name) != 0)
                throw failure(root.resolve(relative), Native.getLastError());
            created = false;
        } finally {
            if (created) libc.unlinkat(directory, temporary, 0);
            libc.close(directory);
        }
    }

    static MacSafeFileChannel open(Path root, Path relative, Set<OpenOption> options) throws IOException {
        if (!supported()) throw new IOException("native safe file access is only available on macOS");
        Path path = root.resolve(relative);
        boolean read = options.contains(StandardOpenOption.READ);
        boolean write = options.contains(StandardOpenOption.WRITE);
        if (!read && !write) read = true;
        int flags = read && write ? 2 : write ? 1 : 0;
        flags |= O_NOFOLLOW | O_CLOEXEC;
        if (options.contains(StandardOpenOption.CREATE)) flags |= O_CREAT;
        if (options.contains(StandardOpenOption.CREATE_NEW)) flags |= O_CREAT | O_EXCL;
        if (options.contains(StandardOpenOption.TRUNCATE_EXISTING)) flags |= O_TRUNC;
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int directory = libc.open(root.toString(), O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC, 0);
        if (directory < 0) throw failure(root, Native.getLastError());
        try {
            for (int i = 0; i < relative.getNameCount() - 1; i++) {
                int next = libc.openat(directory, relative.getName(i).toString(),
                        O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC, 0);
                if (next < 0) throw failure(path, Native.getLastError());
                libc.close(directory);
                directory = next;
            }
            int fd = libc.openat(directory, relative.getFileName().toString(), flags, 0600);
            if (fd < 0) throw failure(path, Native.getLastError());
            return new MacSafeFileChannel(libc, fd, path, read, write);
        } finally {
            libc.close(directory);
        }
    }

    private MacSafeFileChannel(LibC libc, int fd, Path path, boolean readable, boolean writable) {
        this.libc = libc;
        this.fd = fd;
        this.path = path;
        this.readable = readable;
        this.writable = writable;
    }

    @Override public synchronized int read(ByteBuffer destination) throws IOException {
        ensureOpen();
        if (!readable) throw new NonReadableChannelException();
        if (!destination.hasRemaining()) return 0;
        byte[] bytes = new byte[Math.min(destination.remaining(), 65536)];
        long count = libc.read(fd, bytes, bytes.length);
        if (count < 0) throw failure(path, Native.getLastError());
        if (count == 0) return -1;
        destination.put(bytes, 0, (int) count);
        return (int) count;
    }

    @Override public synchronized int write(ByteBuffer source) throws IOException {
        ensureOpen();
        if (!writable) throw new NonWritableChannelException();
        if (!source.hasRemaining()) return 0;
        int length = Math.min(source.remaining(), 65536);
        byte[] bytes = new byte[length];
        source.duplicate().get(bytes);
        long count = libc.write(fd, bytes, length);
        if (count < 0) throw failure(path, Native.getLastError());
        source.position(source.position() + (int) count);
        return (int) count;
    }

    @Override public synchronized long position() throws IOException { return seek(0, SEEK_CUR); }
    @Override public synchronized SeekableByteChannel position(long value) throws IOException {
        if (value < 0) throw new IllegalArgumentException("negative position");
        seek(value, SEEK_SET);
        return this;
    }
    @Override public synchronized long size() throws IOException {
        long position = position();
        long length = seek(0, SEEK_END);
        seek(position, SEEK_SET);
        return length;
    }
    @Override public synchronized SeekableByteChannel truncate(long size) throws IOException {
        ensureOpen();
        if (!writable) throw new NonWritableChannelException();
        if (size < 0) throw new IllegalArgumentException("negative size");
        if (size < size()) {
            if (libc.ftruncate(fd, size) != 0) throw failure(path, Native.getLastError());
            if (position() > size) position(size);
        }
        return this;
    }
    @Override public synchronized boolean isOpen() { return open; }
    @Override public synchronized void close() throws IOException {
        if (!open) return;
        open = false;
        if (libc.close(fd) != 0) throw failure(path, Native.getLastError());
    }

    private long seek(long offset, int whence) throws IOException {
        ensureOpen();
        long result = libc.lseek(fd, offset, whence);
        if (result < 0) throw failure(path, Native.getLastError());
        return result;
    }

    private void ensureOpen() throws ClosedChannelException { if (!open) throw new ClosedChannelException(); }

    private static IOException failure(Path path, int errno) {
        if (errno == 2) return new NoSuchFileException(path.toString());
        if (errno == 17) return new FileAlreadyExistsException(path.toString());
        return new FileSystemException(path.toString(), null, "native file operation failed (errno " + errno + ")");
    }
}
