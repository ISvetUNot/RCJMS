package Project.Gpu;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static java.lang.foreign.ValueLayout.*;

public final class D3D12Device implements ComputeDevice {
    //region Vtable Slots
    private static final int DEVICE_CREATE_QUEUE = 8, DEVICE_CREATE_ALLOCATOR = 9, DEVICE_CREATE_COMPUTE_PIPELINE = 11,
            DEVICE_CREATE_LIST = 12, DEVICE_CREATE_ROOT_SIGNATURE = 16, DEVICE_CREATE_RESOURCE = 27, DEVICE_CREATE_FENCE = 36,
            DEVICE_REMOVED_REASON = 37, DEVICE_CREATE_QUERY_HEAP = 39;
    private static final int QUEUE_EXECUTE = 10, QUEUE_SIGNAL = 14, QUEUE_TIMESTAMP_FREQUENCY = 16;
    private static final int RESOURCE_MAP = 8, RESOURCE_UNMAP = 9, RESOURCE_GPU_ADDRESS = 11;
    private static final int FENCE_SET_EVENT = 9;
    private static final int ALLOCATOR_RESET = 8;
    private static final int LIST_CLOSE = 9, LIST_RESET = 10, LIST_DISPATCH = 14, LIST_COPY_BUFFER = 15, LIST_SET_PIPELINE = 25,
            LIST_BARRIER = 26, LIST_SET_ROOT_SIGNATURE = 29, LIST_SET_ROOT_CBV = 37, LIST_SET_ROOT_SRV = 39, LIST_SET_ROOT_UAV = 41,
            LIST_END_QUERY = 53, LIST_RESOLVE_QUERY_DATA = 54;
    //endregion

