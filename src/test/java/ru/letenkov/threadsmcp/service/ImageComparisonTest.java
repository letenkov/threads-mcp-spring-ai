package ru.letenkov.threadsmcp.service;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ImageComparisonTest {
    private static boolean matches(byte[] png, byte[] other) {
        return ImageComparison.compare(png, other) == ImageComparison.MATCH;
    }

    private static byte[] withProfile(byte[] jpeg) throws IOException {
        var out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 20); // SOI and JFIF
        out.write(new byte[] {-1, (byte) 0xe2, 1, (byte) 0xd8});
        out.write("ICC_PROFILE".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write(new byte[] {0, 1, 1});
        try (var profile = ImageComparisonTest.class.getResourceAsStream("/fixtures/urgb.icc")) {
            assertNotNull(profile);
            assertEquals(456, profile.transferTo(out));
        }
        out.write(jpeg, 20, jpeg.length - 20);
        return out.toByteArray();
    }

    @Test
    void knownMetaProfileIsRemoteOnlyAndPixelsStillMatter() throws Exception {
        var image = card("123", false);
        var png = encode(image, "png");
        var remote = withProfile(encode(image, "jpeg"));
        var original = remote.clone();
        assertTrue(matches(png, remote));
        assertArrayEquals(original, remote);
        assertThrows(IOException.class, () -> ImageSnapshot.encode(remote, false));
        assertEquals(
                ImageComparison.PIXELS_MISMATCH,
                ImageComparison.compare(png, withProfile(encode(card("128", false), "jpeg"))));
        assertEquals(
                ImageComparison.DIMENSIONS_MISMATCH,
                ImageComparison.compare(png, withProfile(encode(image.getSubimage(0, 0, 319, 192), "jpeg"))));
    }

    @Test
    void rejectRepeatedOrTruncatedProfileAndTrailingBytes() throws Exception {
        var image = card("", true);
        var png = encode(image, "png");
        var remote = withProfile(encode(image, "jpeg"));
        assertEquals(ImageComparison.UNSUPPORTED_PROFILE, ImageComparison.compare(png, withProfile(remote)));
        assertFalse(matches(png, java.util.Arrays.copyOf(remote, 493)));
        assertFalse(matches(png, java.util.Arrays.copyOf(remote, remote.length + 1)));
    }

    @ParameterizedTest
    @ValueSource(ints = {24, 35, 36, 37, 38, 100, 493})
    void rejectAlteredLabelSequenceAndProfile(int offset) throws Exception {
        var image = card("", true);
        var remote = withProfile(encode(image, "jpeg"));
        remote[offset] ^= 1;
        assertEquals(ImageComparison.UNSUPPORTED_PROFILE, ImageComparison.compare(encode(image, "png"), remote));
    }

    private static BufferedImage card(String label, boolean colored) {
        var image = new BufferedImage(320, 192, BufferedImage.TYPE_INT_RGB);
        int background = colored ? 0x48216a : Color.DARK_GRAY.getRGB();
        int foreground = colored ? 0x86efd0 : Color.WHITE.getRGB();
        for (int y = 0; y < 192; y++) {
            for (int x = 0; x < 320; x++) {
                image.setRGB(x, y, x >= 32 && x < 96 && y >= 32 && y < 96 ? foreground : background);
            }
        }
        // Tiny bitmap digits avoid platform font or display dependencies.
        for (int i = 0; i < label.length(); i++) {
            int bits =
                    switch (label.charAt(i)) {
                        case '1' -> 0b010_110_010_010_111;
                        case '2' -> 0b111_001_111_100_111;
                        case '3' -> 0b111_001_111_001_111;
                        case '8' -> 0b111_101_111_101_111;
                        default -> throw new IllegalArgumentException();
                    };
            for (int k = 0; k < 15; k++) {
                if ((bits & 1 << (14 - k)) != 0) {
                    image.setRGB(12 + i * 4 + k % 3, 144 + k / 3, foreground);
                }
            }
        }
        return image;
    }

    private static byte[] encode(BufferedImage image, String format) throws IOException {
        var output = new ByteArrayOutputStream();
        assertTrue(ImageIO.write(image, format, output));
        return output.toByteArray();
    }

    @ParameterizedTest
    @ValueSource(ints = {60, 70, 75, 80, 85, 90, 95, 100})
    void recompressedDesktopPreview(int quality) throws IOException {
        var path = Path.of("examples/experiments/image-preview/src/main/resources/A/same.png");
        var expected = ImageSnapshot.encode(Files.readAllBytes(path), true);
        var image = ImageIO.read(path.toFile());
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var output = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(stream);
            var params = writer.getDefaultWriteParam();
            params.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            params.setCompressionQuality(quality / 100f);
            writer.write(null, new IIOImage(image, null, null), params);
        } finally {
            writer.dispose();
        }
        assertTrue(matches(expected, withProfile(output.toByteArray())));
    }

    @Test
    void pngRejectsOneChannelChangeInLastPartialTile() throws IOException {
        var image = new BufferedImage(9, 9, BufferedImage.TYPE_INT_RGB);
        var original = encode(image, "png");
        image.setRGB(8, 8, 1);
        assertEquals(ImageComparison.PIXELS_MISMATCH, ImageComparison.compare(original, encode(image, "png")));
    }

    @ParameterizedTest
    @ValueSource(ints = {5, 6})
    void jpegMeanErrorBoundary(int delta) throws IOException {
        var image = new BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB);
        var jpeg = encode(image, "jpeg");
        int gray = new Color(delta, delta, delta).getRGB();
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, gray);
            }
        }
        assertEquals(delta == 5, matches(encode(image, "png"), jpeg));
    }

    @ParameterizedTest
    @ValueSource(ints = {96, 97})
    void jpegSingleChannelBoundary(int delta) throws IOException {
        var image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB);
        var jpeg = encode(image, "jpeg");
        image.setRGB(0, 0, delta);
        assertEquals(delta == 96, matches(encode(image, "png"), jpeg));
    }

    @Test
    void rejectLocalChangesOnFlatJpeg() throws IOException {
        var blank = new BufferedImage(65, 65, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 65; y++) {
            for (int x = 0; x < 65; x++) {
                blank.setRGB(x, y, 0x808080);
            }
        }
        var jpeg = encode(blank, "jpeg");
        // Flat color shift with nearly unchanged luma, then alternating brightness.
        for (boolean color : new boolean[] {true, false}) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    blank.setRGB(x, y, color ? 0x9e7088 : (x % 2 == 0 ? 0x929292 : 0x6e6e6e));
                }
            }
            assertFalse(matches(encode(blank, "png"), jpeg));
        }
        // Opposite color errors cancel in every pair. Still reject a bright mark
        // and excessive raw error even when the average luma error stays low.
        for (int delta : new int[] {18, 24}) {
            for (int y = 0; y < 8; y++) {
                for (int x = 0; x < 8; x++) {
                    int shift = x % 2 == 0 ? delta : -delta;
                    blank.setRGB(x, y, new Color(128 + shift, 128 - shift, 128 + shift).getRGB());
                }
            }
            if (delta == 18) {
                blank.setRGB(0, 0, 0xb0b0b0);
            }
            assertFalse(matches(encode(blank, "png"), jpeg));
        }
        // One-pixel partial tile at the bottom right.
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                blank.setRGB(x, y, 0x808080);
            }
        }
        blank.setRGB(64, 64, 0x929292);
        assertFalse(matches(encode(blank, "png"), jpeg));
    }

    private static byte[] progressive(BufferedImage image) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        var output = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(output)) {
            writer.setOutput(stream);
            var params = writer.getDefaultWriteParam();
            params.setProgressiveMode(ImageWriteParam.MODE_DEFAULT);
            writer.write(null, new IIOImage(image, null, null), params);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    private static byte[] app13(byte[] jpeg, int size) throws IOException {
        var out = new ByteArrayOutputStream();
        out.write(jpeg, 0, 20);
        out.write(0xff);
        out.write(0xed);
        out.write((size + 2) >> 8);
        out.write(size + 2);
        out.write("Photoshop 3.0\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write("8BIM".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        out.write(new byte[size - 18]);
        out.write(jpeg, 20, jpeg.length - 20);
        return out.toByteArray();
    }

    @Test
    void progressiveRemoteOnlyAndMetadataBounded() throws IOException {
        var image = card("123", false);
        var png = encode(image, "png");
        var jpeg = progressive(image);
        var remote = app13(jpeg, 122);
        assertTrue(matches(png, jpeg));
        assertTrue(matches(png, remote));
        assertThrows(IOException.class, () -> ImageSnapshot.encode(jpeg, false));
        assertThrows(IOException.class, () -> ImageSnapshot.encode(remote, false));
        assertFalse(matches(png, app13(progressive(card("128", false)), 122)));
        assertFalse(matches(png, app13(encode(image, "jpeg"), 122)));
        assertFalse(matches(png, app13(remote, 122)));
        assertFalse(matches(png, app13(jpeg, 4097)));
        assertFalse(matches(png, withProfile(remote)));
        remote[24] ^= 1;
        assertFalse(matches(png, remote));
    }

    @Test
    void rejectIncompleteOrInvalidProgressiveScans() throws IOException {
        var image = card("123", false);
        var png = encode(image, "png");
        var jpeg = progressive(image);
        int last = jpeg.length - 2;
        while (last > 0 && !(jpeg[last] == -1 && jpeg[last + 1] == (byte) 0xda)) {
            last--;
        }
        assertTrue(last > 0);
        var partial = java.util.Arrays.copyOf(jpeg, last + 2);
        partial[last + 1] = (byte) 0xd9;
        assertFalse(matches(png, partial));
        assertFalse(matches(png, java.util.Arrays.copyOf(jpeg, jpeg.length - 1)));
        assertFalse(matches(png, java.util.Arrays.copyOf(jpeg, jpeg.length + 1)));
        assertEquals(1, jpeg[last + 4]);
        for (int offset : new int[] {5, 6, 7, 8, 9}) {
            var broken = jpeg.clone();
            broken[last + offset] = 127;
            assertFalse(matches(png, broken));
        }
    }

    @Test
    void identicalPngAndJpegWithSmallText() throws Exception {
        var image = card("123", false);
        byte[] png = encode(image, "png");
        assertTrue(matches(png, png.clone()));
        assertTrue(matches(png, encode(image, "jpeg")));
    }

    @Test
    void colorGradientAfterRecompression() throws Exception {
        var image = card("", true);
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                image.setRGB(x, y, new Color(72 + x / 6, 33 + y, 106 + x / 4).getRGB());
            }
        }
        assertTrue(matches(encode(image, "png"), encode(image, "jpeg")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"png", "jpeg"})
    void changedTextCropRotationAndColor(String format) throws Exception {
        var image = card("123", false);
        var expected = encode(image, "png");
        assertFalse(matches(expected, encode(card("128", false), format)));
        assertFalse(matches(expected, encode(card("123", true), format)));
        assertFalse(matches(expected, encode(image.getSubimage(0, 0, 319, 192), format)));
        var rotated = new BufferedImage(320, 192, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 192; y++) {
            for (int x = 0; x < 320; x++) {
                rotated.setRGB(319 - x, 191 - y, image.getRGB(x, y));
            }
        }
        assertFalse(matches(expected, encode(rotated, format)));
        image.setRGB(319, 191, Color.WHITE.getRGB());
        assertFalse(matches(expected, encode(image, format)));
    }

    @Test
    void rejectMalformedAndOversize() throws Exception {
        var png = encode(card("128", true), "png");
        assertFalse(matches(png, null));
        assertFalse(matches(png, new byte[8_000_001]));
        assertFalse(matches(png, java.util.Arrays.copyOf(png, png.length - 1)));
    }
}
