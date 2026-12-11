package Project.TextureCreator;

import Project.CreatorKit.*;

import java.util.*;
import java.util.function.Supplier;

public final class TexPresets {
    //region Variables
    public record Preset(String id, Supplier<TexDoc> make) { }
    private static final List<Preset> ALL = List.of(
            new Preset("blank", TexPresets::blank),
            new Preset("bricks", TexPresets::bricks),
            new Preset("stone", TexPresets::stone),
            new Preset("wood", TexPresets::wood),
            new Preset("rust", TexPresets::rust),
            new Preset("lava", TexPresets::lava),
            new Preset("water", TexPresets::water),
            new Preset("plasma", TexPresets::plasma),
            new Preset("randomTiles", TexPresets::randomTiles),
            new Preset("timeColors", TexPresets::timeColors),
            new Preset("flickerLamp", TexPresets::flickerLamp),
            new Preset("embossed", TexPresets::embossed),
            new Preset("layers", TexPresets::layers),
            new Preset("normalMap", TexPresets::normalMap));
    //endregion

    //region Access
    public static List<Preset> all() { TexNodes.install(); return ALL; }
    //endregion

    //region Builder
    private static final class B {
        final TexDoc doc = new TexDoc();
        B(String id, int size) { doc.id = id; doc.name = id; doc.width = size; doc.height = size; }
        int n(String kind, String... params) {
            NodeInst node = doc.graph.add(kind, 0, 0, 0);
            for (String p : params) { int i = p.indexOf('='); node.params.put(p.substring(0, i), p.substring(i + 1)); }
            return node.id;
        }
        int image(String name, java.awt.image.BufferedImage picture) {
            TexImage image = TexImage.from(doc.nextImageId++, name, picture);
            doc.images.add(image);
            return image.id();
        }
        void l(int from, String fromPort, int to, String toPort) { doc.graph.setLink(new Link(from, fromPort, to, toPort)); }
        TexDoc done(int colorNode, String colorPort) {
            int out = n("tx.output");
            l(colorNode, colorPort, out, "color");
            doc.graph.nodes.forEach(x -> { });
            Project.ThemeCreator.ThemeLayout.arrange(doc.graph);
            return doc;
        }
    }
    //endregion

