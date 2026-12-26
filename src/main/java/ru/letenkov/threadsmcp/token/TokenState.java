package ru.letenkov.threadsmcp.token;

import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.annotation.JsonIgnore;

/** Immutable server-side snapshot. Unknown dates and scopes stay null. */
public record TokenState(
        @JsonIgnore String accessToken,
        Kind kind,
        Instant issuedAt,
        Instant expiresAt,
        Instant lastRefreshedAt,
        Set<String> scopes) {
    public enum Kind {
        UNKNOWN,
        SHORT,
        LONG
    }

    public enum Status {
        MISSING,
        INVALID,
        UNKNOWN_EXPIRY,
        UNEXPIRED,
        EXPIRED
    }

    public TokenState {
        Objects.requireNonNull(kind, "Token kind required");
        if (scopes != null) {
            scopes = Set.copyOf(scopes);
        }
        if (issuedAt != null && expiresAt != null && !issuedAt.isBefore(expiresAt)
                || lastRefreshedAt != null
                        && (kind != Kind.LONG
                                || issuedAt != null && lastRefreshedAt.isBefore(issuedAt)
                                || expiresAt != null && !lastRefreshedAt.isBefore(expiresAt))) {
            throw new IllegalArgumentException("Inconsistent Threads token metadata");
        }
    }

    /** Local checks only. An unexpired token can still be revoked by Meta. */
    public Status status(Clock clock) {
        if (accessToken == null || accessToken.isEmpty()) {
            return Status.MISSING;
        }
        if (!accessToken.matches("[!-~]+")) {
            return Status.INVALID;
        }
        if (expiresAt == null) {
            return Status.UNKNOWN_EXPIRY;
        }
        return clock.instant().isBefore(expiresAt) ? Status.UNEXPIRED : Status.EXPIRED;
    }

    @Override
    public String toString() {
        return "TokenState[redacted]";
    }
}
