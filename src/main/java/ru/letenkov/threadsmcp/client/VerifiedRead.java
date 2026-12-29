package ru.letenkov.threadsmcp.client;

import java.time.Clock;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;

/** A verified snapshot is compared by identity only. No credential is exposed to the registry key. */
public final class VerifiedRead {
    private final ThreadsTokenProvider tokens;
    private final TokenState snapshot;
    private final Clock clock;
    private final ReadDeadline deadline;

    VerifiedRead(ThreadsTokenProvider tokens, TokenState snapshot, Clock clock, ReadDeadline deadline) {
        this.tokens = tokens;
        this.snapshot = snapshot;
        this.clock = clock;
        this.deadline = deadline;
    }

    public boolean sameGeneration(VerifiedRead other) {
        return tokens == other.tokens && snapshot == other.snapshot;
    }

    public long remainingNanos() {
        return deadline.remainingNanos();
    }

    public void check() {
        deadline.check();
        if (tokens.current() != snapshot || snapshot.status(clock) == TokenState.Status.EXPIRED) {
            throw new Failure(Code.NOT_AUTHORIZED);
        }
        deadline.check();
    }
}
