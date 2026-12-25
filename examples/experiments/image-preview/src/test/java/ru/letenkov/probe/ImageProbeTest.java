package ru.letenkov.probe;

import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import io.modelcontextprotocol.spec.McpSchema.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ImageProbeTest {
    private final ImageProbe probe = new ImageProbe();
    private final AtomicLong now = new AtomicLong();
    private final Map<String,Object> input = Map.of("path","A/same.png");
    private final ElicitResult read = new ElicitResult(ElicitResult.Action.ACCEPT, Map.of("read", true));
    private final ElicitResult yes = new ElicitResult(ElicitResult.Action.ACCEPT,
            Map.of("upload",true,"publish",true,"delete",true));

    private static String code(CallToolResult result) {
        return ((TextContent)result.content().getFirst()).text();
    }

    private Map<String,Object> draft() {
        var result = probe.run(true, input, "one", form -> read, now::get);
        return Map.of("draftId", ((Map<?,?>)result.structuredContent()).get("draftId"));
    }

    @Test void expiresBeforeAndDuringForm() {
        var first = draft();
        now.addAndGet(ImageProbe.TTL);
        assertEquals("INVALID_DRAFT", code(probe.run(false, first, "one", f -> fail(), now::get)));
        var second = draft();
        now.addAndGet(ImageProbe.TTL - 1);
        assertEquals("INVALID_DRAFT", code(probe.run(false, second, "one", f -> {
            now.incrementAndGet();
            return yes;
        }, now::get)));
    }

    @Test void rejectsOtherSessionAndConcurrentCalls() {
        var args = draft();
        assertEquals("INVALID_DRAFT", code(probe.run(false, args, "two", f -> fail(), now::get)));
        assertEquals("SIMULATED_ONLY", code(probe.run(false, args, "one", f -> {
            assertEquals("BUSY", code(probe.run(true, input, "one", ignored -> fail(), now::get)));
            return yes;
        }, now::get)));
    }

    @Test void rejectsUnexpectedFieldsAndNonBooleanConsent() {
        assertEquals("INVALID_ARGUMENT", code(probe.run(true, Map.of("path","../A/same.png"),
                "one", f -> fail(), now::get)));
        assertEquals("INVALID_ARGUMENT", code(probe.run(true, Map.of("path","B/same.png","confirmed",true),
                "one", f -> fail(), now::get)));
        assertEquals("NOT_CONFIRMED", code(probe.run(true, input, "one", f ->
                new ElicitResult(ElicitResult.Action.ACCEPT, Map.of("read","true")), now::get)));
        assertEquals("INVALID_ARGUMENT", code(probe.run(false, Map.of("draftId","abc","text","changed"),
                "one", f -> fail(), now::get)));
    }

    @Test void timeoutAndFailedReadInvalidatePreviousDraft() {
        var args = draft();
        assertEquals("CONFIRMATION_TIMEOUT", code(probe.run(true, input, "one", f -> {
            now.addAndGet(ImageProbe.TIMEOUT);
            return read;
        }, now::get)));
        assertEquals("INVALID_DRAFT", code(probe.run(false, args, "one", f -> fail(), now::get)));
    }

    @Test void captionLimits() {
        assertTrue(ImageProbe.valid("я".repeat(496) + "🌿"));
        assertFalse(ImageProbe.valid("я".repeat(497) + "🌿"));
        assertFalse(ImageProbe.valid("  \n"));
        assertFalse(ImageProbe.valid("a\u202eb"));
    }
}
