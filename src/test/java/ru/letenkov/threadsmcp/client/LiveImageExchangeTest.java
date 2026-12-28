package ru.letenkov.threadsmcp.client;

import java.net.URI;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.ByteArrayEntity;
import org.apache.hc.core5.http.message.BasicClassicHttpResponse;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.client.ImageExchange.Key;
import static ru.letenkov.threadsmcp.client.ImageExchange.Request;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step;

class LiveImageExchangeTest {
    private final LiveImageExchange wire = new LiveImageExchange("page-only", "threads-only", () -> {});

    @Test
    void credentialAudienceAndPinAreMandatory() {
        var fb = URI.create("https://graph.facebook.com/v27.0/me?fields=id");
        var threads = URI.create("https://graph.threads.net/v1.0/me?fields=id");
        var cdn = URI.create("https://preview.fbcdn.net/sample.png?sig=example");
        var page = wire.prepare(new Request(Step.PAGE, "GET", fb, Key.PAGE, null, null, null));
        assertEquals("Bearer page-only", page.getFirstHeader("Authorization").getValue());
        var profile = wire.prepare(new Request(Step.PROFILE, "GET", threads, Key.THREADS, null, null, null));
        assertEquals(
                "Bearer threads-only", profile.getFirstHeader("Authorization").getValue());
        var source = wire.prepare(new Request(Step.SOURCE, "GET", cdn, Key.NONE, null, null, SimulatedMeta.IP));
        assertFalse(source.containsHeader("Authorization"));
        assertEquals("/sample.png?sig=example", source.getRequestUri());
        for (var bad : List.of(
                new Request(Step.PAGE, "GET", threads, Key.PAGE, null, null, null),
                new Request(Step.PROFILE, "GET", fb, Key.THREADS, null, null, null),
                new Request(Step.SOURCE, "GET", cdn, Key.PAGE, null, null, SimulatedMeta.IP),
                new Request(Step.MEDIA, "GET", cdn, Key.NONE, null, null, "127.0.0.1"),
                new Request(Step.SOURCE, "GET", cdn, Key.NONE, null, null, null),
                new Request(Step.DELETE, "GET", fb, Key.PAGE, null, null, null))) {
            assertThrows(IllegalStateException.class, () -> wire.prepare(bad));
        }
    }

