package Project.Gpu;

import Project.OpenCl.GpuRuntime;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class Accelerator {
    //region Variables
    private static volatile GpuBackend selected = GpuBackend.OPENCL;
    private static final Map<String, String> failures = new ConcurrentHashMap<>();
    //endregion

    //region Constructors
    private Accelerator() {}
    //endregion

    //region Selection
    public static GpuBackend selected() { return selected; }
    public static void select(GpuBackend backend) {
        selected = backend;
        GpuRuntime.setEnabled(backend == GpuBackend.OPENCL);
    }
    //endregion

    //region Health
    public static GpuRuntime.Health healthFor(GpuBackend backend, String engineId) {
        return switch (backend) {
            case NONE -> GpuRuntime.Health.OFF;
            case OPENCL -> GpuRuntime.healthFor(engineId);
            case VULKAN -> failed(backend, engineId) ? GpuRuntime.Health.UNAVAILABLE : GpuRuntime.Health.READY;
            case DIRECTX11, DIRECTX12 -> failed(backend, engineId) ? GpuRuntime.Health.UNAVAILABLE : GpuRuntime.Health.READY;
        };
    }
    public static String reasonFor(GpuBackend backend, String engineId) {
        if (backend == GpuBackend.OPENCL) return GpuRuntime.reasonFor(engineId);
        String failure = failures.get(key(backend, engineId));
        if (failure != null) return failure;
        if (backend == GpuBackend.VULKAN) return VulkanComputeDevice.unavailableReason();
        return Com.isWindows() ? "" : backend.label() + " is available only on Windows";
    }
    public static boolean failed(GpuBackend backend, String engineId) {
        if (backend == GpuBackend.OPENCL) return GpuRuntime.healthFor(engineId) == GpuRuntime.Health.UNAVAILABLE;
        if (backend == GpuBackend.VULKAN) return failures.containsKey(key(backend, engineId)) || !VulkanComputeDevice.isAvailable();
        return backend != GpuBackend.NONE && (!Com.isWindows() || failures.containsKey(key(backend, engineId)));
    }
    public static void reportFailure(GpuBackend backend, String engineId, String reason) {
        if (backend == GpuBackend.OPENCL) {
            GpuRuntime.reportFailure(engineId, reason);
            return;
        }
        failures.put(key(backend, engineId), reason);
        GpuRuntime.log("[" + backend.label() + "] " + engineId + " GPU rendering disabled, using CPU: " + reason);
    }
    private static String key(GpuBackend backend, String engineId) { return backend.name() + '|' + engineId; }
    //endregion

    //region Devices
    public static ComputeDevice open(GpuBackend backend, String openClSource, String kernel, String hlsl) {
        return switch (backend) {
            case OPENCL -> new OpenClDevice(openClSource, kernel);
            case VULKAN -> VulkanComputeDevice.open(kernel);
            case DIRECTX11 -> D3D11Device.open(hlsl, kernel);
            case DIRECTX12 -> D3D12Device.open(hlsl, kernel);
            case NONE -> throw new IllegalStateException("no accelerator is selected");
        };
    }
    //endregion
}