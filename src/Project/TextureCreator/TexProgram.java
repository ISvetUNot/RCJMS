package Project.TextureCreator;

import Project.CreatorKit.*;

import java.util.*;
import java.util.concurrent.*;

public final class TexProgram {
    //region Variables
    //region Opcodes
    public enum Op {
        UV, PIXEL, SIZE, TIME, FRAME, RUNSEED, NUMBER, COLOR, BOOL,
        ADD, SUB, MUL, DIV, MOD, POW, MIN, MAX, ATAN2, ABS, NEG, SIGN, FLOOR, CEIL, FRACT, ROUND, SQRT, SIN, COS, TAN, EXP, LOG, SAT,
        CLAMP, MIX, STEP, SMOOTHSTEP, REMAP, QUANTIZE,
        GT, LT, EQUAL, AND, OR, NOT, SELECT, SELECTCOLOR, FROMBOOL,
        TRANSLATE, SCALE, ROTATE, TILE, POLAR, MIRROR, WARP, SWIRL, PIXELATE,
        VALUENOISE, PERLIN, FBM, WORLEY, WHITE, CHECKER, STRIPES, BRICKS, GRID, RINGS, GRADIENT, RADIAL,
        CIRCLE, BOX, RING, POLYGON, LINE,
        SAW, TRI, SINE, SQUARE, EASE, RANDOMTIME, FRAMERANDOM, FLICKER, TIMESWITCH, RANDOMSWITCH,
        IMAGE, SPRITE, BLEND, SAMPLE, SAMPLEF, BLUR, SHARPEN, EDGES, EMBOSS, NORMALMAP, LEVELS, COLORKEY, DITHER,
        RGB, HSV, SPLIT, GRAY, LUMA, MIXCOLOR, RAMP3, RAMP4, BRIGHTNESS, CONTRAST, INVERT, MULTIPLY, ADDCOLOR, SCREEN, OVERLAY, HUESHIFT, SATURATION, POSTERIZE,
        OUTPUT
    }
    private static final Set<Op> TIME_OPS = EnumSet.of(Op.TIME, Op.FRAME, Op.RANDOMTIME, Op.FRAMERANDOM, Op.FLICKER, Op.TIMESWITCH, Op.RANDOMSWITCH);
    private static final Set<Op> PIXEL_OPS = EnumSet.of(Op.UV, Op.PIXEL, Op.IMAGE, Op.SPRITE, Op.SAMPLE, Op.SAMPLEF, Op.BLUR, Op.SHARPEN, Op.EDGES, Op.EMBOSS, Op.NORMALMAP, Op.DITHER);
    private static final Set<Op> RESAMPLERS = EnumSet.of(Op.SAMPLE, Op.SAMPLEF, Op.BLUR, Op.SHARPEN, Op.EDGES, Op.EMBOSS, Op.NORMALMAP);
    private static final int MAX_DEPTH = 4;
    private static final int[] BAYER = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};
    private static final double TAU = Math.PI * 2;
    //endregion
    //region Shared Workers
    private static final ForkJoinPool POOL = new ForkJoinPool(Math.max(1, Runtime.getRuntime().availableProcessors() / 2));
    private static final int PARALLEL_PIXELS = 20_000, ROWS_PER_TASK = 4;
    //endregion
    //region Program State
    private static final class Instr {
        final Op op;
        final int node;
        final int[] in, out;
        final double[] p;
        final DataType[] outTypes;
        boolean pixelDep;
        int index, linkedMask, srcReg = -1;
        TexImage image;
        Instr[] chain = new Instr[0];
        Instr(Op op, int node, int[] in, int[] out, double[] p, DataType[] outTypes) { this.op = op; this.node = node; this.in = in; this.out = out; this.p = p; this.outTypes = outTypes; }
    }
    private final Instr[] code;
    private final double[] constants;
    private final int outputRegister;
    private final String error;
    private final boolean animated, usesRunSeed;
    private final int docWidth, docHeight;
    //endregion
    //endregion

    //region Constructors
    private TexProgram(String error) {
        this.code = new Instr[0];
        this.constants = new double[1];
        this.outputRegister = -1;
        this.error = error;
        this.animated = false;
        this.usesRunSeed = false;
        this.docWidth = 1;
        this.docHeight = 1;
    }
    private TexProgram(Instr[] code, double[] constants, int outputRegister, boolean animated, boolean usesRunSeed, int docWidth, int docHeight) {
        this.code = code;
        this.constants = constants;
        this.outputRegister = outputRegister;
        this.error = null;
        this.animated = animated;
        this.usesRunSeed = usesRunSeed;
        this.docWidth = docWidth;
        this.docHeight = docHeight;
    }
    //endregion

    //region Access
    public String error() { return error; }
    public boolean ok() { return error == null; }
    public boolean animated() { return animated; }
    public boolean usesRunSeed() { return usesRunSeed; }
    public int instructions() { return code.length; }
    //endregion

    //region Compiling
    public static TexProgram compile(TexDoc doc) {
        TexNodes.install();
        CkProject graph = doc.graph;
        NodeInst output = null;
        for (NodeInst nodeInst : graph.nodes) if (nodeInst.kind.equals(TexNodes.OUTPUT)) { output = nodeInst; break; }
        if (output == null) return new TexProgram("tx.err.noOutput");
        List<Integer> order = Graph.order(graph, output.id);
        if (order == null) return new TexProgram("tx.err.cycle");

        Map<String, Integer> registers = new HashMap<>();
        Map<Integer, Instr> byNode = new HashMap<>();
        List<Instr> code = new ArrayList<>();
        int next = 0;
        boolean anyRunSeed = false;
        int outputReg = -1;
        List<double[]> constantSlots = new ArrayList<>();
        Map<Integer, Instr> owner = new HashMap<>();

        for (int id : order) {
            NodeInst nodeInst = graph.node(id);
            NodeKind kind = nodeInst == null ? null : Nodes.find(nodeInst.kind);
            if (kind == null || !Nodes.isTexture(kind.id())) return new TexProgram("tx.err.unknownNode");
            Op op;
            try { op = Op.valueOf(kind.id().substring(3).toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException exception) { return new TexProgram("tx.err.unknownNode"); }

            int[] in = new int[kind.inputs().size()];
            boolean pixelDep = PIXEL_OPS.contains(op);
            int linkedMask = 0;
            for (int i = 0; i < in.length; i++) {
                Port port = kind.inputs().get(i);
                Link link = graph.incoming(id, port.name());
                Integer source = link == null ? null : registers.get(link.from() + ":" + link.fromPort());
                if (source != null) {
                    in[i] = source;
                    linkedMask |= 1 << i;
                    Instr producer = byNode.get(link.from());
                    if (producer != null && producer.pixelDep) pixelDep = true;
                }
                else {
                    in[i] = next++;
                    constantSlots.add(new double[]{in[i], literal(nodeInst, kind, port)});
                }
            }
            int[] out = new int[kind.outputs().size()];
            DataType[] outTypes = new DataType[out.length];
            for (int i = 0; i < out.length; i++) {
                out[i] = next++;
                outTypes[i] = kind.outputs().get(i).type();
                registers.put(id + ":" + kind.outputs().get(i).name(), out[i]);
            }
            double[] p = extras(nodeInst, kind);
            Instr instr = new Instr(op, id, in, out, p, outTypes);
            instr.pixelDep = pixelDep;
            instr.index = code.size();
            instr.linkedMask = linkedMask;
            if (op == Op.IMAGE || op == Op.SPRITE) instr.image = doc.image((int) p[0]);
            if (RESAMPLERS.contains(op) && in.length > 0) {
                instr.srcReg = in[0];
                Instr producer = owner.get(in[0]);
                if (producer != null) instr.chain = chainOf(producer, owner);
            }
            code.add(instr);
            byNode.put(id, instr);
            for (int register : out) owner.put(register, instr);
            if (op == Op.RUNSEED || perRunOn(op, p)) anyRunSeed = true;
            if (op == Op.OUTPUT) outputReg = in[0];
        }
        double[] template = new double[Math.max(1, next)];
        for (double[] slot : constantSlots) template[(int) slot[0]] = slot[1];

        boolean animated = false;
        Set<Integer> timeNodes = new HashSet<>();
        for (Instr instr : code) {
            boolean time = TIME_OPS.contains(instr.op);
            for (int register : instr.in) if (timeNodes.contains(register)) time = true;
            for (Instr inner : instr.chain) for (int register : inner.out) if (timeNodes.contains(register)) time = true;
            if (time) for (int register : instr.out) timeNodes.add(register);
            if (instr.op == Op.OUTPUT && timeNodes.contains(instr.in[0])) animated = true;
        }
        return new TexProgram(code.toArray(new Instr[0]), template, outputReg, animated, anyRunSeed, doc.width, doc.height);
    }
    private static Instr[] chainOf(Instr producer, Map<Integer, Instr> owner) {
        Set<Instr> found = new HashSet<>();
        Deque<Instr> stack = new ArrayDeque<>();
        stack.push(producer);
        while (!stack.isEmpty()) {
            Instr current = stack.pop();
            if (!current.pixelDep || !found.add(current)) continue;
            for (int register : current.in) {
                Instr source = owner.get(register);
                if (source != null) stack.push(source);
            }
        }
        Instr[] chain = found.toArray(new Instr[0]);
        Arrays.sort(chain, Comparator.comparingInt(instr -> instr.index));
        return chain;
    }
    private static boolean perRunOn(Op op, double[] p) {
        return switch (op) {
            case WHITE -> p.length > 2 && p[2] != 0;
            case RANDOMTIME -> p.length > 3 && p[3] != 0;
            case FRAMERANDOM -> p.length > 2 && p[2] != 0;
            case RANDOMSWITCH -> p.length > 3 && p[3] != 0;
            default -> false;
        };
    }
    private static double literal(NodeInst nodeInst, NodeKind kind, Port port) {
        String raw = nodeInst.params.get(port.name());
        Param param = kind.param(port.name());
        if (raw == null && param != null) raw = param.def();
        if (raw == null) return 0;
        return switch (port.type()) {
            case BOOL -> "true".equalsIgnoreCase(raw.strip()) ? 1 : 0;
            case COLOR -> {
                String hex = Param.normalizeHex(raw);
                if (hex == null && param != null) hex = Param.normalizeHex(param.def());
                yield hex == null ? 0 : Integer.parseInt(hex.substring(1), 16);
            }
            default -> number(raw, param == null ? 0 : parseOr(param.def(), 0));
        };
    }
    private static double[] extras(NodeInst nodeInst, NodeKind kind) {
        int from = 0;
        for (Port port : kind.inputs()) if (kind.param(port.name()) != null) from++;
        List<Param> params = kind.params();
        double[] out = new double[Math.max(0, params.size() - from)];
        for (int i = from; i < params.size(); i++) {
            Param param = params.get(i);
            String raw = nodeInst.params.getOrDefault(param.key(), param.def());
            double value;
            if (param.kind() == Param.Kind.CHOICE) {
                int index = param.choices().indexOf(raw);
                value = index < 0 ? Math.max(0, param.choices().indexOf(param.def())) : index;
            }
            else if (param.kind() == Param.Kind.COLOR) {
                String hex = Param.normalizeHex(raw);
                value = hex == null ? 0 : Integer.parseInt(hex.substring(1), 16);
            }
            else value = Math.clamp(number(raw, parseOr(param.def(), 0)), Math.min(param.min(), param.max()), Math.max(param.min(), param.max()));
            out[i - from] = value;
        }
        return out;
    }
    private static double number(String raw, double fallback) {
        try {
            double v = Double.parseDouble(raw.strip().replace(',', '.'));
            return Double.isFinite(v) ? v : fallback;
        }
        catch (NumberFormatException exception) { return fallback; }
    }
    private static double parseOr(String raw, double fallback) { return number(raw == null ? "" : raw, fallback); }
    //endregion

    //region Rendering
    private record Frame(double[] base, double time, int runSeedLow, int runSeedHigh, double width, double height) { }
    private static final class Scratch {
        final double[] base;
        private final double[][] levels = new double[MAX_DEPTH + 1][];
        Scratch(double[] base) { this.base = base; }
        double[] at(int depth) { return levels[depth] == null ? levels[depth] = base.clone() : levels[depth]; }
    }
    private Frame prepare(double time, long runSeed) {
        int low = (int) runSeed, high = (int) (runSeed >>> 32);
        double[] base = constants.clone();
        Frame frame = new Frame(base, time, low, high, docWidth, docHeight);
        for (Instr instr : code) if (!instr.pixelDep) exec(instr, base, frame, null, 0, 0, 0, 0, 0);
        return frame;
    }
    public void render(int width, int height, double time, long runSeed, int[] out) {
        if (!ok() || outputRegister < 0) { Arrays.fill(out, 0, width * height, 0x808080); return; }
        Frame frame = prepare(time, runSeed);
        int tasks = (height + ROWS_PER_TASK - 1) / ROWS_PER_TASK;
        if ((long) width * height < PARALLEL_PIXELS || tasks < 2) { rows(frame, width, height, 0, height, out); return; }
        List<ForkJoinTask<?>> jobs = new ArrayList<>(tasks);
        for (int t = 0; t < tasks; t++) {
            int from = t * ROWS_PER_TASK, to = Math.min(height, from + ROWS_PER_TASK);
            jobs.add(POOL.submit(() -> rows(frame, width, height, from, to, out)));
        }
        for (ForkJoinTask<?> job : jobs) job.join();
    }
    private void rows(Frame frame, int width, int height, int fromRow, int toRow, int[] out) {
        double[] r = frame.base().clone();
        Scratch scratch = new Scratch(frame.base());
        Instr[] pixelCode = pixelCode();
        for (int y = fromRow; y < toRow; y++) {
            double v = (y + 0.5) / height;
            int row = y * width;
            for (int x = 0; x < width; x++) {
                double u = (x + 0.5) / width;
                double px = u * docWidth, py = v * docHeight;
                for (Instr instr : pixelCode) exec(instr, r, frame, scratch, 0, u, v, px, py);
                out[row + x] = (int) r[outputRegister] & 0xFFFFFF;
            }
        }
    }
    private Instr[] pixelCodeCache;
    private Instr[] pixelCode() {
        Instr[] cached = pixelCodeCache;
        if (cached != null) return cached;
        List<Instr> list = new ArrayList<>();
        for (Instr instr : code) if (instr.pixelDep) list.add(instr);
        return pixelCodeCache = list.toArray(new Instr[0]);
    }
    public int sample(double u, double v, double time, long runSeed) {
        if (!ok() || outputRegister < 0) return 0x808080;
        Frame frame = prepare(time, runSeed);
        double[] r = frame.base().clone();
        Scratch scratch = new Scratch(frame.base());
        for (Instr instr : pixelCode()) exec(instr, r, frame, scratch, 0, u, v, u * docWidth, v * docHeight);
        return (int) r[outputRegister] & 0xFFFFFF;
    }
    public Map<Integer, String> probe(double u, double v, double time, long runSeed) {
        Map<Integer, String> texts = new HashMap<>();
        if (!ok()) return texts;
        Frame frame = prepare(time, runSeed);
        double[] r = frame.base().clone();
        Scratch scratch = new Scratch(frame.base());
        for (Instr instr : code) {
            if (instr.pixelDep) exec(instr, r, frame, scratch, 0, u, v, u * docWidth, v * docHeight);
            if (instr.out.length == 0) continue;
            double value = r[instr.out[0]];
            DataType type = instr.outTypes[0];
            String text = switch (type) {
                case COLOR -> String.format(Locale.ROOT, "#%06X", (int) value & 0xFFFFFF);
                case BOOL -> Boolean.toString(value != 0);
                default -> String.format(Locale.ROOT, "%.3f", value);
            };
            texts.put(instr.node, text);
        }
        return texts;
    }
    //endregion

    //region Instructions
    private static boolean linked(Instr i, int port) { return (i.linkedMask >> port & 1) != 0; }
    private static double evalChain(Instr filter, Frame f, Scratch s, int depth, double u, double v) {
        if (filter.chain.length == 0 || depth >= MAX_DEPTH || s == null) return f.base()[filter.srcReg];
        double[] r2 = s.at(depth + 1);
        double px = u * f.width(), py = v * f.height();
        for (Instr inner : filter.chain) exec(inner, r2, f, s, depth + 1, u, v, px, py);
        return r2[filter.srcReg];
    }
    private static double lumaAt(Instr filter, Frame f, Scratch s, int depth, double u, double v) { return Colors.luma((int) evalChain(filter, f, s, depth, u, v)); }
    private static void exec(Instr i, double[] r, Frame f, Scratch scr, int depth, double u, double v, double px, double py) {
        int[] in = i.in, out = i.out;
        double[] p = i.p;
        switch (i.op) {
            // ---- inputs ----
            case UV -> { r[out[0]] = u; r[out[1]] = v; }
            case PIXEL -> { r[out[0]] = px; r[out[1]] = py; }
            case SIZE -> { r[out[0]] = f.width(); r[out[1]] = f.height(); }
            case TIME -> r[out[0]] = f.time() * p[0];
            case FRAME -> {
                double count = Math.max(1, p[1]);
                double index = Math.floorMod((long) Math.floor(f.time() * p[0]), (long) count);
                r[out[0]] = index;
                r[out[1]] = index / count;
            }
            case RUNSEED -> r[out[0]] = Noise.hash01((int) p[0], f.runSeedLow(), f.runSeedHigh());
            case NUMBER, COLOR -> r[out[0]] = p[0];
            case BOOL -> r[out[0]] = p[0] == 0 ? 1 : 0;
            // ---- math ----
            case ADD -> r[out[0]] = r[in[0]] + r[in[1]];
            case SUB -> r[out[0]] = r[in[0]] - r[in[1]];
            case MUL -> r[out[0]] = r[in[0]] * r[in[1]];
            case DIV -> r[out[0]] = r[in[1]] == 0 ? 0 : r[in[0]] / r[in[1]];
            case MOD -> { double b = r[in[1]]; r[out[0]] = b == 0 ? 0 : r[in[0]] - b * Math.floor(r[in[0]] / b); }
            case POW -> { double x = Math.pow(r[in[0]], r[in[1]]); r[out[0]] = Double.isFinite(x) ? x : 0; }
            case MIN -> r[out[0]] = Math.min(r[in[0]], r[in[1]]);
            case MAX -> r[out[0]] = Math.max(r[in[0]], r[in[1]]);
            case ATAN2 -> r[out[0]] = Math.atan2(r[in[0]], r[in[1]]);
            case ABS -> r[out[0]] = Math.abs(r[in[0]]);
            case NEG -> r[out[0]] = -r[in[0]];
            case SIGN -> r[out[0]] = Math.signum(r[in[0]]);
            case FLOOR -> r[out[0]] = Math.floor(r[in[0]]);
            case CEIL -> r[out[0]] = Math.ceil(r[in[0]]);
            case FRACT -> r[out[0]] = r[in[0]] - Math.floor(r[in[0]]);
            case ROUND -> r[out[0]] = Math.floor(r[in[0]] + 0.5);
            case SQRT -> r[out[0]] = Math.sqrt(Math.max(0, r[in[0]]));
            case SIN -> r[out[0]] = Math.sin(r[in[0]]);
            case COS -> r[out[0]] = Math.cos(r[in[0]]);
            case TAN -> { double x = Math.tan(r[in[0]]); r[out[0]] = Double.isFinite(x) ? Math.clamp(x, -1e6, 1e6) : 0; }
            case EXP -> { double x = Math.exp(Math.min(r[in[0]], 50)); r[out[0]] = x; }
            case LOG -> r[out[0]] = r[in[0]] <= 0 ? 0 : Math.log(r[in[0]]);
            case SAT -> r[out[0]] = Math.clamp(r[in[0]], 0, 1);
            case CLAMP -> { double lo = Math.min(r[in[1]], r[in[2]]), hi = Math.max(r[in[1]], r[in[2]]); r[out[0]] = Math.clamp(r[in[0]], lo, hi); }
            case MIX -> r[out[0]] = r[in[0]] + (r[in[1]] - r[in[0]]) * r[in[2]];
            case STEP -> r[out[0]] = r[in[0]] >= r[in[1]] ? 1 : 0;
            case SMOOTHSTEP -> r[out[0]] = smoothstep(r[in[0]], r[in[1]], r[in[2]]);
            case REMAP -> {
                double span = r[in[2]] - r[in[1]];
                double t = span == 0 ? 0 : (r[in[0]] - r[in[1]]) / span;
                r[out[0]] = r[in[3]] + (r[in[4]] - r[in[3]]) * t;
            }
            case QUANTIZE -> { double steps = Math.max(1, r[in[1]]); r[out[0]] = steps <= 1 ? 0 : Math.rint(r[in[0]] * (steps - 1)) / (steps - 1); }
            // ---- logic ----
            case GT -> r[out[0]] = r[in[0]] > r[in[1]] ? 1 : 0;
            case LT -> r[out[0]] = r[in[0]] < r[in[1]] ? 1 : 0;
            case EQUAL -> r[out[0]] = Math.abs(r[in[0]] - r[in[1]]) <= r[in[2]] ? 1 : 0;
            case AND -> r[out[0]] = r[in[0]] != 0 && r[in[1]] != 0 ? 1 : 0;
            case OR -> r[out[0]] = r[in[0]] != 0 || r[in[1]] != 0 ? 1 : 0;
            case NOT -> r[out[0]] = r[in[0]] == 0 ? 1 : 0;
            case SELECT, SELECTCOLOR -> r[out[0]] = r[in[0]] != 0 ? r[in[1]] : r[in[2]];
            case FROMBOOL -> r[out[0]] = r[in[0]] != 0 ? 1 : 0;
            // ---- coordinates ----
            case TRANSLATE -> { r[out[0]] = r[in[0]] + r[in[2]]; r[out[1]] = r[in[1]] + r[in[3]]; }
            case SCALE -> { r[out[0]] = r[in[4]] + (r[in[0]] - r[in[4]]) * r[in[2]]; r[out[1]] = r[in[5]] + (r[in[1]] - r[in[5]]) * r[in[3]]; }
            case ROTATE -> {
                double a = Math.toRadians(r[in[2]]), c = Math.cos(a), s = Math.sin(a);
                double dx = r[in[0]] - r[in[3]], dy = r[in[1]] - r[in[4]];
                r[out[0]] = r[in[3]] + dx * c - dy * s;
                r[out[1]] = r[in[4]] + dx * s + dy * c;
            }
            case TILE -> {
                double x = r[in[0]] * r[in[2]], y = r[in[1]] * r[in[3]];
                double ix = Math.floor(x), iy = Math.floor(y);
                r[out[0]] = x - ix; r[out[1]] = y - iy; r[out[2]] = ix; r[out[3]] = iy;
            }
            case POLAR -> {
                double dx = r[in[0]] - r[in[2]], dy = r[in[1]] - r[in[3]];
                double turns = Math.atan2(dy, dx) / TAU;
                r[out[0]] = Math.hypot(dx, dy);
                r[out[1]] = turns - Math.floor(turns);
            }
            case MIRROR -> { r[out[0]] = mirror(r[in[0]]); r[out[1]] = mirror(r[in[1]]); }
            case WARP -> { r[out[0]] = r[in[0]] + (r[in[2]] - 0.5) * r[in[4]]; r[out[1]] = r[in[1]] + (r[in[3]] - 0.5) * r[in[4]]; }
            case SWIRL -> {
                double dx = r[in[0]] - r[in[2]], dy = r[in[1]] - r[in[3]];
                double d = Math.hypot(dx, dy);
                double a = r[in[4]] * Math.max(0, 1 - d * 2);
                double c = Math.cos(a), s = Math.sin(a);
                r[out[0]] = r[in[2]] + dx * c - dy * s;
                r[out[1]] = r[in[3]] + dx * s + dy * c;
            }
            case PIXELATE -> {
                double nx = Math.max(1, r[in[2]]), ny = Math.max(1, r[in[3]]);
                r[out[0]] = (Math.floor(r[in[0]] * nx) + 0.5) / nx;
                r[out[1]] = (Math.floor(r[in[1]] * ny) + 0.5) / ny;
            }
            // ---- patterns ----
            case VALUENOISE -> r[out[0]] = Noise.value(r[in[0]], r[in[1]], (int) p[0], (int) p[1]);
            case PERLIN -> r[out[0]] = Noise.perlin(r[in[0]], r[in[1]], (int) p[0], (int) p[1]);
            case FBM -> r[out[0]] = Noise.fbm(r[in[0]], r[in[1]], (int) p[0], (int) p[1], p[2], (int) p[3], (int) p[4], (int) p[5]);
            case WORLEY -> {
                double[] w = Noise.worley(r[in[0]], r[in[1]], (int) p[0], (int) p[1], p[2]);
                r[out[0]] = w[0]; r[out[1]] = w[1]; r[out[2]] = w[2];
            }
            case WHITE -> {
                int cells = Math.max(1, (int) p[0]);
                int seed = (int) p[1] + (p[2] != 0 ? f.runSeedLow() * 31 + f.runSeedHigh() : 0);
                r[out[0]] = Noise.hash01((int) Math.floor(r[in[0]] * cells), (int) Math.floor(r[in[1]] * cells), seed);
            }
            case CHECKER -> r[out[0]] = (((long) Math.floor(r[in[0]] * r[in[2]]) + (long) Math.floor(r[in[1]] * r[in[3]])) & 1) == 0 ? 0 : 1;
            case STRIPES -> {
                double a = Math.toRadians(r[in[3]]);
                double t = (r[in[0]] - 0.5) * Math.cos(a) + (r[in[1]] - 0.5) * Math.sin(a) + 0.5;
                double x = t * r[in[2]];
                r[out[0]] = x - Math.floor(x) < r[in[4]] ? 1 : 0;
            }
            case BRICKS -> bricks(r, in, out);
            case GRID -> {
                double cells = Math.max(1, r[in[2]]), half = Math.clamp(r[in[3]], 0, 1) / 2;
                double x = r[in[0]] * cells, y = r[in[1]] * cells;
                x -= Math.floor(x); y -= Math.floor(y);
                r[out[0]] = x < half || x > 1 - half || y < half || y > 1 - half ? 1 : 0;
            }
            case RINGS -> r[out[0]] = 0.5 + 0.5 * Math.sin(Math.hypot(r[in[0]] - r[in[2]], r[in[1]] - r[in[3]]) * r[in[4]] * TAU);
            case GRADIENT -> {
                double a = Math.toRadians(r[in[2]]);
                r[out[0]] = Math.clamp((r[in[0]] - 0.5) * Math.cos(a) + (r[in[1]] - 0.5) * Math.sin(a) + 0.5, 0, 1);
            }
            case RADIAL -> r[out[0]] = Math.clamp(1 - Math.hypot(r[in[0]] - r[in[2]], r[in[1]] - r[in[3]]) / Math.max(1e-9, r[in[4]]), 0, 1);
            // ---- shapes ----
            case CIRCLE -> r[out[0]] = mask(Math.hypot(r[in[0]] - r[in[2]], r[in[1]] - r[in[3]]) - r[in[4]], r[in[5]]);
            case BOX -> {
                double dx = Math.abs(r[in[0]] - r[in[2]]) - r[in[4]] / 2, dy = Math.abs(r[in[1]] - r[in[3]]) - r[in[5]] / 2;
                double d = Math.hypot(Math.max(dx, 0), Math.max(dy, 0)) + Math.min(Math.max(dx, dy), 0);
                r[out[0]] = mask(d, r[in[6]]);
            }
            case RING -> r[out[0]] = mask(Math.abs(Math.hypot(r[in[0]] - r[in[2]], r[in[1]] - r[in[3]]) - r[in[4]]) - r[in[5]] / 2, r[in[6]]);
            case POLYGON -> {
                double dx = r[in[0]] - r[in[2]], dy = r[in[1]] - r[in[3]];
                double sides = Math.max(3, p[0]), k = TAU / sides;
                double a = Math.atan2(dy, dx) - Math.toRadians(r[in[5]]);
                double d = Math.hypot(dx, dy) * Math.cos(Math.floor(0.5 + a / k) * k - a);
                r[out[0]] = mask(d - r[in[4]], r[in[6]]);
            }
            case LINE -> {
                double ax = r[in[2]], ay = r[in[3]], bx = r[in[4]], by = r[in[5]];
                double dx = bx - ax, dy = by - ay, len2 = dx * dx + dy * dy;
                double t = len2 == 0 ? 0 : Math.clamp(((r[in[0]] - ax) * dx + (r[in[1]] - ay) * dy) / len2, 0, 1);
                double d = Math.hypot(r[in[0]] - (ax + dx * t), r[in[1]] - (ay + dy * t));
                r[out[0]] = mask(d - r[in[6]] / 2, r[in[7]]);
            }
            // ---- animation ----
            case SAW -> { double x = r[in[0]] / Math.max(1e-9, r[in[1]]); r[out[0]] = x - Math.floor(x); }
            case TRI -> { double x = r[in[0]] / Math.max(1e-9, r[in[1]]); x -= Math.floor(x); r[out[0]] = 1 - Math.abs(2 * x - 1); }
            case SINE -> r[out[0]] = r[in[2]] + (r[in[3]] - r[in[2]]) * (0.5 + 0.5 * Math.sin(TAU * r[in[0]] / Math.max(1e-9, r[in[1]])));
            case SQUARE -> { double x = r[in[0]] / Math.max(1e-9, r[in[1]]); r[out[0]] = x - Math.floor(x) < r[in[2]] ? 1 : 0; }
            case EASE -> { double x = Math.clamp(r[in[0]], 0, 1); r[out[0]] = x * x * (3 - 2 * x); }
            case RANDOMTIME -> {
                double s = f.time() / Math.max(1e-6, p[0]);
                long k = (long) Math.floor(s);
                double fr = s - k;
                int seed = (int) p[1] + (p[3] != 0 ? f.runSeedLow() * 31 + f.runSeedHigh() : 0);
                double a = Noise.hash01((int) k, seed, 77), b = Noise.hash01((int) (k + 1), seed, 77);
                r[out[0]] = p[2] == 0 ? a : p[2] == 1 ? a + (b - a) * fr : a + (b - a) * (fr * fr * (3 - 2 * fr));
            }
            case FRAMERANDOM -> {
                long k = (long) Math.floor(f.time() * p[0]);
                int seed = (int) p[1] + (p[2] != 0 ? f.runSeedLow() * 31 + f.runSeedHigh() : 0);
                r[out[0]] = Noise.hash01((int) k, seed, 91);
            }
            case FLICKER -> {
                double s = f.time() * p[0];
                long k = (long) Math.floor(s);
                double fr = s - k, a = Noise.hash01((int) k, (int) p[2], 55), b = Noise.hash01((int) (k + 1), (int) p[2], 55);
                double n = a + (b - a) * (fr * fr * (3 - 2 * fr));
                r[out[0]] = 1 - p[1] * n;
            }
            case TIMESWITCH -> {
                double s = f.time() / Math.max(1e-6, p[0]);
                long k = (long) Math.floor(s);
                int now = (int) Math.floorMod(k, 4L), then = (now + 1) & 3;
                r[out[0]] = crossfade(r[in[now]], r[in[then]], s - k, p[1]);
            }
            case RANDOMSWITCH -> {
                double s = f.time() / Math.max(1e-6, p[0]);
                long k = (long) Math.floor(s);
                int seed = (int) p[2] + (p[3] != 0 ? f.runSeedLow() * 31 + f.runSeedHigh() : 0);
                int now = Math.min(3, (int) (Noise.hash01((int) k, seed, 13) * 4)), then = Math.min(3, (int) (Noise.hash01((int) (k + 1), seed, 13) * 4));
                r[out[0]] = crossfade(r[in[now]], r[in[then]], s - k, p[1]);
            }
            // ---- images and layers ----
            case IMAGE -> Pictures.sample(i.image, linked(i, 0) ? r[in[0]] : u, linked(i, 1) ? r[in[1]] : v, p[1] != 0, (int) p[2], r, out[0], out[1]);
            case SPRITE -> Pictures.sprite(i, r, f, linked(i, 0) ? r[in[0]] : u, linked(i, 1) ? r[in[1]] : v);
            case BLEND -> {
                int base = (int) r[in[0]], top = (int) r[in[1]], mode = (int) p[0];
                double k = Math.clamp(r[in[2]] * r[in[3]], 0, 1);
                double red = Pictures.mixChannel(mode, ((base >> 16) & 255) / 255.0, ((top >> 16) & 255) / 255.0, k);
                double green = Pictures.mixChannel(mode, ((base >> 8) & 255) / 255.0, ((top >> 8) & 255) / 255.0, k);
                double blue = Pictures.mixChannel(mode, (base & 255) / 255.0, (top & 255) / 255.0, k);
                r[out[0]] = Colors.pack(red, green, blue);
            }
            case SAMPLE, SAMPLEF -> r[out[0]] = evalChain(i, f, scr, depth, linked(i, 1) ? r[in[1]] : u, linked(i, 2) ? r[in[2]] : v);
            case BLUR -> {
                double su = linked(i, 1) ? r[in[1]] : u, sv = linked(i, 2) ? r[in[2]] : v;
                int n = 3 + 2 * (int) p[0];
                double rx = r[in[3]] / f.width(), ry = r[in[3]] / f.height();
                if (r[in[3]] <= 0) { r[out[0]] = evalChain(i, f, scr, depth, su, sv); break; }
                double sumR = 0, sumG = 0, sumB = 0;
                for (int j = 0; j < n; j++) for (int k = 0; k < n; k++) {
                    int c = (int) evalChain(i, f, scr, depth, su + (k / (n - 1.0) * 2 - 1) * rx, sv + (j / (n - 1.0) * 2 - 1) * ry);
                    sumR += (c >> 16) & 255; sumG += (c >> 8) & 255; sumB += c & 255;
                }
                double count = n * n * 255.0;
                r[out[0]] = Colors.pack(sumR / count, sumG / count, sumB / count);
            }
            case SHARPEN -> {
                double su = linked(i, 1) ? r[in[1]] : u, sv = linked(i, 2) ? r[in[2]] : v;
                double rx = r[in[4]] / f.width(), ry = r[in[4]] / f.height(), amount = r[in[3]];
                int centre = (int) evalChain(i, f, scr, depth, su, sv);
                double sumR = 0, sumG = 0, sumB = 0;
                for (int j = -1; j <= 1; j++) for (int k = -1; k <= 1; k++) {
                    int c = (int) evalChain(i, f, scr, depth, su + k * rx, sv + j * ry);
                    sumR += (c >> 16) & 255; sumG += (c >> 8) & 255; sumB += c & 255;
                }
                double red = ((centre >> 16) & 255) / 255.0, green = ((centre >> 8) & 255) / 255.0, blue = (centre & 255) / 255.0;
                r[out[0]] = Colors.pack(red + (red - sumR / 2295.0) * amount, green + (green - sumG / 2295.0) * amount, blue + (blue - sumB / 2295.0) * amount);
            }
            case EDGES -> {
                double su = linked(i, 1) ? r[in[1]] : u, sv = linked(i, 2) ? r[in[2]] : v;
                double rx = r[in[4]] / f.width(), ry = r[in[4]] / f.height();
                double tl = lumaAt(i, f, scr, depth, su - rx, sv - ry), t = lumaAt(i, f, scr, depth, su, sv - ry), tr = lumaAt(i, f, scr, depth, su + rx, sv - ry);
                double l = lumaAt(i, f, scr, depth, su - rx, sv), rr = lumaAt(i, f, scr, depth, su + rx, sv);
                double bl = lumaAt(i, f, scr, depth, su - rx, sv + ry), b = lumaAt(i, f, scr, depth, su, sv + ry), br = lumaAt(i, f, scr, depth, su + rx, sv + ry);
                double gx = (tr + 2 * rr + br) - (tl + 2 * l + bl), gy = (bl + 2 * b + br) - (tl + 2 * t + tr);
                r[out[0]] = Math.clamp(Math.hypot(gx, gy) * 0.25 * r[in[3]], 0, 1);
            }
            case EMBOSS -> {
                double su = linked(i, 1) ? r[in[1]] : u, sv = linked(i, 2) ? r[in[2]] : v;
                double a = Math.toRadians(r[in[5]]), dx = Math.cos(a) * r[in[4]] / f.width(), dy = Math.sin(a) * r[in[4]] / f.height();
                double lit = lumaAt(i, f, scr, depth, su + dx, sv + dy) - lumaAt(i, f, scr, depth, su - dx, sv - dy);
                double value = 0.5 + lit * r[in[3]] * 0.5;
                r[out[0]] = Colors.pack(value, value, value);
            }
            case NORMALMAP -> {
                double su = linked(i, 1) ? r[in[1]] : u, sv = linked(i, 2) ? r[in[2]] : v;
                double rx = r[in[4]] / f.width(), ry = r[in[4]] / f.height();
                double dx = (evalChain(i, f, scr, depth, su + rx, sv) - evalChain(i, f, scr, depth, su - rx, sv)) * r[in[3]];
                double dy = (evalChain(i, f, scr, depth, su, sv + ry) - evalChain(i, f, scr, depth, su, sv - ry)) * r[in[3]];
                double length = Math.sqrt(dx * dx + dy * dy + 1);
                r[out[0]] = Colors.pack(-dx / length * 0.5 + 0.5, -dy / length * 0.5 + 0.5, 1 / length * 0.5 + 0.5);
            }
            case LEVELS -> {
                int c = (int) r[in[0]];
                double span = r[in[2]] - r[in[1]], gamma = Math.max(0.01, r[in[3]]);
                double red = Pictures.level(((c >> 16) & 255) / 255.0, r[in[1]], span, gamma, r[in[4]], r[in[5]]);
                double green = Pictures.level(((c >> 8) & 255) / 255.0, r[in[1]], span, gamma, r[in[4]], r[in[5]]);
                double blue = Pictures.level((c & 255) / 255.0, r[in[1]], span, gamma, r[in[4]], r[in[5]]);
                r[out[0]] = Colors.pack(red, green, blue);
            }
            case COLORKEY -> {
                int c = (int) r[in[0]], key = (int) r[in[1]];
                double dr = ((c >> 16) & 255) - ((key >> 16) & 255), dg = ((c >> 8) & 255) - ((key >> 8) & 255), db = (c & 255) - (key & 255);
                double distance = Math.sqrt(dr * dr + dg * dg + db * db) / (255.0 * 1.7320508);
                r[out[0]] = 1 - smoothstep(distance, r[in[2]], r[in[2]] + r[in[3]]);
            }
            case DITHER -> {
                double threshold = (BAYER[((int) Math.floor(py) & 3) * 4 + ((int) Math.floor(px) & 3)] + 0.5) / 16.0;
                double steps = Math.max(1, r[in[1]] - 1);
                r[out[0]] = Math.clamp(Math.floor(r[in[0]] * steps + threshold) / steps, 0, 1);
            }
            // ---- colour ----
            case RGB -> r[out[0]] = Colors.pack(r[in[0]], r[in[1]], r[in[2]]);
            case HSV -> r[out[0]] = Colors.hsv(r[in[0]], r[in[1]], r[in[2]]);
            case SPLIT -> {
                int c = (int) r[in[0]];
                r[out[0]] = ((c >> 16) & 255) / 255.0; r[out[1]] = ((c >> 8) & 255) / 255.0; r[out[2]] = (c & 255) / 255.0;
            }
            case GRAY -> r[out[0]] = Colors.pack(r[in[0]], r[in[0]], r[in[0]]);
            case LUMA -> r[out[0]] = Colors.luma((int) r[in[0]]);
            case MIXCOLOR -> r[out[0]] = Colors.mix((int) r[in[0]], (int) r[in[1]], r[in[2]]);
            case RAMP3 -> {
                double t = Math.clamp(r[in[0]], 0, 1), mid = Math.clamp(r[in[4]], 0.01, 0.99);
                r[out[0]] = t < mid ? Colors.mix((int) r[in[1]], (int) r[in[2]], t / mid) : Colors.mix((int) r[in[2]], (int) r[in[3]], (t - mid) / (1 - mid));
            }
            case RAMP4 -> {
                double t = Math.clamp(r[in[0]], 0, 1) * 3;
                int seg = Math.min(2, (int) t);
                r[out[0]] = Colors.mix((int) r[in[1 + seg]], (int) r[in[2 + seg]], t - seg);
            }
            case BRIGHTNESS -> r[out[0]] = Colors.scale((int) r[in[0]], r[in[1]]);
            case CONTRAST -> r[out[0]] = Colors.contrast((int) r[in[0]], r[in[1]]);
            case INVERT -> r[out[0]] = 0xFFFFFF ^ ((int) r[in[0]] & 0xFFFFFF);
            case MULTIPLY -> r[out[0]] = Colors.blend((int) r[in[0]], (int) r[in[1]], 0);
            case ADDCOLOR -> r[out[0]] = Colors.blend((int) r[in[0]], (int) r[in[1]], 1);
            case SCREEN -> r[out[0]] = Colors.blend((int) r[in[0]], (int) r[in[1]], 2);
            case OVERLAY -> r[out[0]] = Colors.blend((int) r[in[0]], (int) r[in[1]], 3);
            case HUESHIFT -> r[out[0]] = Colors.hueShift((int) r[in[0]], r[in[1]]);
            case SATURATION -> r[out[0]] = Colors.saturation((int) r[in[0]], r[in[1]]);
            case POSTERIZE -> r[out[0]] = Colors.posterize((int) r[in[0]], r[in[1]]);
            case OUTPUT -> { }
        }
    }
    private static void bricks(double[] r, int[] in, int[] out) {
        double cols = Math.max(1, r[in[2]]), rows = Math.max(1, r[in[3]]);
        double half = Math.clamp(r[in[4]], 0, 0.9) / 2;
        double y = r[in[1]] * rows;
        long row = (long) Math.floor(y);
        double fy = y - row;
        double x = r[in[0]] * cols + ((row & 1) == 0 ? 0 : r[in[5]]);
        long col = (long) Math.floor(x);
        double fx = x - col;
        double edge = Math.min(Math.min(fx - half, 1 - half - fx), Math.min(fy - half, 1 - half - fy));
        double span = Math.max(1e-6, 0.5 - half);
        r[out[0]] = edge > 0 ? 1 : 0;
        r[out[1]] = Noise.hash01((int) Math.floorMod(col, (long) cols), (int) row, 4242);
        r[out[2]] = Math.clamp(edge / span, 0, 1);
    }
    private static double crossfade(double from, double to, double fraction, double fade) {
        if (fade <= 0 || fraction <= 1 - fade) return from;
        double t = (fraction - (1 - fade)) / fade;
        return Colors.mix((int) from, (int) to, t * t * (3 - 2 * t));
    }
    private static double mirror(double x) {
        double m = (x * 0.5 - Math.floor(x * 0.5)) * 2;
        return m <= 1 ? m : 2 - m;
    }
    private static double smoothstep(double x, double lo, double hi) {
        if (hi == lo) return x >= lo ? 1 : 0;
        double t = Math.clamp((x - lo) / (hi - lo), 0, 1);
        return t * t * (3 - 2 * t);
    }
    private static double mask(double distance, double soft) {
        if (soft <= 1e-9) return distance <= 0 ? 1 : 0;
        double t = Math.clamp((distance + soft * 0.5) / soft, 0, 1);
        return 1 - t * t * (3 - 2 * t);
    }
    //endregion

    //region Pictures
    static final class Pictures {
        private Pictures() {}
        private static int wrapIndex(int index, int size, int mode) {
            return switch (mode) {
                case 1 -> Math.clamp(index, 0, size - 1);
                case 2 -> { int m = Math.floorMod(index, size * 2); yield m < size ? m : size * 2 - 1 - m; }
                case 3 -> index < 0 || index >= size ? -1 : index;
                default -> Math.floorMod(index, size);
            };
        }
        static void sample(TexImage image, double u, double v, boolean linear, int wrap, double[] r, int colourOut, int alphaOut) {
            if (image == null) { r[colourOut] = 0xFF00FF; r[alphaOut] = 1; return; }
            int w = image.width(), h = image.height();
            int[] pixels = image.argb();
            double fx = u * w, fy = v * h;
            if (!linear) {
                int x = wrapIndex((int) Math.floor(fx), w, wrap), y = wrapIndex((int) Math.floor(fy), h, wrap);
                if (x < 0 || y < 0) { r[colourOut] = 0; r[alphaOut] = 0; return; }
                int c = pixels[y * w + x];
                r[colourOut] = c & 0xFFFFFF;
                r[alphaOut] = (c >>> 24) / 255.0;
                return;
            }
            fx -= 0.5; fy -= 0.5;
            int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy);
            double tx = fx - x0, ty = fy - y0, sumA = 0, sumR = 0, sumG = 0, sumB = 0;
            for (int j = 0; j < 2; j++) for (int k = 0; k < 2; k++) {
                int x = wrapIndex(x0 + k, w, wrap), y = wrapIndex(y0 + j, h, wrap);
                double weight = (k == 0 ? 1 - tx : tx) * (j == 0 ? 1 - ty : ty);
                if (x < 0 || y < 0) continue;
                int c = pixels[y * w + x];
                double a = (c >>> 24) / 255.0 * weight;
                sumA += a; sumR += ((c >> 16) & 255) * a; sumG += ((c >> 8) & 255) * a; sumB += (c & 255) * a;
            }
            if (sumA <= 1e-9) { r[colourOut] = 0; r[alphaOut] = 0; return; }
            r[colourOut] = ((int) Math.round(sumR / sumA) << 16) | ((int) Math.round(sumG / sumA) << 8) | (int) Math.round(sumB / sumA);
            r[alphaOut] = Math.min(1, sumA);
        }
        static void sprite(Instr i, double[] r, Frame f, double u, double v) {
            int[] in = i.in, out = i.out;
            TexImage image = i.image;
            if (image == null) { r[out[0]] = 0xFF00FF; r[out[1]] = 1; return; }
            double w = image.width(), h = image.height();
            double sx = r[in[5]], sy = r[in[6]];
            if (Math.abs(sx) < 0.001) sx = sx < 0 ? -0.001 : 0.001;
            if (Math.abs(sy) < 0.001) sy = sy < 0 ? -0.001 : 0.001;
            boolean snap = i.p[1] != 0;
            if (snap) {
                sx = Math.copySign(Math.max(1, Math.rint(w * Math.abs(sx))) / w, sx);
                sy = Math.copySign(Math.max(1, Math.rint(h * Math.abs(sy))) / h, sy);
            }
            double cx = f.width() / 2 + r[in[2]], cy = f.height() / 2 + r[in[3]];
            double a = Math.toRadians(r[in[4]]), ca = Math.cos(a), sa = Math.sin(a);
            if (snap) {
                double ox = cx + ca * (-w * sx / 2) - sa * (-h * sy / 2), oy = cy + sa * (-w * sx / 2) + ca * (-h * sy / 2);
                cx += Math.rint(ox) - ox;
                cy += Math.rint(oy) - oy;
            }
            double dx = u * f.width() - cx, dy = v * f.height() - cy;
            double lx = (dx * ca + dy * sa) / sx + w / 2, ly = (-dx * sa + dy * ca) / sy + h / 2;
            int ix = (int) Math.floor(lx), iy = (int) Math.floor(ly);
            if (ix < 0 || iy < 0 || ix >= image.width() || iy >= image.height()) { r[out[0]] = 0; r[out[1]] = 0; return; }
            int c = image.argb()[iy * image.width() + ix];
            r[out[0]] = c & 0xFFFFFF;
            r[out[1]] = (c >>> 24) / 255.0;
        }
        static double mixChannel(int mode, double base, double top, double amount) {
            double blended = switch (mode) {
                case 1 -> base * top;
                case 2 -> 1 - (1 - base) * (1 - top);
                case 3 -> base < 0.5 ? 2 * base * top : 1 - 2 * (1 - base) * (1 - top);
                case 4 -> Math.min(1, base + top);
                case 5 -> Math.max(0, base - top);
                case 6 -> Math.abs(base - top);
                case 7 -> Math.min(base, top);
                case 8 -> Math.max(base, top);
                case 9 -> (1 - 2 * top) * base * base + 2 * top * base;
                case 10 -> top < 0.5 ? 2 * base * top : 1 - 2 * (1 - base) * (1 - top);
                case 11 -> top >= 1 ? 1 : Math.min(1, base / (1 - top));
                case 12 -> top <= 0 ? 0 : 1 - Math.min(1, (1 - base) / top);
                default -> top;
            };
            return base + (blended - base) * amount;
        }
        static double level(double value, double inLo, double span, double gamma, double outLo, double outHi) {
            double t = span == 0 ? (value >= inLo ? 1 : 0) : Math.clamp((value - inLo) / span, 0, 1);
            return outLo + (outHi - outLo) * Math.pow(t, 1 / gamma);
        }
    }
    //endregion

    //region Noise
    static final class Noise {
        private Noise() {}
        static int ihash(int x, int y, int s) {
            int h = x * 374761393 + y * 668265263 + s * 1274126177 + 0x9E3779B9;
            h = (h ^ (h >>> 13)) * 1274126177;
            h ^= h >>> 16;
            h *= 0x85EBCA6B;
            return h ^ (h >>> 13);
        }
        static double hash01(int x, int y, int s) { return (ihash(x, y, s) >>> 8) * (1.0 / 16777216.0); }
        private static double fade(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }
        private static int wrap(int i, int period) { return Math.floorMod(i, period); }

        static double value(double u, double v, int period, int seed) {
            double x = u * period, y = v * period;
            int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
            double fx = fade(x - xi), fy = fade(y - yi);
            int x0 = wrap(xi, period), x1 = wrap(xi + 1, period), y0 = wrap(yi, period), y1 = wrap(yi + 1, period);
            double a = hash01(x0, y0, seed), b = hash01(x1, y0, seed), c = hash01(x0, y1, seed), d = hash01(x1, y1, seed);
            double top = a + (b - a) * fx, bottom = c + (d - c) * fx;
            return top + (bottom - top) * fy;
        }
        private static double gradient(int ix, int iy, int seed, double dx, double dy) {
            double angle = hash01(ix, iy, seed) * TAU;
            return Math.cos(angle) * dx + Math.sin(angle) * dy;
        }
        static double perlin(double u, double v, int period, int seed) {
            double x = u * period, y = v * period;
            int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
            double fx = x - xi, fy = y - yi, sx = fade(fx), sy = fade(fy);
            int x0 = wrap(xi, period), x1 = wrap(xi + 1, period), y0 = wrap(yi, period), y1 = wrap(yi + 1, period);
            double n00 = gradient(x0, y0, seed, fx, fy), n10 = gradient(x1, y0, seed, fx - 1, fy);
            double n01 = gradient(x0, y1, seed, fx, fy - 1), n11 = gradient(x1, y1, seed, fx - 1, fy - 1);
            double top = n00 + (n10 - n00) * sx, bottom = n01 + (n11 - n01) * sx;
            return Math.clamp(0.5 + (top + (bottom - top) * sy) * 0.85, 0, 1);
        }
        static double fbm(double u, double v, int period, int octaves, double gain, int lacunarity, int seed, int mode) {
            double sum = 0, amplitude = 1, total = 0;
            int p = period;
            for (int o = 0; o < octaves; o++) {
                double n = perlin(u, v, p, seed + o * 101);
                if (mode == 1) { n = 1 - Math.abs(2 * n - 1); n *= n; }
                else if (mode == 2) n = Math.abs(2 * n - 1);
                sum += n * amplitude;
                total += amplitude;
                amplitude *= gain;
                long next = (long) p * lacunarity;
                if (next > 4096) break;
                p = (int) next;
            }
            return total == 0 ? 0 : Math.clamp(sum / total, 0, 1);
        }
        static double[] worley(double u, double v, int period, int seed, double jitter) {
            double x = u * period, y = v * period;
            int xi = (int) Math.floor(x), yi = (int) Math.floor(y);
            double f1 = 9, f2 = 9, id = 0;
            for (int dy = -1; dy <= 1; dy++) for (int dx = -1; dx <= 1; dx++) {
                int cx = xi + dx, cy = yi + dy;
                int wx = wrap(cx, period), wy = wrap(cy, period);
                double px = cx + 0.5 + (hash01(wx, wy, seed) - 0.5) * jitter;
                double py = cy + 0.5 + (hash01(wx, wy, seed + 7) - 0.5) * jitter;
                double d = Math.hypot(px - x, py - y);
                if (d < f1) { f2 = f1; f1 = d; id = hash01(wx, wy, seed + 13); }
                else if (d < f2) f2 = d;
            }
            return new double[]{Math.clamp(f1, 0, 1), Math.clamp(f2 * 0.7, 0, 1), id};
        }
    }
    //endregion

    //region Colours
    static final class Colors {
        private Colors() {}
        static double pack(double r, double g, double b) { return ((to8(r) << 16) | (to8(g) << 8) | to8(b)); }
        private static int to8(double v) { return Math.clamp(Math.round(v * 255.0), 0, 255); }
        private static double red(int c) { return ((c >> 16) & 255) / 255.0; }
        private static double green(int c) { return ((c >> 8) & 255) / 255.0; }
        private static double blue(int c) { return (c & 255) / 255.0; }
        static double luma(int c) { return 0.299 * red(c) + 0.587 * green(c) + 0.114 * blue(c); }
        static double mix(int a, int b, double t) {
            t = Math.clamp(t, 0, 1);
            return pack(red(a) + (red(b) - red(a)) * t, green(a) + (green(b) - green(a)) * t, blue(a) + (blue(b) - blue(a)) * t);
        }
        static double scale(int c, double k) { return pack(red(c) * k, green(c) * k, blue(c) * k); }
        static double contrast(int c, double k) { return pack((red(c) - 0.5) * k + 0.5, (green(c) - 0.5) * k + 0.5, (blue(c) - 0.5) * k + 0.5); }
        static double blend(int a, int b, int mode) {
            double[] x = {red(a), green(a), blue(a)}, y = {red(b), green(b), blue(b)};
            for (int i = 0; i < 3; i++) {
                x[i] = switch (mode) {
                    case 0 -> x[i] * y[i];
                    case 1 -> x[i] + y[i];
                    case 2 -> 1 - (1 - x[i]) * (1 - y[i]);
                    default -> x[i] < 0.5 ? 2 * x[i] * y[i] : 1 - 2 * (1 - x[i]) * (1 - y[i]);
                };
            }
            return pack(x[0], x[1], x[2]);
        }
        static double hsv(double h, double s, double v) {
            h = (h - Math.floor(h)) * 6;
            s = Math.clamp(s, 0, 1);
            v = Math.clamp(v, 0, 1);
            int sector = (int) h;
            double f = h - sector, p = v * (1 - s), q = v * (1 - s * f), t = v * (1 - s * (1 - f));
            return switch (sector % 6) {
                case 0 -> pack(v, t, p);
                case 1 -> pack(q, v, p);
                case 2 -> pack(p, v, t);
                case 3 -> pack(p, q, v);
                case 4 -> pack(t, p, v);
                default -> pack(v, p, q);
            };
        }
        static double hueShift(int c, double amount) {
            double r = red(c), g = green(c), b = blue(c);
            double max = Math.max(r, Math.max(g, b)), min = Math.min(r, Math.min(g, b)), d = max - min;
            double h;
            if (d == 0) h = 0;
            else if (max == r) h = ((g - b) / d) % 6;
            else if (max == g) h = (b - r) / d + 2;
            else h = (r - g) / d + 4;
            h /= 6;
            return hsv(h + amount, max == 0 ? 0 : d / max, max);
        }
        static double saturation(int c, double amount) {
            double y = luma(c);
            return pack(y + (red(c) - y) * amount, y + (green(c) - y) * amount, y + (blue(c) - y) * amount);
        }
        static double posterize(int c, double levels) {
            double n = Math.max(2, levels) - 1;
            return pack(Math.rint(red(c) * n) / n, Math.rint(green(c) * n) / n, Math.rint(blue(c) * n) / n);
        }
    }
    //endregion
}