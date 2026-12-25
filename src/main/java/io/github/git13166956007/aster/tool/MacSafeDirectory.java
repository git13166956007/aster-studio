package io.github.git13166956007.aster.tool;

import com.sun.jna.Library;
import com.sun.jna.Native;
import com.sun.jna.Platform;
import com.sun.jna.Pointer;
import com.sun.jna.Structure;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystemException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Directory traversal anchored to no-follow descriptors on macOS. */
public final class MacSafeDirectory {
    private static final int DIRECTORY_FLAGS = 0x00100000 | 0x00000100 | 0x01000000;
    private static volatile boolean useLegacySymbol;
    private static volatile boolean useLegacyStatSymbol;
    private interface LibC extends Library {
        int open(String path, int flags, Object... mode);
        int openat(int parentFd, String path, int flags, Object... mode);
        int mkdirat(int parentFd, String path, int mode);
        int close(int fd);
        Pointer fdopendir(int fd);
        int dirfd(Pointer directory);
        Pointer readdir$INODE64(Pointer directory);
        Pointer readdir(Pointer directory);
        int closedir(Pointer directory);
        int fstatat(int parentFd, String name, Stat64 stat, int flags);
        int fstatat$INODE64(int parentFd, String name, Stat64 stat, int flags);
        int unlinkat(int parentFd, String name, int flags);
    }

    @Structure.FieldOrder({"device", "mode", "links", "inode", "uid", "gid", "rdev", "atimeSeconds",
            "atimeNanos", "mtimeSeconds", "mtimeNanos", "ctimeSeconds", "ctimeNanos", "birthSeconds",
            "birthNanos", "size", "blocks", "blockSize", "flags", "generation", "reserved", "extra"})
    public static final class Stat64 extends Structure {
        public int device;
        public short mode, links;
        public long inode;
        public int uid, gid, rdev;
        public long atimeSeconds, atimeNanos, mtimeSeconds, mtimeNanos, ctimeSeconds, ctimeNanos;
        public long birthSeconds, birthNanos, size, blocks;
        public int blockSize, flags, generation, reserved;
        public long[] extra = new long[2];
    }

    static List<String> list(Path root, Path relative, boolean recursive, int maximum) throws IOException {
        if (!Platform.isMac()) throw new IOException("native directory access is only available on macOS");
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int fd = libc.open(root.toString(), DIRECTORY_FLAGS, 0);
        if (fd < 0) throw failure(root);
        try {
            if (!relative.toString().isBlank()) {
                for (Path segment : relative) {
                    int child = libc.openat(fd, segment.toString(), DIRECTORY_FLAGS, 0);
                    if (child < 0) throw failure(root.resolve(relative));
                    libc.close(fd);
                    fd = child;
                }
            }
            List<String> result = new ArrayList<>();
            // fdopendir takes ownership of the descriptor, including on close.
            int owned = fd;
            fd = -1;
            collect(libc, owned, relative, recursive, maximum, result);
            return result;
        } finally {
            if (fd >= 0) libc.close(fd);
        }
    }

    static void ensure(Path root, Path relative) throws IOException {
        if (!Platform.isMac()) throw new IOException("native directory access is only available on macOS");
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int fd = libc.open(root.toString(), DIRECTORY_FLAGS, 0);
        if (fd < 0) throw failure(root);
        try {
            for (Path segment : relative) {
                String name = segment.toString();
                if (libc.mkdirat(fd, name, 0700) != 0 && Native.getLastError() != 17) {
                    throw failure(root.resolve(relative));
                }
                int child = libc.openat(fd, name, DIRECTORY_FLAGS, 0);
                if (child < 0) throw failure(root.resolve(relative));
                libc.close(fd);
                fd = child;
            }
        } finally {
            libc.close(fd);
        }
    }

