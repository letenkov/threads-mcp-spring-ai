package ru.letenkov.threadsmcp.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributes;
import java.time.Instant;

import com.sun.jna.Function;
import com.sun.jna.Memory;
import com.sun.jna.NativeLibrary;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static ru.letenkov.threadsmcp.service.LocalImage.require;

/** Darwin 64-bit ABI only. Keep both descriptors open through the last identity check. */
final class DarwinImage {
    private static final int NOFOLLOW = 0x100;
    private static final int DIRECTORY = 0x100000;
    private static final int CLOEXEC = 0x1000000;
    private static final int NONBLOCK = 4;
    private static final int FLAGS = NOFOLLOW | CLOEXEC | NONBLOCK; // O_RDONLY is zero
    private static final NativeLibrary LIBC = NativeLibrary.getProcess();
    private static final Function OPEN = LIBC.getFunction("open");
    private static final Function OPEN_AT = LIBC.getFunction("openat");
    private static final Function CLOSE = LIBC.getFunction("close");
    private static final Function READ = LIBC.getFunction("read");
    private static final Function UID = LIBC.getFunction("geteuid");
    private static final Function STAT = LIBC.getFunction(
            switch (System.getProperty("os.arch")) {
                case "aarch64" -> "fstat";
                case "x86_64", "amd64" -> "fstat$INODE64";
                default -> throw new UnsupportedOperationException();
            });

    private DarwinImage() {}

    // dev and ino must come from the same observation. Tie it back to the Java fileKey
    // and recheck the complete path after reading in LocalImage.
    private record Identity(int device, long inode) {
        static Identity of(Path path, PosixFileAttributes expected) throws IOException {
            var a = Files.readAttributes(path, "unix:dev,ino,fileKey", NOFOLLOW_LINKS);
            require(expected.fileKey().equals(a.get("fileKey")));
            return new Identity(((Number) a.get("dev")).intValue(), (long) a.get("ino"));
        }
    }

    private record Descriptor(int fd) implements AutoCloseable {
        static Descriptor checked(int fd) throws IOException {
            require(fd >= 0);
            return new Descriptor(fd);
        }

        Descriptor child(Path name, int flags) throws IOException {
            require(!name.isAbsolute()
                    && name.getNameCount() == 1
                    && !name.toString().equals(".")
                    && !name.toString().equals(".."));
            byte[] component = (name + "\0").getBytes(StandardCharsets.UTF_8);
            return checked(OPEN_AT.invokeInt(new Object[] {fd, component, FLAGS | flags}));
        }

        @Override
        public void close() {
            CLOSE.invokeInt(new Object[] {fd});
        }

        // Offsets from macOS SDK sys/stat.h, __DARWIN_STRUCT_STAT64 (144 bytes).
        void verify(Identity id, boolean directory, long size, FileTime changed, FileTime modified) throws IOException {
            try (var stat = new Memory(144)) {
                require(STAT.invokeInt(new Object[] {fd, stat}) == 0);
                require(stat.getInt(0) == id.device
                        && stat.getLong(8) == id.inode
                        && stat.getInt(16) == UID.invokeInt(new Object[0]));
                int mode = Short.toUnsignedInt(stat.getShort(4));
                if (directory) {
                    require(mode == 0040700);
                } else {
                    require((mode & 0170000) == 0100000
                            && stat.getShort(6) == 1
                            && stat.getLong(96) == size
                            && (stat.getInt(116) & 0x8000) == 0
                            && modified.equals(time(stat, 48))
                            && changed.equals(time(stat, 64)));
                }
            }
        }

        private static FileTime time(Memory stat, int offset) {
            return FileTime.from(Instant.ofEpochSecond(stat.getLong(offset), stat.getLong(offset + 8)));
        }

        byte[] bytes(int size) throws IOException {
            try (var buffer = new Memory(size + 1L)) {
                int offset = 0;
                while (offset <= size) {
                    long count = READ.invokeLong(new Object[] {fd, buffer.share(offset), size + 1L - offset});
                    require(count >= 0 && count <= size - offset);
                    if (count == 0) {
                        break;
                    }
                    offset += (int) count;
                }
                require(offset == size);
                return buffer.getByteArray(0, size);
            }
        }
    }

    private static Descriptor directory(Path folder) throws IOException {
        require(folder.isAbsolute() && folder.getNameCount() > 0);
        Descriptor current = Descriptor.checked(OPEN.invokeInt(new Object[] {"/", FLAGS | DIRECTORY}));
        try {
            for (Path component : folder) {
                var next = current.child(component, DIRECTORY);
                current.close();
                current = next;
            }
            return current;
        } catch (IOException | RuntimeException | Error failure) {
            current.close();
            throw failure;
        }
    }

    static byte[] read(
            Path folder,
            Path file,
            PosixFileAttributes dir,
            PosixFileAttributes before,
            FileTime changed,
            Runnable beforeOpen,
            Runnable afterOpen)
            throws IOException {
        require(folder.equals(file.getParent()) && before.size() > 0 && before.size() <= LocalImage.LIMIT);
        var parent = Identity.of(folder, dir);
        var source = Identity.of(file, before);
        Path name = file.getFileName();
        try (var root = directory(folder)) {
            root.verify(parent, true, 0, null, null);
            beforeOpen.run();
            try (var opened = root.child(name, 0)) {
                opened.verify(source, false, before.size(), changed, before.lastModifiedTime());
                afterOpen.run();
                byte[] result = opened.bytes(Math.toIntExact(before.size()));
                opened.verify(source, false, before.size(), changed, before.lastModifiedTime());
                root.verify(parent, true, 0, null, null);
                return result;
            }
        }
    }
}
