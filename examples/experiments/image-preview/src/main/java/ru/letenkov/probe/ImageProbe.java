package ru.letenkov.probe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.*;
import java.util.regex.Pattern;

import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServerExchange;
import io.modelcontextprotocol.spec.McpSchema.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class ImageProbe {
    static final long TTL = Duration.ofMinutes(5).toNanos();
    static final long TIMEOUT = Duration.ofSeconds(90).toNanos();
    static final String ACCOUNT = "@threads_demo";
    static final String PAGE = "Demo Page I1";
    static final List<String> PATHS = List.of("A/same.png", "B/same.png");
    static final Pattern CLUSTER = Pattern.compile("\\X");
    private final AtomicBoolean busy = new AtomicBoolean();
    // One STDIO process owns at most one snapshot. Never store it on disk.
    private final AtomicReference<Draft> current = new AtomicReference<>();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(
            Thread.ofPlatform().daemon().factory());

    record Draft(String id, String session, String path, String caption, String png, long created) {}

    public static void main(String[] args) {
        SpringApplication.run(ImageProbe.class, args);
    }

    @Bean
    List<SyncToolSpecification> tools() {
        return List.of(tool("threads_prepare_image", "Preview one bundled test PNG only. Optional exact caption.",
                "path", Map.of("path", Map.of("type","string","enum", PATHS),
                        "text", Map.of("type","string","maxLength", 1000)), true),
                tool("threads_publish_image", "Simulate only after explicit consent for this exact preview. No network.",
                        "draftId", Map.of("draftId", Map.of("type","string","maxLength",36)), false));
    }

    private SyncToolSpecification tool(String name, String description, String required,
                                       Map<String,Object> fields, boolean prepare) {
        var tool = Tool.builder(name, Map.of("type","object","properties",fields,
                        "required",List.of(required),"additionalProperties",false))
                .description(description).annotations(new ToolAnnotations(name, false, false, false, false, null)).build();
        return new SyncToolSpecification(tool, (exchange, request) -> run(prepare, request.arguments(),
                exchange.sessionId(), supportsForms(exchange) ? exchange::createElicitation : null, System::nanoTime));
    }

    private boolean supportsForms(McpSyncServerExchange exchange) {
        var caps = exchange.getClientCapabilities();
        return caps != null && caps.elicitation() != null && caps.elicitation().form() != null;
    }

    static boolean valid(String text) {
        if (text.length() > 1000 || text.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c))
                || !StandardCharsets.UTF_8.newEncoder().canEncode(text)
                || text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != 10
                    || c >= 0x202a && c <= 0x202e || c >= 0x2066 && c <= 0x2069)) return false;
        int n = 0;
        var matcher = CLUSTER.matcher(text);
        while (matcher.find()) {
            String s = matcher.group();
            n += s.codePoints().anyMatch(c -> Character.isEmoji(c) || c == 0x20e3)
                    ? s.getBytes(StandardCharsets.UTF_8).length : s.codePointCount(0, s.length());
        }
        return n <= 500;
    }

    private static CallToolResult error(String code) {
        return CallToolResult.builder().isError(true).addTextContent(code).build();
    }

    private static String confirm(String message, Map<String,String> labels,
                                  Function<ElicitFormRequest,ElicitResult> ask, LongSupplier clock) {
        if (ask == null) return "FORM_UNAVAILABLE";
        var fields = new LinkedHashMap<String,Object>();
        labels.forEach((key,title) -> fields.put(key, Map.of("type","boolean","title",title)));
        var form = ElicitFormRequest.builder("ТЕСТ I1 · Без отправки в Meta.\n" + message
                + "\nПроверка " + UUID.randomUUID(), Map.of("type","object","properties",fields,
                "required",List.copyOf(fields.keySet()),"additionalProperties",false)).build();
        long start = clock.getAsLong();
        ElicitResult reply;
        try {
            reply = ask.apply(form);
        } catch (RuntimeException failed) {
            reply = null;
        }
        if (clock.getAsLong() - start >= TIMEOUT) return "CONFIRMATION_TIMEOUT";
        if (reply == null || reply.action() == null || Thread.currentThread().isInterrupted()) return "NOT_CONFIRMED";
        return switch (reply.action()) {
            case DECLINE -> "DECLINED";
            case CANCEL -> "CANCELLED";
            case ACCEPT -> reply.content() != null && fields.keySet().equals(reply.content().keySet())
                    && reply.content().values().stream().allMatch(Boolean.TRUE::equals) ? null : "NOT_CONFIRMED";
        };
    }

    CallToolResult run(boolean prepare, Map<String,Object> args, String session,
                       Function<ElicitFormRequest,ElicitResult> ask, LongSupplier clock) {
        if (!busy.compareAndSet(false,true)) return error("BUSY");
        try {
            if (session == null || session.isBlank()) return error("SESSION_UNAVAILABLE");
            if (args == null) return error("INVALID_ARGUMENT");
            if (prepare) {
                current.set(null);
                if (!Set.of("path","text").containsAll(args.keySet())
                        || !(args.get("path") instanceof String path) || !PATHS.contains(path)
                        || args.containsKey("text") && (!(args.get("text") instanceof String t) || !valid(t))) {
                    return error("INVALID_ARGUMENT");
                }
                String denied = confirm("Встроенный PNG " + path
                        + "\nИзображение получит Desktop, оно может попасть в контекст чата.",
                        Map.of("read","Разрешить одно чтение и показ картинки"), ask, clock);
                if (denied != null) return error(denied);
                String png;
                try (var stream = ImageProbe.class.getResourceAsStream("/" + path)) {
                    if (stream == null) return error("FIXTURE_UNAVAILABLE");
                    png = Base64.getEncoder().encodeToString(stream.readAllBytes());
                }
                String id = UUID.randomUUID().toString();
                String text = (String) args.get("text");
                var d = new Draft(id, session, path, text, png, clock.getAsLong());
                current.set(d);
                timer.schedule(() -> current.updateAndGet(v -> v != null && id.equals(v.id()) ? null : v),
                        TTL, TimeUnit.NANOSECONDS);
                var data = new LinkedHashMap<String,Object>();
                data.put("code","PREVIEW_ONLY");
                data.put("draftId", id);
                data.put("path", path);
                data.put("account", ACCOUNT);
                data.put("page", PAGE);
                data.put("width",640);
                data.put("height",360);
                data.put("hasCaption",text != null);
                if (text != null) data.put("text",text);
                data.put("expiresAt",Instant.now().plusNanos(TTL).toString());
                return CallToolResult.builder().isError(false).structuredContent(data)
                        .addTextContent("ТЕСТ I1 · " + describe(d) + "\nСрок 5 минут")
                        .addContent(new ImageContent(null, d.png(), "image/png")).build();
            }
            if (!args.keySet().equals(Set.of("draftId")) || !(args.get("draftId") instanceof String id))
                return error("INVALID_ARGUMENT");
            Draft d = current.get();
            if (d == null || !d.session().equals(session) || !d.id().equals(id)
                    || !current.compareAndSet(d,null)) return error("INVALID_DRAFT");
            if (clock.getAsLong() - d.created() >= TTL) return error("INVALID_DRAFT");
            var choices = new LinkedHashMap<String,String>();
            choices.put("upload","Имитировать временную загрузку в Facebook");
            choices.put("publish","Имитировать публикацию в Threads");
            choices.put("delete","Имитировать удаление копии Facebook после проверки");
            String denied = confirm(describe(d) + "\nРеальный сервис может перекодировать файл. "
                    + "Возможны доступ по ссылке и остаточная копия.", choices, ask, clock);
            if (denied != null) return error(denied);
            if (clock.getAsLong() - d.created() >= TTL) return error("INVALID_DRAFT");
            return CallToolResult.builder().isError(false).addTextContent("SIMULATED_ONLY")
                    .structuredContent(Map.of("code","SIMULATED_ONLY","draftId",id,
                            "operationId",UUID.randomUUID().toString(),"path",d.path())).build();
        } catch (IOException | RuntimeException failed) {
            return error("PROBE_UNAVAILABLE");
        } finally {
            busy.set(false);
        }
    }

    private static String describe(Draft d) {
        return ACCOUNT + " · " + PAGE + "\n" + d.path() + " · 640×360 · "
                + (d.path().startsWith("A") ? "мятный круг" : "фиолетовый ромб")
                + "\n" + (d.caption() == null ? "Без подписи" : "Подпись\n" + d.caption() + "\nКонец подписи")
                + "\ndraftId " + d.id();
    }
}
