package Project.TextureEditor;

import Project.Helpers.RuntimeTexture;

import java.awt.*;
import java.awt.image.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.zip.*;

public final class TextureLayers {
    //region Variables
    static final int VERSION = 4;
    public static final int MAX_LAYERS = 64;
    private static final int EMPTY_COLOR = -1, SAVED_EMPTY_COLOR = 0xFFFFFF;

    public record Layered(int[][] base, List<SpriteLayer> layers) { }
    //endregion

    private TextureLayers() { }

    //region Composing
    public static void compose(BufferedImage target, int[][] base, List<SpriteLayer> layers) {
        int w = target.getWidth(), h = target.getHeight();
        int[] data = ((DataBufferInt) target.getRaster().getDataBuffer()).getData();
        for (int y = 0; y < h; y++) {
            int[] row = y < base.length ? base[y] : null;
            for (int x = 0; x < w; x++) {
                int color = row != null && x < row.length ? row[x] : EMPTY_COLOR;
                data[y * w + x] = color == EMPTY_COLOR ? SAVED_EMPTY_COLOR : color & 0xFFFFFF;
            }
        }
        if (layers.isEmpty()) return;
        Graphics2D g2d = target.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_SPEED);
        for (SpriteLayer layer : layers) {
            if (!layer.visible() || layer.opacity() <= 0) continue;
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, layer.smooth() ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2d.setComposite(AlphaComposite.SrcOver.derive((float) layer.opacity()));
            g2d.drawImage(layer.image(), layer.transform(), null);
        }
        g2d.dispose();
    }
    public static int[] flatten(int[][] base, List<SpriteLayer> layers) {
        BufferedImage image = new BufferedImage(base[0].length, base.length, BufferedImage.TYPE_INT_RGB);
        compose(image, base, layers);
        int[] pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < pixels.length; i++) pixels[i] &= 0xFFFFFF;
        return pixels;
    }
    //endregion

    //region Reading
    public static boolean isLayeredFile(Path file) {
        if (!Files.isRegularFile(file)) return false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 16))) {
            return in.readInt() == TextureEditorView.TEXTURE_FILE_MAGIC && in.readUnsignedByte() == VERSION;
        }
        catch (IOException exception) { return false; }
    }
    public static RuntimeTexture readFlattened(Path file, int maxWidth, int maxHeight) throws IOException {
        Layered layered = read(file, maxWidth, maxHeight);
        int[][] base = layered.base();
        return new RuntimeTexture(base[0].length, base.length, flatten(base, layered.layers()));
    }
    public static Layered read(Path file, int maxWidth, int maxHeight) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 1 << 16))) {
            if (in.readInt() != TextureEditorView.TEXTURE_FILE_MAGIC) throw new IOException("Invalid RCTX file (bad signature): " + file);
            int version = in.readUnsignedByte();
            if (version != VERSION) throw new IOException("Not a layered RCTX file (version " + version + "): " + file);
            int width = in.readUnsignedShort(), height = in.readUnsignedShort();
            if (width < 1 || height < 1 || width > maxWidth || height > maxHeight) throw new IOException("Invalid RCTX dimensions: " + width + "x" + height + " in " + file);

            int baseLength = in.readInt();
            if (baseLength < 16 || baseLength > maxWidth * (long) maxHeight * 3L + 8192L) throw new IOException("Invalid RCTX background size: " + file);
            byte[] baseBytes = in.readNBytes(baseLength);
            if (baseBytes.length != baseLength) throw new IOException("RCTX file is truncated: " + file);
            RuntimeTexture background;
            try (DataInputStream baseIn = new DataInputStream(new ByteArrayInputStream(baseBytes))) {
                if (baseIn.readInt() != TextureEditorView.TEXTURE_FILE_MAGIC || baseIn.readUnsignedByte() != 2) throw new IOException("Invalid RCTX background block: " + file);
                background = TextureEditorView.readStillBody(baseIn, file, maxWidth, maxHeight);
            }
            if (background.width() != width || background.height() != height) throw new IOException("RCTX background does not match the texture size: " + file);

            int count = in.readUnsignedShort();
            if (count > MAX_LAYERS) throw new IOException("Too many layers (" + count + "): " + file);
            List<SpriteLayer> layers = new ArrayList<>(count);
            long weight = 0;
            for (int i = 0; i < count; i++) {
                String name = in.readUTF();
                int flags = in.readUnsignedByte();
                float opacity = in.readFloat();
                double x = in.readDouble(), y = in.readDouble(), rotation = in.readDouble(), scaleX = in.readDouble(), scaleY = in.readDouble();
                int w = in.readUnsignedShort(), h = in.readUnsignedShort(), compressedLength = in.readInt();
                if (w < 1 || h < 1 || w > SpriteLayer.MAX_SIZE || h > SpriteLayer.MAX_SIZE) throw new IOException("Invalid layer size " + w + "x" + h + ": " + file);
                weight += (long) w * h * 4L;
                if (weight > TextureAnimation.MAX_BYTES) throw new IOException("The layers are over the " + (TextureAnimation.MAX_BYTES >> 20) + " MB limit: " + file);
                if (compressedLength < 0 || compressedLength > (long) w * h * 4L + 65536L) throw new IOException("Invalid layer data size: " + file);
                byte[] compressed = in.readNBytes(compressedLength);
                if (compressed.length != compressedLength) throw new IOException("RCTX file is truncated: " + file);
                int[] pixels = new int[w * h];
                try (InflaterInputStream inflater = new InflaterInputStream(new ByteArrayInputStream(compressed))) {
                    byte[] raw = new byte[w * 4];
                    for (int row = 0; row < h; row++) {
                        int filled = 0;
                        while (filled < raw.length) {
                            int read = inflater.read(raw, filled, raw.length - filled);
                            if (read < 0) throw new IOException("RCTX layer data is truncated: " + file);
                            filled += read;
                        }
                        for (int column = 0, p = 0; column < w; column++, p += 4) pixels[row * w + column] = ((raw[p] & 0xFF) << 24) | ((raw[p + 1] & 0xFF) << 16) | ((raw[p + 2] & 0xFF) << 8) | (raw[p + 3] & 0xFF);
                    }
                }
                layers.add(new SpriteLayer(name, (flags & 1) != 0, opacity, (flags & 2) != 0, w, h, pixels, x, y, rotation, scaleX, scaleY));
            }
            return new Layered(background.toMatrix(), layers);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
        catch (OutOfMemoryError exception) { throw new IOException("Not enough memory to load this texture", exception); }
    }
    //endregion

    //region Writing
    public static void write(Path file, int[][] base, List<SpriteLayer> layers) throws IOException {
        if (layers.size() > MAX_LAYERS) throw new IOException("Too many layers (" + layers.size() + ")");
        byte[] background = TextureEditorView.encodeStill(base, file);
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary), 1 << 16))) {
            out.writeInt(TextureEditorView.TEXTURE_FILE_MAGIC);
            out.writeByte(VERSION);
            out.writeShort(base[0].length);
            out.writeShort(base.length);
            out.writeInt(background.length);
            out.write(background);
            out.writeShort(layers.size());
            for (SpriteLayer layer : layers) {
                out.writeUTF(layer.name());
                out.writeByte((layer.visible() ? 1 : 0) | (layer.smooth() ? 2 : 0));
                out.writeFloat((float) layer.opacity());
                out.writeDouble(layer.x());
                out.writeDouble(layer.y());
                out.writeDouble(layer.rotation());
                out.writeDouble(layer.scaleX());
                out.writeDouble(layer.scaleY());
                out.writeShort(layer.width());
                out.writeShort(layer.height());
                byte[] compressed = compress(layer);
                out.writeInt(compressed.length);
                out.write(compressed);
            }
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }
    private static byte[] compress(SpriteLayer layer) throws IOException {
        int[] pixels = layer.argb();
        Deflater deflater = new Deflater(pixels.length > 1_000_000 ? Deflater.BEST_SPEED : Deflater.DEFAULT_COMPRESSION);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(Math.max(1024, pixels.length / 2));
        try (DeflaterOutputStream out = new DeflaterOutputStream(bytes, deflater, 1 << 16)) {
            byte[] raw = new byte[layer.width() * 4];
            for (int row = 0; row < layer.height(); row++) {
                for (int column = 0, p = 0; column < layer.width(); column++, p += 4) {
                    int argb = pixels[row * layer.width() + column];
                    raw[p] = (byte) (argb >>> 24);
                    raw[p + 1] = (byte) (argb >> 16);
                    raw[p + 2] = (byte) (argb >> 8);
                    raw[p + 3] = (byte) argb;
                }
                out.write(raw);
            }
        }
        finally { deflater.end(); }
        return bytes.toByteArray();
    }
    //endregion
}