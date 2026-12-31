package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Non-secret settings from an existing named STDIO profile. */
record LocalProfile(
        String userId,
        String tokenMode,
        String application,
        boolean writeEnabled,
        boolean autoRefresh,
        boolean trendingEnabled) {
    static final LocalProfile DRAFT = new LocalProfile("", "manual", null, false, false, false);
    static final int MAX_BYTES = 8192;
    private static final Pattern NAME = Pattern.compile("[a-z][a-z0-9_]{0,31}");
    private static final Set<String> KEYS =
            Set.of("userId", "application", "tokenMode", "writeEnabled", "autoRefresh", "trendingEnabled");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    static boolean validName(String name) {
        return name != null && NAME.matcher(name).matches();
    }

    static LocalProfile parse(byte[] bytes) throws IOException {
        return validate(object(bytes));
    }

    static LocalProfile readDefault(byte[] bytes) throws IOException {
        var root = object(bytes);
        return root.equals(DRAFT.settings()) ? DRAFT : validate(root);
    }

    LocalProfile patch(byte[] bytes) throws IOException {
        var changes = object(bytes);
        if (changes.isEmpty()) {
            throw invalid();
        }
        var merged = settings();
        merged.setAll(changes);
        var updated = validate(merged);
        if (!userId.isEmpty() && !userId.equals(updated.userId())) {
            throw invalid();
        }
        return updated;
    }

    byte[] encode() {
        return JSON.writeValueAsBytes(settings());
    }

    private ObjectNode settings() {
        var result = JSON.createObjectNode();
        result.put("userId", userId);
        result.put("tokenMode", tokenMode);
        if (application != null) {
            result.put("application", application);
        }
        result.put("writeEnabled", writeEnabled);
        result.put("autoRefresh", autoRefresh);
        result.put("trendingEnabled", trendingEnabled);
        return result;
    }

    private static ObjectNode object(byte[] bytes) throws IOException {
        if (bytes.length > MAX_BYTES) {
            throw invalid();
        }
        try {
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
            var root = JSON.readTree(text.toString());
            if (root == null || !root.isObject() || !KEYS.containsAll(root.propertyNames())) {
                throw invalid();
            }
            return (ObjectNode) root;
        } catch (JacksonException | CharacterCodingException ignored) {
            // Parser exceptions may contain arbitrary user-provided text.
            throw invalid();
        }
    }

    private static LocalProfile validate(JsonNode root) throws IOException {
        String userId = string(root, "userId", "");
        String mode = string(root, "tokenMode", "managed");
        String app = string(root, "application", null);
        boolean refresh = flag(root, "autoRefresh");
        if (!userId.matches("[0-9]{1,32}")
                || (app != null && !validName(app))
                || !(mode.equals("managed") || (mode.equals("manual") && !refresh))) {
            throw invalid();
        }
        return new LocalProfile(userId, mode, app, flag(root, "writeEnabled"), refresh, flag(root, "trendingEnabled"));
    }

    private static String string(JsonNode root, String key, String fallback) throws IOException {
        var node = root.get(key);
        if (node == null) {
            return fallback;
        }
        if (!node.isString()) {
            throw invalid();
        }
        return node.stringValue();
    }

    private static boolean flag(JsonNode root, String key) throws IOException {
        var node = root.get(key);
        if (node != null && !node.isBoolean()) {
            throw invalid();
        }
        return node != null && node.booleanValue();
    }

    private static IOException invalid() {
        return new IOException("Invalid local profile settings");
    }

    @Override
    public String toString() {
        return "LocalProfile[redacted]";
    }
}
