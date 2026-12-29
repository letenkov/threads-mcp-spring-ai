package ru.letenkov.threadsmcp.client;

import java.time.Clock;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;

public final class VerifiedReadFixture {
    private final AtomicLong now = new AtomicLong();
    private volatile TokenState active = snapshot(Set.of("read"));
    private final ThreadsTokenProvider tokens = () -> active;

    private static TokenState snapshot(Set<String> scopes) {
        return new TokenState("fixture", TokenState.Kind.UNKNOWN, null, null, null, scopes);
    }

    public void rotate(Set<String> scopes) {
        active = snapshot(scopes);
    }

    public void advance() {
        now.addAndGet(Duration.ofSeconds(30).toNanos());
    }

    public VerifiedRead context() {
        return new VerifiedRead(tokens, active, Clock.systemUTC(), new ReadDeadline(Duration.ofSeconds(30), now::get));
    }
}
