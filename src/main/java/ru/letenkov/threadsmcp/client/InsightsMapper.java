package ru.letenkov.threadsmcp.client;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.Breakdown;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.DimensionResult;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.Insight;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.LinkTotalValue;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.Value;

import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;
import static ru.letenkov.threadsmcp.client.ThreadsApiClient.DEMOGRAPHICS;
import static ru.letenkov.threadsmcp.client.ThreadsApiClient.field;
import static ru.letenkov.threadsmcp.client.ThreadsApiClient.required;

/** Preserve upstream order and missing values without synthesizing totals or absent metrics. */
final class InsightsMapper {
    private InsightsMapper() {}

    static List<Insight> map(JsonNode rows, List<String> metrics, String breakdown) {
        var items = new ArrayList<Insight>();
        var seen = new HashSet<String>();
        for (var row : rows) {
            String name = required(row, "name");
            if (!metrics.contains(name)) {
                continue;
            }
            if (!seen.add(name)) {
                throw new Failure(UPSTREAM_ERROR);
            }
            items.add(insight(name, row, breakdown));
        }
        return List.copyOf(items);
    }

    private static Insight insight(String name, JsonNode node, String breakdown) {
        var series = node.path("values");
        List<Value> values = series.isArray()
                ? series.valueStream()
                        .map(v -> new Value(count(v), field(v, "end_time")))
                        .toList()
                : null;
        var total = node.path("total_value");
        return new Insight(
                name,
                field(node, "period"),
                values,
                count(total),
                "clicks".equals(name) ? linkTotals(node.path("link_total_values")) : null,
                DEMOGRAPHICS.equals(name) ? breakdowns(total, breakdown) : null);
    }

    private static List<Breakdown> breakdowns(JsonNode total, String requested) {
        if (total.isMissingNode() || total.isNull()) {
            return null;
        }
        if (!total.isObject()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        var groups = total.path("breakdowns");
        if (groups.isMissingNode() || groups.isNull()) {
            return null;
        }
        if (!groups.isArray()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return groups.valueStream().map(group -> breakdown(group, requested)).toList();
    }

    private static Breakdown breakdown(JsonNode group, String requested) {
        String key = dimension(group.path("dimension_keys"));
        var results = group.path("results");
        if (!key.equals(requested) || !results.isArray()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return new Breakdown(
                List.of(key),
                results.valueStream().map(InsightsMapper::dimensionResult).toList());
    }

    private static DimensionResult dimensionResult(JsonNode row) {
        return new DimensionResult(List.of(dimension(row.path("dimension_values"))), count(row));
    }

    private static String dimension(JsonNode array) {
        if (!array.isArray() || array.size() != 1 || !array.get(0).isString()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return array.get(0).asString();
    }

    private static List<LinkTotalValue> linkTotals(JsonNode links) {
        if (links.isMissingNode() || links.isNull()) {
            return null;
        }
        if (!links.isArray()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return links.valueStream()
                .map(row -> new LinkTotalValue(required(row, "link_url"), count(row)))
                .toList();
    }

    private static Long count(JsonNode node) {
        var n = node.path("value");
        if (n.isMissingNode() || n.isNull()) {
            return null;
        }
        if (!n.isIntegralNumber() || !n.canConvertToLong()) {
            throw new Failure(UPSTREAM_ERROR);
        }
        return n.asLong();
    }
}
