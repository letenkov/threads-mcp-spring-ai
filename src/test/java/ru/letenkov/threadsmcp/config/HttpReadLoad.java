package ru.letenkov.threadsmcp.config;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;

import ru.letenkov.threadsmcp.client.QuotaFixture;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.HttpReadBaseline.Caller;
import ru.letenkov.threadsmcp.config.HttpReadBaseline.Sample;

import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.config.HttpTransportTest.dispatches;

// Explicitly selected by -Dtest=HttpReadLoad. Each mode gets a fresh server and five authenticated sessions.
class HttpReadLoad {
    private static final String TOOL = "threads_get_thread";
    private static final Map<String, String> POST = Map.of("threadId", "123");
    private static final int WAVES = 4;
    private final HttpReadBaseline baseline = new HttpReadBaseline();
    private Mode mode;
    private QuotaFixture upstream;
    private SimpleMeterRegistry meters;
    private Caller caller;

    enum Mode {
        CONTROL,
        CONCURRENCY,
        RETRY,
        CIRCUIT,
        SHARING,
        ALL
    }

    private int slots() {
        return mode == Mode.CONCURRENCY || mode == Mode.ALL ? 4 : 5;
    }

    private int retries() {
        return mode == Mode.RETRY || mode == Mode.ALL ? 5 : 20;
    }

    int threshold() {
        return mode == Mode.CIRCUIT || mode == Mode.ALL ? 50 : 100;
    }

    boolean sharing() {
        return mode == Mode.SHARING || mode == Mode.ALL;
    }

    @ParameterizedTest
    @EnumSource(Mode.class)
    @Timeout(90)
    void compare(Mode selected) throws Exception {
        mode = selected;
        new HttpTransportTest().load(this);
    }

    void run(ConfigurableApplicationContext app, Caller sessions) throws Exception {
        caller = sessions;
        upstream = app.getBean(QuotaFixture.class);
        meters = app.getBean(SimpleMeterRegistry.class);
        var client = app.getBean(ThreadsApiClient.class);
        if (mode != Mode.ALL) {
            upstream.loadLimits(client, slots(), retries());
        }
        baseline.catalog(upstream, meters, caller, mode.name());
        parallel(true);
        parallel(false);
        cooldown();
        failures();
        assertEquals(0, meters.get("threads.read.active").gauge().value());
        assertEquals(slots(), upstream.availableSlots(client));
        var flights = ReflectionTestUtils.getField(app.getBean("readCalls"), "flights");
        assertEquals(List.of(), ReflectionTestUtils.getField(flights, "groups"));
    }

