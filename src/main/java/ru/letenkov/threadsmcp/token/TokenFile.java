package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;

import com.sun.security.auth.module.UnixSystem;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Read-only access on a trusted local Unix volume. Never opens the lock file. */
final class TokenFile {
    static final int MAX_BYTES = 64 * 1024;
    static final String TEMP_PREFIX = ".threads-token-";
    final Path file;
    final String ownerId;
    final long uid;

    TokenFile(Path file, String ownerId) throws IOException {
        if (file == null
                || !file.isAbsolute()
                || !file.equals(file.normalize())
                || file.getFileName() == null
                || ownerId == null
                || !ownerId.matches("[0-9]{1,32}")) {
            throw new IOException("Expected an absolute token path and account ID");
        }
        String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (name.startsWith(".env")
                || name.endsWith(".lock")
                || name.startsWith(TEMP_PREFIX)
                || !file.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            throw new IOException("Unsupported token storage location");
        }
        this.file = file;
        this.ownerId = ownerId;
        this.uid = new UnixSystem().getUid();
        checkDirectory();
    }

    static FileAttribute<?> privateMode() {
        return PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    }

    private static Map<String, Object> attributes(Path path) throws IOException {
        return unixAttributes(path, NOFOLLOW_LINKS);
    }

    static Map<String, Object> unixAttributes(Path path, LinkOption... options) throws IOException {
        return Files.readAttributes(
                path,
                "unix:dev,ino,uid,mode,nlink,fileKey,isDirectory,isRegularFile,size,lastModifiedTime,ctime",
                options);
    }

    void checkDirectory() throws IOException {
        checkDirectory(file, uid);
    }

    static Map<String, Object> checkDirectory(Path file, long uid) throws IOException {
        Path parent = file.getParent();
        Path dir = file.getRoot();
        while (true) {
            var attrs = attributes(dir);
            long owner = ((Number) attrs.get("uid")).longValue();
            int mode = (int) attrs.get("mode");
            boolean trustedSticky = owner == 0 && (mode & 01000) != 0;
            if (!(boolean) attrs.get("isDirectory")
                    || (owner != uid && owner != 0)
                    || ((mode & 0022) != 0 && !trustedSticky)
                    || (dir.equals(parent) && (owner != uid || (mode & 07777) != 0700))) {
                throw new IOException("Unsafe token directory or ancestor");
            }
            boolean build =
                    dir.getFileName() != null && dir.getFileName().toString().equalsIgnoreCase("target");
            if (build || Files.exists(dir.resolve(".git"), NOFOLLOW_LINKS)) {
                throw new IOException("Keep token storage outside Git and build directories");
            }
            if (dir.equals(parent)) {
                return attrs;
            }
            dir = dir.resolve(parent.getName(dir.getNameCount()));
        }
    }

    static Object checkFile(Path path, long uid) throws IOException {
        return checkedAttributes(path, uid).get("fileKey");
    }

    private static Map<String, Object> checkedAttributes(Path path, long uid) throws IOException {
        return checkedAttributes(path, uid, false);
    }

    static Map<String, Object> checkedAttributes(Path path, long uid, boolean allowReadOnly) throws IOException {
        var attrs = attributes(path);
        int mode = (int) attrs.get("mode") & 07777;
        if (!(boolean) attrs.get("isRegularFile")
                || ((Number) attrs.get("uid")).longValue() != uid
                || (mode != 0600 && !(allowReadOnly && mode == 0400))
                || (int) attrs.get("nlink") != 1
                || attrs.get("fileKey") == null) {
            throw new IOException("Expected a private owner-only regular file");
        }
        return attrs;
    }

    @FunctionalInterface
    interface Read {
        byte[] bytes(Path path) throws IOException;
    }

    byte[] read() throws IOException {
        return read(TokenFile::readBytes);
    }

    static byte[] readBytes(Path path) throws IOException {
        try (var in = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            return in.readNBytes(MAX_BYTES + 1);
        }
    }

    // Only absence before the first check permits v1 bootstrap.
    byte[] read(Read read) throws IOException {
        checkDirectory();
        Map<String, Object> before;
        try {
            before = checkedAttributes(file, uid);
        } catch (NoSuchFileException missing) {
            return null;
        }
        for (int attempt = 0; attempt < 3; attempt++) {
            if ((long) before.get("size") > MAX_BYTES) {
                throw invalid();
            }
            byte[] data = read.bytes(file);
            checkDirectory();
            var after = checkedAttributes(file, uid);
            if (before.equals(after) && data.length == (long) after.get("size")) {
                return data;
            }
            before = after;
        }
        throw invalid();
    }

    static IOException invalid() {
        return new IOException("Invalid or incompatible Threads token state");
    }

    static void validate(TokenState state) throws IOException {
        if (state == null
                || state.kind() != TokenState.Kind.LONG
                || state.accessToken() == null
                || !state.accessToken().matches("[!-~]+")
                || state.scopes() != null && state.scopes().stream().anyMatch(String::isBlank)) {
            throw invalid();
        }
    }
}
