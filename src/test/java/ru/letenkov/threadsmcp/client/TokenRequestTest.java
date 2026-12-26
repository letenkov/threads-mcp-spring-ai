package ru.letenkov.threadsmcp.client;

import java.net.http.HttpTimeoutException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.client.ResponseActions;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.headerDoesNotExist;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withException;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.TokenIssue;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.LONG;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.SHORT;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.UNKNOWN;

@ExtendWith(OutputCaptureExtension.class)
class TokenRequestTest {
    private static final Instant NOW = Instant.parse("2026-01-03T00:00:00Z");
    private static final String SECRET = "private+app&key";
    private static final String SOURCE = "fixture+/=&?";
    private static final String GRAPH = "https://graph.threads.net/";
    private static final String EXCHANGE = GRAPH + "access_token?grant_type=th_exchange_token"
            + "&client_secret=private%2Bapp%26key&access_token=fixture%2B%2F%3D%26%3F";
    private static final String REFRESH =
            GRAPH + "refresh_access_token?grant_type=th_refresh_token" + "&access_token=fixture%2B%2F%3D%26%3F";
    private static final String RESPONSE =
            """
            {"access_token":"synthetic-next","token_type":"bearer","expires_in":5183944}
            """;
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer mock =
            MockRestServiceServer.bindTo(builder).build();
    private final ThreadsApiClient api = new ThreadsApiClient(
            new ThreadsProperties("manual", "42", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30)),
            builder.build(),
            Clock.fixed(NOW, ZoneOffset.UTC));
    private final TokenState initial = new TokenState(SOURCE, SHORT, null, null, null, null);
    private final TokenState current = new TokenState(
            SOURCE, LONG, NOW.minus(Duration.ofDays(1)), NOW.plusSeconds(10), null, Set.of("threads_basic"));

    private ResponseActions expectGet(String uri) {
        return mock.expect(requestTo(uri))
                .andExpect(method(HttpMethod.GET))
                .andExpect(headerDoesNotExist("Authorization"));
    }

    private void checkRedaction(String output) {
        for (String marker : new String[] {SECRET, SOURCE, "private%2Bapp", "fixture%2B", "synthetic-next"}) {
            assertFalse(output.contains(marker));
        }
    }

    private ResponseActions expectDebug() {
        return mock.expect(requestTo(GRAPH + "debug_token?input_token=fixture%2B%2F%3D%26%3F"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("Authorization", "Bearer " + SOURCE));
    }

    @Test
    void desktopChecksOnlyTheExpectedOwnerAndReplacesGrants(CapturedOutput output) {
        expectDebug()
                .andRespond(withSuccess(
                        """
                {"data":{"is_valid":true,"user_id":42,"expires_at":1900000000,
                "scopes":["threads_content_publish","threads_read_replies"]}}
                """,
                        MediaType.APPLICATION_JSON));
        assertThrows(Failure.class, () -> api.inspectDesktopScopes(current, "43"));
        var result = api.inspectDesktopScopes(current, "42");
        assertEquals(Set.of("threads_content_publish", "threads_read_replies"), result.scopes());
        assertEquals(current.expiresAt(), result.expiresAt());
        assertEquals(current.accessToken(), result.accessToken());
        checkRedaction(output.getAll() + result);
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "false,42,1900000000",
                "true,43,1900000000",
                "true,42,1",
                "true,42,null",
                "true,42,1.9",
                "true,42,999999999999999999999",
                "true,null,1900000000"
            })
    void invalidMetadataClearsGrants(String values) {
        var fields = values.split(",");
        expectDebug()
                .andRespond(withSuccess(
                        """
                {"data":{"is_valid":%s,"user_id":%s,"expires_at":%s,"scopes":["threads_content_publish"]}}
                """
                                .formatted((Object[]) fields),
                        MediaType.APPLICATION_JSON));
        assertNull(api.inspectDesktopScopes(current, "42").scopes());
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"null", "{}", "true", "[1]", "[null]", "[\"threads_basic\",\"bad scope\"]"})
    void malformedGrantsAreUnknown(String scopes) {
        expectDebug()
                .andRespond(withSuccess(
                        """
                {"data":{"is_valid":true,"user_id":42,"expires_at":1900000000,"scopes":%s}}
                """
                                .formatted(scopes),
                        MediaType.APPLICATION_JSON));
        assertNull(api.inspectDesktopScopes(current, "42").scopes());
        mock.verify();
    }

    @Test
    void conflictingValidityCannotGrantAccess() {
        expectDebug()
                .andRespond(withSuccess(
                        """
                {"data":{"is_valid":false,"is_valid":true,"user_id":42,"expires_at":1900000000,
                 "scopes":["threads_basic","threads_content_publish"]}}
                """,
                        MediaType.APPLICATION_JSON));
        assertNull(api.inspectDesktopScopes(current, "42").scopes());
        mock.verify();
    }

    @Test
    void diagnosticsFailClosedWithoutCredentialsInOutput(CapturedOutput output) {
        expectDebug().andRespond(withException(new HttpTimeoutException(SOURCE)));
        expectDebug().andRespond(withStatus(HttpStatus.FOUND).header("Location", "https://example.invalid"));
        expectDebug().andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body(SOURCE));
        for (int i = 0; i < 3; i++) {
            assertNull(api.inspectDesktopScopes(current, "42").scopes());
        }
        checkRedaction(output.getAll());
        mock.verify();
    }

    @Test
    void exchangeAndRefreshAtMinimumAge(CapturedOutput output) {
        expectGet(EXCHANGE).andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
        expectGet(REFRESH).andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
        var exchanged = api.exchangeShortLivedToken(initial, SECRET);
        assertEquals(LONG, exchanged.kind());
        assertEquals(NOW, exchanged.issuedAt());
        assertNull(exchanged.lastRefreshedAt());
        assertNull(exchanged.scopes());
        assertEquals(NOW.plusSeconds(5183944), exchanged.expiresAt());
        var refreshed = api.refreshLongLivedToken(current);
        assertEquals("synthetic-next", refreshed.accessToken());
        assertEquals(NOW, refreshed.lastRefreshedAt());
        assertEquals(current.scopes(), refreshed.scopes());
        assertEquals(SOURCE, current.accessToken());
        assertThrows(Failure.class, () -> api.refreshLongLivedToken(refreshed));
        checkRedaction(output.getAll() + refreshed + exchanged);
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 10})
    void networkTimeCountsAgainstLifetime(int delaySeconds) {
        var time = new AtomicReference<>(NOW);
        Clock clock = new Clock() {
            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                return Clock.fixed(time.get(), zone);
            }

            @Override
            public Instant instant() {
                return time.get();
            }
        };
        var client = new ThreadsApiClient(
                new ThreadsProperties("", "", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30)),
                builder.build(),
                clock);
        expectGet(EXCHANGE).andRespond(request -> {
            time.set(NOW.plusSeconds(delaySeconds));
            return withSuccess(RESPONSE.replace("5183944", "10"), MediaType.APPLICATION_JSON)
                    .createResponse(request);
        });
        if (delaySeconds == 10) {
            assertThrows(Failure.class, () -> client.exchangeShortLivedToken(initial, SECRET));
        } else {
            var result = client.exchangeShortLivedToken(initial, SECRET);
            assertEquals(time.get(), result.issuedAt());
            assertEquals(NOW.plusSeconds(10), result.expiresAt());
        }
        mock.verify();
    }

    @Test
    void disallowedInputsNeverReachMeta() {
        for (var source : new TokenState[] {
            initial,
            new TokenState(SOURCE, UNKNOWN, null, null, null, null),
            new TokenState(SOURCE, LONG, null, NOW.plusSeconds(1), null, null),
            new TokenState(SOURCE, LONG, NOW.minusSeconds(86401), null, null, null),
            new TokenState(SOURCE, LONG, NOW.minusSeconds(86399), NOW.plusSeconds(1), null, null),
            new TokenState(SOURCE, LONG, NOW.minusSeconds(90000), NOW.plusSeconds(1), NOW.minusSeconds(2), null)
        }) {
            assertEquals(
                    TokenIssue.TOKEN_REFRESH_NOT_SUPPORTED,
                    assertThrows(Failure.class, () -> api.refreshLongLivedToken(source)).tokenIssue);
        }
        assertThrows(Failure.class, () -> api.exchangeShortLivedToken(current, SECRET));
        assertThrows(Failure.class, () -> api.exchangeShortLivedToken(initial, ""));
        assertEquals(
                TokenIssue.TOKEN_MISSING,
                assertThrows(Failure.class, () -> api.refreshLongLivedToken(null)).tokenIssue);
        assertEquals(
                TokenIssue.TOKEN_INVALID,
                assertThrows(
                                Failure.class,
                                () -> api.exchangeShortLivedToken(
                                        new TokenState("bad\nvalue", SHORT, null, null, null, null), SECRET))
                        .tokenIssue);
        for (var kind : new TokenState.Kind[] {SHORT, LONG}) {
            var expired = new TokenState(SOURCE, kind, NOW.minusSeconds(90000), NOW, null, null);
            var error = assertThrows(Failure.class, () -> {
                if (kind == LONG) {
                    api.refreshLongLivedToken(expired);
                } else {
                    api.exchangeShortLivedToken(expired, SECRET);
                }
            });
            assertEquals(TokenIssue.TOKEN_EXPIRED, error.tokenIssue);
        }
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "null", "true", "1.5", "\"3600\"", "9223372036854775807", "9223372036854775808"})
    void invalidLifetime(String ttl) {
        expectGet(REFRESH).andRespond(withSuccess(RESPONSE.replace("5183944", ttl), MediaType.APPLICATION_JSON));
        var error = assertThrows(Failure.class, () -> api.refreshLongLivedToken(current));
        assertEquals(Code.UPSTREAM_ERROR, error.problem.code());
        assertEquals(TokenIssue.TOKEN_REFRESH_FAILED, error.tokenIssue);
        mock.verify();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "[]",
                "not-json",
                "{\"access_token\":\"synthetic-next\",\"expires_in\":1}",
                "{\"access_token\":\"synthetic-next\",\"token_type\":\"other\",\"expires_in\":1}",
                "{\"access_token\":\"bad value\",\"token_type\":\"bearer\",\"expires_in\":1}",
                "{\"access_token\":\"private+app&key\",\"token_type\":\"bearer\",\"expires_in\":1}"
            })
    void invalidResponse(String body) {
        expectGet(EXCHANGE).andRespond(withSuccess(body, MediaType.APPLICATION_JSON));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> api.exchangeShortLivedToken(initial, SECRET))
                        .problem
                        .code());
        mock.verify();
    }

    @ParameterizedTest
    @CsvSource({
        "400,190,NOT_AUTHORIZED,TOKEN_REAUTHORIZATION_REQUIRED",
        "403,10,PERMISSION_DENIED,INSUFFICIENT_PERMISSIONS",
        "429,4,RATE_LIMITED,RATE_LIMIT_EXCEEDED",
        "503,1,UPSTREAM_ERROR,TOKEN_REFRESH_FAILED"
    })
    void safeFailure(int status, int graph, Code code, TokenIssue reason, CapturedOutput output) {
        expectGet(EXCHANGE)
                .andRespond(withStatus(HttpStatus.valueOf(status))
                        .header("Retry-After", "42")
                        .body("{\"error\":{\"code\":" + graph + ",\"message\":\"" + SECRET + SOURCE + "\"}}"));
        var error = assertThrows(Failure.class, () -> api.exchangeShortLivedToken(initial, SECRET));
        assertEquals(code, error.problem.code());
        assertEquals(reason, error.tokenIssue);
        assertEquals(code == Code.RATE_LIMITED ? 42 : null, error.problem.retryAfterSeconds());
        assertNull(error.getCause());
        var json = JsonMapper.shared().writeValueAsString(error.problem);
        assertFalse(json.contains(reason.name()));
        checkRedaction(output.getAll() + json + error);
        mock.verify();
    }

    @Test
    void redirectIsNotFollowed() {
        expectGet(REFRESH).andRespond(withStatus(HttpStatus.FOUND).header("Location", "https://example.org"));
        assertEquals(
                Code.UPSTREAM_ERROR,
                assertThrows(Failure.class, () -> api.refreshLongLivedToken(current))
                        .problem
                        .code());
        mock.verify();
    }

    @Test
    void timeoutDoesNotExposeUriOrRetry(CapturedOutput output) {
        expectGet(EXCHANGE).andRespond(withException(new HttpTimeoutException(EXCHANGE)));
        var error = assertThrows(Failure.class, () -> api.exchangeShortLivedToken(initial, SECRET));
        assertEquals(Code.UPSTREAM_TIMEOUT, error.problem.code());
        assertNull(error.getCause());
        checkRedaction(output.getAll() + error + error.problem);
        mock.verify();
    }
}
