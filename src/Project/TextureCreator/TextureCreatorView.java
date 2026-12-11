package Project.TextureCreator;

import Project.CreatorKit.*;
import Project.Helpers.*;
import Project.MainMenu.MainMenuView;
import Project.RCJMS;
import Project.StyleUI.*;
import Project.TextureEditor.TextureEditorView;
import Project.TextureEditor.TextureEditorView.TextureMode;
import Project.ThemeCreator.ThemeLayout;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static Project.Helpers.EditorKit.*;
import static Project.CreatorKit.CkChrome.fieldLabel;

/** Advanced mode of the Texture Editor: a texture built from nodes, with a live preview. */
public final class TextureCreatorView extends JPanel {
    //region Variables
    //region Panel Sizes
    private static final int LEFT_W = 278, RIGHT_W = 278, COL_W = 252;
    private static final int HISTORY_LIMIT = 80, PREVIEW_SIDE = 128;
    //endregion
    //region Target
    private final TextureMode targetMode;
    private final Path targetFile;
    private final Style style = SaveData.loadSettings().theme;
    //endregion
    //region Components
    private final HintBar hint = new HintBar();
    private final Text title = new Text("tx.title", 18f, true, TEXT, 0);
    private final Text dirtyText = new Text(null, 12f, true, WARN, 0);
    private final NodeCanvas graphs;
    private final List<NodeKind> kinds;
    private final PreviewPanel preview = new PreviewPanel();
    private final Text timeText = new Text(null, 12f, false, MUTED, 0);
    private final Note infoNote = new Note(COL_W, 11f, MUTED);
    private final JPanel savedBox = new JPanel();
    private final StyledTextField nameField, widthField, heightField, fpsField, loopField;
    private final StyledToggle perRunToggle;
    private ToolButton playButton;
    //endregion
    //region Document State
    private TexDoc doc;
    private String appliedJson = "";
    private record Step(String json, List<TexImage> images, int nextImageId) { }
    private final Deque<Step> undoStack = new ArrayDeque<>(), redoStack = new ArrayDeque<>();
    private final JPanel imageBox = new JPanel();
    private int quiet;
    //endregion
    //region Preview State
    private final javax.swing.Timer clock;
    private final ExecutorService renderer = Executors.newSingleThreadExecutor(runnable -> { Thread t = new Thread(runnable, "texture-preview"); t.setDaemon(true); return t; });
    private final AtomicBoolean rendering = new AtomicBoolean();
    private volatile boolean needsRender = true;
    private volatile TexProgram program;
    private volatile Map<Integer, String> liveTexts = Map.of();
    private double time;
    private boolean playing = true;
    private int programVersion;
    //endregion
    //endregion

    //region Constructors
    public TextureCreatorView(TextureMode mode) throws IOException {
        super(new BorderLayout(8, 6));
        this.targetMode = mode;
        this.targetFile = switch (mode) {
            case WALLS -> AppPaths.WALL_TEXTURE_FILE;
            case FLOOR -> AppPaths.FLOOR_TEXTURE_FILE;
            case CEILING -> AppPaths.CEILING_TEXTURE_FILE;
            case FINISH -> AppPaths.FINISH_TEXTURE_FILE;
        };
        TexNodes.install();
        kinds = TexNodes.kinds();

        setBackground(BG);
        setOpaque(true);
        setBorder(new EmptyBorder(6, 8, 0, 8));

        graphs = new NodeCanvas(new CkProject(), this::snapshot, this::onGraphChanged, msg -> hint.flash(Tone.INFO, msg), this::arrangeGraph);
        graphs.setLiveText(id -> liveTexts.get(id));
        graphs.setStyle(style);
        graphs.setGroupsEnabled(false);
        graphs.setEmptyHint("tx.canvasEmpty", 0);
        graphs.setAddableKinds(() -> kinds);

        nameField = new StyledTextField(style, "");
        widthField = new StyledTextField(style, "64");
        heightField = new StyledTextField(style, "64");
        fpsField = new StyledTextField(style, "30");
        loopField = new StyledTextField(style, "4");
        perRunToggle = new StyledToggle(style, "tx.randomPerRun");

        add(header(), BorderLayout.NORTH);
        add(CkChrome.sidebar(style, buildLeft(), LEFT_W), BorderLayout.WEST);
        add(buildCentre(), BorderLayout.CENTER);
        add(CkChrome.sidebar(style, buildRight(), RIGHT_W), BorderLayout.EAST);
        add(hint, BorderLayout.SOUTH);
        bindKeys();

        open(startDocument(), true);
        clock = new javax.swing.Timer(40, _ -> tick());
        clock.start();
        hint.setHint(L.t("tx.ready"));
    }
    private TexDoc startDocument() {
        if (TexFile.isProgramFile(targetFile)) {
            try { return TexFile.read(targetFile); }
            catch (IOException exception) { Log.warn("Could not read the node texture", exception); }
        }
        TexDoc blank = TexPresets.all().getFirst().make().get();
        blank.name = L.t("tx.preset." + blank.id);
        return blank;
    }
    //endregion

