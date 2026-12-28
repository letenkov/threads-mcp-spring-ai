package ru.letenkov.threadsmcp.client;

import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.util.UUID;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static java.nio.charset.StandardCharsets.UTF_8;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.IDENTITY_MISMATCH;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.INVALID_RESPONSE;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.PHOTO_OWNER_MISMATCH;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.SOURCE_METADATA_INVALID;
import static ru.letenkov.threadsmcp.client.ImageDiagnostic.Reason.SOURCE_SIZE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Key;
import static ru.letenkov.threadsmcp.client.ImageExchange.Request;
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

/** One operation. No caller-supplied photo, container, post ID or CDN URL. */
final class ImageApi {
    private static final String FACEBOOK = "https://graph.facebook.com/v27.0/";
    private static final String THREADS = "https://graph.threads.net/v1.0/";
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private final ImageExchange wire;
    private final String page;
    private final String account;
    private final Runnable guard;
    private String username;
    private String photo;
    private String container;
    private String post;
    private URI source;
    private JsonNode images;

    ImageApi(ImageExchange wire, String page, String account, Runnable guard) {
        this.wire = wire;
        this.page = id(page);
        this.account = id(account);
        this.guard = guard;
    }

    private static void require(boolean valid) {
        if (!valid) {
            throw new IllegalStateException("Invalid image response");
        }
    }

    private static String id(String value) {
        require(value != null && value.matches("[0-9]{1,32}"));
        return value;
    }

    private static String field(JsonNode json, String key) {
        var value = json.path(key);
        require(value.isString() && !value.asString().isBlank());
        return value.asString();
    }

    private JsonNode graph(Step step, String path, String contentType, byte[] body) {
        boolean facebook =
                switch (step) {
                    case PAGE, UPLOAD, PHOTO, DELETE -> true;
                    case PROFILE, CREATE, STATUS, PUBLISH, POST -> false;
                    default -> throw new IllegalArgumentException();
                };
        String method = step == DELETE ? "DELETE" : body == null ? "GET" : "POST";
        var request = new Request(
                step,
                method,
                URI.create((facebook ? FACEBOOK : THREADS) + path),
                facebook ? Key.PAGE : Key.THREADS,
                contentType,
                body,
                null);
        guard.run();
        var result = wire.exchange(request);
        JsonNode json;
        try {
            require("application/json".equals(result.type())
                    && result.body() != null
                    && result.body().length <= 64 * 1024);
            json = JSON.readTree(result.body());
            require(json.isObject());
        } catch (RuntimeException invalid) {
            if (result.status() != 200) {
                throw ImageDiagnostic.graph(result.status(), null);
            }
            throw new ImageDiagnostic.Stop(INVALID_RESPONSE, 200, null);
        }
        if (result.status() != 200 || json.has("error")) {
            if (result.status() != 429
                    && ApiErrorMapper.isQuotaCode(
                            json.path("error").path("code").asInt(-1))) {
                result.onGraphLimit().run();
            }
            throw ImageDiagnostic.graph(result.status(), json);
        }
        return json;
    }

    private JsonNode get(Step step, String object, String fields) {
        return graph(step, object + "?fields=" + fields, null, null);
    }

    private static String identityField(JsonNode json, String key) {
        var value = json.path(key);
        if (!value.isString() || value.asString().isBlank()) {
            throw new ImageDiagnostic.Stop(INVALID_RESPONSE, 200, null);
        }
        return value.asString();
    }

    void page() {
        if (!page.equals(identityField(get(PAGE, "me", "id"), "id"))) {
            throw new ImageDiagnostic.Stop(IDENTITY_MISMATCH, 200, null);
        }
    }

    void profile() {
        var json = get(PROFILE, "me", "id,username");
        String handle = identityField(json, "username");
        if (!handle.matches("[a-zA-Z0-9_.]{1,64}")) {
            throw new ImageDiagnostic.Stop(INVALID_RESPONSE, 200, null);
        }
        if (!account.equals(identityField(json, "id")) || username != null && !username.equals(handle)) {
            throw new ImageDiagnostic.Stop(IDENTITY_MISMATCH, 200, null);
        }
        username = handle;
    }