    /** Deletes only expired, recognizable tool logs under the anchored workspace log directory. */
    public static long cleanupLogs(Path root, java.time.Instant cutoff) throws IOException {
        if (!Platform.isMac()) throw new IOException("native directory access is only available on macOS");
        LibC libc = Native.load(Platform.C_LIBRARY_NAME, LibC.class);
        int fd = libc.open(root.toRealPath().toString(), DIRECTORY_FLAGS, 0);
        if (fd < 0) throw failure(root);
        try {
            for (String name : List.of(".aster", "tool-output")) {
                int child = libc.openat(fd, name, DIRECTORY_FLAGS, 0);
                if (child < 0) return 0;
                libc.close(fd);
                fd = child;
            }
            Pointer directory = libc.fdopendir(fd);
            if (directory == null) throw failure(root);
            fd = -1;
            long deleted = 0;
            try {
                Pointer item;
                while ((item = next(libc, directory)) != null) {
                    int length = Short.toUnsignedInt(item.getShort(18));
                    if (length < 1 || length > 1023) throw new IOException("invalid native directory entry");
                    String name = new String(item.getByteArray(21, length), StandardCharsets.UTF_8);
                    if (!name.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}-[A-Za-z0-9_-]+\\.log")) continue;
                    Stat64 stat = new Stat64();
                    int status;
                    if (useLegacyStatSymbol) status = libc.fstatat(libc.dirfd(directory), name, stat, 0x20);
                    else {
                        try { status = libc.fstatat$INODE64(libc.dirfd(directory), name, stat, 0x20); }
                        catch (UnsatisfiedLinkError unavailable) {
                            useLegacyStatSymbol = true;
                            status = libc.fstatat(libc.dirfd(directory), name, stat, 0x20);
                        }
                    }
                    if (status != 0 || (Short.toUnsignedInt(stat.mode) & 0170000) != 0100000) continue;
                    java.time.Instant modified = java.time.Instant.ofEpochSecond(stat.mtimeSeconds, stat.mtimeNanos);
                    if (modified.isBefore(cutoff) && libc.unlinkat(libc.dirfd(directory), name, 0) == 0) deleted++;
                }
                return deleted;
            } finally {
                libc.closedir(directory);
            }
        } finally {
            if (fd >= 0) libc.close(fd);
        }
    }

    private static void collect(LibC libc, int fd, Path prefix, boolean recursive,
                                int maximum, List<String> result) throws IOException {
        Pointer directory = libc.fdopendir(fd);
        if (directory == null) {
            int errno = Native.getLastError();
            libc.close(fd);
            throw new IOException("unable to open directory (errno " + errno + ")");
        }
        try {
            Pointer item;
            while (result.size() < maximum && (item = next(libc, directory)) != null) {
                int length = Short.toUnsignedInt(item.getShort(18));
                if (length < 1 || length > 1023) throw new IOException("invalid native directory entry");
                String name = new String(item.getByteArray(21, length), StandardCharsets.UTF_8);
                if (name.equals(".") || name.equals("..")) continue;
                Path path = prefix.resolve(name);
                result.add(path.toString().replace('\\', '/'));
                int type = Byte.toUnsignedInt(item.getByte(20));
                if (recursive && (type == 4 || type == 0) && result.size() < maximum) {
                    int child = libc.openat(libc.dirfd(directory), name, DIRECTORY_FLAGS, 0);
                    if (child >= 0) collect(libc, child, path, true, maximum, result);
                }
            }
        } finally {
            libc.closedir(directory);
        }
    }

    private static Pointer next(LibC libc, Pointer directory) {
        if (useLegacySymbol) return libc.readdir(directory);
        try { return libc.readdir$INODE64(directory); }
        catch (UnsatisfiedLinkError unavailable) { useLegacySymbol = true; return libc.readdir(directory); }
    }

    private static IOException failure(Path path) {
        return new FileSystemException(path.toString(), null,
                "native directory operation failed (errno " + Native.getLastError() + ")");
    }

    private MacSafeDirectory() { }
}
