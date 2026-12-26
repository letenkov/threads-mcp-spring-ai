package ru.letenkov.threadsmcp.token;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_SIMULATED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.SIMULATION_UNRESOLVED;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.COMPLETE;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.CREATED;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.CREATING;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.DELETED;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.DELETING;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.PUBLISHED;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.PUBLISHING;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.UPLOADED;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.UPLOADING;
import static ru.letenkov.threadsmcp.token.ImageJournal.Phase.VERIFIED;

class ImageRepeatTest {
    @TempDir
    Path temp;

    private static final byte[] PNG = {1, 2, 3};

    private ImageJournal at(long seconds) throws Exception {
        return new ImageJournal(temp.toRealPath(), Clock.fixed(Instant.ofEpochSecond(seconds), ZoneOffset.UTC));
    }

    private String complete(ImageJournal.Operation op) {
        op.advance(UPLOADING, null);
        op.advance(UPLOADED, "10");
        op.advance(CREATING, null);
        op.advance(CREATED, "20");
        op.advance(PUBLISHING, null);
        op.advance(PUBLISHED, "30");
        op.advance(VERIFIED, null);
        op.advance(DELETING, null);
        op.advance(DELETED, null);
        op.advance(COMPLETE, null);
        return op.id();
    }

    @Test
    void exactIdentityAndBoundary() throws Exception {
        var journal = at(0);
        String id = journal.execute("1", "🌿\n", PNG, this::complete);
        assertEquals(
                ALREADY_SIMULATED,
                assertThrows(Failure.class, () -> at(86399).execute("1", "🌿\n", PNG.clone(), op -> fail()))
                        .problem
                        .code());
        journal.execute("1", "🌿", PNG, this::complete);
        journal.execute("2", "🌿\n", PNG, this::complete);
        journal.execute("1", "🌿\n", new byte[] {1, 2}, this::complete);
        assertEquals(4, journal.inspect().size());
        assertNotEquals(id, at(86400).execute("1", "🌿\n", PNG, this::complete));
        assertEquals(1, at(86400).inspect().size());
    }

    @Test
    void incompleteNeverExpiresOrAllowsSkippingAhead() throws Exception {
        assertThrows(Failure.class, () -> at(0).execute("1", null, PNG, op -> {
            op.advance(UPLOADING, null);
            op.advance(PUBLISHED, "10");
            return null;
        }));
        assertEquals(UPLOADING, at(0).inspect().getFirst().phase());
        assertEquals(
                SIMULATION_UNRESOLVED,
                assertThrows(Failure.class, () -> at(9999999).execute("1", null, PNG, op -> fail()))
                        .problem
                        .code());
    }

    @Test
    void ownerReviewIsLocalAndCannotBypassConfirmedWindow() throws Exception {
        var journal = at(0);
        journal.execute("1", null, PNG, op -> {
            op.advance(UPLOADING, null);
            op.advance(UPLOADED, "10");
            op.advance(CREATING, null);
            op.advance(CREATED, "20");
            op.advance(PUBLISHING, null);
            op.advance(PUBLISHED, "30");
            return null;
        });
        var bytes = Files.readAllBytes(temp.resolve("image-simulation.json"));
        var entry = at(1).inspect().getFirst();
        assertEquals("30", entry.post());
        assertThrows(Failure.class, () -> at(86399).acknowledge(entry));
        assertArrayEquals(bytes, Files.readAllBytes(temp.resolve("image-simulation.json")));
        at(86400).acknowledge(entry);
        assertTrue(at(86400).inspect().isEmpty());
        assertThrows(Failure.class, () -> at(86400).acknowledge(entry));
    }
}
