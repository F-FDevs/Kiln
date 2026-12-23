package kiln;

// Java/Ast.java
import java.util.ArrayList;
import java.util.List;

public class Ast {

    public static abstract class Node {
        public int line;
        public int col;
    }

    public static class StringNode extends Node {
        public String value;
        public String style; // "\"" | "'" | "\"\"\"" | "`" | "bare"
        public StringNode(String value, String style, int line, int col) {
            this.value = value; this.style = style; this.line = line; this.col = col;
        }
    }

    public static class IntNode extends Node {
        public long value;
        public IntNode(long value, int line, int col) {
            this.value = value; this.line = line; this.col = col;
        }
    }

    public static class FloatNode extends Node {
        public double value;
        public FloatNode(double value, int line, int col) {
            this.value = value; this.line = line; this.col = col;
        }
    }

    public static class BoolNode extends Node {
        public boolean value;
        public BoolNode(boolean value, int line, int col) {
            this.value = value; this.line = line; this.col = col;
        }
    }

    public static class NullNode extends Node {
        public NullNode(int line, int col) { this.line = line; this.col = col; }
    }

    public static class ArrayNode extends Node {
        public List<Node> items = new ArrayList<>();
        public ArrayNode(int line, int col) { this.line = line; this.col = col; }
    }

    public static class ObjectNode extends Node {
        public List<Entry> entries = new ArrayList<>();
        public ObjectNode(int line, int col) { this.line = line; this.col = col; }
    }

    public static class AnchorNode extends Node {
        public String name;
        public Node value;
        public AnchorNode(String name, Node value, int line, int col) {
            this.name = name; this.value = value; this.line = line; this.col = col;
        }
    }

    public static class RefNode extends Node {
        public String name;
        public RefNode(String name, int line, int col) {
            this.name = name; this.line = line; this.col = col;
        }
    }

    public static class IncludeNode extends Node {
        public String path;
        public IncludeNode(String path, int line, int col) {
            this.path = path; this.line = line; this.col = col;
        }
    }

    public static class Entry {
        public String key;
        public String keyStyle;
        public Node value;
        public String comment;
        public int line;
        public int col;

        public Entry(String key, String keyStyle, Node value, String comment, int line, int col) {
            this.key = key; this.keyStyle = keyStyle; this.value = value;
            this.comment = comment; this.line = line; this.col = col;
        }
    }

    public static class Document {
        public List<Entry> entries = new ArrayList<>();
        public String comment;
    }
}
