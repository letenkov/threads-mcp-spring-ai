package ru.letenkov.threadsmcp.service;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.Arrays;

/** Compare the approved PNG with the returned image. Only JPEG permits recompression losses. */
enum ImageComparison {
    MATCH,
    INVALID_IMAGE,
    UNSUPPORTED_PROFILE,
    DIMENSIONS_MISMATCH,
    PIXELS_MISMATCH;

    private static final int TILE_SIZE = 8;
    private static final int CHANNELS = 3;
    private static final int MAX_CHANNEL_ERROR = 96;
    private static final int MAX_TILE_MEAN = 16;
    private static final int MAX_CHROMA_TILE_MEAN = 20;
    private static final int MAX_IMAGE_MEAN = 5;
    private static final int REJECTED_TILE = -1;

    static ImageComparison compare(byte[] expected, byte[] received) {
        if (received == null || received.length == 0 || received.length > LocalImage.LIMIT) {
            return INVALID_IMAGE;
        }
        if (Arrays.equals(expected, received)) {
            return MATCH;
        }
        try {
            boolean png = received[0] == (byte) 0x89;
            var original = ImageSnapshot.decodePng(expected);
            var remote = png ? ImageSnapshot.decodePng(received) : ImageSnapshot.decodeRemoteJpeg(received);
            if (remote.getWidth() != original.getWidth() || remote.getHeight() != original.getHeight()) {
                return DIMENSIONS_MISMATCH;
            }
            return comparePixels(original, remote, png);
        } catch (ImageSnapshot.UnsupportedProfile rejected) {
            return UNSUPPORTED_PROFILE;
        } catch (IOException | RuntimeException malformed) {
            return INVALID_IMAGE;
        }
    }

    private static ImageComparison comparePixels(BufferedImage original, BufferedImage remote, boolean png) {
        int width = original.getWidth();
        int height = original.getHeight();
        long total = 0;
        for (int y = 0; y < height; y += TILE_SIZE) {
            for (int x = 0; x < width; x += TILE_SIZE) {
                int local = tileError(original, remote, png, x, y);
                if (local == REJECTED_TILE) {
                    return PIXELS_MISMATCH;
                }
                total += local;
            }
        }
        long limit = (long) CHANNELS * MAX_IMAGE_MEAN * width * height;
        return total <= limit ? MATCH : PIXELS_MISMATCH;
    }

    private static int tileError(BufferedImage original, BufferedImage remote, boolean png, int x, int y) {
        int bottom = Math.min(original.getHeight(), y + TILE_SIZE);
        int right = Math.min(original.getWidth(), x + TILE_SIZE);
        int local = 0;
        for (int row = y; row < bottom; row++) {
            for (int col = x; col < right; col++) {
                int left = original.getRGB(col, row);
                int other = remote.getRGB(col, row);
                if (left == other) {
                    continue;
                }
                if (png) {
                    return REJECTED_TILE;
                }
                for (int shift = 0; shift <= 16; shift += 8) {
                    int delta = Math.abs((left >> shift & 255) - (other >> shift & 255));
                    if (delta > MAX_CHANNEL_ERROR) {
                        return REJECTED_TILE;
                    }
                    local += delta;
                }
            }
        }
        int samples = CHANNELS * (bottom - y) * (right - x);
        if (local > MAX_TILE_MEAN * samples
                && (local > MAX_CHROMA_TILE_MEAN * samples
                        || !consistentWithChromaLoss(original, remote, x, y, right, bottom))) {
            return REJECTED_TILE;
        }
        return local;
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
}
