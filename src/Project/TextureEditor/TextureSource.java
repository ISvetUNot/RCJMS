package Project.TextureEditor;

import Project.Helpers.RuntimeTexture;
import Project.TextureCreator.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ThreadLocalRandom;

public interface TextureSource {
    RuntimeTexture at(long timeMs);
    static TextureSource read(Path file, int maxWidth, int maxHeight) throws IOException {
        if (TexFile.isProgramFile(file)) {
            TexDoc doc = TexFile.read(file);
            long seed = doc.randomPerRun ? ThreadLocalRandom.current().nextLong(1L << 52) : doc.seed;
            return new TexRuntime(doc, seed);
        }
        return of(TextureAnimation.read(file, maxWidth, maxHeight));
    }
    static TextureSource of(TextureAnimation animation) { return animation::at; }
}