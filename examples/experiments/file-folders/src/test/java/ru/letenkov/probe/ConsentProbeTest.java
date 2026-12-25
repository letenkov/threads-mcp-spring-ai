package ru.letenkov.probe;

import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import io.modelcontextprotocol.spec.McpSchema.ElicitResult;
import org.junit.jupiter.api.Test;

import static io.modelcontextprotocol.spec.McpSchema.ElicitResult.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class ConsentProbeTest {
    private final ConsentProbe probe = new ConsentProbe();
    private final AtomicInteger reads = new AtomicInteger();
    private final Map<String, Object> input = Map.of("path", Folders.HOME.resolve("Test A").resolve("demo.png").toString());
    private final ElicitResult yes = new ElicitResult(ACCEPT, Map.of("confirm", true));

    private void run(Supplier<ElicitResult> response, long elapsed) {
        var ticks = new AtomicInteger();
        probe.check(input, java.util.Set.of(Folders.HOME.resolve("Test A")), p -> response, () -> ticks.getAndIncrement() * elapsed,
                p -> { reads.incrementAndGet(); return ConsentProbe.error("TEST"); });
    }

    @Test void noAccessBeforeConsent() {
        run(null, 0);
        run(() -> null, 0);
        run(() -> { throw new IllegalStateException(); }, 0);
        run(() -> new ElicitResult(DECLINE, null), 0);
        run(() -> new ElicitResult(CANCEL, null), 0);
        for (Object value : new Object[] {false, "true", 1}) {
            run(() -> new ElicitResult(ACCEPT, Map.of("confirm", value)), 0);
        }
        run(() -> new ElicitResult(ACCEPT, Map.of("confirm", true, "other", true)), 0);
        run(() -> yes, ConsentProbe.TIMEOUT);
        assertEquals(0, reads.get());
    }

    @Test void oneReadPerFreshConfirmation() {
        run(() -> {
            run(() -> fail("overlapping prompt"), 0);
            assertEquals(0, reads.get());
            return yes;
        }, ConsentProbe.TIMEOUT - 1);
        run(() -> new ElicitResult(CANCEL, null), 0);
        assertEquals(1, reads.get());
        run(() -> yes, 0);
        assertEquals(2, reads.get());
    }
}
