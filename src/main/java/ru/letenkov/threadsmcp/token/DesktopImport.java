package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.Arrays;

import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.WRITE;
import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** Explicit desktop launch only. Never expose the private properties file to Spring configuration. */
public final class DesktopImport {
    private static final String OWNER = "threads.user-id=";
    private static final String TOKEN = "threads.access-token=";
    private static final String PUBLISH = "threads.publish-enabled=";
    private static final String REPLY = "threads.reply-enabled=";
    private static final String TRENDING = "threads.trending-enabled=";
    private static final String CONFIG = "config.properties";
    private static final String FLAG = "--threads.desktop-import=true";

    private DesktopImport() {}

    private static Path directory() {
        return Path.of(System.getProperty("user.home"), ".threads-mcp");
    }

    public static boolean requested(String[] args) {
        return Arrays.asList(args).contains(FLAG);
    }

    public static String[] arguments(String[] args) {
        if (!requested(args)) {
            return args;
        }
        try {
            var input = read(directory());
            var result = Arrays.copyOf(args, args.length + 1);
            result[args.length] = "--threads.api.expected-user-id=" + input.owner;
            return result;
        } catch (IOException | RuntimeException error) {
            throw new IllegalStateException("Check private config.properties, permissions and owner ID");
        }
    }

    public static void initialize(ThreadsProperties api, TokenLifecycleProperties settings) throws IOException {
        var path = Path.of(settings.storagePath());
        if (!path.equals(directory().resolve("token.json"))) {
            throw invalid();
        }
        var policy = new RenewalSnapshot.Policy(settings.refreshThresholdDays(), settings.refreshCheckInterval());
        initialize(path, api.expectedUserId(), policy, Clock.systemUTC(), ThreadsApiClient.create(api));
    }

    private record Input(String owner, String token, Boolean publish, Boolean reply, Boolean trending, byte[] bytes) {
        byte[] withoutToken() {
            return (OWNER + owner + "\n"
                            + (publish == null ? "" : PUBLISH + publish + "\n")
                            + (reply == null ? "" : REPLY + reply + "\n")
                            + (trending == null ? "" : TRENDING + trending + "\n"))
                    .getBytes(StandardCharsets.US_ASCII);
        }

        @Override
        public String toString() {
            return "Input[redacted]";
        }
    }

    private static Input read(Path dir) throws IOException {
        // TokenFile validates the Unix owner and mode before opening any bytes.
        var bytes = new TokenFile(dir.resolve(CONFIG), "0").read();
        if (bytes == null) {
            throw invalid();
        }
        String owner = null;
        String token = null;
        Boolean publish = null;
        Boolean reply = null;
        Boolean trending = null;
        for (String line : new String(bytes, StandardCharsets.US_ASCII).lines().toList()) {
            if (line.isBlank()) {
                continue;
            }
            if (owner == null && line.startsWith(OWNER)) {
                owner = line.substring(OWNER.length());
            } else if (token == null && line.startsWith(TOKEN)) {
                token = line.substring(TOKEN.length());
            } else if (publish == null && line.startsWith(PUBLISH)) {
                publish = flag(line.substring(PUBLISH.length()));
            } else if (reply == null && line.startsWith(REPLY)) {
                reply = flag(line.substring(REPLY.length()));
            } else if (trending == null && line.startsWith(TRENDING)) {
                trending = flag(line.substring(TRENDING.length()));
            } else {
                throw invalid();
            }
        }
        if (owner == null || !owner.matches("[0-9]{1,32}") || token != null && !token.matches("[!-~]{1,8192}")) {
            throw invalid();
        }
        if (Boolean.TRUE.equals(reply) && !Boolean.TRUE.equals(publish)) {
            throw invalid();
        }
        return new Input(owner, token, publish, reply, trending, bytes);
    }

    private static boolean flag(String value) throws IOException {
        return switch (value) {
            case "true" -> true;
            case "false" -> false;
            default -> throw invalid();
        };
    }

    public enum Operation {
        POST,
        REPLY
    }

    /** Startup grants are a ceiling. Recheck the private file after any wait and before each write. */
    public static final class Permissions {
        private final Path dir;
        private final String owner;
        private boolean publish;
        private boolean reply;
        private boolean trending;

        private Permissions(Path dir, Input input) {
            this.dir = dir;
            owner = input.owner;
            publish = Boolean.TRUE.equals(input.publish);
            reply = Boolean.TRUE.equals(input.reply);
            trending = Boolean.TRUE.equals(input.trending);
        }

        public synchronized boolean allowsTrending() {
            if (trending) {
                try {
                    trending = permissions(dir, owner).trending;
                } catch (IOException | RuntimeException failure) {
                    trending = false;
                }
            }
            return trending;
        }

        public synchronized ImageSettings images(TokenLifecycleProperties lifecycle) {
            return allows(Operation.POST)
                    ? ImageSettings.read(
                            dir,
                            owner,
                            new RenewalSnapshot.Policy(
                                    lifecycle.refreshThresholdDays(), lifecycle.refreshCheckInterval()))
                    : null;
        }

