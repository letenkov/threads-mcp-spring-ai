package ru.letenkov.threadsmcp.config;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyPair;
import java.time.Duration;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.prometheusmetrics.PrometheusMeterRegistry;
import jakarta.servlet.AsyncEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import ru.letenkov.threadsmcp.ThreadsMcpApplication;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MetricsExportTest {
    private static final String SECRET = Base64.getUrlEncoder().withoutPadding().encodeToString(new byte[32]);
    private final HttpClient client = HttpClient.newHttpClient();

    private ConfigurableApplicationContext start(boolean enabled, Path file) {
        return new SpringApplication(ThreadsMcpApplication.class, HttpTransportTest.Keys.class)
                .run(
                        "--spring.config.location=classpath:/application.yml",
                        "--spring.profiles.active=streamable-http",
                        "--server.port=0",
                        "--threads.api.access-token=synthetic",
                        "--threads.http.issuer=https://issuer.example.org",
                        "--threads.http.subject=owner",
                        "--threads.http.jwks=https://issuer.example.org/keys",
                        "--threads.http.resource=https://mcp.example.org/mcp",
                        "--threads.metrics.enabled=" + enabled,
                        "--threads.metrics.token-file=" + file);
    }

    private HttpResponse<String> get(String url, String... headers) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(5));
        if (headers.length > 0) {
            request.headers(headers);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void asyncTimeoutAndCompletionCountOnce() throws Exception {
        var registry = new MetricsConfiguration().metricsRegistry();
        try {
            var filter = new McpRequestMetrics(registry);
            var request = new MockHttpServletRequest("POST", "/mcp");
            request.setAsyncSupported(true);
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (req, res) -> req.startAsync(req, res));
            var context = (MockAsyncContext) request.getAsyncContext();
            var listener = context.getListeners().getFirst();
            listener.onTimeout(new AsyncEvent(context));
            context.complete();
            assertEquals(
                    1,
                    registry.get("threads.mcp.http.requests")
                            .tag("result", "aborted")
                            .counter()
                            .count());
            assertEquals(1, registry.getMeters().size());
        } finally {
            registry.close();
        }
    }

    @Test
    void boundsSeriesAndReplacesUntrustedDescriptions() {
        var registry = new MetricsConfiguration().metricsRegistry();
        try {
            Gauge.builder("threads_token_expires_in_seconds", () -> 42)
                    .description("private-value")
                    .register(registry);
            int before = registry.getMeters().size();
            for (int i = 0; i < 100; i++) {
                String value = "private-value-" + i;
                registry.counter("threads.read.calls", "tool", value, "outcome", "error")
                        .increment();
                registry.counter("threads.read.dispatches", "tool", "threads_get_thread", "phase", value)
                        .increment();
                registry.counter("threads.mcp.http.requests", "result", value).increment();
                registry.counter("threads.read.upstream", "result", value).increment();
                registry.counter("threads.read.rejected", "reason", value).increment();
                Gauge.builder("process.cpu.usage", () -> 1)
                        .tag("session", value)
                        .register(registry);
                Gauge.builder("threads_token_expires_in_seconds", () -> 1)
                        .tag("token", value)
                        .register(registry);
            }
            registry.counter("threads_token_refresh_total").increment();
            assertEquals(1, before);
            assertEquals(before, registry.getMeters().size());
            String body = registry.scrape();
            assertTrue(body.contains("threads_token_expires_in_seconds 42"));
            assertTrue(body.contains("# HELP threads_token_expires_in_seconds Seconds until"));
            assertFalse(body.contains("private-value"));
            assertFalse(body.contains("threads_token_refresh"));
        } finally {
            registry.close();
        }
    }

    @Test
    void disabledDoesNotLoadKeyOrExposeRegistry() throws Exception {
        try (var app = start(false, Path.of("missing"))) {
            assertTrue(app.getBeansOfType(PrometheusMeterRegistry.class).isEmpty());
            String url = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
            assertFalse(get(url + "/internal/metrics", "Authorization", "Bearer " + SECRET)
                            .statusCode()
                    == 200);
        }
    }

    @Test
    void requiresPrivateRegularFile(@TempDir Path dir) throws Exception {
        Path key = dir.toRealPath().resolve("key");
        Files.writeString(key, SECRET);
        Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-r--r--"));
        assertThrows(IllegalStateException.class, () -> new MetricsEndpoint(key.toString(), null));
        Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"));
        Path link = Files.createSymbolicLink(dir.resolve("link"), key);
        assertThrows(IllegalStateException.class, () -> new MetricsEndpoint(link.toString(), null));
        Files.writeString(key, "malformed");
        assertThrows(IllegalStateException.class, () -> new MetricsEndpoint(key.toString(), null));
    }

    @Test
    void protectedScrapeUsesBoundedSeriesAndSeconds(@TempDir Path dir) throws Exception {
        Path key = dir.toRealPath().resolve("key");
        Files.writeString(key, SECRET + "\n");
        Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("r--------"));
        try (var app = start(true, key)) {
            var registry = app.getBean(PrometheusMeterRegistry.class);
            String base = "http://127.0.0.1:" + app.getEnvironment().getRequiredProperty("local.server.port");
            String url = base + "/internal/metrics";
            String auth = "Bearer " + SECRET;
            assertEquals(401, get(url).statusCode());
            assertEquals(401, get(url, "Authorization", "Bearer incorrect").statusCode());
            assertEquals(
                    401, get(url, "Authorization", auth, "Authorization", auth).statusCode());
            assertEquals(403, get(url + "?x=y", "Authorization", auth).statusCode());
            assertEquals(
                    403,
                    get(url, "Authorization", auth, "Origin", "https://example.org")
                            .statusCode());
            assertEquals(401, get(base + "/mcp", "Authorization", auth).statusCode());
            String jwt = HttpTransportTest.token(
                    app.getBean(KeyPair.class), "owner", "threads.read", "https://mcp.example.org/mcp", 300);
            assertEquals(401, get(url, "Authorization", "Bearer " + jwt).statusCode());
            assertFalse(get(url + "/", "Authorization", auth).body().contains("threads_read"));
            assertFalse(client.send(
                            HttpRequest.newBuilder(URI.create(url))
                                    .header("Authorization", auth)
                                    .POST(HttpRequest.BodyPublishers.noBody())
                                    .build(),
                            HttpResponse.BodyHandlers.ofString())
                    .body()
                    .contains("threads_read"));
            registry.counter("unrelated").increment();
            registry.counter("threads.read.calls", "tool", "unexpected", "outcome", "error")
                    .increment();
            registry.timer("threads.read.duration", "tool", "threads_get_profile")
                    .record(20, TimeUnit.MILLISECONDS);
            var response = get(url, "Authorization", auth);
            assertEquals(200, response.statusCode());
            assertTrue(
                    response.headers().firstValue("Content-Type").orElseThrow().contains("version=0.0.4"));
            assertEquals(
                    "no-store", response.headers().firstValue("Cache-Control").orElseThrow());
            String body = response.body();
            for (String forbidden : List.of(
                    "unrelated",
                    "unexpected",
                    SECRET,
                    jwt,
                    "synthetic",
                    "threads_get_my_replies",
                    "threads_loop_rejected")) {
                assertFalse(body.contains(forbidden), forbidden);
            }
            var descriptions =
                    body.lines().filter(line -> line.startsWith("# HELP ")).toList();
            assertTrue(descriptions.size() >= 16);
            for (String line : descriptions) {
                assertTrue(line.matches("# HELP [a-z0-9_]+ [A-Z].+"), line);
            }
            assertTrue(body.contains("process_uptime_seconds "));
            assertTrue(body.contains("jvm_gc_collections_total "));
            assertTrue(body.contains("jvm_gc_collection_seconds_total "));
            assertTrue(body.contains("jvm_heap_used_bytes "));
            assertTrue(body.contains("jvm_heap_committed_bytes "));
            assertTrue(body.contains("jvm_nonheap_used_bytes "));
            assertTrue(body.contains("jvm_threads_live "));
            assertFalse(body.contains("threads_token_expires_in_seconds"));
            assertTrue(body.contains("threads_read_calls_total"));
            assertTrue(body.contains("threads_mcp_http_requests_total{result=\"4xx\"} 1"));
            assertTrue(body.contains("threads_read_upstream_total"));
            var buckets = body.lines()
                    .filter(line -> line.startsWith("threads_read_duration_seconds_bucket{")
                            && line.contains("threads_get_profile"))
                    .toList();
            assertEquals(16, buckets.size());
            assertTrue(buckets.getFirst().contains("le=\"0.01\"")
                    && buckets.getFirst().contains("} 0"));
            assertTrue(buckets.get(1).contains("le=\"0.025\"") && buckets.get(1).contains("} 1"));
            assertTrue(buckets.getLast().contains("+Inf"));
        }
    }
}
