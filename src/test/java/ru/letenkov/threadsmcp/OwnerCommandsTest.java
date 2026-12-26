package ru.letenkov.threadsmcp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OwnerCommandsTest {
    @ParameterizedTest
    @CsvSource({
        "--inspect-image-simulations, 0, Cannot inspect or acknowledge",
        "--inspect-image-publications, 0, Cannot inspect or acknowledge",
        "--reconcile-image-publication, 0, Use an interactive console with --reconcile-image-publication",
        "--reconcile-publication, 0, Use an interactive console: --reconcile-publication",
        "--check-image-connection, 2, INVALID_INPUT stage=CONSOLE",
        "--inspect-image-publications --check-image-connection, 2, INVALID_INPUT stage=CONSOLE",
        "--threads.desktop-import=true --check-image-connection, 2, INVALID_INPUT stage=CONSOLE"
    })
    void ownerCommandExitsBeforeSpringOrDesktopImport(
            String arguments, int exitCode, String diagnostic, @TempDir Path home) throws Exception {
        var command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home,
                "-cp",
                System.getProperty("java.class.path"),
                ThreadsMcpApplication.class.getName()));
        command.addAll(List.of(arguments.split(" ")));
        Path stdout = home.resolve("stdout");
        Path stderr = home.resolve("stderr");
        var builder =
                new ProcessBuilder(command).redirectOutput(stdout.toFile()).redirectError(stderr.toFile());
        builder.environment().clear();
        // Spring would reject this setting if a maintenance command fell through to server startup.
        builder.environment().put("SPRING_MAIN_WEB_APPLICATION_TYPE", "invalid");
        var child = builder.start();
        try {
            child.getOutputStream().close();
            assertTrue(child.waitFor(15, TimeUnit.SECONDS));
            assertEquals(exitCode, child.exitValue());
            assertEquals(0, Files.size(stdout));
            assertTrue(Files.readString(stderr).contains(diagnostic));
            assertFalse(Files.exists(home.resolve(".threads-mcp")));
        } finally {
            child.destroyForcibly();
        }
    }
}
