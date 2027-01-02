package ru.letenkov.threadsmcp.client;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

/** Bind only fixed labels at startup. A scoped client carries the same meters onto the retry worker. */
public final class ReadMetrics {
    public static final ReadMetrics DISABLED = new ReadMetrics(null);
    public static final Set<String> TOOLS = Set.of(
            "threads_get_profile",
            "threads_get_threads",
            "threads_get_thread",
            "threads_get_my_replies",
            "threads_get_replies",
            "threads_get_conversation",
            "threads_get_mentions",
            "threads_get_insights",
            "threads_search_posts");

    private final Meters meters;

    enum Phase {
        OWNER,
        MAIN,
        RETRY,
        UNTRACKED
    }

    private record Meters(
            Counter success,
            Counter error,
            Timer duration,
            Counter owner,
            Counter main,
            Counter retry,
            Counter loop,
            Counter quota,
            Counter concurrency,
            Counter circuit,
            Counter skipped,
            Counter joined,
            Map<String, Counter> outcomes,
            AtomicInteger active) {}

    private ReadMetrics(Meters meters) {
        this.meters = meters;
    }

    public static Map<String, ReadMetrics> bind(MeterRegistry registry) {
        var active = registry.gauge("threads.read.active", new AtomicInteger());
        var loop = registry.counter("threads.read.rejected", "reason", "loop");
        var quota = registry.counter("threads.read.rejected", "reason", "quota");
        var concurrency = registry.counter("threads.read.rejected", "reason", "concurrency");
        var circuit = registry.counter("threads.read.rejected", "reason", "circuit");
        var skipped = registry.counter("threads.read.retry.skipped", "reason", "budget");
        var outcomes = new HashMap<String, Counter>();
        for (String result : Set.of("success", "api_error", "rate_limit", "timeout", "transport_error")) {
            outcomes.put(result, registry.counter("threads.read.upstream", "result", result));
        }
        var tools = new HashMap<String, ReadMetrics>();
        for (String tool : TOOLS) {
            var meters = new Meters(
                    registry.counter("threads.read.calls", "tool", tool, "outcome", "success"),
                    registry.counter("threads.read.calls", "tool", tool, "outcome", "error"),
                    registry.timer("threads.read.duration", "tool", tool),
                    registry.counter("threads.read.dispatches", "tool", tool, "phase", "owner"),
                    registry.counter("threads.read.dispatches", "tool", tool, "phase", "main"),
                    registry.counter("threads.read.dispatches", "tool", tool, "phase", "retry"),
                    loop,
                    quota,
                    concurrency,
                    circuit,
                    skipped,
                    registry.counter("threads.read.joined", "tool", tool),
                    outcomes,
                    active);
            tools.put(tool, new ReadMetrics(meters));
        }
        return Map.copyOf(tools);
    }

    public <T> T measure(Supplier<T> operation) {
        if (meters == null) {
            return operation.get();
        }
        long start = System.nanoTime();
        boolean success = false;
        try {
            T result = operation.get();
            success = true;
            return result;
        } catch (Failure failure) {
            if (failure.problem.code() == Code.AGENT_LOOP_DETECTED) {
                meters.loop.increment();
            } else if (failure.problem.code() == Code.CIRCUIT_OPEN) {
                meters.circuit.increment();
            } else if (failure.problem.code() == Code.CONCURRENCY_LIMIT_EXCEEDED) {
                meters.concurrency.increment();
            } else if (failure.problem.code() == Code.RATE_LIMITED && failure.diagnostic == null) {
                // A rate limit returned by Meta carries HTTP diagnostics, even for a Graph error.
                meters.quota.increment();
            }
            throw failure;
        } finally {
            meters.duration.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            (success ? meters.success : meters.error).increment();
        }
    }

    public void joined() {
        if (meters != null) {
            meters.joined.increment();
        }
    }

    void retrySkipped() {
        if (meters != null) {
            meters.skipped.increment();
        }
    }

    <T> T dispatch(Phase phase, Supplier<T> exchange) {
        if (meters == null) {
            return exchange.get();
        }
        Counter attempts =
                switch (phase) {
                    case OWNER -> meters.owner;
                    case MAIN -> meters.main;
                    case RETRY -> meters.retry;
                    case UNTRACKED -> null;
                };
        if (attempts == null) {
            return exchange.get();
        }
        attempts.increment();
        meters.active.incrementAndGet();
        try {
            T result = exchange.get();
            meters.outcomes.get("success").increment();
            return result;
        } catch (RuntimeException error) {
            meters.outcomes.get(outcome(error)).increment();
            throw error;
        } finally {
            meters.active.decrementAndGet();
        }
    }

    private static String outcome(RuntimeException error) {
        if (error instanceof Failure failure) {
            if (failure.problem.code() == Code.RATE_LIMITED
                    || (failure.diagnostic != null && Integer.valueOf(429).equals(failure.diagnostic.httpStatus()))) {
                return "rate_limit";
            }
            return failure.problem.code() == Code.UPSTREAM_TIMEOUT ? "timeout" : "api_error";
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof HttpTimeoutException) {
                return "timeout";
            }
        }
        return "transport_error";
    }
}
