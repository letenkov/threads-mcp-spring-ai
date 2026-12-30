package ru.letenkov.threadsmcp.mcp;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ReadDefaults;

/** One instance per server context. HTTP security admits exactly one configured owner per context. */
@Component
public final class ReadKeys {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .build();

    private final Object ownerScope = new Object();
    private final boolean stdio;

    ReadKeys(@Value("${spring.ai.mcp.server.stdio}") boolean stdio) {
        this.stdio = stdio;
    }

    /** Require a valid HTTP session, but share failure history across sessions of the configured owner. */
    public Key key(McpSyncServerExchange exchange, CallToolRequest request) {
        return forSession(stdio ? null : exchange.sessionId(), request);
    }

    Key forSession(String sessionId, CallToolRequest request) {
        if (!stdio && (sessionId == null || sessionId.isBlank())) {
            throw new IllegalStateException("Missing MCP session");
        }
        var arguments = new HashMap<String, Object>();
        if (request.arguments() != null) {
            arguments.putAll(request.arguments());
        }
        String name = request.name();
        switch (name) {
            case "threads_search_posts" -> {
                arguments.putIfAbsent("searchMode", ReadDefaults.SEARCH_MODE);
                arguments.putIfAbsent("searchType", ReadDefaults.SEARCH_TYPE);
                arguments.putIfAbsent("limit", ReadDefaults.LIMIT);
                arguments.computeIfPresent("query", (ignored, query) -> ReadDefaults.searchQuery((String) query));
            }
            case "threads_get_threads",
                    "threads_get_mentions",
                    "threads_get_my_replies",
                    "threads_get_replies",
                    "threads_get_conversation" -> arguments.putIfAbsent("limit", ReadDefaults.LIMIT);
            case "threads_get_profile", "threads_get_thread", "threads_get_insights", "threads_get_trending_topics" -> {
                // No optional defaults.
            }
            default -> throw new IllegalArgumentException("Expected a read tool");
        }
        return new Key(ownerScope, digest(name, arguments));
    }

    private static byte[] digest(String tool, Map<String, Object> arguments) {
        try {
            var bytes = JSON.writeValueAsBytes(List.of(tool, arguments));
            return MessageDigest.getInstance("SHA-256").digest(bytes);
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }

    public static final class Key {
        private final Object ownerScope;
        private final byte[] digest;

        private Key(Object ownerScope, byte[] digest) {
            this.ownerScope = ownerScope;
            this.digest = digest;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof Key key && ownerScope == key.ownerScope && Arrays.equals(digest, key.digest);
        }

        @Override
        public int hashCode() {
            return 31 * System.identityHashCode(ownerScope) + Arrays.hashCode(digest);
        }

        @Override
        public String toString() {
            return "ReadKey[redacted]";
        }
    }
}
