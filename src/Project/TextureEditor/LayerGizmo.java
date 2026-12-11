package Project.TextureEditor;

import java.awt.*;
import java.awt.geom.*;

final class LayerGizmo {
    //region Variables
    enum Kind { MOVE, ROTATE, SCALE, RECT }

    static final double ARROW_PX = 64, HANDLE_PX = 9, TOLERANCE_PX = 7, SNAP_DEGREES = 15;
    private static final Color AXIS_X = new Color(232, 72, 72), AXIS_Y = new Color(84, 200, 104), RING = new Color(96, 156, 255), OUTLINE = new Color(255, 255, 255);

    record Gesture(Kind kind, String part, SpriteLayer start, double pressX, double pressY) { }
    //endregion

    private LayerGizmo() { }

    //region Hit Testing
    static String hit(Kind kind, SpriteLayer layer, double tx, double ty, double cell) {
        double len = ARROW_PX / cell, handle = HANDLE_PX / cell, tolerance = TOLERANCE_PX / cell;
        double dx = tx - layer.x(), dy = ty - layer.y();
        switch (kind) {
            case MOVE -> {
                if (Math.abs(dx) <= handle && Math.abs(dy) <= handle) return "c";
                if (Line2D.ptSegDist(layer.x(), layer.y(), layer.x() + len, layer.y(), tx, ty) <= tolerance) return "x";
                if (Line2D.ptSegDist(layer.x(), layer.y(), layer.x(), layer.y() + len, tx, ty) <= tolerance) return "y";
                if (layer.contains(tx, ty)) return "body";
            }
            case ROTATE -> {
                double radius = len * 0.85;
                if (Math.abs(Math.hypot(dx, dy) - radius) <= tolerance) return "ring";
            }
            case SCALE -> {
                double angle = Math.toRadians(layer.rotation());
                double ux = Math.cos(angle), uy = Math.sin(angle);
                if (Math.hypot(dx, dy) <= handle) return "c";
                if (Math.hypot(tx - (layer.x() + ux * len), ty - (layer.y() + uy * len)) <= handle * 1.3) return "x";
                if (Math.hypot(tx - (layer.x() - uy * len), ty - (layer.y() + ux * len)) <= handle * 1.3) return "y";
            }
            case RECT -> {
                Point2D[] handles = rectHandles(layer);
                String[] names = {"nw", "ne", "se", "sw", "n", "e", "s", "w"};
                for (int i = 0; i < handles.length; i++) if (Math.hypot(tx - handles[i].getX(), ty - handles[i].getY()) <= handle * 1.2) return names[i];
                if (layer.contains(tx, ty)) return "body";
            }
        }
        return null;
    }
    static Point2D[] rectHandles(SpriteLayer layer) {
        Point2D[] c = layer.corners();
        return new Point2D[]{c[0], c[1], c[2], c[3], mid(c[0], c[1]), mid(c[1], c[2]), mid(c[2], c[3]), mid(c[3], c[0])};
    }
    private static Point2D mid(Point2D a, Point2D b) { return new Point2D.Double((a.getX() + b.getX()) / 2, (a.getY() + b.getY()) / 2); }
    //endregion

