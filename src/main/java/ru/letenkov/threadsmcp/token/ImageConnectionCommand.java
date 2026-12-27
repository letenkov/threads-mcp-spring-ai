package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import ru.letenkov.threadsmcp.client.ImageConnectionCheck;
import ru.letenkov.threadsmcp.client.ImageConnectionCheck.ImageConnection;

/** Interactive owner command. Never starts Spring, imports credentials or opens a journal. */
public final class ImageConnectionCommand {
    private ImageConnectionCommand() {}

    public static int run(String[] args) {
        var console = System.console();
        if (args.length != 1 || console == null) {
            System.err.println("INVALID_INPUT stage=CONSOLE Use --check-image-connection alone in a terminal.");
            return 2;
        }
        return check(
                Path.of(System.getProperty("user.home"), ".threads-mcp"),
                console::readLine,
                System.err,
                ImageConnectionCheck::checkLiveIdentities);
    }

    static int check(
            Path dir,
            Supplier<String> input,
            PrintStream out,
            BiFunction<ImageSettings, Runnable, ImageConnection> read) {
        ImageSettings settings;
        try {
            settings = DesktopImport.diagnosticSettings(dir);
            if (settings == null || !settings.live()) {
                throw TokenFile.invalid();
            }
        } catch (IOException | RuntimeException invalid) {
            out.println("INVALID_SETTINGS stage=CONFIG Check the private Desktop live configuration.");
            return 2;
        }
        out.printf("Expected Threads ID %s and Facebook Page ID %s.%n", settings.account(), settings.page());
        out.println("Read both identities from Meta? This does not test upload, publication or deletion rights.");
        out.println("Type CHECK to continue or press Enter to cancel.");
        try {
            if (!"CHECK".equals(input.get())) {
                out.println("CANCELLED stage=CONSENT");
                return 1;
            }
        } catch (java.io.IOError | RuntimeException unavailable) {
            out.println("INVALID_INPUT stage=CONSOLE");
            return 2;
        }
        Runnable guard = () -> {
            try {
                if (!settings.equals(DesktopImport.diagnosticSettings(dir))) {
                    throw new IllegalStateException();
                }
            } catch (IOException invalid) {
                throw new IllegalStateException();
            }
        };
        try {
            guard.run();
            var result = read.apply(settings, guard);
            out.printf(
                    "%s stage=%s threadsVerified=%s pageVerified=%s%n",
                    result.code(), result.stage(), result.threadsVerified(), result.pageVerified());
            if (result.diagnostic() != null) {
                out.printf("reason=%s%n", result.diagnostic().reason());
            }
            return result.threadsVerified() && result.pageVerified() ? 0 : 3;
        } catch (RuntimeException stopped) {
            out.println("IDENTITY_CHECK_FAILED stage=PRECHECK");
            return 3;
        }
    }
}
