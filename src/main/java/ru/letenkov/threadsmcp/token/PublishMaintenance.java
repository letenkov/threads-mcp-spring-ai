package ru.letenkov.threadsmcp.token;

import java.nio.file.Path;
import java.time.Clock;
import java.util.UUID;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;

/** Explicit local console only. No Spring startup, MCP registration or network access. */
public final class PublishMaintenance {
    private PublishMaintenance() {}

    public static void run(String[] args) {
        var console = System.console();
        if (console == null || args.length != 2) {
            System.err.println("Use an interactive console: --reconcile-publication <operationId>");
            return;
        }
        try {
            String id = UUID.fromString(args[1]).toString();
            var journal =
                    new PublishJournal(Path.of(System.getProperty("user.home"), ".threads-mcp"), Clock.systemUTC());
            var entry = journal.locked(false, s -> s.byId(id));
            console.printf(
                    "Operation %s, %s, %s, container %s%n", id, entry.updatedAt(), entry.state(), entry.containerId());
            var decision = console.readLine(
                    "After manual verification enter FOUND <postId>, NOT_SENT or press Enter to cancel: ");
            if (decision == null || decision.isBlank()) {
                return;
            }
            if (!id.equals(console.readLine("Type the operation ID to confirm this change: "))) {
                return;
            }
            reconcile(journal, entry, decision);
            console.printf("Updated one operation. Nothing was sent.%n");
        } catch (Failure | IllegalArgumentException error) {
            System.err.println("Cannot reconcile. Check the ID, decision and private journal.");
        }
    }

    static void reconcile(PublishJournal journal, PublishJournal.Entry expected, String decision) {
        journal.locked(false, session -> {
            var current = session.byId(expected.operationId());
            if (!current.equals(expected)) {
                throw new Failure(INVALID_ARGUMENT);
            }
            if ("NOT_SENT".equals(decision)) {
                session.remove(current);
            } else if (decision.matches("FOUND [0-9]{1,32}")) {
                session.update(current, PublishJournal.State.PUBLISHED, current.containerId(), decision.substring(6));
            } else {
                throw new Failure(INVALID_ARGUMENT);
            }
            return null;
        });
    }
}
