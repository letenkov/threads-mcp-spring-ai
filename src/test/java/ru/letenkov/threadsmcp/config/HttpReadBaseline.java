package ru.letenkov.threadsmcp.config;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.ResponseCreator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.QuotaFixture;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.config.HttpTransportTest.dispatches;

// Opt-in snapshot of v0.11.0. Request counts will intentionally change as protections are introduced.
class HttpReadBaseline {
    static final int CLIENTS = 5;
    private static final int SAMPLES = 10;
    private static final JsonMapper JSON = JsonMapper.shared();
    private final AtomicInteger ids = new AtomicInteger(1);

    record Reply(JsonNode message, int bytes) {}

    interface Caller {
        Reply call(int session, String request) throws Exception;
    }

    private record Read(String tool, String path, String fixture, Map<String, ?> args) {}

    record Sample(long nanos, int bytes) {}

    @Test
    @Timeout(60)
    void measure() throws Exception {
        new HttpTransportTest().measureReads(this);
    }

    void run(QuotaFixture upstream, SimpleMeterRegistry meters, Caller caller) throws Exception {
        catalog(upstream, meters, caller, null);
        parallel(upstream, caller, meters, true);
        parallel(upstream, caller, meters, false);
        failures(upstream, caller, meters);
    }

    void catalog(QuotaFixture upstream, SimpleMeterRegistry meters, Caller caller, String mode) throws Exception {
        var post = Map.of("threadId", "123");
        var metrics = Map.of(
                "target", "ACCOUNT", "metrics", List.of("views", "likes"), "since", 1726358400L, "until", 1726617600L);
        var reads = List.of(
                new Read("threads_get_profile", "me", "profile", Map.of()),
                new Read("threads_get_threads", "me/threads", "posts", Map.of()),
                new Read("threads_get_thread", "123", "post", post),
                new Read("threads_get_replies", "123/replies", "replies", post),
                new Read("threads_get_conversation", "123/conversation", "conversation", post),
                new Read("threads_get_mentions", "me/mentions", "mentions", Map.of()),
                new Read("threads_get_insights", "me/threads_insights", "account", metrics),
                new Read("threads_search_posts", "keyword_search", "search", Map.of("query", "Java")));
        var failures = new ArrayList<Sample>();
        for (Read read : reads) {
            var samples = sequential(upstream, caller, read);
            if (mode != null) {
                HttpReadLoad.report(
                        mode, read.tool(), samples, SAMPLES, 0, read.path().equals("me") ? 0 : SAMPLES, SAMPLES, 0, 1);
            }
            failures.add(gatewayFailure(upstream, caller, read));
            // Includes one warmup, ten samples and one failed call with a retry.
            String tool = read.tool();
            assertEquals(
                    SAMPLES + 1,
                    meters.get("threads.read.calls")
                            .tags("tool", tool, "outcome", "success")
                            .counter()
                            .count());
            assertEquals(
                    1,
                    meters.get("threads.read.calls")
                            .tags("tool", tool, "outcome", "error")
                            .counter()
                            .count());
            assertEquals(
                    SAMPLES + 2,
                    meters.get("threads.read.duration")
                            .tag("tool", tool)
                            .timer()
                            .count());
            assertEquals(read.path().equals("me") ? 0 : SAMPLES + 2, dispatches(meters, tool, "owner"));
            assertEquals(SAMPLES + 2, dispatches(meters, tool, "main"));
            assertEquals(1, dispatches(meters, tool, "retry"));
        }
        if (mode != null) {
            HttpReadLoad.report(mode, "catalog-503", failures, 0, 0, reads.size() - 1, reads.size(), reads.size(), 1);
        }
    }

    private static void countReads(
            QuotaFixture upstream, Read read, AtomicInteger owners, AtomicInteger main, ResponseCreator response)
            throws IOException {
        String profile = fixture("profile");
        upstream.expectReads(request -> {
            assertEquals(HttpMethod.GET, request.getMethod());
            String path = request.getURI().getPath();
            if (!read.path().equals("me") && path.equals("/v1.0/me")) {
                owners.incrementAndGet();
                return withSuccess(profile, MediaType.APPLICATION_JSON).createResponse(request);
            }
            assertEquals("/v1.0/" + read.path(), path);
            main.incrementAndGet();
            return response.createResponse(request);
        });
    }

