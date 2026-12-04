package Project.Gpu;

public enum GpuBackend {
    //region Values
    OPENCL("OpenCL"),
    VULKAN("Vulkan"),
    DIRECTX12("DirectX12"),
    DIRECTX11("DirectX11"),
    NONE("None");
    //endregion

    private final String label;
    GpuBackend(String label) { this.label = label; }

    //region Access
    public String label() { return label; }
    public boolean isGpu() { return this != NONE; }
    public static GpuBackend fromName(String name) {
        if (name == null) return null;
        String text = name.strip();
        for (GpuBackend backend : values())
            if (backend.label.equalsIgnoreCase(text) || backend.name().equalsIgnoreCase(text)) return backend;
        return null;
    }
    //endregion
}