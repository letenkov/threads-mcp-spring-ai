package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;

import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;

/** One rotation at a time. Readers can use the last committed snapshot during network I/O. */
public final class TokenLifecycleService {
    private static final Logger LOG = LoggerFactory.getLogger(TokenLifecycleService.class);
    private static final Duration MIN_AGE = Duration.ofDays(1);

    public enum Phase {
        WAITING,
        UNSUPPORTED,
        RETRY,
        REAUTHORIZE,
        BLOCKED,
        STORAGE_FAILED
    }

    public record Diagnostics(
            boolean configured,
            TokenState.Status status,
            Phase phase,
            Instant expiresAt,
            Instant lastRefreshedAt,
            Instant nextCheckAt,
            boolean reauthorizationRequired) {}

    private final TokenLifecycleProperties settings;
    private final Clock clock;
    private final ThreadsApiClient api;
    private final TokenStore store;
    private final AtomicReference<TokenState> active;

    private MeterRegistry meters;
    private TokenState pending;
    private boolean verifyBeforeRetry;
    private Instant retryAt;
    private int failures;
    private Duration warned;
    private volatile Phase phase = Phase.WAITING;

    public TokenLifecycleService(
            TokenLifecycleProperties settings,
            Clock clock,
            ThreadsApiClient api,
            TokenStore store,
            AtomicReference<TokenState> active) {
        this.settings = settings;
        this.clock = clock;
        this.api = api;
        this.store = store;
        this.active = active;
    }

    /** Optional in-process metrics only. Unknown expiry is not a zero lifetime. */
    public synchronized void bindMetrics(MeterRegistry registry) {
        meters = registry;
        if (active.get().expiresAt() != null) {
            registry.gauge(
                    "threads_token_expires_in_seconds",
                    this,
                    service -> Math.max(
                            0,
                            Duration.between(
                                            service.clock.instant(),
                                            service.active.get().expiresAt())
                                    .getSeconds()));
        }
    }

    private void count(String name) {
        if (meters != null) {
            meters.counter(name).increment();
        }
    }

    public boolean reauthorizationRequired() {
        return phase == Phase.REAUTHORIZE;
    }

    public synchronized Diagnostics diagnostics() {
        var state = active.get();
        var status = state.status(clock);
        return new Diagnostics(
                status != TokenState.Status.MISSING,
                status,
                phase,
                state.expiresAt(),
                state.lastRefreshedAt(),
                nextCheck(),
                phase == Phase.REAUTHORIZE || status == TokenState.Status.EXPIRED);
    }

    /** Called by Spring after each run. A null result ends scheduling for this generation. */
    public synchronized Instant nextCheck() {
        if (!settings.managementEnabled() || stopped()) {
            return null;
        }
        Instant now = clock.instant();
        var state = active.get();
        Instant expiry = state.expiresAt();
        if (expiry == null) {
            return phase == Phase.UNSUPPORTED ? null : now;
        }
        if (!expiry.isAfter(now)) {
            return now;
        }
        Instant next = now.plus(settings.refreshCheckInterval());
        if (retryAt != null) {
            if (retryAt.isBefore(next)) {
                next = retryAt;
            }
        } else if (settings.autoRefreshEnabled() && phase != Phase.UNSUPPORTED) {
            Instant due = dueAt(state, settings.refreshThresholdDays());
            if (due != null && due.isAfter(now) && due.isBefore(next)) {
                next = due;
            }
        }
        for (Duration threshold : settings.warningIntervals()) {
            Instant warning = expiry.minus(threshold);
            if (warning.isAfter(now) && warning.isBefore(next)) {
                next = warning;
            }
        }
        return next.isBefore(expiry) ? next : expiry;
    }

    static Instant dueAt(TokenState state, int thresholdDays) {
        Instant origin = state.lastRefreshedAt() == null ? state.issuedAt() : state.lastRefreshedAt();
        if (origin == null || state.kind() != TokenState.Kind.LONG || state.expiresAt() == null) {
            return null;
        }
        Instant eligible = origin.plus(MIN_AGE);
        if (!eligible.isBefore(state.expiresAt())) {
            return null;
        }
        Instant threshold = state.expiresAt().minus(Duration.ofDays(thresholdDays));
        return eligible.isAfter(threshold) ? eligible : threshold;
    }

    private boolean stopped() {
        return phase == Phase.REAUTHORIZE || phase == Phase.BLOCKED || phase == Phase.STORAGE_FAILED;
    }

    /** Ignore a delayed rejection from an earlier request after a successful rotation. */
    public synchronized void authorizationRejected(TokenState snapshot) {
        count("threads_api_auth_errors_total");
        if (snapshot == active.get() && !stopped()) {
            stop(Phase.REAUTHORIZE);
        }
    }

