package Project.Gpu;

import java.io.IOException;
import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static java.lang.foreign.ValueLayout.*;

public final class VulkanComputeDevice implements ComputeDevice {
    private static final int THREADS = 8, STRIP_ROWS = 128, PUSH_BYTES = 128;
    private static final int STAGE_COMPUTE = 0x20, QUEUE_COMPUTE = 0x2;
    private static final int BUFFER_USAGE_STORAGE = 0x20;
    private static final int MEMORY_DEVICE_LOCAL = 0x1, MEMORY_HOST_VISIBLE = 0x2, MEMORY_HOST_COHERENT = 0x4, MEMORY_HOST_CACHED = 0x8;
    private static final int DESCRIPTOR_STORAGE_BUFFER = 7;
    private static final long WHOLE_SIZE = -1L;

    private final Api api = Api.INSTANCE;
    private final MemorySegment instance, physical, device, queue, commandBuffer;
    private final int queueFamily, inputs;
    private final MemorySegment commandPool;
    private final long fence, descriptorLayout, descriptorPool, descriptorSet, pipelineLayout, shaderModule, pipeline;
    private final Arena persistentArena = Arena.ofShared();
    private final MemorySegment memoryProperties;
    private final List<VkBuffer> buffers = new ArrayList<>();
    private VkBuffer[] describedInputs;
    private VkBuffer describedOutput;
    private boolean closed;

    private VulkanComputeDevice(String kernel, byte[] spirv) {
        inputs = inputCount(kernel);
        try (Arena a = Arena.ofConfined()) {
            MemorySegment app = zalloc(a,48, 8);
            app.set(JAVA_INT, 0, 0);
            app.set(ADDRESS, 16, cString(a, "RCJMS"));
            app.set(JAVA_INT, 24, 1);
            app.set(ADDRESS, 32, cString(a, "RCJMS Vulkan compute"));
            app.set(JAVA_INT, 40, 1);
            app.set(JAVA_INT, 44, (1 << 22) | (1 << 12));
            MemorySegment ici = zalloc(a,64, 8);
            ici.set(JAVA_INT, 0, 1);
            ici.set(ADDRESS, 24, app);
            MemorySegment instanceOut = zalloc(a,ADDRESS);
            check((int) invoke(api.createInstance, ici, MemorySegment.NULL, instanceOut), "vkCreateInstance");
            instance = instanceOut.get(ADDRESS, 0);

            MemorySegment physicalCount = zalloc(a,JAVA_INT);
            check((int) invoke(api.enumeratePhysicalDevices, instance, physicalCount, MemorySegment.NULL), "vkEnumeratePhysicalDevices(count)");
            int deviceCount = physicalCount.get(JAVA_INT, 0);
            if (deviceCount == 0) throw new IllegalStateException("Vulkan reports no physical devices");
            MemorySegment physicals = zalloc(a,8L * deviceCount, 8);
            check((int) invoke(api.enumeratePhysicalDevices, instance, physicalCount, physicals), "vkEnumeratePhysicalDevices");
            MemorySegment selected = MemorySegment.NULL;
            int selectedQueue = -1;
            for (int i = 0; i < deviceCount && selectedQueue < 0; i++) {
                MemorySegment candidate = physicals.getAtIndex(ADDRESS, i);
                MemorySegment count = zalloc(a,JAVA_INT);
                invoke(api.getQueueFamilies, candidate, count, MemorySegment.NULL);
                int familyCount = count.get(JAVA_INT, 0);
                MemorySegment families = zalloc(a,24L * Math.max(1, familyCount), 8);
                invoke(api.getQueueFamilies, candidate, count, families);
                for (int f = 0; f < familyCount; f++) {
                    long at = 24L * f;
                    if ((families.get(JAVA_INT, at) & QUEUE_COMPUTE) != 0 && families.get(JAVA_INT, at + 4) > 0) {
                        selected = candidate;
                        selectedQueue = f;
                        break;
                    }
                }
            }
            if (selectedQueue < 0) throw new IllegalStateException("no Vulkan compute queue");
            physical = selected;
            queueFamily = selectedQueue;
            memoryProperties = persistentArena.allocate(520, 8);
            invoke(api.getMemoryProperties, physical, memoryProperties);
            boolean hasCoherentMemory = findMemoryType(0xFFFFFFFF, MEMORY_HOST_VISIBLE | MEMORY_HOST_COHERENT, false) >= 0;
            if (!hasCoherentMemory && findMemoryType(0xFFFFFFFF, MEMORY_HOST_VISIBLE, false) < 0)
                throw new IllegalStateException("Vulkan device has no host-visible memory for compute buffers");

            MemorySegment priority = zalloc(a,JAVA_FLOAT);
            priority.set(JAVA_FLOAT, 0, 1f);
            MemorySegment queueInfo = zalloc(a,40, 8);
            queueInfo.set(JAVA_INT, 0, 2);
            queueInfo.set(JAVA_INT, 20, queueFamily);
            queueInfo.set(JAVA_INT, 24, 1);
            queueInfo.set(ADDRESS, 32, priority);
            MemorySegment deviceInfo = zalloc(a,72, 8);
            deviceInfo.set(JAVA_INT, 0, 3);
            deviceInfo.set(JAVA_INT, 20, 1);
            deviceInfo.set(ADDRESS, 24, queueInfo);
            MemorySegment deviceOut = zalloc(a,ADDRESS);
            check((int) invoke(api.createDevice, physical, deviceInfo, MemorySegment.NULL, deviceOut), "vkCreateDevice");
            device = deviceOut.get(ADDRESS, 0);
            MemorySegment queueOut = zalloc(a,ADDRESS);
            invoke(api.getDeviceQueue, device, queueFamily, 0, queueOut);
            queue = queueOut.get(ADDRESS, 0);

            MemorySegment poolInfo = zalloc(a,24, 8);
            poolInfo.set(JAVA_INT, 0, 39);
            poolInfo.set(JAVA_INT, 16, 0x2);
            poolInfo.set(JAVA_INT, 20, queueFamily);
            MemorySegment poolOut = zalloc(a,ADDRESS);
            check((int) invoke(api.createCommandPool, device, poolInfo, MemorySegment.NULL, poolOut), "vkCreateCommandPool");
            commandPool = poolOut.get(ADDRESS, 0);

            MemorySegment commandInfo = zalloc(a,40, 8);
            commandInfo.set(JAVA_INT, 0, 40);
            commandInfo.set(ADDRESS, 16, commandPool);
            commandInfo.set(JAVA_INT, 24, 0);
            commandInfo.set(JAVA_INT, 28, 1);
            MemorySegment commandOut = zalloc(a,ADDRESS);
            check((int) invoke(api.allocateCommandBuffers, device, commandInfo, commandOut), "vkAllocateCommandBuffers");
            commandBuffer = commandOut.get(ADDRESS, 0);

            MemorySegment fenceInfo = zalloc(a,24, 8);
            fenceInfo.set(JAVA_INT, 0, 8);
            MemorySegment fenceOut = zalloc(a,JAVA_LONG);
            check((int) invoke(api.createFence, device, fenceInfo, MemorySegment.NULL, fenceOut), "vkCreateFence");
            fence = fenceOut.get(JAVA_LONG, 0);

            descriptorLayout = createDescriptorLayout(a);
            descriptorPool = createDescriptorPool(a);
            descriptorSet = allocateDescriptorSet(a);
            pipelineLayout = createPipelineLayout(a);
            shaderModule = createShaderModule(a, spirv);
            pipeline = createPipeline(a, kernel);
        }
    }