    //region Lifecycle
    @Override public void addNotify() { super.addNotify(); if (clock != null && !clock.isRunning()) clock.start(); }
    @Override public void removeNotify() { if (clock != null) clock.stop(); super.removeNotify(); }
    private static String signature(TexDoc d) {
        StringBuilder sb = new StringBuilder(TexIO.toJson(d, false));
        for (TexImage image : d.images) sb.append('#').append(image.id());
        return sb.toString();
    }
    private boolean dirty() { return !signature(doc).equals(appliedJson); }
    private boolean canLeave() {
        if (!dirty()) return true;
        int answer = ask(this, style, "common.unsaved_title", L.t("tx.unsaved_msg"), 0, "common.save_and_leave", "common.leave_without_saving", "common.keep_editing");
        if (answer == 0) return apply();
        return answer == 1;
    }
    private void exit() {
        if (!canLeave()) return;
        clock.stop();
        renderer.shutdownNow();
        try { RCJMS.instance.changeView(RCJMS.instance.textureEditorView = new TextureEditorView(targetMode), "texture_editor"); }
        catch (IOException exception) {
            Log.error(exception);
            RCJMS.instance.changeView(RCJMS.instance.mainMenuView = new MainMenuView(), "main_menu");
        }
    }
    //endregion

    //region Panels
    private JComponent header() {
        ToolButton back = new ToolButton(style, ToolButton.Layout.ROW, Glyph.BACK, "back").tip("back", "Esc").size(104, 36);
        back.onClick(this::exit);
        title.setPreferredSize(new Dimension(260, 36));
        dirtyText.setPreferredSize(new Dimension(140, 36));
        ToolButton undo = CkChrome.icon(style, Glyph.UNDO, "tx.undoTip", "Ctrl+Z", this::undo);
        ToolButton redo = CkChrome.icon(style, Glyph.REDO, "tx.redoTip", "Ctrl+Y", this::redo);
        ToolButton arrange = CkChrome.icon(style, Glyph.FIT, "ec.ui.arrangeTip", null, this::arrangeGraph);
        ToolButton fresh = CkChrome.icon(style, Glyph.NEW, "tx.newTip", null, this::newTexture);
        ToolButton delete = CkChrome.icon(style, Glyph.TRASH, "tx.deleteTip", "Del", graphs::deleteSelected);
        ToolButton library = new ToolButton(style, ToolButton.Layout.ROW, Glyph.FOLDER, "tx.toLibrary").tip("tx.toLibraryTip", null).size(150, 36);
        library.onClick(this::saveToLibrary);
        ToolButton applyButton = new ToolButton(style, ToolButton.Layout.ROW, Glyph.SAVE, "tx.apply").tip("tx.applyTip", "Ctrl+S")
                .accent(new Color(46, 150, 96)).size(150, 36);
        applyButton.onClick(this::apply);
        return new CkChrome.TopBar(
                List.of(back, title, dirtyText),
                List.of(undo, redo, arrange, fresh, delete, library, applyButton),
                List.of(new CkChrome.Labelled(library, L.t("tx.toLibrary"), 150), new CkChrome.Labelled(applyButton, L.t("tx.apply"), 150)),
                List.of(title, dirtyText));
    }
    private JComponent buildCentre() {
        StyledScrollPane graphScroll = new StyledScrollPane(graphs, JScrollPane.VERTICAL_SCROLLBAR_AS_NEEDED,
                JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED, style);
        graphScroll.setBorder(BorderFactory.createLineBorder(CARD_LINE));
        JPanel box = new JPanel(new BorderLayout(0, 4));
        box.setOpaque(false);
        box.add(new Text("tx.graphTitle", 12f, true, TEXT, 0), BorderLayout.NORTH);
        box.add(graphScroll, BorderLayout.CENTER);
        return box;
    }
    private JComponent listButton(String text, Runnable action) {
        ToolButton button = new ToolButton(style, ToolButton.Layout.ROW, Glyph.NEW, null).size(COL_W, 30);
        button.setLabel(text);
        button.setAlignmentX(Component.LEFT_ALIGNMENT);
        button.onClick(action);
        return button;
    }
    private static Note note(int width, float size, String text) {
        Note note = new Note(width, size, MUTED);
        note.set(null, MUTED, text);
        return note;
    }
    private Column buildLeft() {
        Column col = new Column();
        Fold presets = new Fold("tx.cardPresets", true, false);
        for (TexPresets.Preset preset : TexPresets.all()) {
            presets.body.put(listButton(L.t("tx.preset." + preset.id()), () -> openPreset(preset)), 3);
        }
        col.put(presets, 0);

        Fold saved = new Fold("tx.cardSaved", true, true);
        savedBox.setOpaque(false);
        savedBox.setLayout(new BoxLayout(savedBox, BoxLayout.Y_AXIS));
        savedBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        saved.body.put(savedBox, 0);
        col.put(saved, 12);

        Fold pictures = new Fold("tx.cardImages", true, false);
        pictures.body.put(note(COL_W, 11f, L.t("tx.imagesHint")), 0);
        ToolButton importButton = new ToolButton(style, ToolButton.Layout.ROW, Glyph.IMPORT, "tx.importImage").tip("tx.importImageTip", null).size(COL_W, 34);
        importButton.setAlignmentX(Component.LEFT_ALIGNMENT);
        importButton.onClick(this::importImage);
        pictures.body.put(importButton, 6);
        imageBox.setOpaque(false);
        imageBox.setLayout(new BoxLayout(imageBox, BoxLayout.Y_AXIS));
        imageBox.setAlignmentX(Component.LEFT_ALIGNMENT);
        pictures.body.put(imageBox, 6);
        col.put(pictures, 12);

        Fold nodes = new Fold("tx.cardNodes", true, true);
        nodes.body.put(note(COL_W, 11f, L.t("tx.nodesHint")), 0);
        nodes.body.put(new NodePalette(style, TexNodes.categories(), () -> kinds, this::addNode), 6);
        col.put(nodes, 12);
        refreshSaved();
        return col;
    }
    private Column buildRight() {
        Column col = new Column();
        Card previewCard = new Card("tx.cardPreview");
        previewCard.put(preview, 0);
        playButton = new ToolButton(style, ToolButton.Layout.ICON, Glyph.PLAY, null).tip("tx.playTip", null).toggle().size(36, 36);
        playButton.setSelected(true);
        playButton.onClick(() -> { playing = playButton.isSelected(); needsRender = true; });
        ToolButton reroll = CkChrome.icon(style, Glyph.DICE, "tx.rerollTip", null, this::reroll);
        ToolButton restart = CkChrome.icon(style, Glyph.UNDO, "tx.restartTip", null, () -> { time = 0; needsRender = true; });
        JPanel controls = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        controls.setOpaque(false);
        controls.add(playButton);
        controls.add(restart);
        controls.add(reroll);
        timeText.setPreferredSize(new Dimension(90, 36));
        controls.add(timeText);
        previewCard.put(controls, 6);
        col.put(previewCard, 0);

        Card settings = new Card("tx.cardSettings");
        settings.put(fieldLabel("tx.name"), 0);
        fit(nameField);
        settings.put(nameField, 2);
        nameField.addActionListener(_ -> applySettings());
        JPanel sizes = new JPanel(new GridLayout(1, 2, 6, 0));
        sizes.setOpaque(false);
        sizes.setPreferredSize(new Dimension(COL_W, 30));
        sizes.setMaximumSize(new Dimension(COL_W, 30));
        for (StyledTextField f : List.of(widthField, heightField, fpsField, loopField)) {
            f.limitInput(4, c -> c >= '0' && c <= '9');
            f.setHorizontalAlignment(JTextField.CENTER);
            f.addActionListener(_ -> applySettings());
            f.addFocusListener(new FocusAdapter() { @Override public void focusLost(FocusEvent e) { applySettings(); } });
        }
        nameField.addFocusListener(new FocusAdapter() { @Override public void focusLost(FocusEvent e) { applySettings(); } });
        sizes.add(labeled("tx.w", widthField));
        sizes.add(labeled("tx.h", heightField));
        settings.put(fieldLabel("tx.size"), 8);
        settings.put(sizes, 2);
        JPanel rates = new JPanel(new GridLayout(1, 2, 6, 0));
        rates.setOpaque(false);
        rates.setPreferredSize(new Dimension(COL_W, 30));
        rates.setMaximumSize(new Dimension(COL_W, 30));
        rates.add(labeled("tx.fps", fpsField));
        rates.add(labeled("tx.loop", loopField));
        settings.put(fieldLabel("tx.motion"), 8);
        settings.put(rates, 2);
        perRunToggle.setPreferredSize(new Dimension(COL_W, 32));
        perRunToggle.setMaximumSize(new Dimension(COL_W, 32));
        perRunToggle.addActionListener(_ -> applySettings());
        settings.put(perRunToggle, 8);
        col.put(settings, 8);

        Card info = new Card("tx.cardInfo");
        info.put(infoNote, 0);
        col.put(info, 8);
        return col;
    }
    private static void fit(JComponent component) {
        component.setPreferredSize(new Dimension(COL_W, 30));
        component.setMaximumSize(new Dimension(COL_W, 30));
    }
    private JComponent labeled(String key, JComponent field) {
        JPanel panel = new JPanel(new BorderLayout(4, 0));
        panel.setOpaque(false);
        Text label = new Text(key, 12f, true, MUTED, 0);
        label.setPreferredSize(new Dimension(34, 26));
        panel.add(label, BorderLayout.WEST);
        panel.add(field, BorderLayout.CENTER);
        return panel;
    }
    //endregion

