package Project.TextureEditor;

import Project.StyleUI.*;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.*;
import java.util.function.UnaryOperator;

import static Project.Helpers.EditorKit.*;

final class LayerPanel {
    //region Variables
    interface Host {
        List<SpriteLayer> layers();
        int active();
        boolean editable();
        void select(int index);
        void toggleVisible(int index);
        void addBlank();
        void importLayer();
        void duplicate();
        void delete();
        void move(int delta);
        void edit(UnaryOperator<SpriteLayer> change);
    }

    private static final int ROW = 28, THUMB = 22;
    private final Style style;
    private final Host host;
    private final LayerList list = new LayerList();
    private final ToolButton addButton, importButton, duplicateButton, deleteButton, upButton, downButton;
    private final StyledTextField xField, yField, rotationField, scaleXField, scaleYField, opacityField;
    private final StyledToggle smoothToggle;
    private final Text note = new Text(null, 11f, false, MUTED, 0);
    private boolean updating;
    private final Map<int[], BufferedImage> thumbnails = new WeakHashMap<>();
    //endregion

    //region Constructors
    LayerPanel(Style style, Host host) {
        this.style = style;
        this.host = host;
        addButton = button(Glyph.PLUS, "te.layer_add", host::addBlank);
        importButton = button(Glyph.IMPORT, "te.layer_import", host::importLayer);
        duplicateButton = button(Glyph.NEW, "te.layer_duplicate", host::duplicate);
        deleteButton = button(Glyph.TRASH, "te.layer_delete", host::delete);
        upButton = button(Glyph.UP, "te.layer_up", () -> host.move(1));
        downButton = button(Glyph.DOWN, "te.layer_down", () -> host.move(-1));
        xField = field(6);
        yField = field(6);
        rotationField = field(6);
        scaleXField = field(7);
        scaleYField = field(7);
        opacityField = field(3);
        smoothToggle = new StyledToggle(style, "te.layer_smooth");
        smoothToggle.addActionListener(_ -> { if (!updating) host.edit(layer -> layer.withSmooth(smoothToggle.isSelected())); });
        refresh();
    }
    private ToolButton button(Glyph glyph, String tip, Runnable action) {
        ToolButton button = new ToolButton(style, ToolButton.Layout.ICON, glyph, null).tip(tip, null);
        button.onClick(action);
        return button;
    }
    private StyledTextField field(int maxLength) {
        StyledTextField field = new StyledTextField(style, "");
        field.setHorizontalAlignment(JTextField.CENTER);
        field.limitInput(maxLength, c -> (c >= '0' && c <= '9') || c == '-' || c == '.' || c == ',');
        field.addActionListener(_ -> commit(field));
        field.addFocusListener(new FocusAdapter() { @Override public void focusLost(FocusEvent focusEvent) { commit(field); } });
        return field;
    }
    //endregion

    //region Cards
    JComponent layersCard() {
        Card card = new Card("te.layers");
        card.put(list, 0);
        JPanel buttons = new JPanel(new GridLayout(1, 6, 3, 0));
        buttons.setOpaque(false);
        buttons.setPreferredSize(new Dimension(100, 30));
        for (ToolButton button : new ToolButton[]{addButton, importButton, duplicateButton, deleteButton, upButton, downButton}) buttons.add(button);
        card.put(buttons, 6);
        return card;
    }
    JComponent inspectorCard() {
        Card card = new Card("te.layer_props");
        card.put(row(labeled("te.l_x", xField, 16), labeled("te.l_y", yField, 16)), 0);
        card.put(row(labeled("te.l_rot", rotationField, 26), labeled("te.l_op", opacityField, 26)), 6);
        card.put(row(labeled("te.l_sx", scaleXField, 26), labeled("te.l_sy", scaleYField, 26)), 6);
        smoothToggle.setPreferredSize(new Dimension(100, 26));
        card.put(smoothToggle, 8);
        card.put(note, 4);
        return card;
    }
    private static JPanel row(JComponent left, JComponent right) {
        JPanel row = new JPanel(new GridLayout(1, 2, 6, 0));
        row.setOpaque(false);
        row.setPreferredSize(new Dimension(100, 28));
        row.add(left);
        row.add(right);
        return row;
    }
    private static JComponent labeled(String key, JComponent field, int labelWidth) {
        JPanel panel = new JPanel(new BorderLayout(3, 0));
        panel.setOpaque(false);
        Text label = new Text(key, 11.5f, true, MUTED, 0);
        label.setPreferredSize(new Dimension(labelWidth, 26));
        panel.add(label, BorderLayout.WEST);
        panel.add(field, BorderLayout.CENTER);
        return panel;
    }
    //endregion

