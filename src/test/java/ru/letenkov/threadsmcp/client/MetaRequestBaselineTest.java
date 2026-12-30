package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.config.ThreadsProperties;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

class MetaRequestBaselineTest {
    private static final String PROFILE = "GET /v1.0/me";
    private static final String POST = "GET /v1.0/123";
    private final ConcurrentLinkedQueue<String> requests = new ConcurrentLinkedQueue<>();
    private HttpServer server;
    private RestClient http;
    private volatile Response response;

    private record Response(int status, String body) {}

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", this::handle);
        server.start();
        var local = "http://127.0.0.1:" + server.getAddress().getPort();
        var transport = new JdkClientHttpRequestFactory();
        transport.setReadTimeout(Duration.ofSeconds(5));
        http = RestClient.builder()
                .requestFactory((uri, method) -> transport.createRequest(URI.create(local + uri.getRawPath()), method))
                .build();
    }

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String request =
                    exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
            requests.add(request);
            Response reply = request.equals(PROFILE) ? fixture("profile") : response;
            if (reply == null) {
                reply = new Response(500, "{}");
            }
            byte[] body = reply.body().getBytes(UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            if (reply.status() == 429) {
                exchange.getResponseHeaders().set("Retry-After", "60");
            }
            exchange.sendResponseHeaders(reply.status(), body.length);
            exchange.getResponseBody().write(body);
        }
    }

    private static Response fixture(String name) throws IOException {
        return new Response(200, new ClassPathResource("fixtures/" + name + ".json").getContentAsString(UTF_8));
    }

    private ThreadsApiClient client(String owner) {
        var timeout = Duration.ofSeconds(5);
        return new ThreadsApiClient(new ThreadsProperties("fixture-token", owner, "v1.0", timeout, timeout), http);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void readPathsWithAndWithoutOwnerCheck(boolean pinned) throws IOException {
        var api = client(pinned ? "42" : "");
        api.profile();
        assertEquals(List.of(PROFILE), List.copyOf(requests));
        checkRead(api, pinned, "me/threads", "posts", c -> c.threads(1, null));
        checkRead(api, pinned, "123", "post", c -> c.thread("123"));
        checkRead(api, pinned, "123/replies", "replies", c -> c.replies("123", 1, null));
        checkRead(api, pinned, "123/conversation", "conversation", c -> c.conversation("123", 25, null));
        checkRead(api, pinned, "me/replies", "outgoing-replies", c -> c.myReplies(1, null));
        checkRead(api, pinned, "me/mentions", "mentions", c -> c.mentions(null, null, 1, null));
        checkRead(api, pinned, "keyword_search", "search", c -> c.searchPosts("Java", null, null, 1, null));
        checkRead(
                api,
                pinned,
                "me/threads_insights",
                "account",
                c -> c.insights("ACCOUNT", null, List.of("views", "likes", "quotes"), 1726358400L, 1726617600L));
        checkRead(
                api,
                pinned,
                "123/insights",
                "insights",
                c -> c.insights("POST", "123", List.of("likes", "views"), null, null));
    }

    private void checkRead(
            ThreadsApiClient api, boolean pinned, String path, String name, Consumer<ThreadsApiClient> call)
            throws IOException {
        requests.clear();
        response = fixture(name);
        call.accept(api);
        String get = "GET /v1.0/" + path;
        assertEquals(pinned ? List.of(PROFILE, get) : List.of(get), List.copyOf(requests), path);
    }

    @Test
    void everyOwnerCheckAndDataRequestSpendsOnePermit() throws IOException {
        var api = client("42");
        response = fixture("post");
        for (int i = 0; i < 30; i++) {
            api.thread("123");
        }
        assertEquals(60, requests.size());
        var error = assertThrows(Failure.class, () -> api.thread("123"));
        assertEquals(Code.RATE_LIMITED, error.problem.code());
        assertEquals(60, requests.size());
    }

    @ParameterizedTest
    @ValueSource(ints = {502, 503, 504})
    void retryOnlyTheDataRequestOnce(int status) {
        response = new Response(status, "{}");
        var api = client("42");
        assertThrows(Failure.class, () -> api.thread("123"));
        assertEquals(List.of(PROFILE, POST, POST), List.copyOf(requests));
    }

    @Test
    void noRetryWhenFirstAttemptSpendsLastPermit() {
        var api = client("42");
        for (int i = 0; i < 58; i++) {
            api.quotas().threads().acquire();
        }
        response = new Response(502, "{}");
        var error = assertThrows(Failure.class, () -> api.thread("123"));
        assertEquals(Code.RATE_LIMITED, error.problem.code());
        assertEquals(List.of(PROFILE, POST), List.copyOf(requests));
    }

    @Test
    void invalidIdStopsBeforeOwnerCheck() {
        var api = client("42");
        assertEquals(
                Code.INVALID_ARGUMENT,
                assertThrows(Failure.class, () -> api.thread("bad")).problem.code());
        assertEquals(List.of(), List.copyOf(requests));
    }

    @Test
    void wrongOwnerStopsBeforeReadingPost() {
        var api = client("99");
        assertEquals(
                Code.PERMISSION_DENIED,
                assertThrows(Failure.class, () -> api.thread("123")).problem.code());
        assertEquals(List.of(PROFILE), List.copyOf(requests));
    }

    @ParameterizedTest
    @CsvSource({
        "401,190,NOT_AUTHORIZED,",
        "403,10,PERMISSION_DENIED,",
        "429,0,RATE_LIMITED,60",
        "400,613,RATE_LIMITED,60",
        "503,613,RATE_LIMITED,60",
        "502,190,NOT_AUTHORIZED,",
        "504,100,INVALID_ARGUMENT,",
        "503,2,UPSTREAM_ERROR,"
    })
    void upstreamFailureIsNotReplayed(int status, int graphCode, Code expected, Integer delay) {
        response = new Response(status, "{\"error\":{\"code\":" + graphCode + "}}");
        var api = client("42");
        var problem = assertThrows(Failure.class, () -> api.thread("123")).problem;
        assertEquals(expected, problem.code());
        assertEquals(delay, problem.retryAfterSeconds());
        assertEquals(List.of(PROFILE, POST), List.copyOf(requests));
    }
}