    public synchronized void check() {
        if (!settings.managementEnabled() || stopped()) {
            return;
        }
        var state = active.get();
        Instant now = clock.instant();
        switch (state.status(clock)) {
            case MISSING, INVALID, EXPIRED -> {
                count("threads_token_validation_failures_total");
                stop(Phase.REAUTHORIZE);
                return;
            }
            case UNKNOWN_EXPIRY -> {
                unsupported();
                return;
            }
            default -> warnIfDue(Duration.between(now, state.expiresAt()));
        }
        if (!settings.autoRefreshEnabled()) {
            return;
        }
        Instant due = dueAt(state, settings.refreshThresholdDays());
        if (due == null) {
            unsupported();
            return;
        }
        if (now.isBefore(due) || retryAt != null && now.isBefore(retryAt)) {
            return;
        }
        try {
            if (verifyBeforeRetry) {
                verifyOwner(state);
                verifyBeforeRetry = false;
            }
            if (pending == null) {
                count("threads_token_refresh_total");
                try {
                    pending = api.refreshLongLivedToken(state);
                } catch (Failure failed) {
                    count("threads_token_refresh_failures_total");
                    throw failed;
                }
            }
            verifyOwner(pending);
            if (pending.status(clock) != TokenState.Status.UNEXPIRED) {
                stop(Phase.BLOCKED);
                return;
            }
            store.save(pending);
            active.set(pending);
            pending = null;
            warned = null;
            failures = 0;
            retryAt = null;
            phase = Phase.WAITING;
        } catch (Failure failure) {
            handleFailure(failure);
        } catch (IOException storageFailure) {
            stop(Phase.STORAGE_FAILED);
        } catch (RuntimeException unexpected) {
            // Neither upstream exceptions nor storage paths belong in the scheduler logs.
            stop(Phase.BLOCKED);
        }
    }

    private void verifyOwner(TokenState state) {
        try {
            api.verifyTokenOwner(state);
        } catch (Failure failed) {
            count("threads_token_validation_failures_total");
            throw failed;
        }
    }

    private void handleFailure(Failure failure) {
        Code code = failure.problem.code();
        if (code == Code.NOT_AUTHORIZED) {
            count("threads_api_auth_errors_total");
            stop(Phase.REAUTHORIZE);
        } else if (!failure.problem.retryable()) {
            stop(Phase.BLOCKED);
        } else {
            // A timeout or unusable response leaves the outcome unknown. Validate before retrying.
            if (pending == null && code != Code.RATE_LIMITED) {
                verifyBeforeRetry = true;
            }
            Duration delay =
                    retryDelay(++failures, settings.refreshCheckInterval(), failure.problem.retryAfterSeconds());
            if (failures >= 3) {
                failures = 0;
            }
            retryAt = clock.instant().plus(delay);
            phase = Phase.RETRY;
            if (retryAt.isBefore(active.get().expiresAt())) {
                LOG.warn("Threads token check delayed. Reason {}. Earliest retry {}", code, retryAt);
            } else {
                LOG.warn("Threads token cannot be renewed before expiry. Reason {}", code);
            }
        }
    }

    static Duration retryDelay(int failures, Duration interval, Integer minimumSeconds) {
        // v2 persists a cumulative count. Every third refusal waits a full check interval.
        int attempt = failures % 3;
        Duration delay = interval;
        if (attempt != 0) {
            long seconds = 30L << (attempt - 1);
            delay = Duration.ofSeconds(seconds + ThreadLocalRandom.current().nextLong(seconds / 2));
        }
        return minimumSeconds != null && minimumSeconds > delay.getSeconds()
                ? Duration.ofSeconds(minimumSeconds)
                : delay;
    }

    private void warnIfDue(Duration remaining) {
        Duration threshold = settings.warningIntervals().stream()
                .filter(d -> remaining.compareTo(d) <= 0)
                .min(Duration::compareTo)
                .orElse(null);
        if (threshold != null && (warned == null || threshold.compareTo(warned) < 0)) {
            warned = threshold;
            LOG.warn("Threads token expires within {}", threshold);
        }
    }

    private void unsupported() {
        if (phase != Phase.UNSUPPORTED) {
            LOG.warn("Threads token cannot be renewed with the available metadata");
        }
        phase = Phase.UNSUPPORTED;
    }

    private void stop(Phase reason) {
        phase = reason;
        pending = null;
        retryAt = null;
        if (reason == Phase.REAUTHORIZE) {
            LOG.warn(
                    "Threads token renewal stopped. REAUTHORIZE required. Token status {}",
                    active.get().status(clock));
        } else {
            LOG.warn(
                    "Threads token renewal stopped. Reason {}. Check credentials and storage before restarting",
                    reason);
        }
    }
}