    public static VulkanComputeDevice open(String kernel) { return new VulkanComputeDevice(kernel, readSpirv(kernel)); }
    public static boolean isAvailable() { try { return Api.INSTANCE != null; } catch (Throwable ignored) { return false; } }

    public static String unavailableReason() {
        try { Api ignored = Api.INSTANCE; return ""; }
        catch (Throwable error) { return error.getMessage() == null ? "Vulkan loader is unavailable" : error.getMessage(); }
    }

    @Override public String name() { return "Vulkan"; }
    @Override public Buffer buffer(long elements, Kind kind) {
        requireOpen();
        VkBuffer buffer = createBuffer(elements, kind, BUFFER_USAGE_STORAGE | 0x2, 0x1);
        buffers.add(buffer);
        return buffer;
    }
    @Override public Buffer outputBuffer(long elements) {
        requireOpen();
        VkBuffer buffer = createBuffer(elements, Kind.INT, BUFFER_USAGE_STORAGE | 0x1, 0x2);
        buffers.add(buffer);
        return buffer;
    }
    @Override public void upload(Buffer buffer, int[] values, int count) {
        VkBuffer target = checked(buffer, count, values.length);
        MemorySegment.copy(values, 0, target.stagingMapped, JAVA_INT, 0, count);
        target.dirty = true;
    }
    @Override public void upload(Buffer buffer, double[] values, int count) {
        VkBuffer target = checked(buffer, count, values.length);
        float[] narrowed = new float[count];
        for (int i = 0; i < count; i++) narrowed[i] = (float) values[i];
        MemorySegment.copy(narrowed, 0, target.stagingMapped, JAVA_FLOAT, 0, count);
        target.dirty = true;
    }
    @Override public void download(Buffer buffer, int[] target, int count) {
        VkBuffer source = checked(buffer, count, target.length);
        if (!source.stagingCoherent) invalidate(source);
        MemorySegment.copy(source.stagingMapped, JAVA_INT, 0, target, 0, count);
    }
    @Override public void release(Buffer buffer) { if (buffer instanceof VkBuffer target && buffers.remove(target)) destroyBuffer(target); }
    @Override public synchronized void dispatch(int width, int height, Buffer[] inputs, Buffer output, int[] ip, double[] dp) {
        requireOpen();
        if (width <= 0 || height <= 0) return;
        if (inputs.length != this.inputs) throw new IllegalArgumentException("" + inputs.length + " inputs; " + this.inputs + " required by the Vulkan shader");
        VkBuffer out = checked(output, width * (long) height, Integer.MAX_VALUE);
        VkBuffer[] in = new VkBuffer[inputs.length];
        for (int i = 0; i < inputs.length; i++) in[i] = checked(inputs[i], 0, Integer.MAX_VALUE);
        updateDescriptors(in, out);
        for (VkBuffer buffer : in) if (!buffer.stagingCoherent && buffer.dirty) flush(buffer);

        try (Arena a = Arena.ofConfined()) {
            MemorySegment cmd = commandBuffer;
            check((int) invoke(api.resetCommandBuffer, cmd, 0), "vkResetCommandBuffer");
            MemorySegment begin = zalloc(a,32, 8);
            begin.set(JAVA_INT, 0, 42);
            begin.set(JAVA_INT, 16, 0x1);
            check((int) invoke(api.beginCommandBuffer, cmd, begin), "vkBeginCommandBuffer");

            recordUploadBarriers(a, cmd, in);
            for (VkBuffer buffer : in) if (buffer.dirty) copyBuffer(a, cmd, buffer.stagingHandle, buffer.handle, buffer.bytes);
            recordComputeBarriers(a, cmd, in, out);
            invoke(api.cmdBindPipeline, cmd, 1, pipeline);
            MemorySegment set = zalloc(a,JAVA_LONG);
            set.set(JAVA_LONG, 0, descriptorSet);
            invoke(api.cmdBindDescriptorSets, cmd, 1, pipelineLayout, 0, 1, set, 0, MemorySegment.NULL);

            for (int firstRow = 0; firstRow < height; firstRow += STRIP_ROWS) {
                MemorySegment constants = zalloc(a,PUSH_BYTES, 16);
                Com.packParams(constants, ip, dp);
                Com.packTile(constants, firstRow);
                invoke(api.cmdPushConstants, cmd, pipelineLayout, STAGE_COMPUTE, 0, PUSH_BYTES, constants);
                int rows = Math.min(STRIP_ROWS, height - firstRow);
                invoke(api.cmdDispatch, cmd, (width + THREADS - 1) / THREADS, (rows + THREADS - 1) / THREADS, 1);
            }

            recordReadbackBarrier(a, cmd, out);
            copyBuffer(a, cmd, out.handle, out.stagingHandle, out.bytes);
            recordHostReadBarrier(a, cmd, out);
            check((int) invoke(api.endCommandBuffer, cmd), "vkEndCommandBuffer");
            MemorySegment commands = zalloc(a,ADDRESS);
            commands.set(ADDRESS, 0, cmd);
            MemorySegment submit = zalloc(a,72, 8);
            submit.set(JAVA_INT, 0, 4);
            submit.set(JAVA_INT, 40, 1);
            submit.set(ADDRESS, 48, commands);
            check((int) invoke(api.queueSubmit, queue, 1, submit, fence), "vkQueueSubmit");
            MemorySegment fenceArray = zalloc(a,JAVA_LONG);
            fenceArray.set(JAVA_LONG, 0, fence);
            check((int) invoke(api.waitForFences, device, 1, fenceArray, 1, -1L), "vkWaitForFences");
            check((int) invoke(api.resetFences, device, 1, fenceArray), "vkResetFences");
        }
        for (VkBuffer buffer : in) buffer.dirty = false;
        out.dirty = false;
    }

