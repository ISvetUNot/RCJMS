package Project.Gpu;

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
        clearFailure(backend, null);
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
        if (backend == GpuBackend.OPENCL) {
            String reason = GpuRuntime.reasonFor(engineId);
            return reason == null || reason.isBlank() ? "no OpenCL driver/runtime" : reason;
        }
        String failure = failures.get(key(backend, engineId));
        if (failure != null) return failure;
        if (backend == GpuBackend.VULKAN) return VulkanComputeDevice.unavailableReason();
        if (backend == GpuBackend.DIRECTX11 || backend == GpuBackend.DIRECTX12) {
            if (!Com.supportsDirectX()) return "DirectX is unavailable: requires Windows or Wine";
            try { Com.dedicatedAdapter(); return ""; }
            catch (Throwable error) { return "no DirectX driver/runtime: " + error.getMessage(); }
        }
        return "";
    }
    public static boolean failed(GpuBackend backend, String engineId) {
        if (backend == GpuBackend.OPENCL) return GpuRuntime.healthFor(engineId) == GpuRuntime.Health.UNAVAILABLE;
        if (backend == GpuBackend.VULKAN) return failures.containsKey(key(backend, engineId)) || !VulkanComputeDevice.isAvailable();
        if (backend == GpuBackend.DIRECTX11 || backend == GpuBackend.DIRECTX12)
            return failures.containsKey(key(backend, engineId)) || !Com.supportsDirectX() || !directXAvailable();
        return false;
    }
    private static boolean directXAvailable() { try { Com.dedicatedAdapter(); return true; } catch (Throwable ignored) { return false; } }
    public static void reportFailure(GpuBackend backend, String engineId, String reason) {
        if (backend == GpuBackend.OPENCL) {
            GpuRuntime.reportFailure(engineId, reason);
            return;
        }
        failures.put(key(backend, engineId), reason);
        GpuRuntime.log("[" + backend.label() + "] " + engineId + " GPU rendering disabled, using CPU: " + reason);
    }
    /** Allows retrying an accelerator after a transient device or driver failure. */
    public static void clearFailure(GpuBackend backend, String engineId) {
        if (backend == null || backend == GpuBackend.NONE) return;
        if (backend == GpuBackend.OPENCL) {
            GpuRuntime.clearFailure(engineId);
            return;
        }
        if (engineId == null) failures.keySet().removeIf(key -> key.startsWith(backend.name() + '|'));
        else failures.remove(key(backend, engineId));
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