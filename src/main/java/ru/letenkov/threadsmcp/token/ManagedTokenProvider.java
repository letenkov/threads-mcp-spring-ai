package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;

/** One locked account. No network request can use an unverified bootstrap value. */
public final class ManagedTokenProvider implements ThreadsTokenProvider, AutoCloseable {
    private final AtomicReference<TokenState> active = new AtomicReference<>();
    private final TokenStore store;
    private final Clock clock;
    private volatile TokenLifecycleService lifecycle;

    public ManagedTokenProvider(TokenStore store, Clock clock) {
        this.store = store;
        this.clock = clock;
    }

    public synchronized TokenLifecycleService start(
            ThreadsApiClient client,
            ThreadsProperties api,
            TokenLifecycleProperties settings,
            Function<String, String> environment) {
        if (lifecycle != null) {
            throw new IllegalStateException("Token provider already started");
        }
        try {
            var stored = store.load();
            var state = stored.orElseGet(() -> bootstrap(client, api, settings, environment));
            if (state.status(clock) == TokenState.Status.EXPIRED) {
                throw new IllegalStateException("Threads token expired. Reauthorize and replace the saved token");
            }
            client.verifyTokenOwner(state);
            if (stored.isEmpty()) {
                store.save(state);
            }
            active.set(state);
            lifecycle = new TokenLifecycleService(settings, clock, client, store, active);
            return lifecycle;
        } catch (IOException e) {
            throw new IllegalStateException("Check private token storage, format and account ID");
        } catch (Failure e) {
            throw new IllegalStateException("Threads token initialization failed. " + e.problem.message());
        }
    }

    private TokenState bootstrap(
            ThreadsApiClient client,
            ThreadsProperties api,
            TokenLifecycleProperties settings,
            Function<String, String> environment) {
        if (api.accessToken() == null || api.accessToken().isBlank() || settings.kind() == TokenState.Kind.UNKNOWN) {
            throw new IllegalStateException("No stored token. Provide THREADS_ACCESS_TOKEN and THREADS_TOKEN_KIND");
        }
        if (settings.kind() == TokenState.Kind.SHORT) {
            String secret = environment.apply("THREADS_APP_SECRET");
            if (secret == null || secret.isBlank()) {
                throw new IllegalStateException("Exchange requires THREADS_APP_SECRET");
            }
            return client.exchangeShortLivedToken(
                    ThreadsTokenProvider.environment(api, settings.kind()).current(), secret);
        }
        String issued = environment.apply("THREADS_TOKEN_ISSUED_AT");
        String expires = environment.apply("THREADS_TOKEN_EXPIRES_AT");
        try {
            Instant issuedAt = issued == null ? null : Instant.parse(issued);
            Instant expiresAt = expires == null ? null : Instant.parse(expires);
            if (issuedAt != null && issuedAt.isAfter(clock.instant())) {
                throw new IllegalArgumentException();
            }
            return new TokenState(api.accessToken(), settings.kind(), issuedAt, expiresAt, null, null);
        } catch (java.time.DateTimeException | IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid Threads token timestamps. Use confirmed UTC instants");
        }
    }

    @Override
    public TokenState current() {
        var service = lifecycle;
        if (service == null || service.reauthorizationRequired()) {
            throw new Failure(NOT_AUTHORIZED);
        }
        return active.get();
    }

    @Override
    public void authorizationRejected(TokenState snapshot) {
        lifecycle.authorizationRejected(snapshot);
    }

    @Override
    public void close() throws IOException {
        store.close();
    }

    /** One read-only provider per v2 coordinator. Never consults bootstrap credentials. */
    public static final class Shared implements ThreadsTokenProvider, AutoCloseable {
        public static Shared open(TokenLifecycleProperties settings, String owner, Clock clock) throws IOException {
            var policy = new RenewalSnapshot.Policy(settings.refreshThresholdDays(), settings.refreshCheckInterval());
            return RenewalCoordinator.open(Path.of(settings.storagePath()), owner, policy, clock)
                    .tokens();
        }

        public void startRenewal(ThreadsApiClient client, boolean desktop) throws IOException {
            this.desktop = desktop;
            session.startRenewal(client);
        }

        @Override
        public void close() throws IOException {
            session.close();
        }

        private final RenewalCoordinator session;
        private final String owner;
        private final Clock clock;
        private ThreadsApiClient client;
        private long generation;
        private TokenState candidate;
        private boolean desktop;
        // Keep disk equality separate from the verified per-generation view used by requests.
        private TokenState verified;
        private FutureTask<TokenState> verification;

