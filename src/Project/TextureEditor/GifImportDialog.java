package Project.TextureEditor;

import Project.StyleUI.Style;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.KeyEvent;
import java.util.Locale;

import static Project.Helpers.EditorKit.*;

final class GifImportDialog {
    //region Variables
    static final int MAX_STEP = 5;
    private static final long HEAVY_BYTES = 256L << 20;
    private static final int WIDTH = 460;
    //endregion

    private GifImportDialog() { }

    //region Showing
    static int show(Component parent, Style style, GifFrames.Info info, int targetWidth, int targetHeight) {
        JDialog dialog = new JDialog(SwingUtilities.getWindowAncestor(parent), L("gif.title"), Dialog.ModalityType.APPLICATION_MODAL);
        int[] result = {0};
        dialog.setContentPane(panel(style, info, targetWidth, targetHeight, result, dialog::dispose));
        dialog.getRootPane().registerKeyboardAction(_ -> { result[0] = 0; dialog.dispose(); }, KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), JComponent.WHEN_IN_FOCUSED_WINDOW);
        dialog.setResizable(false);
        dialog.pack();
        dialog.setLocationRelativeTo(parent);
        dialog.setVisible(true);
        return result[0];
    }
    //endregion

    //region Content
    static JPanel panel(Style style, GifFrames.Info info, int targetWidth, int targetHeight, int[] result, Runnable close) {
        JPanel content = new JPanel(new GridBagLayout());
        content.setBackground(BG);
        content.setBorder(new EmptyBorder(18, 20, 16, 20));
        GridBagConstraints row = new GridBagConstraints();
        row.gridx = 0; row.gridy = 0; row.weightx = 1; row.fill = GridBagConstraints.HORIZONTAL; row.anchor = GridBagConstraints.WEST;

        content.add(new Text("gif.title", 17f, true, TEXT, 0), at(row, new Insets(0, 0, 4, 0)));
        Note infoNote = new Note(WIDTH, 12f, MUTED);
        infoNote.set(null, MUTED, String.format(Locale.ROOT, L("gif.info"), info.width(), info.height(), info.frames(), seconds(info.totalMs())));
        content.add(infoNote, at(row, new Insets(0, 0, 10, 0)));
        Note warning = new Note(WIDTH, 12.5f, WARN);
        warning.set(Glyph.WARN, WARN, L("gif.warning"));
        content.add(warning, at(row, new Insets(0, 0, 14, 0)));
        content.add(new Text("gif.keep", 12f, true, MUTED, 0), at(row, new Insets(0, 0, 6, 0)));

        ToolButton[] steps = new ToolButton[MAX_STEP];
        JPanel stepRow = new JPanel(new GridLayout(1, MAX_STEP, 6, 0));
        stepRow.setOpaque(false);
        Note estimate = new Note(WIDTH, 12.5f, TEXT);
        ToolButton importButton = new ToolButton(style, ToolButton.Layout.TEXT, null, "gif.import").size(120, 34);
        int[] chosen = {0};
        Runnable[] select = new Runnable[1];
        int firstAllowed = 0, firstComfortable = 0;
        for (int step = 1; step <= MAX_STEP; step++) {
            final int value = step;
            long bytes = bytesFor(info, step, targetWidth, targetHeight);
            steps[step - 1] = new ToolButton(style, ToolButton.Layout.TEXT, null, "gif.step_" + step).size(80, 34);
            steps[step - 1].setEnabled(bytes <= TextureAnimation.MAX_BYTES);
            steps[step - 1].onClick(() -> { chosen[0] = value; select[0].run(); });
            stepRow.add(steps[step - 1]);
            if (bytes <= TextureAnimation.MAX_BYTES && firstAllowed == 0) firstAllowed = step;
            if (bytes <= HEAVY_BYTES && firstComfortable == 0) firstComfortable = step;
        }
        ToolButton.group(steps);
        select[0] = () -> {
            if (chosen[0] == 0) {
                estimate.set(Glyph.WARN, BAD, L("gif.none_allowed"));
                importButton.setEnabled(false);
                return;
            }
            steps[chosen[0] - 1].choose();
            long bytes = bytesFor(info, chosen[0], targetWidth, targetHeight);
            int frames = keptFrames(info.frames(), chosen[0]);
            String text = String.format(Locale.ROOT, L("gif.result"), frames, targetWidth, targetHeight, formatBytes(bytes));
            estimate.set(bytes > HEAVY_BYTES ? Glyph.WARN : null, bytes > HEAVY_BYTES ? WARN : TEXT, text);
            importButton.setEnabled(true);
            estimate.getParent().revalidate();
            Window window = SwingUtilities.getWindowAncestor(estimate);
            if (window != null) window.pack();
        };
        chosen[0] = firstComfortable != 0 ? firstComfortable : firstAllowed;
        content.add(stepRow, at(row, new Insets(0, 0, 10, 0)));
        content.add(estimate, at(row, new Insets(0, 0, 4, 0)));
        Note speed = new Note(WIDTH, 11.5f, MUTED);
        speed.set(null, MUTED, L("gif.speed"));
        content.add(speed, at(row, new Insets(0, 0, 14, 0)));

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        ToolButton cancel = new ToolButton(style, ToolButton.Layout.TEXT, null, "cancel").size(96, 34);
        cancel.onClick(() -> { result[0] = 0; close.run(); });
        importButton.accent(new Color(52, 120, 246));
        importButton.onClick(() -> { result[0] = chosen[0]; close.run(); });
        buttons.add(cancel);
        buttons.add(importButton);
        content.add(buttons, at(row, new Insets(0, 0, 0, 0)));
        select[0].run();
        return content;
    }
    private static GridBagConstraints at(GridBagConstraints row, Insets insets) {
        GridBagConstraints copy = (GridBagConstraints) row.clone();
        copy.gridy = row.gridy++;
        copy.insets = insets;
        return copy;
    }
    //endregion

    //region Numbers
    static int keptFrames(int frames, int step) { return (frames + step - 1) / step; }
    static long bytesFor(GifFrames.Info info, int step, int width, int height) { return TextureAnimation.weightOf(keptFrames(info.frames(), step), width, height); }
    private static String seconds(long ms) { return String.format(Locale.ROOT, "%.1f s", ms / 1000.0); }
    static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double value = bytes / 1024.0;
        String[] units = {"KB", "MB", "GB"};
        int unit = 0;
        while (value >= 1024 && unit < units.length - 1) { value /= 1024; unit++; }
        return String.format(Locale.ROOT, value >= 100 ? "%.0f %s" : value >= 10 ? "%.1f %s" : "%.2f %s", value, units[unit]);
    }
    //endregion
}