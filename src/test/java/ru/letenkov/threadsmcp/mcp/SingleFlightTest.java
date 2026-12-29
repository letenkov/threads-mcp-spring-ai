package ru.letenkov.threadsmcp.mcp;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.mock.env.MockEnvironment;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.VerifiedReadFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

@Timeout(8)
class SingleFlightTest {
    private final ReadKeys keys = new ReadKeys(true);
    private final ReadKeys.Key key = post(keys, "123");
    private final VerifiedReadFixture credentials = new VerifiedReadFixture();
    private final SingleFlight flights = new SingleFlight(new SingleFlightSettings(true, 2, 1));
    private final JsonNode post = JsonMapper.shared().createObjectNode().put("id", "123");

    private static ReadKeys.Key post(ReadKeys keys, String id) {
        return keys.forSession(null, new CallToolRequest("threads_get_thread", Map.of("threadId", id)));
    }

    private SingleFlight.Lease join(Supplier<JsonNode> operation) {
        return flights.join(key, credentials.context(), operation);
    }

    @Test
    void defaultsAreOptInAndLimitsMustBePositive() {
        assertEquals(
                new SingleFlightSettings(false, 32, 8),
                Binder.get(new MockEnvironment())
                        .bindOrCreate("threads.resilience.single-flight", SingleFlightSettings.class));
        assertThrows(IllegalArgumentException.class, () -> new SingleFlightSettings(true, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> new SingleFlightSettings(true, 1, 0));
    }

    @Test
    void boundsKeysAndWaitersAndNeverCachesResults() {
        var leader = join(() -> post);
        var follower = join(() -> fail("duplicate GET"));
        assertFalse(follower.leader());
        assertEquals(
                Code.CONCURRENCY_LIMIT_EXCEEDED,
                assertThrows(Failure.class, () -> join(() -> post)).problem.code());
        var other = flights.join(post(keys, "456"), credentials.context(), () -> post);
        assertTrue(other.leader());
        assertThrows(Failure.class, () -> flights.join(post(keys, "789"), credentials.context(), () -> post));
        assertNotSame(leader.await(), follower.await());
        other.await();
        var fresh = join(() -> post);
        assertTrue(fresh.leader());
        assertEquals(post, fresh.await());
    }

    @Test
    void differentOwnersAndRotatedCredentialsCannotJoinOrReceiveOldResults() {
        var leader = join(() -> post);
        var other = flights.join(post(new ReadKeys(true), "123"), credentials.context(), () -> post);
        assertTrue(other.leader());
        other.await();
        var follower = join(() -> fail("duplicate GET"));
        assertEquals(post, leader.await());
        credentials.rotate(Set.of("different"));
        assertEquals(
                Code.NOT_AUTHORIZED,
                assertThrows(Failure.class, follower::await).problem.code());
        var old = join(() -> post);
        credentials.rotate(Set.of("different"));
        var fresh = join(() -> post);
        assertTrue(fresh.leader());
        assertEquals(
                Code.NOT_AUTHORIZED,
                assertThrows(Failure.class, old::await).problem.code());
        fresh.await();
    }

    @Test
    void failedOrExpiredResultsAreDiscarded() {
        var leader = join(() -> {
            throw new Failure(Code.NOT_FOUND);
        });
        var follower = join(() -> fail("duplicate GET"));
        assertEquals(
                Code.NOT_FOUND,
                assertThrows(Failure.class, leader::await).problem.code());
        assertEquals(
                Code.NOT_FOUND,
                assertThrows(Failure.class, follower::await).problem.code());
        var fresh = join(() -> post);
        var late = join(() -> fail("duplicate GET"));
        fresh.await();
        credentials.advance();
        assertEquals(
                Code.UPSTREAM_TIMEOUT,
                assertThrows(Failure.class, late::await).problem.code());
    }

    @Test
    void leaderCancellationDoesNotCancelAnotherParticipant() throws Exception {
        var started = new CountDownLatch(1);
        var release = new CompletableFuture<JsonNode>();
        var cancelled = new AtomicBoolean();
        var leader = join(() -> {
            started.countDown();
            var value = release.join();
            cancelled.set(Thread.currentThread().isInterrupted());
            return value;
        });
        var follower = join(() -> fail("duplicate GET"));
        var result = new CompletableFuture<Code>();
        var caller = Thread.startVirtualThread(() -> result.complete(
                assertThrows(Failure.class, leader::await).problem.code()));
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            caller.interrupt();
            assertEquals(Code.UPSTREAM_TIMEOUT, result.get(2, TimeUnit.SECONDS));
        } finally {
            release.complete(post);
        }
        assertEquals(post, follower.await());
        assertFalse(cancelled.get());
    }

    @Test
    void lastCancellationInterruptsWorkerAndLateCompletionDoesNotRemoveReplacement() throws Exception {
        var started = new CountDownLatch(1);
        var stopped = new CountDownLatch(1);
        var release = new CompletableFuture<JsonNode>();
        var worker = new CompletableFuture<Thread>();
        var leader = join(() -> {
            worker.complete(Thread.currentThread());
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException expected) {
                stopped.countDown();
            }
            return release.join();
        });
        var result = new CompletableFuture<Code>();
        var caller = Thread.startVirtualThread(() -> result.complete(
                assertThrows(Failure.class, leader::await).problem.code()));
        SingleFlight.Lease fresh;
        try {
            assertTrue(started.await(2, TimeUnit.SECONDS));
            caller.interrupt();
            assertEquals(Code.UPSTREAM_TIMEOUT, result.get(2, TimeUnit.SECONDS));
            assertTrue(stopped.await(2, TimeUnit.SECONDS));
            fresh = join(() -> post);
            assertTrue(fresh.leader());
        } finally {
            release.complete(post);
        }
        worker.get().join();
        var follower = join(() -> fail("removed replacement"));
        assertFalse(follower.leader());
        fresh.await();
        follower.await();
    }
}
