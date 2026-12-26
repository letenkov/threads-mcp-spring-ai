package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_PUBLISHED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_SIMULATED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.IMAGE_UNRESOLVED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.SIMULATION_UNRESOLVED;
import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** Separate private state per mode. The persistent lock covers the entire synchronous operation. */
public final class ImageJournal {
    private final String name;
    private final boolean live;
    private static final int LIMIT = 1 << 20;
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();
    private final Path dir;
    private final Path file;
    private final Path guard;
    private final Clock clock;
    private final FileTokenStore.Replace replace;

    public ImageJournal(Path dir, Clock clock) {
        this(dir, clock, FileTokenStore.ATOMIC);
    }

    ImageJournal(Path dir, Clock clock, FileTokenStore.Replace replace) {
        this(dir, clock, replace, false);
    }

    public ImageJournal publications() {
        return new ImageJournal(dir, clock, replace, true);
    }

    private ImageJournal(Path dir, Clock clock, FileTokenStore.Replace replace, boolean live) {
        this.live = live;
        this.name = live ? "image-publication" : "image-simulation";
        this.dir = dir;
        this.file = dir.resolve(name + ".json");
        this.guard = dir.resolve(name + ".lock");
        this.clock = clock;
        this.replace = replace;
    }

    public enum Phase {
        RESERVED,
        UPLOADING,
        UPLOADED,
        CREATING,
        CREATED,
        PUBLISHING,
        PUBLISHED,
        VERIFIED,
        DELETING,
        DELETED,
        COMPLETE,
        DISCARDING,
        DISCARDED,
        UNCERTAIN,
        RECONCILED
    }

    public record Entry(
            String operationId,
            String fingerprint,
            Phase phase,
            Instant updatedAt,
            String photo,
            String container,
            String post) {
        private boolean finished() {
            return phase == Phase.COMPLETE || phase == Phase.RECONCILED;
        }

        boolean reviewable() {
            return phase == Phase.PUBLISHED
                    || phase == Phase.VERIFIED
                    || phase == Phase.DELETING
                    || phase == Phase.DELETED;
        }

        private boolean valid() {
            if (!UUID.fromString(operationId).toString().equals(operationId) || !fingerprint.matches("[0-9a-f]{64}")) {
                return false;
            }
            for (String id : new String[] {photo, container, post}) {
                if (id != null && !id.matches("[0-9]{1,32}")) {
                    return false;
                }
            }
            if ((phase == Phase.RESERVED || phase == Phase.UPLOADING) != (photo == null)) {
                return false;
            }
            return switch (phase) {
                case RESERVED, UPLOADING, UPLOADED, CREATING -> container == null && post == null;
                case CREATED, PUBLISHING, UNCERTAIN -> container != null && post == null;
                case DISCARDING, DISCARDED -> post == null;
                default -> container != null && post != null;
            };
        }
    }

    private record Data(int version, List<Entry> operations, String checksum) {}

    private static String checksum(List<Entry> entries) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.writeValueAsBytes(entries)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String fingerprint(String account, String caption, byte[] png) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(("image-post-v1:" + account + ":").getBytes(StandardCharsets.UTF_8));
            byte[] text = caption == null ? new byte[0] : caption.getBytes(StandardCharsets.UTF_8);
            hash.update(ByteBuffer.allocate(4)
                    .putInt(caption == null ? -1 : text.length)
                    .array());
            hash.update(text);
            return HexFormat.of().formatHex(hash.digest(png));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Called after consent. Never use the staging Page, access token or draft ID as identity. */
    public <T> T execute(String account, String caption, byte[] png, Function<Operation, T> action) {
        String key = fingerprint(account, caption, png);
        return locked(true, session -> {
            var now = clock.instant();
            session.entries.removeIf(e -> e.phase == Phase.RESERVED
                    || e.phase == Phase.DISCARDED
                    || e.finished() && !now.isBefore(e.updatedAt.plus(Duration.ofHours(24))));
            for (var entry : session.entries) {
                if (entry.fingerprint.equals(key)) {
                    throw new Failure(
                            entry.finished()
                                    ? (live ? ALREADY_PUBLISHED : ALREADY_SIMULATED)
                                    : (live ? IMAGE_UNRESOLVED : SIMULATION_UNRESOLVED));
                }
            }
            var entry = new Entry(UUID.randomUUID().toString(), key, Phase.RESERVED, now, null, null, null);
            session.entries.add(entry);
            session.save();
            return action.apply(new Operation(session, entry));
        });
    }

    public final class Operation {
        private final Session session;
        private Entry current;
        private boolean failed;

        private Operation(Session session, Entry current) {
            this.session = session;
            this.current = current;
        }

        public String id() {
            return current.operationId;
        }

        public void check() {
            if (failed) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
            failed = true;
            session.check();
            failed = false;
        }

