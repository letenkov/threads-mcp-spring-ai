package ru.letenkov.threadsmcp.client;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TrendingLiveReadTest {
    private static final String TOKEN = "private-marker";
    private final HttpClient client = mock(HttpClient.class);
    private final TrendingPreview server = new TrendingPreview(new TrendingLiveRead(TOKEN, client, Clock.systemUTC()));

    @SuppressWarnings("unchecked")
    private void reply(int status, String body) throws Exception {
        HttpResponse<InputStream> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(response.headers()).thenReturn(HttpHeaders.of(Map.of("Retry-After", List.of("30")), (k, v) -> true));
        when(response.body()).thenAnswer(call -> new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
        when(client.send(any(), org.mockito.ArgumentMatchers.<HttpResponse.BodyHandler<InputStream>>any()))
                .thenReturn(response);
    }

    private JsonNode call(String country, boolean error) {
        var result = server.call(Map.of("countryCode", country));
        assertEquals(error, result.isError());
        var json = JsonMapper.shared().valueToTree(result);
        assertFalse(json.toString().contains(TOKEN));
        assertEquals(
                json.path("structuredContent"),
                JsonMapper.shared().readTree(json.at("/content/0/text").asString()));
        return json.path("structuredContent");
    }

    @Test
    void requiresSeparateCredentialAndValidCountry() {
        for (String token : new String[] {null, "", "a\nb", "a b", "a".repeat(8193)}) {
            assertThrows(IllegalArgumentException.class, () -> new TrendingLiveRead(token, client, Clock.systemUTC()));
        }
        assertEquals("INVALID_ARGUMENT", call("US&extra", true).path("code").asString());
        verifyNoInteractions(client);
    }

    @ParameterizedTest
    @ValueSource(strings = {"US", "JP", "BR", "VN", "TW"})
    void realHandlerUsesOnlySuppliedTransportData(String country) throws Exception {
        String desc = country.equals("JP") ? "" : ",\"description\":\"test\"";
        reply(200, "{\"trends\":[{\"trend_id\":\"0007\",\"title\":\"月\",\"extra\":\"private-marker\"" + desc + "}]}");
        var data = call(country, false);
        assertEquals(country, data.path("countryCode").asString());
        assertEquals(2, data.size());
        var item = data.at("/trends/0");
        assertEquals("0007", item.path("trendId").asString());
        assertEquals("月", item.path("title").asString());
        assertEquals(!country.equals("JP"), item.has("description"));
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(request.capture(), any());
        var sent = request.getValue();
        assertEquals("GET", sent.method());
        assertEquals(
                "https://graph.threads.com/v1.0/trending_topics?country_code=" + country,
                sent.uri().toString());
        assertTrue(sent.headers().firstValue("Authorization").orElseThrow().equals("Bearer " + TOKEN));
    }

    @ParameterizedTest
    @CsvSource({
        "302,UPSTREAM_ERROR",
        "401,NOT_AUTHORIZED",
        "403,PERMISSION_DENIED",
        "429,RATE_LIMITED",
        "500,UPSTREAM_ERROR"
    })
    void rejectionNeverFallsBackToFixtures(int status, String code) throws Exception {
        reply(status, "{\"error\":{\"message\":\"private-marker\"}}");
        assertEquals(code, call("JP", true).path("code").asString());
        if (status == 401 || status == 403 || status == 429) {
            assertEquals(code, call("US", true).path("code").asString());
        }
        verify(client).send(any(), any());
    }

    @Test
    void transportExceptionIsRedacted() throws Exception {
        when(client.send(any(), any())).thenThrow(new IOException(TOKEN));
        assertEquals("UPSTREAM_ERROR", call("US", true).path("code").asString());
    }

    @Test
    void emptyListAndLocalQuota() throws Exception {
        reply(200, "{\"trends\":[]}");
        for (int i = 0; i < 5; i++) {
            assertTrue(call("US", false).path("trends").isEmpty());
        }
        assertEquals("RATE_LIMITED", call("US", true).path("code").asString());
        verify(client, times(5)).send(any(), any());
    }

    @Test
    void rejectsMalformedOversizedOrReflectedSecrets() throws Exception {
        for (String body : new String[] {
            "bad", "{}", "x".repeat(1048577), "{\"trends\":[{\"trend_id\":\"1\",\"title\":\"private-marker\"}]}"
        }) {
            reply(200, body);
            assertEquals("UPSTREAM_ERROR", call("JP", true).path("code").asString());
        }
    }
}
