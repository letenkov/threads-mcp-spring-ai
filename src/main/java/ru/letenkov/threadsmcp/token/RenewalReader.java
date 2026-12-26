package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.type.LogicalType;

import static ru.letenkov.threadsmcp.token.TokenFile.invalid;

/** No lock, creation, migration or write capability. Requires an existing v2 record. */
final class RenewalReader {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(
                    DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                    DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES,
                    DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES,
                    DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .withCoercionConfig(
                    LogicalType.Textual, config -> config.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail))
            .build();

    private final TokenFile source;
    private final RenewalSnapshot.Policy policy;

    RenewalReader(Path path, String owner, RenewalSnapshot.Policy policy) throws IOException {
        this(new TokenFile(path, owner), policy);
    }

    RenewalReader(TokenFile source, RenewalSnapshot.Policy policy) {
        this.source = source;
        this.policy = policy;
    }

    String ownerId() {
        return source.ownerId;
    }

    RenewalSnapshot load() throws IOException {
        try {
            var bytes = source.read();
            if (bytes == null) {
                throw invalid();
            }
            var node = (tools.jackson.databind.node.ObjectNode) JSON.readTree(bytes);
            var imported = node.remove("importedAt");
            if (imported != null && !imported.isString()) {
                throw invalid();
            }
            var data = JSON.treeToValue(node, Stored.class);
            if (data == null
                    || data.version != 2
                    || !source.ownerId.equals(data.ownerId)
                    || !"bearer".equals(data.type)
                    || !"LONG".equals(data.kind)
                    || !policy.equals(
                            new RenewalSnapshot.Policy(data.thresholdDays, Duration.parse(data.checkInterval)))) {
                throw invalid();
            }
            var token = new TokenState(
                    data.token,
                    TokenState.Kind.LONG,
                    utc(data.issuedAt),
                    utc(data.expiresAt),
                    utc(data.lastRefreshedAt),
                    data.scopes);
            TokenFile.validate(token);
            return new RenewalSnapshot(
                    token,
                    data.generation,
                    policy,
                    RenewalSnapshot.Phase.valueOf(data.phase),
                    utc(data.retryAt),
                    data.failures,
                    imported == null ? null : utc(imported.asString()));
        } catch (RuntimeException | IOException failure) {
            // Neither parser diagnostics nor filesystem paths may reach the caller.
            throw invalid();
        }
    }

    private static Instant utc(String value) throws IOException {
        if (value == null) {
            return null;
        }
        if (!value.endsWith("Z")) {
            throw invalid();
        }
        return Instant.parse(value);
    }

    private static String timestamp(Instant value) {
        return value == null ? null : value.toString();
    }

    static byte[] encode(String owner, RenewalSnapshot snapshot) throws IOException {
        var token = snapshot.token();
        TokenFile.validate(token);
        try {
            var record = new Stored(
                    2,
                    owner,
                    "bearer",
                    token.accessToken(),
                    token.kind().name(),
                    timestamp(token.issuedAt()),
                    timestamp(token.expiresAt()),
                    timestamp(token.lastRefreshedAt()),
                    token.scopes(),
                    snapshot.generation(),
                    snapshot.policy().thresholdDays(),
                    snapshot.policy().checkInterval().toString(),
                    snapshot.phase().name(),
                    timestamp(snapshot.retryAt()),
                    snapshot.failures());
            if (snapshot.importedAt() == null) {
                return JSON.writeValueAsBytes(record);
            }
            tools.jackson.databind.node.ObjectNode node = JSON.valueToTree(record);
            node.put("importedAt", timestamp(snapshot.importedAt()));
            return JSON.writeValueAsBytes(node);
        } catch (RuntimeException failure) {
            throw invalid();
        }
    }

    private record Stored(
            int version,
            String ownerId,
            String type,
            String token,
            String kind,
            String issuedAt,
            String expiresAt,
            String lastRefreshedAt,
            Set<String> scopes,
            long generation,
            int thresholdDays,
            String checkInterval,
            String phase,
            String retryAt,
            int failures) {
        @Override
        public String toString() {
            return "Stored[redacted]";
        }
    }
}
