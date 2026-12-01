package Project.Filters;

/** Negative colors. */
public final class Invert implements Filter {
    //region Identity
    @Override public String id() { return "invert"; }
    @Override public String nameKey() { return "filter.name.invert"; }
    @Override public int order() { return 5; }
    //endregion

    @Override public boolean rowIndependent() { return true; }
    @Override public void apply(int[] pixels, int width, int height, double time) { applyRows(pixels, width, height, time, 0, height); }
    @Override public void applyRows(int[] pixels, int width, int height, double time, int fromRow, int toRow) { for (int i = fromRow * width, end = toRow * width; i < end; i++) pixels[i] = 0xFFFFFF - (pixels[i] & 0xFFFFFF); }
}