package Project.Game;

import Project.Helpers.RuntimeTexture;
import Project.TextureEditor.TextureSource;

import java.util.*;

/**Dynamic decals are stored per map cell and composited through a compact atlas at render time.*/
public final class DecalSystem {
    //region Variables
    //region Surfaces
    public static final int WALLS = 0, FLOOR = 1, CEILING = 2, FINISH = 3;
    private final Surface[] surfaces = new Surface[4];
    //endregion
    //region Tuning
    private static final double STEP_DISTANCE = 0.55, BUMP_COOLDOWN = 0.6;
    private static final long FADE_REFRESH_NANOS = 700_000_000L;
    //endregion
    //region Movement State
    private final SplittableRandom random = new SplittableRandom();
    private double stepBudget, bumpCooldown;
    private boolean leftFoot;
    private double wallIdle = 25 + 25 * Math.random(), ceilingIdle = 12 + 20 * Math.random();
    private DecalFrame cachedFrame = DecalFrame.EMPTY;
    private int[][] cachedMap;
    private int[][][] cachedMaps;
    private int cachedFloor = -1;
    private long lastFadeRefresh;
    private boolean changed = true;
    //endregion
    //endregion

    //region Constructors
    public DecalSystem(TextureSource walls, TextureSource floor, TextureSource ceiling, TextureSource finish, boolean[] enabled) {
        TextureSource[] sources = {walls, floor, ceiling, finish};
        for (int i = 0; i < 4; i++) surfaces[i] = new Surface(sources[i], i < enabled.length && enabled[i], random.split());
    }
    //endregion

    //region Access
    public TextureSource source(int surface) { return surfaces[surface]; }
    public boolean anyEnabled() {
        for (Surface surface : surfaces) if (surface.enabled) return true;
        return false;
    }
    //endregion

    //region Events
    public void update(double dt, double fromX, double fromY, double toX, double toY, double intended, double heading, boolean bumpedFinish, int[][] map, int floorIndex) {
        if (!anyEnabled() || dt <= 0) return;
        double walked = Math.hypot(toX - fromX, toY - fromY);
        if (walked > intended * 1.5 + 0.05) return;
        bumpCooldown = Math.max(0, bumpCooldown - dt);

        Surface floor = surfaces[FLOOR];
        if (floor.enabled) {
            stepBudget += walked;
            while (stepBudget >= STEP_DISTANCE) {
                stepBudget -= STEP_DISTANCE;
                leftFoot = !leftFoot;
                double side = leftFoot ? 1 : -1, sx = -Math.sin(heading) * 0.12 * side, sy = Math.cos(heading) * 0.12 * side;
                double stepX = toX + sx, stepY = toY + sy;
                queue(FLOOR, Kind.FOOTPRINT, floorIndex, stepX, stepY, fract(stepX), fract(stepY), heading);
            }
        }
        if (intended > 1e-5 && walked < intended * 0.4 && bumpCooldown <= 0) {
            bumpCooldown = BUMP_COOLDOWN;
            int hitX = clampCellX(map, fromX + Math.cos(heading) * 0.45);
            int hitY = clampCellY(map, fromY + Math.sin(heading) * 0.45);
            int hitType = cellAt(map, hitX, hitY);
            boolean finishHit = bumpedFinish && hitType == 2 && surfaces[FINISH].enabled;
            int category = finishHit ? FINISH : WALLS;
            if (surfaces[category].enabled && (hitType == 1 || finishHit)) {
                double r = random.nextDouble();
                Kind kind = finishHit ? (r < 0.6 ? Kind.SCRATCH : Kind.CHIP) : r < 0.4 ? Kind.SCRATCH : r < 0.65 ? Kind.CHIP : r < 0.85 ? Kind.CRACK : Kind.SCORCH;
                queue(category, kind, floorIndex, hitX + 0.5, hitY + 0.5, random.nextDouble(), random.nextDouble(), random.nextDouble() * Math.PI * 2);
            }
        }
        if (surfaces[WALLS].enabled && (wallIdle -= dt) <= 0) {
            wallIdle = 30 + 40 * random.nextDouble();
            int[] cell = randomCell(map, 1);
            if (cell != null) queue(WALLS, Kind.DRIP, floorIndex, cell[0] + 0.5, cell[1] + 0.5, random.nextDouble(), random.nextDouble() * 0.5, 0);
        }
        if (surfaces[CEILING].enabled && (ceilingIdle -= dt) <= 0) {
            ceilingIdle = 15 + 30 * random.nextDouble();
            int[] cell = randomCell(map, 0);
            if (cell != null) queue(CEILING, random.nextBoolean() ? Kind.DRIP : Kind.SCORCH, floorIndex, cell[0] + 0.5, cell[1] + 0.5, random.nextDouble(), random.nextDouble(), random.nextDouble() * Math.PI * 2);
        }
    }

