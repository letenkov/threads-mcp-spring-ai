package ru.letenkov.threadsmcp.mcp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.ai.mcp.annotation.spring.SyncMcpAnnotationProviders;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;
import ru.letenkov.threadsmcp.client.OfflineClient;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.service.DesktopFixture;
import ru.letenkov.threadsmcp.token.DesktopImport;
import ru.letenkov.threadsmcp.token.PublishJournal;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.springframework.test.web.client.ExpectedCount.manyTimes;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Isolated entry point. No component scan, real credentials or production HTTP transport. */
@SpringBootConfiguration
@EnableAutoConfiguration
public class Acceptance {
    public static void main(String[] args) throws Exception {
        var home = Files.createTempDirectory("threads-p5-").toRealPath();
        System.setProperty("user.home", home.toString());
        var dir = Files.createDirectory(home.resolve(".threads-mcp"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        var config = Files.createFile(dir.resolve("config.properties"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        Files.writeString(config, "threads.user-id=11\nthreads.publish-enabled=true\nthreads.reply-enabled=true\n");
        for (var path : List.of(home, dir, config, dir.resolve("publish.lock"), dir.resolve("publish.json"))) {
            path.toFile().deleteOnExit();
        }
        SpringApplication.run(Acceptance.class,
                "--spring.config.location=classpath:/application.yml", "--spring.profiles.active=default",
                "--spring.main.web-application-type=none", "--spring.ai.mcp.server.stdio=true",
                "--spring.ai.mcp.server.annotation-scanner.enabled=false",
                "--spring.ai.mcp.server.name=threads-p5-test", "--spring.ai.mcp.server.request-timeout=90s");
    }

    @Bean
    List<SyncToolSpecification> tools() throws Exception {
        var builder = RestClient.builder().requestFactory((uri, method) -> {
            throw new IllegalStateException("Network disabled");
        });
        var mock = MockRestServiceServer.bindTo(builder).build();
        mock.expect(manyTimes(), anything()).andRespond(request -> {
            String json = switch (request.getMethod() + " " + request.getURI().getPath()) {
                case "GET /v1.0/me" -> "{\"id\":\"11\",\"username\":\"threads_demo\"}";
                case "GET /v1.0/42" -> """
                        {"id":"42","username":"demo_author","text":"Как работает форма?","is_reply":false}""";
                case "GET /v1.0/73" -> """
                        {"id":"73","username":"demo_reader","text":"Комментарий к проверке.","is_reply":true,
                         "root_post":{"id":"42"},"replied_to":{"id":"42"}}""";
                case "POST /v1.0/me/threads" -> "{\"id\":\"7001\"}";
                case "GET /v1.0/7001" -> "{\"status\":\"FINISHED\"}";
                case "POST /v1.0/me/threads_publish", "GET /v1.0/8001" -> "{\"id\":\"8001\"}";
                default -> throw new IllegalStateException("Unknown fixture");
            };
            return withSuccess(json, MediaType.APPLICATION_JSON).createResponse(request);
        });
        var permissions = DesktopImport.permissions("11");
        var props = new ThreadsProperties("", "11", "v1.0", Duration.ofSeconds(1), Duration.ofSeconds(1));
        var state = new TokenState("synthetic-offline", TokenState.Kind.LONG, null, null, null,
                Set.of("threads_basic", "threads_content_publish", "threads_read_replies", "threads_manage_replies"));
        var client = OfflineClient.bind(props, builder.build(), state);
        var journal = new PublishJournal(Path.of(System.getProperty("user.home"), ".threads-mcp"), Clock.systemUTC());
        var tools = new DesktopTools(permissions, Optional.of(DesktopFixture.bind(client, permissions, journal)));
        return SyncMcpAnnotationProviders.toolSpecifications(List.of(new Scenario(tools)));
    }

    public record Scenario(DesktopTools tools) {
        @McpTool(name = "threads_p5_confirm", description = "Offline form test with fixed examples. No account or real posts.")
        public CallToolResult simulate(McpSyncServerExchange exchange,
                @McpToolParam(required = true, description = "post, reply, comment or long") String scenario) {
            String answer = "Спасибо за вопрос!\nВторая строка 👋";
            var result = switch (scenario == null ? "" : scenario) {
                case "post" -> new DesktopTools.Post(tools).create(exchange, "Привет, Threads! Это проверка формы.");
                case "long" -> new DesktopTools.Post(tools).create(exchange,
                        "Начало 👋\n**Тест** https://example.invalid/\n" + "0123456789 ".repeat(40) + "\nКОНЕЦ-73");
                case "reply" -> new DesktopTools.Reply(tools).reply(exchange, "42", answer);
                case "comment" -> new DesktopTools.Reply(tools).reply(exchange, "73", answer);
                default -> ToolResults.result(java.util.Map.of("code", "INVALID_SCENARIO"), true);
            };
            if (Boolean.TRUE.equals(result.isError())) return result;
            return ToolResults.result(java.util.Map.of("code", "SIMULATED_ONLY"), false);
        }
    }
}