    //region Gestures
    static Gesture begin(Kind kind, String part, SpriteLayer layer, double tx, double ty) { return new Gesture(kind, part, layer, tx, ty); }
    static SpriteLayer drag(Gesture gesture, double tx, double ty, double cell, boolean shift) {
        SpriteLayer s = gesture.start();
        double dx = tx - gesture.pressX(), dy = ty - gesture.pressY();
        switch (gesture.kind()) {
            case MOVE -> {
                double x = s.x(), y = s.y();
                switch (gesture.part()) {
                    case "x" -> x += dx;
                    case "y" -> y += dy;
                    default -> { x += dx; y += dy; }
                }
                if (shift) { x = Math.round(x); y = Math.round(y); }
                return s.withPosition(x, y);
            }
            case ROTATE -> {
                double before = Math.atan2(gesture.pressY() - s.y(), gesture.pressX() - s.x()), now = Math.atan2(ty - s.y(), tx - s.x());
                double rotation = s.rotation() + Math.toDegrees(now - before);
                if (shift) rotation = Math.round(rotation / SNAP_DEGREES) * SNAP_DEGREES;
                return s.withTransform(s.x(), s.y(), normalize(rotation), s.scaleX(), s.scaleY());
            }
            case SCALE -> {
                double angle = Math.toRadians(s.rotation());
                double ux = Math.cos(angle), uy = Math.sin(angle);
                double px = tx - s.x(), py = ty - s.y(), qx = gesture.pressX() - s.x(), qy = gesture.pressY() - s.y();
                switch (gesture.part()) {
                    case "x" -> { return s.withTransform(s.x(), s.y(), s.rotation(), s.scaleX() * ratio(px * ux + py * uy, qx * ux + qy * uy), s.scaleY()); }
                    case "y" -> { return s.withTransform(s.x(), s.y(), s.rotation(), s.scaleX(), s.scaleY() * ratio(-px * uy + py * ux, -qx * uy + qy * ux)); }
                    default -> {
                        double factor = ratio(Math.hypot(px, py), Math.hypot(qx, qy));
                        return s.withTransform(s.x(), s.y(), s.rotation(), s.scaleX() * factor, s.scaleY() * factor);
                    }
                }
            }
            default -> { return rect(gesture, tx, ty, shift); }
        }
    }
    private static double ratio(double now, double before) { return Math.abs(before) < 1e-6 ? 1 : now / before; }
    private static double normalize(double degrees) {
        double d = degrees % 360;
        if (d > 180) d -= 360;
        if (d <= -180) d += 360;
        return d;
    }
    private static SpriteLayer rect(Gesture gesture, double tx, double ty, boolean shift) {
        SpriteLayer s = gesture.start();
        String part = gesture.part();
        if (part.equals("body")) return s.withPosition(s.x() + tx - gesture.pressX(), s.y() + ty - gesture.pressY());
        double angle = Math.toRadians(s.rotation());
        double ux = Math.cos(angle), uy = Math.sin(angle), vx = -uy, vy = ux;
        double halfW = s.width() * Math.abs(s.scaleX()) / 2, halfH = s.height() * Math.abs(s.scaleY()) / 2;

        Point2D[] handles = rectHandles(s);
        String[] names = {"nw", "ne", "se", "sw", "n", "e", "s", "w"};
        Point2D at = null;
        for (int i = 0; i < names.length; i++) if (names[i].equals(part)) at = handles[i];
        if (at == null) return s;
        double hx = at.getX() - s.x(), hy = at.getY() - s.y();
        int ex = side(hx * ux + hy * uy, halfW), ey = side(hx * vx + hy * vy, halfH);

        double px = tx - s.x(), py = ty - s.y();
        double qx = px * ux + py * uy, qy = px * vx + py * vy;
        double newW = halfW * 2, newH = halfH * 2, centreX = 0, centreY = 0;
        if (ex != 0) {
            double fixed = -ex * halfW;
            newW = Math.max(1, (qx - fixed) * ex);
            centreX = fixed + ex * newW / 2;
        }
        if (ey != 0) {
            double fixed = -ey * halfH;
            newH = Math.max(1, (qy - fixed) * ey);
            centreY = fixed + ey * newH / 2;
        }
        if (shift && ex != 0 && ey != 0) {
            double factor = Math.max(newW / (halfW * 2), newH / (halfH * 2));
            newW = halfW * 2 * factor;
            newH = halfH * 2 * factor;
            centreX = -ex * halfW + ex * newW / 2;
            centreY = -ey * halfH + ey * newH / 2;
        }
        double sx = Math.copySign(newW / s.width(), s.scaleX()), sy = Math.copySign(newH / s.height(), s.scaleY());
        return s.withTransform(s.x() + ux * centreX + vx * centreY, s.y() + uy * centreX + vy * centreY, s.rotation(), sx, sy);
    }
    private static int side(double along, double half) { return Math.abs(along) < half * 0.25 ? 0 : (along > 0 ? 1 : -1); }
    static SpriteLayer nudge(SpriteLayer layer, double dx, double dy) { return layer.withPosition(layer.x() + dx, layer.y() + dy).aligned(); }
    static SpriteLayer snap(Kind kind, SpriteLayer layer) {
        return switch (kind) {
            case MOVE -> layer.aligned();
            case SCALE, RECT -> layer.withWholePixelScale().aligned();
            case ROTATE -> Math.abs(layer.rotation() % 90) < 1e-9 ? layer.aligned() : layer;
        };
    }
    //endregion

