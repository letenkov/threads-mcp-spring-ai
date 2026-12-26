package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import org.springframework.beans.factory.support.AbstractBeanDefinition;
import org.springframework.boot.SpringApplication;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.file.StandardOpenOption.APPEND;
import static java.nio.file.StandardOpenOption.CREATE;

/** Child JVM only. Observe elections at the mock HTTP boundary, never through an MCP tool. */
public final class HandoffProbe {
    private static final String MODE = System.getenv("FIXTURE_MODE");
    private static final String ID = System.getenv("FIXTURE_SESSION");
    private final Path events;
    private final RenewalCoordinator session;

    public HandoffProbe(Path events, ThreadsTokenProvider tokens) {
        this.events = events;
        this.session = (RenewalCoordinator) ReflectionTestUtils.getField(tokens, "session");
    }

    // Only the four crash writers need a barrier around the real atomic move.
    public static void installBarrier(SpringApplication app) {
        if (!"PENDING".equals(MODE) && !"READY".equals(MODE)) {
            return;
        }
        app.addInitializers(context -> context.addBeanFactoryPostProcessor(factory -> {
            var definition = (AbstractBeanDefinition) factory.getBeanDefinition("threadsTokenProvider");
            definition.setInstanceSupplier(() -> {
                var file = Path.of(context.getEnvironment().getRequiredProperty("threads.token.storage-path"));
                try {
                    return RenewalCoordinator.open(
                                    file,
                                    "42",
                                    new RenewalSnapshot.Policy(7, Duration.ofHours(6)),
                                    Clock.systemUTC(),
                                    HandoffProbe::move)
                            .tokens();
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            });
        }));
    }

    private static void move(Path from, Path to) throws IOException {
        var next = JsonMapper.shared().readTree(Files.readAllBytes(from));
        boolean target = MODE.equals(next.path("phase").asString());
        boolean before = "before".equals(System.getenv("FIXTURE_EDGE"));
        if (target && before) {
            waitForKill(to);
        }
        FileTokenStore.ATOMIC.move(from, to);
        if (target && !before) {
            waitForKill(to);
        }
    }

    private static void waitForKill(Path file) throws IOException {
        Files.createFile(file.resolveSibling("at-boundary"));
        waitFor(file.resolveSibling("never-release"));
    }

    private static void waitFor(Path gate) throws IOException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!Files.exists(gate)) {
            if (System.nanoTime() > deadline) {
                throw new IOException("Fixture barrier timed out");
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("Fixture interrupted");
            }
        }
    }

    public boolean refresh() throws IOException {
        record("refresh", 1);
        if ("hold".equals(MODE)) {
            waitFor(events.resolveSibling("release"));
        }
        return "limit".equals(MODE);
    }

    public void record(String operation, int generation) throws IOException {
        String line = ID + " " + session.role() + " " + operation + " " + generation + "\n";
        append(events, line);
    }

    private static synchronized void append(Path events, String line) throws IOException {
        try (var channel = FileChannel.open(events, CREATE, APPEND);
                var ignored = channel.lock()) {
            ByteBuffer data = StandardCharsets.UTF_8.encode(line);
            while (data.hasRemaining()) {
                channel.write(data);
            }
        }
    }
}