    String upload(byte[] png) {
        String boundary = "Threads" + UUID.randomUUID();
        var output = new ByteArrayOutputStream();
        String prefix = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"";
        output.writeBytes((prefix + "published\"\r\n\r\nfalse\r\n" + prefix + "temporary\"\r\n\r\ntrue\r\n" + prefix
                        + "source\"; filename=\"image.png\"\r\nContent-Type: image/png\r\n\r\n")
                .getBytes(UTF_8));
        output.writeBytes(png);
        output.writeBytes(("\r\n--" + boundary + "--\r\n").getBytes(UTF_8));
        var json = graph(UPLOAD, page + "/photos", "multipart/form-data; boundary=" + boundary, output.toByteArray());
        require(!json.has("post_id"));
        photo = id(field(json, "id"));
        require(!photo.equals(page));
        return photo;
    }

    private JsonNode ownedPhoto() {
        var json = get(PHOTO, id(photo), "id,from,images");
        if (!json.path("id").isString()
                || !json.path("from").path("id").isString()
                || !photo.equals(json.path("id").asString())
                || !page.equals(json.path("from").path("id").asString())) {
            throw ImageDiagnostic.rejectedImage(PHOTO_OWNER_MISMATCH);
        }
        return json;
    }

    void inspectSource() {
        images = ownedPhoto().path("images");
    }

    byte[] source(int width, int height) {
        if (!images.isArray() || images.isEmpty() || images.size() > 32) {
            throw ImageDiagnostic.rejectedImage(SOURCE_METADATA_INVALID);
        }
        for (var image : images) {
            if (image.path("width").isInt()
                    && image.path("width").intValue() == width
                    && image.path("height").isInt()
                    && image.path("height").intValue() == height) {
                if (!image.path("source").isString()
                        || image.path("source").asString().isBlank()) {
                    throw ImageDiagnostic.rejectedImage(SOURCE_METADATA_INVALID);
                }
                source = ImageCdn.link(field(image, "source"), false);
                guard.run();
                return ImageCdn.read(wire, source, SOURCE);
            }
        }
        throw ImageDiagnostic.rejectedImage(SOURCE_SIZE_UNAVAILABLE);
    }

    private String send(Step step, String path, String form) {
        return id(field(graph(step, path, "application/x-www-form-urlencoded", form.getBytes(UTF_8)), "id"));
    }

    String create(String caption) {
        return container = send(
                CREATE,
                "me/threads",
                "media_type=IMAGE&image_url=" + URLEncoder.encode(source.toString(), UTF_8)
                        + (caption == null ? "" : "&text=" + URLEncoder.encode(caption, UTF_8)));
    }

    String status() {
        var json = get(STATUS, id(container), "id,status");
        require(container.equals(field(json, "id")));
        return field(json, "status");
    }

    String publish() {
        return post = send(PUBLISH, "me/threads_publish", "creation_id=" + id(container));
    }

    byte[] published(String caption) {
        var json = get(POST, id(post), "id,username,media_type,media_url,text");
        require(post.equals(field(json, "id"))
                && username.equals(field(json, "username"))
                && "IMAGE".equals(field(json, "media_type")));
        var text = json.path("text");
        require(
                caption == null
                        ? text.isMissingNode()
                                || text.isNull()
                                || text.isString() && text.asString().isEmpty()
                        : text.isString() && caption.equals(text.asString()));
        URI media = ImageCdn.link(field(json, "media_url"), true);
        guard.run();
        return ImageCdn.read(wire, media, MEDIA);
    }

    void confirmOwner() {
        page();
        ownedPhoto();
    }

    void delete() {
        var ack = graph(DELETE, id(photo), null, null).path("success");
        require(ack.isBoolean() && ack.booleanValue());
    }
}
