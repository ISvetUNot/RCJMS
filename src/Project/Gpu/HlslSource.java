package Project.Gpu;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public final class HlslSource {
    private HlslSource() {}

    public static String load(Class<?> owner) {
        String fileName = owner.getSimpleName() + ".hlsl";
        try (InputStream in = owner.getResourceAsStream(fileName)) {
            if (in != null) return new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Path sourceFile = Path.of("src", owner.getPackageName().replace('.', java.io.File.separatorChar), fileName);
            if (Files.isRegularFile(sourceFile)) return Files.readString(sourceFile, StandardCharsets.UTF_8);
            throw new IllegalStateException("missing HLSL kernel " + sourceFile);
        } catch (IOException exception) { throw new IllegalStateException("cannot read " + fileName + ": " + exception.getMessage(), exception); }
    }
}