    //region State
    void refresh() {
        updating = true;
        List<SpriteLayer> layers = host.layers();
        int active = host.active();
        boolean editable = host.editable(), sprite = editable && active >= 0 && active < layers.size();
        addButton.setEnabled(editable && layers.size() < TextureLayers.MAX_LAYERS);
        importButton.setEnabled(editable && layers.size() < TextureLayers.MAX_LAYERS);
        duplicateButton.setEnabled(sprite && layers.size() < TextureLayers.MAX_LAYERS);
        deleteButton.setEnabled(sprite);
        upButton.setEnabled(sprite && active < layers.size() - 1);
        downButton.setEnabled(sprite && active > 0);
        for (JComponent component : new JComponent[]{xField, yField, rotationField, scaleXField, scaleYField, opacityField, smoothToggle}) component.setEnabled(sprite);
        if (sprite) {
            SpriteLayer layer = layers.get(active);
            if (!xField.hasFocus()) xField.setText(number(layer.x()));
            if (!yField.hasFocus()) yField.setText(number(layer.y()));
            if (!rotationField.hasFocus()) rotationField.setText(number(layer.rotation()));
            if (!scaleXField.hasFocus()) scaleXField.setText(number(layer.scaleX() * 100));
            if (!scaleYField.hasFocus()) scaleYField.setText(number(layer.scaleY() * 100));
            if (!opacityField.hasFocus()) opacityField.setText(number(layer.opacity() * 100));
            smoothToggle.setSelected(layer.smooth());
            note.setRaw(layer.width() + " × " + layer.height() + " px");
        }
        else {
            for (StyledTextField field : new StyledTextField[]{xField, yField, rotationField, scaleXField, scaleYField, opacityField}) field.setText("");
            note.setRaw(editable ? Project.Helpers.EditorKit.L("te.layer_pick") : Project.Helpers.EditorKit.L("te.layer_locked"));
        }
        list.revalidate();
        list.repaint();
        updating = false;
    }
    private static String number(double value) {
        String text = String.format(Locale.ROOT, "%.2f", value);
        text = text.contains(".") ? text.replaceAll("0+$", "").replaceAll("\\.$", "") : text;
        return text.equals("-0") ? "0" : text;
    }
    private void commit(StyledTextField field) {
        if (updating) return;
        List<SpriteLayer> layers = host.layers();
        int active = host.active();
        if (!host.editable() || active < 0 || active >= layers.size()) return;
        double value;
        try { value = Double.parseDouble(field.getText().trim().replace(',', '.')); }
        catch (NumberFormatException exception) { refresh(); return; }
        SpriteLayer layer = layers.get(active);
        UnaryOperator<SpriteLayer> change;
        if (field == xField) { if (value == layer.x()) return; change = l -> l.withPosition(value, l.y()).aligned(); }
        else if (field == yField) { if (value == layer.y()) return; change = l -> l.withPosition(l.x(), value).aligned(); }
        else if (field == rotationField) { if (value == layer.rotation()) return; change = l -> l.withTransform(l.x(), l.y(), value, l.scaleX(), l.scaleY()); }
        else if (field == scaleXField) { if (value / 100 == layer.scaleX()) return; change = l -> l.withTransform(l.x(), l.y(), l.rotation(), value / 100, l.scaleY()).withWholePixelScale().aligned(); }
        else if (field == scaleYField) { if (value / 100 == layer.scaleY()) return; change = l -> l.withTransform(l.x(), l.y(), l.rotation(), l.scaleX(), value / 100).withWholePixelScale().aligned(); }
        else { if (Math.clamp(value, 0, 100) / 100 == layer.opacity()) return; change = l -> l.withOpacity(Math.clamp(value, 0, 100) / 100); }
        host.edit(change);
    }
    //endregion

