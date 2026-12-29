package ru.letenkov.threadsmcp.client;

import java.time.Clock;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CircuitFailureTest {
    @Test
    void excludesGraphErrorsEvenWithoutNumericCodeAndSeparatesTimeoutSources() {
        var clock = Clock.systemUTC();
        var graph = JsonMapper.shared().readTree("{\"error\":{}}");
        for (int status : new int[] {500, 502, 503, 504}) {
            assertTrue(ApiErrorMapper.map(status, null, "15", clock).circuitFailure);
            assertFalse(ApiErrorMapper.map(status, graph, null, clock).circuitFailure);
        }
        for (int status : new int[] {400, 403, 404, 408, 429, 501}) {
            assertFalse(ApiErrorMapper.map(status, null, null, clock).circuitFailure);
        }
        assertTrue(Failure.transportTimeout().circuitFailure);
        assertFalse(new Failure(Code.UPSTREAM_TIMEOUT).circuitFailure);
    }
}
