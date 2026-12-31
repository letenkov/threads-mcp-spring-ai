package ru.letenkov.threadsmcp.token;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;

/** Local owner operations. Neither Spring nor a credentials provider is needed. */
public final class ProfileCommand {
    private ProfileCommand() {}

    public static int run(String[] args) {
        return run(args, Path.of(System.getProperty("user.home")), System.in, System.err);
    }

    static int run(String[] args, Path home, InputStream input, PrintStream out) {
        try {
            if (Arrays.equals(args, new String[] {"profile", "list"})) {
                ProfileEditor.list(home).forEach(out::println);
                return 0;
            }
            if (args.length == 3 && args[0].equals("profile") && LocalProfile.validName(args[2])) {
                switch (args[1]) {
                    case "create", "update", "delete" -> {
                        edit(home, args[2], args[1], input, out);
                        return 0;
                    }
                    default -> {
                        // Print usage without echoing arguments.
                    }
                }
            }
            out.println("Usage: profile list | profile create|update|delete NAME");
        } catch (ProfileEditor.PartialDelete failure) {
            out.println("Profile deletion incomplete. Inspect the local directory before continuing.");
        } catch (IOException | RuntimeException failure) {
            out.println("Profile operation failed. Check settings, permissions and active processes.");
        }
        return 1;
    }

    private static void edit(Path home, String name, String action, InputStream input, PrintStream out)
            throws IOException {
        try (var lock = ProfileLock.forChange(home, name)) {
            var editor = new ProfileEditor(lock);
            if (action.equals("delete")) {
                var files = editor.inventory();
                out.println("Delete local files for " + name + " (does not revoke Meta access):");
                files.keySet().forEach(out::println);
                out.println("Enter the exact profile name to delete, or press Enter to cancel.");
                if (!Arrays.equals(line(input), name.getBytes(StandardCharsets.UTF_8))) {
                    out.println("Cancelled.");
                    return;
                }
                editor.delete(files);
            } else {
                out.println(
                        action.equals("create")
                                ? "Enter one JSON line with userId and optional settings. Never include tokens."
                                : "Enter one JSON line with changed settings only. Never include tokens.");
                byte[] data = line(input);
                if (data.length == 0) {
                    out.println("Cancelled.");
                    return;
                }
                if (action.equals("create")) {
                    editor.create(LocalProfile.parse(data));
                } else {
                    editor.update(data);
                }
            }
            out.println("Done.");
        }
    }

    private static byte[] line(InputStream input) throws IOException {
        var bytes = new ByteArrayOutputStream();
        while (bytes.size() <= LocalProfile.MAX_BYTES) {
            int value = input.read();
            if (value == -1) {
                return new byte[0];
            }
            if (value == '\n') {
                return bytes.toByteArray();
            }
            bytes.write(value);
        }
        throw new IOException("Input too long");
    }
}
