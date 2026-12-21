package ru.letenkov.threadsmcp.mcp;

import java.io.BufferedReader;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import fixture.FixtureServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;

class StdioTest {
    private static final JsonMapper JSON = JsonMapper.shared();
    private BufferedReader out;
    private PrintWriter in;
    private int id;

    private JsonNode rpc(String method, Object params) throws Exception {
        in.println(JSON.writeValueAsString(Map.of("jsonrpc","2.0","id",++id,"method",method,"params",params)));
        String line = out.readLine();
        assertNotNull(line);
        assertFalse(line.contains("fixture-secret") || line.contains("raw error") || line.contains("example.org/page"));
        JsonNode msg = JSON.readTree(line);
        assertEquals("2.0", msg.path("jsonrpc").asString());
        assertEquals(id, msg.path("id").asInt());
        assertFalse(msg.has("error"), line);
        return msg.get("result");
    }

    private JsonNode call(String name, Object args, boolean error) throws Exception {
        var result = rpc("tools/call", Map.of("name", "threads_get_" + name, "arguments", args));
        assertEquals(error, result.path("isError").asBoolean(), result::toString);
        var body = result.get("structuredContent");
        assertEquals(body, JSON.readTree(result.at("/content/0/text").asString()));
        System.out.println(name + " " + body);
        return body;
    }

    @Test @Timeout(40)
    void readOnlyProtocol(@TempDir Path temp) throws Exception {
        var log = temp.resolve("stderr");
        var builder = new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java").toString(),
                "-cp", System.getProperty("java.class.path"), FixtureServer.class.getName(), "--spring.config.location=classpath:/application.yml");
        builder.environment().clear();
        builder.environment().put("THREADS_ACCESS_TOKEN", "fixture-secret");
        var child = builder.redirectError(log.toFile()).start();
        try {
            child.onExit().orTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
                    .exceptionally(e -> child.destroyForcibly());
            out = child.inputReader();
            in = new PrintWriter(child.outputWriter(), true);
            rpc("initialize", Map.of("protocolVersion","2025-11-25","capabilities",Map.of(),
                    "clientInfo",Map.of("name","test","version","1")));
            in.println("{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}");
            var tools = rpc("tools/list", Map.of()).get("tools");
            assertEquals(6, tools.size());
            assertEquals(Set.of("threads_get_profile","threads_get_thread","threads_get_threads",
                    "threads_get_insights","threads_get_replies","threads_get_conversation"),
                    tools.valueStream().map(t -> t.get("name").asString()).collect(Collectors.toSet()));
            for (var tool : tools) assertTrue(tool.at("/annotations/readOnlyHint").asBoolean());
            assertEquals("INVALID_ARGUMENT", call("threads", Map.of("limit",51), true).get("code").asString());
            assertEquals("fixture", call("profile",Map.of(),false).get("username").asString());
            assertEquals("a+/=", call("threads",Map.of(),false).get("nextCursor").asString());
            var post = Map.of("threadId","123");
            assertEquals("Привет", call("thread",post,false).get("text").asString());
            assertEquals(12, call("insights", Map.of("target","ACCOUNT","metrics",List.of("views","likes")),
                    false).at("/items/0/values/0/value").asInt());
            assertEquals(7, call("insights", Map.of("target","POST","threadId","123","metrics",List.of("likes","views")),
                    false).at("/items/0/values/0/value").asInt());
            assertEquals(1, call("replies",post,false).get("items").size());
            assertEquals(2, call("conversation",post,false).get("items").size());
            assertEquals("NOT_AUTHORIZED", call("profile",Map.of(),true).get("code").asString());
            in.close();
            assertTrue(child.waitFor(5, java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(0, child.exitValue());
            assertNull(out.readLine());
        } finally {
            child.destroyForcibly();
            var logs = Files.readString(log);
            assertFalse(logs.contains("fixture-secret") || logs.contains("raw error"));
        }
    }
}
