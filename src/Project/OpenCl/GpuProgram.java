package Project.OpenCl;

import Project.Gpu.*;
import java.lang.foreign.*;

import static java.lang.foreign.ValueLayout.*;

public final class GpuProgram implements AutoCloseable {
    //region Variables
    //region Native Session
    private final OpenCLSession session;
    private final CL.Api api;
    private final MemorySegment program, kernel;
    private final ComputeDevice directX;
    private boolean closed;
    //endregion
    //endregion

    //region Constructors
    public GpuProgram(String source, String kernelName) { this(source, kernelName, null, GpuBackend.OPENCL); }
    public GpuProgram(String source, String kernelName, String hlsl, GpuBackend backend) {
        if (backend != GpuBackend.OPENCL) {
            session = null;
            api = null;
            program = MemorySegment.NULL;
            kernel = MemorySegment.NULL;
            directX = Accelerator.open(backend, source, kernelName, hlsl);
            return;
        }
        directX = null;
        synchronized (GpuRuntime.LOCK) {
            OpenCLSession openCLSession = GpuRuntime.session();
            if (openCLSession == null) throw new OpenCLSession.Unavailable("no OpenCL session");
            this.session = openCLSession;
            this.api = openCLSession.api();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment err = arena.allocate(JAVA_INT);
                MemorySegment sources = arena.allocate(ADDRESS.byteSize());
                sources.setAtIndex(ADDRESS, 0, CL.cString(arena, (openCLSession.needsFp64Pragma ? "#pragma OPENCL EXTENSION cl_khr_fp64 : enable\n" : "") + source));
                program = api.createProgram(openCLSession.context(), 1, sources, MemorySegment.NULL, err);
                CL.check(err.get(JAVA_INT, 0), "clCreateProgramWithSource");

                MemorySegment devices = arena.allocate(ADDRESS.byteSize());
                devices.setAtIndex(ADDRESS, 0, openCLSession.device());
                if (api.buildProgram(program, 1, devices, CL.cString(arena, "")) != CL.SUCCESS) {
                    String log = CL.buildLog(api, program, openCLSession.device());
                    api.releaseProgram(program);
                    throw new OpenCLSession.Unavailable("kernel " + kernelName + " build failed: " + log);
                }
                kernel = api.createKernel(program, CL.cString(arena, kernelName), err);
                CL.check(err.get(JAVA_INT, 0), "clCreateKernel");
            }
        }
    }
    //endregion

    //region Buffers
    public Buffer buffer(long bytes) {
        long size = Math.max(4L, bytes);
        if (directX != null) return new Buffer(null, size, directX.buffer(bytes <= 0 ? 0 : Math.max(1L, size / 4), ComputeDevice.Kind.INT));
        synchronized (GpuRuntime.LOCK) {
            requireOpen();
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment err = arena.allocate(JAVA_INT);
                MemorySegment mem = api.createBuffer(session.context(), CL.MEM_READ_WRITE, size, MemorySegment.NULL, err);
                CL.check(err.get(JAVA_INT, 0), "clCreateBuffer");
                return new Buffer(mem, size);
            }
        }
    }
    public void release(Buffer buffer) {
        if (buffer == null) return;
        if (directX != null) {
            if (buffer.dx != null) directX.release(buffer.dx);
            buffer.dx = null;
            return;
        }
        synchronized (GpuRuntime.LOCK) {
            if (buffer.alive() && !session.isClosed()) api.releaseMem(buffer.mem);
            buffer.mem = null;
        }
    }
    private void requireLive(Buffer buffer) {
        requireOpen();
        if (buffer == null || (directX == null ? !buffer.alive() : buffer.dx == null)) throw new IllegalStateException("device buffer is released");
    }
    private static void checkCount(Buffer buffer, int count, long elementBytes, int arrayLength) {
        if (count < 0 || count > arrayLength) throw new IllegalArgumentException("count " + count + " exceeds array length " + arrayLength);
        if (elementBytes * count > buffer.bytes)
            throw new IllegalArgumentException("buffer of " + buffer.bytes + " bytes cannot hold " + count + " elements of " + elementBytes + " bytes");
    }
    //endregion

    //region Kernel Execution
    public void write(Buffer buffer, int[] values, int count) {
        if (count == 0) return;
        checkCount(buffer, count, 4L, values.length);
        if (directX != null) {
            requireLive(buffer);
            ensureDirectKind(buffer, ComputeDevice.Kind.INT);
            directX.upload(buffer.dx, values, count);
            return;
        }
        synchronized (GpuRuntime.LOCK) {
            requireLive(buffer);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment host = arena.allocate(4L * count);
                MemorySegment.copy(values, 0, host, JAVA_INT, 0, count);
                CL.check(api.enqueueWrite(session.queue(), buffer.mem, true, 0, 4L * count, host), "clEnqueueWriteBuffer");
            }
        }
    }
    public void write(Buffer buffer, double[] values, int count) {
        if (count == 0) return;
        checkCount(buffer, count, 4L, values.length);
        if (directX != null) {
            requireLive(buffer);
            ensureDirectKind(buffer, ComputeDevice.Kind.FLOAT);
            directX.upload(buffer.dx, values, count);
            return;
        }
        synchronized (GpuRuntime.LOCK) {
            requireLive(buffer);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment host = arena.allocate(4L * count);
                for (int i = 0; i < count; i++) host.setAtIndex(JAVA_FLOAT, i, (float) values[i]);
                CL.check(api.enqueueWrite(session.queue(), buffer.mem, true, 0, 4L * count, host), "clEnqueueWriteBuffer");
            }
        }
    }
    public void read(Buffer buffer, int[] dst, int count) {
        if (count == 0) return;
        checkCount(buffer, count, 4L, dst.length);
        if (directX != null) {
            requireLive(buffer);
            directX.download(buffer.dx, dst, count);
            return;
        }
        synchronized (GpuRuntime.LOCK) {
            requireLive(buffer);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment host = arena.allocate(4L * count);
                CL.check(api.enqueueRead(session.queue(), buffer.mem, true, 0, 4L * count, host), "clEnqueueReadBuffer");
                MemorySegment.copy(host, JAVA_INT, 0, dst, 0, count);
            }
        }
    }
    public void run(int width, int height, Buffer... args) {
        if (directX != null) {
            if (args.length < 2) throw new IllegalArgumentException("a compute dispatch needs input buffers and an output buffer");
            ComputeDevice.Buffer[] inputs = new ComputeDevice.Buffer[args.length - 1];
            for (int i = 0; i < args.length; i++) requireLive(args[i]);
            for (int i = 0; i < inputs.length; i++) inputs[i] = args[i].dx;
            Buffer output = args[args.length - 1];
            if (!output.dxOutput) {
                long elements = output.dx.elements();
                directX.release(output.dx);
                output.dx = directX.outputBuffer(elements);
                output.dxOutput = true;
            }
            directX.dispatch(width, height, inputs, output.dx, new int[0], new double[0]);
            return;
        }
        synchronized (GpuRuntime.LOCK) {
            requireOpen();
            for (Buffer buffer : args) requireLive(buffer);
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment slot = arena.allocate(ADDRESS.byteSize());
                for (int i = 0; i < args.length; i++) {
                    slot.set(ADDRESS, 0, args[i].mem);
                    CL.check(api.setKernelArg(kernel, i, ADDRESS.byteSize(), slot), "clSetKernelArg");
                }
                MemorySegment global = arena.allocate(16);
                global.set(JAVA_LONG, 0, width);
                global.set(JAVA_LONG, 8, height);
                CL.check(api.enqueueNDRange(session.queue(), kernel, 2, global, MemorySegment.NULL), "clEnqueueNDRangeKernel");
                CL.check(api.finish(session.queue()), "clFinish");
            }
        }
    }
    //endregion

    //region Lifecycle
    @Override public void close() {
        if (directX != null) {
            if (closed) return;
            closed = true;
            directX.close();
            return;
        }
        synchronized (GpuRuntime.LOCK) {
            if (closed) return;
            closed = true;
            if (session.isClosed()) return;
            if (kernel.address() != 0) api.releaseKernel(kernel);
            if (program.address() != 0) api.releaseProgram(program);
        }
    }
    private void requireOpen() {
        if (closed) throw new IllegalStateException("GPU program is closed");
        if (session != null && session.isClosed()) throw new IllegalStateException("OpenCL session is closed");
    }

    private void ensureDirectKind(Buffer buffer, ComputeDevice.Kind kind) {
        if (buffer.dx.kind() == kind) return;
        directX.release(buffer.dx);
        buffer.dx = directX.buffer(Math.max(1L, buffer.bytes / 4), kind);
    }
    //endregion

    //region Buffer Type
    public static final class Buffer {
        private MemorySegment mem;
        final long bytes;
        private ComputeDevice.Buffer dx;
        private boolean dxOutput;

        private Buffer(MemorySegment mem, long bytes) { this(mem, bytes, null); }
        private Buffer(MemorySegment mem, long bytes, ComputeDevice.Buffer dx) { this.mem = mem; this.bytes = bytes; this.dx = dx; }

        public long bytes() { return bytes; }
        boolean alive() { return mem != null && mem.address() != 0; }
    }
    //endregion
}