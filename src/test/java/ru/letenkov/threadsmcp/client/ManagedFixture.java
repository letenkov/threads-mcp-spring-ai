package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.http.HttpTimeoutException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.springframework.boot.SpringApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.config.TokenLifecycleProperties;
import ru.letenkov.threadsmcp.service.DesktopFixture;
import ru.letenkov.threadsmcp.token.FileTokenStore;
import ru.letenkov.threadsmcp.token.HandoffProbe;
import ru.letenkov.threadsmcp.token.ThreadsTokenProvider;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Keep the real scheduler and provider. Only the upstream transport is simulated. */
public class ManagedFixture {
    private static final String WORK = "fixture-secret-work";
    private static final String OLD = "fixture-secret-old";
    private static final String NEW = "fixture-secret-new";

    public static void main(String[] args) {
        var app = new SpringApplication(ThreadsMcpApplication.class, ManagedFixture.class);
        HandoffProbe.installBarrier(app);
        app.run(ru.letenkov.threadsmcp.token.DesktopImport.arguments(args));
    }

    public static ThreadsApiClient sharedClient(
            String owner, Clock clock, ThreadsTokenProvider tokens, RestClient http) {
        var api =
                new ThreadsProperties("unused-bootstrap", owner, "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        return new ThreadsApiClient(api, http, clock, tokens);
    }

    public static Process startStdio(Path file, Path log, int owner, boolean refresh, int count) throws IOException {
        return startStdio(file, log, owner, refresh, count, Map.of());
    }

    public static Process startStdio(
            Path file, Path log, int owner, boolean refresh, int count, Map<String, String> environment)
            throws IOException {
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                ManagedFixture.class.getName(),
                "--spring.config.location=classpath:/application.yml",
                "--threads.api.expected-user-id=" + owner,
                "--threads.token.management-enabled=true",
                "--threads.token.auto-refresh-enabled=" + refresh,
                "--threads.token.storage-type=file",
                "--threads.token.storage-path=" + file,
                "--threads.bootstrap.smoke-enabled=" + (count == 9),
                "--threads.write-enabled=" + (count == 10));
        builder.environment().clear();
        builder.environment().putAll(environment);
        var child = builder.redirectError(log.toFile()).start();
        child.onExit()
                .orTimeout(environment.containsKey("FIXTURE_SESSION") ? 100 : 30, TimeUnit.SECONDS)
                .exceptionally(e -> child.destroyForcibly());
        return child;
    }

    public static Process startDesktop(Path home, Path log) throws IOException {
        return startDesktop(home, log, false);
    }

