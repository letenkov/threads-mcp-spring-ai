package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.service.DesktopFixture;
import ru.letenkov.threadsmcp.service.DesktopPublishing;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_PUBLISHED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CANCELLED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONTAINER_FAILED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.CONTAINER_NOT_READY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_ARGUMENT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_FOUND;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_OUTCOME_UNKNOWN;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.RATE_LIMITED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.TARGET_CHANGED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.TARGET_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.TEXT_TOO_LONG;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;

@EnabledOnOs({OS.LINUX, OS.MAC})
class DesktopPublishingTest {
    private static final String TEXT = "private-marker 👋\n**literal**";
    private static final String OWNER = "threads.user-id=42\n";
    private static final Clock NOW = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);
    private final List<String> posts = new ArrayList<>();
    private Path config;
    private Path file;
    private Path dir;
    private String mode = "normal";
    private TokenState token = token();
    private int reads;
    private int statusReads;
    private int pending;
    private final CountDownLatch firstRead = new CountDownLatch(1);
    private static final String BOTH = OWNER + "threads.publish-enabled=true\nthreads.reply-enabled=true\n";
    private static final Set<String> SCOPES =
            Set.of("threads_basic", "threads_content_publish", "threads_manage_replies", "threads_read_replies");
    private static final String COMMENT =
            """
            {"id":"73","username":"reader","text":"Original","is_reply":true,
             "root_post":{"id":"42"},"replied_to":{"id":"51"}}""";
    private String targetJson = COMMENT;
    private int targetReads;

    private void enableReplies(Set<String> scopes) throws IOException {
        Files.writeString(config, BOTH);
        token = new TokenState("fixture-secret", TokenState.Kind.LONG, null, null, null, scopes);
    }

    private TokenState token() {
        return new TokenState(
                "fixture-secret",
                TokenState.Kind.LONG,
                null,
                null,
                null,
                Set.of("threads_basic", "threads_content_publish"));
    }

    @BeforeEach
    void setup(@TempDir Path temp) throws Exception {
        dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = dir.resolve("publish.json");
        config = Files.createFile(dir.resolve("config.properties"), TokenFile.privateMode());
        Files.writeString(config, OWNER + "threads.publish-enabled=true\n");
    }

    private DesktopPublishing service(Clock clock) throws IOException {
        var builder = RestClient.builder();
        var mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(manyTimes(), anything()).andRespond(request -> {
            String path = request.getURI().getPath().substring("/v1.0/".length());
            String json;
            if (mode.equals("profile-before-create") && path.equals("me") && reads == 2) {
                return withStatus(HttpStatus.FORBIDDEN).createResponse(request);
            }
            if (mode.equals("error:" + path)) {
                if (request.getMethod().name().equals("POST")) {
                    posts.add(path);
                }
                return withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                        .body("{\"error\":{\"code\":2,\"message\":\"private-marker\"}}")
                        .createResponse(request);
            }
            if (mode.equals("bad-json") && path.equals("me")) {
                return withSuccess("private-marker", MediaType.APPLICATION_JSON).createResponse(request);
            }
            if (request.getMethod().name().equals("POST")) {
                posts.add(path);
                boolean create = path.equals("me/threads");
                if (!create) {
                    assertEquals("me/threads_publish", path);
                }
                if (mode.equals(create ? "lost-create" : "lost-publish")) {
                    throw new HttpTimeoutException("fixture-secret");
                }
                if (mode.equals("429")) {
                    return withStatus(HttpStatus.TOO_MANY_REQUESTS).createResponse(request);
                }
                if (mode.equals("503")) {
                    return withStatus(HttpStatus.SERVICE_UNAVAILABLE).createResponse(request);
                }
                if (!create && mode.equals("save-error")) {
                    Files.writeString(file, "{}");
                }
                json = create ? "{\"id\":\"7001\"}" : "{\"id\":\"8001\"}";
            } else {
                reads++;
                switch (path) {
                    case "me" -> json = mode.equals("renamed") && !posts.isEmpty()
                            ? "{\"id\":\"42\",\"username\":\"changed\"}"
                            : "{\"id\":\"" + (mode.equals("owner") ? "43" : "42") + "\",\"username\":\"test\"}";
                    case "73" -> {
                        assertEquals(
                                "fields=id,username,text,is_reply,root_post,replied_to",
                                request.getURI().getQuery());
                        targetReads++;
                        if (mode.equals("deleted")) {
                            return withStatus(HttpStatus.NOT_FOUND).createResponse(request);
                        }
                        if (mode.equals("forbidden")) {
                            return withStatus(HttpStatus.FORBIDDEN).createResponse(request);
                        }
                        json = targetJson;
                    }
                    case "7001" -> {
                        assertEquals("GET", request.getMethod().name());
                        assertEquals("fields=status", request.getURI().getQuery());
                        statusReads++;
                        firstRead.countDown();
                        if (statusReads <= pending) {
                            json = "{\"status\":\"IN_PROGRESS\"}";
                            break;
                        }
                        if (mode.equals("late-change")) {
                            targetJson = COMMENT.replace("Original", "edited");
                        }
                        if (mode.equals("late-revoke")) {
                            Files.writeString(config, OWNER + "threads.publish-enabled=true\n");
                        }
                        if (mode.equals("rotate")) {
                            token = token();
                        }
                        if (mode.equals("revoke")) {
                            Files.writeString(config, OWNER);
                        }
                        String status = mode.matches("[A-Z_]+") ? mode : "FINISHED";
                        json = "{\"status\":\"" + status + "\"}";
                    }
                    case "8001" -> {
                        if (mode.equals("denied-link")) {
                            return withStatus(HttpStatus.FORBIDDEN).createResponse(request);
                        }
                        if (mode.equals("readback")) {
                            throw new HttpTimeoutException("lost");
                        }
                        json = "{\"id\":\"8001\"}";
                    }
                    default -> throw new AssertionError(path);
                }
            }
            return withSuccess(json, MediaType.APPLICATION_JSON).createResponse(request);
        });
        var client = ManagedFixture.sharedClient("42", clock, () -> token, builder.build());
        return DesktopFixture.bind(client, DesktopImport.permissions(dir, "42"), new PublishJournal(dir, clock));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "none",
                "threads_basic",
                "threads_content_publish",
                "threads_read_replies",
                "threads_manage_replies"
            })
    void unknownOrIncompleteScopesStopBeforeConfirmation(String missing) throws Exception {
        var scopes = new HashSet<>(SCOPES);
        scopes.remove(missing);
        enableReplies(missing.equals("none") ? null : scopes);
        var service = service(NOW);
        var failure = assertThrows(Failure.class, () -> service.reply("73", TEXT, (u, target, t) -> fail()));
        assertEquals(PERMISSION_DENIED, failure.problem.code());
        assertEquals(0, targetReads);
        assertTrue(posts.isEmpty());
    }

    @Test
    void changedUsernameAfterContainerCreationStopsPublishing() throws Exception {
        mode = "renamed";
        var result = service(NOW).create(TEXT, (user, target, text) -> true);
        assertEquals(PERMISSION_DENIED, result.code());
        assertEquals(List.of("me/threads"), posts);
    }

    @Test
    void postsRequireVerifiedPublishScopeBeforeConfirmation() throws Exception {
        var service = service(NOW);
        for (String missing : List.of("none", "threads_basic", "threads_content_publish")) {
            var scopes = new HashSet<>(SCOPES);
            scopes.remove(missing);
            token = new TokenState(
                    "fixture-secret", TokenState.Kind.LONG, null, null, null, missing.equals("none") ? null : scopes);
            assertEquals(
                    PERMISSION_DENIED,
                    assertThrows(Failure.class, () -> service.create(TEXT, (u, target, t) -> fail()))
                            .problem
                            .code());
        }
        assertTrue(posts.isEmpty());
    }

    @Test
    void noReplyPermissionOrInvalidId() throws Exception {
        var postOnly = service(NOW);
        assertEquals(
                WRITE_DISABLED,
                assertThrows(Failure.class, () -> postOnly.reply("73", TEXT, (u, target, t) -> fail()))
                        .problem
                        .code());
        enableReplies(SCOPES);
        var service = service(NOW);
        for (String id : new String[] {null, "", "../42", "73?target=42", "1".repeat(33)}) {
            assertEquals(
                    INVALID_ARGUMENT,
                    assertThrows(Failure.class, () -> service.reply(id, TEXT, (u, target, t) -> fail()))
                            .problem
                            .code());
        }
        assertEquals(0, reads);
        assertTrue(posts.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "id",
                "username",
                "text",
                "is_reply",
                "root_post",
                "replied_to",
                "false",
                "self",
                "bidi",
                "string"
            })
    void incompleteOrContradictoryTargetIsNeverShown(String change) throws Exception {
        enableReplies(SCOPES);
        targetJson = switch (change) {
            case "false" -> COMMENT.replace("true", "false");
            case "self" -> COMMENT.replace("51", "73");
            case "bidi" -> COMMENT.replace("Original", "abc\u202E");
            case "string" -> COMMENT.replace("true", "\"true\"");
            default -> COMMENT.replace("\"" + change + "\"", "\"missing\"");
        };
        var service = service(NOW);
        var failure = assertThrows(Failure.class, () -> service.reply("73", TEXT, (u, target, t) -> fail()));
        assertEquals(TARGET_UNAVAILABLE, failure.problem.code());
        assertTrue(posts.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"author", "body", "root", "parent", "id", "type", "deleted", "forbidden", "revoked"})
    void recheckAfterConfirmation(String change) throws Exception {
        enableReplies(SCOPES);
        var service = service(NOW);
        var failure = assertThrows(
                Failure.class,
                () -> service.reply("73", TEXT, (user, target, body) -> {
                    assertEquals("reader", target.username());
                    assertEquals("42", target.rootId());
                    assertEquals("51", target.parentId());
                    assertEquals("73", target.id());
                    assertEquals(TEXT, body);
                    switch (change) {
                        case "author" -> targetJson = COMMENT.replace("reader", "other");
                        case "body" -> targetJson = COMMENT.replace("Original", "edited");
                        case "root" -> targetJson = COMMENT.replace("42", "44");
                        case "parent" -> targetJson = COMMENT.replace("51", "52");
                        case "id" -> targetJson = COMMENT.replace("73", "74");
                        case "type" -> targetJson =
                                """
                        {"id":"73","username":"reader","text":"Original","is_reply":false}""";
                        case "revoked" -> assertDoesNotThrow(
                                () -> Files.writeString(config, OWNER + "threads.publish-enabled=true\n"));
                        default -> mode = change;
                    }
                    return true;
                }));
        assertEquals(
                switch (change) {
                    case "deleted" -> NOT_FOUND;
                    case "forbidden" -> PERMISSION_DENIED;
                    case "revoked" -> WRITE_DISABLED;
                    case "id" -> TARGET_UNAVAILABLE;
                    default -> TARGET_CHANGED;
                },
                failure.problem.code());
        assertFalse(failure.problem.retryable());
        assertTrue(posts.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"late-change", "late-revoke", "lost-create", "lost-publish", "readback", "denied-link"})
    void replyOutcomeAndNoAutomaticRetry(String scenario) throws Exception {
        enableReplies(SCOPES);
        mode = scenario;
        var result = service(NOW).reply("73", TEXT, (u, target, t) -> true);
        assertNull(result.permalink());
        if (mode.equals("readback") || mode.equals("denied-link")) {
            assertEquals("8001", result.postId());
            assertNull(result.code());
        } else if (mode.startsWith("late")) {
            assertEquals(mode.equals("late-change") ? TARGET_CHANGED : WRITE_DISABLED, result.code());
        } else {
            assertEquals(PUBLISH_OUTCOME_UNKNOWN, result.code());
            var repeated = service(NOW).reply("73", TEXT, (u, target, t) -> fail());
            assertEquals(result.operationId(), repeated.operationId());
            assertEquals(PUBLISH_OUTCOME_UNKNOWN, repeated.code());
        }
        assertEquals(
                mode.equals("readback") || mode.equals("denied-link") || mode.equals("lost-publish")
                        ? List.of("me/threads", "me/threads_publish")
                        : List.of("me/threads"),
                posts);
        assertFalse(Files.readString(file).contains("Original"));
    }

    @Test
    void postAndReplyUseDifferentKeysAndRespectTheSameWindow() throws Exception {
        enableReplies(SCOPES);
        assertNull(post().code());
        var first = service(NOW).reply("73", TEXT, (user, target, body) -> true);
        assertNull(first.code());
        var later = service(Clock.offset(NOW, Duration.ofHours(23)));
        assertEquals(
                ALREADY_PUBLISHED,
                later.reply("73", TEXT, (u, target, t) -> fail()).code());
        var nextDay = service(Clock.offset(NOW, Duration.ofHours(24)));
        assertNull(nextDay.reply("73", TEXT, (u, target, t) -> true).code());
        assertEquals(6, posts.size());
    }

    private DesktopPublishing.Result post() throws Exception {
        return service(NOW).create(TEXT, (user, target, body) -> TEXT.equals(body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"lost-create", "lost-publish", "503", "PUBLISHED", "UNEXPECTED"})
    void ambiguitySurvivesRestartAndTime(String scenario) throws Exception {
        mode = scenario;
        var result = post();
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, result.code());
        assertFalse(result.retryable());
        assertNotNull(result.operationId());
        if (scenario.startsWith("lost-")) {
            assertNull(result.diagnostic().httpStatus());
            assertNull(result.diagnostic().apiErrorCode());
        }
        var repeat = service(Clock.offset(NOW, Duration.ofDays(30))).create(TEXT, (u, target, t) -> fail());
        assertEquals(result.operationId(), repeat.operationId());
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, repeat.code());
        assertEquals(
                scenario.equals("lost-publish") ? List.of("me/threads", "me/threads_publish") : List.of("me/threads"),
                posts);
        String data = Files.readString(file);
        assertFalse(data.contains("private-marker") || data.contains("fixture-secret") || data.contains("test"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rotate", "revoke", "429", "ERROR", "EXPIRED", "IN_PROGRESS"})
    void stopsAfterCreating(String scenario) throws Exception {
        mode = scenario;
        var result = post();
        assertEquals(
                switch (scenario) {
                    case "rotate" -> NOT_AUTHORIZED;
                    case "revoke" -> WRITE_DISABLED;
                    case "429" -> RATE_LIMITED;
                    case "IN_PROGRESS" -> CONTAINER_NOT_READY;
                    default -> CONTAINER_FAILED;
                },
                result.code());
        assertFalse(result.retryable());
        assertEquals(List.of("me/threads"), posts);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void pendingThenReadyPollsOnlyTheSameContainer(boolean reply) throws Exception {
        enableReplies(SCOPES);
        pending = 2;
        var result = reply ? service(NOW).reply("73", TEXT, (u, target, t) -> true) : post();
        assertNull(result.code());
        assertEquals("8001", result.postId());
        assertEquals(3, statusReads);
        assertEquals(List.of("me/threads", "me/threads_publish"), posts);
        assertEquals(reply ? 3 : 0, targetReads);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ERROR", "EXPIRED", "late-change", "late-revoke"})
    void pendingDoesNotBypassTerminalStatusOrReplyGuards(String scenario) throws Exception {
        enableReplies(SCOPES);
        pending = 1;
        mode = scenario;
        var result = service(NOW).reply("73", TEXT, (u, target, t) -> true);
        assertEquals(
                switch (scenario) {
                    case "late-change" -> TARGET_CHANGED;
                    case "late-revoke" -> WRITE_DISABLED;
                    default -> CONTAINER_FAILED;
                },
                result.code());
        assertEquals(2, statusReads);
        assertEquals(List.of("me/threads"), posts);
    }

    @Test
    void interruptedWaitCancelsWithoutPublishing() throws Exception {
        mode = "IN_PROGRESS";
        var service = service(NOW);
        var call = new FutureTask<>(() -> {
            var result = service.create(TEXT, (user, target, body) -> true);
            assertTrue(Thread.currentThread().isInterrupted());
            return result;
        });
        var caller = Thread.startVirtualThread(call);
        assertTrue(firstRead.await(3, TimeUnit.SECONDS));
        caller.interrupt();
        assertEquals(CANCELLED, call.get(3, TimeUnit.SECONDS).code());
        assertEquals(List.of("me/threads"), posts);
        assertFalse(Files.readString(file).contains("7001"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"bad-json", "error:me"})
    void profileDiagnosticStopsBeforeConfirmation(String scenario) throws Exception {
        mode = scenario;
        var failure = assertThrows(Failure.class, () -> service(NOW).create(TEXT, (u, t, b) -> fail()));
        assertEquals(UPSTREAM_ERROR, failure.problem.code());
        assertFalse(failure.problem.retryable());
        assertEquals("FETCH_PROFILE", failure.diagnostic.stage().name());
        assertEquals(mode.equals("bad-json") ? 200 : 503, failure.diagnostic.httpStatus());
        assertEquals(mode.equals("bad-json") ? null : 2, failure.diagnostic.apiErrorCode());
        assertTrue(posts.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "me/threads,CREATE_CONTAINER,1",
        "7001,CHECK_CONTAINER_STATUS,1",
        "me/threads_publish,PUBLISH_CONTAINER,2"
    })
    void uncertaintyRetainsSafeDiagnosticWithoutRetry(String path, String stage, int requests) throws Exception {
        mode = "error:" + path;
        var result = post();
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, result.code());
        assertFalse(result.retryable());
        var json = tools.jackson.databind.json.JsonMapper.shared().valueToTree(result);
        assertEquals(stage, json.path("stage").asString());
        assertEquals(503, json.path("httpStatus").asInt());
        assertEquals(2, json.path("apiErrorCode").asInt());
        assertFalse(json.toString().contains("private-marker"));
        assertEquals(requests, posts.size());
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, post().code());
        assertEquals(requests, posts.size());
    }

    @Test
    void nestedOwnerCheckKeepsProfileStageBeforeCreate() throws Exception {
        mode = "profile-before-create";
        var result = post();
        assertEquals(PERMISSION_DENIED, result.code());
        assertEquals("FETCH_PROFILE", result.diagnostic().stage().name());
        assertEquals(403, result.diagnostic().httpStatus());
        assertNull(result.diagnostic().apiErrorCode());
        assertTrue(posts.isEmpty());
    }

    @Test
    void ownerAndGenerationCheckedBeforeSending() throws Exception {
        mode = "owner";
        assertEquals(
                PERMISSION_DENIED,
                assertThrows(Failure.class, this::post).problem.code());
        mode = "normal";
        var service = service(NOW);
        assertEquals(
                NOT_AUTHORIZED,
                assertThrows(
                                Failure.class,
                                () -> service.create(TEXT, (u, target, t) -> {
                                    token = token();
                                    return true;
                                }))
                        .problem
                        .code());
        assertTrue(posts.isEmpty());
    }

    @Test
    void invalidTextNeverLoadsProfile() throws Exception {
        var service = service(NOW);
        for (String invalid : List.of("   ", "a".repeat(501), "👋".repeat(126), "\uD800")) {
            assertEquals(
                    invalid.isBlank() || invalid.equals("\uD800") ? INVALID_ARGUMENT : TEXT_TOO_LONG,
                    assertThrows(Failure.class, () -> service.create(invalid, (u, target, t) -> fail()))
                            .problem
                            .code());
        }
        assertEquals(0, reads);
        assertTrue(posts.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"normal", "readback"})
    void successWithoutLinkAndWindowBoundary(String scenario) throws Exception {
        mode = scenario;
        var result = post();
        assertNull(result.code());
        assertEquals("8001", result.postId());
        assertNull(result.permalink());
        var day = Duration.ofHours(24);
        var duplicate = service(Clock.offset(NOW, day.minusSeconds(1))).create(TEXT, (u, target, t) -> fail());
        assertEquals(ALREADY_PUBLISHED, duplicate.code());
        assertEquals(NOW.instant().plus(day), duplicate.repeatAfter());
        assertNull(service(NOW).create(TEXT + " ", (u, target, t) -> true).code());
        assertNull(service(Clock.offset(NOW, day))
                .create(TEXT, (u, target, t) -> true)
                .code());
        assertEquals(6, posts.size());
    }

    @Test
    void failedCommitReportsKnownIdAndStopsNextWrite() throws Exception {
        mode = "save-error";
        var result = post();
        assertEquals(PUBLISH_STATE_UNAVAILABLE, result.code());
        assertEquals("8001", result.postId());
        assertEquals(
                PUBLISH_STATE_UNAVAILABLE,
                assertThrows(Failure.class, this::post).problem.code());
        assertEquals(2, posts.size());
    }

    @Test
    void manualResolutionNeverPosts() throws Exception {
        mode = "lost-publish";
        var result = post();
        var journal = new PublishJournal(dir, NOW);
        var entry = journal.locked(s -> s.byId(result.operationId()));
        assertThrows(Failure.class, () -> PublishMaintenance.reconcile(journal, entry, "FOUND x"));
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, post().code());
        PublishMaintenance.reconcile(journal, entry, "FOUND 88");
        assertThrows(Failure.class, () -> PublishMaintenance.reconcile(journal, entry, "NOT_SENT"));
        assertEquals("88", post().postId());
        assertEquals(2, posts.size());
    }
}
