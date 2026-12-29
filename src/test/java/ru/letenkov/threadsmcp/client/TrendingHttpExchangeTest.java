package ru.letenkov.threadsmcp.client;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.token.AppAccessToken;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TrendingHttpExchangeTest {
    private static final String MARKER = "TH|fixture|synthetic-secret";
    private final AppAccessToken token = mock(AppAccessToken.class);
    private final SSLSocket socket = mock(SSLSocket.class);
    private final SSLParameters parameters = new SSLParameters();
    private final ByteArrayOutputStream sent = new ByteArrayOutputStream();
    private final AtomicInteger connections = new AtomicInteger();
    private final TrendingHttpExchange exchange = new TrendingHttpExchange((host, deadline) -> {
        assertEquals("graph.threads.com", host);
        connections.incrementAndGet();
        return socket;
    });
    private final TrendingTopicsClient client =
            new TrendingTopicsClient(new MetaQuotas(Clock.systemUTC()), token, exchange);

    @BeforeEach
    void prepare() throws IOException {
        when(token.authorizationHeader()).thenReturn("Bearer " + MARKER);
        when(socket.getSSLParameters()).thenReturn(parameters);
        when(socket.getOutputStream()).thenReturn(sent);
    }

    private static ReadDeadline budget() {
        return new ReadDeadline(Duration.ofSeconds(5), System::nanoTime);
    }

    private void reply(String wire) throws IOException {
        when(socket.getInputStream()).thenReturn(new ByteArrayInputStream(wire.getBytes(UTF_8)));
    }

    private Failure failure(Code code) {
        Failure failure = assertThrows(Failure.class, () -> client.list("US", budget(), ignored -> {}));
        assertEquals(code, failure.problem.code());
        assertNull(failure.getCause());
        assertFalse(failure.problem.toString().contains(MARKER));
        return failure;
    }

    @ParameterizedTest
    @ValueSource(strings = {"BR", "JP", "TW", "US", "VN"})
    void sendsOnlyCountryAndOneHeaderAfterTls(String country) throws IOException {
        String body = "{\"trends\":[{\"trend_id\":\"1\",\"title\":\"合成\",\"description\":\"test\"}]}";
        reply("HTTP/1.1 200 OK\r\nContent-Length: " + body.getBytes(UTF_8).length + "\r\n\r\n" + body);
        var topics = client.list(country, budget(), ignored -> {});
        assertEquals("合成", topics.getFirst().title());
        var order = inOrder(socket, token);
        order.verify(socket).setSSLParameters(parameters);
        order.verify(socket).startHandshake();
        order.verify(token).authorizationHeader();
        assertEquals("HTTPS", parameters.getEndpointIdentificationAlgorithm());
        String wire = sent.toString(UTF_8);
        assertTrue(wire.startsWith("GET /v1.0/trending_topics?country_code=" + country + " HTTP/1.1\r\n"));
        assertTrue(wire.contains("\r\nHost: graph.threads.com\r\n"));
        assertTrue(wire.contains("\r\nAuthorization: Bearer " + MARKER + "\r\n"));
        assertEquals(wire.indexOf(MARKER), wire.lastIndexOf(MARKER));
        assertTrue(wire.endsWith("\r\n\r\n"));
        assertEquals(1, connections.get());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://graph.threads.com/v1.0/trending_topics?country_code=US",
                "https://graph.threads.com.example/v1.0/trending_topics?country_code=US",
                "https://graph.threads.com/v1.0/trending_topics?country_code=US&access_token=extra",
                "https://graph.threads.com/v1.0/trending_topics?country_code=RU",
                "https://graph.threads.com/v1.0/me?country_code=US"
            })
    void rejectsAnyOtherTargetBeforeConnection(String url) {
        assertThrows(IOException.class, () -> exchange.get(URI.create(url), token, budget()));
        assertEquals(0, connections.get());
        verifyNoInteractions(token);
    }

    @Test
    void handshakeTimeoutDoesNotExposeCredentials() throws IOException {
        doThrow(new SocketTimeoutException(MARKER)).when(socket).startHandshake();
        failure(Code.UPSTREAM_TIMEOUT);
        verifyNoInteractions(token);
        assertEquals(0, sent.size());
        assertEquals(1, connections.get());
    }

    @Test
    void noLateSendAfterHandshake() throws IOException {
        var clock = new AtomicLong();
        var deadline = new ReadDeadline(Duration.ofSeconds(1), clock::get);
        doAnswer(call -> {
                    clock.set(2_000_000_000L);
                    return null;
                })
                .when(socket)
                .startHandshake();
        assertThrows(
                Failure.class, () -> exchange.get(URI.create(TrendingTopicsClient.ENDPOINT + "US"), token, deadline));
        verifyNoInteractions(token);
        assertEquals(0, sent.size());
    }

    @ParameterizedTest
    @CsvSource({"302,UPSTREAM_ERROR", "403,PERMISSION_DENIED", "429,RATE_LIMITED", "503,UPSTREAM_ERROR"})
    void noReplayAndNoDiagnostics(int status, Code expected) throws IOException {
        reply("HTTP/1.1 " + status + " Error\r\nRetry-After: 30\r\nLocation: https://example.invalid/" + MARKER
                + "\r\nConnection: close\r\n\r\n{\"error\":{\"message\":\"" + MARKER + "\"}}");
        var error = failure(expected);
        if (status == 429 || status == 403) {
            failure(expected);
        }
        if (status == 429) {
            assertEquals(30, error.problem.retryAfterSeconds());
        }
        assertEquals(1, connections.get());
    }

    @Test
    void graphQuotaInForbiddenResponseTriggersCooldown() throws IOException {
        reply("HTTP/1.1 403 Forbidden\r\nRetry-After: 30\r\nConnection: close\r\n\r\n{\"error\":{\"code\":613}}");
        assertEquals(30, failure(Code.RATE_LIMITED).problem.retryAfterSeconds());
        failure(Code.RATE_LIMITED);
        assertEquals(1, connections.get());
    }

    @Test
    void truncatedRejectionStillBlocksApp() throws IOException {
        reply("HTTP/1.1 403 Forbidden\r\nContent-Length: 100\r\n\r\n{");
        failure(Code.PERMISSION_DENIED);
        failure(Code.PERMISSION_DENIED);
        assertEquals(1, connections.get());
    }

    @Test
    void rejectsOversizedBodyEvenWithoutLength() throws IOException {
        reply("HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n{\"trends\":[]}" + " ".repeat(2 * 1024 * 1024));
        failure(Code.UPSTREAM_ERROR);
        assertEquals(1, connections.get());
    }
}
