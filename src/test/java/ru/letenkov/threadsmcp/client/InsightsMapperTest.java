package ru.letenkov.threadsmcp.client;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.DimensionResult;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.LinkTotalValue;
import ru.letenkov.threadsmcp.client.ThreadsApiClient.Value;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.UPSTREAM_ERROR;

class InsightsMapperTest {
    private static final JsonMapper JSON = JsonMapper.shared();

    @Test
    void preservesSeriesGapsAndZeroWithoutInventingTotals() {
        var rows = JSON.readTree(
                """
                [{"name":"views","values":[{},{"value":null},{"value":0,"end_time":"day-end"}]}]
                """);
        var items = InsightsMapper.map(rows, List.of("likes", "views"), null);
        assertEquals(1, items.size());
        var views = items.getFirst();
        assertEquals("views", views.metric());
        assertNull(views.totalValue());
        assertEquals(List.of(new Value(null, null), new Value(null, null), new Value(0L, "day-end")), views.values());
    }

    @Test
    void keepsRepeatedLinksAndMissingClickCounts() {
        var rows = JSON.readTree(
                """
                [{"name":"clicks","link_total_values":[
                  {"link_url":"https://example.org/"},{"link_url":"https://example.org/","value":0}]}]
                """);
        var clicks = InsightsMapper.map(rows, List.of("clicks"), null).getFirst();
        assertNull(clicks.totalValue());
        assertEquals(
                List.of(
                        new LinkTotalValue("https://example.org/", null),
                        new LinkTotalValue("https://example.org/", 0L)),
                clicks.linkTotalValues());
    }

    @Test
    void distinguishesMissingAndZeroAudienceCounts() {
        var rows = JSON.readTree(
                """
                [{"name":"follower_demographics","total_value":{"breakdowns":[
                  {"dimension_keys":["age"],"results":[
                    {"dimension_values":["18-24"]},{"dimension_values":["25-34"],"value":0}]}]}}]
                """);
        var audience = InsightsMapper.map(rows, List.of("follower_demographics"), "age")
                .getFirst();
        assertNull(audience.totalValue());
        assertEquals(
                List.of(new DimensionResult(List.of("18-24"), null), new DimensionResult(List.of("25-34"), 0L)),
                audience.breakdowns().getFirst().results());
    }

    @ParameterizedTest
    @ValueSource(strings = {"1.5", "\"0\"", "9223372036854775808"})
    void rejectsCountsThatCannotBeReadAsLong(String count) {
        var rows = JSON.readTree(
                """
                [{"name":"views","total_value":{"value":%s}}]
                """.formatted(count));
        var error = assertThrows(Failure.class, () -> InsightsMapper.map(rows, List.of("views"), null));
        assertEquals(UPSTREAM_ERROR, error.problem.code());
    }
}