        public synchronized boolean registered(Operation operation) {
            return switch (operation) {
                case POST -> publish;
                case REPLY -> reply;
            };
        }

        public synchronized boolean allows(Operation operation) {
            if (!registered(operation)) {
                return false;
            }
            try {
                var current = permissions(dir, owner);
                // Once observed, revocation lasts until restart, even if the file is restored.
                publish &= current.publish;
                reply &= current.reply;
            } catch (IOException | RuntimeException failure) {
                publish = reply = false;
            }
            return registered(operation);
        }
    }

    static ImageSettings diagnosticSettings(Path dir) throws IOException {
        var input = read(dir);
        if (input.token != null || !Boolean.TRUE.equals(input.publish)) {
            throw invalid();
        }
        // Match the fixed renewal policy in the Desktop launcher. Never import or renew here.
        return ImageSettings.read(dir, input.owner, new RenewalSnapshot.Policy(7, java.time.Duration.ofHours(6)));
    }

    public static Permissions permissions(String owner) throws IOException {
        return permissions(directory(), owner);
    }

    static Permissions permissions(Path dir, String owner) throws IOException {
        var input = read(dir);
        if (!input.owner.equals(owner) || input.token != null) {
            throw invalid();
        }
        return new Permissions(dir, input);
    }

    static void initialize(Path path, String owner, RenewalSnapshot.Policy policy, Clock clock, ThreadsApiClient client)
            throws IOException {
        var source = new TokenFile(path, owner);
        var input = read(path.getParent());
        if (!input.owner.equals(owner)) {
            throw invalid();
        }
        if (input.token == null) {
            return;
        } // Normal shared open still requires the complete v2 store.
        var guard = path.resolveSibling("token.json.maintenance.lock");
        var writer = path.resolveSibling("token.json.lock");
        if (!Files.notExists(path, NOFOLLOW_LINKS)
                || !Files.notExists(writer, NOFOLLOW_LINKS)
                || !Files.notExists(guard, NOFOLLOW_LINKS)) {
            throw invalid();
        }

        // CREATE_NEW elects one importer. Never adopt or recreate an existing lock.
        Files.createFile(guard, TokenFile.privateMode());
        Object guardKey = TokenFile.checkFile(guard, source.uid);
        Object writerKey = null;
        try (var lock = TokenLock.maintenance(source, false)) {
            lock.checkExclusive();
            var token = new TokenState(input.token, TokenState.Kind.LONG, null, null, null, null);
            client.verifyTokenOwner(token, owner);
            token = client.inspectDesktopScopes(token, owner);
            var first = new RenewalSnapshot(token, 1, policy, RenewalSnapshot.Phase.READY, null, 0, clock.instant());
            Files.createFile(writer, TokenFile.privateMode());
            writerKey = TokenFile.checkFile(writer, source.uid);
            try (var candidate = TokenLock.candidate(source)) {
                if (!candidate.tryWriter()) {
                    throw invalid();
                }
                publish(source, input, first, lock, candidate);
            }
        } finally {
            // An unconfirmed publication must never trigger deletion of a live store's locks.
            if (Files.notExists(path, NOFOLLOW_LINKS)) {
                if (writerKey != null && writerKey.equals(TokenFile.checkFile(writer, source.uid))) {
                    Files.delete(writer);
                }
                if (guardKey.equals(TokenFile.checkFile(guard, source.uid))) {
                    Files.delete(guard);
                }
            }
        }
    }

    private static void publish(TokenFile source, Input input, RenewalSnapshot first, TokenLock guard, TokenLock writer)
            throws IOException {
        var dir = source.file.getParent();
        Path temp = stage(dir, RenewalReader.encode(input.owner, first));
        try {
            guard.checkExclusive();
            writer.checkHeld();
            if (!Arrays.equals(input.bytes, read(dir).bytes)) {
                throw invalid();
            }
            // Atomic create without replacement, even if a different file appeared during verification.
            Files.createLink(source.file, temp);
        } finally {
            Files.deleteIfExists(temp);
        }
        var reader = new RenewalReader(source, first.policy());
        if (!first.equals(reader.load())) {
            throw invalid();
        }
        var clean = stage(dir, input.withoutToken());
        try {
            guard.checkExclusive();
            writer.checkHeld();
            if (!Arrays.equals(input.bytes, read(dir).bytes) || !first.equals(reader.load())) {
                throw invalid();
            }
            FileTokenStore.ATOMIC.move(clean, dir.resolve(CONFIG));
        } finally {
            Files.deleteIfExists(clean);
        }
    }

    private static Path stage(Path dir, byte[] data) throws IOException {
        if (data.length > TokenFile.MAX_BYTES) {
            throw invalid();
        }
        var temp = Files.createTempFile(dir, TokenFile.TEMP_PREFIX, ".tmp", TokenFile.privateMode());
        try (var channel = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
            var buffer = ByteBuffer.wrap(data);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        } catch (IOException error) {
            Files.deleteIfExists(temp);
            throw error;
        }
        return temp;
    }
}
