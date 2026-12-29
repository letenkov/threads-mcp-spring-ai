package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.Map;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Platform;

/** Private file descriptor. Walk from / without following any supplied link. */
final class AppTokenDescriptor implements AutoCloseable {
    private static final NativeLibrary LIBC = NativeLibrary.getProcess();
    private static final Function OPEN = LIBC.getFunction("open");
    private static final Function OPEN_AT = LIBC.getFunction("openat");
    private static final Function CLOSE = LIBC.getFunction("close");
    private static final Function READ = LIBC.getFunction("read");
    private static final boolean ARM = Platform.ARCH.equals("aarch64");
    private static final boolean MAC = Platform.isMac();
    // O_RDONLY | O_CLOEXEC | O_NONBLOCK | O_NOFOLLOW. Linux arm64 has distinct path flags.
    private static final int LINUX_NOFOLLOW = ARM ? 0100000 : 0400000;
    private static final int FLAGS = MAC ? 0x1000000 | 4 | 0x100 : 02000000 | 04000 | LINUX_NOFOLLOW;
    private static final int DIRECTORY = MAC ? 0x100000 : (ARM ? 040000 : 0200000);
    private final int fd;

    private AppTokenDescriptor(int fd) throws IOException {
        require(fd >= 0);
        this.fd = fd;
    }

    static AppTokenDescriptor open(Path file, Map<String, Object> parent) throws IOException {
        require((MAC || Platform.isLinux()) && (ARM || Platform.ARCH.equals("x86-64")));
        require(file.isAbsolute() && file.equals(file.normalize()) && file.getNameCount() > 1);
        var dir = new AppTokenDescriptor(OPEN.invokeInt(new Object[] {"/", FLAGS | DIRECTORY}));
        try {
            for (Path component : file.getParent()) {
                var next = dir.child(component, DIRECTORY);
                dir.close();
                dir = next;
            }
            dir.verify(parent);
            return dir.child(file.getFileName(), 0);
        } finally {
            dir.close();
        }
    }

    private AppTokenDescriptor child(Path name, int extra) throws IOException {
        byte[] component = (name + "\0").getBytes(StandardCharsets.UTF_8);
        return new AppTokenDescriptor(OPEN_AT.invokeInt(new Object[] {fd, component, FLAGS | extra}));
    }

    void readVerified(Map<String, Object> expected, byte[] destination) throws IOException {
        long size = (long) expected.get("size");
        require(size > 0 && size < destination.length);
        verify(expected);
        try (var data = new Memory(size + 1)) {
            try {
                long offset = 0;
                while (offset <= size) {
                    long count = READ.invokeLong(new Object[] {fd, data.share(offset), size + 1 - offset});
                    require(count >= 0 && count <= size - offset);
                    if (count == 0) {
                        break;
                    }
                    offset += count;
                }
                require(offset == size);
                verify(expected);
                data.read(0, destination, 0, (int) size);
            } finally {
                data.clear();
            }
        }
    }

    private void verify(Map<String, Object> expected) throws IOException {
        if (MAC) {
            verifyDarwin(expected);
        } else {
            // Follow only the kernel reference to our own still-open descriptor.
            require(expected.equals(TokenFile.unixAttributes(Path.of("/proc/self/fd", Integer.toString(fd)))));
        }
    }

    // Same 64-bit Darwin stat layout as DarwinImage (macOS SDK sys/stat.h).
    private void verifyDarwin(Map<String, Object> expected) throws IOException {
        var stat = LIBC.getFunction(ARM ? "fstat" : "fstat$INODE64");
        try (var data = new Memory(144)) {
            require(stat.invokeInt(new Object[] {fd, data}) == 0);
            require(data.getInt(0) == ((Number) expected.get("dev")).intValue()
                    && Short.toUnsignedInt(data.getShort(4)) == (int) expected.get("mode")
                    && Short.toUnsignedInt(data.getShort(6)) == (int) expected.get("nlink")
                    && data.getLong(8) == (long) expected.get("ino")
                    && data.getInt(16) == (int) expected.get("uid")
                    && time(data, 48).equals(expected.get("lastModifiedTime"))
                    && time(data, 64).equals(expected.get("ctime"))
                    && data.getLong(96) == (long) expected.get("size"));
        }
    }

    private static FileTime time(Memory data, int offset) {
        return FileTime.from(Instant.ofEpochSecond(data.getLong(offset), data.getLong(offset + 8)));
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) {
            throw new IOException();
        }
    }

    @Override
    public void close() {
        CLOSE.invokeInt(new Object[] {fd});
    }
}
