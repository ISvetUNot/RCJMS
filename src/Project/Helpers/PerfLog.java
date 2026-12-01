package Project.Helpers;

import java.io.BufferedWriter;
import java.lang.management.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

public final class PerfLog {
    //region Variables
    private static final long INTERVAL_MILLIS = 1000, MAX_BYTES = 2L * 1024 * 1024;
    private static final Path FILE = AppPaths.file("perf.log");
    private static final Object LOCK = new Object();

    private static boolean started;
    private static long frames, engineFrames, pitchedFrames, pausedFrames;
    private static double frameMsSum, frameMsMax, engineMsSum, engineMsMax;
    private static volatile String engineId = "?";
    private static volatile int renderWidth, renderHeight, quality;
    private static volatile boolean gpuWanted;

    private static long lastGcCount, lastGcMillis;
    //endregion

    //region Constructors
    private PerfLog() { }
    //endregion

    //region Recording (game thread)
    public static void frame(double frameMillis, boolean paused) {
        start();
        synchronized (LOCK) {
            frames++;
            frameMsSum += frameMillis;
            if (frameMillis > frameMsMax) frameMsMax = frameMillis;
            if (paused) pausedFrames++;
        }
    }
    public static void engine(double millis, boolean pitched) {
        synchronized (LOCK) {
            engineFrames++;
            engineMsSum += millis;
            if (millis > engineMsMax) engineMsMax = millis;
            if (pitched) pitchedFrames++;
        }
    }
    public static void context(String engine, int width, int height, int engineQuality, boolean gpu) {
        engineId = engine;
        renderWidth = width;
        renderHeight = height;
        quality = engineQuality;
        gpuWanted = gpu;
    }
    //endregion

    //region Writer thread
    private static void start() {
        if (started) return;
        synchronized (LOCK) {
            if (started) return;
            started = true;
        }
        Thread thread = new Thread(PerfLog::run, "rcjms-perf-log");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }
    private static void run() {
        try {
            Files.createDirectories(AppPaths.DATA_DIR);
            rotateIfLarge();
            try (BufferedWriter out = Files.newBufferedWriter(FILE, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND)) {
                out.write("# session " + java.time.LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS) + " | java " + System.getProperty("java.version")
                        + " | " + System.getProperty("os.name") + " | cores " + Runtime.getRuntime().availableProcessors()
                        + " | max heap " + Runtime.getRuntime().maxMemory() / (1024 * 1024) + " MB\n");
                out.write("# time | fps | frame avg/max ms | engine avg/max ms | other ms | pitched% | paused% | engine | render | q | gpu | heap MB | gc n/ms | cpu%\n");
                out.flush();
                while (!Thread.currentThread().isInterrupted()) {
                    Thread.sleep(INTERVAL_MILLIS);
                    String line = snapshotLine();
                    if (line == null) continue;
                    out.write(line);
                    out.write('\n');
                    out.flush();
                    if (Files.size(FILE) > MAX_BYTES) return;
                }
            }
        }
        catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
        catch (Exception exception) { Log.debug(exception); }
    }
    private static void rotateIfLarge() {
        try { if (Files.isRegularFile(FILE) && Files.size(FILE) > MAX_BYTES) Files.move(FILE, AppPaths.file("perf.log.old"), StandardCopyOption.REPLACE_EXISTING); }
        catch (Exception exception) { Log.debug(exception); }
    }
    private static String snapshotLine() {
        long f, ef, pf, pa;
        double fSum, fMax, eSum, eMax;
        synchronized (LOCK) {
            f = frames; ef = engineFrames; pf = pitchedFrames; pa = pausedFrames;
            fSum = frameMsSum; fMax = frameMsMax; eSum = engineMsSum; eMax = engineMsMax;
            frames = engineFrames = pitchedFrames = pausedFrames = 0;
            frameMsSum = frameMsMax = engineMsSum = engineMsMax = 0;
        }
        if (f == 0) return null;
        double frameAvg = fSum / f, engineAvg = ef == 0 ? 0 : eSum / ef;
        long gcCount = 0, gcMillis = 0;
        List<GarbageCollectorMXBean> collectors = ManagementFactory.getGarbageCollectorMXBeans();
        for (GarbageCollectorMXBean collector : collectors) { gcCount += Math.max(0, collector.getCollectionCount()); gcMillis += Math.max(0, collector.getCollectionTime()); }
        long gcN = gcCount - lastGcCount, gcMs = gcMillis - lastGcMillis;
        lastGcCount = gcCount; lastGcMillis = gcMillis;
        Runtime runtime = Runtime.getRuntime();
        long heapMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        return String.format(java.util.Locale.ROOT, "%s | %d | %.2f/%.1f | %.2f/%.1f | %.2f | %d | %d | %s | %dx%d | %d | %s | %d | %d/%d | %s",
                LocalTime.now().truncatedTo(ChronoUnit.SECONDS), f, frameAvg, fMax, engineAvg, eMax, Math.max(0, frameAvg - engineAvg),
                ef == 0 ? 0 : pf * 100 / ef, pa * 100 / f, engineId, renderWidth, renderHeight, quality, gpuWanted ? "on" : "off", heapMb, gcN, gcMs, cpuLoad());
    }
    private static String cpuLoad() {
        try {
            if (ManagementFactory.getOperatingSystemMXBean() instanceof com.sun.management.OperatingSystemMXBean os) {
                double load = os.getProcessCpuLoad();
                return load < 0 ? "-" : String.valueOf(Math.round(load * 100));
            }
        }
        catch (Throwable ignored) { }
        return "-";
    }
    //endregion
}