package kiln;

// Java/Serializer.java
import java.util.ArrayList;
import java.util.List;

public class Serializer {
    private static final int INLINE_THRESHOLD = 60;

    public static String serialize(Ast.Document doc) {
        List<String> out = new ArrayList<>();
        if (doc.comment != null) out.add(">> " + doc.comment + " <<");
        String body = emitEntries(doc.entries, 0);
        if (!body.isEmpty()) out.add(body);
        if (out.isEmpty()) return "";
        return String.join("\n", out) + "\n";
    }

    private static String emitEntries(List<Ast.Entry> entries, int indent) {
        String pad = "  ".repeat(indent);
        int keyLen = 0;
        for (Ast.Entry e : entries) {
            if (!e.key.isEmpty()) {
                int n = keyText(e).length();
                if (n > keyLen) keyLen = n;
            }
        }
        List<String> lines = new ArrayList<>();
        for (Ast.Entry e : entries) {
            lines.addAll(emitEntry(e, indent, pad, keyLen));
        }
        return String.join("\n", lines);
    }

    private static String keyText(Ast.Entry e) {
        if (e.keyStyle.equals("bare")) return e.key;
        return "\"" + e.key + "\"";
    }

    private static List<String> emitEntry(Ast.Entry e, int indent, String pad, int keyLen) {
        if (e.value instanceof Ast.IncludeNode) {
            Ast.IncludeNode inc = (Ast.IncludeNode) e.value;
            String line = pad + "@include \"" + inc.path + "\"";
            if (e.comment != null) line += "  >> " + e.comment + " <<";
            List<String> r = new ArrayList<>();
            r.add(line);
            return r;
        }

        String key = keyText(e);

        if (e.value instanceof Ast.AnchorNode) {
            Ast.AnchorNode a = (Ast.AnchorNode) e.value;
            if (a.value instanceof Ast.ObjectNode) {
                Ast.ObjectNode obj = (Ast.ObjectNode) a.value;
                List<String> out = new ArrayList<>();
                if (e.comment != null) out.add(pad + ">> " + e.comment + " <<");
                out.add(pad + key + " &" + a.name + " {");
                String body = emitEntries(obj.entries, indent + 1);
                if (!body.isEmpty()) out.add(body);
                out.add(pad + "}");
                return out;
            }
        }

        if (e.value instanceof Ast.ObjectNode) {
            Ast.ObjectNode obj = (Ast.ObjectNode) e.value;
            if (!canInline(obj)) {
                List<String> out = new ArrayList<>();
                if (e.comment != null) out.add(pad + ">> " + e.comment + " <<");
                out.add(pad + key + " {");
                String body = emitEntries(obj.entries, indent + 1);
                if (!body.isEmpty()) out.add(body);
                out.add(pad + "}");
                return out;
            }
        }

        String val = emitValue(e.value, indent, false);
        String aligned = key;
        if (key.length() < keyLen) aligned = key + " ".repeat(keyLen - key.length());
        String line = pad + aligned + " : " + val;
        if (e.comment != null) line += "  >> " + e.comment + " <<";
        List<String> r = new ArrayList<>();
        r.add(line);
        return r;
    }

    private static boolean canInline(Ast.Node v) {
        return emitValue(v, 0, true).length() <= INLINE_THRESHOLD;
    }

    private static String emitValue(Ast.Node v, int indent, boolean inline) {
        if (v == null) return "null";
        if (v instanceof Ast.StringNode) {
            Ast.StringNode s = (Ast.StringNode) v;
            return emitString(s.value, s.style);
        }
        if (v instanceof Ast.IntNode) {
            return Long.toString(((Ast.IntNode) v).value);
        }
        if (v instanceof Ast.FloatNode) {
            String s = Double.toString(((Ast.FloatNode) v).value);
            if (s.contains(".") || s.contains("e") || s.contains("E")) return s;
            return s + ".0";
        }
        if (v instanceof Ast.BoolNode) {
            return ((Ast.BoolNode) v).value ? "true" : "false";
        }
        if (v instanceof Ast.NullNode) return "null";
        if (v instanceof Ast.AnchorNode) {
            Ast.AnchorNode a = (Ast.AnchorNode) v;
            return "&" + a.name + " " + emitValue(a.value, indent, inline);
        }
        if (v instanceof Ast.RefNode) {
            return "*" + ((Ast.RefNode) v).name;
        }
        if (v instanceof Ast.IncludeNode) {
            return "@include \"" + ((Ast.IncludeNode) v).path + "\"";
        }
        if (v instanceof Ast.ArrayNode) {
            Ast.ArrayNode arr = (Ast.ArrayNode) v;
            if (inline || canInline(arr)) {
                List<String> parts = new ArrayList<>();
                for (Ast.Node item : arr.items) {
                    parts.add(emitValue(item, indent, true));
                }
                return "[" + String.join(", ", parts) + "]";
            }
            String pad = "  ".repeat(indent + 1);
            List<String> lines = new ArrayList<>();
            for (Ast.Node item : arr.items) {
                lines.add(pad + emitValue(item, indent + 1, false));
            }
            return "[\n" + String.join("\n", lines) + "\n" + "  ".repeat(indent) + "]";
        }
        if (v instanceof Ast.ObjectNode) {
            Ast.ObjectNode obj = (Ast.ObjectNode) v;
            if (inline || canInline(obj)) {
                List<String> parts = new ArrayList<>();
                for (Ast.Entry e : obj.entries) {
                    parts.add(keyText(e) + ": " + emitValue(e.value, indent, true));
                }
                return "{" + String.join(", ", parts) + "}";
            }
            String pad = "  ".repeat(indent + 1);
            List<String> lines = new ArrayList<>();
            for (Ast.Entry e : obj.entries) {
                lines.add(pad + keyText(e) + ": " + emitValue(e.value, indent + 1, true));
            }
            return "{\n" + String.join("\n", lines) + "\n" + "  ".repeat(indent) + "}";
        }
        return "null";
    }

    private static String emitString(String value, String style) {
        if (style.equals("bare") && isBareOk(value)) return value;
        if (style.equals("`")) return "`" + value + "`";
        if (style.equals("\"\"\"")) return "\"\"\"" + escapeStr(value, "\"") + "\"\"\"";
        if (style.equals("'")) return "'" + escapeStr(value, "'") + "'";
        return "\"" + escapeStr(value, "\"") + "\"";
    }

    private static boolean isBareOk(String s) {
        if (s.isEmpty()) return false;
        char c0 = s.charAt(0);
        if (!((c0 >= 'a' && c0 <= 'z') || (c0 >= 'A' && c0 <= 'Z') || c0 == '_')) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '_' || c == '.' || c == '-' || c == '/')) return false;
        }
        return true;
    }

    private static String escapeStr(String s, String quote) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\n': out.append("\\n"); break;
                case '\t': out.append("\\t"); break;
                case '\r': out.append("\\r"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                case '\\': out.append("\\\\"); break;
                default:
                    if (String.valueOf(c).equals(quote)) {
                        out.append('\\').append(c);
                    } else if (c < 0x20) {
                        out.append(String.format("\\u{%X}", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        return out.toString();
    }
}
