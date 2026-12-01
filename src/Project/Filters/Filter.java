package Project.Filters;

public interface Filter {
    String id();
    String nameKey();
    int order();
    void apply(int[] pixels, int width, int height, double time);
    default boolean rowIndependent() { return false; }
    default void prepare(int[] pixels, int width, int height, double time) { }
    default void applyRows(int[] pixels, int width, int height, double time, int fromRow, int toRow) { apply(pixels, width, height, time); }
}