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

    //region Pixel Grid
    private static boolean whole(double value) { return Math.abs(value - Math.rint(value)) < 1e-9; }
    public boolean isPlain() { return whole(rotation / 360.0) && scaleX == 1 && scaleY == 1; }
    public SpriteLayer aligned() {
        Point2D corner = toTexture(0, 0);
        double dx = Math.rint(corner.getX()) - corner.getX(), dy = Math.rint(corner.getY()) - corner.getY();
        if (Math.abs(dx) < 1e-9 && Math.abs(dy) < 1e-9) return this;
        return withPosition(x + dx, y + dy);
    }
    public SpriteLayer withWholePixelScale() {
        double newX = Math.copySign(Math.max(1, Math.rint(width * Math.abs(scaleX))) / width, scaleX);
        double newY = Math.copySign(Math.max(1, Math.rint(height * Math.abs(scaleY))) / height, scaleY);
        if (newX == scaleX && newY == scaleY) return this;
        return withTransform(x, y, rotation, newX, newY);
    }
    public SpriteLayer baked(int textureWidth, int textureHeight) {
        if (isPlain()) return rotation == 0 ? aligned() : withTransform(x, y, 0, 1, 1).aligned();
        AffineTransform inverse;
        try { inverse = transform().createInverse(); }
        catch (NoninvertibleTransformException exception) { return this; }
        Point2D[] corners = corners();
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (Point2D corner : corners) { minX = Math.min(minX, corner.getX()); maxX = Math.max(maxX, corner.getX()); minY = Math.min(minY, corner.getY()); maxY = Math.max(maxY, corner.getY()); }
        int x0 = (int) Math.floor(minX + 1e-9), y0 = (int) Math.floor(minY + 1e-9), x1 = (int) Math.ceil(maxX - 1e-9), y1 = (int) Math.ceil(maxY - 1e-9);
        if (x1 - x0 > MAX_SIZE) { x0 = Math.max(x0, 0); x1 = Math.min(x1, Math.max(x0 + 1, textureWidth)); }
        if (y1 - y0 > MAX_SIZE) { y0 = Math.max(y0, 0); y1 = Math.min(y1, Math.max(y0 + 1, textureHeight)); }
        int w = Math.clamp(x1 - x0, 1, MAX_SIZE), h = Math.clamp(y1 - y0, 1, MAX_SIZE);
        int[] out = new int[w * h];
        double[] point = new double[2];
        for (int py = 0; py < h; py++)
            for (int px = 0; px < w; px++) {
                point[0] = x0 + px + 0.5; point[1] = y0 + py + 0.5;
                inverse.transform(point, 0, point, 0, 1);
                int sx = (int) Math.floor(point[0]), sy = (int) Math.floor(point[1]);
                if (sx >= 0 && sy >= 0 && sx < width && sy < height) out[py * w + px] = argb[sy * width + sx];
            }
        return new SpriteLayer(name, visible, opacity, false, w, h, out, x0 + w / 2.0, y0 + h / 2.0, 0, 1, 1);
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