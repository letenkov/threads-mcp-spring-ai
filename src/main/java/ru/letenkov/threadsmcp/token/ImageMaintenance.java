package ru.letenkov.threadsmcp.token;

import java.nio.file.Path;
import java.time.Clock;

/** Local inspection before Spring startup. No credentials, MCP or remote calls. */
public final class ImageMaintenance {
    private ImageMaintenance() {}

    static void review(
            ImageJournal journal, String id, java.util.function.Supplier<String> input, java.io.PrintStream output) {
        var entry = journal.inspect().stream()
                .filter(e -> e.operationId().equals(id))
                .findFirst()
                .orElseThrow();
        if (!entry.reviewable()) {
            output.println("Only unfinished publications with a confirmed post ID can be reconciled.");
            return;
        }
        output.printf(
                "%s %s %s photo=%s container=%s post=%s%n",
                id, entry.updatedAt(), entry.phase(), entry.photo(), entry.container(), entry.post());
        output.println("Only proceed after confirming Facebook deletion "
                + "and rechecking the Threads author, caption and image.");
        output.println("Local record only. No network calls. Blocks duplicates for another 24 hours.");
        output.println("Type VERIFIED <postId> DELETED <photoId> or press Enter to cancel.");
        if (!("VERIFIED " + entry.post() + " DELETED " + entry.photo()).equals(input.get())) {
            return;
        }
        output.println("Type the operation ID to confirm.");
        if (!id.equals(input.get())) {
            return;
        }
        journal.reconcile(entry);
        output.println("RECONCILED by owner. No remote changes.");
    }

    public static void run(String[] args) {
        var journal = new ImageJournal(Path.of(System.getProperty("user.home"), ".threads-mcp"), Clock.systemUTC());
        if ("--reconcile-image-publication".equals(args[0])) {
            var console = System.console();
            if (console == null || args.length != 2) {
                System.err.println("Use an interactive console with --reconcile-image-publication <operationId>");
                return;
            }
            try {
                review(journal.publications(), args[1], console::readLine, System.err);
            } catch (RuntimeException error) {
                System.err.println("Cannot confirm local update. Inspect the journal. Do not retry publication.");
            }
            return;
        }
        boolean live = "--inspect-image-publications".equals(args[0]);
        if (live) {
            journal = journal.publications();
        }
        try {
            var entries = journal.inspect();
            System.err.println(
                    live
                            ? "Live image operations. Inspect only. Do not retry."
                            : "Offline image simulations only. IDs are synthetic. Nothing sent.");
            for (var entry : entries) {
                System.err.printf(
                        "%s %s %s photo=%s container=%s post=%s%n",
                        entry.operationId(),
                        entry.updatedAt(),
                        entry.phase(),
                        entry.photo(),
                        entry.container(),
                        entry.post());
            }
            if (args.length == 1 || live) {
                return;
            }
            var console = System.console();
            if (args.length != 3 || !"--acknowledge".equals(args[1]) || console == null) {
                throw new IllegalArgumentException();
            }
            var reviewed = entries.stream()
                    .filter(e -> e.operationId().equals(args[2]))
                    .findFirst()
                    .orElseThrow();
            String confirmation = console.readLine(
                    "Remove only this unfinished simulation record? Type ACK %s to confirm: ", reviewed.operationId());
            if (!("ACK " + reviewed.operationId()).equals(confirmation)) {
                return;
            }
            journal.acknowledge(reviewed);
            console.printf("Removed one local simulation record. Nothing resumed.%n");
        } catch (RuntimeException error) {
            System.err.println(
                    "Cannot inspect or acknowledge. Check the private image journal, ID and 24-hour window.");
        }
    }
}
