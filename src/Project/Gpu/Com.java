package Project.Gpu;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static java.lang.foreign.ValueLayout.*;

final class Com {
    //region Constants
    static final MemorySegment NULL = MemorySegment.NULL;
    static final Linker LINKER = Linker.nativeLinker();
    private static final int COMPILE_FLAGS = 0x8000 | 0x800;
    static final int CONSTANT_BYTES = 128;
    static final int IP_SLOTS = 16, DP_SLOTS = 12;
    static final int STRIP_ROWS = 16;
    //endregion

    //region Variables
    private record Method(long address, FunctionDescriptor descriptor) {}
    private static final Map<Method, MethodHandle> methods = new ConcurrentHashMap<>();
    private static final Map<String, MethodHandle> exports = new ConcurrentHashMap<>();
    //endregion

    //region Constructors
    private Com() {}
    //endregion

    //region Platform
    static boolean isWindows() { return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win"); }
    static boolean isWine() { return System.getenv("WINEPREFIX") != null || System.getenv("WINELOADERNOEXEC") != null || System.getProperty("wine.version") != null; }
    static boolean supportsDirectX() { return isWindows() || isWine(); }
    //endregion

    //region Adapters
    private static final String IID_FACTORY1 = "770aae78-f26f-4dba-a829-253c83d1b387";
    private static final int DXGI_NOT_FOUND = 0x887A0002;
    private static final int DXGI_ADAPTER_FLAG_SOFTWARE = 2;
    private static final int DESC1_BYTES = 312, DESC1_FLAGS = 304, DESC1_DEDICATED_VRAM = 272;
    private static final FunctionDescriptor FD_ENUM_ADAPTERS1 = FunctionDescriptor.of(JAVA_INT, ADDRESS, JAVA_INT, ADDRESS);
    private static final FunctionDescriptor FD_GET_DESC1 = FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS);
    static MemorySegment dedicatedAdapter() {
        MethodHandle createFactory = export("dxgi.dll", "CreateDXGIFactory1", FunctionDescriptor.of(JAVA_INT, ADDRESS, ADDRESS));
        try (Arena scratch = Arena.ofConfined()) {
            MemorySegment factoryOut = scratch.allocate(ADDRESS);
            check((Integer) invoke(createFactory, guid(scratch, IID_FACTORY1), factoryOut), "CreateDXGIFactory1");
            MemorySegment factory = factoryOut.get(ADDRESS, 0);
            MemorySegment best = NULL;
            long bestMemory = -1;
            String bestName = "none";
            try {
                MemorySegment adapterOut = scratch.allocate(ADDRESS);
                MemorySegment desc = scratch.allocate(DESC1_BYTES);
                for (int index = 0; ; index++) {
                    int found = hr(factory, 12, FD_ENUM_ADAPTERS1, index, adapterOut);   // IDXGIFactory1::EnumAdapters1
                    if (found == DXGI_NOT_FOUND) break;
                    check(found, "EnumAdapters1");
                    MemorySegment adapter = adapterOut.get(ADDRESS, 0);
                    check(hr(adapter, 10, FD_GET_DESC1, desc), "GetDesc1");   // IDXGIAdapter1::GetDesc1
                    long memory = desc.get(JAVA_LONG, DESC1_DEDICATED_VRAM);
                    int flags = desc.get(JAVA_INT, DESC1_FLAGS);
                    if ((flags & DXGI_ADAPTER_FLAG_SOFTWARE) == 0 && memory > bestMemory) {
                        release(best);
                        best = adapter;
                        bestMemory = memory;
                        bestName = adapterName(desc);
                    }
                    else release(adapter);
                }
            }
            finally { release(factory); }
            GpuRuntime.log("[DXGI] adapter for DirectX: " + bestName + ", " + (bestMemory >> 20) + " MB dedicated memory");
            return best;
        }
    }
    //endregion
    private static String adapterName(MemorySegment desc) {
        StringBuilder name = new StringBuilder();
        for (int i = 0; i < 128; i++) {
            char c = desc.get(JAVA_CHAR, 2L * i);
            if (c == 0) break;
            name.append(c);
        }
        return name.toString();
    }
    //region Exports
    static MethodHandle export(String dll, String name, FunctionDescriptor descriptor) {
        return exports.computeIfAbsent(dll + "!" + name, _ -> {
            SymbolLookup lookup = SymbolLookup.libraryLookup(dll, Arena.global());
            MemorySegment symbol = lookup.find(name).orElseThrow(() -> new IllegalStateException(name + " is missing from " + dll));
            return LINKER.downcallHandle(symbol, descriptor);
        });
    }
    static Object invoke(MethodHandle handle, Object... args) {
        try { return handle.invokeWithArguments(args); }
        catch (RuntimeException | Error exception) { throw exception; }
        catch (Throwable throwable) { throw new IllegalStateException("native call failed", throwable); }
    }
    //endregion

