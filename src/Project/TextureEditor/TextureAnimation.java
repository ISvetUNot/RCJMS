package Project.TextureEditor;

import Project.Helpers.RuntimeTexture;

import java.io.*;
import java.lang.ref.SoftReference;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

public final class TextureAnimation {
    //region Variables
    public static final long MAX_BYTES = 1L << 30;
    public static final int MAX_FRAMES = 100_000;
    static final int VERSION = 3;

    private final RuntimeTexture[] frames;
    private final int[] delaysMs;
    private final long[] ends;
    private final long totalMs;

    private record Cached(long modified, long size, int maxWidth, int maxHeight, SoftReference<TextureAnimation> reference) { }
    private static final Map<Path, Cached> CACHE = new HashMap<>();
    //endregion

    //region Constructors
    public TextureAnimation(RuntimeTexture[] frames, int[] delaysMs) {
        if (frames.length == 0 || delaysMs.length != frames.length) throw new IllegalArgumentException("frames and delays do not match");
        for (RuntimeTexture frame : frames) if (frame.width() != frames[0].width() || frame.height() != frames[0].height()) throw new IllegalArgumentException("all frames must have the same size");
        this.frames = frames.clone();
        this.delaysMs = delaysMs.clone();
        this.ends = new long[frames.length];
        long sum = 0;
        for (int i = 0; i < frames.length; i++) { sum += Math.max(1, this.delaysMs[i]); ends[i] = sum; }
        this.totalMs = sum;
    }
    public static TextureAnimation still(RuntimeTexture texture) { return new TextureAnimation(new RuntimeTexture[]{texture}, new int[]{1000}); }
    //endregion

    //region Access
    public boolean animated() { return frames.length > 1; }
    public int frameCount() { return frames.length; }
    public int width() { return frames[0].width(); }
    public int height() { return frames[0].height(); }
    public RuntimeTexture frame(int index) { return frames[index]; }
    public int delayMs(int index) { return delaysMs[index]; }
    public long totalMs() { return totalMs; }
    public long weightBytes() { return weightOf(frames.length, width(), height()); }
    public static long weightOf(int frameCount, int width, int height) { return (long) frameCount * width * height * 4L; }
    public int indexAt(long timeMs) {
        if (frames.length == 1) return 0;
        long t = Math.floorMod(timeMs, totalMs);
        int low = 0, high = frames.length - 1;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (ends[middle] > t) high = middle; else low = middle + 1;
        }
        return low;
    }
    public RuntimeTexture at(long timeMs) { return frames[indexAt(timeMs)]; }
    //endregion

    //region Reading
    public static boolean isAnimatedFile(Path file) {
        if (!Files.isRegularFile(file)) return false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 16))) {
            return in.readInt() == TextureEditorView.TEXTURE_FILE_MAGIC && in.readUnsignedByte() == VERSION;
        }
        catch (IOException exception) { return false; }
    }
    public static synchronized TextureAnimation read(Path file, int maxWidth, int maxHeight) throws IOException {
        if (!Files.exists(file)) return still(RuntimeTexture.empty());
        Path key = file.toAbsolutePath().normalize();
        long modified = Files.getLastModifiedTime(file).toMillis(), size = Files.size(file);
        Cached cached = CACHE.get(key);
        if (cached != null && cached.modified == modified && cached.size == size && cached.maxWidth == maxWidth && cached.maxHeight == maxHeight) {
            TextureAnimation alive = cached.reference.get();
            if (alive != null) return alive;
        }
        TextureAnimation loaded = readUncached(file, maxWidth, maxHeight, false);
        CACHE.put(key, new Cached(modified, size, maxWidth, maxHeight, new SoftReference<>(loaded)));
        return loaded;
    }
    public static RuntimeTexture readFirstFrame(Path file, int maxWidth, int maxHeight) throws IOException {
        if (!Files.exists(file)) return RuntimeTexture.empty();
        return readUncached(file, maxWidth, maxHeight, true).frame(0);
    }
    private static TextureAnimation readUncached(Path file, int maxWidth, int maxHeight, boolean firstOnly) throws IOException {
        int version;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != TextureEditorView.TEXTURE_FILE_MAGIC) throw new IOException("Invalid RCTX file (bad signature): " + file);
            version = in.readUnsignedByte();
            if (version == VERSION) return readAnimation(in, file, maxWidth, maxHeight, firstOnly);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
        return still(TextureEditorView.readRuntimeTexture(file, maxWidth, maxHeight));
    }
    private static TextureAnimation readAnimation(DataInputStream in, Path file, int maxWidth, int maxHeight, boolean firstOnly) throws IOException {
        int width = in.readUnsignedShort(), height = in.readUnsignedShort(), count = in.readInt();
        if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight) throw new IOException("Invalid RCTX dimensions: " + width + "x" + height + " in " + file);
        if (count < 1 || count > MAX_FRAMES) throw new IOException("Invalid RCTX frame count " + count + ": " + file);
        if (weightOf(count, width, height) > MAX_BYTES && !firstOnly) throw new IOException("Animation is over the " + (MAX_BYTES >> 20) + " MB limit: " + file);
        int[] delays = new int[count];
        for (int i = 0; i < count; i++) delays[i] = in.readInt();
        int wanted = firstOnly ? 1 : count;
        RuntimeTexture[] frames = new RuntimeTexture[wanted];
        try (InflaterInputStream inflater = new InflaterInputStream(in)) {
            byte[] raw = new byte[width * height * 3];
            for (int f = 0; f < wanted; f++) {
                int filled = 0;
                while (filled < raw.length) {
                    int read = inflater.read(raw, filled, raw.length - filled);
                    if (read < 0) throw new IOException("RCTX file is truncated or corrupted: " + file);
                    filled += read;
                }
                int[] pixels = new int[width * height];
                for (int i = 0, p = 0; i < pixels.length; i++) pixels[i] = ((raw[p++] & 0xFF) << 16) | ((raw[p++] & 0xFF) << 8) | (raw[p++] & 0xFF);
                frames[f] = new RuntimeTexture(width, height, pixels);
            }
        }
        catch (OutOfMemoryError exception) { throw new IOException("Not enough memory to load this animation (" + weightOf(count, width, height) / (1024 * 1024) + " MB)", exception); }
        return new TextureAnimation(frames, Arrays.copyOf(delays, wanted));
    }
    //endregion

    //region Writing
    public void write(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        int width = width(), height = height();
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary), 1 << 16))) {
            out.writeInt(TextureEditorView.TEXTURE_FILE_MAGIC);
            out.writeByte(VERSION);
            out.writeShort(width);
            out.writeShort(height);
            out.writeInt(frames.length);
            for (int delay : delaysMs) out.writeInt(delay);
            DeflaterOutputStream compressed = new DeflaterOutputStream(out, deflater, 1 << 16);
            byte[] raw = new byte[width * height * 3];
            for (RuntimeTexture frame : frames) {
                int[] pixels = frame.pixels();
                for (int i = 0, p = 0; i < pixels.length; i++) {
                    int color = pixels[i];
                    raw[p++] = (byte) (color >> 16);
                    raw[p++] = (byte) (color >> 8);
                    raw[p++] = (byte) color;
                }
                compressed.write(raw);
            }
            compressed.finish();
        }
        finally { deflater.end(); }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }
    //endregion
}