package fixture;

import java.util.Map;

import org.springframework.boot.SpringApplication;
import tools.jackson.databind.JsonNode;

import ru.letenkov.threadsmcp.ThreadsMcpApplication;
import ru.letenkov.threadsmcp.client.QuotaFixture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

public class CombinedReads extends QuotaFixture {
    @FunctionalInterface
    public interface Caller {
        JsonNode call(int id, String tool, Map<String, ?> args, boolean error) throws Exception;
    }

    public CombinedReads() {
        for (int i = 0; i < 5; i++) {
            expectOwner();
            if (i == 0) {
                expectPost(503);
            }
            expectPost(200);
        }
        for (int i = 0; i < 2; i++) {
            expectOwner();
            expectPost(404);
        }
        expectProfileRateLimit();
    }

    public static void main(String[] args) {
        SpringApplication.run(new Class<?>[] {ThreadsMcpApplication.class, CombinedReads.class}, args);
    }

    public static void verifyReads(Caller caller) throws Exception {
        String tool = "threads_get_thread";
        var args = Map.of("threadId", "123");
        int id = 3;
        for (int i = 0; i < 5; i++) {
            assertEquals("123", caller.call(id++, tool, args, false).path("id").asString());
        }
        for (String code : new String[] {"NOT_FOUND", "NOT_FOUND", "AGENT_LOOP_DETECTED"}) {
            var error = caller.call(id++, tool, args, true);
            assertEquals(code, error.path("code").asString());
            assertFalse(error.path("retryable").asBoolean(true));
        }
        var quota = caller.call(id++, "threads_get_profile", Map.of(), true);
        assertEquals("RATE_LIMITED", quota.path("code").asString());
        var blocked = caller.call(id, tool, args, true);
        assertEquals("RATE_LIMITED", blocked.path("code").asString());
        assertEquals(60, blocked.path("retryAfterSeconds").asInt());
    }
}
