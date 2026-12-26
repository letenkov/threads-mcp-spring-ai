package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.token.FileTokenStore;
import ru.letenkov.threadsmcp.token.ManagedTokenProvider;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenLifecycleService;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withBadRequest;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.LONG;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.SHORT;
import static ru.letenkov.threadsmcp.token.TokenState.Kind.UNKNOWN;

@EnabledOnOs({OS.LINUX, OS.MAC})
class ManagedTokenProviderTest {
    private static final String BASE = "https://graph.threads.net/";
    private static final Instant NOW = Instant.parse("2026-03-01T00:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final String RESPONSE =
            """
            {"access_token":"synthetic-next","token_type":"bearer","expires_in":5183944}
            """;
    private final RestClient.Builder builder = RestClient.builder();
    private final MockRestServiceServer mock =
            MockRestServiceServer.bindTo(builder).build();

    @TempDir
    Path temp;

    private Path file;

    @BeforeEach
    void setup() throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = dir.resolve("token.json");
    }

    @AfterEach
    void verify() {
        mock.verify();
    }

    private ManagedTokenProvider open() throws IOException {
        return new ManagedTokenProvider(new FileTokenStore(file, "42"), CLOCK);
    }

    private ThreadsProperties props(String token) {
        return new ThreadsProperties(token, "42", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
    }

    private ThreadsApiClient client(ManagedTokenProvider provider) {
        return new ThreadsApiClient(props("unused"), builder.build(), CLOCK, provider);
    }

    private TokenLifecycleProperties settings(TokenState.Kind kind) {
        return new TokenLifecycleProperties(
                true,
                true,
                false,
                7,
                Duration.ofHours(6),
                TokenLifecycleProperties.Storage.FILE,
                file.toString(),
                kind,
                List.of(Duration.ofDays(1)));
    }

    private void owner(String value) {
        mock.expect(requestTo(BASE + "v1.0/me?fields=id"))
                .andExpect(header("Authorization", "Bearer " + value))
                .andRespond(withSuccess("{\"id\":\"42\"}", MediaType.APPLICATION_JSON));
    }

    @Test
    void springWiresManagedModeAndReleasesFileOnClose() throws IOException {
        owner("synthetic-long");
        var fixture = new ThreadsApiClient(props("unused"), builder.build(), CLOCK);
        new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(ThreadsMcpApplication.class)
                .withBean("fixtureClient", ThreadsApiClient.class, () -> fixture, bd -> bd.setPrimary(true))
                .withPropertyValues(
                        "threads.token.management-enabled=true",
                        "threads.token.storage-type=file",
                        "threads.token.storage-path=" + file,
                        "threads.token.kind=long",
                        "threads.api.expected-user-id=42",
                        "threads.api.access-token=synthetic-long",
                        "threads.token.auto-refresh-enabled=false",
                        "spring.ai.mcp.server.enabled=false")
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var tokens = context.getBean(ThreadsTokenProvider.class);
                    assertEquals("synthetic-long", tokens.current().accessToken());
                    assertTrue(context.getBean(TokenLifecycleService.class)
                            .diagnostics()
                            .configured());
                    assertThrows(IOException.class, this::open);
                });
        try (var store = new FileTokenStore(file, "42")) {
            assertEquals("synthetic-long", store.load().orElseThrow().accessToken());
        }
    }

    @Test
    void exchangeOnceAndRestartWithoutBootstrapSecrets() throws IOException {
        mock.expect(requestTo(BASE
                        + "access_token?grant_type=th_exchange_token"
                        + "&client_secret=synthetic-secret&access_token=synthetic-short"))
                .andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
        owner("synthetic-next");
        owner("synthetic-next");
        owner("synthetic-next");
        try (var provider = open()) {
            provider.start(
                    client(provider),
                    props("synthetic-short"),
                    settings(SHORT),
                    key -> "THREADS_APP_SECRET".equals(key) ? "synthetic-secret" : null);
            assertEquals("synthetic-next", provider.current().accessToken());
        }
        String json = Files.readString(file);
        assertFalse(json.contains("synthetic-secret"));
        assertFalse(json.contains("synthetic-short"));
        for (String stale : List.of("", "obsolete")) {
            try (var provider = open()) {
                provider.start(client(provider), props(stale), settings(SHORT), key -> fail("Unexpected bootstrap"));
                assertEquals("synthetic-next", provider.current().accessToken());
            }
        }
    }

    @Test
    void recoverFrom190WithFreshStoreThenReturnToManualMode() throws IOException {
        var revoked = file;
        var profile = "{\"id\":\"42\",\"username\":\"fixture\"}";
        owner("revoked");
        mock.expect(header("Authorization", "Bearer revoked"))
                .andRespond(withBadRequest().body("{\"error\":{\"code\":190}}"));
        owner("replacement");
        owner("replacement");
        for (String token : List.of("replacement", "manual")) {
            mock.expect(header("Authorization", "Bearer " + token))
                    .andRespond(withSuccess(profile, MediaType.APPLICATION_JSON));
        }
        try (var provider = open()) {
            var client = client(provider);
            var service = provider.start(client, props("revoked"), settings(LONG), key -> null);
            var failure = assertThrows(ApiErrorMapper.Failure.class, client::profile);
            assertEquals(ApiErrorMapper.Code.NOT_AUTHORIZED, failure.problem.code());
            assertTrue(service.reauthorizationRequired());
            assertThrows(ApiErrorMapper.Failure.class, client::profile);
        }
        var original = Files.readAllBytes(revoked);
        file = revoked.resolveSibling("replacement.json");
        try (var provider = open()) {
            provider.start(client(provider), props("replacement"), settings(LONG), key -> null);
        }
        try (var provider = open()) {
            var client = client(provider);
            provider.start(client, props(""), settings(UNKNOWN), key -> fail("Unexpected bootstrap"));
            assertEquals("fixture", client.profile().username());
        }
        var saved = Files.readAllBytes(file);
        var manual = new ThreadsApiClient(props("manual"), builder.build(), CLOCK);
        assertEquals("fixture", manual.profile().username());
        assertArrayEquals(original, Files.readAllBytes(revoked));
        assertArrayEquals(saved, Files.readAllBytes(file));
    }

    @Test
    void rotationChangesBearerWithoutRestartAndDoesNotReplayFailedCall() throws IOException {
        owner("synthetic-long");
        mock.expect(requestTo(BASE + "refresh_access_token?grant_type=th_refresh_token&access_token=synthetic-long"))
                .andRespond(withSuccess(RESPONSE, MediaType.APPLICATION_JSON));
        owner("synthetic-next");
        mock.expect(header("Authorization", "Bearer synthetic-next"))
                .andRespond(withSuccess("{\"id\":\"42\",\"username\":\"fixture\"}", MediaType.APPLICATION_JSON));
        mock.expect(header("Authorization", "Bearer synthetic-next"))
                .andRespond(withBadRequest().body("{\"error\":{\"code\":190}}"));
        try (var provider = open()) {
            var client = client(provider);
            var service = provider.start(
                    client,
                    props("synthetic-long"),
                    settings(LONG),
                    Map.of(
                            "THREADS_TOKEN_ISSUED_AT", NOW.minusSeconds(86400).toString(),
                            "THREADS_TOKEN_EXPIRES_AT", NOW.plusSeconds(86400).toString())::get);
            service.check();
            assertEquals("fixture", client.profile().username());
            assertThrows(ApiErrorMapper.Failure.class, client::profile);
            assertTrue(service.reauthorizationRequired());
            assertThrows(ApiErrorMapper.Failure.class, client::profile);
        }
        try (var store = new FileTokenStore(file, "42")) {
            assertEquals("synthetic-next", store.load().orElseThrow().accessToken());
        }
    }

    @Test
    void unknownDatesStayUnknown() throws IOException {
        owner("synthetic-long");
        try (var provider = open()) {
            var service = provider.start(client(provider), props("synthetic-long"), settings(LONG), key -> null);
            service.check();
            assertNull(provider.current().expiresAt());
            assertNull(service.nextCheck());
        }
    }

    @Test
    void invalidBootstrapCannotCreateFile() throws IOException {
        try (var provider = open()) {
            var client = client(provider);
            assertThrows(
                    IllegalStateException.class,
                    () -> provider.start(client, props(""), settings(UNKNOWN), key -> null));
            assertThrows(
                    IllegalStateException.class,
                    () -> provider.start(client, props("test"), settings(SHORT), key -> null));
            assertThrows(
                    IllegalStateException.class,
                    () -> provider.start(client, props("test"), settings(LONG), key -> "invalid"));
            assertThrows(ApiErrorMapper.Failure.class, provider::current);
            assertFalse(Files.exists(file));
        }
    }

    @Test
    void wrongProfileIsNeverPublished() throws IOException {
        mock.expect(anything()).andRespond(withSuccess("{\"id\":\"43\"}", MediaType.APPLICATION_JSON));
        try (var provider = open()) {
            assertThrows(
                    IllegalStateException.class,
                    () -> provider.start(client(provider), props("test"), settings(LONG), key -> null));
            assertFalse(Files.exists(file));
            assertThrows(ApiErrorMapper.Failure.class, provider::current);
        }
    }

    @Test
    void expiredAndCorruptStorageNeverFallBackToEnvironment() throws IOException {
        try (var store = new FileTokenStore(file, "42")) {
            store.save(new TokenState("expired", LONG, null, NOW, null, null));
        }
        try (var provider = open()) {
            var client = client(provider);
            assertThrows(
                    IllegalStateException.class,
                    () -> provider.start(client, props("old"), settings(LONG), key -> fail("Unexpected bootstrap")));
            Files.writeString(file, "broken");
            assertThrows(
                    IllegalStateException.class,
                    () -> provider.start(client, props("old"), settings(LONG), key -> fail("Unexpected bootstrap")));
            assertEquals("broken", Files.readString(file));
        }
    }
}
