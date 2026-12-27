package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import ru.letenkov.threadsmcp.token.ImageJournal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_SIMULATED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.SIMULATION_UNRESOLVED;

class ImageCrashTest {
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10, 42};
    private static final String TEXT = "Do not persist this caption 🌿";

    @TempDir
    Path temp;

    // Run only in a child JVM. Bypass finally blocks to test OS lock release and durable intent.
    public static void main(String[] args) {
        var journal = new ImageJournal(Path.of(args[0]), Clock.systemUTC());
        var fixture = new SimulatedMeta("73", "42", TEXT, PNG, 4, 2);
        var wire = new ImageExchange() {
            public List<String> resolve(String host) {
                return fixture.resolve(host);
            }

            public Response exchange(Request request) {
                if (args[1].equals("before-" + request.step())) {
                    Runtime.getRuntime().halt(81);
                }
                if (args[1].equals("pause") && request.step() == Step.UPLOAD) {
                    System.out.println("locked");
                    try {
                        if (System.in.read() != 1) {
                            throw new IllegalStateException();
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                }
                var response = fixture.exchange(request);
                if (args[1].equals("after-" + request.step())) {
                    Runtime.getRuntime().halt(82);
                }
                return response;
            }
        };
        var flow = new ImagePublication(wire, "73", "42", () -> {}, System::nanoTime);
        if (!flow.execute(journal, new ImagePublication.Input(PNG, 4, 2, TEXT, b -> true))
                .complete()) {
            throw new AssertionError();
        }
    }

    private Process start(String point) throws IOException {
        return new ProcessBuilder(
                        Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                        "-cp",
                        System.getProperty("java.class.path"),
                        ImageCrashTest.class.getName(),
                        temp.toRealPath().toString(),
                        point)
                .redirectError(ProcessBuilder.Redirect.INHERIT)
                .start();
    }

    private ApiErrorMapper.Code attempt() throws IOException {
        var journal = new ImageJournal(temp.toRealPath(), Clock.systemUTC());
        // Different staging Page. Any request, including an identity read, fails this test.
        var wire = new ImageExchange() {
            public List<String> resolve(String host) {
                return fail();
            }

            public Response exchange(Request request) {
                return fail();
            }
        };
        var flow = new ImagePublication(wire, "74", "42", () -> {}, System::nanoTime);
        return assertThrows(
                        ApiErrorMapper.Failure.class,
                        () -> flow.execute(journal, new ImagePublication.Input(PNG, 4, 2, TEXT, b -> true)))
                .problem
                .code();
    }

    @ParameterizedTest
    @CsvSource({"UPLOAD,UPLOADING", "CREATE,CREATING", "PUBLISH,PUBLISHING", "DELETE,DELETING"})
    void lostProcessBeforeAndAfterMutation(String step, ImageJournal.Phase phase) throws Exception {
        Path parent = temp;
        for (String when : List.of("before", "after")) {
            temp = Files.createDirectory(
                    parent.resolve(when),
                    PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
            var process = start(when + "-" + step);
            try {
                assertTrue(process.waitFor(20, TimeUnit.SECONDS));
                assertEquals(when.equals("before") ? 81 : 82, process.exitValue());
            } finally {
                process.destroyForcibly();
            }
            var journal = new ImageJournal(temp.toRealPath(), Clock.systemUTC());
            var entry = journal.inspect().getFirst();
            assertEquals(phase, entry.phase());
            assertEquals(step.equals("DELETE") ? "8301" : null, entry.post());
            assertEquals(SIMULATION_UNRESOLVED, attempt());
            assertEquals(List.of(entry), journal.inspect());
            String json = Files.readString(temp.resolve("image-simulation.json"));
            for (String secret : List.of(TEXT, "sig=", "https:", temp.toString(), "fbcdn.net")) {
                assertFalse(json.contains(secret));
            }
        }
    }

    @Test
    void simultaneousSecondProcessCannotEvenUpload() throws Exception {
        var process = start("pause");
        try {
            var reader = process.inputReader();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!reader.ready() && process.isAlive() && System.nanoTime() < until) {
                Thread.sleep(20);
            }
            assertTrue(reader.ready());
            assertEquals("locked", reader.readLine());
            assertEquals(PUBLISH_BUSY, attempt());
            process.getOutputStream().write(1);
            process.getOutputStream().flush();
            assertTrue(process.waitFor(20, TimeUnit.SECONDS));
            assertEquals(0, process.exitValue());
            assertEquals(ALREADY_SIMULATED, attempt());
        } finally {
            process.destroyForcibly();
        }
    }
}