    //region Painting
    static void paint(Graphics2D g2d, Kind kind, SpriteLayer layer, double originX, double originY, double cell, String hovered, String active) {
        Stroke saved = g2d.getStroke();
        Point2D[] corners = layer.corners();
        double[] cx = new double[4], cy = new double[4];
        for (int i = 0; i < 4; i++) { cx[i] = originX + corners[i].getX() * cell; cy[i] = originY + corners[i].getY() * cell; }
        outline(g2d, cx, cy);
        double ox = originX + layer.x() * cell, oy = originY + layer.y() * cell;
        double angle = Math.toRadians(layer.rotation());
        double ux = Math.cos(angle), uy = Math.sin(angle);
        switch (kind) {
            case MOVE -> {
                arrow(g2d, ox, oy, ox + ARROW_PX, oy, color(AXIS_X, "x", hovered, active));
                arrow(g2d, ox, oy, ox, oy + ARROW_PX, color(AXIS_Y, "y", hovered, active));
                square(g2d, ox, oy, color(OUTLINE, "c", hovered, active));
            }
            case ROTATE -> {
                double radius = ARROW_PX * 0.85;
                g2d.setStroke(new BasicStroke(3.5f));
                g2d.setColor(new Color(0, 0, 0, 150));
                g2d.draw(new java.awt.geom.Ellipse2D.Double(ox - radius, oy - radius, radius * 2, radius * 2));
                g2d.setStroke(new BasicStroke(2f));
                g2d.setColor(color(RING, "ring", hovered, active));
                g2d.draw(new java.awt.geom.Ellipse2D.Double(ox - radius, oy - radius, radius * 2, radius * 2));
                square(g2d, ox, oy, OUTLINE);
                double handleX = ox + ux * radius, handleY = oy + uy * radius;
                g2d.setColor(color(RING, "ring", hovered, active));
                g2d.fill(new java.awt.geom.Ellipse2D.Double(handleX - 4, handleY - 4, 8, 8));
            }
            case SCALE -> {
                scaleHandle(g2d, ox, oy, ox + ux * ARROW_PX, oy + uy * ARROW_PX, color(AXIS_X, "x", hovered, active));
                scaleHandle(g2d, ox, oy, ox - uy * ARROW_PX, oy + ux * ARROW_PX, color(AXIS_Y, "y", hovered, active));
                square(g2d, ox, oy, color(OUTLINE, "c", hovered, active));
            }
            case RECT -> {
                Point2D[] handles = rectHandles(layer);
                String[] names = {"nw", "ne", "se", "sw", "n", "e", "s", "w"};
                for (int i = 0; i < handles.length; i++) square(g2d, originX + handles[i].getX() * cell, originY + handles[i].getY() * cell, color(OUTLINE, names[i], hovered, active));
            }
        }
        g2d.setStroke(saved);
    }
    private static Color color(Color base, String part, String hovered, String active) {
        if (part.equals(active)) return Color.WHITE;
        return part.equals(hovered) ? base.brighter() : base;
    }
    private static void outline(Graphics2D g2d, double[] x, double[] y) {
        java.awt.geom.Path2D.Double path = new java.awt.geom.Path2D.Double();
        path.moveTo(x[0], y[0]);
        for (int i = 1; i < 4; i++) path.lineTo(x[i], y[i]);
        path.closePath();
        g2d.setStroke(new BasicStroke(3f));
        g2d.setColor(new Color(0, 0, 0, 150));
        g2d.draw(path);
        g2d.setStroke(new BasicStroke(1.4f));
        g2d.setColor(new Color(255, 255, 255, 235));
        g2d.draw(path);
    }
    private static void arrow(Graphics2D g2d, double x0, double y0, double x1, double y1, Color color) {
        double angle = Math.atan2(y1 - y0, x1 - x0), head = 11;
        g2d.setStroke(new BasicStroke(4.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2d.setColor(new Color(0, 0, 0, 150));
        g2d.draw(new Line2D.Double(x0, y0, x1 - Math.cos(angle) * head * 0.6, y1 - Math.sin(angle) * head * 0.6));
        g2d.setStroke(new BasicStroke(2.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g2d.setColor(color);
        g2d.draw(new Line2D.Double(x0, y0, x1 - Math.cos(angle) * head * 0.6, y1 - Math.sin(angle) * head * 0.6));
        java.awt.geom.Path2D.Double tip = new java.awt.geom.Path2D.Double();
        tip.moveTo(x1, y1);
        tip.lineTo(x1 - Math.cos(angle - 0.45) * head, y1 - Math.sin(angle - 0.45) * head);
        tip.lineTo(x1 - Math.cos(angle + 0.45) * head, y1 - Math.sin(angle + 0.45) * head);
        tip.closePath();
        g2d.fill(tip);
    }
    private static void scaleHandle(Graphics2D g2d, double x0, double y0, double x1, double y1, Color color) {
        g2d.setStroke(new BasicStroke(2.4f));
        g2d.setColor(new Color(0, 0, 0, 150));
        g2d.draw(new Line2D.Double(x0, y0, x1, y1));
        g2d.setColor(color);
        g2d.draw(new Line2D.Double(x0, y0, x1, y1));
        square(g2d, x1, y1, color);
    }
    private static void square(Graphics2D g2d, double x, double y, Color color) {
        double half = HANDLE_PX / 2;
        g2d.setStroke(new BasicStroke(1.2f));
        g2d.setColor(color);
        g2d.fill(new java.awt.geom.Rectangle2D.Double(x - half, y - half, HANDLE_PX, HANDLE_PX));
        g2d.setColor(new Color(0, 0, 0, 200));
        g2d.draw(new java.awt.geom.Rectangle2D.Double(x - half, y - half, HANDLE_PX, HANDLE_PX));
    }
    //endregion
}