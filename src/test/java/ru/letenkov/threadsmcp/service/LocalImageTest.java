package ru.letenkov.threadsmcp.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.CRC32;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import ru.letenkov.threadsmcp.client.ApiErrorMapper.Failure;
import ru.letenkov.threadsmcp.client.ApiErrorMapper.ImageReason;
import ru.letenkov.threadsmcp.token.ImageJournal;
import ru.letenkov.threadsmcp.token.ImageSettings;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.INVALID_DRAFT;
import static ru.letenkov.threadsmcp.client.ApiErrorMapper.Code.WRITE_DISABLED;

class LocalImageTest {
    @TempDir
    Path temp;

    private Path root;
    private Path file;
    private LocalImage reader;
    private final AtomicLong now = new AtomicLong();
    private final ImageDrafts.Context context = new ImageDrafts.Context("session", "account", "page", "v1");

    @BeforeEach
    void setup() throws Exception {
        root = Files.createDirectory(
                temp.toRealPath().resolve("Threads Media"),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
        file = root.resolve("same.png");
        reader = new LocalImage(root, now::get);
    }

    private static byte[] picture(String format, int type) throws IOException {
        var image = new BufferedImage(4, 2, type);
        image.setRGB(0, 0, 0x86efd0);
        var out = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, out));
        return out.toByteArray();
    }

    private static byte[] png() throws IOException {
        return picture("png", BufferedImage.TYPE_INT_RGB);
    }

    private byte[] read() throws IOException {
        return reader.prepare(file.toString(), path -> true);
    }

    @Test
    void noAccessBeforeConsent() throws Exception {
        assertThrows(IOException.class, () -> reader.prepare(file.toString(), p -> false, () -> fail()));
        assertThrows(IOException.class, () -> reader.prepare(file.toString(), null));
        assertThrows(
                IOException.class,
                () -> reader.prepare(
                        file.toString(),
                        p -> {
                            now.set(90_000_000_000L);
                            return true;
                        },
                        () -> fail()));
        var snapshot = reader.prepare(file.toString(), p -> {
            assertEquals(file.toString(), p);
            try {
                Files.write(file, png());
            } catch (IOException e) {
                fail(e);
            }
            return true;
        });
        assertTrue(snapshot.length > 0);
    }

    @Test
    void rejectsPathsBeforePrompt() {
        for (String path : List.of(
                "a.png",
                root + " Backup/a.png",
                root + "/../a.png",
                root + "/.a.png",
                root + "/a/b.png",
                root + "//a.png",
                root + "/a\u202eb.png",
                root + "/a\nb.png",
                root + "/x.gif",
                root + "/a\\b.png",
                "https://example.org/a.png")) {
            var failure = assertThrows(LocalImage.Rejection.class, () -> reader.prepare(path, p -> fail()));
            assertEquals(ImageReason.PATH_POLICY, failure.reason);
            assertEquals("IMAGE_UNAVAILABLE", failure.getMessage());
            assertNull(failure.getCause());
        }
    }

    @Test
    void reasonOnlyAfterApprovedRead() throws Exception {
        Files.write(file, picture("png", BufferedImage.TYPE_INT_ARGB));
        assertEquals(ImageReason.UNSUPPORTED_FORMAT, assertThrows(LocalImage.Rejection.class, this::read).reason);
        assertEquals(
                ImageReason.SIZE_LIMIT,
                assertThrows(LocalImage.Rejection.class, () -> ImageSnapshot.dimensions(4097, 1)).reason);
        try (var oversized = new RandomAccessFile(file.toFile(), "rw")) {
            oversized.setLength(LocalImage.LIMIT + 1);
        }
        assertEquals(ImageReason.SIZE_LIMIT, assertThrows(LocalImage.Rejection.class, this::read).reason);
        Files.writeString(file, "private-marker");
        assertEquals(
                IOException.class, assertThrows(IOException.class, this::read).getClass());
        Files.delete(file);
        assertEquals(
                IOException.class, assertThrows(IOException.class, this::read).getClass());
    }

    @Test
    void linksPermissionsAndDirectory() throws Exception {
        Path source = Files.write(temp.resolve("other.png"), png());
        Files.createSymbolicLink(file, source);
        assertThrows(IOException.class, this::read);
        Files.delete(file);
        Files.createLink(file, source);
        assertThrows(IOException.class, this::read);
        Files.delete(file);
        Files.createDirectory(file);
        assertThrows(IOException.class, this::read);
        Files.delete(file);
        Files.write(file, png());
        Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwxr-x---"));
        assertThrows(IOException.class, this::read);
        Files.setPosixFilePermissions(root, PosixFilePermissions.fromString("rwx------"));
        Path alias = Files.createSymbolicLink(temp.resolve("alias"), root);
        assertThrows(IOException.class, () -> new LocalImage(alias, now::get)
                .prepare(alias.resolve("same.png").toString(), p -> true));
    }

    @Test
    void fifoRejectedBeforeOpen() throws Exception {
        assertEquals(0, new ProcessBuilder("mkfifo", file.toString()).start().waitFor());
        assertThrows(IOException.class, this::read);
    }

    @Test
    void rejectsReplacementAndGrowth() throws Exception {
        Files.write(file, png());
        for (boolean replace : List.of(true, false)) {
            boolean[] changed = {false};
            assertThrows(
                    IOException.class,
                    () -> reader.prepare(file.toString(), p -> true, () -> {
                        try {
                            if (replace) {
                                Files.move(
                                        Files.write(root.resolve("new.png"), png()),
                                        file,
                                        StandardCopyOption.REPLACE_EXISTING);
                            } else {
                                Files.write(file, new byte[] {1}, StandardOpenOption.APPEND);
                            }
                            changed[0] = true;
                        } catch (IOException e) {
                            fail(e);
                        }
                    }));
            assertTrue(changed[0]);
        }
    }

    @Test
    void revokedDuringReadConsentStopsBeforeOpeningFile() {
        var settings = new AtomicReference<>(new ImageSettings(root, "42", "73", "v1", null, null));
        try (var images = new DesktopImages(settings::get, new ImageJournal(root, Clock.systemUTC()), null)) {
            var failure = assertThrows(
                    Failure.class, () -> images.prepare("session", file.toString(), null, path -> settings.set(null)));
            assertEquals(WRITE_DISABLED, failure.problem.code());
            assertFalse(Files.exists(file));
        }
    }

    @Test
    void failedConfirmationConsumesDraftWithoutStartingSimulation() throws IOException {
        Files.write(file, png());
        var settings = new ImageSettings(root, "42", "73", "v1", null, null);
        try (var images = new DesktopImages(() -> settings, new ImageJournal(root, Clock.systemUTC()), null)) {
            var preview = images.prepare("session", file.toString(), "caption", path -> {});
            String id = preview.details().draftId();
            assertThrows(
                    IllegalStateException.class,
                    () -> images.submit("session", id, details -> {
                        assertEquals(preview.details(), details);
                        throw new IllegalStateException("cancelled");
                    }));
            var retry = assertThrows(Failure.class, () -> images.submit("session", id, details -> fail()));
            assertEquals(INVALID_DRAFT, retry.problem.code());
            assertFalse(Files.exists(root.resolve("image-simulation.json")));
        }
    }

    @Test
    void previewAndHandoffMatchAfterDiskReplacement() throws Exception {
        Files.write(file, png());
        try (var drafts = new ImageDrafts(reader, now::get)) {
            var preview = drafts.prepare(context, file.toString(), "Тест\n🌿", p -> true);
            byte[] expected = preview.png().clone();
            preview.png()[0] = 0;
            Files.delete(file);
            Files.write(file, new byte[] {0});
            var taken = drafts.take(context, preview.id());
            assertArrayEquals(expected, taken.png());
            assertEquals("Тест\n🌿", taken.caption());
            assertThrows(IOException.class, () -> drafts.take(context, preview.id()));
        }
    }

    @Test
    void expirySettingsChangeAndDeclinedEdit() throws Exception {
        Files.write(file, png());
        try (var drafts = new ImageDrafts(reader, now::get)) {
            var first = drafts.prepare(context, file.toString(), null, p -> true);
            now.set(300_000_000_000L);
            assertThrows(IOException.class, () -> drafts.take(context, first.id()));
            var second = drafts.prepare(context, file.toString(), null, p -> true);
            var changed = new ImageDrafts.Context("session", "account", "page", "v2");
            assertThrows(IOException.class, () -> drafts.take(changed, second.id()));
            var third = drafts.prepare(context, file.toString(), "before", p -> true);
            assertThrows(IOException.class, () -> drafts.prepare(context, file.toString(), "after", p -> false));
            assertThrows(IOException.class, () -> drafts.take(context, third.id()));
        }
    }

    private static byte[] chunk(byte[] png, String name, byte[] data) {
        var buf = ByteBuffer.allocate(png.length + 12 + data.length);
        buf.put(png, 0, 33)
                .putInt(data.length)
                .put(name.getBytes(java.nio.charset.StandardCharsets.US_ASCII))
                .put(data);
        var crc = new CRC32();
        crc.update(buf.array(), 37, 4 + data.length);
        return buf.putInt((int) crc.getValue()).put(png, 33, png.length - 33).array();
    }

    @Test
    void corruptAnimatedProfileAlphaAndWrongExtension() throws Exception {
        byte[] good = png();
        byte[] bad = good.clone();
        bad[29] ^= 1;
        for (byte[] bytes : List.of(
                new byte[0],
                new byte[1],
                bad,
                Arrays.copyOf(good, good.length - 1),
                Arrays.copyOf(good, good.length + 1),
                chunk(good, "acTL", new byte[8]),
                chunk(good, "tRNS", new byte[6]),
                chunk(good, "iCCP", new byte[4]),
                picture("png", BufferedImage.TYPE_INT_ARGB),
                picture("jpg", BufferedImage.TYPE_INT_RGB))) {
            Files.write(file, bytes);
            assertThrows(IOException.class, this::read);
        }
        file = root.resolve("bad.jpg");
        byte[] jpeg = picture("jpg", BufferedImage.TYPE_INT_RGB);
        for (byte[] bytes : List.of(good, Arrays.copyOf(jpeg, jpeg.length - 2), Arrays.copyOf(jpeg, jpeg.length + 1))) {
            Files.write(file, bytes);
            assertThrows(IOException.class, this::read);
        }
    }

    @Test
    void sizeBoundaries() throws Exception {
        ImageSnapshot.dimensions(4000, 4000);
        ImageSnapshot.dimensions(4096, 1);
        assertThrows(IOException.class, () -> ImageSnapshot.dimensions(4097, 1));
        assertThrows(IOException.class, () -> ImageSnapshot.dimensions(4001, 4000));
        assertThrows(IOException.class, () -> ImageSnapshot.dimensions(0, 4096));
        for (int n : new int[] {LocalImage.LIMIT, LocalImage.LIMIT + 1}) {
            try (var f = new RandomAccessFile(file.toFile(), "rw")) {
                f.setLength(n);
            }
            boolean[] opened = {false};
            assertThrows(IOException.class, () -> reader.prepare(file.toString(), p -> true, () -> opened[0] = true));
            assertEquals(n == LocalImage.LIMIT, opened[0]);
        }
    }

    @Test
    void rejectOversizedNormalizedImage() throws Exception {
        var image = new BufferedImage(2300, 1800, BufferedImage.TYPE_INT_RGB);
        var random = new Random(11);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, random.nextInt());
            }
        }
        file = root.resolve("noise.jpeg");
        assertTrue(ImageIO.write(image, "jpeg", file.toFile()));
        assertTrue(Files.size(file) < LocalImage.LIMIT);
        assertThrows(IOException.class, this::read);
    }

    @Test
    void ownerMustMatch() throws Exception {
        Files.write(file, png());
        var original = System.getProperty("user.name");
        try {
            System.setProperty("user.name", original.equals("root") ? "nobody" : "root");
            assertThrows(IOException.class, this::read);
        } finally {
            System.setProperty("user.name", original);
        }
    }

    @Test
    void discardOnContextChangeAndClose() throws Exception {
        Files.write(file, png());
        try (var drafts = new ImageDrafts(reader, now::get)) {
            for (var other : List.of(
                    new ImageDrafts.Context("other", "account", "page", "v1"),
                    new ImageDrafts.Context("session", "other", "page", "v1"),
                    new ImageDrafts.Context("session", "account", "other", "v1"))) {
                var preview = drafts.prepare(context, file.toString(), null, p -> true);
                assertThrows(IOException.class, () -> drafts.take(other, preview.id()));
                assertThrows(IOException.class, () -> drafts.take(context, preview.id()));
            }
            var preview = drafts.prepare(context, file.toString(), null, p -> true);
            drafts.close();
            assertThrows(IOException.class, () -> drafts.take(context, preview.id()));
        }
    }

    @Test
    void rotateAndRemoveExif() throws Exception {
        byte[] jpeg = picture("jpg", BufferedImage.TYPE_INT_RGB);
        byte[] tiff = HexFormat.of()
                .parseHex("49492a00080000000200120103000100000006000000"
                        + "25880400010000002600000000000000010001000200020000004e00000000000000");
        var app = ByteBuffer.allocate(jpeg.length + 10 + tiff.length);
        app.put(jpeg, 0, 2)
                .putShort((short) 0xffe1)
                .putShort((short) (8 + tiff.length))
                .put(new byte[] {69, 120, 105, 102, 0, 0})
                .put(tiff)
                .put(jpeg, 2, jpeg.length - 2);
        for (String name : List.of("photo.jpg", "photo.png")) {
            file = root.resolve(name);
            Files.write(file, name.endsWith("jpg") ? app.array() : chunk(png(), "eXIf", tiff));
            byte[] result = read();
            var decoded = ImageIO.read(new ByteArrayInputStream(result));
            assertEquals(2, decoded.getWidth());
            assertEquals(4, decoded.getHeight());
            if (name.endsWith("png")) {
                assertEquals(0x86efd0, decoded.getRGB(1, 0) & 0xffffff);
            }
            var b = ByteBuffer.wrap(result);
            b.position(8);
            while (b.hasRemaining()) {
                int n = b.getInt();
                assertTrue(Set.of(0x49484452, 0x49444154, 0x49454e44).contains(b.getInt()));
                b.position(b.position() + n + 4);
            }
        }
    }
}
