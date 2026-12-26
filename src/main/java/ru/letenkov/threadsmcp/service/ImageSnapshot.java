package ru.letenkov.threadsmcp.service;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import static ru.letenkov.threadsmcp.service.LocalImage.require;

/** Normalize supported PNG and JPEG files to an opaque, metadata-free PNG in memory. */
final class ImageSnapshot {
    private ImageSnapshot() {}

    static void dimensions(int w, int h) throws IOException {
        require(w > 0 && h > 0 && w <= 4096 && h <= 4096 && (long) w * h <= 16_000_000);
    }

    static byte[] encode(byte[] bytes, boolean png) throws IOException {
        require(bytes.length <= LocalImage.LIMIT);
        return encodePng(decode(bytes, png));
    }

    private static BufferedImage decode(byte[] bytes, boolean png) throws IOException {
        require(bytes.length > 0 && bytes.length <= LocalImage.LIMIT);
        int orientation = png ? checkPng(bytes) : checkJpeg(bytes, false).orientation();
        return decodeChecked(bytes, png, orientation);
    }

    private static BufferedImage decodeChecked(byte[] bytes, boolean png, int orientation) throws IOException {
        var reader = ImageIO.getImageReadersByFormatName(png ? "PNG" : "JPEG").next();
        BufferedImage decoded;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            reader.setInput(input, true, true);
            reader.addIIOReadWarningListener((r, warning) -> {
                throw new IllegalArgumentException();
            });
            dimensions(reader.getWidth(0), reader.getHeight(0));
            decoded = reader.read(0);
            require(!decoded.getColorModel().hasAlpha());
        } finally {
            reader.dispose();
        }
        return orient(decoded, orientation);
    }

    private static byte[] encodePng(BufferedImage rgb) throws IOException {
        var writer = ImageIO.getImageWritersByFormatName("PNG").next();
        var output = new ByteArrayOutputStream();
        try (var stream = new MemoryCacheImageOutputStream(new FilterOutputStream(output) {
            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                require(len <= LocalImage.LIMIT - output.size());
                out.write(b, off, len);
            }

            @Override
            public void write(int b) throws IOException {
                require(output.size() < LocalImage.LIMIT);
                out.write(b);
            }
        })) {
            writer.setOutput(stream);
            writer.write(null, new IIOImage(rgb, null, null), null);
        } finally {
            writer.dispose();
        }
        return output.toByteArray();
    }

    enum Comparison {
        MATCH,
        INVALID_IMAGE,
        UNSUPPORTED_PROFILE,
        DIMENSIONS_MISMATCH,
        PIXELS_MISMATCH
    }

    // Only the single, byte-exact uRGB APP2 payload observed on the Meta CDN.
    // The fingerprint covers the ICC label, sequence number, part count and profile.
    private static final int APP2_SIZE = 470;
    private static final String URGB_SHA256 = "55dd757e8db539140c0496d7666f45ed40c5392b59eef41e6ab6327e0bc2327f";

    private static boolean knownProfile(ByteBuffer payload) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            digest.update(payload);
            return URGB_SHA256.equals(HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException unavailable) {
            return false;
        }
    }

    private static final class UnsupportedProfile extends IOException {}

    private record Jpeg(int orientation, int skipStart, int skipEnd) {}

    private static BufferedImage decodeRemoteJpeg(byte[] bytes) throws IOException {
        var jpeg = checkJpeg(bytes, true);
        int start = jpeg.skipStart();
        if (start < 0) {
            return decodeChecked(bytes, false, jpeg.orientation());
        }
        // Remove the validated segment only in the comparison copy. Never feed ICC or APP13 data to ImageIO.
        int end = jpeg.skipEnd();
        byte[] clean = new byte[bytes.length - (end - start)];
        System.arraycopy(bytes, 0, clean, 0, start);
        System.arraycopy(bytes, end, clean, start, bytes.length - end);
        return decodeChecked(clean, false, jpeg.orientation());
    }

    // Conservative fixture tolerances. Match every pixel for PNG, bound both local
    // and global differences for JPEG so small changed labels cannot hide in a large image.
    static Comparison compare(byte[] expected, byte[] received) {
        if (received == null || received.length == 0 || received.length > LocalImage.LIMIT) {
            return Comparison.INVALID_IMAGE;
        }
        if (java.util.Arrays.equals(expected, received)) {
            return Comparison.MATCH;
        }
        try {
            boolean png = received[0] == (byte) 0x89;
            var a = decode(expected, true);
            var b = png ? decode(received, true) : decodeRemoteJpeg(received);
            int w = a.getWidth();
            int h = a.getHeight();
            if (b.getWidth() != w || b.getHeight() != h) {
                return Comparison.DIMENSIONS_MISMATCH;
            }
            long total = 0;
            for (int y = 0; y < h; y += 8) {
                for (int x = 0; x < w; x += 8) {
                    int local = 0;
                    int bottom = Math.min(h, y + 8);
                    int right = Math.min(w, x + 8);
                    for (int j = y; j < bottom; j++) {
                        for (int i = x; i < right; i++) {
                            int left = a.getRGB(i, j);
                            int rightPixel = b.getRGB(i, j);
                            if (left == rightPixel) {
                                continue;
                            }
                            if (png) {
                                return Comparison.PIXELS_MISMATCH;
                            }
                            for (int shift = 0; shift <= 16; shift += 8) {
                                int delta = Math.abs((left >> shift & 255) - (rightPixel >> shift & 255));
                                if (delta > 96) {
                                    return Comparison.PIXELS_MISMATCH;
                                }
                                local += delta;
                            }
                        }
                    }
                    int samples = 3 * (bottom - y) * (right - x);
                    if (local > 16 * samples
                            && (local > 20 * samples || !consistentWithChromaLoss(a, b, x, y, right, bottom))) {
                        return Comparison.PIXELS_MISMATCH;
                    }
                    total += local;
                }
            }
            return total <= 3L * 5 * w * h ? Comparison.MATCH : Comparison.PIXELS_MISMATCH;
        } catch (UnsupportedProfile rejected) {
            return Comparison.UNSUPPORTED_PROFILE;
        } catch (IOException | RuntimeException malformed) {
            return Comparison.INVALID_IMAGE;
        }
    }

    // JPEG can spread chroma across a sharp edge. Require nearby signed RGB errors
    // to cancel without hiding a change in brightness at the original resolution.
    private static boolean consistentWithChromaLoss(
            BufferedImage a, BufferedImage b, int x, int y, int right, int bottom) {
        int luma = 0;
        int pooled = 0;
        for (int row = y; row < bottom; row += 2) {
            for (int col = x; col < right; col += 2) {
                int red = 0;
                int green = 0;
                int blue = 0;
                for (int j = row; j < Math.min(row + 2, bottom); j++) {
                    for (int i = col; i < Math.min(col + 2, right); i++) {
                        int left = a.getRGB(i, j);
                        int other = b.getRGB(i, j);
                        int dr = (left >> 16 & 255) - (other >> 16 & 255);
                        int dg = (left >> 8 & 255) - (other >> 8 & 255);
                        int db = (left & 255) - (other & 255);
                        int error = Math.abs(299 * dr + 587 * dg + 114 * db);
                        if (error > 44_000) {
                            return false;
                        }
                        luma += error;
                        red += dr;
                        green += dg;
                        blue += db;
                    }
                }
                pooled += Math.abs(red) + Math.abs(green) + Math.abs(blue);
            }
        }
        int pixels = (right - x) * (bottom - y);
        return luma <= 10_000 * pixels && pooled <= 3 * 16 * pixels;
    }

    private static BufferedImage orient(BufferedImage src, int o) {
        int w = src.getWidth();
        int h = src.getHeight();
        var dst = new BufferedImage(o < 5 ? w : h, o < 5 ? h : w, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int a = o == 2 || o == 3 || o == 7 || o == 8 ? w - 1 - x : x;
                int b = o == 3 || o == 4 || o == 6 || o == 7 ? h - 1 - y : y;
                dst.setRGB(o < 5 ? a : b, o < 5 ? b : a, src.getRGB(x, y));
            }
        }
        return dst;
    }

    private static int checkPng(byte[] bytes) throws IOException {
        var b = ByteBuffer.wrap(bytes);
        require(b.remaining() >= 33 && b.getLong() == 0x89504e470d0a1a0aL);
        int stride = 0;
        int height = 0;
        int orientation = 1;
        boolean data = false;
        boolean exif = false;
        int chunks = 0;
        var compressed = new ByteArrayOutputStream();
        while (b.remaining() >= 12) {
            int n = b.getInt();
            int type = b.getInt();
            int pos = b.position();
            require(++chunks <= 4096 && n >= 0 && n <= b.remaining() - 4);
            var crc = new CRC32();
            crc.update(bytes, pos - 4, n + 4);
            require((int) crc.getValue() == b.getInt(pos + n));
            if (chunks == 1) {
                require(type == 0x49484452 && n == 13);
                int width = b.getInt();
                height = b.getInt();
                dimensions(width, height);
                int depth = b.get();
                int color = b.get();
                require(depth == 8 && (color == 0 || color == 2) && b.get() == 0 && b.get() == 0 && b.get() == 0);
                stride = 1 + width * (color == 2 ? 3 : 1);
            } else if (type == 0x49444154) { // IDAT
                data = true;
                compressed.write(bytes, pos, n);
            } else if (type == 0x49454e44) { // IEND
                require(n == 0 && data && b.remaining() == 4);
                checkRows(compressed.toByteArray(), stride * height);
                return orientation;
            } else if (type == 0x65584966) { // eXIf
                require(!exif && !data);
                exif = true;
                orientation = orientation(b.slice(pos, n));
            } else {
                // Refuse animation, transparency, profiles and unknown chunks.
                require(!data
                        && (type == 0x73524742 && n == 1 && (bytes[pos] & 255) <= 3 || type == 0x70485973 && n == 9));
            }
            b.position(pos + n + 4);
        }
        throw new IOException("INVALID_PNG");
    }

    private static void checkRows(byte[] bytes, int expected) throws IOException {
        var z = new Inflater();
        try {
            z.setInput(bytes);
            byte[] buf = new byte[8192];
            while (!z.finished()) {
                int n = z.inflate(buf);
                require(n > 0 || z.finished());
                expected -= n;
                require(expected >= 0);
            }
            require(expected == 0 && z.getRemaining() == 0);
        } catch (DataFormatException bad) {
            throw new IOException("INVALID_PNG");
        } finally {
            z.end();
        }
    }

    // Eight-bit progressive JPEG with three standard component IDs. Track the
    // next refinement for each coefficient so a truncated preview cannot pass.
    private static final class Progressive {
        private final int[][] bits = new int[3][64];
        private int scans;

        Progressive() {
            for (int[] component : bits) {
                java.util.Arrays.fill(component, -1);
            }
        }

        void scan(ByteBuffer header) throws IOException {
            require(++scans <= 16 && header.remaining() >= 6);
            int count = header.get() & 255;
            require(count >= 1 && count <= 3 && header.remaining() == 2 * count + 3);
            int first = header.get(1 + 2 * count) & 255;
            int last = header.get(2 + 2 * count) & 255;
            int approx = header.get(3 + 2 * count) & 255;
            int high = approx >> 4;
            int low = approx & 15;
            require(first == 0 ? last == 0 : count == 1 && first <= last && last < 64);
            require(low <= 13 && (high == 0 || high == low + 1));
            for (int i = 0; i < count; i++) {
                int id = header.get() & 255;
                int selectors = header.get() & 255;
                require(id >= 1 && id <= 3 && (selectors & 0xcc) == 0);
                int[] state = bits[id - 1];
                require(first == 0 || state[0] >= 0);
                for (int k = first; k <= last; k++) {
                    require(state[k] == (high == 0 ? -1 : high));
                    state[k] = low;
                }
            }
        }

        void complete() throws IOException {
            for (int[] component : bits) {
                for (int value : component) {
                    require(value == 0);
                }
            }
        }
    }

    // Local input remains single-scan baseline only. Remote metadata is never decoded.
    private static Jpeg checkJpeg(byte[] bytes, boolean remote) throws IOException {
        int skipStart = -1;
        int skipEnd = -1;
        boolean photoshop = false;
        Progressive progressive = null;
        var b = ByteBuffer.wrap(bytes);
        require(b.remaining() > 4 && b.getChar() == 0xffd8);
        boolean frame = false;
        boolean exif = false;
        int o = 1;
        int segments = 0;
        while (b.remaining() >= 4) {
            require(++segments <= 4096 && b.get() == -1);
            int marker = b.get() & 255;
            int n = b.getChar() - 2;
            int pos = b.position();
            require(n >= 0 && n <= b.remaining());
            switch (marker) {
                case 0xe0 -> require(n >= 14 && b.getInt(pos) == 0x4a464946 && bytes[pos + 4] == 0);
                case 0xe1 -> {
                    require(!exif && n >= 14 && b.getInt(pos) == 0x45786966 && b.getChar(pos + 4) == 0);
                    exif = true;
                    o = orientation(b.slice(pos + 6, n - 6));
                }
                case 0xe2 -> {
                    if (!remote || frame || skipStart >= 0 || n != APP2_SIZE || !knownProfile(b.slice(pos, n))) {
                        throw new UnsupportedProfile();
                    }
                    skipStart = pos - 4;
                    skipEnd = pos + n;
                }
                case 0xed -> {
                    // Ignore a bounded Photoshop resource block. Never parse its nested data.
                    require(remote && !frame && skipStart < 0 && n >= 18 && n <= 4096);
                    require(b.slice(pos, 14)
                            .equals(ByteBuffer.wrap(
                                    "Photoshop 3.0\0".getBytes(java.nio.charset.StandardCharsets.US_ASCII))));
                    require(b.getInt(pos + 14) == 0x3842494d); // 8BIM
                    photoshop = true;
                    skipStart = pos - 4;
                    skipEnd = pos + n;
                }
                case 0xc0, 0xc2 -> {
                    require(!frame && n >= 6 && bytes[pos] == 8);
                    int components = bytes[pos + 5];
                    require((components == 1 || components == 3) && n == 6 + 3 * components);
                    dimensions(b.getChar(pos + 3), b.getChar(pos + 1));
                    if (marker == 0xc2) {
                        require(remote
                                && components == 3
                                && bytes[pos + 6] == 1
                                && bytes[pos + 9] == 2
                                && bytes[pos + 12] == 3);
                        progressive = new Progressive();
                    } else {
                        require(!photoshop);
                    }
                    frame = true;
                }
                case 0xc4, 0xdb, 0xdd, 0xfe -> {
                    /* tables, restart interval or comment */
                }
                case 0xda -> {
                    require(frame && n >= 6);
                    if (progressive != null) {
                        progressive.scan(b.slice(pos, n));
                    }
                    b.position(pos + n);
                    int start = b.position();
                    while (b.remaining() >= 2) {
                        if (b.get() != -1) {
                            continue;
                        }
                        int next = b.get() & 255;
                        if (next == 0 || next >= 0xd0 && next <= 0xd7) {
                            continue;
                        }
                        require(b.position() - 2 > start);
                        if (next == 0xd9 && !b.hasRemaining()) {
                            if (progressive != null) {
                                progressive.complete();
                            }
                            return new Jpeg(o, skipStart, skipEnd);
                        }
                        require(progressive != null && (next == 0xc4 || next == 0xda));
                        b.position(b.position() - 2);
                        break;
                    }
                    continue;
                }
                default -> throw new IOException("UNSUPPORTED_JPEG");
            }
            b.position(pos + n);
        }
        throw new IOException("INVALID_JPEG");
    }

    // Read only orientation in IFD0. Never follow GPS, thumbnail or vendor pointers.
    private static int orientation(ByteBuffer b) throws IOException {
        require(b.remaining() >= 8 && b.remaining() <= 65535);
        int order = b.getChar();
        require(order == 0x4949 || order == 0x4d4d);
        if (order == 0x4949) {
            b.order(ByteOrder.LITTLE_ENDIAN);
        }
        require(b.getChar() == 42);
        int offset = b.getInt();
        require(offset >= 8 && offset <= b.limit() - 6);
        b.position(offset);
        int count = b.getChar();
        int value = 0;
        require(count * 12 + 4 <= b.remaining());
        for (int i = 0; i < count; i++) {
            int tag = b.getChar();
            int type = b.getChar();
            int size = b.getInt();
            if (tag == 0x112) {
                require(value == 0 && type == 3 && size == 1);
                value = b.getChar(b.position());
                require(value >= 1 && value <= 8);
            }
            b.getInt();
        }
        return value == 0 ? 1 : value;
    }
}
