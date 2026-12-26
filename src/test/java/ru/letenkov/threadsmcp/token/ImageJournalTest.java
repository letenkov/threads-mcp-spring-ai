package ru.letenkov.threadsmcp.token;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.ALREADY_PUBLISHED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.IMAGE_UNRESOLVED;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_BUSY;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.PUBLISH_STATE_UNAVAILABLE;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.SIMULATION_UNRESOLVED;

class ImageJournalTest {
    @TempDir
    Path temp;

    Path dir;
    Path file;
    ImageJournal journal;

    @BeforeEach
    void setup() throws Exception {
        dir = temp.toRealPath();
        file = dir.resolve("image-simulation.json");
        journal = new ImageJournal(dir, Clock.systemUTC());
    }

    @Test
    void missingGuardNeverReinitializesAnExistingJournal() throws Exception {
        journal.locked(true, session -> null);
        byte[] before = Files.readAllBytes(file);
        Path guard = dir.resolve("image-simulation.lock");
        Files.delete(guard);

        var failure = assertThrows(Failure.class, () -> journal.locked(true, session -> fail()));
        assertEquals(PUBLISH_STATE_UNAVAILABLE, failure.problem.code());
        assertTrue(Files.notExists(guard));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void liveIntentIsIndependentAndCannotBeAcknowledgedAsSimulation() {
        var live = journal.publications();
        byte[] png = {1, 2};
        live.execute("42", null, png, op -> {
            op.advance(ImageJournal.Phase.UPLOADING, null);
            return null;
        });
        assertTrue(Files.exists(dir.resolve("image-publication.json")));
        assertFalse(Files.exists(file));
        assertEquals(
                IMAGE_UNRESOLVED,
                assertThrows(Failure.class, () -> live.execute("42", null, png, op -> fail()))
                        .problem
                        .code());
        var entry = live.inspect().getFirst();
        assertThrows(Failure.class, () -> live.acknowledge(entry));
        journal.execute("42", null, png, op -> null);
        assertEquals(entry, live.inspect().getFirst());
    }

    @Test
    void inspectionNeverInitializesAndLockIsExclusive() throws Exception {
        assertThrows(Failure.class, journal::inspect);
        assertFalse(Files.exists(dir.resolve("image-simulation.lock")));
        journal.locked(true, session -> {
            assertEquals(
                    PUBLISH_BUSY,
                    assertThrows(Failure.class, journal::inspect).problem.code());
            session.save();
            return null;
        });
        assertTrue(journal.inspect().isEmpty());
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
        assertFalse(Files.exists(dir.resolve("publish.json")));
        Files.delete(file);
        assertThrows(Failure.class, () -> journal.locked(true, s -> null));
    }

    @Test
    void corruptionAndUnsafePermissionsStopBeforeAction() throws Exception {
        journal.locked(true, s -> null);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-r--r--"));
        assertThrows(Failure.class, journal::inspect);
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        Files.writeString(file, "{}");
        assertThrows(Failure.class, () -> journal.locked(true, s -> fail()));
        assertEquals("{}", Files.readString(file));
    }

    @Test
    void diskFullLeavesLastDurableIntentAndNoTempFile() throws Exception {
        var count = new java.util.concurrent.atomic.AtomicInteger();
        var failing = new ImageJournal(dir, Clock.systemUTC(), (from, to) -> {
            if (count.incrementAndGet() == 3) {
                throw new java.io.IOException("No space left on device");
            }
            FileTokenStore.ATOMIC.move(from, to);
        });
        var error = assertThrows(
                Failure.class,
                () -> failing.execute("42", null, new byte[1], op -> {
                    op.advance(ImageJournal.Phase.UPLOADING, null);
                    op.advance(ImageJournal.Phase.UPLOADED, "10");
                    return fail();
                }));
        assertEquals(PUBLISH_STATE_UNAVAILABLE, error.problem.code());
        assertEquals(ImageJournal.Phase.UPLOADING, journal.inspect().getFirst().phase());
        try (var files = Files.list(dir)) {
            assertEquals(2, files.count());
        }
        assertEquals(
                SIMULATION_UNRESOLVED,
                assertThrows(Failure.class, () -> journal.execute("42", null, new byte[1], op -> fail()))
                        .problem
                        .code());
    }

    @Test
    void changedValidJsonCannotEraseAnUnfinishedOperation() throws Exception {
        journal.execute("42", null, new byte[1], op -> {
            op.advance(ImageJournal.Phase.UPLOADING, null);
            return null;
        });
        Files.writeString(file, Files.readString(file).replace("UPLOADING", "RESERVED"));
        assertThrows(Failure.class, journal::inspect);
    }

    @Test
    void fullJournalRefusesReservationBeforeCallback() {
        journal.locked(true, session -> null);
        assertThrows(Failure.class, () -> {
            Files.write(file, new byte[1_048_577]);
            journal.execute("42", null, new byte[1], op -> fail());
        });
    }

    private ImageJournal.Entry interrupted(ImageJournal target, ImageJournal.Phase phase) {
        target.execute("42", null, new byte[] {1}, op -> {
            for (var next : java.util.List.of(
                    ImageJournal.Phase.UPLOADING,
                    ImageJournal.Phase.UPLOADED,
                    ImageJournal.Phase.CREATING,
                    ImageJournal.Phase.CREATED,
                    ImageJournal.Phase.PUBLISHING,
                    ImageJournal.Phase.PUBLISHED,
                    ImageJournal.Phase.VERIFIED,
                    ImageJournal.Phase.DELETING,
                    ImageJournal.Phase.DELETED,
                    ImageJournal.Phase.COMPLETE)) {
                op.advance(
                        next,
                        switch (next) {
                            case UPLOADED -> "11";
                            case CREATED -> "22";
                            case PUBLISHED -> "33";
                            default -> null;
                        });
                if (next == phase) {
                    break;
                }
            }
            return null;
        });
        return target.inspect().getFirst();
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = ImageJournal.Phase.class,
            names = {"PUBLISHED", "VERIFIED", "DELETING", "DELETED"})
    void ownerReviewRetainsIdsAndBlocksReplay(ImageJournal.Phase phase) {
        var live = journal.publications();
        var entry = interrupted(live, phase);
        var answers =
                java.util.List.of("VERIFIED 33 DELETED 11", entry.operationId()).iterator();
        var output = new java.io.ByteArrayOutputStream();
        ImageMaintenance.review(live, entry.operationId(), answers::next, new java.io.PrintStream(output));
        assertTrue(output.toString().contains("RECONCILED"));
        assertFalse(output.toString().contains(entry.fingerprint()));
        var reviewed = live.inspect().getFirst();
        assertEquals(ImageJournal.Phase.RECONCILED, reviewed.phase());
        assertEquals(entry.operationId(), reviewed.operationId());
        assertEquals(entry.fingerprint(), reviewed.fingerprint());
        assertEquals("11", reviewed.photo());
        assertEquals("22", reviewed.container());
        assertEquals("33", reviewed.post());
        assertThrows(Failure.class, () -> live.reconcile(entry));
        assertThrows(Failure.class, () -> live.reconcile(reviewed));
        var expiry = reviewed.updatedAt().plusSeconds(86400);
        var before = new ImageJournal(dir, Clock.fixed(expiry.minusMillis(1), java.time.ZoneOffset.UTC)).publications();
        assertEquals(
                ALREADY_PUBLISHED,
                assertThrows(Failure.class, () -> before.execute("42", null, new byte[] {1}, op -> fail()))
                        .problem
                        .code());
        var after = new ImageJournal(dir, Clock.fixed(expiry, java.time.ZoneOffset.UTC)).publications();
        after.execute("42", null, new byte[] {1}, op -> null);
        assertEquals(1, after.inspect().size());
    }

    @Test
    void ownerReviewFailsClosed() {
        var live = journal.publications();
        var entry = interrupted(live, ImageJournal.Phase.DELETING);
        var id = entry.operationId();
        for (String answer :
                new String[] {null, "", "VERIFIED 34 DELETED 11", "VERIFIED 33 DELETED 12", "VERIFIED 33 DELETED 11"}) {
            var answers = java.util.Arrays.asList(answer, "wrong-id").iterator();
            ImageMaintenance.review(live, id, answers::next, System.err);
            assertEquals(entry, live.inspect().getFirst());
        }
        live.locked(false, session -> {
            assertEquals(
                    PUBLISH_BUSY,
                    assertThrows(Failure.class, () -> live.reconcile(entry))
                            .problem
                            .code());
            return null;
        });
        var broken = new ImageJournal(dir, Clock.systemUTC(), (a, b) -> {
                    throw new java.io.IOException();
                })
                .publications();
        assertThrows(Failure.class, () -> broken.reconcile(entry));
        assertEquals(entry, live.inspect().getFirst());
        assertThrows(Failure.class, () -> journal.reconcile(interrupted(journal, ImageJournal.Phase.DELETING)));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(
            value = ImageJournal.Phase.class,
            names = {"UPLOADING", "PUBLISHING", "COMPLETE"})
    void noManualReviewForMissingPostOrCompletedOperation(ImageJournal.Phase phase) {
        var live = journal.publications();
        var entry = interrupted(live, phase);
        ImageMaintenance.review(live, entry.operationId(), () -> fail(), System.err);
        assertThrows(Failure.class, () -> live.reconcile(entry));
        assertEquals(entry, live.inspect().getFirst());
    }
}
