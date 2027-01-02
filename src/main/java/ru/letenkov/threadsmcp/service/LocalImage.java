package ru.letenkov.threadsmcp.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.nio.file.SecureDirectoryStream;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFileAttributes;
import java.nio.file.attribute.PosixFilePermissions;
import java.nio.file.attribute.UserPrincipal;
import java.time.Duration;
import java.util.Set;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.ImageReason;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** The caller supplies one trusted root, never an MCP argument. */
final class LocalImage {
    static final int LIMIT = 8_000_000;
    private static final Pattern NAME = Pattern.compile("[\\p{L}0-9_-][\\p{L}0-9_. -]{0,95}\\.(?i:png|jpe?g)");
    private static final Set<OpenOption> READ = Set.of(StandardOpenOption.READ, NOFOLLOW_LINKS);
    private final Path folder;
    private final LongSupplier clock;

    static final class Rejection extends IOException {
        final ImageReason reason;

        Rejection(ImageReason reason) {
            super("IMAGE_UNAVAILABLE");
            this.reason = reason;
        }
    }

    LocalImage(Path folder, LongSupplier clock) {
        this.folder = folder;
        this.clock = clock;
    }

    byte[] prepare(String raw, Predicate<String> consent) throws IOException {
        return prepare(raw, consent, () -> {});
    }

    byte[] prepare(String raw, Predicate<String> consent, Runnable afterOpen) throws IOException {
        return prepare(raw, consent, () -> {}, afterOpen);
    }

    // Test seams for deterministic directory and file replacement during an approved read.
    byte[] prepare(String raw, Predicate<String> consent, Runnable beforeOpen, Runnable afterOpen) throws IOException {
        try {
            require(
                    raw != null && raw.length() <= 320 && folder.isAbsolute() && folder.equals(folder.normalize()),
                    ImageReason.PATH_POLICY);
            Path file = Path.of(raw);
            require(
                    folder.equals(file.getParent())
                            && raw.equals(file.toString())
                            && NAME.matcher(file.getFileName().toString()).matches()
                            && raw.codePoints()
                                    .noneMatch(c -> Character.isISOControl(c)
                                            || Character.getType(c) == Character.FORMAT
                                            || c == 0x2028
                                            || c == 0x2029),
                    ImageReason.PATH_POLICY);
            long start = clock.getAsLong();
            require(consent != null
                    && consent.test(raw)
                    && !Thread.currentThread().isInterrupted()
                    && clock.getAsLong() - start < Duration.ofSeconds(90).toNanos());
            return ImageSnapshot.encode(read(file, beforeOpen, afterOpen), raw.matches("(?is).*\\.png"));
        } catch (ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure refusal) {
            throw refusal;
        } catch (Rejection rejected) {
            throw rejected;
        } catch (ImageSnapshot.UnsupportedProfile rejected) {
            throw new Rejection(ImageReason.UNSUPPORTED_FORMAT);
        } catch (IOException | RuntimeException failed) {
            // Provider exceptions can include a private path or metadata.
            throw new IOException("IMAGE_UNAVAILABLE");
        }
    }

    static void require(boolean valid, ImageReason reason) throws IOException {
        if (!valid) {
            throw new Rejection(reason);
        }
    }

    static void require(boolean valid) throws IOException {
        if (!valid) {
            throw new IOException("INVALID_IMAGE");
        }
    }

    private static PosixFileAttributes attrs(Path p) throws IOException {
        return Files.readAttributes(p, PosixFileAttributes.class, NOFOLLOW_LINKS);
    }

    private PosixFileAttributes directory(UserPrincipal owner) throws IOException {
        for (Path dir = folder; dir != null; dir = dir.getParent()) {
            require(attrs(dir).isDirectory());
        }
        var a = attrs(folder);
        require(a.fileKey() != null
                && a.owner().equals(owner)
                && a.permissions().equals(PosixFilePermissions.fromString("rwx------"))
                && folder.equals(folder.toRealPath()));
        return a;
    }

    private static PosixFileAttributes regular(Path file, UserPrincipal owner) throws IOException {
        var a = attrs(file);
        require(a.isRegularFile()
                && a.fileKey() != null
                && a.owner().equals(owner)
                && a.size() > 0
                && !Files.isHidden(file)
                && file.equals(file.toRealPath())
                && Integer.valueOf(1).equals(Files.getAttribute(file, "unix:nlink", NOFOLLOW_LINKS)));
        require(a.size() <= LIMIT, ImageReason.SIZE_LIMIT);
        return a;
    }

    private byte[] read(Path file, Runnable beforeOpen, Runnable afterOpen) throws IOException {
        require(folder.equals(file.getParent()));
        var owner = folder.getFileSystem()
                .getUserPrincipalLookupService()
                .lookupPrincipalByName(System.getProperty("user.name"));
        var dir = directory(owner);
        var before = regular(file, owner);
        var changed = (FileTime) Files.getAttribute(file, "unix:ctime", NOFOLLOW_LINKS);
        byte[] snapshot;
        if (System.getProperty("os.name").equals("Mac OS X")) {
            require(Files.getFileStore(folder).type().equalsIgnoreCase("apfs"));
            try {
                snapshot = DarwinImage.read(folder, file, dir, before, changed, beforeOpen, afterOpen);
            } catch (LinkageError unavailable) {
                throw new IOException("IMAGE_UNAVAILABLE");
            }
        } else {
            snapshot = readSecure(file, dir, before, afterOpen);
        }
        var after = regular(file, owner);
        require(dir.fileKey().equals(directory(owner).fileKey())
                && before.fileKey().equals(after.fileKey())
                && before.size() == after.size()
                && before.lastModifiedTime().equals(after.lastModifiedTime())
                && changed.equals(Files.getAttribute(file, "unix:ctime", NOFOLLOW_LINKS)));
        return snapshot;
    }

    private byte[] readSecure(Path file, PosixFileAttributes dir, PosixFileAttributes before, Runnable afterOpen)
            throws IOException {
        var bytes = ByteBuffer.allocate((int) before.size() + 1);
        try (var stream = Files.newDirectoryStream(folder)) {
            if (!(stream instanceof SecureDirectoryStream<Path> secure)) {
                throw new IOException("IMAGE_UNAVAILABLE");
            }
            var pinned =
                    secure.getFileAttributeView(BasicFileAttributeView.class).readAttributes();
            require(dir.fileKey().equals(pinned.fileKey()));
            var relative = secure.getFileAttributeView(file.getFileName(), BasicFileAttributeView.class, NOFOLLOW_LINKS)
                    .readAttributes();
            require(before.fileKey().equals(relative.fileKey()));
            try (var opened = secure.newByteChannel(file.getFileName(), READ)) {
                afterOpen.run();
                require(opened.size() == before.size());
                while (bytes.hasRemaining() && opened.read(bytes) > 0) {
                    /* bounded snapshot */
                }
                require(bytes.position() == before.size() && opened.size() == before.size());
            }
        }
        return java.util.Arrays.copyOf(bytes.array(), bytes.position());
    }
}