        private enum Status {
            UNVERIFIED,
            VERIFIED,
            REJECTED
        }

        private Status status = Status.UNVERIFIED;

        Shared(RenewalCoordinator session, String owner, Clock clock) {
            this.session = session;
            this.owner = owner;
            this.clock = clock;
        }

        synchronized void start(ThreadsApiClient client) {
            if (this.client != null) {
                throw new IllegalStateException("Token provider already started");
            }
            this.client = Objects.requireNonNull(client);
        }

        // Called under the provider monitor. Phase changes alone preserve the request identity.
        private void reload() {
            if (client == null) {
                throw new Failure(NOT_AUTHORIZED);
            }
            RenewalSnapshot snapshot;
            try {
                snapshot = session.snapshot();
            } catch (IOException failure) {
                throw new Failure(NOT_AUTHORIZED);
            }
            var token = snapshot.token();
            if (snapshot.generation() < generation) {
                throw new Failure(NOT_AUTHORIZED);
            }
            if (snapshot.generation() > generation) {
                if (candidate != null && candidate.accessToken().equals(token.accessToken())) {
                    throw new Failure(NOT_AUTHORIZED);
                }
                generation = snapshot.generation();
                candidate = token;
                verified = null;
                verification = null;
                status = Status.UNVERIFIED;
            } else if (!candidate.equals(token)) {
                throw new Failure(NOT_AUTHORIZED);
            }
            if (snapshot.phase() == RenewalSnapshot.Phase.REAUTHORIZE || session.isRejected(snapshot)) {
                status = Status.REJECTED;
            }
            if (status == Status.REJECTED || !snapshot.usable(clock)) {
                throw new Failure(NOT_AUTHORIZED);
            }
        }

        @Override
        public TokenState current() {
            for (int attempt = 0; attempt < 3; attempt++) {
                FutureTask<TokenState> check;
                synchronized (this) {
                    reload();
                    if (status == Status.VERIFIED) {
                        return verified;
                    }
                    if (verification == null) {
                        var token = candidate;
                        verification = new FutureTask<>(() -> verifyCandidate(token));
                    }
                    check = verification;
                }
                // Exactly one caller runs the check. Network I/O holds neither monitor.
                check.run();
                TokenState result;
                try {
                    result = check.get();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw new Failure(UPSTREAM_ERROR);
                } catch (ExecutionException error) {
                    if (error.getCause() instanceof Error fatal) {
                        throw fatal;
                    }
                    var failure = error.getCause() instanceof Failure known ? known : new Failure(UPSTREAM_ERROR);
                    synchronized (this) {
                        if (verification == check) {
                            verification = null;
                            var code = failure.problem.code();
                            if (code == NOT_AUTHORIZED || code == PERMISSION_DENIED) {
                                status = Status.REJECTED;
                            }
                            if (code == NOT_AUTHORIZED) {
                                session.reject(generation);
                            }
                        }
                    }
                    throw failure;
                }
                synchronized (this) {
                    reload();
                    if (verification == check) {
                        verified = result;
                        status = Status.VERIFIED;
                        return verified;
                    }
                }
            }
            throw new Failure(NOT_AUTHORIZED);
        }

        TokenState verifyCandidate(TokenState token) {
            client.verifyTokenOwner(token, owner);
            return desktop ? client.inspectDesktopScopes(token, owner) : token;
        }

        boolean verifies(RenewalSnapshot state) {
            var active = current();
            synchronized (this) {
                return generation == state.generation()
                        && candidate.equals(state.token())
                        && verified == active
                        && status == Status.VERIFIED;
            }
        }

        // The writer already verified this candidate. Publish only after a confirmed atomic move.
        synchronized void commitVerified(RenewalSnapshot pending, RenewalSnapshot next) throws IOException {
            if (generation != pending.generation() || status != Status.VERIFIED || !candidate.equals(pending.token())) {
                throw TokenFile.invalid();
            }
            session.commit(pending, next);
            generation = next.generation();
            candidate = next.token();
            verified = candidate;
            verification = null;
        }

        @Override
        public synchronized void authorizationRejected(TokenState snapshot) {
            // Each generation keeps the exact object that ThreadsApiClient used for the request.
            if (snapshot == verified) {
                status = Status.REJECTED;
                session.reject(generation);
            }
        }
    }
}
