import java.io.ByteArrayInputStream;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

// Decode only the expected dimensions. Compare every channel to the synthetic card.
class CheckCard {
    public static void main(String[] args) throws Exception {
        byte[] bytes = System.in.readNBytes(2097153);
        if (bytes.length > 2097152) return;
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var reader = ImageIO.getImageReaders(input).next();
            try {
                reader.setInput(input);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                String format = reader.getFormatName().toUpperCase(java.util.Locale.ROOT);
                System.out.printf("%s %dx%d %d bytes ", format, w, h, bytes.length);
                if (w != 640 || h != 360 || !(format.equals("PNG") || format.equals("JPEG"))) {
                    System.out.println("MISMATCH");
                    return;
                }
                boolean[] warning = {false};
                reader.addIIOReadWarningListener((source, message) -> warning[0] = true);
                var image = reader.read(0);
                boolean legacy = args.length == 1 && args[0].equals("legacy");
                int left = legacy ? 0xff0066cc : 0xff963cc8;
                int right = legacy ? 0xffffcc00 : 0xff50dcad;
                int max = 0;
                boolean match = true;
                for (int y = 0; y < h; y++) {
                    for (int x = 0; x < w; x++) {
                        int expected = x < 320 ? left : right;
                        int actual = image.getRGB(x, y);
                        for (int shift = 0; shift < 32; shift += 8) {
                            int delta = Math.abs(((actual >>> shift) & 255) - ((expected >>> shift) & 255));
                            max = Math.max(max, delta);
                            // JPEG chroma upsampling blends the two adjacent columns at the seam.
                            boolean seam = format.equals("JPEG") && (x == 319 || x == 320);
                            if (delta > (seam ? 100 : 12)) match = false;
                        }
                    }
                }
                System.out.printf("max_delta=%d %s%n", max, !warning[0] && match ? "MATCH" : "MISMATCH");
            } finally {
                reader.dispose();
            }
        }
    }
}