    //region Keys
    private void bindKeys() {
        InputMap inputMap = getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW);
        ActionMap actionMap = getActionMap();
        bind(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK), "undo", this::undo);
        bind(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Y, InputEvent.CTRL_DOWN_MASK), "redo", this::redo);
        bind(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_Z, InputEvent.CTRL_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK), "redo2", this::redo);
        bind(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_S, InputEvent.CTRL_DOWN_MASK), "apply", () -> apply());
        bind(inputMap, actionMap, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "exit", this::exit);
    }
    private static void bind(InputMap inputMap, ActionMap actionMap, KeyStroke key, String name, Runnable action) {
        inputMap.put(key, name);
        actionMap.put(name, new AbstractAction() { @Override public void actionPerformed(ActionEvent e) { action.run(); } });
    }
    //endregion

    //region Document
    private void open(TexDoc next, boolean markApplied) {
        doc = next;
        doc.clampSize(targetMode == TextureMode.FINISH);
        quiet++;
        try { graphs.setProject(doc.graph); syncFields(); }
        finally { quiet--; }
        if (markApplied) { appliedJson = signature(doc); undoStack.clear(); redoStack.clear(); }
        recompile();
        refreshImages();
        refreshDirty();
    }
    private void syncFields() {
        nameField.setText(doc.name);
        widthField.setText(String.valueOf(doc.width));
        heightField.setText(String.valueOf(doc.height));
        fpsField.setText(String.valueOf(doc.fps));
        loopField.setText(String.valueOf(doc.loopSeconds));
        perRunToggle.setSelected(doc.randomPerRun);
    }
    private void openPreset(TexPresets.Preset preset) {
        snapshot();
        TexDoc next = preset.make().get();
        next.name = L.t("tx.preset." + preset.id());
        open(next, false);
        graphs.refresh();
        hint.flash(Tone.OK, L.t("tx.presetOpened"));
    }
    private void newTexture() {
        TexPresets.Preset blank = TexPresets.all().getFirst();
        openPreset(blank);
    }
    private void applySettings() {
        if (quiet > 0 || doc == null) return;
        TexDoc probe = doc.copy();
        probe.name = nameField.getText().isBlank() ? doc.name : nameField.getText().strip();
        probe.width = parse(widthField, doc.width);
        probe.height = parse(heightField, doc.height);
        probe.fps = parse(fpsField, doc.fps);
        probe.loopSeconds = parse(loopField, doc.loopSeconds);
        probe.randomPerRun = perRunToggle.isSelected();
        probe.clampSize(targetMode == TextureMode.FINISH);
        if (signature(probe).equals(signature(doc))) { quiet++; try { syncFields(); } finally { quiet--; } return; }
        snapshot();
        doc.name = probe.name; doc.width = probe.width; doc.height = probe.height; doc.fps = probe.fps; doc.loopSeconds = probe.loopSeconds; doc.randomPerRun = probe.randomPerRun;
        quiet++;
        try { syncFields(); } finally { quiet--; }
        onGraphChanged();
    }
    private static int parse(StyledTextField field, int fallback) {
        try { return Integer.parseInt(field.getText().strip()); }
        catch (NumberFormatException exception) { return fallback; }
    }
    private void reroll() {
        snapshot();
        doc.seed = ThreadLocalRandom.current().nextLong(1L << 40);
        onGraphChanged();
        hint.flash(Tone.INFO, L.t("tx.rerolled"));
    }
    //endregion

    //region Undo
    private void snapshot() {
        if (quiet > 0 || doc == null) return;
        undoStack.push(stepOf());
        while (undoStack.size() > HISTORY_LIMIT) undoStack.removeLast();
        redoStack.clear();
    }
    private Step stepOf() { return new Step(TexIO.toJson(doc, false), List.copyOf(doc.images), doc.nextImageId); }
    private void undo() { step(undoStack, redoStack); }
    private void redo() { step(redoStack, undoStack); }
    private void step(Deque<Step> from, Deque<Step> to) {
        if (from.isEmpty()) return;
        to.push(stepOf());
        Step previous = from.pop();
        TexDoc restored = TexIO.fromJson(previous.json());
        restored.images.addAll(previous.images());
        restored.nextImageId = Math.max(previous.nextImageId(), doc.nextImageId);
        open(restored, false);
        graphs.refresh();
    }
    private void onGraphChanged() {
        if (quiet > 0) return;
        recompile();
        refreshDirty();
        graphs.refresh();
    }
    private void refreshDirty() { dirtyText.setRaw(doc != null && dirty() ? L.t("tx.unsaved") : ""); }
    private void arrangeGraph() {
        snapshot();
        ThemeLayout.arrange(doc.graph);
        onGraphChanged();
        hint.flash(Tone.OK, L.t("ec.s.arranged"));
    }
    private void addNode(String kind) { graphs.addNodeAt(kind, graphs.viewCentre()); }
    //endregion

    //region Images
    private void importImage() {
        if (doc.images.size() >= TexImage.MAX_COUNT) { inform(this, style, "tx.cannotImportTitle", L.f("tx.tooManyImages", TexImage.MAX_COUNT)); return; }
        File chosen = ImagePicker.choose(this, style);
        if (chosen == null) return;
        try {
            java.awt.image.BufferedImage source = ImageLoader.read(chosen);
            String name = chosen.getName();
            int dot = name.lastIndexOf('.');
            if (dot > 0) name = name.substring(0, dot);
            TexImage image = TexImage.from(doc.nextImageId, name, source);
            snapshot();
            doc.nextImageId++;
            doc.images.add(image);
            refreshImages();
            addImageNode(image, "tx.sprite");
            hint.flash(Tone.OK, L.f("tx.imageImported", name, image.width(), image.height()));
        }
        catch (IOException | RuntimeException exception) { inform(this, style, "tx.cannotImportTitle", L.t("tx.couldNotImport") + ":\n" + exception.getMessage()); }
        catch (OutOfMemoryError exception) { inform(this, style, "tx.cannotImportTitle", L.t("gif.no_memory")); }
    }
    private void addImageNode(TexImage image, String kind) {
        graphs.addNodeAt(kind, graphs.viewCentre());
        NodeInst node = doc.graph.nodes.getLast();
        node.params.put("image", String.valueOf(image.id()));
        onGraphChanged();
    }
    private void removeImage(TexImage image) {
        if (doc.imageUsed(image.id())) { inform(this, style, "tx.cannotRemoveTitle", L.f("tx.imageInUse", image.id())); return; }
        snapshot();
        doc.images.remove(image);
        refreshImages();
        refreshDirty();
    }
    private void refreshImages() {
        if (doc == null) return;
        imageBox.removeAll();
        if (doc.images.isEmpty()) imageBox.add(note(COL_W, 11f, L.t("tx.noImages")));
        for (TexImage image : doc.images) {
            JComponent row = listButton("#" + image.id() + "  " + image.name() + "  " + image.width() + "×" + image.height(), () -> addImageNode(image, "tx.sprite"));
            row.addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isRightMouseButton(e)) return;
                    JPopupMenu menu = new JPopupMenu();
                    menu.setBackground(CARD);
                    menu.setBorder(BorderFactory.createLineBorder(CARD_LINE));
                    menu.add(CkChrome.menuItem(L.t("tx.addSprite"), () -> addImageNode(image, "tx.sprite")));
                    menu.add(CkChrome.menuItem(L.t("tx.addImageNode"), () -> addImageNode(image, "tx.image")));
                    menu.add(CkChrome.menuItem(L.t("tx.removeImage"), () -> removeImage(image)));
                    menu.show(row, e.getX(), e.getY());
                }
            });
            imageBox.add(row);
            imageBox.add(Box.createVerticalStrut(3));
        }
        imageBox.revalidate();
        imageBox.repaint();
    }
    //endregion

    //region Saving
    private boolean apply() {
        TexProgram checked = TexProgram.compile(doc);
        if (!checked.ok()) { inform(this, style, "tx.cannotApplyTitle", L.t(checked.error())); return false; }
        if (Files.isRegularFile(targetFile) && !TexFile.isProgramFile(targetFile) && !replaceConfirmed) {
            if (ask(this, style, "tx.replaceTitle", L.f("tx.replaceMsg", L.t(modeKey())), 1, "tx.replace", "cancel") != 0) return false;
            replaceConfirmed = true;
        }
        try {
            TexFile.write(targetFile, doc);
            appliedJson = signature(doc);
            refreshDirty();
            long start = System.nanoTime();
            int[] sink = new int[Math.max(1, doc.width * doc.height)];
            checked.render(doc.width, doc.height, 0, doc.seed, sink);
            double ms = (System.nanoTime() - start) / 1e6;
            if (checked.animated() && ms > 14) hint.flash(Tone.WARN, L.f("tx.appliedSlow", String.format(Locale.ROOT, "%.0f", ms)));
            else hint.flash(Tone.OK, L.t("tx.applied"));
            return true;
        }
        catch (IOException exception) {
            inform(this, style, "common.save_error", L.t("tx.couldNotSave") + ":\n" + exception.getMessage());
            return false;
        }
    }
    private boolean replaceConfirmed;
    private String modeKey() { return switch (targetMode) { case WALLS -> "te.walls"; case FLOOR -> "te.floor"; case CEILING -> "te.ceiling"; case FINISH -> "te.finish"; }; }
    private void saveToLibrary() {
        applySettings();
        try {
            TexLibrary.save(doc);
            refreshSaved();
            hint.flash(Tone.OK, L.f("tx.libSaved", TexLibrary.FOLDER));
        }
        catch (IOException exception) { inform(this, style, "common.save_error", L.t("tx.couldNotSave") + ":\n" + exception.getMessage()); }
    }
    private void refreshSaved() {
        savedBox.removeAll();
        List<String> ids = TexLibrary.ids();
        if (ids.isEmpty()) savedBox.add(note(COL_W, 11f, L.f("tx.noSaved", TexLibrary.FOLDER)));
        for (String id : ids) {
            JComponent component = listButton(id, () -> openSaved(id));
            component.addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent e) {
                    if (!SwingUtilities.isRightMouseButton(e)) return;
                    JPopupMenu menu = new JPopupMenu();
                    menu.setBackground(CARD);
                    menu.setBorder(BorderFactory.createLineBorder(CARD_LINE));
                    menu.add(CkChrome.menuItem(L.t("tx.deleteSaved"), () -> deleteSaved(id)));
                    menu.show(component, e.getX(), e.getY());
                }
            });
            savedBox.add(component);
            savedBox.add(Box.createVerticalStrut(3));
        }
        savedBox.revalidate();
        savedBox.repaint();
    }
    private void openSaved(String id) {
        try {
            TexDoc loaded = TexLibrary.load(id);
            snapshot();
            open(loaded, false);
            graphs.refresh();
        }
        catch (IOException exception) { inform(this, style, "common.save_error", exception.getMessage()); }
    }
    private void deleteSaved(String id) {
        if (ask(this, style, "confirm_title", L.f("tx.deleteSavedMsg", id), 1, "tx.deleteSaved", "cancel") != 0) return;
        try { TexLibrary.delete(id); refreshSaved(); }
        catch (IOException exception) { inform(this, style, "common.save_error", exception.getMessage()); }
    }
    //endregion

    //region Preview
    private void recompile() {
        program = TexProgram.compile(doc);
        programVersion++;
        needsRender = true;
        refreshInfo();
    }
    private void refreshInfo() {
        TexProgram current = program;
        StringBuilder sb = new StringBuilder();
        if (!current.ok()) sb.append(L.t(current.error()));
        else {
            sb.append(L.f("tx.infoNodes", current.instructions())).append('\n');
            sb.append(L.t(current.animated() ? "tx.infoAnimated" : "tx.infoStill")).append('\n');
            if (current.usesRunSeed()) sb.append(L.t(doc.randomPerRun ? "tx.infoRandom" : "tx.infoFixedSeed")).append('\n');
            if (current.animated() && (long) doc.width * doc.height > 512L * 512L) sb.append(L.t("tx.warnHeavy"));
        }
        infoNote.set(current.ok() ? null : Glyph.WARN, current.ok() ? MUTED : WARN, sb.toString().strip());
        infoNote.revalidate();
        infoNote.repaint();
    }
    private void tick() {
        TexProgram current = program;
        if (current == null) return;
        if (playing && current.animated()) { time += 0.04; needsRender = true; }
        timeText.setRaw(String.format(Locale.ROOT, "t = %.1f s", time));
        if (!needsRender || !rendering.compareAndSet(false, true)) return;
        needsRender = false;
        double shownTime = time;
        TexDoc shown = doc;
        int w = shown.width, h = shown.height, version = programVersion;
        long seed = shown.seed;
        double scale = Math.min(1.0, (double) PREVIEW_SIDE / Math.max(w, h));
        int pw = Math.max(1, (int) Math.round(w * scale)), ph = Math.max(1, (int) Math.round(h * scale));
        try {
            renderer.execute(() -> {
                try {
                    int[] pixels = new int[pw * ph];
                    current.render(pw, ph, shownTime, seed, pixels);
                    Map<Integer, String> probe = current.probe(0.5, 0.5, shownTime, seed);
                    BufferedImage image = new BufferedImage(pw, ph, BufferedImage.TYPE_INT_RGB);
                    image.setRGB(0, 0, pw, ph, pixels, 0, pw);
                    SwingUtilities.invokeLater(() -> {
                        if (version == programVersion) { preview.setImage(image, w, h); liveTexts = probe; graphs.repaint(); }
                        rendering.set(false);
                    });
                }
                catch (RuntimeException exception) { Log.error(exception); rendering.set(false); }
            });
        }
        catch (RejectedExecutionException exception) { rendering.set(false); }
    }
    private static final class PreviewPanel extends JComponent {
        private BufferedImage image;
        private int textureWidth = 1, textureHeight = 1;
        PreviewPanel() { setPreferredSize(new Dimension(COL_W, COL_W)); setMinimumSize(new Dimension(COL_W, COL_W)); setMaximumSize(new Dimension(COL_W, COL_W)); }
        void setImage(BufferedImage image, int w, int h) { this.image = image; this.textureWidth = w; this.textureHeight = h; repaint(); }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = (Graphics2D) graphics.create();
            g2d.setColor(CANVAS_BG);
            g2d.fillRect(0, 0, getWidth(), getHeight());
            if (image != null) {
                g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
                double aspect = (double) textureWidth / textureHeight;
                int tileW = aspect >= 1 ? getWidth() / 2 : (int) (getHeight() / 2 * aspect), tileH = aspect >= 1 ? (int) (getWidth() / 2 / aspect) : getHeight() / 2;
                tileW = Math.max(1, tileW); tileH = Math.max(1, tileH);
                int ox = (getWidth() - tileW * 2) / 2, oy = (getHeight() - tileH * 2) / 2;
                for (int ty = 0; ty < 2; ty++) for (int tx = 0; tx < 2; tx++) g2d.drawImage(image, ox + tx * tileW, oy + ty * tileH, tileW, tileH, null);
            }
            g2d.setColor(CARD_LINE);
            g2d.drawRect(0, 0, getWidth() - 1, getHeight() - 1);
            g2d.dispose();
        }
    }
    //endregion
}