    private void parallel(boolean same) throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        boolean join = same && sharing();
        int admitted = join ? 5 : slots();
        var samples = new ArrayList<Sample>();
        var peak = new AtomicInteger();
        var before = counts();
        for (int wave = 0; wave < WAVES; wave++) {
            wave(same, join, admitted, samples, peak);
        }
        int owners = admitted * WAVES;
        int main = join ? WAVES : owners;
        check(before, owners, main, 0);
        assertEquals(join ? 2 : admitted, peak.get());
        report(
                mode.name(),
                same ? "same" : "different",
                samples,
                owners,
                samples.size() - owners,
                owners,
                main,
                0,
                peak.get());
    }

    private void wave(boolean same, boolean join, int admitted, List<Sample> samples, AtomicInteger peak)
            throws Exception {
        var release = new CountDownLatch(1);
        var held = new AtomicInteger();
        var joined = meters.get("threads.read.joined").tag("tool", TOOL).counter();
        double initial = joined.count();
        upstream.expectReads(request -> {
            int active = (int) meters.get("threads.read.active").gauge().value();
            peak.accumulateAndGet(active, Math::max);
            String path = request.getURI().getPath();
            if (path.equals("/v1.0/me")) {
                return withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON)
                        .createResponse(request);
            }
            held.incrementAndGet();
            waitForRelease(release);
            String id = path.substring("/v1.0/".length());
            return withSuccess("{\"id\":\"" + id + "\"}", MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<Sample>>();
            try {
                for (int i = 0; i < admitted; i++) {
                    int index = i;
                    var args = Map.of("threadId", Integer.toString(same ? 123 : 123 + i));
                    results.add(pool.submit(() -> baseline.call(caller, index, TOOL, args, null)));
                    await().pollInterval(Duration.ofMillis(2))
                            .atMost(Duration.ofSeconds(3))
                            .until(() ->
                                    join && index > 0 ? joined.count() == initial + index : held.get() == index + 1);
                }
                if (admitted == 4) {
                    samples.add(baseline.call(
                            caller, 4, TOOL, same ? POST : Map.of("threadId", "127"), "CONCURRENCY_LIMIT_EXCEEDED"));
                }
            } finally {
                release.countDown();
            }
            for (var result : results) {
                samples.add(result.get());
            }
        }
        upstream.verifyAndReset();
    }

    private static void waitForRelease(CountDownLatch release) throws IOException {
        try {
            if (!release.await(6, TimeUnit.SECONDS)) {
                throw new IOException("Load barrier timeout");
            }
        } catch (InterruptedException stopped) {
            Thread.currentThread().interrupt();
            throw new IOException(stopped);
        }
    }

    private void cooldown() throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        var before = counts();
        upstream.expectOwner();
        upstream.expectPost(429);
        var first = baseline.call(caller, 0, TOOL, POST, "RATE_LIMITED");
        var second = baseline.call(caller, 1, "threads_get_profile", Map.of(), "RATE_LIMITED");
        upstream.verifyAndReset();
        check(before, 1, 1, 0);
        report(mode.name(), "429", List.of(first, second), 0, 1, 1, 1, 0, 1);
    }

    private void failures() throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        int admitted = threshold() == 50 ? 10 : 20;
        var before = counts();
        for (int batch = 0; batch < 2; batch++) {
            var samples = new ArrayList<Sample>();
            for (int i = batch * 10; i < batch * 10 + 10; i++) {
                if (i < admitted) {
                    upstream.expectOwner();
                    upstream.expectPost(503);
                    if (i < retries()) {
                        upstream.expectPost(503);
                    }
                }
                samples.add(baseline.call(caller, i % 5, TOOL, POST, i < admitted ? "UPSTREAM_ERROR" : "CIRCUIT_OPEN"));
                upstream.verifyAndReset();
            }
            int sent = batch == 0 ? 10 : admitted - 10;
            int retry = Math.min(sent, Math.max(0, retries() - batch * 10));
            check(before, sent, sent, retry);
            report(mode.name(), "503-" + batch, samples, 0, 10 - sent, sent, sent, retry, sent == 0 ? 0 : 1);
            before = counts();
        }
    }

    private record Counts(double owners, double main, double retry) {}

    private Counts counts() {
        return new Counts(
                dispatches(meters, TOOL, "owner"), dispatches(meters, TOOL, "main"), dispatches(meters, TOOL, "retry"));
    }

    private void check(Counts before, int owners, int main, int retry) {
        assertEquals(new Counts(before.owners() + owners, before.main() + main, before.retry() + retry), counts());
    }

    static void report(
            String mode,
            String scenario,
            List<Sample> samples,
            int ok,
            int rejected,
            int owners,
            int main,
            int retries,
            int peak) {
        var times = samples.stream().mapToLong(Sample::nanos).sorted().toArray();
        double bytes = samples.stream().mapToInt(Sample::bytes).average().orElseThrow();
        System.err.printf(
                Locale.ROOT,
                "R9 %s %s n=%d ok=%d local=%d owner=%d main=%d retry=%d peak=%d p50_ms=%.2f p95_ms=%.2f bytes=%.1f%n",
                mode,
                scenario,
                times.length,
                ok,
                rejected,
                owners,
                main,
                retries,
                peak,
                times[(times.length - 1) / 2] / 1e6,
                times[(int) Math.ceil(times.length * 0.95) - 1] / 1e6,
                bytes);
    }
}
