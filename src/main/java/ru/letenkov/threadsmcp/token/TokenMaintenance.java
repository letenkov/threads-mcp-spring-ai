package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient;

import static ru.letenkov.threadsmcp.token.RenewalSnapshot.Phase.READY;
import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** Local, explicit maintenance commands. No MCP registration or automatic startup migration. */
final class TokenMaintenance {
    enum Result {
        DONE,
        INVALID_COMMAND,
        INVALID_SETTINGS,
        STORE_UNAVAILABLE,
        OWNER_CHECK_FAILED,
        WRITE_UNCONFIRMED
    }

    private final ThreadsApiClient client;
    private final Clock clock;
    private final FileTokenStore.Replace replace;

    TokenMaintenance(ThreadsApiClient client, Clock clock) {
        this(client, clock, FileTokenStore.ATOMIC);
    }

    TokenMaintenance(ThreadsApiClient client, Clock clock, FileTokenStore.Replace replace) {
        this.client = client;
        this.clock = clock;
        this.replace = replace;
    }

    Result run(String[] args, Map<String, String> env) {
        if (args.length != 1) {
            return Result.INVALID_COMMAND;
        }
        String command = args[0];
        if (!command.equals("migrate") && !command.equals("rollback") && !command.equals("recover")) {
            return Result.INVALID_COMMAND;
        }
        try {
            var source = new TokenFile(Path.of(env.get("THREADS_TOKEN_STORAGE_PATH")), env.get("THREADS_USER_ID"));
            var policy = new RenewalSnapshot.Policy(
                    Integer.parseInt(env.getOrDefault("THREADS_TOKEN_REFRESH_THRESHOLD_DAYS", "7")),
                    Duration.parse(env.getOrDefault("THREADS_TOKEN_REFRESH_CHECK_INTERVAL", "PT6H")));
            if (command.equals("migrate")) {
                FileTokenStore.prepareMigration(source);
            }
            RenewalCoordinator.maintain(source, replace, store -> {
                if (command.equals("migrate")) {
                    var current = store.load().orElseThrow(TokenFile::invalid);
                    verify(current, source.ownerId);
                    store.migrate(current, policy, clock);
                    return;
                }
                var current = new RenewalReader(source, policy).load();
                if (command.equals("rollback")) {
                    if (current.phase() != READY) {
                        throw invalid();
                    }
                    verify(current.token(), source.ownerId);
                    store.rollback(current, clock);
                } else {
                    // Only recovery reads a replacement. Never use a bootstrap value as a fallback.
                    var candidate = replacement(env);
                    current.recovered(candidate, clock);
                    verify(candidate, source.ownerId);
                    store.recover(current, candidate, clock);
                }
            });
            return Result.DONE;
        } catch (FileTokenStore.UnconfirmedWrite failed) {
            return Result.WRITE_UNCONFIRMED;
        } catch (Failure failed) {
            return Result.OWNER_CHECK_FAILED;
        } catch (IOException failed) {
            return Result.STORE_UNAVAILABLE;
        } catch (RuntimeException failed) {
            // Path, timestamp and parser exceptions may contain private input.
            return Result.INVALID_SETTINGS;
        }
    }

    private void verify(TokenState token, String owner) throws IOException {
        Instant origin = token.lastRefreshedAt() == null ? token.issuedAt() : token.lastRefreshedAt();
        if (origin == null || origin.isAfter(clock.instant()) || token.status(clock) != TokenState.Status.UNEXPIRED) {
            throw invalid();
        }
        client.verifyTokenOwner(token, owner);
    }

    private static TokenState replacement(Map<String, String> env) throws IOException {
        if (!"long".equalsIgnoreCase(env.get("THREADS_TOKEN_KIND"))) {
            throw invalid();
        }
        var token = new TokenState(
                env.get("THREADS_ACCESS_TOKEN"),
                TokenState.Kind.LONG,
                utc(env.get("THREADS_TOKEN_ISSUED_AT")),
                utc(env.get("THREADS_TOKEN_EXPIRES_AT")),
                null,
                null);
        TokenFile.validate(token);
        return token;
    }

    private static Instant utc(String value) throws IOException {
        if (value == null || !value.endsWith("Z")) {
            throw invalid();
        }
        return Instant.parse(value);
    }
}
