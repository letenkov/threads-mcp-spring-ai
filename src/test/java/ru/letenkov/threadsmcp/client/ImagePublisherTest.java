package ru.letenkov.threadsmcp.client;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.RestClient;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ImagePublication.Input;
import ru.letenkov.threadsmcp.config.ThreadsProperties;
import ru.letenkov.threadsmcp.token.ImageJournal;
import ru.letenkov.threadsmcp.token.ImageSettings;
import ru.letenkov.threadsmcp.token.TokenState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_SIMULATED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.NOT_AUTHORIZED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PERMISSION_DENIED;

class ImagePublisherTest {
    private static final String TOKEN = "fixture-token";
    private static final byte[] PNG = {(byte) 137, 80, 78, 71, 13, 10, 26, 10, 42};
    private final Input input = new Input(PNG, 4, 2, "private caption", bytes -> Arrays.equals(PNG, bytes));
    private final AtomicReference<TokenState> current = new AtomicReference<>(grantedToken());

    @TempDir
    Path temp;

    private static TokenState grantedToken() {
        return new TokenState(
                TOKEN, TokenState.Kind.LONG, null, null, null, Set.of("threads_basic", "threads_content_publish"));
    }

    private ThreadsApiClient client() {
        var config = new ThreadsProperties(TOKEN, "42", "v1.0", Duration.ofSeconds(5), Duration.ofSeconds(30));
        return new ThreadsApiClient(config, RestClient.create(), Clock.systemUTC(), current::get);
    }

    @ParameterizedTest
    @CsvSource({"43,fixture-token", "42,other-token"})
    void changedIdentityStopsBeforeReservation(String account, String token) throws IOException {
        var settings = new ImageSettings(temp, account, "73", "test", "fixture-page", token);
        var journal = new ImageJournal(temp.toRealPath(), Clock.systemUTC()).publications();
        var failure =
                assertThrows(Failure.class, () -> ImagePublisher.publish(client(), settings, journal, input, () -> {}));
        assertEquals(PERMISSION_DENIED, failure.problem.code());
        assertFalse(Files.exists(temp.resolve("image-publication.json")));
    }

    @Test
    void refreshedGenerationInvalidatesGuardEvenWithSameTokenValue() {
        var guard = client().desktopWriteGuard("42", TOKEN, () -> {});
        current.set(grantedToken());
        assertEquals(
                NOT_AUTHORIZED, assertThrows(Failure.class, guard::run).problem.code());
    }

    @Test
    void simulationHidesPostIdAndBlocksReplay() throws IOException {
        var journal = new ImageJournal(temp.toRealPath(), Clock.systemUTC());
        var result = ImagePublisher.simulate("73", "42", journal, input, () -> {});
        assertTrue(result.complete());
        assertNull(result.postId());
        assertFalse(input.toString().contains(input.caption()));
        var failure = assertThrows(Failure.class, () -> ImagePublisher.simulate("73", "42", journal, input, () -> {}));
        assertEquals(ALREADY_SIMULATED, failure.problem.code());
        assertFalse(Files.exists(temp.resolve("image-publication.json")));
    }
}
