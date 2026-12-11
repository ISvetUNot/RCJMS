package Project.TextureCreator;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class TexLibrary {
    //region Variables
    public static final String FOLDER = "Mods/Textures";
    private static final String EXT = ".json";
    //endregion

    //region Constructors
    private TexLibrary() {}
    //endregion

    //region Paths
    public static Path folder() { return Paths.get(FOLDER); }
    private static Path file(String id) { return folder().resolve(id + EXT); }
    public static String idOf(String name) {
        String id = name == null ? "" : name.strip().replaceAll("[^\\p{L}\\p{N}_ -]", "").replace(' ', '_');
        return id.isEmpty() ? "texture" : id.length() > 48 ? id.substring(0, 48) : id;
    }
    //endregion

    //region Saved Textures
    public static List<String> ids() {
        List<String> out = new ArrayList<>();
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder(), "*" + EXT)) {
            for (Path path : files) {
                String name = path.getFileName().toString();
                out.add(name.substring(0, name.length() - EXT.length()));
            }
        }
        catch (IOException exception) { return out; }
        Collections.sort(out);
        return out;
    }
    public static TexDoc load(String id) throws IOException {
        try { return TexIO.fromJson(Files.readString(file(id), StandardCharsets.UTF_8)); }
        catch (RuntimeException exception) { throw new IOException("Not a texture graph: " + id, exception); }
    }
    public static String save(TexDoc doc) throws IOException {
        String id = idOf(doc.name);
        Files.createDirectories(folder());
        Path temporary = folder().resolve(id + EXT + ".tmp");
        Files.writeString(temporary, TexIO.toJson(doc), StandardCharsets.UTF_8);
        Files.move(temporary, file(id), StandardCopyOption.REPLACE_EXISTING);
        return id;
    }
    public static void delete(String id) throws IOException { Files.deleteIfExists(file(id)); }
    //endregion
}