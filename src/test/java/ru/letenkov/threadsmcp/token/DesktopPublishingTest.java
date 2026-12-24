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
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ManagedFixture;
import ru.letenkov.threadsmcp.service.DesktopFixture;
import ru.letenkov.threadsmcp.service.DesktopPublishing;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.*;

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

    private TokenState token() {
        return new TokenState("fixture-secret", TokenState.Kind.LONG, null, null, null, null);
    }

    @BeforeEach void setup(@TempDir Path temp) throws Exception {
        dir = Files.createDirectory(temp.toRealPath().resolve("private"),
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
            if (request.getMethod().name().equals("POST")) {
                posts.add(path);
                boolean create = path.equals("me/threads");
                if (!create) assertEquals("me/threads_publish", path);
                if (mode.equals(create ? "lost-create" : "lost-publish")) throw new HttpTimeoutException("fixture-secret");
                if (mode.equals("429")) return withStatus(HttpStatus.TOO_MANY_REQUESTS).createResponse(request);
                if (mode.equals("503")) return withStatus(HttpStatus.SERVICE_UNAVAILABLE).createResponse(request);
                if (!create && mode.equals("save-error")) Files.writeString(file, "{}");
                json = create ? "{\"id\":\"7001\"}" : "{\"id\":\"8001\"}";
            } else {
                reads++;
                switch (path) {
                    case "me" -> json = "{\"id\":\"" + (mode.equals("owner") ? "43" : "42") + "\",\"username\":\"test\"}";
                    case "7001" -> {
                        if (mode.equals("rotate")) token = token();
                        if (mode.equals("revoke")) Files.writeString(config, OWNER);
                        String status = mode.matches("[A-Z_]+") ? mode : "FINISHED";
                        json = "{\"status\":\"" + status + "\"}";
                    }
                    case "8001" -> {
                        if (mode.equals("readback")) throw new HttpTimeoutException("lost");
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

    private DesktopPublishing.Result post() throws Exception {
        return service(NOW).create(TEXT, (user, body) -> TEXT.equals(body));
    }

    @ParameterizedTest
    @ValueSource(strings = {"lost-create", "lost-publish", "503", "PUBLISHED", "UNEXPECTED"})
    void ambiguitySurvivesRestartAndTime(String scenario) throws Exception {
        mode = scenario;
        var result = post();
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, result.code());
        assertFalse(result.retryable());
        assertNotNull(result.operationId());
        var repeat = service(Clock.offset(NOW, Duration.ofDays(30))).create(TEXT, (u, t) -> fail());
        assertEquals(result.operationId(), repeat.operationId());
        assertEquals(PUBLISH_OUTCOME_UNKNOWN, repeat.code());
        assertEquals(scenario.equals("lost-publish") ? List.of("me/threads", "me/threads_publish")
                : List.of("me/threads"), posts);
        String data = Files.readString(file);
        assertFalse(data.contains("private-marker") || data.contains("fixture-secret") || data.contains("test"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"rotate", "revoke", "429", "ERROR", "EXPIRED", "IN_PROGRESS"})
    void stopsAfterCreating(String scenario) throws Exception {
        mode = scenario;
        var result = post();
        assertEquals(switch (scenario) {
            case "rotate" -> NOT_AUTHORIZED;
            case "revoke" -> WRITE_DISABLED;
            case "429" -> RATE_LIMITED;
            case "IN_PROGRESS" -> CONTAINER_NOT_READY;
            default -> CONTAINER_FAILED;
        }, result.code());
        assertFalse(result.retryable());
        assertEquals(List.of("me/threads"), posts);
    }

    @Test void ownerAndGenerationCheckedBeforeSending() throws Exception {
        mode = "owner";
        assertEquals(PERMISSION_DENIED, assertThrows(Failure.class, this::post).problem.code());
        mode = "normal";
        var service = service(NOW);
        assertEquals(NOT_AUTHORIZED, assertThrows(Failure.class,
                () -> service.create(TEXT, (u, t) -> { token = token(); return true; })).problem.code());
        assertTrue(posts.isEmpty());
    }

    @Test void invalidTextNeverLoadsProfile() throws Exception {
        var service = service(NOW);
        for (String invalid : List.of("   ", "a".repeat(501), "👋".repeat(126), "\uD800")) {
            assertEquals(INVALID_ARGUMENT, assertThrows(Failure.class,
                    () -> service.create(invalid, (u,t) -> fail())).problem.code());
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
        var duplicate = service(Clock.offset(NOW, day.minusSeconds(1))).create(TEXT, (u,t) -> fail());
        assertEquals(ALREADY_PUBLISHED, duplicate.code());
        assertEquals(NOW.instant().plus(day), duplicate.repeatAfter());
        assertNull(service(NOW).create(TEXT + " ", (u,t) -> true).code());
        assertNull(service(Clock.offset(NOW, day)).create(TEXT, (u,t) -> true).code());
        assertEquals(6, posts.size());
    }

    @Test void failedCommitReportsKnownIdAndStopsNextWrite() throws Exception {
        mode = "save-error";
        var result = post();
        assertEquals(PUBLISH_STATE_UNAVAILABLE, result.code());
        assertEquals("8001", result.postId());
        assertEquals(PUBLISH_STATE_UNAVAILABLE, assertThrows(Failure.class, this::post).problem.code());
        assertEquals(2, posts.size());
    }

    @Test void manualResolutionNeverPosts() throws Exception {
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