    private void queue(int surface, Kind kind, int floor, double worldX, double worldY, double u, double v, double angle) {
        surfaces[surface].queue(new Cell(floor, (int) Math.floor(worldX), (int) Math.floor(worldY)), kind, u, v, angle);
        changed = true;
    }

    public synchronized DecalFrame frame(int[][] map, int[][][] maps, int currentFloor, long timeMs) {
        if (!anyEnabled()) {
            cachedFrame = DecalFrame.EMPTY;
            cachedMap = map;
            cachedMaps = maps;
            cachedFloor = currentFloor;
            changed = false;
            return cachedFrame;
        }
        long now = System.nanoTime();
        boolean fading = false;
        for (Surface surface : surfaces) fading |= surface.hasFadingStamps();
        if (fading && now - lastFadeRefresh >= FADE_REFRESH_NANOS) changed = true;
        if (!changed && map == cachedMap && maps == cachedMaps && currentFloor == cachedFloor) return cachedFrame;

        int[][][] layers = new int[1 + (maps == null ? 0 : maps.length)][][];
        layers[0] = map;
        if (maps != null) System.arraycopy(maps, 0, layers, 1, maps.length);
        int[] offsets = new int[layers.length];
        int cellCount = 0;
        for (int layer = 0; layer < layers.length; layer++) {
            offsets[layer] = cellCount;
            int[][] cells = layers[layer];
            if (cells != null && cells.length > 0) cellCount += cells.length * cells[0].length;
        }
        int[] slots = new int[cellCount * DecalFrame.SURFACE_COUNT];
        Arrays.fill(slots, -1);
        List<int[]> tiles = new ArrayList<>();
        RuntimeTexture[] bases = new RuntimeTexture[surfaces.length];
        for (int i = 0; i < surfaces.length; i++) bases[i] = surfaces[i].base.at(timeMs);
        for (int surface = 0; surface < surfaces.length; surface++) {
            Surface source = surfaces[surface];
            if (!source.enabled) continue;
            for (Cell cell : source.cells()) {
                int[] tile = source.overlay(cell, bases[surface], now);
                if (tile == null) continue;
                int slot = tiles.size();
                tiles.add(tile);
                for (int layer = 0; layer < layers.length; layer++) {
                    int floor = layer == 0 ? currentFloor : layer - 1;
                    if (cell.floor != floor) continue;
                    int[][] layerMap = layers[layer];
                    if (layerMap == null || cell.y < 0 || cell.y >= layerMap.length || cell.x < 0 || cell.x >= layerMap[cell.y].length) continue;
                    int width = layerMap.length == 0 ? 0 : layerMap[0].length;
                    int index = (offsets[layer] + cell.y * width + cell.x) * DecalFrame.SURFACE_COUNT + surface;
                    if (index >= 0 && index < slots.length) slots[index] = slot;
                }
            }
        }
        int[] atlas = new int[tiles.size() * DecalFrame.TILE_PIXELS];
        for (int slot = 0; slot < tiles.size(); slot++) System.arraycopy(tiles.get(slot), 0, atlas, slot * DecalFrame.TILE_PIXELS, DecalFrame.TILE_PIXELS);
        cachedFrame = new DecalFrame(slots, atlas, layers, offsets, tiles.size());
        cachedMap = map;
        cachedMaps = maps;
        cachedFloor = currentFloor;
        lastFadeRefresh = now;
        changed = false;
        return cachedFrame;
    }

    private int clampCellX(int[][] map, double x) { return map == null || map.length == 0 ? 0 : Math.clamp((int) Math.floor(x), 0, map[0].length - 1); }
    private int clampCellY(int[][] map, double y) { return map == null || map.length == 0 ? 0 : Math.clamp((int) Math.floor(y), 0, map.length - 1); }
    private static int cellAt(int[][] map, int x, int y) { return map == null || y < 0 || y >= map.length || x < 0 || x >= map[y].length ? -1 : map[y][x]; }
    private int[] randomCell(int[][] map, int wanted) {
        if (map == null || map.length == 0 || map[0].length == 0) return null;
        for (int attempt = 0; attempt < 64; attempt++) {
            int x = random.nextInt(map[0].length), y = random.nextInt(map.length);
            int type = cellAt(map, x, y);
            if (wanted == 1 ? type == 1 : type != 1 && type != 2) return new int[]{x, y};
        }
        return null;
    }
    //endregion

