package Project.TextureEditor;

import Project.Helpers.RuntimeTexture;

import javax.imageio.*;
import javax.imageio.metadata.*;
import javax.imageio.stream.ImageInputStream;
import java.awt.*;
import java.awt.image.*;
import java.io.*;
import java.util.*;
import java.util.List;

final class GifFrames {
    //region Variables
    record Info(int frames, int width, int height, long totalMs) { }
    private static final int BACKGROUND = 0xFFFFFF;
    //endregion

    private GifFrames() { }

    //region Detection
    static boolean isGif(File file) {
        try (InputStream in = new FileInputStream(file)) {
            byte[] head = in.readNBytes(4);
            return head.length == 4 && head[0] == 'G' && head[1] == 'I' && head[2] == 'F' && head[3] == '8';
        }
        catch (IOException exception) { return false; }
    }
    static int[] fit(int width, int height, int maxWidth, int maxHeight) {
        if (width <= maxWidth && height <= maxHeight) return new int[]{width, height};
        double scale = Math.min((double) maxWidth / width, (double) maxHeight / height);
        return new int[]{Math.max(1, (int) Math.floor(width * scale)), Math.max(1, (int) Math.floor(height * scale))};
    }
    //endregion

    //region Reading
    static Info probe(File file) throws IOException {
        ImageReader reader = newReader();
        try (ImageInputStream stream = ImageIO.createImageInputStream(file)) {
            reader.setInput(stream, false, false);
            int count = reader.getNumImages(true);
            int[] screen = logicalScreen(reader);
            long total = 0;
            for (int i = 0; i < count; i++) total += meta(reader, i).delayMs;
            if (screen[0] <= 0 || screen[1] <= 0) { screen[0] = reader.getWidth(0); screen[1] = reader.getHeight(0); }
            return new Info(count, screen[0], screen[1], total);
        }
        finally { reader.dispose(); }
    }
    static TextureAnimation decode(File file, int step, int targetWidth, int targetHeight) throws IOException {
        ImageReader reader = newReader();
        try (ImageInputStream stream = ImageIO.createImageInputStream(file)) {
            reader.setInput(stream, false, false);
            int count = reader.getNumImages(true);
            int[] screen = logicalScreen(reader);
            if (screen[0] <= 0 || screen[1] <= 0) { screen[0] = reader.getWidth(0); screen[1] = reader.getHeight(0); }
            int width = screen[0], height = screen[1];
            boolean scaled = width != targetWidth || height != targetHeight;
            int[] canvas = new int[width * height];   // ARGB, starts fully transparent
            List<RuntimeTexture> kept = new ArrayList<>();
            List<Integer> delays = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                BufferedImage image = reader.read(i);
                Meta meta = meta(reader, i);
                int[] before = meta.disposal == 3 ? canvas.clone() : null;
                paint(canvas, width, height, image, meta);
                if (i % step == 0) {
                    kept.add(new RuntimeTexture(targetWidth, targetHeight, scaled ? scale(canvas, width, height, targetWidth, targetHeight) : flatten(canvas)));
                    delays.add(meta.delayMs);
                }
                else delays.set(delays.size() - 1, delays.getLast() + meta.delayMs);
                if (meta.disposal == 2) clear(canvas, width, height, meta);
                else if (before != null) canvas = before;
            }
            if (kept.isEmpty()) throw new IOException("The GIF has no frames");
            return new TextureAnimation(kept.toArray(new RuntimeTexture[0]), delays.stream().mapToInt(Integer::intValue).toArray());
        }
        finally { reader.dispose(); }
    }
    //endregion

    //region Frame Assembly
    private record Meta(int left, int top, int width, int height, int delayMs, int disposal) { }

    private static ImageReader newReader() throws IOException {
        Iterator<ImageReader> readers = ImageIO.getImageReadersByFormatName("gif");
        if (!readers.hasNext()) throw new IOException("No GIF reader is available");
        return readers.next();
    }
    private static int[] logicalScreen(ImageReader reader) throws IOException {
        IIOMetadata stream = reader.getStreamMetadata();
        if (stream == null) return new int[]{0, 0};
        IIOMetadataNode root = (IIOMetadataNode) stream.getAsTree("javax_imageio_gif_stream_1.0");
        for (org.w3c.dom.Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (!node.getNodeName().equals("LogicalScreenDescriptor")) continue;
            IIOMetadataNode element = (IIOMetadataNode) node;
            return new int[]{integer(element, "logicalScreenWidth"), integer(element, "logicalScreenHeight")};
        }
        return new int[]{0, 0};
    }
    private static Meta meta(ImageReader reader, int index) throws IOException {
        IIOMetadataNode root = (IIOMetadataNode) reader.getImageMetadata(index).getAsTree("javax_imageio_gif_image_1.0");
        int left = 0, top = 0, width = reader.getWidth(index), height = reader.getHeight(index), delayCs = 0, disposal = 0;
        for (org.w3c.dom.Node node = root.getFirstChild(); node != null; node = node.getNextSibling()) {
            IIOMetadataNode element = (IIOMetadataNode) node;
            if (node.getNodeName().equals("ImageDescriptor")) {
                left = integer(element, "imageLeftPosition");
                top = integer(element, "imageTopPosition");
                width = integer(element, "imageWidth");
                height = integer(element, "imageHeight");
            }
            else if (node.getNodeName().equals("GraphicControlExtension")) {
                delayCs = integer(element, "delayTime");
                disposal = switch (element.getAttribute("disposalMethod")) { case "restoreToBackgroundColor" -> 2; case "restoreToPrevious" -> 3; default -> 0; };
            }
        }
        if (delayCs < 2) delayCs = 10;
        return new Meta(left, top, width, height, delayCs * 10, disposal);
    }
    private static int integer(IIOMetadataNode element, String name) {
        try { return Integer.parseInt(element.getAttribute(name)); }
        catch (NumberFormatException exception) { return 0; }
    }
    private static void paint(int[] canvas, int canvasWidth, int canvasHeight, BufferedImage image, Meta meta) {
        int w = image.getWidth(), h = image.getHeight();
        int[] argb = image.getRGB(0, 0, w, h, null, 0, w);
        for (int y = 0; y < h; y++) {
            int cy = meta.top + y;
            if (cy < 0 || cy >= canvasHeight) continue;
            for (int x = 0; x < w; x++) {
                int cx = meta.left + x;
                if (cx < 0 || cx >= canvasWidth) continue;
                int pixel = argb[y * w + x];
                if ((pixel >>> 24) != 0) canvas[cy * canvasWidth + cx] = pixel | 0xFF000000;
            }
        }
    }
    private static void clear(int[] canvas, int canvasWidth, int canvasHeight, Meta meta) {
        for (int y = Math.max(0, meta.top); y < Math.min(canvasHeight, meta.top + meta.height); y++)
            for (int x = Math.max(0, meta.left); x < Math.min(canvasWidth, meta.left + meta.width); x++) canvas[y * canvasWidth + x] = 0;
    }
    private static int[] flatten(int[] canvas) {
        int[] rgb = new int[canvas.length];
        for (int i = 0; i < rgb.length; i++) rgb[i] = (canvas[i] >>> 24) == 0 ? BACKGROUND : canvas[i] & 0xFFFFFF;
        return rgb;
    }
    private static int[] scale(int[] canvas, int width, int height, int targetWidth, int targetHeight) {
        BufferedImage source = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        System.arraycopy(flatten(canvas), 0, ((DataBufferInt) source.getRaster().getDataBuffer()).getData(), 0, width * height);
        BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D g2d = target.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2d.drawImage(source, 0, 0, targetWidth, targetHeight, null);
        g2d.dispose();
        int[] rgb = ((DataBufferInt) target.getRaster().getDataBuffer()).getData().clone();
        for (int i = 0; i < rgb.length; i++) rgb[i] &= 0xFFFFFF;
        return rgb;
    }
    //endregion
}