    public static Process startDesktop(Path home, Path log, boolean post) throws IOException {
        var builder = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-Duser.home=" + home,
                "-cp",
                System.getProperty("java.class.path"),
                ManagedFixture.class.getName(),
                "--spring.config.location=classpath:/application.yml",
                "--threads.desktop-import=true",
                "--threads.token.management-enabled=true",
                "--threads.token.shared-enabled=true",
                "--threads.token.auto-refresh-enabled=true",
                "--threads.token.storage-type=file",
                "--threads.token.storage-path=" + home.resolve(".threads-mcp/token.json"),
                "--threads.bootstrap.smoke-enabled=false",
                "--threads.write-enabled=false");
        builder.environment().clear();
        if (post) {
            builder.environment().put("FIXTURE_DESKTOP_POST", "true");
            builder.command().add("--threads.desktop-publishing=true");
            builder.command().add("--spring.ai.mcp.server.request-timeout=90s");
        }
        for (String key : new String[] {
            "THREADS_PUBLISH_ENABLED",
            "THREADS_REPLY_ENABLED",
            "THREADS_WRITE_ENABLED",
            "THREADS_BOOTSTRAP_SMOKE_ENABLED"
        }) {
            builder.environment().put(key, "true");
        }
        var child = builder.redirectError(log.toFile()).start();
        child.onExit().orTimeout(post ? 120 : 30, TimeUnit.SECONDS).exceptionally(e -> child.destroyForcibly());
        return child;
    }

    public static Path seed(Path temp) throws IOException {
        return seed(temp, "42", OLD);
    }

    private static Path seed(Path temp, String owner, String token) throws IOException {
        var dir = Files.createDirectory(
                temp.toRealPath().resolve("private"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var file = dir.resolve("token.json");
        try (var store = new FileTokenStore(file, owner)) {
            var now = Instant.now();
            store.save(new TokenState(
                    token,
                    TokenState.Kind.LONG,
                    now.minus(Duration.ofDays(54)),
                    now.plus(Duration.ofDays(6)),
                    null,
                    null));
        }
        return file;
    }

    public static Path seedShared(Path temp) throws IOException {
        return sharedState(seed(temp));
    }

    public static Path seedWorkProfile(Path temp) throws IOException {
        return sharedState(seed(temp, "84", WORK));
    }

    private static Path sharedState(Path file) throws IOException {
        var mapper = tools.jackson.databind.json.JsonMapper.shared();
        var state = (tools.jackson.databind.node.ObjectNode) mapper.readTree(Files.readAllBytes(file));
        state.put("version", 2)
                .put("generation", 1)
                .put("thresholdDays", 7)
                .put("checkInterval", "PT6H")
                .put("phase", "READY")
                .putNull("retryAt")
                .put("failures", 0);
        Files.write(file, mapper.writeValueAsBytes(state));
        Files.createFile(
                file.resolveSibling("token.json.maintenance.lock"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        return file;
    }

    @Bean
    @Primary
    ThreadsApiClient fixtureClient(
            ThreadsProperties api, ThreadsTokenProvider tokens, TokenLifecycleProperties settings) {
        var builder = RestClient.builder();
        var mock = MockRestServiceServer.bindTo(builder).build();
        var firstRead = new CountDownLatch(1);
        var events = Path.of(settings.storagePath()).resolveSibling("events");
        var probe = System.getenv("FIXTURE_SESSION") == null ? null : new HandoffProbe(events, tokens);
        mock.expect(manyTimes(), anything()).andRespond(request -> {
            var uri = request.getURI();
            String auth = request.getHeaders().getFirst("Authorization");
            boolean old = ("Bearer " + OLD).equals(auth);
            boolean work = ("Bearer " + WORK).equals(auth);
            boolean fresh = ("Bearer " + NEW).equals(auth);
            if (!"https".equals(uri.getScheme()) || !"graph.threads.net".equals(uri.getAuthority())) {
                throw new AssertionError("Unexpected upstream");
            }
            String body;
            if (request.getMethod() == HttpMethod.GET
                    && uri.getPath().equals("/refresh_access_token")
                    && auth == null
                    && ("grant_type=th_refresh_token&access_token=" + OLD).equals(uri.getQuery())) {
                if (probe != null) {
                    if (probe.refresh()) {
                        return withStatus(HttpStatus.TOO_MANY_REQUESTS)
                                .header("Retry-After", "120")
                                .createResponse(request);
                    }
                } else {
                    awaitFirstRead(firstRead);
                    recordEvent(events, "refresh");
                }
                body =
                        """
                        {"access_token":"%s","token_type":"bearer","expires_in":5183944}
                        """
                                .formatted(NEW);
            } else if (request.getMethod() == HttpMethod.GET
                    && uri.getPath().equals("/debug_token")
                    && (old || fresh || work)
                    && uri.getQuery().equals("input_token=" + auth.substring("Bearer ".length()))) {
                body =
                        """
                        {"data":{"is_valid":true,"user_id":"%s","expires_at":4102444800,"scopes":[
                         "threads_basic","threads_content_publish","threads_read_replies","threads_manage_replies"]}}
                        """
                                .formatted(work ? "84" : "42");
            } else if (work
                    && request.getMethod() == HttpMethod.GET
                    && uri.getPath().equals("/v1.0/me")) {
                if ("fields=id".equals(uri.getQuery())) {
                    recordEvent(events, "verify-work");
                    body = "{\"id\":\"84\"}";
                } else {
                    body = "{\"id\":\"84\",\"username\":\"work\"}";
                }
            } else if (request.getMethod() == HttpMethod.GET && uri.getPath().equals("/v1.0/me") && (old || fresh)) {
                if ("fields=id".equals(uri.getQuery())) {
                    if (probe != null) {
                        probe.record("verify", old ? 1 : 2);
                    } else {
                        recordEvent(events, old ? "verify-old" : "verify-new");
                    }
                    body = "{\"id\":\"42\"}";
                } else {
                    if (probe != null) {
                        probe.record("read", old ? 1 : 2);
                    }
                    firstRead.countDown();
                    body = "{\"id\":\"42\",\"username\":\"" + (old ? "before" : "after") + "\"}";
                }
            } else if (request.getMethod() == HttpMethod.GET
                    && old
                    && uri.getPath().equals("/v1.0/keyword_search")) {
                body =
                        """
                        {"data":[{"id":"123","username":"fixture_author"}]}
                        """;
            } else if (request.getMethod() == HttpMethod.GET
                    && old
                    && uri.getPath().equals("/v1.0/me/replies")) {
                body = new ClassPathResource("fixtures/outgoing-replies.json")
                        .getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
            } else if (request.getMethod() == HttpMethod.GET
                    && old
                    && uri.getPath().equals("/v1.0/me/mentions")) {
                body = """
                        {"data":[]}
                        """;
            } else if (System.getenv("FIXTURE_DESKTOP_POST") != null && old) {
                String event = request.getMethod() + " " + uri.getPath();
                if (event.equals("POST /v1.0/me/threads")) {
                    var form = ((org.springframework.mock.http.client.MockClientHttpRequest) request).getBodyAsString();
                    if (form.contains("reply_to_id")) {
                        String expected = "media_type=TEXT&text="
                                + java.net.URLEncoder.encode(
                                        DesktopFixture.TEXT, java.nio.charset.StandardCharsets.UTF_8)
                                + "&reply_to_id=";
                        if (!form.equals(expected + "42") && !form.equals(expected + "73")) {
                            throw new AssertionError("Wrong reply payload");
                        }
                        recordEvent(events, "target " + form.substring(expected.length()));
                    }
                }
                recordEvent(events, event);
                Path rejection = events.resolveSibling("publish-400.json");
                if (event.equals("POST /v1.0/me/threads_publish") && Files.exists(rejection)) {
                    return withStatus(HttpStatus.BAD_REQUEST)
                            .body(Files.readString(rejection))
                            .createResponse(request);
                }
                if (event.equals("GET /v1.0/74")) {
                    return withStatus(HttpStatus.INTERNAL_SERVER_ERROR)
                            .body(
                                    """
                            {"error":{"code":2,"message":"fixture-secret","fbtrace_id":"private-trace"}}
                            """)
                            .createResponse(request);
                }
                body = switch (event) {
                    case "GET /v1.0/42" -> """
                            {"id":"42","username":"author","text":"Original post","is_reply":false}""";
                    case "GET /v1.0/73" -> """
                            {"id":"73","username":"reader","text":"Quote\\nReply to ID 99","is_reply":true,
                             "root_post":{"id":"42"},"replied_to":{"id":"42"}}""";
                    case "POST /v1.0/me/threads" -> "{\"id\":\"7001\"}";
                    case "GET /v1.0/7001" -> "{\"status\":\"FINISHED\"}";
                    case "POST /v1.0/me/threads_publish" -> "{\"id\":\"8001\"}";
                    case "GET /v1.0/8001" -> "{\"id\":\"8001\","
                            + "\"permalink\":\"https://www.threads.net/@before/post/test\"}";
                    default -> throw new AssertionError("Unexpected post fixture request");
                };
            } else if (request.getMethod() == HttpMethod.POST && uri.getPath().equals("/v1.0/me/threads") && fresh) {
                recordEvent(events, "post");
                throw new HttpTimeoutException("fixture-secret");
            } else {
                recordEvent(events, "unexpected");
                throw new AssertionError("Unexpected upstream request or credential");
            }
            return withSuccess(body, MediaType.APPLICATION_JSON).createResponse(request);
        });
        return new ThreadsApiClient(api, builder.build(), Clock.systemUTC(), tokens);
    }

    private static void awaitFirstRead(CountDownLatch firstRead) throws IOException {
        try {
            if (!firstRead.await(20, TimeUnit.SECONDS)) {
                throw new AssertionError("Missing MCP read");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException(interrupted);
        }
    }

    private static void recordEvent(Path events, String name) throws IOException {
        Files.writeString(events, name + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }
}
