package Project.Game;

import Project.Helpers.Settings;

public final class Fov {
    //region Variables
    public static final int MIN = 40, MAX = 110, DEFAULT = 60;
    private static final String KEY = "fov.degrees";
    private static final double HYPERBOLIC_BASE_TAN = Math.tan(Math.toRadians(140.0) / 2.0), DEFAULT_TAN = Math.tan(Math.toRadians(DEFAULT) / 2.0);
    private static volatile int degrees = Math.clamp(Settings.getInt(KEY, DEFAULT), MIN, MAX);
    private static volatile double tanHalf = Math.tan(Math.toRadians(degrees) / 2.0), zoom = DEFAULT_TAN / tanHalf, hyperbolicPlane = HYPERBOLIC_BASE_TAN / zoom;
    //endregion
    private Fov() { }
    public static int degrees() { return degrees; }
    public static double halfRadians() { return Math.toRadians(degrees) / 2.0; }
    public static double tanHalf() { return tanHalf; }
    public static double zoom() { return zoom; }
    public static double hyperbolicPlaneLength() { return hyperbolicPlane; }

    public static void set(int value) {
        degrees = Math.clamp(value, MIN, MAX);
        double tan = Math.tan(Math.toRadians(degrees) / 2.0);
        zoom = DEFAULT_TAN / tan;
        hyperbolicPlane = HYPERBOLIC_BASE_TAN / zoom;
        tanHalf = tan;
        Settings.set(KEY, String.valueOf(degrees));
    }
}