    //region Stamp Kinds
    private enum Kind {
        FOOTPRINT(8, 24), SCRATCH(10, 0), CRACK(4, 0), SCORCH(4, 0), DRIP(5, 0), CHIP(8, 0);
        final int cap;
        final double lifeSeconds;
        Kind(int cap, double lifeSeconds) { this.cap = cap; this.lifeSeconds = lifeSeconds; }
    }
    private record Cell(int floor, int x, int y) { }
    private record Stamp(Kind kind, double u, double v, double angle, long seed, long bornNanos) { }
    //endregion

    //region Surface
    private static final class Surface implements TextureSource {
        final TextureSource base;
        final boolean enabled;
        final SplittableRandom random;
        private final Map<Cell, List<Stamp>> stamps = new LinkedHashMap<>();
        private int[] overlay;
        private int overlayWidth, overlayHeight;
        private double alphaScale = 1;

        Surface(TextureSource base, boolean enabled, SplittableRandom random) { this.base = base; this.enabled = enabled; this.random = random; }

        synchronized void queue(Cell cell, Kind kind, double u, double v, double angle) {
            Stamp stamp = new Stamp(kind, u, v, angle, random.nextLong(), System.nanoTime());
            List<Stamp> target = stamps.computeIfAbsent(cell, ignored -> new ArrayList<>());
            if (kind == Kind.FOOTPRINT) {
                for (Stamp other : target) {
                    if (other.kind() != Kind.FOOTPRINT) continue;
                    double du = Math.abs(other.u() - u), dv = Math.abs(other.v() - v);
                    if (Math.hypot(du, dv) < 0.2) return;
                }
            }
            int count = 0;
            Cell oldestCell = null;
            Stamp oldest = null;
            for (Map.Entry<Cell, List<Stamp>> entry : stamps.entrySet()) {
                for (Stamp other : entry.getValue()) if (other.kind() == kind) {
                    count++;
                    if (oldest == null || other.bornNanos() < oldest.bornNanos()) { oldest = other; oldestCell = entry.getKey(); }
                }
            }
            if (count >= kind.cap && oldest != null) {
                List<Stamp> old = stamps.get(oldestCell);
                old.remove(oldest);
                if (old.isEmpty()) stamps.remove(oldestCell);
                target = stamps.computeIfAbsent(cell, ignored -> new ArrayList<>());
            }
            target.add(stamp);
        }

        @Override public RuntimeTexture at(long timeMs) { return base.at(timeMs); }

        synchronized List<Cell> cells() { return new ArrayList<>(stamps.keySet()); }
        synchronized boolean hasFadingStamps() {
            for (List<Stamp> list : stamps.values()) for (Stamp stamp : list) if (stamp.kind().lifeSeconds > 0) return true;
            return false;
        }

        synchronized int[] overlay(Cell cell, RuntimeTexture texture, long now) {
            List<Stamp> list = stamps.get(cell);
            if (list == null || list.isEmpty()) return null;
            Iterator<Stamp> iterator = list.iterator();
            while (iterator.hasNext()) {
                Stamp stamp = iterator.next();
                if (stamp.kind().lifeSeconds > 0 && (now - stamp.bornNanos()) / 1e9 >= stamp.kind().lifeSeconds) iterator.remove();
            }
            if (list.isEmpty()) { stamps.remove(cell); return null; }
            overlayWidth = overlayHeight = DecalFrame.TILE_SIZE;
            overlay = new int[DecalFrame.TILE_PIXELS];
            if (texture == null) texture = RuntimeTexture.empty();
            for (Stamp stamp : list) {
                double life = stamp.kind().lifeSeconds, age = (now - stamp.bornNanos()) / 1e9;
                alphaScale = life > 0 ? Math.min(1, (life - age) / (life * 0.6)) : Math.min(1, age / 0.25 + 0.2);
                paint(stamp, texture);
            }
            alphaScale = 1;
            return overlay;
        }

