package Project.TextureCreator;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.Base64;

public final class TexImage {
    //region Variables
    public static final int MAX_SIDE = 2048, MAX_COUNT = 32;
    private final int id;
    private final String name;
    private final int width, height;
    private final int[] argb;
    private String png;
    //endregion

    //region Constructors
    public TexImage(int id, String name, int width, int height, int[] argb) {
        if (width < 1 || height < 1 || width > MAX_SIDE || height > MAX_SIDE || argb.length != width * height) throw new IllegalArgumentException("image size " + width + "x" + height);
        this.id = id;
        this.name = name == null ? "" : name;
        this.width = width;
        this.height = height;
        this.argb = argb;
    }
    public static TexImage from(int id, String name, BufferedImage source) {
        BufferedImage image = source;
        if (image.getWidth() > MAX_SIDE || image.getHeight() > MAX_SIDE) {
            double scale = Math.min((double) MAX_SIDE / image.getWidth(), (double) MAX_SIDE / image.getHeight());
            BufferedImage smaller = new BufferedImage(Math.max(1, (int) (image.getWidth() * scale)), Math.max(1, (int) (image.getHeight() * scale)), BufferedImage.TYPE_INT_ARGB);
            java.awt.Graphics2D g2d = smaller.createGraphics();
            g2d.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION, java.awt.RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2d.drawImage(image, 0, 0, smaller.getWidth(), smaller.getHeight(), null);
            g2d.dispose();
            image = smaller;
        }
        int w = image.getWidth(), h = image.getHeight();
        return new TexImage(id, name, w, h, image.getRGB(0, 0, w, h, null, 0, w));
    }
    //endregion

    //region Access
    public int id() { return id; }
    public String name() { return name; }
    public int width() { return width; }
    public int height() { return height; }
    public int[] argb() { return argb; }
    //endregion

    //region Storage
    public synchronized String pngBase64() {
        if (png != null) return png;
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, width, height, argb, 0, width);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try { ImageIO.write(image, "png", out); }
        catch (IOException exception) { throw new UncheckedIOException(exception); }
        return png = Base64.getEncoder().encodeToString(out.toByteArray());
    }
    public static TexImage fromBase64(int id, String name, String text) throws IOException {
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(Base64.getDecoder().decode(text)));
        if (image == null) throw new IOException("unreadable image");
        TexImage made = from(id, name, image);
        made.png = text;
        return made;
    }
    //endregion
}