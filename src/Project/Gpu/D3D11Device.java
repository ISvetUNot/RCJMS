package Project.Gpu;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;

import static java.lang.foreign.ValueLayout.*;

public final class D3D11Device implements ComputeDevice {
    //region Vtable Slots
    private static final int DEVICE_CREATE_BUFFER = 3, DEVICE_CREATE_SRV = 7, DEVICE_CREATE_UAV = 8, DEVICE_CREATE_COMPUTE_SHADER = 18;
    private static final int CONTEXT_MAP = 14, CONTEXT_UNMAP = 15, CONTEXT_DISPATCH = 41, CONTEXT_COPY_RESOURCE = 47,
            CONTEXT_UPDATE_SUBRESOURCE = 48, CONTEXT_CS_SET_SRVS = 67, CONTEXT_CS_SET_UAVS = 68, CONTEXT_CS_SET_SHADER = 69,
            CONTEXT_CS_SET_CBS = 71;
    //endregion

    //region Constants
    private static final int USAGE_DEFAULT = 0, USAGE_STAGING = 3;
    private static final int BIND_CONSTANT = 0x4, BIND_SRV = 0x8, BIND_UAV = 0x80;
    private static final int MISC_BUFFER_STRUCTURED = 0x40, CPU_ACCESS_READ = 0x20000, MAP_READ = 1;
    private static final int DRIVER_TYPE_UNKNOWN = 0, DRIVER_TYPE_HARDWARE = 1, FEATURE_LEVEL_11_0 = 0xB000, SDK_VERSION = 7;
    private static final int THREADS = 8;
    private static final FunctionDescriptor FD_CREATE_BUFFER = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_COMPUTE_SHADER = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_UPDATE = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT);
    private static final FunctionDescriptor FD_COPY = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_MAP = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_UNMAP = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_INT);
    private static final FunctionDescriptor FD_SET_SHADER = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS, JAVA_INT);
    private static final FunctionDescriptor FD_SET_RANGE = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_SET_UAVS = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_DISPATCH = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT);
    //endregion

    //region Variables
    private MemorySegment device, context, computeShader, constant, constantHost;
    private final List<Buf> buffers = new ArrayList<>();
    //endregion

    //region Constructors
    private D3D11Device() {}
    public static D3D11Device open(String hlsl) { return open(hlsl, "rt_render"); }
    public static D3D11Device open(String hlsl, String kernel) {
        if (!Com.supportsDirectX()) throw new IllegalStateException("DirectX 11 requires Windows or Wine");
        D3D11Device created = new D3D11Device();
        try {
            created.init(hlsl, kernel);
            return created;
        }
        catch (RuntimeException | Error exception) {
            created.close();
            throw exception;
        }
    }
    private void init(String hlsl, String kernel) {
        MethodHandle create = Com.export("d3d11.dll", "D3D11CreateDevice", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        MemorySegment adapter = Com.dedicatedAdapter();
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment levels = scratch.allocate(JAVA_INT);
            levels.set(JAVA_INT, 0, FEATURE_LEVEL_11_0);
            MemorySegment deviceOut = scratch.allocate(ADDRESS), contextOut = scratch.allocate(ADDRESS), level = scratch.allocate(JAVA_INT);
            int driver = adapter.address() == 0 ? DRIVER_TYPE_HARDWARE : DRIVER_TYPE_UNKNOWN;
            int result = (Integer) Com.invoke(create, adapter, driver, Com.NULL, 0, levels, 1, SDK_VERSION, deviceOut, level, contextOut);
            Com.check(result, "D3D11CreateDevice");
            device = deviceOut.get(ADDRESS, 0);
            context = contextOut.get(ADDRESS, 0);
        }
        finally { Com.release(adapter); }
        computeShader = createComputeShader(hlsl, kernel);
        constant = createRawBuffer(Com.CONSTANT_BYTES, USAGE_DEFAULT, BIND_CONSTANT, 0, 0, 0);
        constantHost = Arena.ofAuto().allocate(Com.CONSTANT_BYTES);
    }
    private MemorySegment createComputeShader(String hlsl, String kernel) {
        byte[] bytecode = Com.compile(hlsl, kernel);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment code = scratch.allocate(bytecode.length);
            MemorySegment.copy(bytecode, 0, code, JAVA_BYTE, 0, bytecode.length);
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_COMPUTE_SHADER, FD_CREATE_COMPUTE_SHADER, code, (long) bytecode.length, Com.NULL, out), "CreateComputeShader");
            return out.get(ADDRESS, 0);
        }
    }
    //endregion

    //region Identity
    @Override public String name() { return "DirectX 11"; }
    //endregion

    //region Buffers
    @Override public Buffer buffer(long elements, Kind kind) {
        long count = Math.max(1, elements);
        MemorySegment resource = createRawBuffer(4L * count, USAGE_DEFAULT, BIND_SRV | BIND_UAV, MISC_BUFFER_STRUCTURED, 4, 0);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment srvOut = scratch.allocate(ADDRESS), uavOut = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_SRV, FD_CREATE_BUFFER, resource, Com.NULL, srvOut), "CreateShaderResourceView");
            Com.check(Com.hr(device, DEVICE_CREATE_UAV, FD_CREATE_BUFFER, resource, Com.NULL, uavOut), "CreateUnorderedAccessView");
            Buf buf = new Buf(resource, srvOut.get(ADDRESS, 0), uavOut.get(ADDRESS, 0), count, kind);
            if (elements <= 0) {
                try (Arena init = Arena.ofConfined()) {
                    MemorySegment zero = init.allocate(4);
                    if (kind == Kind.FLOAT) zero.set(JAVA_FLOAT, 0, 0.0f);
                    else zero.set(JAVA_INT, 0, 0);
                    update(resource, zero, 4L);
                }
            }
            buffers.add(buf);
            return buf;
        }
    }
    @Override public Buffer outputBuffer(long elements) { return buffer(elements, Kind.INT); }
    @Override public void upload(Buffer buffer, int[] values, int count) {
        Buf target = (Buf) buffer;
        if (count == 0) return;
        checkCount(target, count, values.length);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment host = scratch.allocate(4L * count);
            MemorySegment.copy(values, 0, host, JAVA_INT, 0, count);
            update(target.resource, host, 4L * count);
        }
    }
    @Override public void upload(Buffer buffer, double[] values, int count) {
        Buf target = (Buf) buffer;
        if (count == 0) return;
        checkCount(target, count, values.length);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment host = scratch.allocate(4L * count);
            for (int i = 0; i < count; i++) host.setAtIndex(JAVA_FLOAT, i, (float) values[i]);
            update(target.resource, host, 4L * count);
        }
    }
    @Override public void download(Buffer buffer, int[] target, int count) {
        Buf source = (Buf) buffer;
        if (count == 0) return;
        checkCount(source, count, target.length);
        if (source.staging == null) source.staging = createRawBuffer(4L * source.elements, USAGE_STAGING, 0, 0, 0, CPU_ACCESS_READ);
        Com.call(context, CONTEXT_COPY_RESOURCE, FD_COPY, source.staging, source.resource);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment mapped = scratch.allocate(16);
            Com.check(Com.hr(context, CONTEXT_MAP, FD_MAP, source.staging, 0, MAP_READ, 0, mapped), "ID3D11DeviceContext::Map");
            MemorySegment data = mapped.get(ADDRESS, 0).reinterpret(4L * count);
            MemorySegment.copy(data, JAVA_INT, 0, target, 0, count);
            Com.call(context, CONTEXT_UNMAP, FD_UNMAP, source.staging, 0);
        }
    }
    @Override public void release(Buffer buffer) {
        if (buffer instanceof Buf buf && buffers.remove(buf)) free(buf);
    }
    private static void checkCount(Buf buffer, int count, int length) {
        if (count < 0 || count > length || count > buffer.elements)
            throw new IllegalArgumentException("count " + count + " does not fit the array (" + length + ") or the buffer (" + buffer.elements + ")");
    }
    private MemorySegment createRawBuffer(long bytes, int usage, int bind, int misc, int stride, int cpuAccess) {
        if (bytes <= 0 || bytes > Integer.MAX_VALUE) throw new IllegalArgumentException("buffer of " + bytes + " bytes");
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment desc = scratch.allocate(24);
            desc.set(JAVA_INT, 0, (int) bytes);
            desc.set(JAVA_INT, 4, usage);
            desc.set(JAVA_INT, 8, bind);
            desc.set(JAVA_INT, 12, cpuAccess);
            desc.set(JAVA_INT, 16, misc);
            desc.set(JAVA_INT, 20, stride);
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_BUFFER, FD_CREATE_BUFFER, desc, Com.NULL, out), "CreateBuffer");
            return out.get(ADDRESS, 0);
        }
    }
    private void update(MemorySegment resource, MemorySegment source, long bytes) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment box = scratch.allocate(24);
            box.set(JAVA_INT, 12, (int) bytes);
            box.set(JAVA_INT, 16, 1);
            box.set(JAVA_INT, 20, 1);
            Com.call(context, CONTEXT_UPDATE_SUBRESOURCE, FD_UPDATE, resource, 0, box, source, 0, 0);
        }
    }
    private void updateConstants(MemorySegment resource, MemorySegment source) { Com.call(context, CONTEXT_UPDATE_SUBRESOURCE, FD_UPDATE, resource, 0, Com.NULL, source, 0, 0); }
    //endregion

    //region Execution
    @Override public void dispatch(int width, int height, Buffer[] inputs, Buffer output, int[] ip, double[] dp) {
        Com.packParams(constantHost, ip, dp);
        Buf out = (Buf) output;
        for (int firstRow = 0; firstRow < height; firstRow += Com.STRIP_ROWS) {
            Com.packTile(constantHost, firstRow);
            updateConstants(constant, constantHost);
            int rows = Math.min(Com.STRIP_ROWS, height - firstRow);
            dispatchStrip(width, rows, inputs, out);
        }
    }
    private void dispatchStrip(int width, int rows, Buffer[] inputs, Buf out) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment srvs = scratch.allocate(ADDRESS.byteSize() * inputs.length);
            for (int i = 0; i < inputs.length; i++) srvs.setAtIndex(ADDRESS, i, ((Buf) inputs[i]).srv);
            MemorySegment uav = scratch.allocate(ADDRESS.byteSize());
            uav.set(ADDRESS, 0, out.uav);
            MemorySegment counts = scratch.allocate(JAVA_INT.byteSize());
            counts.set(JAVA_INT, 0, -1);
            MemorySegment cb = scratch.allocate(ADDRESS.byteSize());
            cb.set(ADDRESS, 0, constant);

            Com.call(context, CONTEXT_CS_SET_SHADER, FD_SET_SHADER, computeShader, Com.NULL, 0);
            Com.call(context, CONTEXT_CS_SET_CBS, FD_SET_RANGE, 0, 1, cb);
            Com.call(context, CONTEXT_CS_SET_SRVS, FD_SET_RANGE, 0, inputs.length, srvs);
            Com.call(context, CONTEXT_CS_SET_UAVS, FD_SET_UAVS, 0, 1, uav, counts);
            Com.call(context, CONTEXT_DISPATCH, FD_DISPATCH, (width + THREADS - 1) / THREADS, (rows + THREADS - 1) / THREADS, 1);
            MemorySegment none = scratch.allocate(ADDRESS.byteSize());
            Com.call(context, CONTEXT_CS_SET_UAVS, FD_SET_UAVS, 0, 1, none, counts);
        }
    }
    //endregion

    //region Lifecycle
    @Override public void close() {
        for (Buf buf : buffers) free(buf);
        buffers.clear();
        Com.release(constant);
        Com.release(computeShader);
        Com.release(context);
        Com.release(device);
        constant = computeShader = context = device = null;
    }
    private static void free(Buf buf) {
        Com.release(buf.staging);
        Com.release(buf.uav);
        Com.release(buf.srv);
        Com.release(buf.resource);
    }
    //endregion

    //region Buffer Type
    private static final class Buf implements Buffer {
        final MemorySegment resource, srv, uav;
        MemorySegment staging;
        final long elements;
        final Kind kind;

        Buf(MemorySegment resource, MemorySegment srv, MemorySegment uav, long elements, Kind kind) {
            this.resource = resource;
            this.srv = srv;
            this.uav = uav;
            this.elements = elements;
            this.kind = kind;
        }
        @Override public long elements() { return elements; }
        @Override public Kind kind() { return kind; }
    }
    //endregion
}