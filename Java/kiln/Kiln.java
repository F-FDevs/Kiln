package kiln;

// Java/Kiln.java
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class Kiln {

    public static Object loads(String src, String baseDir, boolean asMap, boolean env)
            throws Errors.KilnException {
        Ast.Document doc = new Parser(new Lexer(src).tokenize()).parseDocument();
        doc = Resolver.resolve(doc, baseDir, env);
        return asMap ? toMap(doc) : doc;
    }

    public static String dumps(Ast.Document doc) {
        return Serializer.serialize(doc);
    }

    public static Object loadFile(String path, boolean asMap, boolean env)
            throws Errors.KilnException {
        String p = path;
        if (p == null || p.isEmpty()) {
            p = "config.kl";
        } else {
            Path pp = Paths.get(p);
            if (Files.isDirectory(pp)) p = pp.resolve("config.kl").toString();
        }
        String src;
        try {
            src = Files.readString(Paths.get(p));
        } catch (IOException ex) {
            throw new Errors.KilnException(0, 0, "cannot read " + p + ": " + ex.getMessage());
        }
        Path parent = Paths.get(p).toAbsolutePath().getParent();
        String baseDir = parent != null ? parent.toString() : ".";
        return loads(src, baseDir, asMap, env);
    }

    public static void dumpFile(Ast.Document doc, String path) throws Errors.KilnException {
        try {
            Files.writeString(Paths.get(path), dumps(doc));
        } catch (IOException ex) {
            throw new Errors.KilnException(0, 0, "cannot write " + path + ": " + ex.getMessage());
        }
    }

    public static Object toMap(Object node) {
        if (node == null) return null;
        if (node instanceof Ast.Document) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (Ast.Entry e : ((Ast.Document) node).entries) {
                if (!e.key.isEmpty()) m.put(e.key, toMap(e.value));
            }
            return m;
        }
        if (node instanceof Ast.ObjectNode) {
            Map<String, Object> m = new LinkedHashMap<>();
            for (Ast.Entry e : ((Ast.ObjectNode) node).entries) {
                m.put(e.key, toMap(e.value));
            }
            return m;
        }
        if (node instanceof Ast.ArrayNode) {
            List<Object> list = new ArrayList<>();
            for (Ast.Node item : ((Ast.ArrayNode) node).items) {
                list.add(toMap(item));
            }
            return list;
        }
        if (node instanceof Ast.StringNode) return ((Ast.StringNode) node).value;
        if (node instanceof Ast.IntNode) return ((Ast.IntNode) node).value;
        if (node instanceof Ast.FloatNode) return ((Ast.FloatNode) node).value;
        if (node instanceof Ast.BoolNode) return ((Ast.BoolNode) node).value;
        if (node instanceof Ast.NullNode) return null;
        if (node instanceof Ast.AnchorNode) return toMap(((Ast.AnchorNode) node).value);
        if (node instanceof Ast.RefNode) return null;
        if (node instanceof Ast.IncludeNode) return null;
        return null;
    }
}
