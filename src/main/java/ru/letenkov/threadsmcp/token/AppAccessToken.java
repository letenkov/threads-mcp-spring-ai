package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Optional;

import com.sun.security.auth.module.UnixSystem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import static java.nio.charset.StandardCharsets.US_ASCII;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Isolated startup snapshot on a trusted local Unix volume. Not registered with Spring. */
public final class AppAccessToken {
    private static final Logger LOG = LoggerFactory.getLogger(AppAccessToken.class);
    private static final int MAX_BYTES = 8192;
    private final transient byte[] secret;

    public record Access(boolean enabled, boolean clientAllowed, boolean transportVerified) {
        public boolean allowed() {
            return enabled && clientAllowed && transportVerified;
        }
    }

    private AppAccessToken(byte[] bytes, int length) {
        secret = Arrays.copyOf(bytes, length);
    }

    public static Optional<AppAccessToken> load(Access access, Path file, Path userStore) {
        if (!access.allowed()) {
            return Optional.empty();
        }
        try {
            return Optional.of(read(file, userStore));
        } catch (IOException
                | UnsupportedOperationException
                | SecurityException
                | IllegalArgumentException
                | LinkageError ignored) {
            // File system exceptions can expose the secret location.
            LOG.warn("Trending Topics unavailable: invalid app credential file");
            return Optional.empty();
        }
    }

    /** Only for the dedicated HTTPS transport. Never log the returned value. */
    public String authorizationHeader() {
        return "Bearer " + new String(secret, US_ASCII);
    }

    @Override
    public String toString() {
        return "AppAccessToken[redacted]";
    }

    private static AppAccessToken read(Path file, Path userStore) throws IOException {
        if (file == null
                || file.getFileSystem() != FileSystems.getDefault()
                || !file.isAbsolute()
                || file.getFileName() == null
                || !file.equals(file.normalize())
                || !file.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            throw new IOException();
        }
        long uid = new UnixSystem().getUid();
        var directory = TokenFile.checkDirectory(file, uid);
        var before = TokenFile.checkedAttributes(file, uid, true);
        long size = (long) before.get("size");
        if (size < 1 || size > MAX_BYTES || sameStore(file, userStore)) {
            throw new IOException();
        }

        byte[] buffer = new byte[MAX_BYTES + 1];
        try (var input = AppTokenDescriptor.open(file, directory)) {
            input.readVerified(before, buffer);
            if (!directory.equals(TokenFile.checkDirectory(file, uid))
                    || !before.equals(TokenFile.checkedAttributes(file, uid, true))
                    || sameStore(file, userStore)) {
                throw new IOException();
            }
            return parse(buffer, Math.toIntExact(size));
        } finally {
            Arrays.fill(buffer, (byte) 0);
        }
    }

    private static boolean sameStore(Path file, Path userStore) throws IOException {
        return userStore != null && !Files.notExists(userStore, NOFOLLOW_LINKS) && Files.isSameFile(file, userStore);
    }

    private static AppAccessToken parse(byte[] bytes, int length) throws IOException {
        if (bytes[length - 1] == '\n') {
            length--;
            if (length > 0 && bytes[length - 1] == '\r') {
                length--;
            }
        }
        if (length == 0) {
            throw new IOException();
        }
        for (int i = 0; i < length; i++) {
            if (bytes[i] < '!' || bytes[i] > '~') {
                throw new IOException();
            }
        }
        return new AppAccessToken(bytes, length);
    }
}
