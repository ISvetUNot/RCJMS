package Project.TextureCreator;

import Project.CreatorKit.*;

public final class TexDoc {
    //region Variables
    //region Limits
    public static final int MIN_SIZE = 1, MAX_SIZE = 4096, MAX_FINISH_HEIGHT = 2048;
    public static final int MIN_FPS = 1, MAX_FPS = 60;
    //endregion
    //region Identity
    public String id = "texture";
    public String name = "Texture";
    //endregion
    //region Output Settings
    public int width = 64, height = 64;
    public int fps = 30;
    public int loopSeconds = 4;
    //endregion
    //region Randomness
    public boolean randomPerRun = true;
    public long seed = 1;
    //endregion
    //region Graph
    public CkProject graph = new CkProject();
    //endregion
    //region Images
    public final java.util.List<TexImage> images = new java.util.ArrayList<>();
    public int nextImageId = 1;
    //endregion
    //endregion

    //region Copying
    public TexDoc copy() {
        TexDoc doc = new TexDoc();
        doc.id = id;
        doc.name = name;
        doc.width = width;
        doc.height = height;
        doc.fps = fps;
        doc.loopSeconds = loopSeconds;
        doc.randomPerRun = randomPerRun;
        doc.seed = seed;
        doc.graph = copyGraph(graph);
        doc.images.addAll(images);
        doc.nextImageId = nextImageId;
        return doc;
    }
    public TexImage image(int id) {
        for (TexImage image : images) if (image.id() == id) return image;
        return null;
    }
    public boolean imageUsed(int id) {
        for (NodeInst node : graph.nodes) {
            if (!node.kind.equals("tx.image") && !node.kind.equals("tx.sprite")) continue;
            try { if ((int) Double.parseDouble(node.params.getOrDefault("image", "0")) == id) return true; }
            catch (NumberFormatException exception) { /* not a number, so not this picture */ }
        }
        return false;
    }
    public static CkProject copyGraph(CkProject source) {
        CkProject copy = new CkProject();
        copy.nextId = source.nextId;
        for (NodeInst nodeInst : source.nodes) {
            NodeInst clone = new NodeInst(nodeInst.id, nodeInst.kind, nodeInst.x, nodeInst.y, nodeInst.pass);
            clone.params.putAll(nodeInst.params);
            clone.comment = nodeInst.comment;
            copy.nodes.add(clone);
        }
        copy.links.addAll(source.links);
        return copy;
    }
    //endregion

    //region Size Rules
    public static int maxHeight(boolean finish) { return finish ? MAX_FINISH_HEIGHT : MAX_SIZE; }
    public void clampSize(boolean finish) {
        width = Math.clamp(width, MIN_SIZE, MAX_SIZE);
        height = Math.clamp(height, MIN_SIZE, maxHeight(finish));
        fps = Math.clamp(fps, MIN_FPS, MAX_FPS);
        loopSeconds = Math.clamp(loopSeconds, 1, 120);
    }
    //endregion
}