package ru.letenkov.threadsmcp;

import java.util.HashSet;
import java.util.Set;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Expected wire contract for the text-only STDIO and HTTP fixtures. */
public final class ToolCatalog {
    private static final Set<String> READS = Set.of(
            "threads_get_profile",
            "threads_get_thread",
            "threads_get_threads",
            "threads_get_insights",
            "threads_get_replies",
            "threads_get_conversation",
            "threads_search_posts",
            "threads_get_mentions");
    private static final JsonNode READ_SCHEMAS =
            JsonMapper.shared().readTree(ToolCatalog.class.getResourceAsStream("/read-schemas.json"));
    private static final String PING = "threads_bootstrap_ping";

    private ToolCatalog() {}

    public static void assertCatalog(JsonNode listing, String... extras) {
        assertCatalog(listing, false, extras);
    }

    public static void assertLocalCatalog(JsonNode listing, String... extras) {
        assertCatalog(listing, true, extras);
    }

    private static void assertCatalog(JsonNode listing, boolean local, String... extras) {
        assertEquals(READS, READ_SCHEMAS.propertyNames());
        var tools = listing.path("tools");
        assertTrue(tools.isArray());
        assertTrue(listing.path("nextCursor").isMissingNode()
                || listing.path("nextCursor").isNull());
        var remaining = new HashSet<>(READS);
        if (local) {
            remaining.add("threads_get_my_replies");
        }
        remaining.addAll(Set.of(extras));
        for (var tool : tools) {
            String name = tool.path("name").asString();
            assertTrue(remaining.remove(name), "Unexpected or duplicate tool: " + name);
            if (READS.contains(name)) {
                assertEquals(READ_SCHEMAS.get(name), tool.get("inputSchema"), name);
            }
            boolean outgoing = "threads_get_my_replies".equals(name);
            if (outgoing) {
                assertEquals(READ_SCHEMAS.get("threads_get_threads"), tool.get("inputSchema"), name);
            }
            boolean read = outgoing || READS.contains(name) || PING.equals(name);
            flag(tool, "/annotations/readOnlyHint", read);
            flag(tool, "/annotations/destructiveHint", false);
            flag(tool, "/annotations/idempotentHint", read);
            flag(tool, "/annotations/openWorldHint", !PING.equals(name));
            flag(tool, "/inputSchema/additionalProperties", false);
            if ("threads_get_insights".equals(name)) {
                var fields = tool.at("/inputSchema/properties");
                assertEquals(
                        Set.of("target", "threadId", "metrics", "since", "until", "breakdown"), fields.propertyNames());
                assertEquals(
                        Set.of("target", "metrics"),
                        tool.at("/inputSchema/required")
                                .valueStream()
                                .map(JsonNode::asString)
                                .collect(java.util.stream.Collectors.toSet()));
                assertEquals("string", fields.at("/breakdown/type").asString());
                assertEquals(
                        Set.of("country", "city", "age", "gender"),
                        fields.at("/breakdown/enum")
                                .valueStream()
                                .map(JsonNode::asString)
                                .collect(java.util.stream.Collectors.toSet()));
                assertEquals("string", fields.at("/metrics/items/type").asString());
            }
            assertTrue(tool.path("title").asString().strip().contains(" "), name);
            assertEquals(tool.path("title"), tool.at("/annotations/title"), name);
        }
        assertTrue(remaining.isEmpty(), () -> "Missing tools: " + remaining);
    }

    private static void flag(JsonNode tool, String pointer, boolean expected) {
        var value = tool.at(pointer);
        String field = tool.path("name").asString() + pointer;
        assertTrue(value.isBoolean(), field);
        assertEquals(expected, value.booleanValue(), field);
    }
}
