package ru.letenkov.threadsmcp.token;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static java.time.Duration.ofSeconds;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.LONG;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.SHORT;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.UNKNOWN;
import static ru.letenkov.threadsmcp.token.TokenState.Status.EXPIRED;
import static ru.letenkov.threadsmcp.token.TokenState.Status.INVALID;
import static ru.letenkov.threadsmcp.token.TokenState.Status.MISSING;
import static ru.letenkov.threadsmcp.token.TokenState.Status.UNEXPIRED;
import static ru.letenkov.threadsmcp.token.TokenState.Status.UNKNOWN_EXPIRY;

class TokenStateTest {
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);

    private TokenState environment(String value) {
        var api = new ThreadsProperties(value, "", "v1.0", ofSeconds(5), ofSeconds(30));
        return ThreadsTokenProvider.environment(api, UNKNOWN).current();
    }

    @Test
    void manualTokensHaveNoAssumedLifetime() {
        assertEquals(MISSING, environment(null).status(CLOCK));
        assertEquals(MISSING, environment("").status(CLOCK));
        assertEquals(INVALID, environment("bad\nvalue").status(CLOCK));
        var state = environment("synthetic+value");
        assertEquals(UNKNOWN_EXPIRY, state.status(CLOCK));
        assertEquals(UNKNOWN, state.kind());
        assertNull(state.issuedAt());
        assertNull(state.expiresAt());
        assertNull(state.lastRefreshedAt());
        assertNull(state.scopes());
    }

    @Test
    void expirationBoundary() {
        var state = new TokenState("test", LONG, NOW.minusSeconds(10), NOW, null, null);
        assertEquals(UNEXPIRED, state.status(Clock.fixed(NOW.minusNanos(1), ZoneOffset.UTC)));
        assertEquals(EXPIRED, state.status(CLOCK));
        assertEquals(EXPIRED, state.status(Clock.offset(CLOCK, ofSeconds(1))));
    }

    @Test
    void inconsistentMetadataRejected() {
        assertThrows(IllegalArgumentException.class, () -> new TokenState("test", LONG, NOW, NOW, null, null));
        assertThrows(IllegalArgumentException.class, () -> new TokenState("test", SHORT, null, null, NOW, null));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TokenState("test", LONG, NOW, null, NOW.minusSeconds(1), null));
        assertThrows(IllegalArgumentException.class, () -> new TokenState("test", LONG, null, NOW, NOW, null));
    }

    @Test
    void immutableScopesAndRedactedSecret() {
        var scopes = new HashSet<>(Set.of("threads_basic"));
        var state = new TokenState("synthetic-private", LONG, null, null, null, scopes);
        scopes.clear();
        assertEquals(Set.of("threads_basic"), state.scopes());
        assertThrows(UnsupportedOperationException.class, () -> state.scopes().clear());
        assertFalse(state.toString().contains("synthetic-private"));
        var json = JsonMapper.shared().writeValueAsString(state);
        assertFalse(json.contains("synthetic-private"));
        assertFalse(json.contains("accessToken"));
    }
}