    private List<Sample> sequential(QuotaFixture upstream, Caller caller, Read read) throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        var owners = new AtomicInteger();
        var main = new AtomicInteger();
        var success = withSuccess(fixture(read.fixture()), MediaType.APPLICATION_JSON);
        countReads(upstream, read, owners, main, success);
        call(caller, 0, read.tool(), read.args(), null);
        owners.set(0);
        main.set(0);
        var samples = new ArrayList<Sample>();
        for (int i = 0; i < SAMPLES; i++) {
            samples.add(call(caller, 0, read.tool(), read.args(), null));
        }
        upstream.verifyAndReset();
        assertEquals(read.path().equals("me") ? 0 : SAMPLES, owners.get());
        assertEquals(SAMPLES, main.get());
        var times = samples.stream().mapToLong(Sample::nanos).sorted().toArray();
        double medianMs = (times[SAMPLES / 2 - 1] + times[SAMPLES / 2]) / 2_000_000.0;
        double bytes = samples.stream().mapToInt(Sample::bytes).average().orElseThrow();
        System.err.printf(
                Locale.ROOT,
                "R0 %s calls=%d owners=%d main=%d median_ms=%.2f mean_bytes=%.1f%n",
                read.tool(),
                SAMPLES,
                owners.get(),
                main.get(),
                medianMs,
                bytes);
        return samples;
    }

    private Sample gatewayFailure(QuotaFixture upstream, Caller caller, Read read) throws Exception {
        var owners = new AtomicInteger();
        var attempts = new AtomicInteger();
        countReads(upstream, read, owners, attempts, withRawStatus(503));
        var sample = call(caller, 0, read.tool(), read.args(), "UPSTREAM_ERROR");
        upstream.verifyAndReset();
        assertEquals(read.path().equals("me") ? 0 : 1, owners.get());
        assertEquals(2, attempts.get());
        System.err.printf("R0 %s 503 owners=%d attempts=%d%n", read.tool(), owners.get(), attempts.get());
        return sample;
    }

    void shared(QuotaFixture upstream, SimpleMeterRegistry meters, Caller caller) throws Exception {
        var tool = "threads_get_thread";
        var args = Map.of("threadId", "123");
        var joined = meters.get("threads.read.joined").tag("tool", tool).counter();
        var profile = fixture("profile");
        for (int status : new int[] {200, 503, 404}) {
            var owners = new AtomicInteger();
            var main = new AtomicInteger();
            var release = new CountDownLatch(1);
            double before = joined.count();
            upstream.expectReads(request -> {
                if (request.getURI().getPath().equals("/v1.0/me")) {
                    owners.incrementAndGet();
                    return withSuccess(profile, MediaType.APPLICATION_JSON).createResponse(request);
                }
                assertEquals("/v1.0/123", request.getURI().getPath());
                int attempt = main.incrementAndGet();
                try {
                    if (!release.await(6, TimeUnit.SECONDS)) {
                        throw new IOException("Main GET remained blocked");
                    }
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    throw new IOException(stopped);
                }
                return status == 200 || attempt == 2
                        ? withSuccess(JSON.writeValueAsString(Map.of("id", "123")), MediaType.APPLICATION_JSON)
                                .createResponse(request)
                        : withRawStatus(status).createResponse(request);
            });
            try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
                var results = new ArrayList<Future<Sample>>();
                try {
                    for (int i = 0; i < CLIENTS; i++) {
                        int index = i;
                        results.add(
                                pool.submit(() -> call(caller, index, tool, args, status == 404 ? "NOT_FOUND" : null)));
                        await().pollInterval(Duration.ofMillis(5))
                                .atMost(Duration.ofSeconds(2))
                                .until(() -> index == 0 ? main.get() == 1 : joined.count() == before + index);
                    }
                    assertEquals(5, owners.get());
                    assertEquals(1, main.get());
                } finally {
                    release.countDown();
                }
                for (var result : results) {
                    result.get();
                }
            }
            upstream.verifyAndReset();
            assertEquals(status == 503 ? 2 : 1, main.get());
            assertEquals(4, joined.count() - before);
            System.err.printf("R7 status=%d owners=%d attempts=%d joined=4%n", status, owners.get(), main.get());
        }
        assertEquals(3, dispatches(meters, tool, "main"));
        assertEquals(1, dispatches(meters, tool, "retry"));
        // One shared failure counts once. One fresh failure blocks the following call.
        upstream.expectOwner();
        upstream.expectPost(404);
        call(caller, 0, tool, args, "NOT_FOUND");
        upstream.verifyAndReset();
        call(caller, 1, tool, args, "AGENT_LOOP_DETECTED");
        upstream.verifyAndReset();
        assertEquals(0, meters.get("threads.read.active").gauge().value());
        parallel(upstream, caller, meters, false);
        burst(upstream, meters, caller);
    }

    private void burst(QuotaFixture upstream, SimpleMeterRegistry meters, Caller caller) throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        String tool = "threads_get_thread";
        var joined = meters.get("threads.read.joined").tag("tool", tool).counter();
        double before = joined.count();
        var owners = new AtomicInteger();
        var main = new AtomicInteger();
        var releaseOwners = new CountDownLatch(1);
        var releaseMain = new CountDownLatch(1);
        var profile = fixture("profile");
        var post = JSON.writeValueAsString(Map.of("id", "123"));
        upstream.expectReads(request -> {
            boolean owner = request.getURI().getPath().equals("/v1.0/me");
            (owner ? owners : main).incrementAndGet();
            try {
                if (!(owner ? releaseOwners : releaseMain).await(5, TimeUnit.SECONDS)) {
                    throw new IOException("Burst did not finish");
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException(stopped);
            }
            return withSuccess(owner ? profile : post, MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ExecutorCompletionService<JsonNode>(pool);
            try {
                for (int i = 0; i < CLIENTS; i++) {
                    int session = i;
                    var params = Map.of("name", tool, "arguments", Map.of("threadId", "123"));
                    var body = JSON.writeValueAsString(Map.of(
                            "jsonrpc", "2.0", "id", ids.incrementAndGet(), "method", "tools/call", "params", params));
                    results.submit(() -> caller.call(session, body)
                            .message()
                            .required("result")
                            .required("structuredContent"));
                }
                assertEquals(
                        "CONCURRENCY_LIMIT_EXCEEDED",
                        results.take().get().required("code").asString());
                releaseOwners.countDown();
                await().pollInterval(Duration.ofMillis(5))
                        .atMost(Duration.ofSeconds(2))
                        .until(() -> joined.count() == before + 3);
            } finally {
                releaseOwners.countDown();
                releaseMain.countDown();
            }
            for (int i = 0; i < 4; i++) {
                assertEquals("123", results.take().get().required("id").asString());
            }
        }
        upstream.verifyAndReset();
        assertEquals(4, owners.get());
        assertEquals(1, main.get());
        assertEquals(0, meters.get("threads.read.active").gauge().value());
        System.err.println("R7 burst owners=4 main=1 joined=3 rejected=1");
    }

    private void parallel(QuotaFixture upstream, Caller caller, SimpleMeterRegistry meters, boolean same)
            throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        var owners = new AtomicInteger();
        var main = new AtomicInteger();
        var arrived = new CountDownLatch(CLIENTS - 1);
        var release = new CountDownLatch(1);
        var rejected =
                meters.get("threads.read.rejected").tag("reason", "concurrency").counter();
        double before = rejected.count();
        String profile = fixture("profile");
        upstream.expectReads(request -> {
            assertEquals(HttpMethod.GET, request.getMethod());
            String path = request.getURI().getPath();
            if (path.equals("/v1.0/me")) {
                owners.incrementAndGet();
                return withSuccess(profile, MediaType.APPLICATION_JSON).createResponse(request);
            }
            String id = path.substring("/v1.0/".length());
            main.incrementAndGet();
            arrived.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) {
                    throw new IOException("Held reads not released");
                }
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
                throw new IOException(stopped);
            }
            return withSuccess(JSON.writeValueAsString(Map.of("id", id)), MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<Sample>>();
            try {
                for (int i = 0; i < CLIENTS - 1; i++) {
                    int session = i;
                    String id = Integer.toString(same ? 123 : 123 + i);
                    results.add(pool.submit(
                            () -> call(caller, session, "threads_get_thread", Map.of("threadId", id), null)));
                }
                assertEquals(true, arrived.await(5, TimeUnit.SECONDS));
                assertEquals(4, meters.get("threads.read.active").gauge().value());
                call(
                        caller,
                        4,
                        "threads_get_thread",
                        Map.of("threadId", same ? "123" : "127"),
                        "CONCURRENCY_LIMIT_EXCEEDED");
                assertEquals(before + 1, rejected.count());
                assertEquals(4, owners.get());
                assertEquals(4, main.get());
            } finally {
                release.countDown();
            }
            for (var result : results) {
                result.get();
            }
        }
        call(caller, 4, "threads_get_thread", Map.of("threadId", same ? "123" : "127"), null);
        upstream.verifyAndReset();
        assertEquals(0, meters.get("threads.read.active").gauge().value());
        assertEquals(CLIENTS, owners.get());
        assertEquals(CLIENTS, main.get());
        System.err.printf(
                "R4 parallel same=%s rejected=1 recovered=1 successes=%d owners=%d main=%d%n",
                same, CLIENTS, owners.get(), main.get());
    }

    private void failures(QuotaFixture upstream, Caller caller, SimpleMeterRegistry meters) throws Exception {
        upstream.advance(Duration.ofMinutes(2));
        var post = Map.of("threadId", "123");
        for (int i = 0; i < SAMPLES; i++) {
            upstream.expectOwner();
            upstream.expectPost(503);
            if (i < 5) {
                upstream.expectPost(503);
            }
            call(caller, i % CLIENTS, "threads_get_thread", post, "UPSTREAM_ERROR");
            upstream.verifyAndReset();
        }
        assertEquals(
                5,
                meters.get("threads.read.retry.skipped")
                        .tag("reason", "budget")
                        .counter()
                        .count());
        upstream.expectOwner();
        upstream.expectPost(429);
        call(caller, 0, "threads_get_thread", post, "RATE_LIMITED");
        upstream.verifyAndReset();
        call(caller, 1, "threads_get_profile", Map.of(), "RATE_LIMITED");
        upstream.verifyAndReset();
        System.err.printf(
                "R5 503 calls=%1$d owners=%1$d main=%1$d retries=5 skipped=5; 429 follow-up dispatches=0%n", SAMPLES);
    }

    Sample call(Caller caller, int session, String tool, Map<String, ?> args, String error) throws Exception {
        int id = ids.incrementAndGet();
        var params = Map.of("name", tool, "arguments", args);
        String request =
                JSON.writeValueAsString(Map.of("jsonrpc", "2.0", "id", id, "method", "tools/call", "params", params));
        long start = System.nanoTime();
        Reply reply = caller.call(session, request);
        long elapsed = System.nanoTime() - start;
        assertEquals(id, reply.message().path("id").asInt());
        var result = reply.message().required("result");
        assertEquals(error != null, result.path("isError").asBoolean());
        var content = result.required("structuredContent");
        if (error != null) {
            assertEquals(error, content.path("code").asString());
            if (error.equals("CONCURRENCY_LIMIT_EXCEEDED")) {
                assertEquals(false, content.required("retryable").asBoolean());
                assertEquals(true, content.path("retryAfterSeconds").isNull() || !content.has("retryAfterSeconds"));
            }
        } else if (tool.equals("threads_get_thread")) {
            assertEquals(args.get("threadId"), content.path("id").asString());
        }
        return new Sample(elapsed, reply.bytes());
    }

    private static String fixture(String name) throws IOException {
        return new ClassPathResource("fixtures/" + name + ".json").getContentAsString(UTF_8);
    }
}
