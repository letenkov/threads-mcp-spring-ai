package ru.letenkov.threadsmcp.client;

import java.net.URLEncoder;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import ru.letenkov.threadsmcp.token.ImageJournal;
import ru.letenkov.threadsmcp.token.ImageJournal.Phase;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ImageExchange.Key;
import static ru.letenkov.threadsmcp.client.ImageExchange.Request;
import static ru.letenkov.threadsmcp.client.ImageExchange.Response;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.CREATE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.DELETE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.MEDIA;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.PAGE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.PHOTO;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.POST;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.PROFILE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.PUBLISH;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.SOURCE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.STATUS;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.UPLOAD;
import static ru.letenkov.threadsmcp.client.ImagePublication.Cleanup;
import static ru.letenkov.threadsmcp.client.ImagePublication.Outcome;
import static ru.letenkov.threadsmcp.client.ImagePublication.Result;
import static ru.letenkov.threadsmcp.client.ImagePublication.Stage;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.Grant;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.IP;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.PAGE_SCOPES;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.PHOTO_URL;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.THREADS_SCOPES;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.THREAD_URL;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.json;

class ImagePublicationTest {
    private static final String TEXT = "Caption + ?&=\n🌿";
    // Transport sentinel only. The decoder tests use real PNG and JPEG files.
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10, 42};
    private final SimulatedMeta server = new SimulatedMeta("73", "42", TEXT, PNG, 4, 2);
    private final List<Request> calls = new ArrayList<>();
    private BiFunction<Request, Response, Response> modify = (r, response) -> response;
    private List<String> addresses = List.of(IP);
    private long time;
    private boolean revoked;
    private java.util.function.Consumer<Request> beforeDispatch = request -> {};
    private Runnable pause = () -> {};
    private final ImageExchange wire = new ImageExchange() {
        public List<String> resolve(String host) {
            return addresses;
        }

        public void pause() {
            pause.run();
        }

        public Response exchange(Request r) {
            beforeDispatch.accept(r);
            calls.add(r);
            return modify.apply(r, server.exchange(r));
        }
    };
    private final ImagePublication flow = new ImagePublication(
            wire,
            "73",
            "42",
            () -> {
                if (revoked) {
                    throw new IllegalStateException();
                }
            },
            () -> time);

    @TempDir
    Path temp;

    private ImageJournal journal;

    @BeforeEach
    void setup() throws Exception {
        journal = new ImageJournal(temp.toRealPath(), Clock.systemUTC());
    }

    private ThreadsApiClient.ImageConnection checkConnection() {
        var result = ThreadsApiClient.checkIdentities(new ImageApi(wire, "73", "42", () -> {}));
        assertTrue(calls.stream().allMatch(r -> r.method().equals("GET") && r.body() == null));
        assertFalse(java.nio.file.Files.exists(temp.resolve("image-publication.json")));
        return result;
    }

    @Test
    void connectionUsesOnlyTwoIdentityReads() {
        var result = checkConnection();
        assertEquals(List.of(PROFILE, PAGE), calls.stream().map(Request::step).toList());
        assertTrue(result.threadsVerified() && result.pageVerified());
        assertEquals("IDENTITIES_VERIFIED", result.code());
        assertNull(result.diagnostic());
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"PAGE", "PROFILE"})
    void onlyNumericGraphDiagnosticsReachTheClient(Step step) {
        var response = json(Map.of("error", Map.of("code", 190, "message", "secret-value", "trace", "private-data")));
        replace(step, new Response(400, "application/json", response.body(), null));
        var result = checkConnection();
        assertEquals(
                step == PROFILE ? List.of(PROFILE) : List.of(PROFILE, PAGE),
                calls.stream().map(Request::step).toList());
        assertEquals(step == PAGE, result.threadsVerified());
        assertFalse(result.pageVerified());
        assertEquals("IDENTITY_CHECK_FAILED", result.code());
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.GRAPH_ERROR, 400, 190), result.diagnostic());
        String output = tools.jackson.databind.json.JsonMapper.shared().writeValueAsString(result);
        assertFalse(output.contains("secret-value") || output.contains("private-data"));
        calls.clear();
        var stopped = run();
        assertEquals(result.stage(), stopped.stage());
        assertEquals(result.diagnostic(), stopped.diagnostic());
        assertEquals(Outcome.NOT_STARTED, stopped.publication());
        assertEquals(0, count(UPLOAD));
    }

    @Test
    void malformedPageResponseHasNoInventedApiCode() {
        replace(PAGE, new Response(503, "text/html", "sensitive".getBytes(UTF_8), null));
        var result = checkConnection();
        assertEquals(Stage.FACEBOOK_PAGE, result.stage());
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.HTTP_ERROR, 503, null), result.diagnostic());
    }

    @Test
    void networkFailureHasNoInventedHttpStatus() {
        modify = (r, response) -> {
            throw ImageDiagnostic.stop(ImageDiagnostic.Reason.TLS_BEFORE_SEND);
        };
        var result = checkConnection();
        assertEquals(Stage.THREADS_PROFILE, result.stage());
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.TLS_BEFORE_SEND, null, null), result.diagnostic());
    }

    private Result run() {
        var result = flow.execute(journal, PNG, 4, 2, TEXT, b -> Arrays.equals(PNG, b));
        for (var step : List.of(UPLOAD, CREATE, PUBLISH, DELETE)) {
            assertTrue(count(step) <= 1);
        }
        assertFalse((calls.toString() + result).contains("sig="));
        assertFalse((calls.toString() + result).contains("Caption"));
        return result;
    }

    private long count(Step step) {
        return calls.stream().filter(r -> r.step() == step).count();
    }

    private Request first(Step step) {
        return calls.stream().filter(r -> r.step() == step).findFirst().orElseThrow();
    }

    private void replace(Step step, Response response) {
        modify = (r, original) -> r.step() == step ? response : original;
    }

    @Test
    void exactRequestsAndOneUse() {
        var result = run();
        var entry = journal.inspect().getFirst();
        assertEquals(Phase.COMPLETE, entry.phase());
        assertEquals(result.operationId(), entry.operationId());
        assertEquals("8301", entry.post());
        assertTrue(result.complete() && result.verified() && result.rechecked());
        assertEquals(Outcome.CONFIRMED, result.publication());
        assertEquals(Cleanup.CONFIRMED, result.cleanup());
        assertEquals(
                List.of(
                        PROFILE, PAGE, UPLOAD, PHOTO, SOURCE, PROFILE, CREATE, STATUS, PROFILE, PUBLISH, PROFILE, POST,
                        MEDIA, PAGE, PHOTO, DELETE, PROFILE, POST, MEDIA),
                calls.stream().map(Request::step).toList());
        for (var r : calls) {
            assertEquals(
                    switch (r.step()) {
                        case SOURCE, MEDIA -> Key.NONE;
                        case PAGE, UPLOAD, PHOTO, DELETE -> Key.PAGE;
                        default -> Key.THREADS;
                    },
                    r.key());
            assertEquals(
                    switch (r.step()) {
                        case UPLOAD, CREATE, PUBLISH -> "POST";
                        case DELETE -> "DELETE";
                        default -> "GET";
                    },
                    r.method());
            if (r.key() == Key.NONE) {
                assertNull(r.body());
                assertEquals(IP, r.address());
            } else {
                assertFalse(r.uri().toString().contains("sig="));
            }
        }
        assertEquals(
                "https://graph.facebook.com/v27.0/73/photos",
                first(UPLOAD).uri().toString());
        String upload = new String(first(UPLOAD).body(), UTF_8);
        assertTrue(upload.contains("name=\"published\"\r\n\r\nfalse"));
        assertTrue(upload.contains("name=\"temporary\"\r\n\r\ntrue"));
        assertTrue(upload.contains("name=\"source\"; filename=\"image.png\""));
        assertFalse(upload.contains(TEXT));
        assertEquals(
                "media_type=IMAGE&image_url=" + URLEncoder.encode(PHOTO_URL, UTF_8) + "&text="
                        + URLEncoder.encode(TEXT, UTF_8),
                new String(first(CREATE).body(), UTF_8));
        assertEquals(
                "https://graph.threads.net/v1.0/me/threads_publish",
                first(PUBLISH).uri().toString());
        assertEquals("/v27.0/8101", first(DELETE).uri().getPath());
        assertThrows(IllegalStateException.class, this::run);
    }

    @ParameterizedTest
    @ValueSource(strings = {"swapped", "revoked", "missingScope", "noTask", "expiredThreads", "threadsScope"})
    void invalidGrantsStopAtIdentity(String mode) {
        var fb = new Grant(
                Key.PAGE,
                !mode.equals("revoked"),
                mode.equals("missingScope") ? Set.of("pages_show_list") : PAGE_SCOPES,
                !mode.equals("noTask"));
        var threads = new Grant(
                Key.THREADS,
                !mode.equals("expiredThreads"),
                mode.equals("threadsScope") ? Set.of("threads_basic") : THREADS_SCOPES,
                false);
        var invalid = new SimulatedMeta(
                "73",
                "42",
                TEXT,
                PNG,
                4,
                2,
                mode.equals("swapped") ? threads : fb,
                mode.equals("swapped") ? fb : threads);
        modify = (r, response) -> invalid.exchange(r);
        assertEquals(
                Set.of("swapped", "expiredThreads", "threadsScope").contains(mode)
                        ? Stage.THREADS_PROFILE
                        : Stage.FACEBOOK_PAGE,
                run().stage());
        assertEquals(0, count(UPLOAD));
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"PAGE", "PROFILE"})
    void connectionStopsAtFirstWrongIdentity(Step step) {
        replace(step, json(Map.of("id", "9", "username", "other")));
        var result = checkConnection();
        assertEquals(
                step == PROFILE ? List.of(PROFILE) : List.of(PROFILE, PAGE),
                calls.stream().map(Request::step).toList());
        assertEquals(step == PROFILE ? Stage.THREADS_PROFILE : Stage.FACEBOOK_PAGE, result.stage());
        assertEquals(
                ImageDiagnostic.Reason.IDENTITY_MISMATCH, result.diagnostic().reason());
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"PAGE", "PROFILE"})
    void wrongIdentityBlocksUploadEvenAfterSuccessfulDiagnostic(Step step) {
        assertEquals("IDENTITIES_VERIFIED", checkConnection().code());
        calls.clear();
        replace(step, json(Map.of("id", "9", "username", "other")));
        var result = run();
        assertEquals(step == PROFILE ? Stage.THREADS_PROFILE : Stage.FACEBOOK_PAGE, result.stage());
        assertEquals(
                ImageDiagnostic.Reason.IDENTITY_MISMATCH, result.diagnostic().reason());
        assertEquals(200, result.diagnostic().httpStatus());
        assertEquals(0, count(UPLOAD));
    }

    @ParameterizedTest
    @ValueSource(strings = {"wrongId", "wrongPage", "noOwner"})
    void noDeletionByUntrustedId(String mode) {
        replace(
                PHOTO,
                json(Map.of(
                        "id",
                        mode.equals("wrongId") ? "11" : "8101",
                        "from",
                        mode.equals("noOwner") ? Map.of() : Map.of("id", mode.equals("wrongPage") ? "9" : "73"))));
        assertEquals(Cleanup.RETAINED, run().cleanup());
        assertEquals(0, count(SOURCE) + count(CREATE) + count(DELETE));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://a.fbcdn.net/x",
                "https://fbcdn.net/x",
                "https://a.fbcdn.net.bad/x",
                "https://ev il.fbcdn.net/x",
                "https://badfbcdn.net/x",
                "https://user@a.fbcdn.net/x",
                "https://a.fbcdn.net:443/x",
                "https://a.fbcdn.net:123/x",
                "https://a.fbcdn.net/x#y",
                "https://127.0.0.1/x",
                "https://a.cdninstagram.com/x"
            })
    void rejectSourceBeforeDownload(String url) {
        replace(
                PHOTO,
                json(Map.of(
                        "id",
                        "8101",
                        "from",
                        Map.of("id", "73"),
                        "images",
                        List.of(Map.of("width", 4, "height", 2, "source", url)))));
        assertEquals(ImageDiagnostic.Reason.CDN_URL_REJECTED, run().diagnostic().reason());
        assertEquals(0, count(SOURCE) + count(CREATE));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "0.0.0.0",
                "10.0.0.1",
                "127.0.0.1",
                "169.254.169.254",
                "192.168.1.1",
                "172.16.0.1",
                "100.64.0.1",
                "198.18.1.1",
                "224.0.0.1",
                "::1",
                "::ffff:127.0.0.1",
                "0177.0.0.1",
                "1.2.3.999",
                "203.0.113.1"
            })
    void rejectMixedDns(String address) {
        addresses = List.of(IP, address);
        assertEquals(ImageDiagnostic.Reason.ADDRESS_REJECTED, run().diagnostic().reason());
        assertEquals(0, count(SOURCE) + count(CREATE));
    }

    @Test
    void unsupportedProfileStopsBeforeContainerAndRetainsReasonAfterCleanup() {
        var result = flow.execute(journal, PNG, 4, 2, TEXT, bytes -> {
            throw ImageDiagnostic.rejectedImage(ImageDiagnostic.Reason.UNSUPPORTED_PROFILE);
        });
        assertEquals(Stage.SOURCE, result.stage());
        assertEquals(
                ImageDiagnostic.Reason.UNSUPPORTED_PROFILE, result.diagnostic().reason());
        assertEquals(Cleanup.CONFIRMED, result.cleanup());
        assertEquals(1, count(DELETE));
        assertEquals(0, count(CREATE) + count(PUBLISH));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void distinguishMissingMetadataFromWrongDimensions(boolean empty) {
        replace(
                PHOTO,
                json(Map.of(
                        "id",
                        "8101",
                        "from",
                        Map.of("id", "73"),
                        "images",
                        empty ? List.of() : List.of(Map.of("width", 5, "height", 2, "source", PHOTO_URL)))));
        var result = run();
        assertEquals(
                empty ? ImageDiagnostic.Reason.SOURCE_METADATA_INVALID : ImageDiagnostic.Reason.SOURCE_SIZE_UNAVAILABLE,
                result.diagnostic().reason());
        assertEquals(Cleanup.CONFIRMED, result.cleanup());
        assertEquals(0, count(SOURCE) + count(CREATE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"peer", "type", "size", "pixels"})
    void rejectUntrustedMedia(String kind) {
        byte[] changed = PNG.clone();
        changed[8]++;
        replace(
                SOURCE,
                new Response(
                        200,
                        kind.equals("type") ? "text/html" : "image/png",
                        kind.equals("size") ? new byte[8_000_001] : kind.equals("pixels") ? changed : PNG,
                        kind.equals("peer") ? "127.0.0.1" : IP));
        var result = run();
        assertEquals(Stage.SOURCE, result.stage());
        assertEquals(
                switch (kind) {
                    case "pixels" -> ImageDiagnostic.Reason.PIXELS_MISMATCH;
                    case "peer" -> ImageDiagnostic.Reason.CDN_PEER_MISMATCH;
                    default -> ImageDiagnostic.Reason.CDN_BODY_INVALID;
                },
                result.diagnostic().reason());
        assertEquals(Cleanup.CONFIRMED, result.cleanup());
        assertEquals(0, count(CREATE) + count(PUBLISH));
    }

    @ParameterizedTest
    @EnumSource(Step.class)
    void redirectsNeverFollowed(Step rejected) {
        replace(rejected, new Response(302, "text/plain", "https://bad/secret".getBytes(UTF_8), IP));
        assertFalse(run().complete());
        assertTrue(calls.stream().noneMatch(r -> "bad".equals(r.uri().getHost())));
        if (rejected.ordinal() < PUBLISH.ordinal()) {
            assertEquals(0, count(PUBLISH));
        }
        if (EnumSet.of(PUBLISH, POST, MEDIA).contains(rejected)) {
            assertEquals(0, count(DELETE));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"IN_PROGRESS", "ERROR", "EXPIRED", "PUBLISHED", "unexpected"})
    void onlyFinishedCanPublish(String status) {
        replace(STATUS, json(Map.of("id", "8201", "status", status)));
        var result = run();
        assertEquals(status.equals("IN_PROGRESS") ? 4 : 1, result.statusReads());
        assertEquals(0, count(PUBLISH));
        boolean terminal = status.equals("ERROR") || status.equals("EXPIRED");
        assertEquals(terminal ? 1 : 0, count(DELETE));
        if (terminal) {
            assertEquals(Phase.DISCARDED, journal.inspect().getFirst().phase());
        }
    }

    @Test
    void interruptedStatusWaitStopsBeforePublishing() {
        replace(STATUS, json(Map.of("id", "8201", "status", "IN_PROGRESS")));
        var transport = new LiveImageExchange("page", "threads", () -> {});
        pause = () -> {
            Thread.currentThread().interrupt();
            transport.pause();
        };

        Result result;
        try {
            result = run();
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }

        assertEquals(Stage.STATUS, result.stage());
        assertEquals(ImageDiagnostic.Reason.INTERRUPTED, result.diagnostic().reason());
        assertEquals(Outcome.NOT_STARTED, result.publication());
        assertEquals(1, count(STATUS));
        assertEquals(0, count(PUBLISH));
        assertEquals(0, count(DELETE));
        assertThrows(IllegalStateException.class, this::run);
    }

    @Test
    void onlyReadsRepeat() {
        modify = (r, response) -> r.step() == STATUS && count(STATUS) < 3
                ? json(Map.of("id", "8201", "status", "IN_PROGRESS"))
                : response;
        assertTrue(run().complete());
        assertEquals(3, count(STATUS));
    }

    @Test
    void lateFinishedNeverPublishes() {
        modify = (r, response) -> {
            if (r.step() == STATUS) {
                time = Duration.ofSeconds(30).toNanos();
            }
            return response;
        };
        assertEquals(Cleanup.RETAINED, run().cleanup());
        assertEquals(0, count(PUBLISH) + count(DELETE));
    }

    @Test
    void revocationStopsBeforePublish() {
        modify = (r, response) -> {
            if (r.step() == PROFILE && count(PROFILE) == 3) {
                revoked = true;
            }
            return response;
        };
        assertFalse(run().complete());
        assertEquals(0, count(PUBLISH) + count(DELETE));
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"UPLOAD", "CREATE", "PUBLISH", "DELETE"})
    void lostWriteResponse(Step lost) {
        modify = (r, response) -> {
            if (r.step() == lost) {
                throw new IllegalStateException("sig=secret /private/path");
            }
            return response;
        };
        var result = run();
        assertFalse(result.complete());
        assertEquals(1, count(lost));
        if (lost == PUBLISH) {
            assertEquals(Outcome.UNKNOWN, result.publication());
            assertEquals(0, count(DELETE));
        }
        if (lost == CREATE) {
            assertEquals(0, count(PUBLISH) + count(DELETE));
        }
        var entry = journal.inspect().getFirst();
        assertEquals(
                switch (lost) {
                    case CREATE -> Phase.CREATING;
                    case UPLOAD -> Phase.UPLOADING;
                    case PUBLISH -> Phase.PUBLISHING;
                    case DELETE -> Phase.DELETING;
                    default -> throw new AssertionError();
                },
                entry.phase());
        if (lost == DELETE) {
            assertEquals("8301", entry.post());
        }
        if (lost == UPLOAD || lost == DELETE) {
            assertEquals(Cleanup.UNKNOWN, result.cleanup());
        }
        if (lost == DELETE) {
            assertTrue(result.verified() && !result.rechecked());
        }
    }

    @Test
    void badAuthorRetainsSource() {
        replace(
                POST,
                json(Map.of(
                        "id",
                        "8301",
                        "username",
                        "other",
                        "media_type",
                        "IMAGE",
                        "text",
                        TEXT,
                        "media_url",
                        THREAD_URL)));
        var result = run();
        assertEquals(Outcome.CONFIRMED, result.publication());
        assertFalse(result.verified());
        assertEquals(0, count(DELETE) + count(MEDIA));
    }

    @Test
    void ownershipChangesBeforeDelete() {
        modify = (r, response) -> r.step() == PHOTO && count(PHOTO) == 2
                ? json(Map.of("id", "8101", "from", Map.of("id", "9")))
                : response;
        assertEquals(Cleanup.RETAINED, run().cleanup());
        assertEquals(0, count(DELETE));
    }

    @Test
    void postDeletionCheckSeparate() {
        modify = (r, response) ->
                r.step() == MEDIA && count(MEDIA) == 2 ? new Response(404, "text/plain", null, null) : response;
        var result = run();
        assertEquals(Stage.RECHECK, result.stage());
        assertTrue(result.verified() && !result.rechecked());
        assertEquals(Cleanup.CONFIRMED, result.cleanup());
    }

    @ParameterizedTest
    @EnumSource(
            value = ImageDiagnostic.Reason.class,
            names = {"TLS_BEFORE_SEND", "TLS_EXCHANGE_FAILED", "TLS_RESPONSE_FAILED", "TLS_CLOSE_FAILED"})
    void tlsStopDuringCleanupNeverReplaysTheWrite(ImageDiagnostic.Reason reason) {
        modify = (r, response) -> {
            if (r.step() == DELETE) {
                throw ImageDiagnostic.stop(reason);
            }
            return response;
        };
        var result = run();
        assertEquals(reason, result.diagnostic().reason());
        assertEquals(Stage.CLEANUP, result.stage());
        assertEquals(Outcome.CONFIRMED, result.publication());
        assertEquals(Cleanup.UNKNOWN, result.cleanup());
        assertTrue(result.verified() && !result.rechecked());
        assertEquals(1, count(PUBLISH));
        assertEquals(1, count(DELETE));
        assertEquals(Phase.DELETING, journal.inspect().getFirst().phase());
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"PAGE", "PHOTO", "MEDIA"})
    void cleanupAndRecheckRecoverBeforeGetDispatch(Step step) {
        var attempts = new ArrayList<Request>();
        beforeDispatch = r -> {
            if (r.step() == step && count(step) == 1) {
                attempts.add(r);
                if (attempts.size() == 1) {
                    throw ImageDiagnostic.stop(ImageDiagnostic.Reason.TLS_BEFORE_SEND);
                }
            }
        };
        var result = run();
        assertTrue(result.complete() && result.verified() && result.rechecked());
        assertTrue(result.timing().retriedTls());
        assertEquals(2, attempts.size());
        assertSame(attempts.getFirst(), attempts.getLast());
        assertEquals(2, count(step));
        assertEquals(1, count(PUBLISH));
        assertEquals(1, count(DELETE));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void retryBudgetIsSharedEvenAfterSuccess(boolean sameRead) {
        var failed = new ArrayList<Step>();
        beforeDispatch = r -> {
            if (count(PUBLISH) == 1 && (r.step() == PAGE && (sameRead || failed.isEmpty()) || r.step() == PHOTO)) {
                failed.add(r.step());
                throw ImageDiagnostic.stop(ImageDiagnostic.Reason.TLS_BEFORE_SEND);
            }
        };
        var result = run();
        assertEquals(List.of(PAGE, sameRead ? PAGE : PHOTO), failed);
        assertEquals(Stage.CLEANUP, result.stage());
        assertEquals(Cleanup.RETAINED, result.cleanup());
        assertEquals(Phase.VERIFIED, journal.inspect().getFirst().phase());
        assertEquals(0, count(DELETE));
        assertEquals(ImageDiagnostic.Reason.TLS_BEFORE_SEND, result.diagnostic().reason());
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"UPLOAD", "CREATE", "PUBLISH", "DELETE"})
    void noSecondTlsSetupForWrites(Step step) {
        var attempts = new ArrayList<Step>();
        beforeDispatch = r -> {
            if (r.step() == step) {
                attempts.add(step);
                throw ImageDiagnostic.stop(ImageDiagnostic.Reason.TLS_BEFORE_SEND);
            }
        };
        assertEquals(ImageDiagnostic.Reason.TLS_BEFORE_SEND, run().diagnostic().reason());
        assertEquals(List.of(step), attempts);
        assertEquals(0, count(step));
    }

    @ParameterizedTest
    @EnumSource(
            value = ImageDiagnostic.Reason.class,
            names = {"TLS_EXCHANGE_FAILED", "TLS_RESPONSE_FAILED", "TLS_CLOSE_FAILED", "TIMEOUT", "ADDRESS_REJECTED"})
    void noOtherFailureRetriesGet(ImageDiagnostic.Reason reason) {
        modify = (r, response) -> {
            throw ImageDiagnostic.stop(reason);
        };
        assertEquals(reason, run().diagnostic().reason());
        assertEquals(1, calls.size());
    }

    @ParameterizedTest
    @ValueSource(strings = {"budget", "expires", "revoked"})
    void checkTimeAndPermissionsBeforeRetry(String scenario) {
        var attempts = new ArrayList<Step>();
        beforeDispatch = r -> {
            attempts.add(r.step());
            if (scenario.equals("budget")) {
                time = Duration.ofSeconds(29).toNanos();
            }
            throw ImageDiagnostic.stop(ImageDiagnostic.Reason.TLS_BEFORE_SEND);
        };
        pause = () -> {
            if (scenario.equals("budget")) {
                fail("pause cannot fit");
            }
            if (scenario.equals("expires")) {
                time = Duration.ofSeconds(30).toNanos();
            }
            if (scenario.equals("revoked")) {
                revoked = true;
            }
        };
        assertFalse(run().complete());
        assertEquals(List.of(PROFILE), attempts);
        assertTrue(calls.isEmpty());
    }

    @Test
    void confirmedPostHasIndependentVerificationCleanupAndRecheckWindows() {
        modify = (r, response) -> {
            time += Duration.ofSeconds(
                            switch (r.step()) {
                                case PUBLISH -> 2;
                                case DELETE -> 8;
                                case MEDIA -> 5;
                                default -> 3;
                            })
                    .toNanos();
            return response;
        };
        var result = run();
        assertTrue(result.complete(), result::toString);
        var timing = result.timing();
        assertEquals(65_000L, timing.elapsedMs());
        assertEquals(11_000L, timing.stageMs().get("VERIFY"));
        assertEquals(14_000L, timing.stageMs().get("CLEANUP"));
        assertEquals(11_000L, timing.stageMs().get("RECHECK"));
        assertEquals("MEDIA", timing.lastRequest());
        assertEquals(5_000L, timing.lastRequestMs());
        assertEquals(9_000L, timing.remainingAtRequestMs());
        assertFalse(timing.retriedTls());
    }

    @ParameterizedTest
    @EnumSource(
            value = Stage.class,
            names = {"VERIFY", "CLEANUP", "RECHECK"})
    void timeoutCannotStartNextStage(Stage expired) {
        modify = (r, response) -> {
            if (r.step() == MEDIA
                    && (expired == Stage.VERIFY && count(MEDIA) == 1
                            || expired == Stage.RECHECK && count(MEDIA) == 2)) {
                time += Duration.ofSeconds(15).toNanos();
            }
            if (expired == Stage.CLEANUP && r.step() == PHOTO && count(PHOTO) == 2) {
                time += Duration.ofSeconds(20).toNanos();
            }
            return response;
        };
        var result = run();
        assertEquals(expired, result.stage());
        assertEquals(ImageDiagnostic.Reason.BUDGET_TIMEOUT, result.diagnostic().reason());
        assertEquals(Outcome.CONFIRMED, result.publication());
        assertEquals(expired == Stage.RECHECK ? 1 : 0, count(DELETE));
        assertEquals(expired == Stage.RECHECK ? Cleanup.CONFIRMED : Cleanup.RETAINED, result.cleanup());
        assertFalse(result.rechecked());
        assertTrue(result.timing().stageMs().containsKey(expired.name()));
    }

    @Test
    void deleteTimeoutRecordsAttemptWithoutRetryOrInventingCleanup() {
        modify = (r, response) -> {
            if (r.step() == DELETE) {
                time += Duration.ofMillis(6000).toNanos();
                throw ImageDiagnostic.stop(ImageDiagnostic.Reason.EXCHANGE_TIMEOUT);
            }
            return response;
        };
        var result = run();
        assertEquals(Stage.CLEANUP, result.stage());
        assertEquals(Cleanup.UNKNOWN, result.cleanup());
        assertEquals(Phase.DELETING, journal.inspect().getFirst().phase());
        assertEquals(1, count(DELETE));
        assertEquals("DELETE", result.timing().lastRequest());
        assertEquals(20_000L, result.timing().remainingAtRequestMs());
        assertEquals(6_000L, result.timing().lastRequestMs());
        assertEquals(6_000L, result.timing().stageMs().get("CLEANUP"));
        assertFalse(result.timing().stageMs().containsKey("RECHECK"));
    }
}
