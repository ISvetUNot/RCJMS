package Project.TextureEditor;
import Project.MainMenu.MainMenuView;
import Project.RCJMS;
import Project.Helpers.*;
import Project.StyleUI.*;
import Project.TextureCreator.*;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.RoundRectangle2D;
import java.util.List;
import java.awt.image.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

import static Project.Helpers.EditorKit.*;

public class TextureEditorView extends JPanel {
    //region Variables
    //region Limits and Layout
    public static final int MIN_TEXTURE_SIZE = 1, MAX_TEXTURE_SIZE = 4096, MAX_FINISH_HEIGHT = 2048;
    private static final int ABSOLUTE_MAX_TEXTURE_DIMENSION = 4096;
    private static final int[] PRESETS = {8, 16, 32, 64};
    private static final int MIN_TOOL_SIZE = 1, MAX_TOOL_SIZE = 16, MAX_HISTORY = 40;
    private static final long HISTORY_BUDGET = 1L << 30, HEAVY_WEIGHT = 64L << 20;
    private static final long HEAVY_PIXELS = 1_000_000, RECOMPOSE_NANOS = 120_000_000L;
    private static final int LEFT_WIDTH = 168, RIGHT_WIDTH = 216;
    //endregion
    //region Colors
    private static final int ORIGINAL_WALL_COLOR = 0xECD485;
    private static final int ORIGINAL_FLOOR_COLOR = 0xD3AF63;
    private static final int ORIGINAL_CEILING_COLOR = 0x816E1E;
    private static final int ORIGINAL_FINISH_COLOR = 0x33FF66;
    private static final int EMPTY_COLOR = -1;
    private static final int SAVED_EMPTY_COLOR = 0xFFFFFF;
    //endregion
    //region File Format
    public static final int TEXTURE_FILE_MAGIC = 0x52435458;
    //RCTX Extension Token
    private static final int TEXTURE_FORMAT_VERSION = 2;
    private static final int RCTX_PIXEL_RGB888 = 0, RCTX_PIXEL_PALETTE8 = 1, RCTX_FLAG_DEFLATE = 1;
    //endregion
    //region Editor State
    private static final String[] MODE_KEYS = {"te.walls", "te.floor", "te.ceiling", "te.finish"};
    private static final String[] FILE_NAMES = {"walls", "floor", "ceiling", "finish"};   // slot files and the suggested PNG name
    private final int[][][] textures = {{{ORIGINAL_WALL_COLOR}}, {{ORIGINAL_FLOOR_COLOR}}, {{ORIGINAL_CEILING_COLOR}}, {{ORIGINAL_FINISH_COLOR}}};
    private final TextureAnimation[] animations = new TextureAnimation[4];
    private final TextureAnimation[] animationsOnDisk = new TextureAnimation[4];
    private record ProceduralTexture(TexDoc doc, TextureAnimation preview) { }
    private final ProceduralTexture[] procedural = new ProceduralTexture[4];
    private final TexDoc[] proceduralOnDisk = new TexDoc[4];
    private boolean[] decalFlags = TextureFx.loadDecals();
    private ProceduralTexture proc(int m) { ProceduralTexture p = procedural[m]; return p != null && animations[m] == p.preview() ? p : null; }
    private String readOnlyKey(int m) { return proc(m) != null ? "te.proc_readonly" : "te.animated_readonly"; }
    private final int[] shownFrame = new int[4];
    private final long animationStartNanos = System.nanoTime();
    private javax.swing.Timer animationTimer;
    @SuppressWarnings("unchecked")
    private final List<SpriteLayer>[] layers = new List[]{List.of(), List.of(), List.of(), List.of()};
    private final int[] activeLayer = {-1, -1, -1, -1};
    private final BufferedImage[] images = new BufferedImage[4];
    private final boolean[] imageDirty = {true, true, true, true};
    private TextureMode mode = TextureMode.WALLS;
    private Tool currentTool = Tool.BRUSH;
    private int brushSize = 1, eraserSize = 1;
    private boolean dirty = false;
    private boolean updatingControls;
    //endregion
    //region Stroke State
    private Snapshot strokeSnapshot;
    private boolean strokePushed;
    private Tool strokeTool;
    private int strokeLastX, strokeLastY;
    private int strokeLayer = -1;
    //endregion
    //region Layer State
    private LayerGizmo.Gesture gesture;
    private Snapshot gestureSnapshot;
    private boolean gesturePushed;
    private String hoveredPart;
    private long lastNudgeNanos;
    private final long[] lastComposeNanos = new long[4];
    private javax.swing.Timer recomposeTimer;
    private final LayerPanel layerPanel;
    //endregion
    //region History State
    private final Deque<Snapshot> undoHistory = new ArrayDeque<>(), redoHistory = new ArrayDeque<>();
    //endregion
    //region UI Components
    private final Style currentStyle = loadTheme();
    private final ToolButton decalButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.DECAL, "te.decals").tip("te.decals_tip", null).toggle().size(100, 34);
    private final ToolButton advancedButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.NODES, "te.advanced").tip("te.advanced_tip", null).size(100, 34);
    private final TextureCanvas canvas = new TextureCanvas();
    private final ColorPicker colorPicker = new ColorPicker(currentStyle, RIGHT_WIDTH - 32, 96);
    private final HintBar hintBar = new HintBar();
    private final Text hoverText = new Text(null, 12f, true, TEXT, 2);
    private final Text dirtyText = new Text(null, 12f, true, WARN, 0);
    private final Text sizeValue = new Text(null, 12f, true, TEXT, 2);
    private final Text maxText = new Text(null, 10.5f, false, MUTED, 0);
    private final ModeTab[] tabs = new ModeTab[4];
    private final ToolButton[] toolButtons = new ToolButton[8];
    private final ToolButton undoButton = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.UNDO, null).tip("undo", "Ctrl+Z");
    private final ToolButton redoButton = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.REDO, null).tip("redo", "Ctrl+Y");
    private final ToolButton[] presetButtons = new ToolButton[4];
    private final StyledSlider sizeSlider = new StyledSlider(currentStyle, MIN_TOOL_SIZE, MAX_TOOL_SIZE, 1);
    private final StyledTextField widthField = new StyledTextField(currentStyle, "1");
    private final StyledTextField heightField = new StyledTextField(currentStyle, "1");
    private final TilePreview preview = new TilePreview();
    private final SlotStrip slotStrip = new SlotStrip(this::onSlotClicked);
    private final WeightBar weightBar = new WeightBar();
    private TextureMode slotsShownFor;
    //endregion
    //endregion

    //region Constructors
    public TextureEditorView() throws IOException { this(TextureMode.WALLS); }
    public TextureEditorView(TextureMode startMode) throws IOException {
        layerPanel = new LayerPanel(currentStyle, new LayerHost());
        setLayout(new BorderLayout(10, 8));
        setBorder(new EmptyBorder(10, 10, 8, 10));
        setBackground(BG);

        add(buildHeader(), BorderLayout.NORTH);
        add(buildBody(), BorderLayout.CENTER);
        add(buildStatusBar(), BorderLayout.SOUTH);
        setupKeyBinds();

        animationTimer = new javax.swing.Timer(40, _ -> tickAnimation());
        loadTexturesFromTmp();
        colorPicker.setColor(ORIGINAL_WALL_COLOR, true);
        selectTool(Tool.BRUSH);
        showMode(startMode);
    }
    @Override public void addNotify() { super.addNotify(); animationTimer.start(); }
    @Override public void removeNotify() { animationTimer.stop(); super.removeNotify(); }
    //endregion

    //region Texture Files
    public void saveTexturesToTmp() throws IOException {
        Files.createDirectories(AppPaths.DATA_DIR);

        writeMode(AppPaths.WALL_TEXTURE_FILE, 0);
        writeMode(AppPaths.FLOOR_TEXTURE_FILE, 1);
        writeMode(AppPaths.CEILING_TEXTURE_FILE, 2);
        writeMode(AppPaths.FINISH_TEXTURE_FILE, 3);
        TextureFx.saveDecals(decalFlags);
    }
    private void writeMode(Path file, int m) throws IOException {
        ProceduralTexture node = proc(m);
        if (node != null) {
            if (proceduralOnDisk[m] != node.doc() || !TexFile.isProgramFile(file)) { TexFile.write(file, node.doc()); proceduralOnDisk[m] = node.doc(); }
            animationsOnDisk[m] = null;
            return;
        }
        proceduralOnDisk[m] = null;
        TextureAnimation animation = animations[m];
        if (animation == null && !layers[m].isEmpty()) { TextureLayers.write(file, textures[m], layers[m]); animationsOnDisk[m] = null; return; }
        if (animation == null) { writeTexture(file, textures[m]); animationsOnDisk[m] = null; return; }
        if (animation != animationsOnDisk[m] || !Files.isRegularFile(file)) { animation.write(file); animationsOnDisk[m] = animation; }
    }
    public void loadTexturesFromTmp() throws IOException {
        Path[] files = {AppPaths.WALL_TEXTURE_FILE, AppPaths.FLOOR_TEXTURE_FILE, AppPaths.CEILING_TEXTURE_FILE, AppPaths.FINISH_TEXTURE_FILE};
        for (int i = 0; i < files.length; i++) {
            int maxHeight = i == TextureMode.FINISH.ordinal() ? MAX_FINISH_HEIGHT : MAX_TEXTURE_SIZE;
            if (TextureLayers.isLayeredFile(files[i])) {
                TextureLayers.Layered layered = TextureLayers.read(files[i], MAX_TEXTURE_SIZE, maxHeight);
                if (!isValidTexture(layered.base())) continue;
                int[] layeredSize = sizeOf(layered.base(), maxHeight);
                textures[i] = normalizeTexture(layered.base(), layeredSize[0], layeredSize[1]);
                layers[i] = List.copyOf(layered.layers());
                activeLayer[i] = -1;
                animations[i] = null;
                animationsOnDisk[i] = null;
                shownFrame[i] = 0;
                continue;
            }
            if (TexFile.isProgramFile(files[i])) {
                TexDoc doc = TexFile.read(files[i]);
                TextureAnimation preview = TexFile.bakePreview(doc);
                int[][] firstFrame = preview.frame(0).toMatrix();
                if (!isValidTexture(firstFrame)) continue;
                textures[i] = firstFrame;
                layers[i] = List.of();
                activeLayer[i] = -1;
                animations[i] = preview;
                animationsOnDisk[i] = null;
                procedural[i] = new ProceduralTexture(doc, preview);
                proceduralOnDisk[i] = doc;
                shownFrame[i] = 0;
                continue;
            }
            TextureAnimation file = TextureAnimation.read(files[i], MAX_TEXTURE_SIZE, maxHeight);
            int[][] loaded = file.frame(0).toMatrix();
            if (!isValidTexture(loaded)) continue;
            int[] size = sizeOf(loaded, maxHeight);
            textures[i] = normalizeTexture(loaded, size[0], size[1]);
            layers[i] = List.of();
            activeLayer[i] = -1;
            animations[i] = file.animated() ? file : null;
            animationsOnDisk[i] = animations[i];
            shownFrame[i] = 0;
        }
        decalFlags = TextureFx.loadDecals();
        Arrays.fill(imageDirty, true);
        undoHistory.clear();
        redoHistory.clear();
        dirty = false;
        showMode(mode);
    }
    public static int[][] readTexture(Path file, int maxWidth, int maxHeight) throws IOException {
        RuntimeTexture texture = readRuntimeTexture(file, maxWidth, maxHeight);
        return texture.toMatrix();
    }
    public static RuntimeTexture readRuntimeTexture(Path file, int maxWidth, int maxHeight) throws IOException {
        if (!Files.exists(file)) return RuntimeTexture.empty();

        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            int magic = in.readInt();
            if (magic != TEXTURE_FILE_MAGIC) throw new IOException("Invalid RCTX file (bad signature): " + file);

            int version = in.readUnsignedByte();
            if (version == TextureAnimation.VERSION) return TextureAnimation.readFirstFrame(file, maxWidth, maxHeight);
            if (version == TextureLayers.VERSION) return TextureLayers.readFlattened(file, maxWidth, maxHeight);
            if (version == TexFile.VERSION) return TexFile.bakeStill(file, 0);
            if (version != TEXTURE_FORMAT_VERSION) throw new IOException("Unsupported RCTX version " + version + ": " + file);
            return readStillBody(in, file, maxWidth, maxHeight);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
    }
    static RuntimeTexture readStillBody(DataInputStream in, Path file, int maxWidth, int maxHeight) throws IOException {
        try {
            int width = in.readUnsignedShort();
            int height = in.readUnsignedShort();
            int pixelFormat = in.readUnsignedByte();
            int flags = in.readUnsignedByte();
            int paletteSize = in.readUnsignedShort();
            int payloadLength = in.readInt();
            int rawLength = in.readInt();

            if (width <= 0 || height <= 0 || width > maxWidth || height > maxHeight) throw new IOException("Invalid RCTX dimensions: " + width + "x" + height + " in " + file);
            if (payloadLength < 0 || rawLength < 0 || rawLength > maxWidth * (long) maxHeight * 3L + 4096L) throw new IOException("Invalid RCTX payload size: " + file);
            if (pixelFormat != RCTX_PIXEL_RGB888 && pixelFormat != RCTX_PIXEL_PALETTE8) throw new IOException("Unsupported RCTX pixel format " + pixelFormat + ": " + file);
            if (pixelFormat == RCTX_PIXEL_PALETTE8 && (paletteSize < 1 || paletteSize > 256)) throw new IOException("Invalid RCTX palette size: " + paletteSize + ": " + file);
            if (pixelFormat == RCTX_PIXEL_RGB888 && paletteSize != 0) throw new IOException("Unexpected RCTX palette data: " + file);

            int expectedRawLength = pixelFormat == RCTX_PIXEL_PALETTE8 ? width * height : width * height * 3;
            if (rawLength != expectedRawLength) throw new IOException("Invalid RCTX raw size: " + file);

            int[] palette = null;
            if (pixelFormat == RCTX_PIXEL_PALETTE8) {
                palette = new int[paletteSize];
                for (int i = 0; i < paletteSize; i++) palette[i] = (in.readUnsignedByte() << 16) | (in.readUnsignedByte() << 8) | in.readUnsignedByte();
            }

            byte[] payload = in.readNBytes(payloadLength);
            if (payload.length != payloadLength) throw new IOException("RCTX file is truncated: " + file);

            byte[] raw = (flags & RCTX_FLAG_DEFLATE) != 0 ? inflate(payload, rawLength) : payload;
            if (raw.length != rawLength) throw new IOException("Invalid RCTX decompressed size: " + file);

            int[] pixels = new int[width * height];
            if (pixelFormat == RCTX_PIXEL_PALETTE8) {
                for (int i = 0; i < pixels.length; i++) {
                    int index = raw[i] & 0xFF;
                    if (index >= palette.length) throw new IOException("Invalid RCTX palette index: " + file);
                    pixels[i] = palette[index];
                }
            }
            else for (int i = 0, p = 0; i < pixels.length; i++) pixels[i] = ((raw[p++] & 0xFF) << 16) | ((raw[p++] & 0xFF) << 8) | (raw[p++] & 0xFF);
            return new RuntimeTexture(width, height, pixels);
        }
        catch (EOFException exception) { throw new IOException("RCTX file is truncated or corrupted: " + file, exception); }
    }
    private static void writeTexture(Path file, int[][] texture) throws IOException {
        byte[] bytes = encodeStill(texture, file);
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING))) { out.write(bytes); }
    }
    static byte[] encodeStill(int[][] texture, Path label) throws IOException {
        int width = isValidTexture(texture) ? texture[0].length : 0,  height = isValidTexture(texture) ? texture.length : 0;
        if (width <= 0 || height <= 0) throw new IOException("Cannot save an empty texture: " + label);

        int[] palette = new int[256];
        int[] slotColor = new int[1024], slotIndex = new int[1024];
        Arrays.fill(slotIndex, -1);
        int paletteSize = 0;
        boolean palettePossible = true;
        int[] flat = new int[width * height];
        for (int y = 0, i = 0; y < height; y++) for (int x = 0; x < width; x++, i++) {
            int color = texture[y][x] == EMPTY_COLOR ? SAVED_EMPTY_COLOR : texture[y][x] & 0xFFFFFF;
            flat[i] = color;
            if (!palettePossible) continue;
            int slot = (color * 0x9E3779B1) >>> 22;
            while (slotIndex[slot] >= 0 && slotColor[slot] != color) slot = (slot + 1) & 1023;
            if (slotIndex[slot] < 0) {
                if (paletteSize == 256) { palettePossible = false; continue; }
                slotColor[slot] = color; slotIndex[slot] = paletteSize; palette[paletteSize++] = color;
            }
        }

        int pixelFormat = palettePossible ? RCTX_PIXEL_PALETTE8 : RCTX_PIXEL_RGB888;
        byte[] raw;
        if (pixelFormat == RCTX_PIXEL_PALETTE8) {
            raw = new byte[flat.length];
            for (int i = 0; i < flat.length; i++) {
                int color = flat[i], slot = (color * 0x9E3779B1) >>> 22;
                while (slotColor[slot] != color || slotIndex[slot] < 0) slot = (slot + 1) & 1023;
                raw[i] = (byte) slotIndex[slot];
            }
        } else {
            raw = new byte[flat.length * 3];
            for (int i = 0, p = 0; i < flat.length; i++) {
                int color = flat[i];
                raw[p++] = (byte)(color >> 16);
                raw[p++] = (byte)(color >> 8);
                raw[p++] = (byte)color;
            }
        }

        byte[] compressed = deflate(raw);
        boolean useCompression = compressed.length < raw.length;
        byte[] payload = useCompression ? compressed : raw;
        int flags = useCompression ? RCTX_FLAG_DEFLATE : 0;

        ByteArrayOutputStream bytes = new ByteArrayOutputStream(payload.length + 1024);
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            out.writeInt(TEXTURE_FILE_MAGIC);
            out.writeByte(TEXTURE_FORMAT_VERSION);
            out.writeShort(width);
            out.writeShort(height);
            out.writeByte(pixelFormat);
            out.writeByte(flags);
            out.writeShort(pixelFormat == RCTX_PIXEL_PALETTE8 ? paletteSize : 0);
            out.writeInt(payload.length);
            out.writeInt(raw.length);
            if (pixelFormat == RCTX_PIXEL_PALETTE8) for (int i = 0; i < paletteSize; i++) {
                int color = palette[i];
                out.writeByte(color >> 16); out.writeByte(color >> 8); out.writeByte(color);
            }
            out.write(payload);
        }
        return bytes.toByteArray();
    }
    private static byte[] inflate(byte[] compressed, int expectedLength) throws IOException {
        try (java.util.zip.InflaterInputStream inflater = new java.util.zip.InflaterInputStream(new ByteArrayInputStream(compressed));
             ByteArrayOutputStream out = new ByteArrayOutputStream(expectedLength)) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = inflater.read(buffer)) != -1) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }
    private static byte[] deflate(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(raw.length);
        try (java.util.zip.DeflaterOutputStream deflater = new java.util.zip.DeflaterOutputStream(out)) { deflater.write(raw); }
        return out.toByteArray();
    }
    //endregion

    //region Texture Data
    private void resetCurrent() {
        int answer = ask(this, currentStyle, "confirm_title", fmt("te.reset_confirm", L(MODE_KEYS[mode.ordinal()])), 1, "te.reset_yes", "cancel");
        if (answer != 0) return;
        int m = mode.ordinal();
        pushUndo(snapshotOf(m));
        int original = getOriginalColorForMode(mode);
        animations[m] = null;
        layers[m] = List.of();
        activeLayer[m] = -1;
        textures[m] = new int[][]{{original}};
        imageDirty[m] = true;
        dirty = true;
        colorPicker.setColor(original, true);
        canvas.setGrid(1, 1);
        refreshAll();
    }
    private static int[][] createEmptyTexture(int width, int height) {
        int[][] texture = new int[height][width];
        for (int[] row : texture) Arrays.fill(row, EMPTY_COLOR);
        return texture;
    }
    private static int[][] copyTexture(int[][] texture) {
        if (texture == null) return null;
        int[][] copy = new int[texture.length][];
        for (int y = 0; y < texture.length; y++) copy[y] = texture[y] == null ? null : texture[y].clone();
        return copy;
    }
    private static int[][] normalizeTexture(int[][] source, int width, int height) {
        int[][] result = createEmptyTexture(width, height);
        if (!isValidTexture(source)) return result;
        int copyHeight = Math.min(height, source.length);
        for (int y = 0; y < copyHeight; y++) {
            int copyWidth = Math.min(width, source[y].length);
            for (int x = 0; x < copyWidth; x++) result[y][x] = source[y][x] & 0xFFFFFF;
        }
        return result;
    }
    private static boolean isValidTexture(int[][] texture) {
        if (texture == null || texture.length == 0 || texture.length > ABSOLUTE_MAX_TEXTURE_DIMENSION) return false;
        if (texture[0] == null || texture[0].length == 0 || texture[0].length > ABSOLUTE_MAX_TEXTURE_DIMENSION) return false;
        int width = texture[0].length;
        for (int[] row : texture) if (row == null || row.length != width) return false;
        return true;
    }
    private static int flatColor(int[][] texture) {
        int first = texture[0][0];
        if (first == EMPTY_COLOR) return EMPTY_COLOR;
        for (int[] row : texture) for (int c : row) if (c != first) return EMPTY_COLOR;
        return first;
    }
    private int getOriginalColorForMode(TextureMode textureMode) {
        return switch (textureMode) { case WALLS -> ORIGINAL_WALL_COLOR; case FLOOR -> ORIGINAL_FLOOR_COLOR; case CEILING -> ORIGINAL_CEILING_COLOR; case FINISH -> ORIGINAL_FINISH_COLOR; };
    }
    private static int maxHeightForMode(TextureMode textureMode) { return textureMode == TextureMode.FINISH ? MAX_FINISH_HEIGHT : MAX_TEXTURE_SIZE; }
    //endregion

    //region Texture Size
    private void setTextureSize(int newWidth, int newHeight) {
        int m = mode.ordinal();
        if (animations[m] != null) { hintBar.flash(Tone.WARN, L(readOnlyKey(m))); refreshAll(); return; }
        newWidth = Math.clamp(newWidth, MIN_TEXTURE_SIZE, MAX_TEXTURE_SIZE);
        newHeight = Math.clamp(newHeight, MIN_TEXTURE_SIZE, maxHeightForMode(mode));
        int[][] old = textures[m];
        if (newWidth == old[0].length && newHeight == old.length) { refreshAll(); return; }
        pushUndo(snapshotOf(m));
        textures[m] = resizePreservingData(old, newWidth, newHeight);
        imageDirty[m] = true;
        dirty = true;
        canvas.setGrid(newWidth, newHeight);
        refreshAll();
    }
    private void applyFields() {
        if (updatingControls) return;
        int[][] t = textures[mode.ordinal()];
        try { setTextureSize(Integer.parseInt(widthField.getText().trim()), Integer.parseInt(heightField.getText().trim())); }
        catch (NumberFormatException ignored) { refreshAll(); }
        if (t != textures[mode.ordinal()]) hintBar.flash(Tone.OK, fmt("te.size_changed", textures[mode.ordinal()][0].length, textures[mode.ordinal()].length));
    }
    private int[] sizeOf(int[][] texture, int maxHeight) {
        if (isValidTexture(texture)) return new int[]{Math.clamp(texture[0].length, MIN_TEXTURE_SIZE, TextureEditorView.MAX_TEXTURE_SIZE), Math.clamp(texture.length, MIN_TEXTURE_SIZE, maxHeight)};
        return new int[]{8, 8};
    }
    private int[][] resizePreservingData(int[][] source, int newWidth, int newHeight) {
        int[][] result = createEmptyTexture(newWidth, newHeight);
        if (source == null) return result;
        int flat = flatColor(source);
        if (flat != EMPTY_COLOR) for (int[] row : result) Arrays.fill(row, flat);
        int copyHeight = Math.min(source.length, newHeight);
        for (int y = 0; y < copyHeight; y++) {
            if (source[y] == null) continue;
            System.arraycopy(source[y], 0, result[y], 0, Math.min(source[y].length, newWidth));
        }
        return result;
    }
    //endregion

    //region Image Import
    private void importImage() {
        File chosen = ImagePicker.choose(this, currentStyle);
        if (chosen == null) return;
        try {
            if (GifFrames.isGif(chosen)) {
                GifFrames.Info info = GifFrames.probe(chosen);
                if (info.frames() > 1) { importGif(chosen, info); return; }
            }
            BufferedImage source = ImageLoader.read(chosen);
            BufferedImage fitted = fitImageToBounds(source, maxHeightForMode(mode));
            int m = mode.ordinal();
            pushUndo(snapshotOf(m));
            animations[m] = null;
            textures[m] = imageToTexture(fitted);
            imageDirty[m] = true;
            dirty = true;
            canvas.setGrid(fitted.getWidth(), fitted.getHeight());
            refreshAll();
            hintBar.flash(Tone.OK, fmt("te.imported", fitted.getWidth(), fitted.getHeight()));
        }
        catch (IOException exception) { inform(this, currentStyle, "te.import_error", L("te.could_not_import") + ":\n" + exception.getMessage()); }
    }
    private void importGif(File file, GifFrames.Info info) throws IOException {
        int m = mode.ordinal();
        int[] size = GifFrames.fit(info.width(), info.height(), MAX_TEXTURE_SIZE, maxHeightForMode(mode));
        int step = GifImportDialog.show(this, currentStyle, info, size[0], size[1]);
        if (step == 0) return;
        TextureAnimation animation;
        setCursor(Cursor.getPredefinedCursor(Cursor.WAIT_CURSOR));
        try { animation = GifFrames.decode(file, step, size[0], size[1]); }
        catch (OutOfMemoryError exception) { throw new IOException(L("gif.no_memory")); }
        finally { setCursor(Cursor.getDefaultCursor()); }
        applyImportedAnimation(animation);
    }
    private void applyImportedAnimation(TextureAnimation animation) {
        int m = mode.ordinal();
        pushUndo(snapshotOf(m));
        animations[m] = animation;
        layers[m] = List.of();
        activeLayer[m] = -1;
        shownFrame[m] = 0;
        textures[m] = animation.frame(0).toMatrix();
        imageDirty[m] = true;
        dirty = true;
        canvas.setGrid(animation.width(), animation.height());
        refreshAll();
        hintBar.flash(Tone.OK, fmt("te.imported_gif", animation.frameCount(), animation.width(), animation.height()));
    }
    private BufferedImage fitImageToBounds(BufferedImage source, int maxHeight) {
        int width = source.getWidth(), height = source.getHeight();
        if (width <= TextureEditorView.MAX_TEXTURE_SIZE && height <= maxHeight) return source;
        double scale = Math.min((double) TextureEditorView.MAX_TEXTURE_SIZE / width, (double) maxHeight / height);
        int newWidth = Math.max(1, (int) Math.floor(width * scale)), newHeight = Math.max(1, (int) Math.floor(height * scale));
        BufferedImage scaled = new BufferedImage(newWidth, newHeight, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = scaled.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g2d.drawImage(source, 0, 0, newWidth, newHeight, null);
        g2d.dispose();
        return scaled;
    }
    private int[][] imageToTexture(BufferedImage image) {
        int width = image.getWidth(), height = image.getHeight();
        int[][] texture = new int[height][width];
        for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) texture[y][x] = image.getRGB(x, y) & 0xFFFFFF;
        return texture;
    }
    private static void drawFitted(Graphics2D g2d, BufferedImage img, int boxW, int boxH) {
        double scale = Math.min((double) boxW / img.getWidth(), (double) boxH / img.getHeight());
        int w = Math.max(1, (int) Math.round(img.getWidth() * scale)), h = Math.max(1, (int) Math.round(img.getHeight() * scale));
        int dx = 7 + (boxW - w) / 2, dy = 7 + (boxH - h) / 2;
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale >= 1 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.drawImage(img, dx, dy, w, h, null);
    }
    private BufferedImage image(int m) {
        int[][] t = textures[m];
        int w = t[0].length, h = t.length;
        BufferedImage img = images[m];
        if (img == null || img.getWidth() != w || img.getHeight() != h) { img = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB); images[m] = img; imageDirty[m] = true; }
        if (imageDirty[m]) {
            long now = System.nanoTime();
            if ((long) w * h > HEAVY_PIXELS && (strokeTool != null || gesture != null) && now - lastComposeNanos[m] < RECOMPOSE_NANOS) { scheduleRecompose(); return img; }
            int[] data = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
            if (animations[m] != null) {
                int[] frame = animations[m].frame(shownFrame[m]).pixels();
                for (int i = 0; i < data.length; i++) data[i] = frame[i] & 0xFFFFFF;
            }
            else if (!layers[m].isEmpty()) TextureLayers.compose(img, t, layers[m]);
            else for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) data[y * w + x] = t[y][x] == EMPTY_COLOR ? SAVED_EMPTY_COLOR : t[y][x] & 0xFFFFFF;
            imageDirty[m] = false;
            lastComposeNanos[m] = now;
        }
        return img;
    }
    private void scheduleRecompose() {
        if (recomposeTimer == null) {
            recomposeTimer = new javax.swing.Timer((int) (RECOMPOSE_NANOS / 1_000_000L), _ -> { canvas.repaint(); preview.repaint(); for (ModeTab tab : tabs) tab.repaint(); });
            recomposeTimer.setRepeats(false);
        }
        if (!recomposeTimer.isRunning()) recomposeTimer.start();
    }
    //endregion

    //region Layout
    private JComponent buildHeader() {
        JPanel header = new JPanel(new BorderLayout(10, 0));
        header.setOpaque(false);

        ToolButton back = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.BACK, "back").tip("back", "Esc").size(104, 36);
        back.onClick(this::exitToMainMenu);
        Text title = new Text("texture_editor", 18f, true, TEXT, 0);
        title.setPreferredSize(new Dimension(190, 36));
        dirtyText.setPreferredSize(new Dimension(150, 36));
        JPanel left = row(10, back, title, dirtyText);
        left.setPreferredSize(new Dimension(480, 36));

        ToolButton importButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.IMPORT, "te.import_short").tip("te.import_hint", null).size(140, 36);
        importButton.onClick(this::importImage);
        ToolButton exportButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.SAVE, "te.export_short").tip("te.export_hint", "Ctrl+E").size(140, 36);
        exportButton.onClick(this::exportPng);
        ToolButton saveButton = new ToolButton(currentStyle, ToolButton.Layout.ROW, Glyph.SAVE, "save").tip("te.save_hint", "Ctrl+S").accent(new Color(46, 150, 96)).size(120, 36);
        saveButton.onClick(this::saveWithDialog);
        ToolButton helpButton = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.HELP, null).tip("help", "F1").size(36, 36);
        helpButton.onClick(this::showHelp);
        undoButton.size(36, 36).onClick(this::undo);
        redoButton.size(36, 36).onClick(this::redo);

        JPanel right = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        right.setOpaque(false);
        right.add(undoButton);
        right.add(redoButton);
        right.add(importButton);
        right.add(exportButton);
        right.add(helpButton);
        right.add(saveButton);

        header.add(left, BorderLayout.WEST);
        header.add(right, BorderLayout.CENTER);
        return header;
    }
    private JComponent buildBody() {
        JPanel body = new JPanel(new BorderLayout(10, 0));
        body.setOpaque(false);

        JPanel tabRow = new JPanel(new GridLayout(1, 4, 6, 0));
        tabRow.setOpaque(false);
        tabRow.setPreferredSize(new Dimension(100, 54));
        for (TextureMode textureMode : TextureMode.values()) {
            tabs[textureMode.ordinal()] = new ModeTab(textureMode);
            tabRow.add(tabs[textureMode.ordinal()]);
        }
        JPanel center = new JPanel(new BorderLayout(0, 8));
        center.setOpaque(false);
        center.add(tabRow, BorderLayout.NORTH);
        center.add(canvas, BorderLayout.CENTER);
        canvas.setMinimumSize(new Dimension(120, 120));

        body.add(sidebar(buildLeft(), LEFT_WIDTH), BorderLayout.WEST);
        body.add(center, BorderLayout.CENTER);
        body.add(sidebar(buildRight(), RIGHT_WIDTH), BorderLayout.EAST);
        return body;
    }
    private JComponent sidebar(Column column, int width) {
        ScrollBody holder = new ScrollBody();
        holder.add(column, BorderLayout.NORTH);
        StyledScrollPane scroll = new StyledScrollPane(holder, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED, JScrollPane.HORIZONTAL_SCROLLBAR_NEVER, currentStyle);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        scroll.setPreferredSize(new Dimension(width, 100));
        return scroll;
    }
    private Column buildLeft() {
        Column column = new Column();
        column.setBorder(new EmptyBorder(0, 0, 0, 6));

        Card tools = new Card("tool");
        JPanel grid = new JPanel(new GridLayout(2, 2, 4, 4));
        grid.setOpaque(false);
        grid.setPreferredSize(new Dimension(100, 88));
        Glyph[] glyphs = {Glyph.BRUSH, Glyph.ERASER, Glyph.FILL, Glyph.PICKER};
        String[] keys = {"brush", "eraser", "te.fill", "te.pick"}, shortcuts = {"V", "N", "B", "I"};
        String[] tips = {"te.hint_brush", "te.hint_eraser", "te.hint_fill", "te.hint_pick"};
        Tool[] tools4 = Tool.values();
        for (int i = 0; i < 4; i++) {
            final Tool tool = tools4[i];
            toolButtons[i] = new ToolButton(currentStyle, ToolButton.Layout.TILE, glyphs[i], keys[i]).badge(shortcuts[i]).tip(tips[i], shortcuts[i]);
            toolButtons[i].onClick(() -> selectTool(tool));
            grid.add(toolButtons[i]);
        }
        tools.put(grid, 0);
        sizeSlider.setPreferredSize(new Dimension(100, 22));
        sizeSlider.setOpaque(false);
        sizeSlider.addChangeListener(_ -> {
            if (updatingControls) return;
            if (currentTool == Tool.ERASER) eraserSize = sizeSlider.getValue(); else brushSize = sizeSlider.getValue();
            sizeValue.setRaw(String.valueOf(sizeSlider.getValue()));
            canvas.repaint();
        });
        sizeValue.setPreferredSize(new Dimension(24, 22));
        JPanel sizeRow = new JPanel(new BorderLayout(6, 0));
        sizeRow.setOpaque(false);
        sizeRow.add(new Text("size", 12f, true, MUTED, 0), BorderLayout.WEST);
        sizeRow.add(sizeSlider, BorderLayout.CENTER);
        sizeRow.add(sizeValue, BorderLayout.EAST);
        sizeRow.setPreferredSize(new Dimension(100, 24));
        tools.put(sizeRow, 8);
        column.put(tools, 0);

        Card layerTools = new Card("te.layer_tools");
        JPanel layerGrid = new JPanel(new GridLayout(2, 2, 4, 4));
        layerGrid.setOpaque(false);
        layerGrid.setPreferredSize(new Dimension(100, 88));
        Glyph[] layerGlyphs = {Glyph.MOVE_TOOL, Glyph.ROTATE_TOOL, Glyph.SCALE_TOOL, Glyph.RECT_TOOL};
        String[] layerKeys = {"te.tool_move", "te.tool_rotate", "te.tool_scale", "te.tool_rect"}, layerShortcuts = {"M", "E", "R", "T"};
        String[] layerTips = {"te.hint_move", "te.hint_rotate", "te.hint_scale", "te.hint_rect"};
        for (int i = 0; i < 4; i++) {
            final Tool tool = Tool.values()[Tool.MOVE.ordinal() + i];
            toolButtons[tool.ordinal()] = new ToolButton(currentStyle, ToolButton.Layout.TILE, layerGlyphs[i], layerKeys[i]).badge(layerShortcuts[i]).tip(layerTips[i], layerShortcuts[i]);
            toolButtons[tool.ordinal()].onClick(() -> selectTool(tool));
            layerGrid.add(toolButtons[tool.ordinal()]);
        }
        ToolButton.group(toolButtons);
        layerTools.put(layerGrid, 0);
        column.put(layerTools, 8);

        Card size = new Card("te.size_title");
        JPanel presets = new JPanel(new GridLayout(1, 5, 3, 0));
        presets.setOpaque(false);
        presets.setPreferredSize(new Dimension(100, 28));
        for (int i = 0; i < PRESETS.length; i++) {
            final int value = PRESETS[i];
            presetButtons[i] = new ToolButton(currentStyle, ToolButton.Layout.TEXT, null, null).tip("te.preset_tip", null);
            presetButtons[i].setLabel(String.valueOf(value));
            presetButtons[i].onClick(() -> setTextureSize(value, value));
            presets.add(presetButtons[i]);
        }
        ToolButton reset = new ToolButton(currentStyle, ToolButton.Layout.ICON, Glyph.TRASH, null).tip("te.reset_this", null);
        reset.onClick(this::resetCurrent);
        presets.add(reset);
        size.put(presets, 0);

        widthField.setHorizontalAlignment(JTextField.CENTER);
        heightField.setHorizontalAlignment(JTextField.CENTER);
        for (StyledTextField styledTextField : new StyledTextField[]{widthField, heightField}) styledTextField.limitInput(4, c -> c >= '0' && c <= '9');
        widthField.addActionListener(_ -> applyFields());
        heightField.addActionListener(_ -> applyFields());
        FocusAdapter blur = new FocusAdapter() { @Override public void focusLost(FocusEvent focusEvent) { applyFields(); } };
        widthField.addFocusListener(blur);
        heightField.addFocusListener(blur);
        JPanel dims = new JPanel(new GridLayout(1, 2, 6, 0));
        dims.setOpaque(false);
        dims.setPreferredSize(new Dimension(100, 28));
        dims.add(labeled("te.w_short", widthField));
        dims.add(labeled("te.h_short", heightField));
        size.put(dims, 6);
        size.put(maxText, 4);
        column.put(size, 8);

        Card effects = new Card("te.effects");
        decalButton.onClick(() -> {
            decalFlags[mode.ordinal()] = decalButton.isSelected();
            dirty = true;
            hintBar.flash(Tone.OK, L(decalFlags[mode.ordinal()] ? "te.decals_on" : "te.decals_off"));
            refreshAll();
        });
        advancedButton.onClick(this::openAdvanced);
        effects.put(decalButton, 0);
        effects.put(advancedButton, 6);
        column.put(effects, 8);

        Card previewCard = new Card("te.preview");
        previewCard.put(preview, 0);
        column.put(previewCard, 8);
        return column;
    }
    private JComponent labeled(String key, JComponent field) {
        JPanel panel = new JPanel(new BorderLayout(4, 0));
        panel.setOpaque(false);
        Text label = new Text(key, 12f, true, MUTED, 0);
        label.setPreferredSize(new Dimension(18, 26));
        panel.add(label, BorderLayout.WEST);
        panel.add(field, BorderLayout.CENTER);
        return panel;
    }
    private Column buildRight() {
        Column column = new Column();
        column.setBorder(new EmptyBorder(0, 6, 0, 0));
        Card color = new Card("te.color");
        color.put(colorPicker, 0);
        column.put(color, 0);
        colorPicker.addColorListener(_ -> canvas.repaint());

        column.put(layerPanel.layersCard(), 8);
        column.put(layerPanel.inspectorCard(), 8);

        Card slots = new Card("te.slots");
        slots.put(slotStrip, 0);
        column.put(slots, 8);
        return column;
    }
    private JComponent buildStatusBar() {
        JPanel bar = new JPanel(new BorderLayout(10, 0));
        bar.setOpaque(false);
        hoverText.setPreferredSize(new Dimension(170, 28));
        JPanel east = new JPanel(new BorderLayout(6, 0));
        east.setOpaque(false);
        east.add(hoverText, BorderLayout.WEST);
        east.add(zoomBar(currentStyle, canvas), BorderLayout.CENTER);
        JPanel tail = new JPanel(new BorderLayout(14, 0));
        tail.setOpaque(false);
        tail.add(weightBar, BorderLayout.WEST);
        tail.add(east, BorderLayout.CENTER);
        bar.add(hintBar, BorderLayout.CENTER);
        bar.add(tail, BorderLayout.EAST);
        canvas.addViewListener(this::updateHover);
        return bar;
    }
    private Style loadTheme() { return SaveData.loadSettings().theme; }
    //endregion

    //region Modes and Tools
    private void selectTool(Tool tool) {
        currentTool = tool;
        int active = mode.ordinal();
        if (isLayerTool(tool) && activeLayer[active] < 0 && !layers[active].isEmpty()) activeLayer[active] = layers[active].size() - 1;
        gesture = null;
        toolButtons[tool.ordinal()].choose();
        updatingControls = true;
        sizeSlider.setEnabled(tool == Tool.BRUSH || tool == Tool.ERASER);
        sizeSlider.setValue(tool == Tool.ERASER ? eraserSize : brushSize);
        sizeValue.setRaw(String.valueOf(sizeSlider.getValue()));
        updatingControls = false;
        sizeValue.setEnabled(sizeSlider.isEnabled());
        updateHint();
        canvas.repaint();
    }
    private void setMode(TextureMode newMode) { if (newMode != mode) showMode(newMode); }
    private void showMode(TextureMode newMode) {
        mode = newMode;
        int[][] t = textures[mode.ordinal()];
        canvas.setGrid(t[0].length, t.length);
        refreshAll();
    }
    private void updateHint() {
        int[][] t = textures[mode.ordinal()];
        if (proc(mode.ordinal()) != null) hintBar.setHint(L("te.hint_procedural"));
        else if (animations[mode.ordinal()] != null) hintBar.setHint(fmt("te.hint_animated", animations[mode.ordinal()].frameCount()));
        else if (t.length * t[0].length == 1) hintBar.setHint(L("te.hint_flat"));
        else hintBar.setHint(L(switch (currentTool) { case BRUSH -> "te.hint_brush"; case ERASER -> "te.hint_eraser"; case FILL -> "te.hint_fill"; case PICK -> "te.hint_pick"; case MOVE -> "te.hint_move"; case ROTATE -> "te.hint_rotate"; case SCALE -> "te.hint_scale"; case RECT -> "te.hint_rect"; }));
    }
    public enum TextureMode {WALLS, FLOOR, CEILING, FINISH}
    private enum Tool {BRUSH, ERASER, FILL, PICK, MOVE, ROTATE, SCALE, RECT}
    private static boolean isLayerTool(Tool tool) { return tool.ordinal() >= Tool.MOVE.ordinal(); }
    private static LayerGizmo.Kind gizmoKind(Tool tool) { return LayerGizmo.Kind.values()[tool.ordinal() - Tool.MOVE.ordinal()]; }
    //endregion

    //region Refresh
    private void refreshAll() {
        if (slotsShownFor != mode) { slotsShownFor = mode; refreshSlots(); }
        int[][] t = textures[mode.ordinal()];
        updatingControls = true;
        widthField.setText(String.valueOf(t[0].length));
        heightField.setText(String.valueOf(t.length));
        updatingControls = false;
        maxText.setRaw(fmt("te.max_size", MAX_TEXTURE_SIZE, maxHeightForMode(mode)));
        for (int i = 0; i < tabs.length; i++) tabs[i].setSelected(i == mode.ordinal());
        for (int i = 0; i < presetButtons.length; i++) presetButtons[i].setSelected(t[0].length == PRESETS[i] && t.length == PRESETS[i]);
        decalButton.setSelected(decalFlags[mode.ordinal()]);
        undoButton.setEnabled(!undoHistory.isEmpty());
        redoButton.setEnabled(!redoHistory.isEmpty());
        dirtyText.setRaw(dirty ? "● " + L("common.unsaved") : "");
        updateHint();
        updateHover();
        for (ModeTab tab : tabs) tab.repaint();
        weightBar.refresh();
        layerPanel.refresh();
        preview.repaint();
        canvas.repaint();
    }
    private void tickAnimation() {
        if (!isShowing()) return;
        long elapsed = (System.nanoTime() - animationStartNanos) / 1_000_000L;
        for (int m = 0; m < animations.length; m++) {
            if (animations[m] == null) continue;
            int index = animations[m].indexAt(elapsed);
            if (index == shownFrame[m]) continue;
            shownFrame[m] = index;
            imageDirty[m] = true;
            tabs[m].repaint();
            if (m == mode.ordinal()) { canvas.repaint(); preview.repaint(); }
        }
    }
    private void updateHover() {
        int x = canvas.getHoverX(), y = canvas.getHoverY();
        int[][] t = textures[mode.ordinal()];
        if (x < 0 || y < 0 || x >= t[0].length || y >= t.length) { hoverText.setRaw(""); return; }
        hoverText.setRaw(String.format("x %d  y %d   #%06X", x, y, colorAt(mode.ordinal(), x, y)));
    }
    private void refreshAfterEdit() {
        undoButton.setEnabled(!undoHistory.isEmpty());
        redoButton.setEnabled(!redoHistory.isEmpty());
        dirtyText.setRaw("● " + L("common.unsaved"));
        updateHint();
        updateHover();
        for (ModeTab tab : tabs) tab.repaint();
        layerPanel.refresh();
        weightBar.refresh();
        preview.repaint();
        canvas.repaint();
    }
    private void markChanged() {
        imageDirty[mode.ordinal()] = true;
        dirty = true;
        refreshAfterEdit();
    }
    //endregion

    //region Layers
    private boolean nudgeLayer(int dx, int dy, int step) {
        int m = mode.ordinal();
        int a = activeLayer[m];
        if (!isLayerTool(currentTool) || animations[m] != null || a < 0 || a >= layers[m].size()) return false;
        long now = System.nanoTime();
        if (now - lastNudgeNanos > 600_000_000L) pushUndo(snapshotOf(m));
        lastNudgeNanos = now;
        replaceLayer(m, a, LayerGizmo.nudge(layers[m].get(a), dx * step, dy * step));
        markChanged();
        return true;
    }
    private void bakeActiveLayer(int m) {
        int a = activeLayer[m];
        if (a < 0 || a >= layers[m].size()) return;
        SpriteLayer layer = layers[m].get(a);
        SpriteLayer baked = layer.baked(textures[m][0].length, textures[m].length);
        if (baked == layer) return;
        pushUndo(snapshotOf(m));
        replaceLayer(m, a, baked);
        markChanged();
        if (!layer.isPlain()) hintBar.flash(Tone.INFO, L("te.layer_baked"));
    }
    private String nextLayerName(int m) {
        for (int n = layers[m].size() + 1; ; n++) {
            String name = fmt("te.layer_default_name", n);
            boolean taken = false;
            for (SpriteLayer layer : layers[m]) taken |= layer.name().equals(name);
            if (!taken) return name;
        }
    }
    private void addLayer(SpriteLayer layer) {
        int m = mode.ordinal();
        pushUndo(snapshotOf(m));
        List<SpriteLayer> copy = new ArrayList<>(layers[m]);
        int above = activeLayer[m] < 0 ? copy.size() : activeLayer[m] + 1;
        copy.add(above, layer);
        layers[m] = List.copyOf(copy);
        activeLayer[m] = above;
        if (!isLayerTool(currentTool)) selectTool(Tool.MOVE);
        markChanged();
    }
    private double[] centreFor(int layerWidth, int layerHeight) {
        int[][] t = textures[mode.ordinal()];
        return new double[]{Math.round(t[0].length / 2.0 - layerWidth / 2.0) + layerWidth / 2.0, Math.round(t.length / 2.0 - layerHeight / 2.0) + layerHeight / 2.0};
    }
    private final class LayerHost implements LayerPanel.Host {
        @Override public List<SpriteLayer> layers() { return layers[mode.ordinal()]; }
        @Override public int active() { return activeLayer[mode.ordinal()]; }
        @Override public boolean editable() { return animations[mode.ordinal()] == null; }
        @Override public void select(int index) { activeLayer[mode.ordinal()] = index; layerPanel.refresh(); canvas.repaint(); }
        @Override public void toggleVisible(int index) {
            int m = mode.ordinal();
            pushUndo(snapshotOf(m));
            replaceLayer(m, index, layers[m].get(index).withVisible(!layers[m].get(index).visible()));
            markChanged();
        }
        @Override public void addBlank() {
            int m = mode.ordinal();
            int w = textures[m][0].length, h = textures[m].length;
            addLayer(SpriteLayer.blank(nextLayerName(m), w, h, w / 2.0, h / 2.0));
        }
        @Override public void importLayer() {
            File chosen = ImagePicker.choose(TextureEditorView.this, currentStyle);
            if (chosen == null) return;
            try {
                BufferedImage source = ImageLoader.read(chosen);
                if (source.getWidth() > SpriteLayer.MAX_SIZE || source.getHeight() > SpriteLayer.MAX_SIZE) {
                    double scale = Math.min((double) SpriteLayer.MAX_SIZE / source.getWidth(), (double) SpriteLayer.MAX_SIZE / source.getHeight());
                    BufferedImage smaller = new BufferedImage(Math.max(1, (int) (source.getWidth() * scale)), Math.max(1, (int) (source.getHeight() * scale)), BufferedImage.TYPE_INT_ARGB);
                    Graphics2D g2d = smaller.createGraphics();
                    g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g2d.drawImage(source, 0, 0, smaller.getWidth(), smaller.getHeight(), null);
                    g2d.dispose();
                    source = smaller;
                }
                String name = chosen.getName();
                int dot = name.lastIndexOf('.');
                double[] centre = centreFor(source.getWidth(), source.getHeight());
                addLayer(SpriteLayer.fromImage(dot > 0 ? name.substring(0, dot) : name, source, centre[0], centre[1]));
                hintBar.flash(Tone.OK, fmt("te.layer_imported", source.getWidth(), source.getHeight()));
            }
            catch (IOException | RuntimeException exception) { inform(TextureEditorView.this, currentStyle, "te.import_error", L("te.could_not_import") + ":\n" + exception.getMessage()); }
            catch (OutOfMemoryError exception) { inform(TextureEditorView.this, currentStyle, "te.import_error", L("gif.no_memory")); }
        }
        @Override public void duplicate() {
            int m = mode.ordinal(), a = activeLayer[m];
            if (a < 0 || a >= layers[m].size()) return;
            SpriteLayer layer = layers[m].get(a);
            addLayer(layer.withPixels(layer.argb().clone()).withName(fmt("te.layer_copy_name", layer.name())).withPosition(layer.x() + 8, layer.y() + 8));
        }
        @Override public void delete() {
            int m = mode.ordinal(), a = activeLayer[m];
            if (a < 0 || a >= layers[m].size()) return;
            pushUndo(snapshotOf(m));
            List<SpriteLayer> copy = new ArrayList<>(layers[m]);
            copy.remove(a);
            layers[m] = List.copyOf(copy);
            activeLayer[m] = Math.min(a, copy.size() - 1);
            markChanged();
        }
        @Override public void move(int delta) {
            int m = mode.ordinal(), a = activeLayer[m], b = a + delta;
            if (a < 0 || b < 0 || a >= layers[m].size() || b >= layers[m].size()) return;
            pushUndo(snapshotOf(m));
            List<SpriteLayer> copy = new ArrayList<>(layers[m]);
            Collections.swap(copy, a, b);
            layers[m] = List.copyOf(copy);
            activeLayer[m] = b;
            markChanged();
        }
        @Override public void edit(java.util.function.UnaryOperator<SpriteLayer> change) {
            int m = mode.ordinal(), a = activeLayer[m];
            if (a < 0 || a >= layers[m].size()) return;
            SpriteLayer before = layers[m].get(a), after = change.apply(before);
            if (after.equals(before)) return;
            pushUndo(snapshotOf(m));
            replaceLayer(m, a, after);
            markChanged();
        }
    }
    //endregion

    //region Editing
    private void beginStroke() {
        int m = mode.ordinal();
        strokeSnapshot = snapshotOf(m);
        strokePushed = false;
        strokeLayer = activeLayer[m];
        if (strokeLayer < 0) textures[m] = copyTexture(textures[m]);
        else {
            SpriteLayer layer = layers[m].get(strokeLayer);
            replaceLayer(m, strokeLayer, layer.withPixels(layer.argb().clone()));
        }
    }
    private void replaceLayer(int m, int index, SpriteLayer layer) {
        List<SpriteLayer> copy = new ArrayList<>(layers[m]);
        copy.set(index, layer);
        layers[m] = List.copyOf(copy);
    }
    private void touch() {
        if (!strokePushed && strokeSnapshot != null) { pushUndo(strokeSnapshot); strokePushed = true; }
        markChanged();
    }
    private boolean stamp(int cx, int cy, int size, int color) {
        int[][] texture = textures[mode.ordinal()];
        int w = texture[0].length, h = texture.length;
        double radius = (size - 1) / 2.0, radiusSq = radius * radius + 0.0001;
        boolean changed = false;
        for (int y = Math.max(0, (int) Math.floor(cy - radius)); y <= Math.min(h - 1, (int) Math.ceil(cy + radius)); y++)
            for (int x = Math.max(0, (int) Math.floor(cx - radius)); x <= Math.min(w - 1, (int) Math.ceil(cx + radius)); x++) {
                double dx = x - cx, dy = y - cy;
                if (dx * dx + dy * dy <= radiusSq && texture[y][x] != color) { texture[y][x] = color; changed = true; }
            }
        return changed;
    }
    private boolean floodFill(int startX, int startY, int newColor) {
        int[][] texture = textures[mode.ordinal()];
        int w = texture[0].length, h = texture.length;
        int target = texture[startY][startX];
        if (target == newColor) return false;
        int[] stack = new int[1024];
        int size = 0;
        stack[size++] = startY * w + startX;
        while (size > 0) {
            int packed = stack[--size];
            int x = packed % w, y = packed / w;
            if (texture[y][x] != target) continue;
            texture[y][x] = newColor;
            if (size + 4 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
            if (x + 1 < w) stack[size++] = packed + 1;
            if (x > 0) stack[size++] = packed - 1;
            if (y + 1 < h) stack[size++] = packed + w;
            if (y > 0) stack[size++] = packed - w;
        }
        return true;
    }
    private boolean stampLayer(int cx, int cy, int size, int argb) {
        SpriteLayer layer = layers[mode.ordinal()].get(strokeLayer);
        int[] pixels = layer.argb();
        int w = layer.width(), h = layer.height();
        double radius = (size - 1) / 2.0, radiusSq = radius * radius + 0.0001;
        boolean changed = false;
        for (int y = Math.max(0, (int) Math.floor(cy - radius)); y <= Math.min(h - 1, (int) Math.ceil(cy + radius)); y++)
            for (int x = Math.max(0, (int) Math.floor(cx - radius)); x <= Math.min(w - 1, (int) Math.ceil(cx + radius)); x++) {
                double dx = x - cx, dy = y - cy;
                if (dx * dx + dy * dy <= radiusSq && pixels[y * w + x] != argb) { pixels[y * w + x] = argb; changed = true; }
            }
        return changed;
    }
    private boolean floodFillLayer(int startX, int startY, int argb) {
        SpriteLayer layer = layers[mode.ordinal()].get(strokeLayer);
        int[] pixels = layer.argb();
        int w = layer.width(), h = layer.height();
        if (startX < 0 || startY < 0 || startX >= w || startY >= h) return false;
        int target = pixels[startY * w + startX];
        if (target == argb) return false;
        int[] stack = new int[1024];
        int size = 0;
        stack[size++] = startY * w + startX;
        while (size > 0) {
            int packed = stack[--size];
            if (pixels[packed] != target) continue;
            pixels[packed] = argb;
            int x = packed % w, y = packed / w;
            if (size + 4 > stack.length) stack = Arrays.copyOf(stack, stack.length * 2);
            if (x + 1 < w) stack[size++] = packed + 1;
            if (x > 0) stack[size++] = packed - 1;
            if (y + 1 < h) stack[size++] = packed + w;
            if (y > 0) stack[size++] = packed - w;
        }
        return true;
    }
    private void pickColor(int x, int y) {
        int[][] t = textures[mode.ordinal()];
        if (x < 0 || y < 0 || x >= t[0].length || y >= t.length) return;
        colorPicker.setColor(colorAt(mode.ordinal(), x, y), true);
    }
    private int colorAt(int m, int x, int y) {
        if (animations[m] != null) {
            RuntimeTexture frame = animations[m].frame(shownFrame[m]);
            return frame.pixels()[y * frame.width() + x] & 0xFFFFFF;
        }
        if (!layers[m].isEmpty()) return image(m).getRGB(x, y) & 0xFFFFFF;
        int color = textures[m][y][x];
        return color == EMPTY_COLOR ? SAVED_EMPTY_COLOR : color;
    }
    //endregion

    //region History
    private Snapshot snapshotOf(int m) { return new Snapshot(m, textures[m], animations[m], layers[m], activeLayer[m]); }
    private void pushUndo(Snapshot snapshot) {
        undoHistory.push(snapshot);
        while (undoHistory.size() > MAX_HISTORY) undoHistory.removeLast();
        redoHistory.clear();
        trimHistory();
    }
    private void trimHistory() {
        while (!undoHistory.isEmpty()) {
            Set<Object> seen = Collections.newSetFromMap(new IdentityHashMap<>());
            long total = 0;
            for (Deque<Snapshot> history : List.of(undoHistory, redoHistory)) for (Snapshot entry : history) {
                if (seen.add(entry.data)) total += (long) entry.data.length * entry.data[0].length * 4L;
                if (entry.animation != null && seen.add(entry.animation)) total += entry.animation.weightBytes();
                for (SpriteLayer layer : entry.layers) if (seen.add(layer.argb())) total += layer.weightBytes();
            }
            if (total <= HISTORY_BUDGET) return;
            undoHistory.removeLast();
        }
    }
    private void undo() {
        if (undoHistory.isEmpty()) return;
        Snapshot snapshot = undoHistory.pop();
        redoHistory.push(snapshotOf(snapshot.mode));
        restore(snapshot);
    }
    private void redo() {
        if (redoHistory.isEmpty()) return;
        Snapshot snapshot = redoHistory.pop();
        undoHistory.push(snapshotOf(snapshot.mode));
        restore(snapshot);
    }
    private void restore(Snapshot snapshot) {
        textures[snapshot.mode] = snapshot.data;
        animations[snapshot.mode] = snapshot.animation;
        layers[snapshot.mode] = snapshot.layers;
        activeLayer[snapshot.mode] = Math.min(snapshot.active, snapshot.layers.size() - 1);
        shownFrame[snapshot.mode] = 0;
        imageDirty[snapshot.mode] = true;
        dirty = true;
        mode = TextureMode.values()[snapshot.mode];
        canvas.setGrid(textures[snapshot.mode][0].length, textures[snapshot.mode].length);
        refreshAll();
    }
    private record Snapshot(int mode, int[][] data, TextureAnimation animation, List<SpriteLayer> layers, int active) {

    }
    //endregion

    //region PNG Export
    private void exportPng() {
        int m = mode.ordinal();
        File chosen = ImagePicker.save(this, currentStyle, FILE_NAMES[m] + ".png");
        if (chosen == null) return;
        try {
            BufferedImage picture = image(m);
            if (animations[m] != null) {
                RuntimeTexture first = animations[m].frame(0);
                picture = new BufferedImage(first.width(), first.height(), BufferedImage.TYPE_INT_RGB);
                picture.setRGB(0, 0, first.width(), first.height(), first.pixels(), 0, first.width());
            }
            if (!ImageIO.write(picture, "png", chosen)) throw new IOException("No PNG writer available");
            hintBar.flash(Tone.OK, fmt(animations[m] != null ? "te.exported_first" : "te.exported", chosen.getName()));
        }
        catch (IOException exception) { inform(this, currentStyle, "te.export_error", L("te.could_not_export") + ":\n" + exception.getMessage()); }
    }
    //endregion

    //region Slots
    private static Path slotFile(int modeIndex, int slot) { return AppPaths.TEXTURE_SLOTS_DIR.resolve(FILE_NAMES[modeIndex] + "_" + (slot + 1) + ".rctx"); }
    private void refreshSlots() {
        int m = mode.ordinal();
        for (int slot = 0; slot < SlotStrip.COUNT; slot++) {
            slotStrip.setThumb(slot, readSlotThumbnail(m, slot));
            slotStrip.setAnimated(slot, TextureAnimation.isAnimatedFile(slotFile(m, slot)));
        }
    }
    private BufferedImage readSlotThumbnail(int m, int slot) {
        Path file = slotFile(m, slot);
        if (!Files.isRegularFile(file)) return null;
        try {
            int[][] saved = TexFile.isProgramFile(file) ? TexFile.bakeStill(file, 64).toMatrix() : readTexture(file, MAX_TEXTURE_SIZE, maxHeightForMode(TextureMode.values()[m]));
            if (!isValidTexture(saved)) return null;
            int step = Math.max(1, (Math.max(saved[0].length, saved.length) + 63) / 64);
            BufferedImage thumbnail = new BufferedImage(Math.max(1, saved[0].length / step), Math.max(1, saved.length / step), BufferedImage.TYPE_INT_RGB);
            for (int y = 0; y < thumbnail.getHeight(); y++) for (int x = 0; x < thumbnail.getWidth(); x++) thumbnail.setRGB(x, y, saved[y * step][x * step] & 0xFFFFFF);
            return thumbnail;
        }
        catch (IOException exception) { Log.debug(exception); return null; }
    }
    private void onSlotClicked(int slot) {
        int m = mode.ordinal();
        String name = L(MODE_KEYS[m]);
        if (!Files.isRegularFile(slotFile(m, slot))) {
            if (ask(this, currentStyle, "slot.title", fmt("slot.save_empty_texture", slot + 1, name), 0, "slot.save", "cancel") == 0) saveToSlot(m, slot);
            return;
        }
        switch (ask(this, currentStyle, "slot.title", fmt("slot.filled_texture", slot + 1, name), 0, "slot.load", "slot.overwrite", "slot.clear", "cancel")) {
            case 0 -> loadFromSlot(m, slot);
            case 1 -> saveToSlot(m, slot);
            case 2 -> clearSlot(m, slot);
            default -> { }
        }
    }
    private void saveToSlot(int m, int slot) {
        try {
            Files.createDirectories(AppPaths.TEXTURE_SLOTS_DIR);
            if (proc(m) != null) TexFile.write(slotFile(m, slot), proc(m).doc());
            else if (animations[m] != null) animations[m].write(slotFile(m, slot));
            else if (!layers[m].isEmpty()) TextureLayers.write(slotFile(m, slot), textures[m], layers[m]);
            else writeTexture(slotFile(m, slot), textures[m]);
            refreshSlots();
            hintBar.flash(Tone.OK, fmt("slot.saved", slot + 1));
        }
        catch (IOException exception) { inform(this, currentStyle, "slot.error_title", L("slot.could_not_save") + ":\n" + exception.getMessage()); }
    }
    private void loadFromSlot(int m, int slot) {
        try {
            int maxHeight = maxHeightForMode(TextureMode.values()[m]);
            Path slotPath = slotFile(m, slot);
            if (TexFile.isProgramFile(slotPath)) {
                TexDoc doc = TexFile.read(slotPath);
                TextureAnimation preview = TexFile.bakePreview(doc);
                int[][] first = preview.frame(0).toMatrix();
                if (!isValidTexture(first)) throw new IOException(L("slot.invalid"));
                pushUndo(snapshotOf(m));
                layers[m] = List.of();
                activeLayer[m] = -1;
                animations[m] = preview;
                procedural[m] = new ProceduralTexture(doc, preview);
                shownFrame[m] = 0;
                textures[m] = first;
                imageDirty[m] = true;
                dirty = true;
                canvas.setGrid(first[0].length, first.length);
                refreshAll();
                hintBar.flash(Tone.OK, fmt("slot.loaded", slot + 1));
                return;
            }
            TextureLayers.Layered layered = TextureLayers.isLayeredFile(slotPath) ? TextureLayers.read(slotPath, MAX_TEXTURE_SIZE, maxHeight) : null;
            TextureAnimation file = layered != null ? null : TextureAnimation.read(slotPath, MAX_TEXTURE_SIZE, maxHeight);
            int[][] saved = layered != null ? layered.base() : file.frame(0).toMatrix();
            if (!isValidTexture(saved)) throw new IOException(L("slot.invalid"));
            int[] size = sizeOf(saved, maxHeight);
            pushUndo(snapshotOf(m));
            layers[m] = layered != null ? List.copyOf(layered.layers()) : List.of();
            activeLayer[m] = -1;
            animations[m] = file != null && file.animated() ? file : null;
            shownFrame[m] = 0;
            textures[m] = normalizeTexture(saved, size[0], size[1]);
            imageDirty[m] = true;
            dirty = true;
            canvas.setGrid(size[0], size[1]);
            refreshAll();
            hintBar.flash(Tone.OK, fmt("slot.loaded", slot + 1));
        }
        catch (IOException exception) { inform(this, currentStyle, "slot.error_title", L("slot.could_not_load") + ":\n" + exception.getMessage()); }
    }
    private void clearSlot(int m, int slot) {
        try {
            Files.deleteIfExists(slotFile(m, slot));
            refreshSlots();
            hintBar.flash(Tone.OK, fmt("slot.cleared", slot + 1));
        }
        catch (IOException exception) { inform(this, currentStyle, "slot.error_title", L("slot.could_not_clear") + ":\n" + exception.getMessage()); }
    }
    //endregion

    //region Window Actions
    private boolean saveWithDialog() {
        try {
            saveTexturesToTmp();
            dirty = false;
            dirtyText.setRaw("");
            hintBar.flash(Tone.OK, L("saved_ok"));
            return true;
        } catch (IOException exception) {
            inform(this, currentStyle, "common.save_error", L("te.could_not_save") + ":\n" + exception.getMessage());
            return false;
        }
    }
    private void exitToMainMenu() {
        if (dirty) {
            int answer = ask(this, currentStyle, "common.unsaved_title", L("te.unsaved_msg"), 0, "common.save_and_leave", "common.leave_without_saving", "common.keep_editing");
            if (answer == 0) { if (!saveWithDialog()) return; }
            else if (answer != 1) return;
        }
        RCJMS.instance.changeView(RCJMS.instance.mainMenuView = new MainMenuView(), "main_menu");
    }
    private void openAdvanced() {
        if (dirty) {
            int answer = ask(this, currentStyle, "common.unsaved_title", L("te.unsaved_msg"), 0, "common.save_and_leave", "common.leave_without_saving", "common.keep_editing");
            if (answer == 0) { if (!saveWithDialog()) return; }
            else if (answer != 1) return;
        }
        TextureMode target = mode;
        try { RCJMS.instance.changeView(new TextureCreatorView(target), "texture_nodes"); }
        catch (IOException exception) { inform(this, currentStyle, "common.save_error", exception.getMessage()); }
    }
    private void showHelp() { inform(this, currentStyle, "help", L("te.help_text")); }
    //region Keyboard
    private void setupKeyBinds() {
        InputMap inputMap = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getActionMap();
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK), "undo", this::undo);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK), "redo", this::redo);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "redo2", this::redo);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "save", this::saveWithDialog);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_E, InputEvent.CTRL_DOWN_MASK), "exportPng", this::exportPng);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "exitEditor", this::exitToMainMenu);
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_F1, 0), "help", this::showHelp);
        bindHotkey(inputMap, actionMap, KeyEvent.VK_1, () -> setMode(TextureMode.WALLS));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_2, () -> setMode(TextureMode.FLOOR));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_3, () -> setMode(TextureMode.CEILING));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_4, () -> setMode(TextureMode.FINISH));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_V, () -> selectTool(Tool.BRUSH));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_N, () -> selectTool(Tool.ERASER));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_B, () -> selectTool(Tool.FILL));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_I, () -> selectTool(Tool.PICK));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_M, () -> selectTool(Tool.MOVE));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_E, () -> selectTool(Tool.ROTATE));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_R, () -> selectTool(Tool.SCALE));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_T, () -> selectTool(Tool.RECT));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_OPEN_BRACKET, () -> sizeSlider.setValue(sizeSlider.getValue() - 1));
        bindHotkey(inputMap, actionMap, KeyEvent.VK_CLOSE_BRACKET, () -> sizeSlider.setValue(sizeSlider.getValue() + 1));
    }
    private void bindKey(InputMap inputMap, ActionMap actionMap, KeyStroke key, String name, Runnable action) {
        inputMap.put(key, name);
        actionMap.put(name, new AbstractAction() { @Override public void actionPerformed(ActionEvent actionEvent) { action.run(); } });
    }
    private void bindHotkey(InputMap inputMap, ActionMap actionMap, int keyCode, Runnable action) {
        bindKey(inputMap, actionMap, KeyStroke.getKeyStroke(keyCode, 0), "hotkey" + keyCode, () -> {
            if (KeyboardFocusManager.getCurrentKeyboardFocusManager().getFocusOwner() instanceof javax.swing.text.JTextComponent) return;
            action.run();
        });
    }
    //endregion
    //endregion

    //region Components
    private final class WeightBar extends JComponent {
        WeightBar() { setToolTipText(L("te.weight_tip")); }

        private long weight(int m) { return proc(m) != null ? TexIO.toJson(proc(m).doc()).length() : animations[m] != null ? animations[m].weightBytes() : (long) textures[m].length * textures[m][0].length * 4L; }
        private String label(int m) {
            String frames = proc(m) != null ? " · " + L("te.nodes_short") : animations[m] != null ? " · " + animations[m].frameCount() + " " + L("te.frames_short") : "";
            String layerCount = layers[m].isEmpty() ? "" : " · " + layers[m].size() + " " + L("te.layers_short");
            return L(MODE_KEYS[m]) + " " + GifImportDialog.formatBytes(weight(m)) + frames + layerCount;
        }
        void refresh() { revalidate(); repaint(); }
        @Override public Dimension getPreferredSize() {
            FontMetrics metrics = getFontMetrics(font(12f, true));
            int width = 0;
            for (int m = 0; m < 4; m++) width += metrics.stringWidth(label(m)) + (m < 3 ? metrics.stringWidth("   ") : 0);
            return new Dimension(width + 4, 28);
        }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            FontMetrics metrics = g2d.getFontMetrics(font(12f, true));
            int x = 0, baseline = (getHeight() + metrics.getAscent() - metrics.getDescent()) / 2;
            for (int m = 0; m < 4; m++) {
                g2d.setFont(font(12f, m == mode.ordinal()));
                g2d.setColor(weight(m) > HEAVY_WEIGHT ? WARN : m == mode.ordinal() ? TEXT : MUTED);
                String text = label(m);
                g2d.drawString(text, x, baseline);
                x += g2d.getFontMetrics().stringWidth(text) + metrics.stringWidth("   ");
            }
            g2d.dispose();
        }
    }
    private final class ModeTab extends JComponent {
        private final TextureMode tabMode;
        private boolean selected, hover;

        ModeTab(TextureMode tabMode) {
            this.tabMode = tabMode;
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setToolTipText(L(MODE_KEYS[tabMode.ordinal()]) + "   [" + (tabMode.ordinal() + 1) + "]");
            addMouseListener(new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent mouseEvent) { hover = true; repaint(); }
                @Override public void mouseExited(MouseEvent mouseEvent) { hover = false; repaint(); }
                @Override public void mouseReleased(MouseEvent mouseEvent) { if (contains(mouseEvent.getPoint())) setMode(tabMode); }
            });
        }

        void setSelected(boolean value) { if (selected != value) { selected = value; repaint(); } }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            int w = getWidth(), h = getHeight();
            Theme theme = Theme.of(currentStyle);
            g2d.setColor(selected ? mix(theme.normal(), HILITE, 0.5f) : hover ? theme.hover() : theme.normal());
            g2d.fillRoundRect(0, 0, w - 1, h - 1, 12, 12);
            g2d.setColor(selected ? HILITE : theme.accent());
            g2d.setStroke(new BasicStroke(selected ? 2f : 1f));
            g2d.drawRoundRect(0, 0, w - 1, h - 1, 12, 12);
            int box = h - 14;
            Graphics2D clippedG2d = (Graphics2D) g2d.create();
            clippedG2d.setClip(new RoundRectangle2D.Double(7, 7, box, box, 6, 6));
            drawFitted(clippedG2d, image(tabMode.ordinal()), box, box);
            clippedG2d.dispose();
            g2d.setColor(new Color(0, 0, 0, 120));
            g2d.setStroke(new BasicStroke(1f));
            g2d.drawRoundRect(7, 7, box, box, 6, 6);
            int tx = 7 + box + 8, tw = w - tx - 6;
            int[][] t = textures[tabMode.ordinal()];
            g2d.setFont(font(13f, true));
            FontMetrics fontMetrics = g2d.getFontMetrics();
            g2d.setColor(Color.WHITE);
            g2d.drawString(ellipsize(L(MODE_KEYS[tabMode.ordinal()]), fontMetrics, tw), tx, h / 2 - 1);
            g2d.setFont(font(11f, false));
            g2d.setColor(selected ? new Color(225, 235, 255) : MUTED);
            TextureAnimation animation = animations[tabMode.ordinal()];
            g2d.drawString(t[0].length + " × " + t.length + (animation == null ? "" : " · " + animation.frameCount() + " " + L("te.frames_short")), tx, h / 2 + 14);
            g2d.dispose();
        }
    }
    private final class TilePreview extends JComponent {
        TilePreview() { setPreferredSize(new Dimension(100, 68)); }

        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            BufferedImage img = image(mode.ordinal());
            int box = Math.min(getWidth(), getHeight());
            double scale = Math.min(box / (3.0 * img.getWidth()), box / (3.0 * img.getHeight()));
            int tw = Math.max(1, (int) Math.round(img.getWidth() * scale)), th = Math.max(1, (int) Math.round(img.getHeight() * scale));
            int x0 = (getWidth() - tw * 3) / 2, y0 = (getHeight() - th * 3) / 2;
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale >= 1 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            for (int ty = 0; ty < 3; ty++) for (int tx = 0; tx < 3; tx++) g2d.drawImage(img, x0 + tx * tw, y0 + ty * th, tw, th, null);
            g2d.setColor(new Color(0, 0, 0, 140));
            g2d.drawRect(x0, y0, tw * 3, th * 3);
            g2d.dispose();
        }
    }
    private final class TextureCanvas extends GridCanvas {
        private String activePart;

        TextureCanvas() {
            addMouseMotionListener(new MouseMotionAdapter() { @Override public void mouseMoved(MouseEvent mouseEvent) { updateGizmoHover(mouseEvent); } });
            // with a layer tool the arrow keys move the selected layer (Shift: ten pixels); otherwise they pan as before
            InputMap inputs = getInputMap(WHEN_FOCUSED);
            ActionMap actions = getActionMap();
            int[][] arrows = {{KeyEvent.VK_UP, 0, -1}, {KeyEvent.VK_DOWN, 0, 1}, {KeyEvent.VK_LEFT, -1, 0}, {KeyEvent.VK_RIGHT, 1, 0}};
            for (int[] arrow : arrows) {
                final int dx = arrow[1], dy = arrow[2];
                KeyStroke plain = KeyStroke.getKeyStroke(arrow[0], 0), big = KeyStroke.getKeyStroke(arrow[0], InputEvent.SHIFT_DOWN_MASK);
                Object previous = inputs.get(plain);
                Action pan = previous == null ? null : actions.get(previous);
                String name = "layerNudge" + arrow[0];
                inputs.put(plain, name);
                inputs.put(big, name + "Big");
                actions.put(name, new AbstractAction() { @Override public void actionPerformed(ActionEvent actionEvent) { if (!nudgeLayer(dx, dy, 1) && pan != null) pan.actionPerformed(actionEvent); } });
                actions.put(name + "Big", new AbstractAction() { @Override public void actionPerformed(ActionEvent actionEvent) { nudgeLayer(dx, dy, 10); } });
            }
        }
        private double texX(MouseEvent mouseEvent) { return (mouseEvent.getX() - originX) / cell; }
        private double texY(MouseEvent mouseEvent) { return (mouseEvent.getY() - originY) / cell; }
        private SpriteLayer activeSprite(int m) { int a = activeLayer[m]; return a >= 0 && a < layers[m].size() ? layers[m].get(a) : null; }

        @Override protected void paintContent(Graphics2D g2d, int x0, int y0, int x1, int y1) {
            BufferedImage img = image(mode.ordinal());
            g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g2d.drawImage(img, px(x0), py(y0), px(x1 + 1), py(y1 + 1), x0, y0, x1 + 1, y1 + 1, null);
            if (cell >= 6) {
                g2d.setColor(new Color(0, 0, 0, 80));
                for (int x = x0; x <= x1 + 1; x++) g2d.drawLine(px(x), py(y0), px(x), py(y1 + 1));
                for (int y = y0; y <= y1 + 1; y++) g2d.drawLine(px(x0), py(y), px(x1 + 1), py(y));
            }
            g2d.setColor(new Color(0, 0, 0, 170));
            g2d.drawRect(px(0) - 1, py(0) - 1, px(cols) - px(0) + 1, py(rows) - py(0) + 1);
        }
        @Override protected void paintOverlay(Graphics2D g2d, int x0, int y0, int x1, int y1) {
            int m = mode.ordinal();
            if (isLayerTool(currentTool) && animations[m] == null) { paintGizmo(g2d, m); return; }
            if (hoverX < 0) return;
            boolean onLayer = activeLayer[m] >= 0;   // a layer has its own pixel grid (it may be rotated or scaled), so only the cell under the pointer is outlined
            int size = currentTool == Tool.BRUSH ? brushSize : currentTool == Tool.ERASER ? eraserSize : 1;
            Color fill = currentTool == Tool.ERASER ? new Color(255, 255, 255, 150) : alpha(new Color(colorPicker.getColor()), 190);
            double radius = (size - 1) / 2.0, radiusSq = radius * radius + 0.0001;
            for (int y = Math.max(0, (int) Math.floor(hoverY - radius)); y <= Math.min(rows - 1, (int) Math.ceil(hoverY + radius)); y++)
                for (int x = Math.max(0, (int) Math.floor(hoverX - radius)); x <= Math.min(cols - 1, (int) Math.ceil(hoverX + radius)); x++) {
                    double dx = x - hoverX, dy = y - hoverY;
                    if (dx * dx + dy * dy > radiusSq) continue;
                    int rx = px(x), ry = py(y), rw = Math.max(1, px(x + 1) - rx), rh = Math.max(1, py(y + 1) - ry);
                    if (currentTool == Tool.BRUSH || currentTool == Tool.ERASER) { g2d.setColor(fill); g2d.fillRect(rx, ry, rw, rh); }
                    g2d.setColor(new Color(255, 255, 255, 230));
                    g2d.drawRect(rx, ry, rw - 1, rh - 1);
                    g2d.setColor(new Color(0, 0, 0, 160));
                    if (rw > 4) g2d.drawRect(rx + 1, ry + 1, rw - 3, rh - 3);
                }
        }
        private void paintGizmo(Graphics2D g2d, int m) {
            int active = activeLayer[m];
            for (int i = 0; i < layers[m].size(); i++) {
                if (i == active || !layers[m].get(i).visible()) continue;
                java.awt.geom.Point2D[] corners = layers[m].get(i).corners();
                java.awt.geom.Path2D.Double outline = new java.awt.geom.Path2D.Double();
                for (int c = 0; c < 4; c++) { double x = originX + corners[c].getX() * cell, y = originY + corners[c].getY() * cell; if (c == 0) outline.moveTo(x, y); else outline.lineTo(x, y); }
                outline.closePath();
                g2d.setStroke(new BasicStroke(1f));
                g2d.setColor(new Color(255, 255, 255, 70));
                g2d.draw(outline);
            }
            SpriteLayer layer = activeSprite(m);
            if (layer == null) return;
            LayerGizmo.paint(g2d, gizmoKind(currentTool), layer, originX, originY, cell, hoveredPart, gesture != null ? activePart : null);
            if (gesture != null && gesture.kind() == LayerGizmo.Kind.ROTATE) {
                g2d.setFont(font(12f, true));
                String text = String.format(Locale.ROOT, "%.1f°", layer.rotation());
                int tx = (int) (originX + layer.x() * cell) + 14, ty = (int) (originY + layer.y() * cell) - 14;
                g2d.setColor(new Color(0, 0, 0, 170));
                g2d.drawString(text, tx + 1, ty + 1);
                g2d.setColor(Color.WHITE);
                g2d.drawString(text, tx, ty);
            }
        }
        private void updateGizmoHover(MouseEvent mouseEvent) {
            int m = mode.ordinal();
            String part = null;
            SpriteLayer layer = activeSprite(m);
            if (isLayerTool(currentTool) && animations[m] == null && layer != null) part = LayerGizmo.hit(gizmoKind(currentTool), layer, texX(mouseEvent), texY(mouseEvent), cell);
            if (!Objects.equals(part, hoveredPart)) {
                hoveredPart = part;
                setCursor(Cursor.getPredefinedCursor(part == null ? Cursor.CROSSHAIR_CURSOR : "body".equals(part) || "c".equals(part) ? Cursor.MOVE_CURSOR : Cursor.HAND_CURSOR));
                repaint();
            }
        }

        private void gizmoPressed(MouseEvent mouseEvent) {
            int m = mode.ordinal();
            if (animations[m] != null) { hintBar.flash(Tone.WARN, L(readOnlyKey(m))); return; }
            double tx = texX(mouseEvent), ty = texY(mouseEvent);
            SpriteLayer layer = activeSprite(m);
            String part = layer == null ? null : LayerGizmo.hit(gizmoKind(currentTool), layer, tx, ty, cell);
            if (part == null) {
                int picked = -1;
                for (int i = layers[m].size() - 1; i >= 0; i--) if (layers[m].get(i).visible() && layers[m].get(i).contains(tx, ty)) { picked = i; break; }
                if (picked != activeLayer[m]) { activeLayer[m] = picked; layerPanel.refresh(); repaint(); }
                return;
            }
            gesture = LayerGizmo.begin(gizmoKind(currentTool), part, layer, tx, ty);
            activePart = part;
            gestureSnapshot = snapshotOf(m);
            gesturePushed = false;
            repaint();
        }
        private void gizmoDragged(MouseEvent mouseEvent) {
            int m = mode.ordinal();
            SpriteLayer now = activeSprite(m);
            if (now == null) return;
            SpriteLayer next = LayerGizmo.drag(gesture, texX(mouseEvent), texY(mouseEvent), cell, mouseEvent.isShiftDown());
            if (!mouseEvent.isAltDown()) next = LayerGizmo.snap(gesture.kind(), next);
            if (next.x() == now.x() && next.y() == now.y() && next.rotation() == now.rotation() && next.scaleX() == now.scaleX() && next.scaleY() == now.scaleY()) return;
            if (!gesturePushed) { pushUndo(gestureSnapshot); gesturePushed = true; }
            replaceLayer(m, activeLayer[m], next);
            markChanged();
        }
        private Point layerPoint(int m, MouseEvent mouseEvent) {
            SpriteLayer layer = activeSprite(m);
            java.awt.geom.Point2D p = layer == null ? null : layer.toLayer(texX(mouseEvent), texY(mouseEvent));
            return p == null ? null : new Point((int) Math.floor(p.getX()), (int) Math.floor(p.getY()));
        }

        @Override protected void pointerPressed(int x, int y, MouseEvent mouseEvent) {
            boolean right = SwingUtilities.isRightMouseButton(mouseEvent);
            if (isLayerTool(currentTool)) { if (!right) gizmoPressed(mouseEvent); return; }
            if (!inGrid(x, y)) return;
            int m = mode.ordinal();
            if (mouseEvent.isAltDown() && !right) { pickColor(x, y); return; }
            Tool tool = right ? Tool.ERASER : currentTool;
            if (animations[m] != null && tool != Tool.PICK) { hintBar.flash(Tone.WARN, L(readOnlyKey(m))); return; }
            boolean onLayer = activeLayer[m] >= 0 && tool != Tool.PICK;
            if (onLayer && (tool == Tool.BRUSH || tool == Tool.ERASER || tool == Tool.FILL)) bakeActiveLayer(m);
            Point at = onLayer ? layerPoint(m, mouseEvent) : null;
            if (onLayer && at == null) return;
            switch (tool) {
                case BRUSH, ERASER -> {
                    beginStroke();
                    strokeTool = tool;
                    if (tool == Tool.BRUSH) colorPicker.remember();
                    int size = tool == Tool.BRUSH ? brushSize : eraserSize;
                    if (onLayer) {
                        strokeLastX = at.x; strokeLastY = at.y;
                        if (stampLayer(at.x, at.y, size, tool == Tool.BRUSH ? 0xFF000000 | (colorPicker.getColor() & 0xFFFFFF) : 0)) touch();
                    }
                    else {
                        strokeLastX = x; strokeLastY = y;
                        if (stamp(x, y, size, tool == Tool.BRUSH ? colorPicker.getColor() : EMPTY_COLOR)) touch();
                    }
                }
                case FILL -> {
                    beginStroke();
                    colorPicker.remember();
                    if (onLayer ? floodFillLayer(at.x, at.y, 0xFF000000 | (colorPicker.getColor() & 0xFFFFFF)) : floodFill(x, y, colorPicker.getColor())) touch();
                }
                case PICK -> { pickColor(x, y); selectTool(Tool.BRUSH); }
                default -> { }
            }
        }
        @Override protected void pointerDragged(int x, int y, MouseEvent mouseEvent) {
            if (gesture != null) { gizmoDragged(mouseEvent); return; }
            if (strokeTool == null) return;
            int m = mode.ordinal();
            int size = strokeTool == Tool.BRUSH ? brushSize : eraserSize;
            boolean[] any = {false};
            if (strokeLayer >= 0) {
                Point at = layerPoint(m, mouseEvent);
                if (at == null) return;
                int argb = strokeTool == Tool.BRUSH ? 0xFF000000 | (colorPicker.getColor() & 0xFFFFFF) : 0;
                line(strokeLastX, strokeLastY, at.x, at.y, (px, py) -> any[0] |= stampLayer(px, py, size, argb));
                strokeLastX = at.x; strokeLastY = at.y;
            }
            else {
                if (!inGrid(x, y)) return;
                int color = strokeTool == Tool.BRUSH ? colorPicker.getColor() : EMPTY_COLOR;
                line(strokeLastX, strokeLastY, x, y, (px, py) -> any[0] |= stamp(px, py, size, color));
                strokeLastX = x; strokeLastY = y;
            }
            if (any[0]) touch();
        }
        @Override protected void pointerReleased(int x, int y, MouseEvent mouseEvent) {
            boolean wasBusy = strokeTool != null || gesture != null;
            strokeTool = null;
            gesture = null;
            gestureSnapshot = null;
            activePart = null;
            if (wasBusy) { imageDirty[mode.ordinal()] = true; repaint(); preview.repaint(); for (ModeTab tab : tabs) tab.repaint(); }
        }
    }
    //endregion
}