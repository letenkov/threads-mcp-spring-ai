package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.TestClock;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.TokenIssue;
import ru.letenkov.threadsmcp.client.TrendingTopicsClient.Response;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.AppAccessToken;
import ru.letenkov.threadsmcp.token.FileTokenStore;
import ru.letenkov.threadsmcp.token.ManagedTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;
import ru.letenkov.threadsmcp.token.TrendCredentialFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

@EnabledOnOs({OS.LINUX, OS.MAC})
class TrendingTopicsIsolationTest {
    private static final String USER = "synthetic-user";
    private static final String PROFILE = "id,username,name,threads_biography,threads_profile_picture_url";
    private static final Response EMPTY = new Response(200, null, "{\"trends\":[]}");
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer server =
            MockRestServiceServer.bindTo(builder).build();
    private final AtomicInteger sends = new AtomicInteger();
    private Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final TestClock clock = new TestClock(() -> now);
    private Path file;
    private AppAccessToken app;

    @BeforeEach
    void setup(@TempDir Path temp) throws IOException {
        app = TrendCredentialFixture.create(temp);
        file = Files.createDirectory(
                        temp.toRealPath().resolve("user"),
                        PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
                .resolve("token.json");
    }

    private void expectUser(String fields, String id) {
        server.expect(request -> {
                    assertTrue(
                            request.getURI().toString().equals("https://graph.threads.net/v1.0/me?fields=" + fields),
                            "user URI");
                    assertTrue(
                            List.of("Bearer " + USER)
                                    .equals(request.getHeaders().get(HttpHeaders.AUTHORIZATION)),
                            "user header");
                })
                .andRespond(
                        withSuccess("{\"id\":\"" + id + "\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON));
    }

    private ManagedTokenProvider open() throws IOException {
        return new ManagedTokenProvider(new FileTokenStore(file, "42"), clock);
    }

    private ThreadsApiClient start(ManagedTokenProvider provider, String... owners) {
        expectUser("id", "42");
        for (String id : owners) {
            expectUser(PROFILE, id);
        }
        var config = new ThreadsProperties(USER, "42", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        var settings = new TokenLifecycleProperties(
                true,
                false,
                false,
                7,
                Duration.ofHours(6),
                TokenLifecycleProperties.Storage.FILE,
                file.toString(),
                TokenState.Kind.LONG,
                List.of(Duration.ofDays(1)));
        var user = new ThreadsApiClient(config, builder.build(), clock, provider);
        provider.start(
                user,
                config,
                settings,
                key -> "THREADS_TOKEN_EXPIRES_AT".equals(key)
                        ? now.plusSeconds(600).toString()
                        : null);
        return user;
    }

    private void read(ThreadsApiClient user, Response response) {
        var trends = new TrendingTopicsClient(user.quotas(), app, (uri, credential, deadline) -> {
            sends.incrementAndGet();
            assertTrue(TrendCredentialFixture.matches(credential), "app header");
            assertTrue(
                    uri.toString().equals("https://graph.threads.com/v1.0/trending_topics?country_code=US"), "app URI");
            return response;
        });
        trends.list("US", new ReadDeadline(Duration.ofSeconds(5), System::nanoTime), deadline -> user.profile());
    }

    @ParameterizedTest
    @CsvSource({"401,190,NOT_AUTHORIZED", "403,10,PERMISSION_DENIED", "429,4,RATE_LIMITED"})
    void appFailureLeavesUserSessionAndStoreIntact(int status, int graph, Code expected) throws IOException {
        try (var provider = open()) {
            var user = start(provider, status == 429 ? new String[] {"42", "42", "42"} : new String[] {"42", "42"});
            var before = provider.current();
            byte[] saved = Files.readAllBytes(file);
            var response = new Response(
                    status,
                    "30",
                    """
                    {"error":{"code":%d,"message":"synthetic-user","details":{"url":"private%%2Fmarker"}}}
                    """
                            .formatted(graph));
            var first = assertThrows(Failure.class, () -> read(user, response));
            var next = assertThrows(Failure.class, () -> read(user, EMPTY));
            for (var failure : List.of(first, next)) {
                assertEquals(expected, failure.problem.code());
                assertNull(failure.tokenIssue);
                assertNull(failure.diagnostic);
                assertNull(failure.getCause());
                var json = JsonMapper.shared().writeValueAsString(failure.problem);
                assertFalse(json.contains(USER) || json.contains("marker"), "problem JSON");
            }
            assertEquals(1, sends.get());
            assertEquals("42", user.profile().id());
            assertSame(before, provider.current());
            assertTrue(Arrays.equals(saved, Files.readAllBytes(file)), "user store");
            if (status == 429) {
                now = now.plusSeconds(31);
                read(user, EMPTY);
                assertEquals(2, sends.get());
            }
        }
        server.verify();
    }

    @Test
    void missingUserCannotBorrowAppCredential() {
        var user = ManagedFixture.sharedClient(
                "42",
                clock,
                () -> new TokenState("", TokenState.Kind.UNKNOWN, null, null, null, null),
                builder.build());
        var failure = assertThrows(Failure.class, () -> read(user, EMPTY));
        assertEquals(TokenIssue.TOKEN_MISSING, failure.tokenIssue);
        assertEquals(0, sends.get());
        server.verify();
    }

    @Test
    void ownerConsumesLastPermitAndListWaitsForNextWindow() throws IOException {
        try (var provider = open()) {
            var user = start(provider, "42", "42");
            now = now.plusSeconds(61);
            for (int i = 0; i < 59; i++) {
                user.quotas().threads().acquire();
            }
            var limited = assertThrows(Failure.class, () -> read(user, EMPTY));
            assertEquals(Code.RATE_LIMITED, limited.problem.code());
            assertEquals(0, sends.get());
            now = now.plusSeconds(61);
            read(user, EMPTY);
            assertEquals(1, sends.get());
        }
        server.verify();
    }

    @Test
    void expiredUserStopsBeforeEitherRequest() throws IOException {
        try (var provider = open()) {
            var user = start(provider);
            now = now.plusSeconds(601);
            var failure = assertThrows(Failure.class, () -> read(user, EMPTY));
            assertEquals(TokenIssue.TOKEN_EXPIRED, failure.tokenIssue);
            assertEquals(0, sends.get());
        }
        server.verify();
    }

    @Test
    void wrongProfileSkipsListWithoutBlockingNextVerifiedOwner() throws IOException {
        try (var provider = open()) {
            var user = start(provider, "43", "42");
            var failure = assertThrows(Failure.class, () -> read(user, EMPTY));
            assertEquals(Code.PERMISSION_DENIED, failure.problem.code());
            assertEquals(0, sends.get());
            read(user, EMPTY);
            assertEquals(1, sends.get());
        }
        server.verify();
    }
}
