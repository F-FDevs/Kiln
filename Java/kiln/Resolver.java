package kiln;

// Java/Resolver.java
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class Resolver {

    public static Ast.Document resolve(Ast.Document doc, String baseDir, boolean env)
            throws Errors.KilnException {
        doc = expandIncludes(doc, baseDir, new HashSet<>());
        Map<String, Ast.Node> anchors = new HashMap<>();
        collectAnchors(doc.entries, anchors);
        resolveAnchors(anchors);
        doc = replaceRefsDoc(doc, anchors);
        if (env) doc = expandEnvDoc(doc);
        checkDuplicates(doc.entries, "document");
        return doc;
    }

    // -- includes --------------------------------------------------------

    private static Ast.Document expandIncludes(Ast.Document doc, String baseDir,
                                               Set<String> seen) throws Errors.KilnException {
        List<Ast.Entry> out = new ArrayList<>();
        String docComment = doc.comment;
        for (Ast.Entry e : doc.entries) {
            if (e.value instanceof Ast.IncludeNode) {
                Ast.IncludeNode inc = (Ast.IncludeNode) e.value;
                Path full = Paths.get(baseDir).resolve(inc.path);
                if (!Files.isRegularFile(full)) {
                    throw new Errors.KilnException(e.line, e.col,
                            "include not found: " + full);
                }
                String real;
                try {
                    real = full.toRealPath().toString();
                } catch (IOException ex) {
                    throw new Errors.KilnException(e.line, e.col,
                            "include not found: " + full);
                }
                if (seen.contains(real)) {
                    throw new Errors.KilnException(e.line, e.col,
                            "include cycle detected: " + inc.path);
                }
                String src;
                try {
                    src = Files.readString(full);
                } catch (IOException ex) {
                    throw new Errors.KilnException(e.line, e.col,
                            "include not found: " + full);
                }
                Ast.Document sub = new Parser(new Lexer(src).tokenize()).parseDocument();
                Set<String> nextSeen = new HashSet<>(seen);
                nextSeen.add(real);
                String nextDir = full.toAbsolutePath().getParent().toString();
                sub = expandIncludes(sub, nextDir, nextSeen);
                if (e.comment != null) {
                    if (!sub.entries.isEmpty()) {
                        Ast.Entry first = sub.entries.get(0);
                        if (first.comment == null) first.comment = e.comment;
                        else first.comment = e.comment + "\n" + first.comment;
                    } else {
                        if (docComment == null) docComment = e.comment;
                        else docComment = docComment + "\n" + e.comment;
                    }
                }
                out.addAll(sub.entries);
            } else {
                expandIncludesInValue(e.value, baseDir, seen);
                out.add(e);
            }
        }
        Ast.Document result = new Ast.Document();
        result.entries = out;
        result.comment = docComment;
        return result;
    }

    private static void expandIncludesInValue(Ast.Node v, String baseDir, Set<String> seen)
            throws Errors.KilnException {
        if (v == null) return;
        if (v instanceof Ast.ObjectNode) {
            Ast.ObjectNode obj = (Ast.ObjectNode) v;
            Ast.Document sub = new Ast.Document();
            sub.entries = obj.entries;
            Ast.Document expanded = expandIncludes(sub, baseDir, seen);
            obj.entries = expanded.entries;
        } else if (v instanceof Ast.ArrayNode) {
            for (Ast.Node item : ((Ast.ArrayNode) v).items) {
                expandIncludesInValue(item, baseDir, seen);
            }
        } else if (v instanceof Ast.AnchorNode) {
            expandIncludesInValue(((Ast.AnchorNode) v).value, baseDir, seen);
        }
    }

    // -- anchors ---------------------------------------------------------

    private static void collectAnchors(List<Ast.Entry> entries, Map<String, Ast.Node> anchors)
            throws Errors.KilnException {
        for (Ast.Entry e : entries) collectAnchorsValue(e.value, anchors);
    }

    private static void collectAnchorsValue(Ast.Node v, Map<String, Ast.Node> anchors)
            throws Errors.KilnException {
        if (v == null) return;
        if (v instanceof Ast.AnchorNode) {
            Ast.AnchorNode a = (Ast.AnchorNode) v;
            if (anchors.containsKey(a.name)) {
                throw new Errors.KilnException(a.line, a.col, "duplicate anchor &" + a.name);
            }
            anchors.put(a.name, a.value != null ? a.value : new Ast.NullNode(a.line, a.col));
            collectAnchorsValue(a.value, anchors);
        } else if (v instanceof Ast.ObjectNode) {
            collectAnchors(((Ast.ObjectNode) v).entries, anchors);
        } else if (v instanceof Ast.ArrayNode) {
            for (Ast.Node item : ((Ast.ArrayNode) v).items) collectAnchorsValue(item, anchors);
        }
    }

    private static void resolveAnchors(Map<String, Ast.Node> anchors)
            throws Errors.KilnException {
        List<String> names = new ArrayList<>(anchors.keySet());
        for (int pass = 0; pass <= names.size(); pass++) {
            boolean changed = false;
            for (String name : names) {
                Ast.Node val = anchors.get(name);
                if (hasRef(val)) {
                    anchors.put(name, replaceRefs(val, anchors, 0, 0));
                    changed = true;
                }
            }
            if (!changed) return;
        }
        throw new Errors.KilnException(0, 0, "anchor reference cycle");
    }

    private static boolean hasRef(Ast.Node v) {
        if (v == null) return false;
        if (v instanceof Ast.RefNode) return true;
        if (v instanceof Ast.AnchorNode) return hasRef(((Ast.AnchorNode) v).value);
        if (v instanceof Ast.ObjectNode) {
            for (Ast.Entry e : ((Ast.ObjectNode) v).entries) {
                if (hasRef(e.value)) return true;
            }
        }
        if (v instanceof Ast.ArrayNode) {
            for (Ast.Node item : ((Ast.ArrayNode) v).items) {
                if (hasRef(item)) return true;
            }
        }
        return false;
    }

    private static Ast.Document replaceRefsDoc(Ast.Document doc, Map<String, Ast.Node> anchors)
            throws Errors.KilnException {
        for (Ast.Entry e : doc.entries) {
            e.value = replaceRefs(e.value, anchors, e.line, e.col);
        }
        return doc;
    }

    private static Ast.Node replaceRefs(Ast.Node v, Map<String, Ast.Node> anchors,
                                        int line, int col) throws Errors.KilnException {
        if (v == null) return null;
        if (v instanceof Ast.RefNode) {
            Ast.RefNode r = (Ast.RefNode) v;
            Ast.Node target = anchors.get(r.name);
            if (target == null) {
                throw new Errors.KilnException(line, col,
                        "undefined anchor *" + r.name);
            }
            return deepCopy(target);
        }
        if (v instanceof Ast.AnchorNode) {
            Ast.AnchorNode a = (Ast.AnchorNode) v;
            a.value = replaceRefs(a.value, anchors, line, col);
            return a;
        }
        if (v instanceof Ast.ObjectNode) {
            Ast.ObjectNode obj = (Ast.ObjectNode) v;
            for (Ast.Entry e : obj.entries) {
                e.value = replaceRefs(e.value, anchors, e.line, e.col);
            }
            return obj;
        }
        if (v instanceof Ast.ArrayNode) {
            Ast.ArrayNode arr = (Ast.ArrayNode) v;
            for (int i = 0; i < arr.items.size(); i++) {
                arr.items.set(i, replaceRefs(arr.items.get(i), anchors, line, col));
            }
            return arr;
        }
        return v;
    }

    private static Ast.Node deepCopy(Ast.Node n) {
        if (n instanceof Ast.ObjectNode) {
            Ast.ObjectNode o = (Ast.ObjectNode) n;
            Ast.ObjectNode copy = new Ast.ObjectNode(o.line, o.col);
            for (Ast.Entry e : o.entries) {
                copy.entries.add(new Ast.Entry(e.key, e.keyStyle,
                        e.value != null ? deepCopy(e.value) : null,
                        e.comment, e.line, e.col));
            }
            return copy;
        }
        if (n instanceof Ast.ArrayNode) {
            Ast.ArrayNode a = (Ast.ArrayNode) n;
            Ast.ArrayNode copy = new Ast.ArrayNode(a.line, a.col);
            for (Ast.Node item : a.items) copy.items.add(deepCopy(item));
            return copy;
        }
        if (n instanceof Ast.AnchorNode) {
            Ast.AnchorNode a = (Ast.AnchorNode) n;
            return new Ast.AnchorNode(a.name,
                    a.value != null ? deepCopy(a.value) : null, a.line, a.col);
        }
        if (n instanceof Ast.StringNode) {
            Ast.StringNode s = (Ast.StringNode) n;
            return new Ast.StringNode(s.value, s.style, s.line, s.col);
        }
        if (n instanceof Ast.IntNode) {
            Ast.IntNode i = (Ast.IntNode) n;
            return new Ast.IntNode(i.value, i.line, i.col);
        }
        if (n instanceof Ast.FloatNode) {
            Ast.FloatNode f = (Ast.FloatNode) n;
            return new Ast.FloatNode(f.value, f.line, f.col);
        }
        if (n instanceof Ast.BoolNode) {
            Ast.BoolNode b = (Ast.BoolNode) n;
            return new Ast.BoolNode(b.value, b.line, b.col);
        }
        if (n instanceof Ast.NullNode) {
            return new Ast.NullNode(n.line, n.col);
        }
        if (n instanceof Ast.RefNode) {
            Ast.RefNode r = (Ast.RefNode) n;
            return new Ast.RefNode(r.name, r.line, r.col);
        }
        if (n instanceof Ast.IncludeNode) {
            Ast.IncludeNode inc = (Ast.IncludeNode) n;
            return new Ast.IncludeNode(inc.path, inc.line, inc.col);
        }
        return n;
    }

    private static void checkDuplicates(List<Ast.Entry> entries, String scope)
            throws Errors.KilnException {
        Set<String> seen = new HashSet<>();
        for (Ast.Entry e : entries) {
            if (e.key.isEmpty()) continue;
            if (!seen.add(e.key)) {
                throw new Errors.KilnException(e.line, e.col,
                        "duplicate key '" + e.key + "' in " + scope);
            }
            if (e.value instanceof Ast.ObjectNode) {
                checkDuplicates(((Ast.ObjectNode) e.value).entries,
                        "block '" + e.key + "'");
            } else if (e.value instanceof Ast.AnchorNode) {
                Ast.Node inner = ((Ast.AnchorNode) e.value).value;
                if (inner instanceof Ast.ObjectNode) {
                    checkDuplicates(((Ast.ObjectNode) inner).entries,
                            "block '" + e.key + "'");
                }
            }
        }
    }

    // -- env -------------------------------------------------------------

    private static Ast.Document expandEnvDoc(Ast.Document doc) {
        for (Ast.Entry e : doc.entries) {
            e.value = expandEnv(e.value);
        }
        return doc;
    }

    private static Ast.Node expandEnv(Ast.Node v) {
        if (v == null) return null;
        if (v instanceof Ast.StringNode) {
            Ast.StringNode s = (Ast.StringNode) v;
            if (s.style.equals("`")) return s;
            s.value = expandEnvStr(s.value);
            return s;
        }
        if (v instanceof Ast.ObjectNode) {
            for (Ast.Entry e : ((Ast.ObjectNode) v).entries) {
                e.value = expandEnv(e.value);
            }
            return v;
        }
        if (v instanceof Ast.ArrayNode) {
            Ast.ArrayNode arr = (Ast.ArrayNode) v;
            for (int i = 0; i < arr.items.size(); i++) {
                arr.items.set(i, expandEnv(arr.items.get(i)));
            }
            return arr;
        }
        if (v instanceof Ast.AnchorNode) {
            Ast.AnchorNode a = (Ast.AnchorNode) v;
            a.value = expandEnv(a.value);
            return a;
        }
        return v;
    }

    private static String expandEnvStr(String s) {
        StringBuilder out = new StringBuilder();
        int n = s.length();
        int i = 0;
        while (i < n) {
            char c = s.charAt(i);
            if (c == '$' && i + 1 < n && s.charAt(i + 1) == '$') {
                out.append('$');
                i += 2;
            } else if (c == '$' && i + 1 < n && s.charAt(i + 1) == '{') {
                int end = s.indexOf('}', i + 2);
                if (end == -1) {
                    out.append(s.substring(i));
                    break;
                }
                String name = s.substring(i + 2, end);
                String val = System.getenv(name);
                out.append(val != null ? val : "");
                i = end + 1;
            } else if (c == '$' && i + 1 < n
                    && (Character.isLetterOrDigit(s.charAt(i + 1)) || s.charAt(i + 1) == '_')) {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(s.charAt(j)) || s.charAt(j) == '_')) j++;
                String name = s.substring(i + 1, j);
                String val = System.getenv(name);
                out.append(val != null ? val : "");
                i = j;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }
}
