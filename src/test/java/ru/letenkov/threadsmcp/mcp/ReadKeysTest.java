package ru.letenkov.threadsmcp.mcp;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ReadKeysTest {
    private static final String SEARCH = "threads_search_posts";
    private static final String POST = "threads_get_thread";
    private final ReadKeys keys = new ReadKeys(false);

    private ReadKeys.Key key(String name, Map<String, Object> args) {
        return keys.forSession("session", new CallToolRequest(name, args));
    }

    @Test
    void allPagedToolsApplyDefaultsWithoutMutatingInputs() {
        for (String name : List.of(
                "threads_get_threads",
                "threads_get_mentions",
                "threads_get_my_replies",
                "threads_get_replies",
                "threads_get_conversation",
                SEARCH)) {
            Map<String, Object> minimal =
                    switch (name) {
                        case SEARCH -> Map.of("query", "  Java  AI ");
                        case "threads_get_replies", "threads_get_conversation" -> Map.of("threadId", "123");
                        default -> Map.of();
                    };
            var explicit = new LinkedHashMap<>(minimal);
            explicit.put("limit", 25);
            if (name.equals(SEARCH)) {
                explicit.put("query", "Java  AI");
                explicit.put("searchMode", "KEYWORD");
                explicit.put("searchType", "RECENT");
            }
            var expected = key(name, minimal);
            assertEquals(expected, key(name, explicit));
            assertEquals(expected.hashCode(), key(name, explicit).hashCode());
            explicit.put("limit", 26);
            assertNotEquals(expected, key(name, explicit));
        }
    }

    @Test
    void separatesToolsIdsCursorsAndSignificantSearchText() {
        var post = key(POST, Map.of("threadId", "123"));
        assertNotEquals(post, key(POST, Map.of("threadId", "124")));
        assertNotEquals(post, key(POST, Map.of("threadId", 123)));
        assertNotEquals(
                key("threads_get_replies", Map.of("threadId", "123")),
                key("threads_get_conversation", Map.of("threadId", "123")));
        var search = key(SEARCH, Map.of("query", "Java AI", "after", "a+/="));
        assertNotEquals(search, key(SEARCH, Map.of("query", "Java AI", "after", "a/+=")));
        assertNotEquals(search, key(SEARCH, Map.of("query", "java AI", "after", "a+/=")));
        assertNotEquals(search, key(SEARCH, Map.of("query", "Java  AI", "after", "a+/=")));
    }

    @Test
    void sortsNestedObjectKeysButPreservesMetricOrder() {
        var nested = new LinkedHashMap<String, Object>();
        nested.put("z", true);
        nested.put("a", "x");
        var first = key(POST, Map.of("nested", List.of(nested)));
        assertEquals(first, key(POST, Map.of("nested", List.of(new LinkedHashMap<>(nested.reversed())))));
        String insights = "threads_get_insights";
        var metrics = List.of("views", "likes");
        assertNotEquals(
                key(insights, Map.of("metrics", metrics, "target", "ACCOUNT")),
                key(insights, Map.of("target", "ACCOUNT", "metrics", metrics.reversed())));
    }

    @Test
    void sharesKeysAcrossSessionsOnlyWithinOneOwnerContext() {
        var request = new CallToolRequest("threads_get_profile", Map.of());
        var first = keys.forSession("a", request);
        assertEquals(first, keys.forSession("a", new CallToolRequest(request.name(), Map.of(), Map.of("id", "other"))));
        assertEquals(first, keys.forSession("b", request));
        assertNotEquals(first, new ReadKeys(false).forSession("a", request));
        assertThrows(IllegalStateException.class, () -> keys.forSession(null, request));
        assertThrows(IllegalStateException.class, () -> keys.forSession(" ", request));
        var stdio = new ReadKeys(true);
        assertEquals(stdio.forSession(null, request), stdio.forSession("b", request));
        assertEquals("ReadKey[redacted]", first.toString());
    }

    @Test
    void ignoresSessionHintsInMetadataAndPreservesSearchOptions() {
        var request = new CallToolRequest(SEARCH, Map.of("query", "Java"), Map.of("sessionId", "b"));
        var first = keys.forSession("a", request);
        assertEquals(first, keys.forSession("a", new CallToolRequest(SEARCH, Map.of("query", "Java"))));
        assertEquals(first, keys.forSession("b", request));
        var search = key(SEARCH, Map.of("query", "Java"));
        assertNotEquals(search, key(SEARCH, Map.of("query", "Java", "searchMode", "TAG")));
        assertNotEquals(search, key(SEARCH, Map.of("query", "Java", "searchType", "TOP")));
    }

    @Test
    void rejectsNonReadOperations() {
        for (String name : List.of(
                "threads_create_thread",
                "threads_reply_to_thread",
                "threads_prepare_image",
                "threads_publish_image",
                "threads_bootstrap_ping",
                "unknown")) {
            assertThrows(IllegalArgumentException.class, () -> key(name, Map.of()));
        }
    }
}
