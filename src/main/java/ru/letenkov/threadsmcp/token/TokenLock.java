package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/** One channel per lock inode per JVM, including while a reader waits for the writer. */
final class TokenLock implements AutoCloseable {
    // Closing a second descriptor for the same inode can drop POSIX process locks.
    private static final Set<Object> OPEN = ConcurrentHashMap.newKeySet();

    private final long uid;
    private final Path path;
    private final Object key;
    private final FileChannel channel;
    private FileLock lock;
    private boolean closed;

    private TokenLock(TokenFile source, String suffix, boolean create) throws IOException {
        this(source.file.resolveSibling(source.file.getFileName() + suffix), source.uid, create);
    }

    private TokenLock(Path path, long uid, boolean create) throws IOException {
        this.uid = uid;
        this.path = path;
        TokenFile.checkDirectory(path, uid);
        if (create) {
            try {
                Files.createFile(path, TokenFile.privateMode());
            } catch (FileAlreadyExistsException existing) {
                // Keep the inode stable across restarts.
            }
        }
        key = TokenFile.checkFile(path, uid);
        if (!OPEN.add(key)) {
            throw busy();
        }
        try {
            channel = FileChannel.open(path, READ, WRITE, NOFOLLOW_LINKS);
        } catch (IOException | RuntimeException error) {
            OPEN.remove(key);
            throw error;
        }
    }

    static TokenLock exclusiveWriter(TokenFile source) throws IOException {
        return acquire(source, ".lock", false, true);
    }

    // Only an existing v1 record may provision the guard. Repeat all checks under both locks.
    static void prepareMigration(TokenFile source) throws IOException {
        TokenFile.checkFile(source.file.resolveSibling(source.file.getFileName() + ".lock"), source.uid);
        try (var probe = acquire(source, ".maintenance.lock", true, true)) {
            probe.checkHeld();
        }
    }

    static TokenLock maintenance(TokenFile source, boolean shared) throws IOException {
        // Do not recreate a missing guard while another reader could still hold its original inode.
        var guard = acquire(source, ".maintenance.lock", shared, false);
        try {
            if (guard.channel.size() != 0) {
                throw new IOException("Invalid maintenance lock");
            }
            return guard;
        } catch (IOException | RuntimeException error) {
            guard.close();
            throw error;
        }
    }

    static TokenLock candidate(TokenFile source) throws IOException {
        return new TokenLock(source, ".lock", false);
    }

    private static TokenLock acquire(TokenFile source, String suffix, boolean shared, boolean create)
            throws IOException {
        return acquire(new TokenLock(source, suffix, create), shared);
    }

    static TokenLock profile(Path path, long uid, boolean shared) throws IOException {
        return acquire(new TokenLock(path, uid, true), shared);
    }

    private static TokenLock acquire(TokenLock handle, boolean shared) throws IOException {
        try {
            if (!handle.tryAcquire(shared)) {
                throw busy();
            }
            return handle;
        } catch (IOException | RuntimeException failure) {
            handle.close();
            throw failure;
        }
    }

    static final class Busy extends IOException {
        Busy() {
            super("Threads token storage is already in use");
        }
    }

    private static IOException busy() {
        return new Busy();
    }

    void checkIdentity() throws IOException {
        TokenFile.checkDirectory(path, uid);
        if (closed || !channel.isOpen() || !key.equals(TokenFile.checkFile(path, uid))) {
            throw new IOException("Invalid token lock");
        }
    }

    void checkHeld() throws IOException {
        checkIdentity();
        if (lock == null || !lock.isValid()) {
            throw new IOException("Token lock not held");
        }
    }

    void checkExclusive() throws IOException {
        checkHeld();
        if (lock.isShared()) {
            throw new IOException("Exclusive maintenance required");
        }
    }

    boolean tryWriter() throws IOException {
        return tryAcquire(false);
    }

    private boolean tryAcquire(boolean shared) throws IOException {
        checkIdentity();
        if (lock != null) {
            throw new IOException("Token lock already held");
        }
        lock = channel.tryLock(0, Long.MAX_VALUE, shared);
        checkIdentity();
        if (lock == null) {
            return false;
        }
        if (!lock.isValid() || lock.isShared() != shared) {
            throw new IOException("Unsupported token lock mode");
        }
        return true;
    }

    @Override
    public void close() throws IOException {
        if (closed) {
            return;
        }
        closed = true;
        try {
            channel.close();
        } finally {
            OPEN.remove(key);
        }
    }
}
