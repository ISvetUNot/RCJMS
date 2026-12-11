package Project.TextureCreator;

import Project.CreatorKit.*;

import java.io.IOException;
import java.util.*;

/** Reads and writes a texture graph as JSON. */
public final class TexIO {
    //region Variables
    public static final String FORMAT = "rcjms-texture";
    public static final int VERSION = 1;
    //endregion

    //region Constructors
    private TexIO() {}
    //endregion

    //region Writing
    public static String toJson(TexDoc doc) { return toJson(doc, true); }
    public static String toJson(TexDoc doc, boolean images) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\n");
        sb.append("  \"format\": ").append(Json.quote(FORMAT)).append(",\n");
        sb.append("  \"version\": ").append(VERSION).append(",\n");
        sb.append("  \"id\": ").append(Json.quote(doc.id)).append(",\n");
        sb.append("  \"name\": ").append(Json.quote(doc.name)).append(",\n");
        sb.append("  \"width\": ").append(doc.width).append(",\n");
        sb.append("  \"height\": ").append(doc.height).append(",\n");
        sb.append("  \"fps\": ").append(doc.fps).append(",\n");
        sb.append("  \"loop\": ").append(doc.loopSeconds).append(",\n");
        sb.append("  \"randomPerRun\": ").append(doc.randomPerRun).append(",\n");
        sb.append("  \"seed\": ").append(doc.seed).append(",\n");
        sb.append("  \"nextImage\": ").append(doc.nextImageId).append(",\n");
        sb.append("  \"images\": [");
        if (images) for (int i = 0; i < doc.images.size(); i++) {
            TexImage image = doc.images.get(i);
            sb.append(i == 0 ? "\n" : ",\n").append("    {\"id\": ").append(image.id()).append(", \"name\": ").append(Json.quote(image.name())).append(", \"png\": ").append(Json.quote(image.pngBase64())).append("}");
        }
        sb.append("],\n");
        sb.append("  \"graph\": {\n    \"nodes\": [");
        CkProject graph = doc.graph;
        for (int i = 0; i < graph.nodes.size(); i++) {
            NodeInst nodeInst = graph.nodes.get(i);
            sb.append(i == 0 ? "\n" : ",\n").append("      {\"id\": ").append(nodeInst.id).append(", \"kind\": ").append(Json.quote(nodeInst.kind))
                    .append(", \"x\": ").append(nodeInst.x).append(", \"y\": ").append(nodeInst.y).append(", \"params\": {");
            int j = 0;
            for (Map.Entry<String, String> e : nodeInst.params.entrySet()) sb.append(j++ == 0 ? "" : ", ").append(Json.quote(e.getKey())).append(": ").append(Json.quote(e.getValue()));
            sb.append("}");
            if (!nodeInst.comment.isEmpty()) sb.append(", \"comment\": ").append(Json.quote(nodeInst.comment));
            sb.append("}");
        }
        sb.append(graph.nodes.isEmpty() ? "],\n" : "\n    ],\n");
        sb.append("    \"links\": [");
        for (int i = 0; i < graph.links.size(); i++) {
            Link link = graph.links.get(i);
            sb.append(i == 0 ? "\n" : ",\n").append("      {\"from\": ").append(link.from()).append(", \"fromPort\": ").append(Json.quote(link.fromPort()))
                    .append(", \"to\": ").append(link.to()).append(", \"toPort\": ").append(Json.quote(link.toPort())).append("}");
        }
        sb.append(graph.links.isEmpty() ? "]\n  }\n}\n" : "\n    ]\n  }\n}\n");
        return sb.toString();
    }
    //endregion

    //region Reading
    public static TexDoc fromJson(String text) {
        TexNodes.install();
        Object root = Json.parse(text);
        if (!(root instanceof Map<?, ?> m) || !FORMAT.equals(m.get("format"))) throw new IllegalArgumentException("not a texture graph");
        TexDoc doc = new TexDoc();
        doc.id = str(m.get("id"), "texture");
        doc.name = str(m.get("name"), doc.id);
        doc.width = (int) num(m.get("width"), 64);
        doc.height = (int) num(m.get("height"), 64);
        doc.fps = (int) num(m.get("fps"), 30);
        doc.loopSeconds = (int) num(m.get("loop"), 4);
        doc.randomPerRun = !(m.get("randomPerRun") instanceof Boolean b) || b;
        doc.seed = (long) num(m.get("seed"), 1);
        doc.width = Math.clamp(doc.width, TexDoc.MIN_SIZE, TexDoc.MAX_SIZE);
        doc.height = Math.clamp(doc.height, TexDoc.MIN_SIZE, TexDoc.MAX_SIZE);
        doc.fps = Math.clamp(doc.fps, TexDoc.MIN_FPS, TexDoc.MAX_FPS);
        doc.loopSeconds = Math.clamp(doc.loopSeconds, 1, 120);
        if (m.get("images") instanceof List<?> list) {
            for (Object item : list) {
                if (!(item instanceof Map<?, ?> im) || doc.images.size() >= TexImage.MAX_COUNT) continue;
                try {
                    TexImage image = TexImage.fromBase64((int) num(im.get("id"), doc.nextImageId), str(im.get("name"), ""), str(im.get("png"), ""));
                    doc.images.add(image);
                    doc.nextImageId = Math.max(doc.nextImageId, image.id() + 1);
                }
                catch (IOException | RuntimeException exception) { Project.Helpers.Log.warn("Skipped an unreadable image in a node texture", exception); }
            }
        }
        doc.nextImageId = Math.max(doc.nextImageId, (int) num(m.get("nextImage"), doc.nextImageId));
        if (m.get("graph") instanceof Map<?, ?> g) readGraph(doc.graph, g);
        return doc;
    }
    private static void readGraph(CkProject project, Map<?, ?> g) {
        if (g.get("nodes") instanceof List<?> nodes) {
            for (Object item : nodes) {
                if (!(item instanceof Map<?, ?> n)) continue;
                String kind = str(n.get("kind"), "");
                if (Nodes.find(kind) == null || !Nodes.isTexture(kind)) continue;
                NodeInst node = new NodeInst((int) num(n.get("id"), project.nextId), kind, (int) num(n.get("x"), 0), (int) num(n.get("y"), 0), 0);
                for (Param param : Nodes.get(kind).params()) node.params.put(param.key(), param.def());
                if (n.get("params") instanceof Map<?, ?> params)
                    for (Map.Entry<?, ?> e : params.entrySet()) if (node.params.containsKey(String.valueOf(e.getKey()))) node.params.put(String.valueOf(e.getKey()), String.valueOf(e.getValue()));
                node.comment = str(n.get("comment"), "");
                project.nodes.add(node);
                project.nextId = Math.max(project.nextId, node.id + 1);
            }
        }
        if (g.get("links") instanceof List<?> links) {
            for (Object item : links) {
                if (!(item instanceof Map<?, ?> l)) continue;
                int from = (int) num(l.get("from"), -1), to = (int) num(l.get("to"), -1);
                if (project.node(from) == null || project.node(to) == null) continue;
                project.links.add(new Link(from, str(l.get("fromPort"), ""), to, str(l.get("toPort"), "")));
            }
        }
    }
    private static String str(Object v, String fallback) { return v instanceof String s ? s : fallback; }
    private static double num(Object v, double fallback) { return v instanceof Number n ? n.doubleValue() : fallback; }
    //endregion
}