    private void recordUploadBarriers(Arena a, MemorySegment cmd, VkBuffer[] inputs) {
        int count = 0;
        for (VkBuffer buffer : inputs) if (buffer.dirty) count += 2;
        if (count == 0) return;
        MemorySegment barriers = zalloc(a,56L * count,8);
        int offset = 0;
        for (VkBuffer buffer : inputs) if (buffer.dirty) {
            putBufferBarrier(barriers, offset, buffer.stagingHandle, 0x4000, 0x800); offset += 56;
            putBufferBarrier(barriers, offset, buffer.handle, 0x20, 0x1000); offset += 56;
        }
        invoke(api.cmdPipelineBarrier, cmd, 0x4800, 0x1000, 0, 0, MemorySegment.NULL, count, barriers, 0, MemorySegment.NULL);
    }

    private void recordComputeBarriers(Arena a, MemorySegment cmd, VkBuffer[] inputs, VkBuffer output) {
        int count = 1;
        for (VkBuffer buffer : inputs) if (buffer.dirty) count++;
        MemorySegment barriers = zalloc(a,56L * count,8);
        int offset = 0;
        for (VkBuffer buffer : inputs) if (buffer.dirty) {
            putBufferBarrier(barriers, offset, buffer.handle, 0x1000, 0x20); offset += 56;
        }
        putBufferBarrier(barriers, offset, output.handle, 0x800, 0x40);
        invoke(api.cmdPipelineBarrier, cmd, 0x1000, 0x800, 0, 0, MemorySegment.NULL, count, barriers, 0, MemorySegment.NULL);
    }
    private void recordReadbackBarrier(Arena a, MemorySegment cmd, VkBuffer output) {
        MemorySegment barrier = zalloc(a,56,8);
        putBufferBarrier(barrier, 0, output.handle, 0x40, 0x800);
        invoke(api.cmdPipelineBarrier, cmd, 0x800, 0x1000, 0, 0, MemorySegment.NULL, 1, barrier, 0, MemorySegment.NULL);
    }
    private void recordHostReadBarrier(Arena a, MemorySegment cmd, VkBuffer output) {
        MemorySegment barrier = zalloc(a,56,8);
        putBufferBarrier(barrier, 0, output.stagingHandle, 0x1000, 0x2000);
        invoke(api.cmdPipelineBarrier, cmd, 0x1000, 0x4000, 0, 0, MemorySegment.NULL, 1, barrier, 0, MemorySegment.NULL);
    }
    private static void putBufferBarrier(MemorySegment barriers, long at, long handle, int srcAccess, int dstAccess) {
        barriers.set(JAVA_INT, at, 44);
        barriers.set(JAVA_INT, at + 16, srcAccess);
        barriers.set(JAVA_INT, at + 20, dstAccess);
        barriers.set(JAVA_INT, at + 24, -1);
        barriers.set(JAVA_INT, at + 28, -1);
        barriers.set(JAVA_LONG, at + 32, handle);
        barriers.set(JAVA_LONG, at + 40, 0);
        barriers.set(JAVA_LONG, at + 48, WHOLE_SIZE);
    }
    private void copyBuffer(Arena a, MemorySegment cmd, long source, long destination, long bytes) {
        MemorySegment region = zalloc(a,24,8);
        region.set(JAVA_LONG,16,bytes);
        invoke(api.cmdCopyBuffer,cmd,source,destination,1,region);
    }
    private void updateDescriptors(VkBuffer[] inputs, VkBuffer output) {
        if (describedOutput == output && Arrays.equals(describedInputs, inputs)) return;
        try (Arena a = Arena.ofConfined()) {
            int count = inputs.length + 1;
            MemorySegment infos = zalloc(a,24L * count, 8);
            MemorySegment writes = zalloc(a,64L * count, 8);
            for (int i = 0; i < count; i++) {
                VkBuffer buffer = i < inputs.length ? inputs[i] : output;
                long infoAt = 24L * i;
                infos.set(JAVA_LONG, infoAt, buffer.handle);
                infos.set(JAVA_LONG, infoAt + 8, 0);
                infos.set(JAVA_LONG, infoAt + 16, buffer.bytes);
                long writeAt = 64L * i;
                writes.set(JAVA_INT, writeAt, 35);
                writes.set(JAVA_LONG, writeAt + 16, descriptorSet);
                writes.set(JAVA_INT, writeAt + 24, i < inputs.length ? i + 1 : 17);
                writes.set(JAVA_INT, writeAt + 32, 1);
                writes.set(JAVA_INT, writeAt + 36, DESCRIPTOR_STORAGE_BUFFER);
                writes.set(ADDRESS, writeAt + 48, infos.asSlice(infoAt, 24));
            }
            invoke(api.updateDescriptorSets, device, count, writes, 0, MemorySegment.NULL);
        }
        describedInputs = inputs.clone();
        describedOutput = output;
    }