        public void advance(Phase next, String receivedId) {
            check();
            failed = true;
            boolean allowed =
                    switch (current.phase) {
                        case RESERVED -> next == Phase.UPLOADING;
                        case UPLOADING -> next == Phase.UPLOADED;
                        case UPLOADED -> next == Phase.CREATING || next == Phase.DISCARDING;
                        case CREATING -> next == Phase.CREATED;
                        case CREATED -> next == Phase.PUBLISHING || next == Phase.DISCARDING || next == Phase.UNCERTAIN;
                        case PUBLISHING -> next == Phase.PUBLISHED;
                        case PUBLISHED -> next == Phase.VERIFIED;
                        case VERIFIED -> next == Phase.DELETING;
                        case DELETING -> next == Phase.DELETED;
                        case DELETED -> next == Phase.COMPLETE;
                        case DISCARDING -> next == Phase.DISCARDED;
                        default -> false;
                    };
            boolean receives = next == Phase.UPLOADED || next == Phase.CREATED || next == Phase.PUBLISHED;
            if (!allowed || receives != (receivedId != null)) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
            var entry = new Entry(
                    id(),
                    current.fingerprint,
                    next,
                    clock.instant(),
                    next == Phase.UPLOADED ? receivedId : current.photo,
                    next == Phase.CREATED ? receivedId : current.container,
                    next == Phase.PUBLISHED ? receivedId : current.post);
            session.entries.set(session.entries.indexOf(current), entry);
            session.save();
            current = entry;
            failed = false;
        }
    }

    public List<Entry> inspect() {
        return locked(false, session -> List.copyOf(session.entries));
    }

    // A human reviewed both services. Keep the IDs and start a fresh duplicate window.
    void reconcile(Entry reviewed) {
        if (!live || !reviewed.reviewable()) {
            throw new Failure(INVALID_ARGUMENT);
        }
        locked(false, session -> {
            int index = session.entries.indexOf(reviewed);
            if (index < 0) {
                throw new Failure(INVALID_ARGUMENT);
            }
            session.entries.set(
                    index,
                    new Entry(
                            reviewed.operationId,
                            reviewed.fingerprint,
                            Phase.RECONCILED,
                            clock.instant(),
                            reviewed.photo,
                            reviewed.container,
                            reviewed.post));
            session.save();
            return null;
        });
    }

    // Console-only, after an explicit review. Never resume the operation or change a remote object.
    void acknowledge(Entry reviewed) {
        if (live) {
            throw new Failure(INVALID_ARGUMENT);
        }
        locked(false, session -> {
            if (reviewed.phase == Phase.COMPLETE
                    || reviewed.phase == Phase.DISCARDED
                    || !session.entries.contains(reviewed)
                    || reviewed.post != null
                            && clock.instant().isBefore(reviewed.updatedAt.plus(Duration.ofHours(24)))) {
                throw new Failure(INVALID_ARGUMENT);
            }
            session.entries.remove(reviewed);
            session.save();
            return null;
        });
    }

    <T> T locked(boolean initialize, Function<Session, T> action) {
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
                var session = new Session(lock, base.uid);
                if (start) {
                    session.save();
                }
                session.load();
                return action.apply(session);
            }
        } catch (TokenLock.Busy | FileAlreadyExistsException busy) {
            throw new Failure(PUBLISH_BUSY);
        } catch (Failure known) {
            throw known;
        } catch (IOException | RuntimeException error) {
            throw new Failure(PUBLISH_STATE_UNAVAILABLE);
        }
    }

    final class Session {
        private final TokenLock lock;
        private final long uid;
        private final List<Entry> entries = new ArrayList<>();
        private byte[] original;

        private Session(TokenLock lock, long uid) {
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

        private void validate() throws IOException {
            if (entries.size() > 1000) {
                throw invalid();
            }
            var ids = new HashSet<String>();
            var keys = new HashSet<String>();
            for (Entry entry : entries) {
                if (!entry.valid()
                        || (!live && entry.phase == Phase.RECONCILED)
                        || entry.updatedAt.isAfter(clock.instant())
                        || !ids.add(entry.operationId)
                        || !keys.add(entry.fingerprint)) {
                    throw invalid();
                }
            }
        }

        private void load() throws IOException {
            original = read();
            var data = JSON.readValue(original, Data.class);
            if (data.version != 1 || !checksum(data.operations).equals(data.checksum)) {
                throw invalid();
            }
            entries.addAll(data.operations);
            validate();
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

        void save() {
            try {
                validate();
                byte[] bytes = JSON.writeValueAsBytes(new Data(1, entries, checksum(entries)));
                if (bytes.length > LIMIT) {
                    throw invalid();
                }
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
                original = bytes;
                check();
            } catch (IOException | RuntimeException error) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
        }
    }
}
