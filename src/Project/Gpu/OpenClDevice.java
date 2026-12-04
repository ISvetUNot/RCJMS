package Project.Gpu;

import Project.OpenCl.GpuProgram;

public final class OpenClDevice implements ComputeDevice {
    //region Variables
    private final GpuProgram program;
    private GpuProgram.Buffer paramsDp, paramsIp;
    private int dpCapacity = -1, ipCapacity = -1;
    //endregion

    public OpenClDevice(String source, String kernelName) { program = new GpuProgram(source, kernelName); }
    @Override public String name() { return "OpenCL"; }

    //region Buffers
    @Override public Buffer buffer(long elements, Kind kind) { return new Buf(program.buffer(4L * Math.max(1, elements)), Math.max(1, elements), kind); }
    @Override public Buffer outputBuffer(long elements) { return buffer(elements, Kind.INT); }
    @Override public void upload(Buffer buffer, int[] values, int count) { program.write(mem(buffer), values, count); }
    @Override public void upload(Buffer buffer, double[] values, int count) { program.write(mem(buffer), values, count); }
    @Override public void download(Buffer buffer, int[] target, int count) { program.read(mem(buffer), target, count); }
    @Override public void release(Buffer buffer) {
        if (buffer instanceof Buf b) program.release(b.mem);
    }
    private static GpuProgram.Buffer mem(Buffer buffer) { return ((Buf) buffer).mem; }
    private void ensureParams(int ipCount, int dpCount) {
        if (paramsIp == null || ipCount > ipCapacity) {
            if (paramsIp != null) program.release(paramsIp);
            ipCapacity = Math.max(ipCount, 1);
            paramsIp = program.buffer(4L * ipCapacity);
        }
        if (paramsDp == null || dpCount > dpCapacity) {
            if (paramsDp != null) program.release(paramsDp);
            dpCapacity = Math.max(dpCount, 1);
            paramsDp = program.buffer(4L * dpCapacity);
        }
    }
    //endregion

    //region Execution
    @Override public void dispatch(int width, int height, Buffer[] inputs, Buffer output, int[] ip, double[] dp) {
        ensureParams(ip.length, dp.length);
        program.write(paramsIp, ip, ip.length);
        program.write(paramsDp, dp, dp.length);
        GpuProgram.Buffer[] args = new GpuProgram.Buffer[inputs.length + 3];
        for (int i = 0; i < inputs.length; i++) args[i] = mem(inputs[i]);
        args[inputs.length] = paramsDp;
        args[inputs.length + 1] = paramsIp;
        args[inputs.length + 2] = mem(output);
        program.run(width, height, args);
    }
    //endregion

    //region Lifecycle
    @Override public void close() {
        if (paramsDp != null) program.release(paramsDp);
        if (paramsIp != null) program.release(paramsIp);
        program.close();
    }
    //endregion

    //region Buffer Type
    private record Buf(GpuProgram.Buffer mem, long elements, Kind kind) implements Buffer {}
    //endregion
}