    private long createDescriptorLayout(Arena a) {
        MemorySegment bindings = zalloc(a,24L * (inputs + 1), 8);
        for (int i = 0; i < inputs; i++) {
            long at = 24L * i;
            bindings.set(JAVA_INT, at, i + 1);
            bindings.set(JAVA_INT, at + 4, DESCRIPTOR_STORAGE_BUFFER);
            bindings.set(JAVA_INT, at + 8, 1);
            bindings.set(JAVA_INT, at + 12, STAGE_COMPUTE);
        }
        long outputAt = 24L * inputs;
        bindings.set(JAVA_INT, outputAt, 17);
        bindings.set(JAVA_INT, outputAt + 4, DESCRIPTOR_STORAGE_BUFFER);
        bindings.set(JAVA_INT, outputAt + 8, 1);
        bindings.set(JAVA_INT, outputAt + 12, STAGE_COMPUTE);
        MemorySegment info = zalloc(a,32, 8);
        info.set(JAVA_INT, 0, 32);
        info.set(JAVA_INT, 20, inputs + 1);
        info.set(ADDRESS, 24, bindings);
        MemorySegment out = zalloc(a,JAVA_LONG);
        check((int) invoke(api.createDescriptorSetLayout, device, info, MemorySegment.NULL, out), "vkCreateDescriptorSetLayout");
        return out.get(JAVA_LONG, 0);
    }
    private long createDescriptorPool(Arena a) {
        MemorySegment sizes = zalloc(a,8, 8);
        sizes.set(JAVA_INT, 0, DESCRIPTOR_STORAGE_BUFFER);
        sizes.set(JAVA_INT, 4, inputs + 1);
        MemorySegment info = zalloc(a,40, 8);
        info.set(JAVA_INT, 0, 33);
        info.set(JAVA_INT, 20, 1);
        info.set(JAVA_INT, 24, 1);
        info.set(ADDRESS, 32, sizes);
        MemorySegment out = zalloc(a,JAVA_LONG);
        check((int) invoke(api.createDescriptorPool, device, info, MemorySegment.NULL, out), "vkCreateDescriptorPool");
        return out.get(JAVA_LONG, 0);
    }
    private long allocateDescriptorSet(Arena a) {
        MemorySegment layouts = zalloc(a,JAVA_LONG);
        layouts.set(JAVA_LONG, 0, descriptorLayout);
        MemorySegment info = zalloc(a,40, 8);
        info.set(JAVA_INT, 0, 34);
        info.set(JAVA_LONG, 16, descriptorPool);
        info.set(JAVA_INT, 24, 1);
        info.set(ADDRESS, 32, layouts);
        MemorySegment out = zalloc(a,JAVA_LONG);
        check((int) invoke(api.allocateDescriptorSets, device, info, out), "vkAllocateDescriptorSets");
        return out.get(JAVA_LONG, 0);
    }
    private long createPipelineLayout(Arena a) {
        MemorySegment setLayouts = zalloc(a,JAVA_LONG);
        setLayouts.set(JAVA_LONG, 0, descriptorLayout);
        MemorySegment range = zalloc(a,12, 4);
        range.set(JAVA_INT, 0, STAGE_COMPUTE);
        range.set(JAVA_INT, 4, 0);
        range.set(JAVA_INT, 8, PUSH_BYTES);
        MemorySegment info = zalloc(a,48, 8);
        info.set(JAVA_INT, 0, 30);
        info.set(JAVA_INT, 20, 1);
        info.set(ADDRESS, 24, setLayouts);
        info.set(JAVA_INT, 32, 1);
        info.set(ADDRESS, 40, range);
        MemorySegment out = zalloc(a,JAVA_LONG);
        check((int) invoke(api.createPipelineLayout, device, info, MemorySegment.NULL, out), "vkCreatePipelineLayout");
        return out.get(JAVA_LONG, 0);
    }
    private long createShaderModule(Arena a, byte[] spirv) {
        if (spirv.length == 0 || (spirv.length & 3) != 0) throw new IllegalArgumentException("invalid SPIR-V bytecode");
        MemorySegment code = zalloc(a,spirv.length, 4);
        MemorySegment.copy(spirv, 0, code, JAVA_BYTE, 0, spirv.length);
        MemorySegment info = zalloc(a,40, 8);
        info.set(JAVA_INT, 0, 16);
        info.set(JAVA_LONG, 24, spirv.length);
        info.set(ADDRESS, 32, code);
        MemorySegment out = zalloc(a,JAVA_LONG);
        check((int) invoke(api.createShaderModule, device, info, MemorySegment.NULL, out), "vkCreateShaderModule");
        return out.get(JAVA_LONG, 0);
    }
    private long createPipeline(Arena a, String kernel) {
        MemorySegment stage = zalloc(a,48, 8);
        stage.set(JAVA_INT, 0, 18);
        stage.set(JAVA_INT, 20, STAGE_COMPUTE);
        stage.set(JAVA_LONG, 24, shaderModule);
        stage.set(ADDRESS, 32, cString(a, kernel));
        MemorySegment info = zalloc(a,96, 8);
        info.set(JAVA_INT, 0, 29);
        MemorySegment.copy(stage, JAVA_BYTE, 0, info, JAVA_BYTE, 24, 48);
        info.set(JAVA_LONG, 72, pipelineLayout);
        info.set(JAVA_INT, 88, -1);
        MemorySegment out = zalloc(a,JAVA_LONG);
        check((int) invoke(api.createComputePipelines, device, 0L, 1, info, MemorySegment.NULL, out), "vkCreateComputePipelines");
        return out.get(JAVA_LONG, 0);
    }
    private VkBuffer createBuffer(long elements, Kind kind, int usage, int stagingUsage) {
        long count = Math.max(1, elements), bytes = 4L * count;
        try (Arena a = Arena.ofConfined()) {
            Allocation gpu = createAllocation(a, bytes, usage, MEMORY_DEVICE_LOCAL, MEMORY_DEVICE_LOCAL, false);
            Allocation staging = createAllocation(a, bytes, stagingUsage, MEMORY_HOST_VISIBLE, MEMORY_HOST_CACHED, true);
            boolean stagingCoherent = (memoryProperties.get(JAVA_INT, 4L + 8L * staging.memoryType) & MEMORY_HOST_COHERENT) != 0;
            MemorySegment mappedOut = zalloc(a,ADDRESS);
            check((int) invoke(api.mapMemory, device, staging.memory, 0L, WHOLE_SIZE, 0, mappedOut), "vkMapMemory(staging)");
            MemorySegment mapped = mappedOut.get(ADDRESS, 0).reinterpret(bytes);
            if (elements <= 0) {
                if (kind == Kind.FLOAT) mapped.set(JAVA_FLOAT, 0, 0f);
                else mapped.set(JAVA_INT, 0, 0);
            }
            return new VkBuffer(gpu.handle, gpu.memory, staging.handle, staging.memory, mapped, bytes, count, kind, stagingCoherent, elements <= 0);
        }
    }
    private Allocation createAllocation(Arena a, long bytes, int usage, int requiredMemory, int preferredMemory, boolean allowFallback) {
        MemorySegment info = zalloc(a,56,8);
        info.set(JAVA_INT,0,12);
        info.set(JAVA_LONG,24,bytes);
        info.set(JAVA_INT,32,usage);
        MemorySegment bufferOut = zalloc(a,JAVA_LONG);
        check((int)invoke(api.createBuffer,device,info,MemorySegment.NULL,bufferOut),"vkCreateBuffer");
        long handle=bufferOut.get(JAVA_LONG,0);
        MemorySegment req=zalloc(a,24,8);
        invoke(api.getBufferMemoryRequirements,device,handle,req);
        long allocationBytes=req.get(JAVA_LONG,0);
        int typeBits=req.get(JAVA_INT,16);
        int memoryType=findPreferredMemoryType(typeBits,requiredMemory,preferredMemory);
        if(memoryType<0) memoryType=findMemoryType(typeBits,requiredMemory,false);
        if(memoryType<0 && allowFallback) {
            memoryType=findMemoryType(typeBits,MEMORY_HOST_VISIBLE,false);
            if(memoryType<0) memoryType=findMemoryType(typeBits,0,true);
        }
        if(memoryType<0) throw new IllegalStateException("Vulkan buffer has no compatible memory type (required flags 0x"+Integer.toHexString(requiredMemory)+")");
        MemorySegment allocate=zalloc(a,32,8);
        allocate.set(JAVA_INT,0,5);
        allocate.set(JAVA_LONG,16,allocationBytes);
        allocate.set(JAVA_INT,24,memoryType);
        MemorySegment memoryOut=zalloc(a,JAVA_LONG);
        check((int)invoke(api.allocateMemory,device,allocate,MemorySegment.NULL,memoryOut),"vkAllocateMemory");
        long memory=memoryOut.get(JAVA_LONG,0);
        check((int)invoke(api.bindBufferMemory,device,handle,memory,0L),"vkBindBufferMemory");
        return new Allocation(handle,memory,memoryType);
    }
    private int findMemoryType(int typeBits, int required, boolean fail) {
        int count = memoryProperties.get(JAVA_INT, 0);
        for (int i = 0; i < count; i++) {
            if ((typeBits & (1 << i)) == 0) continue;
            int flags = memoryProperties.get(JAVA_INT, 4L + 8L * i);
            if ((flags & required) == required) return i;
        }
        if (fail) throw new IllegalStateException("Vulkan buffer has no host-visible memory type");
        return -1;
    }