    //region COM Calls
    static MemorySegment entry(MemorySegment self, int slot) {
        MemorySegment vtable = self.reinterpret(8).get(ADDRESS, 0).reinterpret(8L * (slot + 1));
        return vtable.getAtIndex(ADDRESS, slot);
    }
    static Object call(MemorySegment self, int slot, FunctionDescriptor descriptor, Object... args) {
        MemorySegment target = entry(self, slot);
        MethodHandle handle = methods.computeIfAbsent(new Method(target.address(), descriptor), key -> LINKER.downcallHandle(target, descriptor));
        Object[] all = new Object[args.length + 1];
        all[0] = self;
        System.arraycopy(args, 0, all, 1, args.length);
        return invoke(handle, all);
    }
    static int hr(MemorySegment self, int slot, FunctionDescriptor descriptor, Object... args) { return (Integer) call(self, slot, descriptor, args); }
    static void check(int result, String what) { if (result < 0) throw new IllegalStateException(what + " failed: 0x" + Integer.toHexString(result)); }
    static void release(MemorySegment object) { if (object != null && object.address() != 0) call(object, 2, FD_RELEASE); }
    static final FunctionDescriptor FD_RELEASE = FunctionDescriptor.of(JAVA_INT, ADDRESS);
    //endregion

    //region Strings and GUIDs
    static MemorySegment cString(Arena arena, String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        MemorySegment segment = arena.allocate(bytes.length + 1L);
        MemorySegment.copy(bytes, 0, segment, JAVA_BYTE, 0, bytes.length);
        segment.set(JAVA_BYTE, bytes.length, (byte) 0);
        return segment;
    }
    static MemorySegment guid(Arena arena, String text) {
        String hex = text.replace("-", "");
        ByteBuffer buffer = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt((int) Long.parseLong(hex.substring(0, 8), 16));
        buffer.putShort((short) Integer.parseInt(hex.substring(8, 12), 16));
        buffer.putShort((short) Integer.parseInt(hex.substring(12, 16), 16));
        for (int i = 16; i < 32; i += 2) buffer.put((byte) Integer.parseInt(hex.substring(i, i + 2), 16));
        MemorySegment segment = arena.allocate(16);
        MemorySegment.copy(buffer.array(), 0, segment, JAVA_BYTE, 0, 16);
        return segment;
    }
    //endregion

    //region Blobs
    static byte[] blobBytes(MemorySegment blob) {
        if (blob == null || blob.address() == 0) return new byte[0];
        MemorySegment pointer = (MemorySegment) call(blob, 3, FD_BLOB_POINTER);
        long size = (Long) call(blob, 4, FD_BLOB_SIZE);
        return pointer.reinterpret(size).toArray(JAVA_BYTE);
    }
    static final FunctionDescriptor FD_BLOB_POINTER = FunctionDescriptor.of(ADDRESS, ADDRESS);
    static final FunctionDescriptor FD_BLOB_SIZE = FunctionDescriptor.of(JAVA_LONG, ADDRESS);
    //endregion

    //region HLSL
    /** Compiles HLSL with d3dcompiler_47.dll and returns the bytecode. */
    static byte[] compile(String source, String entry) {
        byte[] text = source.getBytes(StandardCharsets.UTF_8);
        MethodHandle d3dCompile = export("d3dcompiler_47.dll", "D3DCompile", FunctionDescriptor.of(JAVA_INT,
                ADDRESS, JAVA_LONG, ADDRESS, ADDRESS, ADDRESS, ADDRESS, ADDRESS, JAVA_INT, JAVA_INT, ADDRESS, ADDRESS));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment code = arena.allocate(ADDRESS), errors = arena.allocate(ADDRESS);
            MemorySegment data = arena.allocate(text.length);
            MemorySegment.copy(text, 0, data, JAVA_BYTE, 0, text.length);
            int result = (Integer) invoke(d3dCompile, data, (long) text.length, NULL, NULL, NULL, cString(arena, entry), cString(arena, "cs_5_0"), COMPILE_FLAGS, 0, code, errors);
            MemorySegment blob = code.get(ADDRESS, 0), errorBlob = errors.get(ADDRESS, 0);
            try {
                if (result < 0) throw new IllegalStateException("shader " + entry + " does not compile (0x" + Integer.toHexString(result) + "): "
                        + new String(blobBytes(errorBlob), StandardCharsets.UTF_8).strip());
                return blobBytes(blob);
            }
            finally {
                release(blob);
                release(errorBlob);
            }
        }
    }
    //endregion

    //region Parameters
    static void packParams(MemorySegment constant, int[] ip, double[] dp) {
        for (int i = 0; i < IP_SLOTS; i++) constant.setAtIndex(JAVA_INT, i, i < ip.length ? ip[i] : 0);
        for (int i = 0; i < DP_SLOTS; i++) constant.setAtIndex(JAVA_FLOAT, IP_SLOTS + i, i < dp.length ? (float) dp[i] : 0f);
    }
    static void packTile(MemorySegment constant, int firstRow) { constant.setAtIndex(JAVA_INT, IP_SLOTS + DP_SLOTS, firstRow); }
    //endregion
}