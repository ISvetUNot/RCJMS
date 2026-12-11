package Project.TextureCreator;

import Project.Helpers.RuntimeTexture;
import Project.TextureEditor.TextureSource;

public final class TexRuntime implements TextureSource {
    //region Variables
    private static final long IDLE_STOP_NANOS = 2_000_000_000L;
    private final TexDoc doc;
    private final TexProgram program;
    private final long runSeed;
    private final int width, height;
    private final int[][] buffers = new int[3][];
    private int nextBuffer;
    private volatile RuntimeTexture current;
    private volatile double wantedTime;
    private volatile long lastRequestNanos;
    private Thread worker;
    //endregion

    //region Constructors
    public TexRuntime(TexDoc doc, long runSeed) {
        this.doc = doc;
        this.program = TexProgram.compile(doc);
        this.runSeed = runSeed;
        this.width = Math.max(1, doc.width);
        this.height = Math.max(1, doc.height);
    }
    //endregion

    //region Access
    public boolean animated() { return program.animated(); }
    @Override public RuntimeTexture at(long timeMs) {
        RuntimeTexture shown = current;
        if (shown == null) shown = draw(timeMs / 1000.0);
        if (!program.animated() || !program.ok()) return shown;
        wantedTime = timeMs / 1000.0;
        lastRequestNanos = System.nanoTime();
        startWorker();
        return current;
    }
    //endregion

    //region Drawing
    private synchronized RuntimeTexture draw(double seconds) {
        int[] target = buffers[nextBuffer];
        if (target == null) target = buffers[nextBuffer] = new int[width * height];
        nextBuffer = (nextBuffer + 1) % buffers.length;
        program.render(width, height, seconds, runSeed, target);
        RuntimeTexture texture = new RuntimeTexture(width, height, target);
        current = texture;
        return texture;
    }
    private synchronized void startWorker() {
        if (worker != null && worker.isAlive()) return;
        worker = new Thread(this::loop, "texture-graph");
        worker.setDaemon(true);
        worker.start();
    }
    private void loop() {
        long period = 1_000_000_000L / Math.max(1, doc.fps);
        double drawn = Double.NaN;
        long lastDraw = 0;
        try {
            while (true) {
                long now = System.nanoTime();
                if (now - lastRequestNanos > IDLE_STOP_NANOS) return;
                double wanted = wantedTime;
                if (wanted != drawn && now - lastDraw >= period) {
                    draw(wanted);
                    drawn = wanted;
                    lastDraw = System.nanoTime();
                }
                else Thread.sleep(2);
            }
        }
        catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
        catch (RuntimeException exception) { Project.Helpers.Log.error(exception); }
    }
    //endregion
}