    private int findPreferredMemoryType(int typeBits, int required, int preferred) {
        int count=memoryProperties.get(JAVA_INT,0);
        for(int i=0;i<count;i++) {
            if((typeBits&(1<<i))==0) continue;
            int flags=memoryProperties.get(JAVA_INT,4L+8L*i);
            if((flags&required)==required && (flags&preferred)==preferred) return i;
        }
        return -1;
    }

    private void flush(VkBuffer buffer) { mappedRange(buffer, api.flushMappedMemoryRanges, "vkFlushMappedMemoryRanges"); }
    private void invalidate(VkBuffer buffer) { mappedRange(buffer, api.invalidateMappedMemoryRanges, "vkInvalidateMappedMemoryRanges"); }
    private void mappedRange(VkBuffer buffer, MethodHandle fn, String what) {
        try (Arena a = Arena.ofConfined()) {
            MemorySegment range = zalloc(a,40, 8);
            range.set(JAVA_INT, 0, 6);
            range.set(JAVA_LONG, 16, buffer.stagingMemory);
            range.set(JAVA_LONG, 24, 0);
            range.set(JAVA_LONG, 32, WHOLE_SIZE);
            check((int) invoke(fn, device, 1, range), what);
        }
    }

    private void destroyBuffer(VkBuffer buffer) {
        invoke(api.unmapMemory, device, buffer.stagingMemory);
        invoke(api.destroyBuffer, device, buffer.handle, MemorySegment.NULL);
        invoke(api.freeMemory, device, buffer.memory, MemorySegment.NULL);
        invoke(api.destroyBuffer, device, buffer.stagingHandle, MemorySegment.NULL);
        invoke(api.freeMemory, device, buffer.stagingMemory, MemorySegment.NULL);
    }