    //region Presets
    private static TexDoc blank() {
        B b = new B("blank", 64);
        int uv = b.n("tx.uv"), noise = b.n("tx.fbm", "scale=4");
        b.l(uv, "u", noise, "u"); b.l(uv, "v", noise, "v");
        int ramp = b.n("tx.ramp4", "c1=#5D4037", "c2=#D7A86E");
        b.l(noise, "out", ramp, "t");
        return b.done(ramp, "out");
    }
    private static TexDoc bricks() {
        B b = new B("bricks", 128);
        int uv = b.n("tx.uv"), br = b.n("tx.bricks", "cols=4", "rows=8", "mortar=0.1");
        b.l(uv, "u", br, "u"); b.l(uv, "v", br, "v");
        int noise = b.n("tx.fbm", "scale=16", "octaves=4", "seed=3");
        b.l(uv, "u", noise, "u"); b.l(uv, "v", noise, "v");
        int tone = b.n("tx.mix", "a=0.55", "b=1.0");
        b.l(br, "id", tone, "t");
        int shade = b.n("tx.mul");
        b.l(tone, "out", shade, "a"); b.l(noise, "out", shade, "b");
        int brickColor = b.n("tx.ramp3", "c0=#3B1A12", "c1=#9A4A32", "c2=#D08B63", "mid=0.5");
        b.l(shade, "out", brickColor, "t");
        int mortar = b.n("tx.color", "color=#8C8579");
        int pick = b.n("tx.selectColor");
        int cond = b.n("tx.gt", "b=0.5");
        b.l(br, "mask", cond, "a");
        b.l(cond, "out", pick, "cond"); b.l(brickColor, "out", pick, "a"); b.l(mortar, "c", pick, "b");
        return b.done(pick, "out");
    }
    private static TexDoc stone() {
        B b = new B("stone", 128);
        int uv = b.n("tx.uv"), w = b.n("tx.worley", "scale=5");
        b.l(uv, "u", w, "u"); b.l(uv, "v", w, "v");
        int n = b.n("tx.fbm", "scale=8", "octaves=5");
        b.l(uv, "u", n, "u"); b.l(uv, "v", n, "v");
        int edge = b.n("tx.sub"); b.l(w, "f2", edge, "a"); b.l(w, "f1", edge, "b");
        int cracks = b.n("tx.smoothstep", "lo=0.02", "hi=0.12"); b.l(edge, "out", cracks, "a");
        int tone = b.n("tx.mix", "a=0.5", "b=0.9"); b.l(w, "id", tone, "t");
        int mixed = b.n("tx.mul"); b.l(tone, "out", mixed, "a"); b.l(n, "out", mixed, "b");
        int gain = b.n("tx.mul", "b=1.4"); b.l(mixed, "out", gain, "a");
        int base = b.n("tx.ramp3", "c0=#2B2B2E", "c1=#6E6E70", "c2=#B5B2AB"); b.l(gain, "out", base, "t");
        int dark = b.n("tx.brightness", "k=0.45"); b.l(base, "out", dark, "c");
        int fin = b.n("tx.mixColor"); b.l(dark, "out", fin, "a"); b.l(base, "out", fin, "b"); b.l(cracks, "out", fin, "t");
        return b.done(fin, "out");
    }
    private static TexDoc wood() {
        B b = new B("wood", 128);
        int uv = b.n("tx.uv");
        int warp = b.n("tx.fbm", "scale=3", "octaves=4", "seed=5"); b.l(uv, "u", warp, "u"); b.l(uv, "v", warp, "v");
        int sx = b.n("tx.scale", "sx=1", "sy=0.1"); b.l(uv, "u", sx, "u"); b.l(uv, "v", sx, "v");
        int wp = b.n("tx.warp", "amount=0.5"); b.l(sx, "u", wp, "u"); b.l(sx, "v", wp, "v"); b.l(warp, "out", wp, "wx"); b.l(warp, "out", wp, "wy");
        int rings = b.n("tx.rings", "freq=8", "cx=0", "cy=0.5"); b.l(wp, "u", rings, "u"); b.l(wp, "v", rings, "v");
        int grain = b.n("tx.valueNoise", "scale=64", "seed=9"); b.l(uv, "u", grain, "u"); b.l(uv, "v", grain, "v");
        int sum = b.n("tx.mix", "a=0", "b=0", "t=0.15"); b.l(rings, "out", sum, "a"); b.l(grain, "out", sum, "b");
        int col = b.n("tx.ramp3", "c0=#4A2B14", "c1=#8B5A2B", "c2=#C99A5B"); b.l(sum, "out", col, "t");
        return b.done(col, "out");
    }
    private static TexDoc rust() {
        B b = new B("rust", 128);
        int uv = b.n("tx.uv");
        int n = b.n("tx.fbm", "scale=5", "octaves=6", "mode=txTurbulence"); b.l(uv, "u", n, "u"); b.l(uv, "v", n, "v");
        int s = b.n("tx.fbm", "scale=24", "octaves=3", "seed=7"); b.l(uv, "u", s, "u"); b.l(uv, "v", s, "v");
        int mask = b.n("tx.smoothstep", "lo=0.25", "hi=0.6"); b.l(n, "out", mask, "a");
        int metal = b.n("tx.ramp3", "c0=#3A3F44", "c1=#59616A", "c2=#7E8791"); b.l(s, "out", metal, "t");
        int rustc = b.n("tx.ramp3", "c0=#4B1D0A", "c1=#9C4A1B", "c2=#D8873A"); b.l(s, "out", rustc, "t");
        int fin = b.n("tx.mixColor"); b.l(metal, "out", fin, "a"); b.l(rustc, "out", fin, "b"); b.l(mask, "out", fin, "t");
        return b.done(fin, "out");
    }
    private static TexDoc lava() {
        B b = new B("lava", 128);
        int uv = b.n("tx.uv"), time = b.n("tx.time", "speed=0.08");
        int shift = b.n("tx.translate", "dx=0"); b.l(uv, "u", shift, "u"); b.l(uv, "v", shift, "v"); b.l(time, "t", shift, "dy");
        int n = b.n("tx.fbm", "scale=3", "octaves=5", "seed=11"); b.l(shift, "u", n, "u"); b.l(shift, "v", n, "v");
        int w = b.n("tx.worley", "scale=4", "seed=2"); b.l(shift, "u", w, "u"); b.l(shift, "v", w, "v");
        int cells = b.n("tx.sub", "a=1"); b.l(w, "f1", cells, "b");
        int mix = b.n("tx.mix", "t=0.5"); b.l(n, "out", mix, "a"); b.l(cells, "out", mix, "b");
        int pulse = b.n("tx.sine", "period=3", "lo=0.9", "hi=1.1"); b.l(time, "t", pulse, "t");
        int heat = b.n("tx.mul"); b.l(mix, "out", heat, "a"); b.l(pulse, "out", heat, "b");
        int col = b.n("tx.ramp4", "c0=#1A0500", "c1=#8A1C00", "c2=#FF6A00", "c3=#FFE9A0"); b.l(heat, "out", col, "t");
        return b.done(col, "out");
    }
    private static TexDoc water() {
        B b = new B("water", 128);
        b.doc.fps = 30;
        int uv = b.n("tx.uv"), time = b.n("tx.time", "speed=1");
        int n = b.n("tx.perlin", "scale=4", "seed=4"); b.l(uv, "u", n, "u"); b.l(uv, "v", n, "v");
        int wob = b.n("tx.sin"); int ph = b.n("tx.mul", "b=6.283"); b.l(time, "t", ph, "a");
        int off = b.n("tx.add"); b.l(n, "out", off, "a"); b.l(ph, "out", off, "b");
        b.l(off, "out", wob, "a");
        int wv = b.n("tx.warp", "amount=0.12"); b.l(uv, "u", wv, "u"); b.l(uv, "v", wv, "v"); b.l(wob, "out", wv, "wx"); b.l(n, "out", wv, "wy");
        int w = b.n("tx.worley", "scale=6", "seed=8"); b.l(wv, "u", w, "u"); b.l(wv, "v", w, "v");
        int caustic = b.n("tx.smoothstep", "lo=0.0", "hi=0.35"); b.l(w, "f1", caustic, "a");
        int inv = b.n("tx.sub", "a=1"); b.l(caustic, "out", inv, "b");
        int col = b.n("tx.ramp3", "c0=#0B3C6B", "c1=#1F7FB5", "c2=#BDEBFF", "mid=0.6"); b.l(inv, "out", col, "t");
        return b.done(col, "out");
    }
    private static TexDoc plasma() {
        B b = new B("plasma", 128);
        int uv = b.n("tx.uv"), time = b.n("tx.time", "speed=0.5");
        int a = b.n("tx.sin"), ax = b.n("tx.mul", "b=18"); b.l(uv, "u", ax, "a");
        int ta = b.n("tx.add"); b.l(ax, "out", ta, "a"); b.l(time, "t", ta, "b"); b.l(ta, "out", a, "a");
        int c = b.n("tx.sin"), cy = b.n("tx.mul", "b=14"); b.l(uv, "v", cy, "a");
        int tc = b.n("tx.sub"); b.l(cy, "out", tc, "a"); b.l(time, "t", tc, "b"); b.l(tc, "out", c, "a");
        int rg = b.n("tx.rings", "freq=5"); b.l(uv, "u", rg, "u"); b.l(uv, "v", rg, "v");
        int s = b.n("tx.add"); b.l(a, "out", s, "a"); b.l(c, "out", s, "b");
        int norm = b.n("tx.remap", "inLo=-2", "inHi=2"); b.l(s, "out", norm, "a");
        int mix = b.n("tx.mix", "t=0.4"); b.l(norm, "out", mix, "a"); b.l(rg, "out", mix, "b");
        int hue = b.n("tx.add"); b.l(mix, "out", hue, "a"); int sl = b.n("tx.mul", "b=0.1"); b.l(time, "t", sl, "a"); b.l(sl, "out", hue, "b");
        int col = b.n("tx.hsv", "s=0.85", "v=1"); b.l(hue, "out", col, "h");
        return b.done(col, "out");
    }
    private static TexDoc randomTiles() {
        B b = new B("randomTiles", 128);
        int uv = b.n("tx.uv"), t = b.n("tx.tile", "nx=8", "ny=8"); b.l(uv, "u", t, "u"); b.l(uv, "v", t, "v");
        int h = b.n("tx.white", "cells=8", "perRun=txYes"); b.l(uv, "u", h, "u"); b.l(uv, "v", h, "v");
        int col = b.n("tx.hsv", "s=0.55", "v=0.8"); b.l(h, "out", col, "h");
        int gap = b.n("tx.box", "w=0.86", "h=0.86", "soft=0.02"); b.l(t, "u", gap, "u"); b.l(t, "v", gap, "v");
        int dark = b.n("tx.color", "color=#202020");
        int fin = b.n("tx.mixColor"); b.l(dark, "c", fin, "a"); b.l(col, "out", fin, "b"); b.l(gap, "out", fin, "t");
        return b.done(fin, "out");
    }
    private static TexDoc timeColors() {
        B b = new B("timeColors", 64);
        int uv = b.n("tx.uv");
        int ch = b.n("tx.checker", "nx=4", "ny=4"); b.l(uv, "u", ch, "u"); b.l(uv, "v", ch, "v");
        int sw1 = b.n("tx.timeSwitch", "period=1.5", "fade=0.4");
        int sw2 = b.n("tx.randomSwitch", "period=1.1", "fade=0.3", "a=#101820", "b=#E94560", "c=#0F3460", "d=#F5F5F5");
        int fin = b.n("tx.mixColor"); b.l(sw1, "out", fin, "a"); b.l(sw2, "out", fin, "b"); b.l(ch, "out", fin, "t");
        return b.done(fin, "out");
    }
    private static TexDoc flickerLamp() {
        B b = new B("flickerLamp", 64);
        int uv = b.n("tx.uv");
        int r = b.n("tx.radial", "radius=0.6"); b.l(uv, "u", r, "u"); b.l(uv, "v", r, "v");
        int f = b.n("tx.flicker", "speed=10", "amount=0.5");
        int lit = b.n("tx.mul"); b.l(r, "out", lit, "a"); b.l(f, "out", lit, "b");
        int col = b.n("tx.ramp3", "c0=#1A0F05", "c1=#C26A12", "c2=#FFF1B0"); b.l(lit, "out", col, "t");
        return b.done(col, "out");
    }
    private static TexDoc embossed() {
        B b = new B("embossed", 128);
        int uv = b.n("tx.uv");
        int br = b.n("tx.bricks", "cols=3", "rows=6", "mortar=0.12"); b.l(uv, "u", br, "u"); b.l(uv, "v", br, "v");
        int tone = b.n("tx.ramp3", "c0=#2E4057", "c1=#5B7C99", "c2=#9DB4C0"); b.l(br, "id", tone, "t");
        int gray = b.n("tx.gray"); b.l(br, "edge", gray, "v");
        int relief = b.n("tx.emboss", "strength=2.5", "radius=1.5", "angle=225"); b.l(gray, "out", relief, "src");
        int lit = b.n("tx.blend", "mode=tbOverlay", "opacity=0.9"); b.l(tone, "out", lit, "base"); b.l(relief, "out", lit, "top");
        int grit = b.n("tx.white", "cells=128"); b.l(uv, "u", grit, "u"); b.l(uv, "v", grit, "v");
        int gg = b.n("tx.gray"); b.l(grit, "out", gg, "v");
        int fin = b.n("tx.blend", "mode=tbSoftLight", "opacity=0.35"); b.l(lit, "out", fin, "base"); b.l(gg, "out", fin, "top");
        return b.done(fin, "out");
    }
    private static java.awt.image.BufferedImage gem() {
        java.awt.image.BufferedImage image = new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
            double d = Math.abs(x - 7.5) + Math.abs(y - 7.5);
            if (d > 7.6) continue;
            int shade = (int) (150 + 90 * (1 - (x + y) / 30.0));
            int color = d > 6.4 ? 0xFF14506E : 0xFF000000 | (Math.min(255, shade / 3) << 16) | (Math.min(255, shade) << 8) | Math.min(255, shade + 15);
            if (x == 6 && y == 5 || x == 7 && y == 4 || x == 6 && y == 4) color = 0xFFFFFFFF;
            image.setRGB(x, y, color);
        }
        return image;
    }
    private static TexDoc layers() {
        B b = new B("layers", 128);
        int gem = b.image("gem", gem());
        int uv = b.n("tx.uv");
        int noise = b.n("tx.fbm", "scale=4", "octaves=5", "seed=21"); b.l(uv, "u", noise, "u"); b.l(uv, "v", noise, "v");
        int base = b.n("tx.ramp3", "c0=#2B2B2E", "c1=#55575B", "c2=#8A8C90"); b.l(noise, "out", base, "t");
        int sprite = b.n("tx.sprite", "image=" + gem, "x=-20", "y=-14", "sx=3", "sy=3");
        int second = b.n("tx.sprite", "image=" + gem, "x=30", "y=22", "angle=45", "sx=2", "sy=2", "snap=txNo");
        int move = b.n("tx.translate", "dx=-0.03", "dy=-0.03"); b.l(uv, "u", move, "u"); b.l(uv, "v", move, "v");
        int shadow = b.n("tx.sampleF"); b.l(sprite, "alpha", shadow, "src"); b.l(move, "u", shadow, "u"); b.l(move, "v", shadow, "v");
        int dark = b.n("tx.color", "color=#000000");
        int shaded = b.n("tx.blend", "opacity=0.55"); b.l(base, "out", shaded, "base"); b.l(dark, "c", shaded, "top"); b.l(shadow, "out", shaded, "mask");
        int one = b.n("tx.blend"); b.l(shaded, "out", one, "base"); b.l(sprite, "color", one, "top"); b.l(sprite, "alpha", one, "mask");
        int two = b.n("tx.blend"); b.l(one, "out", two, "base"); b.l(second, "color", two, "top"); b.l(second, "alpha", two, "mask");
        return b.done(two, "out");
    }
    private static TexDoc normalMap() {
        B b = new B("normalMap", 128);
        int uv = b.n("tx.uv");
        int h = b.n("tx.worley", "scale=5", "seed=4"); b.l(uv, "u", h, "u"); b.l(uv, "v", h, "v");
        int soft = b.n("tx.smoothstep", "lo=0", "hi=0.5"); b.l(h, "f1", soft, "a");
        int normal = b.n("tx.normalMap", "strength=3", "radius=1.5"); b.l(soft, "out", normal, "src");
        return b.done(normal, "out");
    }
    //endregion
}