        //region Painting
        private void paint(Stamp stamp, RuntimeTexture texture) {
            int w = overlayWidth, h = overlayHeight, side = Math.min(w, h);
            SplittableRandom rnd = new SplittableRandom(stamp.seed());
            int avg = average(texture);
            boolean darkSurface = luma(avg) < 105;
            int dark = darkSurface ? lighten(avg, 0.3) : shade(avg, 0.4), deep = darkSurface ? shade(avg, 0.35) : shade(avg, 0.2);
            int print = darkSurface ? lighten(avg, 0.45) : shade(avg, 0.3);
            int light = lighten(avg, darkSurface ? 0.7 : 0.5), soot = darkSurface ? shade(avg, 0.4) : shade(avg, 0.25), pit = shade(avg, darkSurface ? 0.45 : 0.5);
            double cx = stamp.u() * w, cy = stamp.v() * h, thin = Math.max(0.9, side * 0.012);
            switch (stamp.kind()) {
                case FOOTPRINT -> {
                    double dx = Math.cos(stamp.angle()), dy = Math.sin(stamp.angle()), px = -dy, py = dx, size = side * 0.125;
                    blob(cx - dx * size * 0.95, cy - dy * size * 0.95, size * 0.5, size * 0.38, stamp.angle(), print, 0.6, 0.6);
                    blob(cx + dx * size * 0.45, cy + dy * size * 0.45, size * 0.78, size * 0.5, stamp.angle(), print, 0.6, 0.6);
                }
                case SCRATCH -> {
                    int lines = 1 + rnd.nextInt(3);
                    double baseAngle = rnd.nextDouble() * Math.PI;
                    for (int i = 0; i < lines; i++) {
                        double a = baseAngle + (rnd.nextDouble() - 0.5) * 0.3, len = side * (0.05 + 0.12 * rnd.nextDouble());
                        double ox = (rnd.nextDouble() - 0.5) * side * 0.05, oy = (rnd.nextDouble() - 0.5) * side * 0.05;
                        double x1 = cx + ox, y1 = cy + oy, x2 = x1 + Math.cos(a) * len, y2 = y1 + Math.sin(a) * len;
                        line(x1 + 0.9, y1 + 0.9, x2 + 0.9, y2 + 0.9, thin * 0.55, dark, 0.22);
                        line(x1, y1, x2, y2, thin * 0.55, light, 0.45);
                    }
                }
                case CRACK -> crack(cx, cy, rnd.nextDouble() * Math.PI * 2, side * (0.2 + 0.15 * rnd.nextDouble()), 3, thin * 1.1, deep, light, rnd);
                case SCORCH -> {
                    double r = side * (0.07 + 0.06 * rnd.nextDouble());
                    for (int i = 0; i < 6; i++) {
                        double a = rnd.nextDouble() * Math.PI * 2, d = r * 0.45 * rnd.nextDouble(), lobe = r * (0.45 + 0.45 * rnd.nextDouble());
                        blob(cx + Math.cos(a) * d, cy + Math.sin(a) * d, lobe, lobe * (0.7 + 0.3 * rnd.nextDouble()), rnd.nextDouble() * Math.PI, soot, 0.2, 0.05);
                    }
                    blob(cx, cy, r * 0.45, r * 0.4, 0, deep, 0.35, 0.1);
                }
                case DRIP -> {
                    double len = side * (0.25 + 0.35 * rnd.nextDouble()), sway = (rnd.nextDouble() - 0.5) * side * 0.05;
                    int steps = Math.max(4, (int) (len / 2));
                    for (int i = 0; i <= steps; i++) {
                        double t = (double) i / steps, wobble = Math.sin(t * 5 + stamp.seed()) * side * 0.004;
                        double width = Math.max(0.8, side * 0.02 * (1 - 0.6 * t));
                        blob(cx + sway * t + wobble, cy + len * t, width, width * 1.6, 0, soot, 0.2 * (1 - 0.55 * t), 0.2);
                    }
                    blob(cx + sway, cy + len, side * 0.024, side * 0.032, 0, soot, 0.34, 0.35);
                    blob(cx + sway - side * 0.008, cy + len - side * 0.008, side * 0.008, side * 0.01, 0, light, 0.25, 0.4);
                }
                case CHIP -> {
                    double r = side * (0.014 + 0.014 * rnd.nextDouble());
                    blob(cx + r * 0.3, cy + r * 0.3, r * 1.5, r * 1.5, 0, light, 0.22, 0.5);
                    blob(cx, cy, r, r * 0.9, rnd.nextDouble() * Math.PI, pit, 0.6, 0.45);
                }
            }
        }
        private void crack(double x, double y, double angle, double length, int depth, double width, int core, int edge, SplittableRandom rnd) {
            double step = Math.max(2, length / 14);
            double thicknessScale = 1;
            for (double travelled = 0; travelled < length; travelled += step) {
                angle += (rnd.nextDouble() - 0.5) * 0.9;
                double nx = x + Math.cos(angle) * step, ny = y + Math.sin(angle) * step;
                double taper = 1 - travelled / length * 0.7;
                line(x + 1, y + 1, nx + 1, ny + 1, width * taper, edge, 0.28);
                line(x, y, nx, ny, width * taper * thicknessScale, core, 0.85);
                if (depth > 0 && rnd.nextDouble() < 0.16) crack(nx, ny, angle + (rnd.nextBoolean() ? 0.8 : -0.8), (length - travelled) * 0.55, depth - 1, width * 0.8, core, edge, rnd);
                x = nx; y = ny;
            }
        }
        private void blob(double cx, double cy, double rx, double ry, double angle, int color, double alpha, double hardness) {
            double reach = Math.max(rx, ry) + 1;
            double cos = Math.cos(angle), sin = Math.sin(angle);
            for (int y = (int) Math.floor(cy - reach); y <= (int) Math.ceil(cy + reach); y++)
                for (int x = (int) Math.floor(cx - reach); x <= (int) Math.ceil(cx + reach); x++) {
                    double dx = x + 0.5 - cx, dy = y + 0.5 - cy;
                    double lx = (dx * cos + dy * sin) / Math.max(0.5, rx), ly = (-dx * sin + dy * cos) / Math.max(0.5, ry);
                    double d = Math.hypot(lx, ly);
                    if (d >= 1) continue;
                    double fall = d <= hardness ? 1 : 1 - (d - hardness) / (1 - hardness + 1e-9);
                    plot(x, y, color, alpha * fall * fall * (3 - 2 * fall));
                }
        }
        private void line(double x1, double y1, double x2, double y2, double width, int color, double alpha) {
            double dx = x2 - x1, dy = y2 - y1, length = Math.hypot(dx, dy);
            int steps = Math.max(1, (int) Math.ceil(length * 2));
            double radius = Math.max(0.6, width / 2);
            for (int i = 0; i <= steps; i++) {
                double t = (double) i / steps, px = x1 + dx * t, py = y1 + dy * t;
                for (int y = (int) Math.floor(py - radius); y <= (int) Math.ceil(py + radius); y++)
                    for (int x = (int) Math.floor(px - radius); x <= (int) Math.ceil(px + radius); x++) {
                        double d = Math.hypot(x + 0.5 - px, y + 0.5 - py);
                        if (d <= radius) plot(x, y, color, alpha * (1 - 0.5 * d / radius));
                    }
            }
        }
        private void plot(int x, int y, int color, double alpha) {
            if (alpha * alphaScale <= 0.003) return;
            x = Math.floorMod(x, overlayWidth);
            y = Math.floorMod(y, overlayHeight);
            int index = y * overlayWidth + x, old = overlay[index];
            double a0 = (old >>> 24) / 255.0, a1 = Math.min(1, alpha * alphaScale), out = a1 + a0 * (1 - a1);
            if (out <= 0) return;
            int r = mixChannel((old >> 16) & 255, a0, (color >> 16) & 255, a1, out);
            int g = mixChannel((old >> 8) & 255, a0, (color >> 8) & 255, a1, out);
            int b = mixChannel(old & 255, a0, color & 255, a1, out);
            overlay[index] = ((int) Math.round(out * 255) << 24) | (r << 16) | (g << 8) | b;
        }
        private static int mixChannel(int c0, double a0, int c1, double a1, double out) { return Math.clamp(Math.round((c1 * a1 + c0 * a0 * (1 - a1)) / out), 0, 255); }
        //endregion