    private VkBuffer checked(Buffer buffer, long count, int length) {
        requireOpen();
        if (!(buffer instanceof VkBuffer vk) || !buffers.contains(vk)) throw new IllegalStateException("buffer is released or belongs to another Vulkan device");
        if (count > vk.elements || count > length) throw new IllegalArgumentException("buffer element count exceeded");
        return vk;
    }

    private void requireOpen() { if (closed) throw new IllegalStateException("Vulkan compute device is closed"); }

    @Override public void close() {
        if (closed) return;
        closed = true;
        invoke(api.deviceWaitIdle, device);
        for (VkBuffer buffer : List.copyOf(buffers)) destroyBuffer(buffer);
        buffers.clear();
        invoke(api.destroyPipeline, device, pipeline, MemorySegment.NULL);
        invoke(api.destroyShaderModule, device, shaderModule, MemorySegment.NULL);
        invoke(api.destroyPipelineLayout, device, pipelineLayout, MemorySegment.NULL);
        invoke(api.destroyDescriptorPool, device, descriptorPool, MemorySegment.NULL);
        invoke(api.destroyDescriptorSetLayout, device, descriptorLayout, MemorySegment.NULL);
        invoke(api.destroyFence, device, fence, MemorySegment.NULL);
            invoke(api.destroyCommandPool, device, commandPool, MemorySegment.NULL);
        invoke(api.destroyDevice, device, MemorySegment.NULL);
        invoke(api.destroyInstance, instance, MemorySegment.NULL);
        persistentArena.close();
    }

