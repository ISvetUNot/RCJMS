package Project.TextureCreator;

import Project.CreatorKit.*;

import java.util.*;

public final class TexNodes {
    //region Variables
    //region Category Names
    public static final String CAT_IN = "txin", CAT_MATH = "txmath", CAT_LOGIC = "txlogic", CAT_UV = "txuv", CAT_PATTERN = "txpat",
            CAT_SHAPE = "txshape", CAT_LAYER = "txlayer", CAT_FX = "txfx", CAT_ANIM = "txanim", CAT_COLOR = "txcol", CAT_OUT = "txout";
    public static final String OUTPUT = "tx.output";
    //endregion
    //region Constants
    private static final double BIG = 1e6;
    //endregion
    //region Install State
    private static boolean installed;
    private static final List<String> IDS = new ArrayList<>();
    //endregion
    //endregion

    //region Constructors
    private TexNodes() {}
    //endregion

    //region Lookup
    public static List<String> categories() { return List.of(CAT_IN, CAT_MATH, CAT_LOGIC, CAT_UV, CAT_PATTERN, CAT_SHAPE, CAT_LAYER, CAT_FX, CAT_ANIM, CAT_COLOR, CAT_OUT); }
    public static List<String> ids() { install(); return List.copyOf(IDS); }
    public static List<NodeKind> kinds() {
        install();
        List<NodeKind> out = new ArrayList<>();
        for (String id : IDS) {
            NodeKind nodeKind = Nodes.find(id);
            if (nodeKind != null) out.add(nodeKind);
        }
        return out;
    }
    //endregion