    @Test
    void sendsOnceOverAnInMemoryConnectionAndChecksGuardBeforeSending() throws Exception {
        var request = new Request(
                Step.PUBLISH,
                "POST",
                URI.create("https://graph.threads.net/v1.0/me/threads_publish"),
                Key.THREADS,
                "application/x-www-form-urlencoded",
                "creation_id=42".getBytes(),
                null);
        var bytes = new java.io.ByteArrayOutputStream();
        var input = new java.io.ByteArrayInputStream(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n"
                        + "Transfer-Encoding: chunked\r\n\r\n2\r\n{}\r\n0\r\n\r\n")
                .getBytes());
        try (var socket = new java.net.Socket() {
                    @Override
                    public java.io.InputStream getInputStream() {
                        return input;
                    }

                    @Override
                    public java.io.OutputStream getOutputStream() {
                        return bytes;
                    }
                };
                var connection = new org.apache.hc.core5.http.impl.io.DefaultBHttpClientConnection(
                        org.apache.hc.core5.http.config.Http1Config.DEFAULT)) {
            connection.bind(socket);
            var quota = new MetaQuota(Clock.systemUTC(), 1);
            var revoked = new LiveImageExchange("page-only", "threads-only", () -> {
                throw new IllegalStateException();
            });
            assertThrows(
                    IllegalStateException.class,
                    () -> revoked.send(revoked.prepare(request), connection, "peer", quota));
            assertEquals(0, bytes.size());
            var response = wire.send(wire.prepare(request), connection, "peer", quota);
            assertArrayEquals("{}".getBytes(), response.body());
            assertThrows(ApiErrorMapper.Failure.class, quota::check);
            String sent = bytes.toString(java.nio.charset.StandardCharsets.US_ASCII);
            assertTrue(sent.startsWith("POST /v1.0/me/threads_publish HTTP/1.1"));
            assertTrue(sent.contains("Content-Length: 14"));
            assertTrue(sent.endsWith("\r\n\r\ncreation_id=42"));
            assertFalse(sent.contains("page-only"));
            assertEquals(sent.indexOf("POST "), sent.lastIndexOf("POST "));
        }
    }

    @Test
    void emptyImage429StartsCooldownEvenWhenBodyIsRejected() {
        var quota = new MetaQuota(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), 0);
        var response = new BasicClassicHttpResponse(429);
        response.setHeader("Retry-After", "90");
        assertThrows(ImageDiagnostic.Stop.class, () -> LiveImageExchange.readWithQuota(response, "peer", quota));
        assertEquals(
                90,
                assertThrows(ApiErrorMapper.Failure.class, quota::check).problem.retryAfterSeconds());
    }

    @Test
    void graphFeedbackAppliesOnlyToTheAffectedPage() throws Exception {
        var quotas = new MetaQuotas(Clock.fixed(Instant.EPOCH, ZoneOffset.UTC));
        var error = new BasicClassicHttpResponse(400);
        error.setHeader("Content-Type", "application/json");
        error.setHeader("Retry-After", "75");
        error.setEntity(new ByteArrayEntity("{\"error\":{\"code\":613}}".getBytes(), ContentType.APPLICATION_JSON));
        var reply = LiveImageExchange.readWithQuota(error, "peer", quotas.page());
        var fixture = new ImageExchange() {
            @Override
            public List<String> resolve(String host) {
                throw new AssertionError();
            }

            @Override
            public Response exchange(Request request) {
                assertEquals(Key.PAGE, request.key());
                return reply;
            }
        };
        var api = new ImageApi(fixture, "42", "123", () -> {});
        assertThrows(ImageDiagnostic.Stop.class, api::page);
        assertEquals(
                75,
                assertThrows(ApiErrorMapper.Failure.class, quotas.page()::check)
                        .problem
                        .retryAfterSeconds());
        quotas.threads().check();
    }

    @Test
    void preservesGraphStatusWithoutForwardingErrorContent() throws Exception {
        var response = new BasicClassicHttpResponse(401);
        response.setHeader("Content-Type", "application/json; charset=utf-8");
        response.setEntity(new ByteArrayEntity("{}".getBytes(), ContentType.APPLICATION_JSON));
        assertEquals(401, LiveImageExchange.read(response, "peer", false).status());
        response.setHeader("Content-Type", "text/html");
        var stop = assertThrows(ImageDiagnostic.Stop.class, () -> LiveImageExchange.read(response, "peer", false));
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.HTTP_ERROR, 401, null), stop.diagnostic);
    }

    @Test
    void limitsBodiesAndRejectsRedirectsAndEncodedResponses() throws Exception {
        var response = new BasicClassicHttpResponse(200);
        response.setHeader("Content-Type", "application/json; charset=UTF-8");
        response.setEntity(new ByteArrayEntity(new byte[64], ContentType.APPLICATION_JSON));
        assertEquals(
                "application/json",
                LiveImageExchange.read(response, "peer", false).type());
        assertThrows(IllegalStateException.class, () -> LiveImageExchange.read(response, "peer", true));
        response.setCode(307);
        assertThrows(IllegalStateException.class, () -> LiveImageExchange.read(response, "peer", false));
        response.setCode(200);
        response.setHeader("Content-Encoding", "gzip");
        assertThrows(IllegalStateException.class, () -> LiveImageExchange.read(response, "peer", false));
        response.removeHeaders("Content-Encoding");
        response.setEntity(new ByteArrayEntity(new byte[65537], ContentType.APPLICATION_JSON));
        assertThrows(IllegalStateException.class, () -> LiveImageExchange.read(response, "peer", false));
    }

    @Test
    void tlsFailureReadingBodyKeepsOnlyStatusAndPhase() {
        var response = new BasicClassicHttpResponse(200);
        response.setHeader("Content-Type", "application/json");
        response.setEntity(new org.apache.hc.core5.http.io.entity.InputStreamEntity(
                new java.io.InputStream() {
                    @Override
                    public int read() throws java.io.IOException {
                        throw new javax.net.ssl.SSLException("private details");
                    }
                },
                ContentType.APPLICATION_JSON));
        var stop = assertThrows(ImageDiagnostic.Stop.class, () -> LiveImageExchange.read(response, "peer", false));
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.TLS_RESPONSE_FAILED, 200, null), stop.diagnostic);
        assertFalse(stop.toString().contains("private details"));
    }

    @Test
    void sharedBudgetBoundsTransportBeforeDnsAndNeverExceedsOverallLimit() {
        var clock = new java.util.concurrent.atomic.AtomicLong();
        var budget = new ImageBudget(clock::get);
        var transport = new LiveImageExchange("", "", () -> {}, budget);
        clock.set(java.time.Duration.ofSeconds(30).toNanos());
        assertEquals(
                ImageDiagnostic.Reason.BUDGET_TIMEOUT,
                assertThrows(ImageDiagnostic.Stop.class, () -> transport.resolve("unused.invalid"))
                        .diagnostic
                        .reason());
        clock.set(java.time.Duration.ofSeconds(79).toNanos());
        budget.enter(ImagePublication.Stage.RECHECK, clock.get());
        assertEquals(1_000_000_000L, budget.remaining());
        clock.addAndGet(1_000_000_000L);
        assertThrows(ImageDiagnostic.Stop.class, budget::remaining);
    }

    @Test
    void bodyTimeoutPreservesStatus() {
        var response = new BasicClassicHttpResponse(200);
        response.setHeader("Content-Type", "application/json");
        response.setEntity(new org.apache.hc.core5.http.io.entity.InputStreamEntity(
                new java.io.InputStream() {
                    @Override
                    public int read() throws java.io.IOException {
                        throw new java.net.SocketTimeoutException("private details");
                    }
                },
                ContentType.APPLICATION_JSON));
        var stop = assertThrows(ImageDiagnostic.Stop.class, () -> LiveImageExchange.read(response, "peer", false));
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.RESPONSE_TIMEOUT, 200, null), stop.diagnostic);
    }
}