    //region Constants
    private static final String IID_DEVICE = "189819f1-1db6-4b57-be54-1821339b85f7";
    private static final String IID_QUEUE = "0ec870a6-5d7e-4c22-8cfc-5baae07616ed";
    private static final String IID_ALLOCATOR = "6102dee4-af59-4b09-b999-b44d73f09b24";
    private static final String IID_LIST = "5b160d0f-ac1b-4185-8ba8-b3ae42a5a455";
    private static final String IID_RESOURCE = "696442be-a72e-4059-bc79-5b5c98040fad";
    private static final String IID_FENCE = "0a753dcf-c4d8-4b91-adf6-be5a60d95a76";
    private static final String IID_ROOT_SIGNATURE = "c54a6b66-72df-4ee8-8be5-a946a1429214";
    private static final String IID_PIPELINE = "765a30f3-f624-4c6f-a828-ace948622445";
    private static final String IID_QUERY_HEAP = "0d9658ae-ed45-469e-a61d-970ec583cab4";
    private static final int FEATURE_LEVEL_11_0 = 0xB000, COMMAND_LIST_TYPE_COMPUTE = 2;
    private static final int HEAP_DEFAULT = 1, HEAP_UPLOAD = 2, HEAP_READBACK = 3;
    private static final int RESOURCE_DIMENSION_BUFFER = 1, TEXTURE_LAYOUT_ROW_MAJOR = 1, RESOURCE_FLAG_UAV = 0x4;
    private static final int STATE_UAV = 0x8, STATE_NON_PIXEL_SHADER_RESOURCE = 0x40, STATE_COPY_DEST = 0x400, STATE_COPY_SOURCE = 0x800, STATE_GENERIC_READ = 0xAC3;
    private static final int BARRIER_TRANSITION = 0, BARRIER_ALL_SUBRESOURCES = 0xFFFFFFFF;
    private static final int ROOT_CBV = 2, ROOT_SRV = 3, ROOT_UAV = 4, SHADER_VISIBILITY_ALL = 0, ROOT_SIGNATURE_VERSION_1 = 1;
    private static final int ROOT_PARAMETER_BYTES = 32;
    private static final int INPUTS = 16, THREADS = 8;
    private static final int CONSTANT_UPLOAD_BYTES = 256;
    private static final int QUERY_HEAP_TYPE_TIMESTAMP = 1, QUERY_TYPE_TIMESTAMP = 2;
    private static final int REPORT_EVERY = 120;
    private static final FunctionDescriptor FD_HR_SELF = FunctionDescriptor.of(JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_OBJECT = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_ALLOCATOR = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_LIST = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_ROOT_SIGNATURE = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_RESOURCE = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_CREATE_FENCE = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_MAP = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_UNMAP = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_GPU_ADDRESS = FunctionDescriptor.of(JAVA_LONG, ADDRESS);
    private static final FunctionDescriptor FD_EXECUTE = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_SIGNAL = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, JAVA_LONG);
    private static final FunctionDescriptor FD_SET_EVENT = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, ADDRESS);
    private static final FunctionDescriptor FD_TIMESTAMP_FREQUENCY = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_RESET = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_SET_OBJECT = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS);
    private static final FunctionDescriptor FD_SET_ROOT_VA = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_LONG);
    private static final FunctionDescriptor FD_DISPATCH = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT);
    private static final FunctionDescriptor FD_BARRIER = FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_COPY_REGION = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_LONG, ADDRESS, JAVA_LONG, JAVA_LONG);
    private static final FunctionDescriptor FD_END_QUERY = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT);
    private static final FunctionDescriptor FD_RESOLVE_QUERY = FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_LONG);
    //endregion

    //region Variables
    private MemorySegment device, queue, allocator, list, fence, event, rootSignature, pipeline;
    private MemorySegment constant, constantMapped;
    private MemorySegment queryHeap, timings, timingsMapped;
    private long timestampFrequency;
    private int constantCapacityStrips;
    private long fenceValue;
    private long frames;
    private double gpuMillisecondsSum;
    private final List<Buf> buffers = new ArrayList<>();
    //endregion

    //region Constructors
    private D3D12Device() {}
    public static D3D12Device open(String hlsl) {
        return open(hlsl, "rt_render");
    }
    public static D3D12Device open(String hlsl, String kernel) {
        if (!Com.isWindows()) throw new IllegalStateException("DirectX 12 is available only on Windows");
        D3D12Device created = new D3D12Device();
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
        MethodHandle createDevice = Com.export("d3d12.dll", "D3D12CreateDevice", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
        MemorySegment adapter = Com.dedicatedAdapter();
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check((Integer) Com.invoke(createDevice, adapter, FEATURE_LEVEL_11_0, Com.guid(scratch, IID_DEVICE), out), "D3D12CreateDevice");
            device = out.get(ADDRESS, 0);
        }
        finally { Com.release(adapter); }
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment desc = scratch.allocate(16);
            desc.set(JAVA_INT, 0, COMMAND_LIST_TYPE_COMPUTE);
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_QUEUE, FD_CREATE_OBJECT, desc, Com.guid(scratch, IID_QUEUE), out), "CreateCommandQueue");
            queue = out.get(ADDRESS, 0);

            out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_ALLOCATOR, FD_CREATE_ALLOCATOR, COMMAND_LIST_TYPE_COMPUTE, Com.guid(scratch, IID_ALLOCATOR), out), "CreateCommandAllocator");
            allocator = out.get(ADDRESS, 0);

            out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_LIST, FD_CREATE_LIST, 0, COMMAND_LIST_TYPE_COMPUTE, allocator, Com.NULL, Com.guid(scratch, IID_LIST), out), "CreateCommandList");
            list = out.get(ADDRESS, 0);
            Com.check(Com.hr(list, LIST_CLOSE, FD_HR_SELF), "CommandList::Close");

            out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_FENCE, FD_CREATE_FENCE, 0L, 0, Com.guid(scratch, IID_FENCE), out), "CreateFence");
            fence = out.get(ADDRESS, 0);

            MemorySegment frequency = scratch.allocate(JAVA_LONG);
            Com.check(Com.hr(queue, QUEUE_TIMESTAMP_FREQUENCY, FD_TIMESTAMP_FREQUENCY, frequency), "GetTimestampFrequency");
            timestampFrequency = frequency.get(JAVA_LONG, 0);
            if (timestampFrequency <= 0) throw new IllegalStateException("the GPU reports no timestamp frequency");
        }
        MethodHandle createEvent = Com.export("kernel32.dll", "CreateEventW", FunctionDescriptor.of(ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        event = (MemorySegment) Com.invoke(createEvent, Com.NULL, 0, 0, Com.NULL);
        if (event.address() == 0) throw new IllegalStateException("CreateEventW failed");

        rootSignature = createRootSignature();
        pipeline = createPipeline(hlsl, kernel);
        ensureConstantCapacity(1);
        createTimingQueries();
    }
    private void createTimingQueries() {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment desc = scratch.allocate(12);
            desc.set(JAVA_INT, 0, QUERY_HEAP_TYPE_TIMESTAMP);
            desc.set(JAVA_INT, 4, 2);
            desc.set(JAVA_INT, 8, 0);
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_QUERY_HEAP, FD_CREATE_OBJECT, desc, Com.guid(scratch, IID_QUERY_HEAP), out), "CreateQueryHeap");
            queryHeap = out.get(ADDRESS, 0);
        }
        long bytes = 16L;
        timings = committed(HEAP_READBACK, bytes, 0, STATE_COPY_DEST);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(timings, RESOURCE_MAP, FD_MAP, 0, Com.NULL, out), "Map timings");
            timingsMapped = out.get(ADDRESS, 0).reinterpret(bytes);
        }
    }
    private MemorySegment createRootSignature() {
        int parameters = 1 + INPUTS + 1;
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment table = scratch.allocate((long) ROOT_PARAMETER_BYTES * parameters);
            for (int i = 0; i < parameters; i++) {
                long at = (long) i * ROOT_PARAMETER_BYTES;
                int type = i == 0 ? ROOT_CBV : i <= INPUTS ? ROOT_SRV : ROOT_UAV;
                int register = i == 0 ? 0 : i <= INPUTS ? i - 1 : 0;
                table.set(JAVA_INT, at, type);
                table.set(JAVA_INT, at + 8, register);
                table.set(JAVA_INT, at + 12, 0);
                table.set(JAVA_INT, at + 24, SHADER_VISIBILITY_ALL);
            }
            MemorySegment desc = scratch.allocate(40);
            desc.set(JAVA_INT, 0, parameters);
            desc.set(ADDRESS, 8, table);
            desc.set(JAVA_INT, 16, 0);
            desc.set(ADDRESS, 24, Com.NULL);
            desc.set(JAVA_INT, 32, 0);
            MethodHandle serialize = Com.export("d3d12.dll", "D3D12SerializeRootSignature", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, ADDRESS));
            MemorySegment blob = scratch.allocate(ADDRESS), error = scratch.allocate(ADDRESS);
            int result = (Integer) Com.invoke(serialize, desc, ROOT_SIGNATURE_VERSION_1, blob, error);
            MemorySegment blobObject = blob.get(ADDRESS, 0), errorObject = error.get(ADDRESS, 0);
            try {
                if (result < 0) throw new IllegalStateException("D3D12SerializeRootSignature failed (0x" + Integer.toHexString(result) + "): "
                        + new String(Com.blobBytes(errorObject), java.nio.charset.StandardCharsets.UTF_8).strip());
                byte[] bytes = Com.blobBytes(blobObject);
                MemorySegment data = scratch.allocate(bytes.length);
                MemorySegment.copy(bytes, 0, data, JAVA_BYTE, 0, bytes.length);
                MemorySegment out = scratch.allocate(ADDRESS);
                Com.check(Com.hr(device, DEVICE_CREATE_ROOT_SIGNATURE, FD_CREATE_ROOT_SIGNATURE, 0, data, (long) bytes.length, Com.guid(scratch, IID_ROOT_SIGNATURE), out), "CreateRootSignature");
                return out.get(ADDRESS, 0);
            }
            finally {
                Com.release(blobObject);
                Com.release(errorObject);
            }
        }
    }
    private MemorySegment createPipeline(String hlsl, String kernel) {
        byte[] bytecode = Com.compile(hlsl, kernel);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment code = scratch.allocate(bytecode.length);
            MemorySegment.copy(bytecode, 0, code, JAVA_BYTE, 0, bytecode.length);
            MemorySegment desc = scratch.allocate(56);
            desc.set(ADDRESS, 0, rootSignature); desc.set(ADDRESS, 8, code); desc.set(JAVA_LONG, 16, bytecode.length);
            desc.set(JAVA_INT, 24, 0); desc.set(ADDRESS, 32, Com.NULL); desc.set(JAVA_LONG, 40, 0L); desc.set(JAVA_INT, 48, 0);
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(device, DEVICE_CREATE_COMPUTE_PIPELINE, FD_CREATE_OBJECT, desc, Com.guid(scratch, IID_PIPELINE), out), "CreateComputePipelineState");
            return out.get(ADDRESS, 0);
        }
    }
    //endregion

    //region Identity
    @Override public String name() { return "DirectX 12"; }
    //endregion

    //region Resources
    private MemorySegment committed(int heapType, long bytes, int resourceFlags, int initialState) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment heap = scratch.allocate(20);
            heap.set(JAVA_INT, 0, heapType);
            heap.set(JAVA_INT, 4, 0);
            heap.set(JAVA_INT, 8, 0);
            heap.set(JAVA_INT, 12, 1);
            heap.set(JAVA_INT, 16, 1);
            MemorySegment desc = scratch.allocate(56);
            desc.set(JAVA_INT, 0, RESOURCE_DIMENSION_BUFFER);
            desc.set(JAVA_LONG, 8, 0L);
            desc.set(JAVA_LONG, 16, bytes);
            desc.set(JAVA_INT, 24, 1);
            desc.set(JAVA_SHORT, 28, (short) 1);
            desc.set(JAVA_SHORT, 30, (short) 1);
            desc.set(JAVA_INT, 32, 0);
            desc.set(JAVA_INT, 36, 1);
            desc.set(JAVA_INT, 40, 0);
            desc.set(JAVA_INT, 44, TEXTURE_LAYOUT_ROW_MAJOR);
            desc.set(JAVA_INT, 48, resourceFlags);
            MemorySegment out = scratch.allocate(ADDRESS);
            int created = Com.hr(device, DEVICE_CREATE_RESOURCE, FD_CREATE_RESOURCE, heap, 0, desc, initialState, Com.NULL, Com.guid(scratch, IID_RESOURCE), out);
            if (created < 0) throw new IllegalStateException("CreateCommittedResource failed: 0x" + Integer.toHexString(created) + ", device removed reason: " + removedReason());
            return out.get(ADDRESS, 0);
        }
    }
    private MemorySegment map(MemorySegment resource, long bytes) {
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment noRead = scratch.allocate(16);
            MemorySegment out = scratch.allocate(ADDRESS);
            Com.check(Com.hr(resource, RESOURCE_MAP, FD_MAP, 0, noRead, out), "ID3D12Resource::Map");
            return out.get(ADDRESS, 0).reinterpret(bytes);
        }
    }
    private long gpuAddress(MemorySegment resource) { return (Long) Com.call(resource, RESOURCE_GPU_ADDRESS, FD_GPU_ADDRESS); }
    //endregion

    //region Buffers
    @Override public Buffer buffer(long elements, Kind kind) {
        long count = Math.max(1, elements);
        long bytes = 4L * count;
        MemorySegment resource = committed(HEAP_DEFAULT, bytes, 0, STATE_NON_PIXEL_SHADER_RESOURCE);
        MemorySegment staging = committed(HEAP_UPLOAD, bytes, 0, STATE_GENERIC_READ);
        Buf buf = new Buf(resource, staging, map(staging, bytes), count, kind, false);
        if (elements <= 0) {
            if (kind == Kind.FLOAT) buf.mapped.set(JAVA_FLOAT, 0, 0.0f);
            else buf.mapped.set(JAVA_INT, 0, 0);
            buf.dirty = true;
        }
        buffers.add(buf);
        return buf;
    }
    @Override public Buffer outputBuffer(long elements) {
        long count = Math.max(1, elements);
        long bytes = 4L * count;
        MemorySegment resource = committed(HEAP_DEFAULT, bytes, RESOURCE_FLAG_UAV, STATE_UAV);
        Buf buf = new Buf(resource, MemorySegment.NULL, MemorySegment.NULL, count, Kind.INT, true);
        buf.readback = committed(HEAP_READBACK, bytes, 0, STATE_COPY_DEST);
        buffers.add(buf);
        return buf;
    }
    @Override public void upload(Buffer buffer, int[] values, int count) {
        Buf target = (Buf) buffer;
        if (count == 0) return;
        checkCount(target, count, values.length);
        MemorySegment.copy(values, 0, target.mapped, JAVA_INT, 0, count);
        target.dirty = true;
    }
    @Override public void upload(Buffer buffer, double[] values, int count) {
        Buf target = (Buf) buffer;
        if (count == 0) return;
        checkCount(target, count, values.length);
        for (int i = 0; i < count; i++) target.mapped.setAtIndex(JAVA_FLOAT, i, (float) values[i]);
        target.dirty = true;
    }
    @Override public void download(Buffer buffer, int[] target, int count) {
        Buf source = (Buf) buffer;
        if (count == 0) return;
        checkCount(source, count, target.length);
        if (source.readback == null) throw new IllegalStateException("only the output buffer can be downloaded");
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment range = scratch.allocate(16);
            range.set(JAVA_LONG, 8, 4L * count);
            MemorySegment out = scratch.allocate(ADDRESS);
            int mapped = Com.hr(source.readback, RESOURCE_MAP, FD_MAP, 0, range, out);
            if (mapped < 0) throw new IllegalStateException("Map readback failed: 0x" + Integer.toHexString(mapped) + ", device removed reason: " + removedReason());
            MemorySegment data = out.get(ADDRESS, 0).reinterpret(4L * count);
            MemorySegment.copy(data, JAVA_INT, 0, target, 0, count);
            Com.call(source.readback, RESOURCE_UNMAP, FD_UNMAP, 0, Com.NULL);
        }
    }
    @Override public void release(Buffer buffer) {
        if (buffer instanceof Buf buf && buffers.remove(buf)) free(buf);
    }
    private static void checkCount(Buf buffer, int count, int length) {
        if (count < 0 || count > length || count > buffer.elements)
            throw new IllegalArgumentException("count " + count + " does not fit the array (" + length + ") or the buffer (" + buffer.elements + ")");
    }
    private static MemorySegment barrier(Arena scratch, MemorySegment resource, int before, int after) {
        MemorySegment barrier = scratch.allocate(32);
        writeBarrier(barrier, 0, resource, before, after);
        return barrier;
    }
    private static void writeBarrier(MemorySegment array, long offset, MemorySegment resource, int before, int after) {
        array.set(JAVA_INT, offset, BARRIER_TRANSITION);
        array.set(JAVA_INT, offset + 4, 0);
        array.set(ADDRESS, offset + 8, resource);
        array.set(JAVA_INT, offset + 16, BARRIER_ALL_SUBRESOURCES);
        array.set(JAVA_INT, offset + 20, before);
        array.set(JAVA_INT, offset + 24, after);
    }
    //endregion

    //region Execution
    @Override public void dispatch(int width, int height, Buffer[] inputs, Buffer output, int[] ip, double[] dp) {
        if (width <= 0 || height <= 0) return;

        int stripRows = Com.STRIP_ROWS;
        int stripCount = (height + stripRows - 1) / stripRows;
        ensureConstantCapacity(stripCount);
        long constantBaseAddress = gpuAddress(constant);
        for (int strip = 0, firstRow = 0; firstRow < height; strip++, firstRow += stripRows) {
            MemorySegment constants = constantMapped.asSlice((long) strip * CONSTANT_UPLOAD_BYTES, CONSTANT_UPLOAD_BYTES);
            Com.packParams(constants, ip, dp);
            Com.packTile(constants, firstRow);
        }

        Buf out = (Buf) output;
        long[] inputAddresses = new long[inputs.length];
        for (int i = 0; i < inputs.length; i++) inputAddresses[i] = gpuAddress(((Buf) inputs[i]).resource);
        long outputAddress = gpuAddress(out.resource);
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment toCopy = barrier(scratch, out.resource, STATE_UAV, STATE_COPY_SOURCE);
            MemorySegment toUav = barrier(scratch, out.resource, STATE_COPY_SOURCE, STATE_UAV);
            beginRecording();
            recordInputCopies(scratch, inputs);
            Com.call(list, LIST_SET_ROOT_SIGNATURE, FD_SET_OBJECT, rootSignature);
            Com.call(list, LIST_SET_PIPELINE, FD_SET_OBJECT, pipeline);
            for (int k = 0; k < inputAddresses.length; k++) Com.call(list, LIST_SET_ROOT_SRV, FD_SET_ROOT_VA, 1 + k, inputAddresses[k]);
            Com.call(list, LIST_SET_ROOT_UAV, FD_SET_ROOT_VA, 1 + INPUTS, outputAddress);

            Com.call(list, LIST_END_QUERY, FD_END_QUERY, queryHeap, QUERY_TYPE_TIMESTAMP, 0);
            for (int strip = 0, firstRow = 0; firstRow < height; strip++, firstRow += stripRows) {
                int rows = Math.min(stripRows, height - firstRow);
                long cbvAddress = constantBaseAddress + (long) strip * CONSTANT_UPLOAD_BYTES;
                Com.call(list, LIST_SET_ROOT_CBV, FD_SET_ROOT_VA, 0, cbvAddress);
                Com.call(list, LIST_DISPATCH, FD_DISPATCH, (width + THREADS - 1) / THREADS, (rows + THREADS - 1) / THREADS, 1);
            }
            Com.call(list, LIST_END_QUERY, FD_END_QUERY, queryHeap, QUERY_TYPE_TIMESTAMP, 1);
            Com.call(list, LIST_RESOLVE_QUERY_DATA, FD_RESOLVE_QUERY, queryHeap, QUERY_TYPE_TIMESTAMP, 0, 2, timings, 0L);
            Com.call(list, LIST_BARRIER, FD_BARRIER, 1, toCopy);
            Com.call(list, LIST_COPY_BUFFER, FD_COPY_REGION, out.readback, 0L, out.resource, 0L, out.bytes);
            Com.call(list, LIST_BARRIER, FD_BARRIER, 1, toUav);
            submitAndWait();
        }
        for (Buffer input : inputs) ((Buf) input).dirty = false;
        reportFrame();
    }
    private void ensureConstantCapacity(int strips) {
        int required = Math.max(1, strips);
        if (constant != null && constantCapacityStrips >= required) return;
        if (constant != null) Com.release(constant);
        long bytes = (long) required * CONSTANT_UPLOAD_BYTES;
        constant = committed(HEAP_UPLOAD, bytes, 0, STATE_GENERIC_READ);
        constantMapped = map(constant, bytes);
        constantCapacityStrips = required;
    }
    private void recordInputCopies(Arena scratch, Buffer[] inputs) {
        List<Buf> changed = new ArrayList<>();
        for (Buffer input : inputs) if (((Buf) input).dirty) changed.add((Buf) input);
        if (changed.isEmpty()) return;
        MemorySegment toCopy = scratch.allocate(32L * changed.size());
        MemorySegment toShader = scratch.allocate(32L * changed.size());
        for (int i = 0; i < changed.size(); i++) {
            writeBarrier(toCopy, 32L * i, changed.get(i).resource, STATE_NON_PIXEL_SHADER_RESOURCE, STATE_COPY_DEST);
            writeBarrier(toShader, 32L * i, changed.get(i).resource, STATE_COPY_DEST, STATE_NON_PIXEL_SHADER_RESOURCE);
        }
        Com.call(list, LIST_BARRIER, FD_BARRIER, changed.size(), toCopy);
        for (Buf buf : changed) Com.call(list, LIST_COPY_BUFFER, FD_COPY_REGION, buf.resource, 0L, buf.staging, 0L, buf.bytes);
        Com.call(list, LIST_BARRIER, FD_BARRIER, changed.size(), toShader);
    }
    private void reportFrame() {
        long begin = timingsMapped.getAtIndex(JAVA_LONG, 0);
        long end = timingsMapped.getAtIndex(JAVA_LONG, 1);
        gpuMillisecondsSum += (end - begin) * 1000.0 / timestampFrequency;
        frames++;
        if (frames % REPORT_EVERY == 0) {
            Project.OpenCl.GpuRuntime.log(String.format(Locale.ROOT,
                    "[DirectX12] GPU time: %.3f ms per frame, average over the last %d frames", gpuMillisecondsSum / REPORT_EVERY, REPORT_EVERY));
            gpuMillisecondsSum = 0;
        }
    }
    private String removedReason() {
        try { return "0x" + Integer.toHexString(Com.hr(device, DEVICE_REMOVED_REASON, FD_HR_SELF)); }
        catch (RuntimeException exception) { return "unknown (" + exception.getMessage() + ")"; }
    }
    private void beginRecording() {
        Com.check(Com.hr(allocator, ALLOCATOR_RESET, FD_HR_SELF), "CommandAllocator::Reset");
        Com.check(Com.hr(list, LIST_RESET, FD_RESET, allocator, Com.NULL), "CommandList::Reset");
    }
    private void submitAndWait() {
        Com.check(Com.hr(list, LIST_CLOSE, FD_HR_SELF), "CommandList::Close");
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment lists = scratch.allocate(ADDRESS.byteSize());
            lists.set(ADDRESS, 0, list);
            Com.call(queue, QUEUE_EXECUTE, FD_EXECUTE, 1, lists);
            fenceValue++;
            Com.check(Com.hr(queue, QUEUE_SIGNAL, FD_SIGNAL, fence, fenceValue), "CommandQueue::Signal");
            Com.check(Com.hr(fence, FENCE_SET_EVENT, FD_SET_EVENT, fenceValue, event), "Fence::SetEventOnCompletion");
            MethodHandle wait = Com.export("kernel32.dll", "WaitForSingleObject", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
            int result = (Integer) Com.invoke(wait, event, -1);
            if (result != 0) throw new IllegalStateException("waiting for the GPU failed: " + result);
        }
    }
    //endregion

    //region Lifecycle
    @Override public void close() {
        for (Buf buf : buffers) free(buf);
        buffers.clear();
        if (timings != null) Com.release(timings);
        if (queryHeap != null) Com.release(queryHeap);
        if (constant != null) Com.release(constant);
        if (pipeline != null) Com.release(pipeline);
        if (rootSignature != null) Com.release(rootSignature);
        if (fence != null) Com.release(fence);
        if (list != null) Com.release(list);
        if (allocator != null) Com.release(allocator);
        if (queue != null) Com.release(queue);
        if (device != null) Com.release(device);
        if (event != null && event.address() != 0) {
            MethodHandle close = Com.export("kernel32.dll", "CloseHandle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
            Com.invoke(close, event);
        }
        timings = queryHeap = constant = pipeline = rootSignature = fence = list = allocator = queue = device = null;
        event = null;
    }
    private static void free(Buf buf) {
        Com.release(buf.readback);
        Com.release(buf.staging);
        Com.release(buf.resource);
    }
    //endregion

    //region Buffer Type
    private static final class Buf implements Buffer {
        final MemorySegment resource, mapped;
        final long elements, bytes;
        final Kind kind;
        final boolean output;
        final MemorySegment staging;
        boolean dirty;
        MemorySegment readback;

        Buf(MemorySegment resource, MemorySegment staging, MemorySegment mapped, long elements, Kind kind, boolean output) {
            this.resource = resource;
            this.staging = staging;
            this.mapped = mapped;
            this.elements = elements;
            this.bytes = 4L * elements;
            this.kind = kind;
            this.output = output;
        }
        @Override public long elements() { return elements; }
        @Override public Kind kind() { return kind; }
    }
    //endregion
}