    //region List
    private BufferedImage thumbnail(SpriteLayer layer) {
        BufferedImage cached = thumbnails.get(layer.argb());
        if (cached != null) return cached;
        double scale = Math.min((double) THUMB / layer.width(), (double) THUMB / layer.height());
        int w = Math.max(1, (int) Math.round(layer.width() * scale)), h = Math.max(1, (int) Math.round(layer.height() * scale));
        BufferedImage thumbnail = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g2d = thumbnail.createGraphics();
        g2d.setRenderingHint(RenderingHints.KEY_INTERPOLATION, scale >= 1 ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g2d.drawImage(layer.image(), 0, 0, w, h, null);
        g2d.dispose();
        thumbnails.put(layer.argb(), thumbnail);
        return thumbnail;
    }

    private final class LayerList extends JComponent {
        LayerList() {
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            addMouseListener(new MouseAdapter() {
                @Override public void mousePressed(MouseEvent event) {
                    int row = event.getY() / ROW, count = host.layers().size();
                    if (row < 0 || row > count) return;
                    int index = row < count ? count - 1 - row : -1;   // the top layer is listed first, the background last
                    if (index >= 0 && event.getX() < 26) { if (host.editable()) host.toggleVisible(index); }
                    else host.select(index);
                }
            });
        }
        @Override public Dimension getPreferredSize() { return new Dimension(100, (host.layers().size() + 1) * ROW + 2); }
        @Override protected void paintComponent(Graphics graphics) {
            Graphics2D g2d = smooth(graphics);
            List<SpriteLayer> layers = host.layers();
            int active = host.active(), count = layers.size();
            for (int row = 0; row <= count; row++) {
                int index = row < count ? count - 1 - row : -1, y = row * ROW;
                boolean selected = index == active;
                g2d.setColor(selected ? alpha(HILITE, 70) : new Color(255, 255, 255, row % 2 == 0 ? 10 : 4));
                g2d.fillRoundRect(0, y + 1, getWidth(), ROW - 2, 8, 8);
                if (selected) { g2d.setColor(alpha(HILITE, 200)); g2d.drawRoundRect(0, y + 1, getWidth() - 1, ROW - 3, 8, 8); }
                boolean visible = index < 0 || layers.get(index).visible();
                if (index >= 0) eye(g2d, 13, y + ROW / 2, visible);
                int textX;
                if (index >= 0) {
                    BufferedImage thumbnail = thumbnail(layers.get(index));
                    int tx = 30, ty = y + (ROW - THUMB) / 2;
                    g2d.setColor(new Color(0, 0, 0, 120));
                    g2d.fillRect(tx, ty, THUMB, THUMB);
                    g2d.drawImage(thumbnail, tx + (THUMB - thumbnail.getWidth()) / 2, ty + (THUMB - thumbnail.getHeight()) / 2, null);
                    g2d.setColor(new Color(255, 255, 255, 60));
                    g2d.drawRect(tx, ty, THUMB - 1, THUMB - 1);
                    textX = 30 + THUMB + 6;
                }
                else { g2d.setColor(MUTED); Glyph.BOX.paint(g2d, 8, y + (ROW - 16) / 2.0, 16, MUTED); textX = 30; }
                g2d.setFont(font(12f, selected));
                g2d.setColor(visible ? TEXT : MUTED);
                String name = index < 0 ? Project.Helpers.EditorKit.L("te.layer_background") : layers.get(index).name();
                FontMetrics metrics = g2d.getFontMetrics();
                while (metrics.stringWidth(name) > getWidth() - textX - 6 && name.length() > 3) name = name.substring(0, name.length() - 2);
                g2d.drawString(name, textX, y + (ROW + metrics.getAscent() - metrics.getDescent()) / 2);
            }
            g2d.dispose();
        }
        private void eye(Graphics2D g2d, int cx, int cy, boolean visible) {
            g2d.setStroke(new BasicStroke(1.5f));
            g2d.setColor(visible ? TEXT : MUTED);
            g2d.drawArc(cx - 7, cy - 5, 14, 10, 0, 180);
            g2d.drawArc(cx - 7, cy - 5, 14, 10, 180, 180);
            if (visible) g2d.fillOval(cx - 2, cy - 2, 5, 5);
            else g2d.drawLine(cx - 7, cy + 6, cx + 7, cy - 6);
        }
    }
    //endregion
}