    private static int inputCount(String kernel) {
        return switch (kernel) {
            case "dda_render" -> 11;
            case "r3d_render" -> 14;
            case "src_render" -> 13;
            case "rm_render" -> 15;
            case "mo_render" -> 14;
            case "rt_render" -> 14;
            default -> throw new IllegalArgumentException("unknown Vulkan engine kernel: " + kernel);
        };
    }

    private static byte[] readSpirv(String kernel) {
        String engine = switch (kernel) {
            case "dda_render" -> "DDAEngine";
            case "r3d_render" -> "Raster3DEngine";
            case "src_render" -> "SRCEngine";
            case "rm_render" -> "RayMarchingEngine";
            case "mo_render" -> "MoriartyEngine";
            case "rt_render" -> "RayTracingEngine";
            default -> throw new IllegalArgumentException("unknown Vulkan engine kernel: " + kernel);
        };
        String name = engine + ".spv";
        try (var in = VulkanComputeDevice.class.getResourceAsStream("/Engines/" + name)) {
            if (in != null) return in.readAllBytes();
            Path source = Path.of("src", "Engines", name);
            if (Files.isRegularFile(source)) return Files.readAllBytes(source);
            throw new IllegalStateException("missing Vulkan shader " + source);
        } catch (IOException exception) { throw new IllegalStateException("cannot read Vulkan shader " + name, exception); }
    }

    private static MemorySegment zalloc(Arena arena, MemoryLayout layout) {
        MemorySegment segment = arena.allocate(layout);
        segment.fill((byte) 0);
        return segment;
    }
    private static MemorySegment zalloc(Arena arena, long bytes) {
        MemorySegment segment = arena.allocate(bytes);
        segment.fill((byte) 0);
        return segment;
    }
    private static MemorySegment zalloc(Arena arena, long bytes, long alignment) {
        MemorySegment segment = arena.allocate(bytes, alignment);
        segment.fill((byte) 0);
        return segment;
    }
    private static MemorySegment cString(Arena arena, String value) {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        MemorySegment out = arena.allocate(bytes.length + 1L, 1);
        MemorySegment.copy(bytes, 0, out, JAVA_BYTE, 0, bytes.length);
        out.set(JAVA_BYTE, bytes.length, (byte) 0);
        return out;
    }

    private static Object invoke(MethodHandle method, Object... args) {
        try { return method.invokeWithArguments(args); }
        catch (RuntimeException | Error exception) { throw exception; }
        catch (Throwable throwable) { throw new IllegalStateException("Vulkan native call failed", throwable); }
    }
    private static void check(int result, String name) { if (result != 0) throw new IllegalStateException(name + " failed, VkResult " + result); }
    private record Allocation(long handle, long memory, int memoryType) {}
    private static final class VkBuffer implements Buffer {
        final long handle, memory, stagingHandle, stagingMemory, bytes, elements;
        final MemorySegment stagingMapped;
        final Kind kind;
        final boolean stagingCoherent;
        boolean dirty;
        VkBuffer(long handle, long memory, long stagingHandle, long stagingMemory, MemorySegment stagingMapped,
                 long bytes, long elements, Kind kind, boolean stagingCoherent, boolean dirty) {
            this.handle = handle; this.memory = memory; this.stagingHandle = stagingHandle; this.stagingMemory = stagingMemory;
            this.stagingMapped = stagingMapped; this.bytes = bytes; this.elements = elements; this.kind = kind;
            this.stagingCoherent = stagingCoherent; this.dirty = dirty;
        }
        @Override public long elements() { return elements; }
        @Override public Kind kind() { return kind; }
    }

