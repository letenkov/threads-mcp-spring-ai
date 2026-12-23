package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;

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

    public synchronized TokenLifecycleService start(ThreadsApiClient client, ThreadsProperties api,
            TokenLifecycleProperties settings, Function<String, String> environment) {
        if (lifecycle != null) throw new IllegalStateException("Token provider already started");
        try {
            var stored = store.load();
            var state = stored.orElseGet(() -> bootstrap(client, api, settings, environment));
            if (state.status(clock) == TokenState.Status.EXPIRED) {
                throw new IllegalStateException("Threads token expired. Reauthorize and replace the saved token");
            }
            client.verifyTokenOwner(state);
            if (stored.isEmpty()) store.save(state);
            active.set(state);
            lifecycle = new TokenLifecycleService(settings, clock, client, store, active);
            return lifecycle;
        } catch (IOException e) {
            throw new IllegalStateException("Check private token storage, format and account ID");
        } catch (Failure e) {
            throw new IllegalStateException("Threads token initialization failed. " + e.problem.message());
        }
    }

    private TokenState bootstrap(ThreadsApiClient client, ThreadsProperties api, TokenLifecycleProperties settings,
                                 Function<String, String> environment) {
        if (api.accessToken() == null || api.accessToken().isBlank() || settings.kind() == TokenState.Kind.UNKNOWN) {
            throw new IllegalStateException("No stored token. Provide THREADS_ACCESS_TOKEN and THREADS_TOKEN_KIND");
        }
        if (settings.kind() == TokenState.Kind.SHORT) {
            String secret = environment.apply("THREADS_APP_SECRET");
            if (secret == null || secret.isBlank()) throw new IllegalStateException("Exchange requires THREADS_APP_SECRET");
            return client.exchangeShortLivedToken(ThreadsTokenProvider.environment(api, settings.kind()).current(), secret);
        }
        String issued = environment.apply("THREADS_TOKEN_ISSUED_AT");
        String expires = environment.apply("THREADS_TOKEN_EXPIRES_AT");
        try {
            Instant issuedAt = issued == null ? null : Instant.parse(issued);
            Instant expiresAt = expires == null ? null : Instant.parse(expires);
            if (issuedAt != null && issuedAt.isAfter(clock.instant())) throw new IllegalArgumentException();
            return new TokenState(api.accessToken(), settings.kind(), issuedAt, expiresAt, null, null);
        } catch (java.time.DateTimeException | IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid Threads token timestamps. Use confirmed UTC instants");
        }
    }

    @Override public TokenState current() {
        var service = lifecycle;
        if (service == null || service.reauthorizationRequired()) throw new Failure(NOT_AUTHORIZED);
        return active.get();
    }

    @Override public void authorizationRejected(TokenState snapshot) {
        lifecycle.authorizationRejected(snapshot);
    }

    @Override public void close() throws IOException {
        store.close();
    }
}
