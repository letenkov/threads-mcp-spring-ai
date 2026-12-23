package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.sun.security.auth.module.UnixSystem;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/** Local Unix files only. The operator provisions a private directory on a trusted volume. */
public final class FileTokenStore implements TokenStore {
    private static final int MAX_BYTES = 64 * 1024;
    private static final String TEMP_PREFIX = ".threads-token-";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    // On POSIX, closing another descriptor for the same inode can release a process lock.
    private static final Set<Object> HELD = ConcurrentHashMap.newKeySet();

    private final Path file;
    private final Path lockFile;
    private final String ownerId;
    private final long uid;
    private final Object lockKey;
    private final FileLock lock;
    private final Replace replace;
    private boolean closed;

    @FunctionalInterface
    interface Replace {
        void move(Path temporary, Path destination) throws IOException;
    }

    public FileTokenStore(Path file, String ownerId) throws IOException {
        this(file, ownerId, (from, to) -> Files.move(from, to, ATOMIC_MOVE, REPLACE_EXISTING));
    }

    FileTokenStore(Path file, String ownerId, Replace replace) throws IOException {
        if (file == null || !file.isAbsolute() || !file.equals(file.normalize()) || file.getFileName() == null
                || ownerId == null || !ownerId.matches("[0-9]{1,32}")) {
            throw new IOException("Expected an absolute token path and account ID");
        }
        String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (name.startsWith(".env") || name.endsWith(".lock") || name.startsWith(TEMP_PREFIX)
                || !file.getFileSystem().supportedFileAttributeViews().contains("unix")) {
            throw new IOException("Unsupported token storage location");
        }
        this.file = file;
        this.ownerId = ownerId;
        this.replace = replace;
        this.uid = new UnixSystem().getUid();
        this.lockFile = file.resolveSibling(file.getFileName() + ".lock");
        checkDirectory();
        try {
            Files.createFile(lockFile, privateMode());
        } catch (FileAlreadyExistsException existing) {
            // Keep the lock inode stable across restarts.
        }
        lockKey = checkFile(lockFile, uid);
        if (!HELD.add(lockKey)) throw busy();
        try {
            lock = acquire(lockFile);
        } catch (IOException | RuntimeException e) {
            HELD.remove(lockKey);
            throw e;
        }
    }

    private static FileLock acquire(Path path) throws IOException {
        FileChannel channel = FileChannel.open(path, WRITE, NOFOLLOW_LINKS);
        try {
            FileLock result = channel.tryLock();
            if (result == null) throw busy();
            return result;
        } catch (IOException | RuntimeException e) {
            channel.close();
            throw e;
        }
    }

    private static IOException busy() {
        return new IOException("Threads token storage is already in use");
    }

    private static FileAttribute<?> privateMode() {
        return PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"));
    }

    private static Map<String, Object> attributes(Path path) throws IOException {
        return Files.readAttributes(path, "unix:uid,mode,nlink,fileKey,isDirectory,isRegularFile", NOFOLLOW_LINKS);
    }

    private void checkDirectory() throws IOException {
        Path parent = file.getParent();
        Path dir = file.getRoot();
        while (true) {
            var attrs = attributes(dir);
            long owner = ((Number) attrs.get("uid")).longValue();
            int mode = (int) attrs.get("mode");
            boolean trustedSticky = owner == 0 && (mode & 01000) != 0;
            if (!(boolean) attrs.get("isDirectory") || (owner != uid && owner != 0)
                    || ((mode & 0022) != 0 && !trustedSticky)
                    || (dir.equals(parent) && (owner != uid || (mode & 07777) != 0700))) {
                throw new IOException("Unsafe token directory or ancestor");
            }
            boolean build = dir.getFileName() != null && dir.getFileName().toString().equalsIgnoreCase("target");
            if (build || Files.exists(dir.resolve(".git"), NOFOLLOW_LINKS)) {
                throw new IOException("Keep token storage outside Git and build directories");
            }
            if (dir.equals(parent)) break;
            dir = dir.resolve(parent.getName(dir.getNameCount()));
        }
    }

    static Object checkFile(Path path, long uid) throws IOException {
        var attrs = attributes(path);
        if (!(boolean) attrs.get("isRegularFile") || ((Number) attrs.get("uid")).longValue() != uid
                || ((int) attrs.get("mode") & 07777) != 0600 || (int) attrs.get("nlink") != 1
                || attrs.get("fileKey") == null) {
            throw new IOException("Expected a private owner-only regular file");
        }
        return attrs.get("fileKey");
    }

    private void checkLock() throws IOException {
        if (closed || !lock.isValid()) throw new IOException("Token storage is closed");
        checkDirectory();
        if (!lockKey.equals(checkFile(lockFile, uid))) throw new IOException("Token lock changed");
    }

    @Override public synchronized Optional<TokenState> load() throws IOException {
        checkLock();
        try {
            checkFile(file, uid);
        } catch (NoSuchFileException absent) {
            return Optional.empty();
        }
        try (var in = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] data = in.readNBytes(MAX_BYTES + 1);
            if (data.length > MAX_BYTES) throw invalid();
            Stored stored = JSON.readValue(data, Stored.class);
            if (stored == null || stored.version != 1 || !ownerId.equals(stored.ownerId)
                    || !"bearer".equals(stored.type)) throw invalid();
            var state = new TokenState(stored.token, stored.kind, stored.issuedAt, stored.expiresAt,
                    stored.lastRefreshedAt, stored.scopes);
            validate(state);
            return Optional.of(state);
        } catch (RuntimeException error) {
            // Parser and mapping exceptions may contain credentials or raw input.
            throw invalid();
        }
    }

    private static IOException invalid() {
        return new IOException("Invalid or incompatible Threads token state");
    }

    private static void validate(TokenState state) throws IOException {
        if (state == null || state.kind() != TokenState.Kind.LONG || state.accessToken() == null
                || !state.accessToken().matches("[!-~]+")
                || state.scopes() != null && state.scopes().stream().anyMatch(String::isBlank)) throw invalid();
    }

    @Override public synchronized void save(TokenState state) throws IOException {
        validate(state);
        load(); // Never overwrite corrupt data, another account or an unrelated file.
        byte[] bytes;
        try {
            bytes = JSON.writeValueAsBytes(new Stored(1, ownerId, "bearer", state.accessToken(),
                    state.kind(), state.issuedAt(), state.expiresAt(), state.lastRefreshedAt(), state.scopes()));
        } catch (RuntimeException error) {
            throw invalid();
        }
        if (bytes.length > MAX_BYTES) throw invalid();
        Path temp = Files.createTempFile(file.getParent(), TEMP_PREFIX, ".tmp", privateMode());
        try {
            checkFile(temp, uid);
            try (var channel = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            checkLock();
            replace.move(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    @Override public synchronized void close() throws IOException {
        if (closed) return;
        closed = true;
        try {
            lock.channel().close();
        } finally {
            HELD.remove(lockKey);
        }
    }

    // Only the private persistence format includes the credential. Derive status from Clock on load.
    private record Stored(int version, String ownerId, String type, String token, TokenState.Kind kind,
                          Instant issuedAt, Instant expiresAt, Instant lastRefreshedAt, Set<String> scopes) {
        @Override public String toString() { return "Stored[redacted]"; }
    }
}