        //region Colors
        private static int average(RuntimeTexture texture) {
            int[] px = texture.pixels();
            if (px.length == 0) return 0x808080;
            long r = 0, g = 0, b = 0;
            int samples = Math.min(256, px.length), stride = Math.max(1, px.length / samples), count = 0;
            for (int i = 0; i < px.length; i += stride) { r += (px[i] >> 16) & 255; g += (px[i] >> 8) & 255; b += px[i] & 255; count++; }
            return (int) (r / count) << 16 | (int) (g / count) << 8 | (int) (b / count);
        }
        private static double luma(int c) { return 0.299 * ((c >> 16) & 255) + 0.587 * ((c >> 8) & 255) + 0.114 * (c & 255); }
        private static int shade(int c, double k) { return ((int) (((c >> 16) & 255) * k) << 16) | ((int) (((c >> 8) & 255) * k) << 8) | (int) ((c & 255) * k); }
        private static int lighten(int c, double t) {
            int r = (int) (((c >> 16) & 255) + (255 - ((c >> 16) & 255)) * t), g = (int) (((c >> 8) & 255) + (255 - ((c >> 8) & 255)) * t), b = (int) ((c & 255) + (255 - (c & 255)) * t);
            return (r << 16) | (g << 8) | b;
        }
        //endregion
    }
    //endregion

    //region Helpers
    private static double fract(double x) { return x - Math.floor(x); }
    //endregion
}