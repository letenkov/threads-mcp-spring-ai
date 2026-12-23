package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;
import static ru.letenkov.threadsmcp.token.TokenFile.*;

/** Local Unix files only. The operator provisions a private directory on a trusted volume. */
public final class FileTokenStore implements TokenStore {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    // On POSIX, closing another descriptor for the same inode can release a process lock.
    private static final Set<Object> HELD = ConcurrentHashMap.newKeySet();

    private final TokenFile source;
    private final Path lockFile;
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
        this.source = new TokenFile(file, ownerId);
        this.replace = replace;
        this.lockFile = file.resolveSibling(file.getFileName() + ".lock");
        try {
            Files.createFile(lockFile, privateMode());
        } catch (FileAlreadyExistsException existing) {
            // Keep the lock inode stable across restarts.
        }
        lockKey = checkFile(lockFile, source.uid);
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

    private void checkLock() throws IOException {
        if (closed || !lock.isValid()) throw new IOException("Token storage is closed");
        source.checkDirectory();
        if (!lockKey.equals(checkFile(lockFile, source.uid))) throw new IOException("Token lock changed");
    }

    @Override public synchronized Optional<TokenState> load() throws IOException {
        checkLock();
        byte[] data = source.read();
        if (data == null) return Optional.empty();
        try {
            Stored stored = JSON.readValue(data, Stored.class);
            if (stored == null || stored.version != 1 || !source.ownerId.equals(stored.ownerId)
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

    @Override public synchronized void save(TokenState state) throws IOException {
        validate(state);
        var expected = load(); // Never overwrite corrupt data, another account or an unrelated file.
        byte[] bytes;
        try {
            bytes = JSON.writeValueAsBytes(new Stored(1, source.ownerId, "bearer", state.accessToken(),
                    state.kind(), state.issuedAt(), state.expiresAt(), state.lastRefreshedAt(), state.scopes()));
        } catch (RuntimeException error) {
            throw invalid();
        }
        write(bytes, () -> {
            if (!expected.equals(load())) throw invalid();
        });
    }

    /** v2 only. The caller must verify a replacement token before committing READY. */
    synchronized void saveRenewal(RenewalSnapshot expected, RenewalSnapshot next) throws IOException {
        try {
            checkLock();
            if (expected == null) throw invalid();
            expected.checkSuccessor(next);
            var reader = new RenewalReader(source, expected.policy());
            write(RenewalReader.encode(source.ownerId, next), () -> {
                if (!expected.equals(reader.load())) throw invalid();
            });
        } catch (IOException | RuntimeException failure) {
            throw invalid();
        }
    }

    @FunctionalInterface
    private interface Precondition {
        void check() throws IOException;
    }

    private void write(byte[] bytes, Precondition beforeMove) throws IOException {
        Path file = source.file;
        if (bytes.length > MAX_BYTES) throw invalid();
        Path temp = Files.createTempFile(file.getParent(), TEMP_PREFIX, ".tmp", privateMode());
        try {
            var key = checkFile(temp, source.uid);
            try (var channel = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) channel.write(buffer);
                channel.force(true);
            }
            beforeMove.check();
            checkLock();
            if (!key.equals(checkFile(temp, source.uid))) throw invalid();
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
