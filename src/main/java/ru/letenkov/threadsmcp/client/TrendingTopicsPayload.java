package ru.letenkov.threadsmcp.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Code;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

/** Strict decoding of the country-specific Trending Topics response. */
final class TrendingTopicsPayload {
    static final List<String> COUNTRIES = List.of("BR", "JP", "TW", "US", "VN");
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();

    private TrendingTopicsPayload() {}

    record Topic(String trendId, String title, String description) {
        Map<String, String> fields() {
            return description == null
                    ? Map.of("trendId", trendId, "title", title)
                    : Map.of("trendId", trendId, "title", title, "description", description);
        }

        @Override
        public String toString() {
            return "Topic[redacted]";
        }
    }

    static List<Topic> topics(JsonNode body, String country) {
        if (body == null || !body.path("trends").isArray()) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
        var result = new ArrayList<Topic>();
        for (JsonNode item : body.path("trends")) {
            String id = required(item, "trend_id");
            if (!id.matches("[0-9]+")) {
                throw new Failure(Code.UPSTREAM_ERROR);
            }
            String description =
                    country.equals("JP") && !item.has("description") ? null : required(item, "description");
            result.add(new Topic(id, required(item, "title"), description));
        }
        return List.copyOf(result);
    }

    static JsonNode parse(String text) {
        try {
            return text == null ? null : JSON.readTree(text);
        } catch (JacksonException invalid) {
            // HTTP status still determines the error for an unreadable rejection.
            return null;
        }
    }

    private static String required(JsonNode item, String field) {
        var value = item.path(field);
        if (!value.isString() || value.asString().isBlank()) {
            throw new Failure(Code.UPSTREAM_ERROR);
        }
        return value.asString();
    }
}