    private static final class Api {
        static final Api INSTANCE = new Api();
        private final Linker linker = Linker.nativeLinker();
        private final SymbolLookup library = loadLibrary();
        final MethodHandle createInstance = fn("vkCreateInstance", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle enumeratePhysicalDevices = fn("vkEnumeratePhysicalDevices", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle getQueueFamilies = fn("vkGetPhysicalDeviceQueueFamilyProperties", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle getMemoryProperties = fn("vkGetPhysicalDeviceMemoryProperties", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        final MethodHandle createDevice = fn("vkCreateDevice", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle getDeviceQueue = fn("vkGetDeviceQueue", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, ADDRESS));
        final MethodHandle createCommandPool = fn("vkCreateCommandPool", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle allocateCommandBuffers = fn("vkAllocateCommandBuffers", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle createFence = fn("vkCreateFence", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle createDescriptorSetLayout = fn("vkCreateDescriptorSetLayout", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle createDescriptorPool = fn("vkCreateDescriptorPool", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle allocateDescriptorSets = fn("vkAllocateDescriptorSets", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle updateDescriptorSets = fn("vkUpdateDescriptorSets", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        final MethodHandle createPipelineLayout = fn("vkCreatePipelineLayout", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle createShaderModule = fn("vkCreateShaderModule", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle createComputePipelines = fn("vkCreateComputePipelines", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_INT, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle createBuffer = fn("vkCreateBuffer", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle getBufferMemoryRequirements = fn("vkGetBufferMemoryRequirements", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle allocateMemory = fn("vkAllocateMemory", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle bindBufferMemory = fn("vkBindBufferMemory", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG));
        final MethodHandle mapMemory = fn("vkMapMemory", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_LONG, JAVA_INT, ADDRESS));
        final MethodHandle unmapMemory = fn("vkUnmapMemory", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG));
        final MethodHandle flushMappedMemoryRanges = fn("vkFlushMappedMemoryRanges", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        final MethodHandle invalidateMappedMemoryRanges = fn("vkInvalidateMappedMemoryRanges", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        final MethodHandle resetCommandBuffer = fn("vkResetCommandBuffer", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT));
        final MethodHandle beginCommandBuffer = fn("vkBeginCommandBuffer", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        final MethodHandle cmdPipelineBarrier = fn("vkCmdPipelineBarrier", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        final MethodHandle cmdCopyBuffer = fn("vkCmdCopyBuffer", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, JAVA_LONG, JAVA_INT, ADDRESS));
        final MethodHandle cmdBindPipeline = fn("vkCmdBindPipeline", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_LONG));
        final MethodHandle cmdBindDescriptorSets = fn("vkCmdBindDescriptorSets", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_LONG, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        final MethodHandle cmdPushConstants = fn("vkCmdPushConstants", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS));
        final MethodHandle cmdDispatch = fn("vkCmdDispatch", FunctionDescriptor.ofVoid(ADDRESS, JAVA_INT, JAVA_INT, JAVA_INT));
        final MethodHandle endCommandBuffer = fn("vkEndCommandBuffer", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        final MethodHandle queueSubmit = fn("vkQueueSubmit", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_LONG));
        final MethodHandle waitForFences = fn("vkWaitForFences", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, JAVA_LONG));
        final MethodHandle resetFences = fn("vkResetFences", FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS));
        final MethodHandle deviceWaitIdle = fn("vkDeviceWaitIdle", FunctionDescriptor.of(JAVA_INT, ADDRESS));
        final MethodHandle destroyBuffer = fn("vkDestroyBuffer", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle freeMemory = fn("vkFreeMemory", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyPipeline = fn("vkDestroyPipeline", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyShaderModule = fn("vkDestroyShaderModule", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyPipelineLayout = fn("vkDestroyPipelineLayout", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyDescriptorPool = fn("vkDestroyDescriptorPool", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyDescriptorSetLayout = fn("vkDestroyDescriptorSetLayout", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyFence = fn("vkDestroyFence", FunctionDescriptor.ofVoid(ADDRESS, JAVA_LONG, ADDRESS));
        final MethodHandle destroyCommandPool = fn("vkDestroyCommandPool", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS, ADDRESS));
        final MethodHandle destroyDevice = fn("vkDestroyDevice", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));
        final MethodHandle destroyInstance = fn("vkDestroyInstance", FunctionDescriptor.ofVoid(ADDRESS, ADDRESS));

        private MethodHandle fn(String name, FunctionDescriptor descriptor) {
            MemorySegment symbol = library.find(name).orElseThrow(() -> new IllegalStateException("Vulkan loader is missing " + name));
            return linker.downcallHandle(symbol, descriptor);
        }

        private static SymbolLookup loadLibrary() {
            String os = System.getProperty("os.name", "").toLowerCase();
            String[] names = os.contains("win") ? new String[]{"vulkan-1.dll"}
                    : os.contains("mac") || os.contains("darwin") ? new String[]{"libvulkan.1.dylib", "libvulkan.dylib", "libvulkan.1.dylib"} : new String[]{"libvulkan.so.1", "libvulkan.so"};
            for (String name : names) {
                try { return SymbolLookup.libraryLookup(name, Arena.global()); }
                catch (IllegalArgumentException ignored) { }
            }
            throw new IllegalStateException("no Vulkan driver (Vulkan loader was not found; install a Vulkan runtime/driver)");
        }
    }
}