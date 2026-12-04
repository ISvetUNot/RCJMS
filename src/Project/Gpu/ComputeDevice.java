package Project.Gpu;

public interface ComputeDevice extends AutoCloseable {
    //region Types
    enum Kind { INT, FLOAT }
    interface Buffer {
        long elements();
        Kind kind();
    }
    //endregion

    String name();

    //region Buffers
    Buffer buffer(long elements, Kind kind);
    Buffer outputBuffer(long elements);
    void upload(Buffer buffer, int[] values, int count);
    void upload(Buffer buffer, double[] values, int count);
    void download(Buffer buffer, int[] target, int count);
    void release(Buffer buffer);
    //endregion

    void dispatch(int width, int height, Buffer[] inputs, Buffer output, int[] ip, double[] dp);
    @Override void close();
}