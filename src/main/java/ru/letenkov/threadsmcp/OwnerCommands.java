package ru.letenkov.threadsmcp;

import java.util.Arrays;

import ru.letenkov.threadsmcp.token.ImageConnectionCommand;
import ru.letenkov.threadsmcp.token.ImageMaintenance;
import ru.letenkov.threadsmcp.token.ProfileCommand;
import ru.letenkov.threadsmcp.token.PublishMaintenance;

/** Dispatch owner commands before reading Desktop settings or starting Spring. */
final class OwnerCommands {
    private OwnerCommands() {}

    static boolean runIfRequested(String[] args) {
        if (args.length > 0 && args[0].equals("profile")) {
            System.exit(ProfileCommand.run(args));
            return true;
        }
        // Even a misplaced connection check must reject extra arguments instead of starting the server.
        if (Arrays.asList(args).contains("--check-image-connection")) {
            System.exit(ImageConnectionCommand.run(args));
            return true;
        }
        if (args.length == 0) {
            return false;
        }
        switch (args[0]) {
            case "--inspect-image-simulations",
                    "--inspect-image-publications",
                    "--reconcile-image-publication" -> ImageMaintenance.run(args);
            case "--reconcile-publication" -> PublishMaintenance.run(args);
            default -> {
                return false;
            }
        }
        return true;
    }
}
