package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

class RetryAfterTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-28T12:00:00.750Z"), ZoneOffset.UTC);
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer mock =
            MockRestServiceServer.bindTo(builder).build();
    private final ThreadsApiClient api = new ThreadsApiClient(
            new ThreadsProperties("fixture-token", "", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(5)),
            builder.build(),
            CLOCK);

    @AfterEach
    void verifyRequests() {
        mock.verify();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(
            strings = {
                " ",
                "0",
                "-1",
                "+7",
                "1.5",
                "2147483648",
                "999999999999999999999",
                "Mon, 28 Dec 2026 12:00:00 GMT",
                "Sun, 27 Dec 2026 12:00:00 GMT",
                "Fri, 31 Dec 9999 23:59:59 GMT",
                "invalid-fixture-header"
            })
    void unusableDelayFallsBackWithoutEchoingTheHeader(String value) {
        var response = withRawStatus(429);
        if (value != null) {
            response.header("Retry-After", value);
        }
        mock.expect(anything()).andRespond(response);
        var problem = assertThrows(Failure.class, api::profile).problem;
        assertEquals(new ApiErrorMapper.Problem(RATE_LIMITED, "Threads quota reached.", true, 60, null), problem);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                " 00090 ",
                "Mon, 28 Dec 2026 12:01:30 GMT",
                "Monday, 28-Dec-26 12:01:30 GMT",
                "Mon Dec 28 12:01:30 2026"
            })
    void empty429UsesServerDelayAndRoundsUp(String value) {
        mock.expect(anything()).andRespond(withRawStatus(429).header("Retry-After", value));
        var problem = assertThrows(Failure.class, api::profile).problem;
        assertEquals(RATE_LIMITED, problem.code());
        assertEquals(90, problem.retryAfterSeconds());
        assertTrue(problem.retryable());
    }

    @Test
    void validDelayCanUseTheFullIntegerRange() {
        assertEquals(604800, RetryAfter.seconds("Mon Jan  4 12:00:00 2027", CLOCK));
        assertEquals(Integer.MAX_VALUE, RetryAfter.seconds("2147483647", CLOCK));
        assertEquals(1, RetryAfter.seconds("Mon, 28 Dec 2026 12:00:01 GMT", CLOCK));
    }

    @ParameterizedTest
    @ValueSource(ints = {4, 17, 32, 613, 80001})
    void graphQuotaUsesDateEvenOnHttp400(int code) {
        mock.expect(anything())
                .andRespond(withRawStatus(400)
                        .header("Retry-After", "Mon, 28 Dec 2026 12:05:00 GMT")
                        .body("{\"error\":{\"code\":" + code + ",\"message\":\"private-fixture\"}}"));
        var failure = assertThrows(Failure.class, api::profile);
        assertEquals(RATE_LIMITED, failure.problem.code());
        assertEquals(300, failure.problem.retryAfterSeconds());
        assertFalse(failure.problem.toString().contains("private-fixture"));
        var write = failure.forWrite("123").problem;
        assertFalse(write.retryable());
        assertEquals("123", write.containerId());
        assertEquals(300, write.retryAfterSeconds());
    }
}
