package Project.TextureCreator;

import Project.Helpers.RuntimeTexture;
import Project.TextureEditor.TextureEditorView;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;

/** RCTX version 5: a texture that is a node graph instead of pixels. */
public final class TexFile {
    //region Variables
    public static final int VERSION = 5;
    private static final int MAX_JSON_BYTES = 192 << 20;
    //endregion

    //region Constructors
    private TexFile() {}
    //endregion

    //region Detection
    public static boolean isProgramFile(Path file) {
        if (file == null || !Files.isRegularFile(file)) return false;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file), 16))) {
            return in.readInt() == TextureEditorView.TEXTURE_FILE_MAGIC && in.readUnsignedByte() == VERSION;
        }
        catch (IOException exception) { return false; }
    }
    //endregion

    //region Reading
    public static TexDoc read(Path file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != TextureEditorView.TEXTURE_FILE_MAGIC) throw new IOException("Invalid RCTX file (bad signature): " + file);
            int version = in.readUnsignedByte();
            if (version != VERSION) throw new IOException("Not a node texture: " + file);
            int width = in.readUnsignedShort(), height = in.readUnsignedShort();
            int length = in.readInt();
            if (length < 1 || length > MAX_JSON_BYTES) throw new IOException("Invalid node texture size: " + file);
            byte[] packed = in.readNBytes(length);
            if (packed.length != length) throw new IOException("RCTX file is truncated or corrupted: " + file);
            try (InflaterInputStream inflater = new InflaterInputStream(new ByteArrayInputStream(packed))) {
                byte[] json = inflater.readNBytes(MAX_JSON_BYTES);
                TexDoc doc = TexIO.fromJson(new String(json, StandardCharsets.UTF_8));
                doc.width = Math.clamp(width, TexDoc.MIN_SIZE, TexDoc.MAX_SIZE);
                doc.height = Math.clamp(height, TexDoc.MIN_SIZE, TexDoc.MAX_SIZE);
                return doc;
            }
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
        catch (RuntimeException exception) { throw new IOException("Node texture is damaged: " + file, exception); }
    }
    //endregion

    //region Writing
    public static void write(Path file, TexDoc doc) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
        ByteArrayOutputStream packed = new ByteArrayOutputStream();
        try (DeflaterOutputStream deflater = new DeflaterOutputStream(packed, new Deflater(Deflater.BEST_COMPRESSION))) {
            deflater.write(TexIO.toJson(doc).getBytes(StandardCharsets.UTF_8));
        }
        try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temporary)))) {
            out.writeInt(TextureEditorView.TEXTURE_FILE_MAGIC);
            out.writeByte(VERSION);
            out.writeShort(doc.width);
            out.writeShort(doc.height);
            out.writeInt(packed.size());
            packed.writeTo(out);
        }
        Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
    }
    //endregion

    //region Baking
    public static RuntimeTexture bakeStill(TexDoc doc, int maxSide) {
        TexProgram program = TexProgram.compile(doc);
        int width = doc.width, height = doc.height;
        if (maxSide > 0 && Math.max(width, height) > maxSide) {
            double scale = (double) maxSide / Math.max(width, height);
            width = Math.max(1, (int) Math.round(width * scale));
            height = Math.max(1, (int) Math.round(height * scale));
        }
        int[] pixels = new int[width * height];
        program.render(width, height, 0, doc.seed, pixels);
        return new RuntimeTexture(width, height, pixels);
    }
    public static Project.TextureEditor.TextureAnimation bakePreview(TexDoc doc) {
        TexProgram program = TexProgram.compile(doc);
        int pixels = Math.max(1, doc.width * doc.height);
        int frames = program.animated() ? Math.clamp(Math.min(doc.loopSeconds * 10, 6_000_000 / pixels), 1, 40) : 1;
        RuntimeTexture[] list = new RuntimeTexture[frames];
        int[] delays = new int[frames];
        for (int i = 0; i < frames; i++) {
            int[] out = new int[pixels];
            program.render(doc.width, doc.height, i * 0.1, doc.seed, out);
            list[i] = new RuntimeTexture(doc.width, doc.height, out);
            delays[i] = 100;
        }
        return new Project.TextureEditor.TextureAnimation(list, delays);
    }
    public static RuntimeTexture bakeStill(Path file, int maxSide) throws IOException { return bakeStill(read(file), maxSide); }
    //endregion
}