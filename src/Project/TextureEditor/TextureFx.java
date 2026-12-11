package Project.TextureEditor;

import Project.Helpers.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

public final class TextureFx {
    //region Variables
    private static final Path FILE = AppPaths.file("texturedecals.prt");
    private static final String[] KEYS = {"walls", "floor", "ceiling", "finish"};
    //endregion

    //region Constructors
    private TextureFx() {}
    //endregion

    //region Persistence
    public static boolean[] loadDecals() {
        boolean[] flags = new boolean[KEYS.length];
        if (!Files.isRegularFile(FILE)) return flags;
        try {
            for (String line : Files.readAllLines(FILE, StandardCharsets.UTF_8)) {
                String[] pieces = line.strip().split("=", 2);
                if (pieces.length != 2) continue;
                for (int i = 0; i < KEYS.length; i++) if (KEYS[i].equals(pieces[0].strip())) flags[i] = "1".equals(pieces[1].strip());
            }
        }
        catch (IOException exception) { Log.warn("Could not read texture decal settings", exception); }
        return flags;
    }
    public static void saveDecals(boolean[] flags) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < KEYS.length; i++) sb.append(KEYS[i]).append('=').append(flags[i] ? '1' : '0').append('\n');
        try {
            Files.createDirectories(FILE.toAbsolutePath().getParent());
            Path temporary = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.writeString(temporary, sb.toString(), StandardCharsets.UTF_8);
            Files.move(temporary, FILE, StandardCopyOption.REPLACE_EXISTING);
        }
        catch (IOException exception) { Log.warn("Could not save texture decal settings", exception); }
    }
    //endregion
}