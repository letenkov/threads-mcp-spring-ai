package ru.letenkov.threadsmcp.mcp;

import java.time.Duration;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.http.MediaType;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withRawStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.mcp.ReadCircuit.Outcome.EXCLUDED;
import static ru.letenkov.threadsmcp.mcp.ReadCircuit.Outcome.FAILURE;
import static ru.letenkov.threadsmcp.mcp.ReadCircuit.Outcome.SUCCESS;

@Timeout(10)
class ReadCircuitTest {
    private static final Duration PAUSE = Duration.ofSeconds(30);
    private final AtomicLong now = new AtomicLong();
    private final ReadCircuit circuit = new ReadCircuit(new ReadCircuitSettings(20, 10, 50, PAUSE), now::get);

    private void open() {
        for (int i = 0; i < 9; i++) {
            circuit.admit().complete(i < 5 ? FAILURE : SUCCESS);
        }
        circuit.admit().complete(SUCCESS);
        var failure = assertThrows(Failure.class, circuit::admit);
        assertEquals(Code.CIRCUIT_OPEN, failure.problem.code());
        assertEquals(30, failure.problem.retryAfterSeconds());
    }

    @Test
    void exactThresholdLateResultsAndProbeRecovery() {
        var late = circuit.admit();
        open();
        late.complete(SUCCESS);
        assertThrows(Failure.class, late::check);
        now.set(PAUSE.toNanos() - 1);
        assertEquals(1, assertThrows(Failure.class, circuit::admit).problem.retryAfterSeconds());
        now.incrementAndGet();
        var probe = circuit.admit();
        assertNull(assertThrows(Failure.class, circuit::admit).problem.retryAfterSeconds());
        probe.complete(FAILURE);
        probe.complete(SUCCESS);
        assertEquals(30, assertThrows(Failure.class, circuit::admit).problem.retryAfterSeconds());
        now.addAndGet(PAUSE.toNanos());
        circuit.admit().complete(EXCLUDED);
        circuit.admit().complete(SUCCESS);
        late.complete(FAILURE);
        circuit.admit().complete(FAILURE);
        circuit.admit().check();
    }

    @Test
    void rollingWindowEvictsFailuresAndSuccessesWithoutRounding() {
        var rolling = new ReadCircuit(new ReadCircuitSettings(3, 3, 67, PAUSE), now::get);
        var first = rolling.admit();
        first.complete(FAILURE);
        first.complete(FAILURE);
        for (var outcome : new ReadCircuit.Outcome[] {SUCCESS, FAILURE, SUCCESS, FAILURE, FAILURE, FAILURE}) {
            rolling.admit().complete(outcome);
        }
        assertThrows(Failure.class, rolling::admit);
    }

    @Test
    void onlyOneConcurrentProbe() throws Exception {
        open();
        now.set(PAUSE.toNanos());
        var start = new CountDownLatch(1);
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            var results = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 20; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        circuit.admit().check();
                        return 1;
                    } catch (Failure busy) {
                        assertEquals(Code.CIRCUIT_OPEN, busy.problem.code());
                        assertNull(busy.problem.retryAfterSeconds());
                        return 0;
                    }
                }));
            }
            start.countDown();
            int admitted = 0;
            for (var result : results) {
                admitted += result.get();
            }
            assertEquals(1, admitted);
        }
    }

    private ReadCircuit.Call call() {
        return circuit.new Call((owner, main) -> {
            owner.run();
            return main.get();
        });
    }

    @Test
    void cancellationAndRateLimitReleaseProbeWithoutRestartingPause() {
        open();
        now.set(PAUSE.toNanos());
        for (Code code : new Code[] {Code.UPSTREAM_TIMEOUT, Code.RATE_LIMITED}) {
            var call = call();
            var failure = assertThrows(
                    Failure.class,
                    () -> call.measure(() -> call.execute(
                            () -> {
                                throw new Failure(code);
                            },
                            () -> null)));
            assertEquals(code, failure.problem.code());
        }
        circuit.admit().check();
    }

    @Test
    void probeDoesNotRetryAndSuccessfulRetryCountsOnce() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var config = new ThreadsProperties("fixture-token", "", "v1.0", PAUSE, PAUSE);
        var client = new ThreadsApiClient(config, builder.build());
        for (int i = 0; i < 9; i++) {
            circuit.admit().complete(i < 4 ? FAILURE : SUCCESS);
        }
        server.expect(anything()).andRespond(withRawStatus(503));
        server.expect(anything())
                .andRespond(withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON));
        var read = call();
        read.measure(() -> client.forRead(read).profile());
        server.verify();
        server.reset();
        circuit.admit().complete(FAILURE);
        circuit.admit().complete(FAILURE);
        assertThrows(Failure.class, circuit::admit);
        now.set(PAUSE.toNanos());
        server.expect(anything()).andRespond(withRawStatus(503));
        var probe = call();
        var failure = assertThrows(
                Failure.class, () -> probe.measure(() -> client.forRead(probe).profile()));
        assertEquals(Code.UPSTREAM_ERROR, failure.problem.code());
        server.verify();
        assertEquals(30, assertThrows(Failure.class, circuit::admit).problem.retryAfterSeconds());
    }

    @Test
    void openingDuringFirstGetPreventsTheRetry() {
        var builder = RestClient.builder();
        var server = MockRestServiceServer.bindTo(builder).build();
        var config = new ThreadsProperties("fixture-token", "", "v1.0", PAUSE, PAUSE);
        var client = new ThreadsApiClient(config, builder.build());
        server.expect(anything()).andRespond(request -> {
            open();
            return withRawStatus(503).createResponse(request);
        });
        var read = call();
        var failure = assertThrows(
                Failure.class, () -> read.measure(() -> client.forRead(read).profile()));
        assertEquals(Code.CIRCUIT_OPEN, failure.problem.code());
        server.verify();
    }

    @Test
    void repeatedCompletionCannotSupplyTheMissingObservation() {
        var permit = circuit.admit();
        for (int i = 0; i < 10; i++) {
            permit.complete(FAILURE);
        }
        circuit.admit().check();
    }

    @Test
    void validatesSettings() {
        assertEquals(
                new ReadCircuitSettings(20, 10, 50, PAUSE),
                Binder.get(new MockEnvironment())
                        .bindOrCreate("threads.resilience.circuit", ReadCircuitSettings.class));
        assertThrows(IllegalArgumentException.class, () -> new ReadCircuitSettings(2, 3, 50, PAUSE));
        assertThrows(IllegalArgumentException.class, () -> new ReadCircuitSettings(2, 0, 50, PAUSE));
        assertThrows(IllegalArgumentException.class, () -> new ReadCircuitSettings(2, 1, 101, PAUSE));
        assertThrows(IllegalArgumentException.class, () -> new ReadCircuitSettings(2, 1, 0, PAUSE));
        assertThrows(IllegalArgumentException.class, () -> new ReadCircuitSettings(2, 1, 50, Duration.ZERO));
    }
}
