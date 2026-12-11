package Project.Game;

import java.util.IdentityHashMap;

public final class DecalFrame {
    public static final int TILE_SIZE = 128;
    public static final int TILE_PIXELS = TILE_SIZE * TILE_SIZE;
    public static final int SURFACE_COUNT = 4;
    public static final DecalFrame EMPTY = new DecalFrame(new int[0], new int[0], new int[0][][], new int[0], 0);

    private final int[] surfaceSlots;
    private final int[] atlas;
    private final int[][][] layers;
    private final int[] offsets;
    private final int atlasSlotCount;
    private final IdentityHashMap<int[][], Integer> layerIndices = new IdentityHashMap<>();

    DecalFrame(int[] surfaceSlots, int[] atlas, int[][][] layers, int[] offsets, int atlasSlotCount) {
        this.surfaceSlots = surfaceSlots;
        this.atlas = atlas;
        this.layers = layers;
        this.offsets = offsets;
        this.atlasSlotCount = atlasSlotCount;
        for (int layer = 0; layer < layers.length; layer++) layerIndices.putIfAbsent(layers[layer], layer);
    }

    public int[] surfaceSlots() { return surfaceSlots; }
    public int[] atlas() { return atlas; }
    public int atlasSlotCount() { return atlasSlotCount; }

    public int slot(int[][] map, int x, int y, int surface) {
        Integer layer = layerIndices.get(map);
        if (layer == null || layer < 0 || layer >= layers.length || surface < 0 || surface >= SURFACE_COUNT) return -1;
        int[][] cells = layers[layer];
        if (cells == null || y < 0 || y >= cells.length || x < 0 || x >= cells[y].length) return -1;
        int index = (offsets[layer] + y * (cells.length == 0 ? 0 : cells[0].length) + x) * SURFACE_COUNT + surface;
        return index >= 0 && index < surfaceSlots.length ? surfaceSlots[index] : -1;
    }
    public static int apply(int color, int[] atlas, int slot, double u, double v) {
        if (atlas == null || slot < 0 || !Double.isFinite(u) || !Double.isFinite(v)) return color;
        long offset = (long) slot * TILE_PIXELS;
        if (offset < 0 || offset + TILE_PIXELS > atlas.length) return color;
        int x = Math.clamp((int) (fract(u) * TILE_SIZE), 0, TILE_SIZE - 1);
        int y = Math.clamp((int) (fract(v) * TILE_SIZE), 0, TILE_SIZE - 1);
        int overlay = atlas[(int) offset + y * TILE_SIZE + x];
        int alpha = overlay >>> 24;
        if (alpha == 0) return color;
        int r = ((color >> 16) & 255) + ((((overlay >> 16) & 255) - ((color >> 16) & 255)) * alpha) / 255;
        int g = ((color >> 8) & 255) + ((((overlay >> 8) & 255) - ((color >> 8) & 255)) * alpha) / 255;
        int b = (color & 255) + (((overlay & 255) - (color & 255)) * alpha) / 255;
        return (r << 16) | (g << 8) | b;
    }

    public int apply(int color, int[][] map, int cellX, int cellY, int surface, double u, double v) { return apply(color, atlas, slot(map, cellX, cellY, surface), u, v); }
    public int applyAt(int color, int[][] map, int surface, double worldX, double worldY, double u, double v) {
        return apply(color, map, (int) Math.floor(worldX), (int) Math.floor(worldY), surface, u, v);
    }
    public int applyWall(int color, int[][] map, int surface, double worldX, double worldY, double dirX, double dirY, double u, double v) {
        int cellX = (int) Math.floor(worldX + dirX * 0.001);
        int cellY = (int) Math.floor(worldY + dirY * 0.001);
        return apply(color, map, cellX, cellY, surface, u, v);
    }
    private static double fract(double value) { return value - Math.floor(value); }
}