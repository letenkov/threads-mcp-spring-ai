package ru.letenkov.threadsmcp.token;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageSettingsTest {
    private static final String SECRET = "synthetic-page-credential-123";
    private static final String INPUT = "images.enabled=true\nimages.directory=/home/demo/Threads Media\n"
            + "facebook.page-id=73\nfacebook.page-access-token=" + SECRET + "\n";

    private ImageSettings parse(String config) throws Exception {
        return ImageSettings.parse(Path.of("/home/demo"), "42", config.getBytes(UTF_8));
    }

    @Test
    void requiresExplicitModeAndExcludesSecrets() throws Exception {
        assertFalse(parse(INPUT).live());
        assertFalse(parse(INPUT + "images.mode=simulation").live());
        assertThrows(IOException.class, () -> parse(INPUT + "images.mode=live"));
        assertThrows(IOException.class, () -> parse(INPUT + "images.mode=LIVE"));
        var live = parse(INPUT.replace(SECRET, "private-fixture-token-123") + "images.mode=live");
        assertTrue(live.live());
        assertFalse(tools.jackson.databind.json.JsonMapper.shared()
                .writeValueAsString(live)
                .contains("private-fixture"));
    }

    @Test
    void redactsAndBindsEachSetting() throws Exception {
        var settings = parse(INPUT);
        assertEquals("42", settings.account());
        assertEquals("73", settings.page());
        assertEquals("ImageSettings[redacted]", settings.toString());
        assertEquals(settings, parse(INPUT));
        assertNull(parse("images.enabled=false"));
        assertNotEquals(settings, parse(INPUT.replace(SECRET, SECRET + "2")));
        assertNotEquals(settings, parse(INPUT.replace("73", "74")));
        assertNotEquals(settings, parse(INPUT.replace("Threads Media", "Other")));
    }

    @Test
    void rejectsMalformedSettingsWithoutEchoingInput() {
        for (String invalid : List.of(
                INPUT + "images.enabled=true",
                INPUT + "unknown=1",
                INPUT.replace("true", "yes"),
                INPUT.replace("73", "-1"),
                INPUT.replace(SECRET, "YOUR_PAGE_ACCESS_TOKEN"),
                INPUT.replace(SECRET, "short"),
                INPUT.replace("Threads Media", ".threads-mcp"),
                INPUT.replace("Threads Media", "../other"),
                INPUT.replace("/home/demo/Threads Media", "/home/demo"),
                INPUT.replace("/home/demo/", ""),
                INPUT.replace("Threads Media", "a\u202Eb"),
                INPUT.replace("Threads Media", "sub/file"))) {
            var failure = assertThrows(IOException.class, () -> parse(invalid));
            assertFalse(failure.toString().contains(SECRET));
        }
    }
}
