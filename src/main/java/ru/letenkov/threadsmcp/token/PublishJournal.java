package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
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

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.token.JournalFile.LIMIT;
import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** One local account directory. All mutations, including reconciliation, use the same persistent lock inode. */
public final class PublishJournal {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();
    private static final int MAX_RECORDS = 1000;
    private static final Duration WINDOW = Duration.ofHours(24);
    private final Path dir;
    private final Clock clock;

    public PublishJournal(Path dir, Clock clock) {
        this.dir = dir;
        this.clock = clock;
    }

    public enum State {
        CREATING,
        CREATED,
        PUBLISHING,
        PUBLISHED,
        UNKNOWN
    }

    public record Entry(
            String operationId, String fingerprint, State state, Instant updatedAt, String containerId, String postId) {
        public Instant repeatAfter() {
            return updatedAt.plus(WINDOW);
        }
    }

    private record Data(int version, List<Entry> operations) {}

    public static String fingerprint(String owner, String text) {
        return fingerprint(owner, null, text);
    }

    public static String fingerprint(String owner, String targetId, String text) {
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            // Keep the P3 post encoding stable across upgrades. Reply identity uses the direct target.
            String action = targetId == null ? "post" : "reply";
            for (String value : List.of("1", owner, action, targetId == null ? "" : targetId, text)) {
                byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
                hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                hash.update(bytes);
            }
            return HexFormat.of().formatHex(hash.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public <T> T locked(Function<Session, T> action) {
        return locked(true, action);
    }

    <T> T locked(boolean initialize, Function<Session, T> action) {
        var journal = new JournalFile(dir, "publish", FileTokenStore.ATOMIC);
        return journal.locked(initialize, (file, created) -> {
            var session = new Session(file);
            if (created) {
                session.save();
            }
            session.load();
            return action.apply(session);
        });
    }

    public final class Session {
        private final JournalFile.Locked file;
        private final List<Entry> entries = new ArrayList<>();

        private Session(JournalFile.Locked file) {
            this.file = file;
        }

        private void load() throws IOException {
            var data = JSON.readValue(file.load(), Data.class);
            if (data.version != 1 || data.operations.size() > MAX_RECORDS) {
                throw invalid();
            }
            var ids = new HashSet<String>();
            var keys = new HashSet<String>();
            for (Entry e : data.operations) {
                if (!ids.add(e.operationId)
                        || !UUID.fromString(e.operationId).toString().equals(e.operationId)
                        || !keys.add(e.fingerprint)
                        || !e.fingerprint.matches("[0-9a-f]{64}")
                        || e.state == null
                        || e.updatedAt == null
                        || e.updatedAt.isAfter(clock.instant())
                        || e.containerId != null && !e.containerId.matches("[0-9]{1,32}")
                        || e.postId != null && !e.postId.matches("[0-9]{1,32}")
                        || (e.state == State.PUBLISHED) != (e.postId != null)
                        || (e.state == State.CREATED || e.state == State.PUBLISHING) && e.containerId == null
                        || e.state == State.CREATING && e.containerId != null) {
                    throw invalid();
                }
                if (e.state != State.PUBLISHED || clock.instant().isBefore(e.repeatAfter())) {
                    entries.add(e);
                }
            }
        }

        public Entry find(String fingerprint) {
            return entries.stream()
                    .filter(e -> e.fingerprint.equals(fingerprint))
                    .findFirst()
                    .orElse(null);
        }

        Entry byId(String id) {
            return entries.stream()
                    .filter(e -> e.operationId.equals(id) && e.state != State.PUBLISHED)
                    .findFirst()
                    .orElseThrow(() -> new Failure(INVALID_ARGUMENT));
        }

        public Entry begin(String fingerprint) {
            if (entries.size() >= MAX_RECORDS || find(fingerprint) != null) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
            var entry =
                    new Entry(UUID.randomUUID().toString(), fingerprint, State.CREATING, clock.instant(), null, null);
            entries.add(entry);
            save();
            return entry;
        }

        public Entry update(Entry old, State state, String container, String post) {
            var next = new Entry(old.operationId, old.fingerprint, state, clock.instant(), container, post);
            entries.set(entries.indexOf(old), next);
            save();
            return next;
        }

        public void remove(Entry entry) {
            if (!entries.remove(entry)) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
            save();
        }

        public void check() {
            file.check();
        }

        private void save() {
            try {
                byte[] bytes = JSON.writeValueAsBytes(new Data(1, entries));
                // Even 1000 maximal entries fit well below 1 MiB. Reserve space for both returned IDs.
                if (bytes.length > LIMIT - 256) {
                    throw invalid();
                }
                file.save(bytes);
            } catch (IOException | RuntimeException error) {
                throw new Failure(PUBLISH_STATE_UNAVAILABLE);
            }
        }
    }
}
