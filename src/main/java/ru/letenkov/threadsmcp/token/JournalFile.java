package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** One persistent guard per journal. Only the lock holder can initialize or replace its data. */
final class JournalFile {
    static final int LIMIT = 1 << 20;

    private final Path dir;
    private final String name;
    private final Path file;
    private final Path guard;
    private final FileTokenStore.Replace replace;

    JournalFile(Path dir, String name, FileTokenStore.Replace replace) {
        this.dir = dir;
        this.name = name;
        this.file = dir.resolve(name + ".json");
        this.guard = dir.resolve(name + ".lock");
        this.replace = replace;
    }

    @FunctionalInterface
    interface Action<T> {
        T apply(Locked file, boolean created) throws IOException;
    }

    <T> T locked(boolean initialize, Action<T> action) {
        try {
            var base = new TokenFile(dir.resolve(name), "0");
            boolean start = Files.notExists(guard, NOFOLLOW_LINKS);
            if (start) {
                if (!initialize || !Files.notExists(file, NOFOLLOW_LINKS)) {
                    throw invalid();
                }
                Files.createFile(guard, TokenFile.privateMode());
            }
            try (var lock = TokenLock.candidate(base)) {
                if (!lock.tryWriter()) {
                    throw new Failure(PUBLISH_BUSY);
                }
                if (Files.size(guard) != 0) {
                    throw invalid();
                }
                return action.apply(new Locked(lock, base.uid), start);
            }
        } catch (TokenLock.Busy | FileAlreadyExistsException busy) {
            throw new Failure(PUBLISH_BUSY);
        } catch (Failure known) {
            throw known;
        } catch (IOException | RuntimeException error) {
            throw new Failure(PUBLISH_STATE_UNAVAILABLE);
        }
    }

    final class Locked {
        private final TokenLock lock;
        private final long uid;
        private byte[] original;

        private Locked(TokenLock lock, long uid) {
            this.lock = lock;
            this.uid = uid;
        }

        private byte[] read() throws IOException {
            lock.checkExclusive();
            Object key = TokenFile.checkFile(file, uid);
            try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
                byte[] bytes = stream.readNBytes(LIMIT + 1);
                if (bytes.length > LIMIT || !key.equals(TokenFile.checkFile(file, uid))) {
                    throw invalid();
                }
                return bytes;
            }
        }

        byte[] load() throws IOException {
            original = read();
            return original.clone();
        }

        void check() {
            try {
                if (!Arrays.equals(original, read())) {
                    throw invalid();
                }
            } catch (IOException | RuntimeException error) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
        }

        void save(byte[] bytes) throws IOException {
            lock.checkExclusive();
            Path temp = Files.createTempFile(dir, "." + name + "-", ".tmp", TokenFile.privateMode());
            try {
                try (var channel = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                    var buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) {
                        channel.write(buffer);
                    }
                    channel.force(true);
                }
                lock.checkExclusive();
                if (original == null) {
                    Files.createLink(file, temp);
                } else {
                    check();
                    replace.move(temp, file);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
            try (var directory = FileChannel.open(dir, READ)) {
                directory.force(true);
            }
            original = bytes.clone();
            check();
        }
    }
}
