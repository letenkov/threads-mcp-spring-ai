package ru.letenkov.threadsmcp.client;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import tools.jackson.databind.json.JsonMapper;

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

/** Local responses only. Dummy credential slots cannot contain user credentials. */
final class SimulatedMeta implements ImageExchange {
    static final String IP = "31.13.70.1";
    static final String PHOTO_URL = "https://preview.fbcdn.net/sample.png?sig=example&n=1";
    static final String THREAD_URL = "https://preview.cdninstagram.com/result.png?sig=example";
    private final String page;
    private final String account;
    private final String caption;
    private final byte[] png;
    private final int width;
    private final int height;
    private boolean deleted;
    private final Grant pageGrant;
    private final Grant threadsGrant;
    static final Set<String> PAGE_SCOPES = Set.of("pages_show_list", "pages_read_engagement", "pages_manage_posts");
    static final Set<String> THREADS_SCOPES = Set.of("threads_basic", "threads_content_publish");

    record Grant(Key audience, boolean valid, Set<String> scopes, boolean createContent) {
        Grant {
            scopes = Set.copyOf(scopes);
        }

        void authorize(Key expected) {
            if (!valid
                    || audience != expected
                    || (expected == Key.PAGE && !createContent)
                    || !scopes.containsAll(expected == Key.PAGE ? PAGE_SCOPES : THREADS_SCOPES)) {
                throw new IllegalStateException();
            }
        }
    }

    SimulatedMeta(String page, String account, String caption, byte[] png, int width, int height) {
        this(
                page,
                account,
                caption,
                png,
                width,
                height,
                new Grant(Key.PAGE, true, PAGE_SCOPES, true),
                new Grant(Key.THREADS, true, THREADS_SCOPES, false));
    }

    SimulatedMeta(
            String page,
            String account,
            String caption,
            byte[] png,
            int width,
            int height,
            Grant pageGrant,
            Grant threadsGrant) {
        this.pageGrant = pageGrant;
        this.threadsGrant = threadsGrant;
        this.page = page;
        this.account = account;
        this.caption = caption;
        this.png = png;
        this.width = width;
        this.height = height;
    }

    @Override
    public List<String> resolve(String host) {
        return List.of(IP);
    }

    static Response json(Object value) {
        return new Response(200, "application/json", JsonMapper.shared().writeValueAsBytes(value), null);
    }

    @Override
    public Response exchange(Request r) {
        String host = r.uri().getHost();
        Key expected =
                switch (host) {
                    case "graph.facebook.com" -> Key.PAGE;
                    case "graph.threads.net" -> Key.THREADS;
                    case "preview.fbcdn.net", "preview.cdninstagram.com" -> Key.NONE;
                    default -> throw new IllegalArgumentException();
                };
        if (r.key() != expected || !"https".equals(r.uri().getScheme())) {
            throw new IllegalStateException();
        }
        if (expected == Key.PAGE) {
            pageGrant.authorize(expected);
        }
        if (expected == Key.THREADS) {
            threadsGrant.authorize(expected);
        }
        return switch (r.step()) {
            case PAGE -> json(Map.of("id", page));
            case PROFILE -> json(Map.of("id", account, "username", "offline_demo"));
            case UPLOAD -> {
                String boundary = r.contentType().split("boundary=", 2)[1];
                int end = r.body().length - ("\r\n--" + boundary + "--\r\n").length();
                if (!Arrays.equals(r.body(), end - png.length, end, png, 0, png.length)) {
                    throw new IllegalStateException();
                }
                yield json(Map.of("id", page.equals("8101") ? "8102" : "8101"));
            }
            case PHOTO -> {
                if (deleted) {
                    throw new IllegalStateException();
                }
                yield json(Map.of(
                        "id",
                        page.equals("8101") ? "8102" : "8101",
                        "from",
                        Map.of("id", page),
                        "images",
                        List.of(Map.of("width", width, "height", height, "source", PHOTO_URL))));
            }
            case SOURCE, MEDIA -> {
                if (!"GET".equals(r.method())
                        || r.key() != Key.NONE
                        || !IP.equals(r.address())
                        || r.step() == SOURCE && deleted
                        || !URI.create(r.step() == SOURCE ? PHOTO_URL : THREAD_URL)
                                .equals(r.uri())) {
                    throw new IllegalStateException();
                }
                yield new Response(200, "image/png", png, IP);
            }
            case CREATE -> {
                Map<String, String> fields = new HashMap<>();
                for (String pair : new String(r.body(), StandardCharsets.UTF_8).split("&")) {
                    var item = pair.split("=", 2);
                    if (fields.put(item[0], URLDecoder.decode(item[1], StandardCharsets.UTF_8)) != null) {
                        throw new IllegalStateException();
                    }
                }
                var form = new HashMap<>(Map.of("media_type", "IMAGE", "image_url", PHOTO_URL));
                if (caption != null) {
                    form.put("text", caption);
                }
                if (!fields.equals(form)) {
                    throw new IllegalStateException();
                }
                yield json(Map.of("id", "8201"));
            }
            case STATUS -> json(Map.of("id", "8201", "status", "FINISHED"));
            case PUBLISH -> {
                if (!"creation_id=8201".equals(new String(r.body(), StandardCharsets.UTF_8))) {
                    throw new IllegalStateException();
                }
                yield json(Map.of("id", "8301"));
            }
            case POST -> json(Map.of(
                    "id",
                    "8301",
                    "username",
                    "offline_demo",
                    "media_type",
                    "IMAGE",
                    "text",
                    caption == null ? "" : caption,
                    "media_url",
                    THREAD_URL));
            case DELETE -> {
                if (deleted) {
                    throw new IllegalStateException();
                }
                deleted = true;
                yield json(Map.of("success", true));
            }
        };
    }
}
