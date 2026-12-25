import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.file.*;
import javax.imageio.ImageIO;

// Generate the two immutable classpath fixtures before building the test JAR.
class Fixture {
    public static void main(String[] args) throws Exception {
        for (String id : new String[]{"A", "B"}) {
            boolean circle = id.equals("A");
            var image = new BufferedImage(640, 360, BufferedImage.TYPE_INT_RGB);
            var g = image.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            var violet = new Color(0x48216e);
            var mint = new Color(0x86efd0);
            g.setColor(circle ? violet : mint);
            g.fillRect(0, 0, 640, 360);
            g.setColor(circle ? mint : violet);
            if (circle) g.fillOval(310, 50, 260, 260);
            else g.fillPolygon(new int[]{440, 580, 440, 300}, new int[]{40, 180, 320, 180}, 4);
            g.setFont(new Font("Monospaced", Font.BOLD, 24));
            g.drawString("THREADS / I1", 48, 68);
            g.setFont(new Font("SansSerif", Font.BOLD, 184));
            g.drawString(id, 44, 265);
            g.dispose();
            var folder = Files.createDirectories(Path.of(args[0], id));
            ImageIO.write(image, "png", folder.resolve("same.png").toFile());
        }
    }
}
