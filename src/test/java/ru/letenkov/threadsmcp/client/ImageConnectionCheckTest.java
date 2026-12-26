package ru.letenkov.threadsmcp.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import ru.letenkov.threadsmcp.client.ImagePublication.Stage;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.PAGE;
import static ru.letenkov.threadsmcp.client.ImageExchange.Step.PROFILE;
import static ru.letenkov.threadsmcp.client.SimulatedMeta.json;

class ImageConnectionCheckTest implements ImageExchange {
    private final List<Request> calls = new ArrayList<>();
    private final SimulatedMeta server = new SimulatedMeta("73", "42", "", new byte[0], 0, 0);
    private Function<Request, Response> respond = server::exchange;

    @Override
    public List<String> resolve(String host) {
        return fail("Identity checks must not resolve a CDN address");
    }

    @Override
    public Response exchange(Request request) {
        assertEquals("GET", request.method());
        assertNull(request.body());
        calls.add(request);
        assertTrue(request.step() == PROFILE || request.step() == PAGE);
        return respond.apply(request);
    }

    private ImageConnectionCheck.ImageConnection checkConnection() {
        return ImageConnectionCheck.checkIdentities(new ImageApi(this, "73", "42", () -> {}));
    }

    @Test
    void revokedAccessAfterProfileStopsBeforePageRequest() {
        var api = new ImageApi(this, "73", "42", () -> {
            if (!calls.isEmpty()) {
                throw new IllegalStateException("private configuration changed");
            }
        });
        var result = ImageConnectionCheck.checkIdentities(api);
        assertEquals(List.of(PROFILE), calls.stream().map(Request::step).toList());
        assertEquals(Stage.FACEBOOK_PAGE, result.stage());
        assertTrue(result.threadsVerified());
        assertFalse(result.pageVerified());
        assertEquals(ImageDiagnostic.Reason.CHECK_FAILED, result.diagnostic().reason());
        assertFalse(result.toString().contains("private configuration"));
    }

    @Test
    void connectionUsesOnlyTwoIdentityReads() {
        var result = checkConnection();
        assertEquals(List.of(PROFILE, PAGE), calls.stream().map(Request::step).toList());
        assertTrue(result.threadsVerified() && result.pageVerified());
        assertEquals("IDENTITIES_VERIFIED", result.code());
        assertNull(result.diagnostic());
    }

    @Test
    void malformedPageResponseHasNoInventedApiCode() {
        respond = request -> request.step() == PAGE
                ? new Response(503, "text/html", "sensitive".getBytes(UTF_8), null)
                : server.exchange(request);
        var result = checkConnection();
        assertEquals(Stage.FACEBOOK_PAGE, result.stage());
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.HTTP_ERROR, 503, null), result.diagnostic());
    }

    @Test
    void networkFailureHasNoInventedHttpStatus() {
        respond = request -> {
            throw ImageDiagnostic.stop(ImageDiagnostic.Reason.TLS_BEFORE_SEND);
        };
        var result = checkConnection();
        assertEquals(Stage.THREADS_PROFILE, result.stage());
        assertEquals(new ImageDiagnostic(ImageDiagnostic.Reason.TLS_BEFORE_SEND, null, null), result.diagnostic());
    }

    @ParameterizedTest
    @EnumSource(
            value = Step.class,
            names = {"PAGE", "PROFILE"})
    void connectionStopsAtFirstWrongIdentity(Step step) {
        var other = json(Map.of("id", "9", "username", "other"));
        respond = request -> request.step() == step ? other : server.exchange(request);
        var result = checkConnection();
        assertEquals(
                step == PROFILE ? List.of(PROFILE) : List.of(PROFILE, PAGE),
                calls.stream().map(Request::step).toList());
        assertEquals(step == PROFILE ? Stage.THREADS_PROFILE : Stage.FACEBOOK_PAGE, result.stage());
        assertEquals(
                ImageDiagnostic.Reason.IDENTITY_MISMATCH, result.diagnostic().reason());
    }
}
