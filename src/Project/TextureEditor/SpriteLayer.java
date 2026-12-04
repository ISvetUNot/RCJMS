package Project.TextureEditor;

import java.awt.geom.*;
import java.awt.image.*;

public record SpriteLayer(String name, boolean visible, double opacity, boolean smooth, int width, int height, int[] argb,
                          double x, double y, double rotation, double scaleX, double scaleY) {
    //region Variables
    public static final double MIN_SCALE = 0.01;
    public static final int MAX_SIZE = 4096;
    //endregion

    //region Constructors
    public SpriteLayer {
        if (width < 1 || height < 1 || width > MAX_SIZE || height > MAX_SIZE) throw new IllegalArgumentException("layer size " + width + "x" + height);
        if (argb == null || argb.length != width * height) throw new IllegalArgumentException("layer pixels do not match its size");
        if (name == null) name = "";
        opacity = Math.clamp(opacity, 0.0, 1.0);
        scaleX = safeScale(scaleX);
        scaleY = safeScale(scaleY);
    }
    private static double safeScale(double value) {
        if (Double.isNaN(value)) return 1;
        return Math.abs(value) < MIN_SCALE ? (value < 0 ? -MIN_SCALE : MIN_SCALE) : value;
    }
    public static SpriteLayer blank(String name, int width, int height, double centreX, double centreY) {
        return new SpriteLayer(name, true, 1, false, width, height, new int[width * height], centreX, centreY, 0, 1, 1);
    }
    public static SpriteLayer fromImage(String name, BufferedImage image, double centreX, double centreY) {
        int w = image.getWidth(), h = image.getHeight();
        int[] pixels = image.getRGB(0, 0, w, h, null, 0, w);
        return new SpriteLayer(name, true, 1, false, w, h, pixels, centreX, centreY, 0, 1, 1);
    }
    //endregion

    //region Geometry
    public AffineTransform transform() {
        AffineTransform transform = new AffineTransform();
        transform.translate(x, y);
        transform.rotate(Math.toRadians(rotation));
        transform.scale(scaleX, scaleY);
        transform.translate(-width / 2.0, -height / 2.0);
        return transform;
    }
    public Point2D toLayer(double textureX, double textureY) {
        try { return transform().createInverse().transform(new Point2D.Double(textureX, textureY), null); }
        catch (NoninvertibleTransformException exception) { return null; }
    }
    public Point2D toTexture(double layerX, double layerY) { return transform().transform(new Point2D.Double(layerX, layerY), null); }
    public Point2D[] corners() {
        AffineTransform transform = transform();
        return new Point2D[]{
                transform.transform(new Point2D.Double(0, 0), null), transform.transform(new Point2D.Double(width, 0), null),
                transform.transform(new Point2D.Double(width, height), null), transform.transform(new Point2D.Double(0, height), null)};
    }
    public boolean contains(double textureX, double textureY) {
        Point2D local = toLayer(textureX, textureY);
        return local != null && local.getX() >= 0 && local.getY() >= 0 && local.getX() < width && local.getY() < height;
    }
    //endregion

    //region Copies
    public SpriteLayer withName(String value) { return new SpriteLayer(value, visible, opacity, smooth, width, height, argb, x, y, rotation, scaleX, scaleY); }
    public SpriteLayer withVisible(boolean value) { return new SpriteLayer(name, value, opacity, smooth, width, height, argb, x, y, rotation, scaleX, scaleY); }
    public SpriteLayer withOpacity(double value) { return new SpriteLayer(name, visible, value, smooth, width, height, argb, x, y, rotation, scaleX, scaleY); }
    public SpriteLayer withSmooth(boolean value) { return new SpriteLayer(name, visible, opacity, value, width, height, argb, x, y, rotation, scaleX, scaleY); }
    public SpriteLayer withTransform(double newX, double newY, double newRotation, double newScaleX, double newScaleY) {
        return new SpriteLayer(name, visible, opacity, smooth, width, height, argb, newX, newY, newRotation, newScaleX, newScaleY);
    }
    public SpriteLayer withPosition(double newX, double newY) { return withTransform(newX, newY, rotation, scaleX, scaleY); }
    public SpriteLayer withPixels(int[] pixels) { return new SpriteLayer(name, visible, opacity, smooth, width, height, pixels, x, y, rotation, scaleX, scaleY); }
    //endregion

    //region Pixels
    public long weightBytes() { return (long) width * height * 4L; }
    public BufferedImage image() {
        DataBufferInt buffer = new DataBufferInt(argb, argb.length);
        WritableRaster raster = Raster.createPackedRaster(buffer, width, height, width, new int[]{0x00FF0000, 0x0000FF00, 0x000000FF, 0xFF000000}, null);
        return new BufferedImage(ColorModel.getRGBdefault(), raster, false, null);
    }
    //endregion
}