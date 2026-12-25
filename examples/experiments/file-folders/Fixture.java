import java.awt.Color;
import java.awt.Font;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import javax.imageio.ImageIO;

// Synthetic protocol fixture. Never packaged into the plugin.
class Fixture {
    public static void main(String[] args) throws Exception {
        boolean second = args[1].equals("B");
        var image = new BufferedImage(second ? 520 : 640, second ? 420 : 360, BufferedImage.TYPE_INT_RGB);
        var g = image.createGraphics();
        g.setColor(new Color(second ? 0x403553 : 0x10243b));
        g.fillRect(0, 0, image.getWidth(), image.getHeight());
        int[] colors = {0x50e2c2, 0xffbd63, 0x9186ff, 0xff8181};
        for (int i = 0; i < (second ? 3 : 4); i++) {
            g.setColor(new Color(colors[i]));
            g.fillRoundRect(48 + 138 * i, 48, 128, 120, 24, 24);
        }
        g.setColor(Color.WHITE);
        g.setFont(new Font("SansSerif", Font.BOLD, 44));
        g.drawString("Threads MCP", 48, 246);
        g.setFont(new Font("Monospaced", Font.PLAIN, 24));
        g.drawString("LOCAL PNG  /  04-" + args[1], 48, 296);
        g.dispose();
        try (var out = Files.newOutputStream(Path.of(args[0]), StandardOpenOption.CREATE_NEW)) {
            ImageIO.write(image, "png", out);
        }
    }
}