    //region Setup
    public static synchronized void install() {
        if (installed) return;
        installed = true;

        // ---- inputs ----
        def("tx.uv", CAT_IN, "", "u:f;v:f");
        def("tx.pixel", CAT_IN, "", "x:f;y:f");
        def("tx.size", CAT_IN, "", "w:f;h:f");
        def("tx.time", CAT_IN, "", "t:f", Param.num("speed", 1, -BIG, BIG));
        def("tx.frame", CAT_IN, "", "index:f;phase:f", Param.num("fps", 12, 0, BIG), Param.whole("count", 8, 1, 100000));
        def("tx.runSeed", CAT_IN, "", "v:f", Param.whole("salt", 0, 0, 999999));
        def("tx.number", CAT_IN, "", "v:f", Param.num("value", 0, -BIG, BIG));
        def("tx.color", CAT_IN, "", "c:c", Param.color("color", "#FFFFFF"));
        def("tx.bool", CAT_IN, "", "b:b", Param.choice("value", "true", "true", "false"));

        // ---- math ----
        for (String id : List.of("add", "sub", "mul", "div", "mod", "pow", "min", "max", "atan2"))
            def("tx." + id, CAT_MATH, "a:f=0;b:f=" + (id.equals("mul") || id.equals("div") || id.equals("pow") ? "1" : "0"), "out:f");
        for (String id : List.of("abs", "neg", "sign", "floor", "ceil", "fract", "round", "sqrt", "sin", "cos", "tan", "exp", "log", "sat"))
            def("tx." + id, CAT_MATH, "a:f=0", "out:f");
        def("tx.clamp", CAT_MATH, "a:f=0;lo:f=0;hi:f=1", "out:f");
        def("tx.mix", CAT_MATH, "a:f=0;b:f=1;t:f=0.5", "out:f");
        def("tx.step", CAT_MATH, "a:f=0;edge:f=0.5", "out:f");
        def("tx.smoothstep", CAT_MATH, "a:f=0;lo:f=0;hi:f=1", "out:f");
        def("tx.remap", CAT_MATH, "a:f=0;inLo:f=0;inHi:f=1;outLo:f=0;outHi:f=1", "out:f");
        def("tx.quantize", CAT_MATH, "a:f=0;steps:f=4@1..1000", "out:f");

        // ---- logic ----
        for (String id : List.of("gt", "lt")) def("tx." + id, CAT_LOGIC, "a:f=0;b:f=0", "out:b");
        def("tx.equal", CAT_LOGIC, "a:f=0;b:f=0;tolerance:f=0.001@0..1000000", "out:b");
        def("tx.and", CAT_LOGIC, "a:b=false;b:b=false", "out:b");
        def("tx.or", CAT_LOGIC, "a:b=false;b:b=false", "out:b");
        def("tx.not", CAT_LOGIC, "a:b=false", "out:b");
        def("tx.select", CAT_LOGIC, "cond:b=false;a:f=0;b:f=1", "out:f");
        def("tx.selectColor", CAT_LOGIC, "cond:b=false;a:c=#000000;b:c=#FFFFFF", "out:c");
        def("tx.fromBool", CAT_LOGIC, "a:b=false", "out:f");

        // ---- coordinates ----
        def("tx.translate", CAT_UV, "u:f=0;v:f=0;dx:f=0;dy:f=0", "u:f;v:f");
        def("tx.scale", CAT_UV, "u:f=0;v:f=0;sx:f=1;sy:f=1;cx:f=0.5;cy:f=0.5", "u:f;v:f");
        def("tx.rotate", CAT_UV, "u:f=0;v:f=0;angle:f=0;cx:f=0.5;cy:f=0.5", "u:f;v:f");
        def("tx.tile", CAT_UV, "u:f=0;v:f=0;nx:f=2@0.0001..100000;ny:f=2@0.0001..100000", "u:f;v:f;ix:f;iy:f");
        def("tx.polar", CAT_UV, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5", "radius:f;angle:f");
        def("tx.mirror", CAT_UV, "u:f=0;v:f=0", "u:f;v:f");
        def("tx.warp", CAT_UV, "u:f=0;v:f=0;wx:f=0;wy:f=0;amount:f=0.1", "u:f;v:f");
        def("tx.swirl", CAT_UV, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;strength:f=1", "u:f;v:f");
        def("tx.pixelate", CAT_UV, "u:f=0;v:f=0;nx:f=16@1..100000;ny:f=16@1..100000", "u:f;v:f");

        // ---- patterns ----
        def("tx.valueNoise", CAT_PATTERN, "u:f=0;v:f=0", "out:f", Param.whole("scale", 8, 1, 512), Param.whole("seed", 1, 0, 999999));
        def("tx.perlin", CAT_PATTERN, "u:f=0;v:f=0", "out:f", Param.whole("scale", 8, 1, 512), Param.whole("seed", 1, 0, 999999));
        def("tx.fbm", CAT_PATTERN, "u:f=0;v:f=0", "out:f", Param.whole("scale", 4, 1, 512), Param.whole("octaves", 5, 1, 8),
                Param.num("gain", 0.5, 0.05, 1), Param.whole("lacunarity", 2, 2, 4), Param.whole("seed", 1, 0, 999999),
                Param.choice("mode", "txFbm", "txFbm", "txRidged", "txTurbulence"));
        def("tx.worley", CAT_PATTERN, "u:f=0;v:f=0", "f1:f;f2:f;id:f", Param.whole("scale", 6, 1, 512), Param.whole("seed", 1, 0, 999999),
                Param.num("jitter", 1, 0, 1));
        def("tx.white", CAT_PATTERN, "u:f=0;v:f=0", "out:f", Param.whole("cells", 64, 1, 4096), Param.whole("seed", 1, 0, 999999),
                Param.choice("perRun", "txNo", "txNo", "txYes"));
        def("tx.checker", CAT_PATTERN, "u:f=0;v:f=0;nx:f=8@1..100000;ny:f=8@1..100000", "out:f");
        def("tx.stripes", CAT_PATTERN, "u:f=0;v:f=0;count:f=8@1..100000;angle:f=0;duty:f=0.5@0..1", "out:f");
        def("tx.bricks", CAT_PATTERN, "u:f=0;v:f=0;cols:f=4@1..1000;rows:f=8@1..1000;mortar:f=0.08@0..0.9;offset:f=0.5@0..1", "mask:f;id:f;edge:f");
        def("tx.grid", CAT_PATTERN, "u:f=0;v:f=0;cells:f=8@1..100000;line:f=0.08@0..1", "out:f");
        def("tx.rings", CAT_PATTERN, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;freq:f=6", "out:f");
        def("tx.gradient", CAT_PATTERN, "u:f=0;v:f=0;angle:f=0", "out:f");
        def("tx.radial", CAT_PATTERN, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;radius:f=0.5@0.0001..1000000", "out:f");

        // ---- shapes ----
        def("tx.circle", CAT_SHAPE, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;r:f=0.25@0..1000000;soft:f=0.01@0..1000000", "out:f");
        def("tx.box", CAT_SHAPE, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;w:f=0.4@0..1000000;h:f=0.3@0..1000000;soft:f=0.01@0..1000000", "out:f");
        def("tx.ring", CAT_SHAPE, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;r:f=0.3@0..1000000;thick:f=0.05@0..1000000;soft:f=0.01@0..1000000", "out:f");
        def("tx.polygon", CAT_SHAPE, "u:f=0;v:f=0;cx:f=0.5;cy:f=0.5;r:f=0.3@0..1000000;rot:f=0;soft:f=0.01@0..1000000", "out:f", Param.whole("sides", 5, 3, 64));
        def("tx.line", CAT_SHAPE, "u:f=0;v:f=0;x1:f=0.1;y1:f=0.1;x2:f=0.9;y2:f=0.9;width:f=0.04@0..1000000;soft:f=0.01@0..1000000", "out:f");

        // ---- images and layers (a port ending in ? has no value of its own: left unlinked, it follows the pixel) ----
        def("tx.image", CAT_LAYER, "u:f?;v:f?", "color:c;alpha:f", Param.whole("image", 1, 0, 9999),
                Param.choice("filter", "txNearest", "txNearest", "txBilinear"), Param.choice("wrap", "txRepeat", "txRepeat", "txClamp", "txMirror", "txEmpty"));
        def("tx.sprite", CAT_LAYER, "u:f?;v:f?;x:f=0;y:f=0;angle:f=0;sx:f=1@-1000..1000;sy:f=1@-1000..1000", "color:c;alpha:f",
                Param.whole("image", 1, 0, 9999), Param.choice("snap", "txYes", "txNo", "txYes"));
        def("tx.blend", CAT_LAYER, "base:c=#808080;top:c=#FFFFFF;opacity:f=1@0..1;mask:f=1@0..1", "out:c",
                Param.choice("mode", "tbNormal", "tbNormal", "tbMultiply", "tbScreen", "tbOverlay", "tbAdd", "tbSubtract", "tbDifference",
                        "tbDarken", "tbLighten", "tbSoftLight", "tbHardLight", "tbDodge", "tbBurn"));

        // ---- filters: they look at the picture of the node on their input at other places ----
        def("tx.sample", CAT_FX, "src:c=#808080;u:f?;v:f?", "out:c");
        def("tx.sampleF", CAT_FX, "src:f=0;u:f?;v:f?", "out:f");
        def("tx.blur", CAT_FX, "src:c=#808080;u:f?;v:f?;radius:f=2@0..512", "out:c", Param.choice("quality", "txMedium", "txLow", "txMedium", "txHigh"));
        def("tx.sharpen", CAT_FX, "src:c=#808080;u:f?;v:f?;amount:f=1@0..10;radius:f=1@0..64", "out:c");
        def("tx.edges", CAT_FX, "src:c=#808080;u:f?;v:f?;strength:f=2@0..100;radius:f=1@0..64", "out:f");
        def("tx.emboss", CAT_FX, "src:c=#808080;u:f?;v:f?;strength:f=2@0..100;radius:f=1@0..64;angle:f=45", "out:c");
        def("tx.normalMap", CAT_FX, "src:f=0;u:f?;v:f?;strength:f=2@0..100;radius:f=1@0..64", "out:c");
        def("tx.levels", CAT_FX, "c:c=#808080;inLo:f=0@0..1;inHi:f=1@0..1;gamma:f=1@0.01..10;outLo:f=0@0..1;outHi:f=1@0..1", "out:c");
        def("tx.colorKey", CAT_FX, "c:c=#808080;key:c=#00FF00;tolerance:f=0.25@0..2;softness:f=0.1@0..2", "out:f");
        def("tx.dither", CAT_FX, "v:f=0.5;levels:f=4@2..256", "out:f");

        // ---- animation and randomness ----
        def("tx.saw", CAT_ANIM, "t:f=0;period:f=1@0.0001..1000000", "out:f");
        def("tx.tri", CAT_ANIM, "t:f=0;period:f=1@0.0001..1000000", "out:f");
        def("tx.sine", CAT_ANIM, "t:f=0;period:f=1@0.0001..1000000;lo:f=0;hi:f=1", "out:f");
        def("tx.square", CAT_ANIM, "t:f=0;period:f=1@0.0001..1000000;duty:f=0.5@0..1", "out:f");
        def("tx.ease", CAT_ANIM, "a:f=0", "out:f");
        def("tx.randomTime", CAT_ANIM, "", "out:f", Param.num("period", 1, 0.001, BIG), Param.whole("seed", 1, 0, 999999),
                Param.choice("blend", "txHold", "txHold", "txLerp", "txEase"), Param.choice("perRun", "txYes", "txNo", "txYes"));
        def("tx.frameRandom", CAT_ANIM, "", "out:f", Param.num("fps", 12, 0.01, BIG), Param.whole("seed", 1, 0, 999999),
                Param.choice("perRun", "txYes", "txNo", "txYes"));
        def("tx.flicker", CAT_ANIM, "", "out:f", Param.num("speed", 8, 0, BIG), Param.num("amount", 0.3, 0, 1), Param.whole("seed", 1, 0, 999999));
        def("tx.timeSwitch", CAT_ANIM, "a:c=#C0392B;b:c=#F1C40F;c:c=#27AE60;d:c=#2980B9", "out:c",
                Param.num("period", 1, 0.001, BIG), Param.num("fade", 0.3, 0, 1));
        def("tx.randomSwitch", CAT_ANIM, "a:c=#C0392B;b:c=#F1C40F;c:c=#27AE60;d:c=#2980B9", "out:c",
                Param.num("period", 1, 0.001, BIG), Param.num("fade", 0.3, 0, 1), Param.whole("seed", 1, 0, 999999),
                Param.choice("perRun", "txYes", "txNo", "txYes"));

        // ---- color ----
        def("tx.rgb", CAT_COLOR, "r:f=1@0..1;g:f=1@0..1;b:f=1@0..1", "out:c");
        def("tx.hsv", CAT_COLOR, "h:f=0;s:f=1@0..1;v:f=1@0..1", "out:c");
        def("tx.split", CAT_COLOR, "c:c=#FFFFFF", "r:f;g:f;b:f");
        def("tx.gray", CAT_COLOR, "v:f=0.5@0..1", "out:c");
        def("tx.luma", CAT_COLOR, "c:c=#FFFFFF", "out:f");
        def("tx.mixColor", CAT_COLOR, "a:c=#000000;b:c=#FFFFFF;t:f=0.5@0..1", "out:c");
        def("tx.ramp3", CAT_COLOR, "t:f=0.5;c0:c=#1B1B2F;c1:c=#C0392B;c2:c=#F9E79F;mid:f=0.5@0.01..0.99", "out:c");
        def("tx.ramp4", CAT_COLOR, "t:f=0.5;c0:c=#000000;c1:c=#5D4037;c2:c=#D7A86E;c3:c=#FFFFFF", "out:c");
        def("tx.brightness", CAT_COLOR, "c:c=#FFFFFF;k:f=1@0..1000000", "out:c");
        def("tx.contrast", CAT_COLOR, "c:c=#FFFFFF;amount:f=1.2@0..1000000", "out:c");
        def("tx.invert", CAT_COLOR, "c:c=#FFFFFF", "out:c");
        def("tx.multiply", CAT_COLOR, "a:c=#FFFFFF;b:c=#FFFFFF", "out:c");
        def("tx.addColor", CAT_COLOR, "a:c=#000000;b:c=#000000", "out:c");
        def("tx.screen", CAT_COLOR, "a:c=#000000;b:c=#000000", "out:c");
        def("tx.overlay", CAT_COLOR, "a:c=#808080;b:c=#808080", "out:c");
        def("tx.hueShift", CAT_COLOR, "c:c=#FF0000;amount:f=0.1", "out:c");
        def("tx.saturation", CAT_COLOR, "c:c=#FFFFFF;amount:f=1@0..1000000", "out:c");
        def("tx.posterize", CAT_COLOR, "c:c=#FFFFFF;levels:f=4@2..256", "out:c");

        // ---- output ----
        def("tx.output", CAT_OUT, "color:c=#808080", "");
    }
    //endregion

    //region Builders
    private static void def(String id, String category, String inputs, String outputs, Param... extra) {
        List<Port> in = new ArrayList<>();
        List<Param> params = new ArrayList<>();
        if (!inputs.isEmpty()) {
            for (String token : inputs.split(";")) {
                String[] range = token.split("@");
                String[] pieces = range[0].split("=", 2);
                String[] head = pieces[0].split(":");
                String name = head[0];
                boolean bare = head[1].endsWith("?");
                DataType type = typeOf(bare ? head[1].substring(0, head[1].length() - 1) : head[1]);
                String value = pieces.length > 1 ? pieces[1] : "";
                in.add(new Port(name, type));
                if (bare) continue;
                switch (type) {
                    case FLOAT -> {
                        double lo = -BIG, hi = BIG;
                        if (range.length > 1) {
                            String[] bounds = range[1].split("\\.\\.");
                            lo = Double.parseDouble(bounds[0]);
                            hi = Double.parseDouble(bounds[1]);
                        }
                        params.add(Param.num(name, value.isEmpty() ? 0 : Double.parseDouble(value), lo, hi));
                    }
                    case BOOL -> params.add(Param.choice(name, value.isEmpty() ? "false" : value, "false", "true"));
                    case COLOR -> params.add(Param.color(name, value.isEmpty() ? "#FFFFFF" : value));
                    default -> throw new IllegalArgumentException("bad input type " + token);
                }
            }
        }
        params.addAll(Arrays.asList(extra));
        List<Port> out = new ArrayList<>();
        if (!outputs.isEmpty()) for (String token : outputs.split(";")) {
            String[] pieces = token.split(":");
            out.add(new Port(pieces[0], typeOf(pieces[1])));
        }
        IDS.add(id);
        Nodes.registerTexture(new NodeKind(id, category, in, out, params, _ -> { }));
    }
    private static DataType typeOf(String letter) {
        return switch (letter) {
            case "f" -> DataType.FLOAT;
            case "b" -> DataType.BOOL;
            case "c" -> DataType.COLOR;
            default -> throw new IllegalArgumentException("bad type " + letter);
        };
    }
    //endregion
}