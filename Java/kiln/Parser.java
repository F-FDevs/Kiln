package kiln;

// Java/Parser.java
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class Parser {
    private final List<Lexer.Token> tokens;
    private int i = 0;

    public Parser(List<Lexer.Token> tokens) {
        this.tokens = tokens;
    }

    private Lexer.Token peek(int n) {
        int j = i + n;
        if (j >= tokens.size()) return tokens.get(tokens.size() - 1);
        return tokens.get(j);
    }

    private Lexer.Token advance() {
        return tokens.get(i++);
    }

    private Lexer.Token expect(Lexer.Kind kind) throws Errors.KilnException {
        Lexer.Token tok = peek(0);
        if (tok.kind != kind) {
            throw new Errors.KilnException(tok.line, tok.col,
                    "expected " + kind + ", got " + tok.kind);
        }
        return advance();
    }

    private void skipSeparators() {
        while (peek(0).kind == Lexer.Kind.NEWLINE || peek(0).kind == Lexer.Kind.COMMA) {
            advance();
        }
    }

    private String takeTrailingComment(String leading) {
        Lexer.Token nxt = peek(0);
        if (nxt.kind == Lexer.Kind.NEWLINE && nxt.comment != null) {
            String trailing = nxt.comment;
            nxt.comment = null;
            if (leading == null) return trailing;
            return leading + "\n" + trailing;
        }
        return leading;
    }

    public Ast.Document parseDocument() throws Errors.KilnException {
        String rootComment = null;
        if (peek(0).kind == Lexer.Kind.NEWLINE && peek(0).comment != null) {
            rootComment = peek(0).comment;
            peek(0).comment = null;
        }
        skipSeparators();
        if (rootComment == null && peek(0).comment != null) {
            rootComment = peek(0).comment;
            peek(0).comment = null;
        }
        Ast.Document doc = new Ast.Document();
        doc.entries = parseEntriesUntil(Lexer.Kind.EOF);
        checkDuplicateKeys(doc.entries, "document");
        doc.comment = rootComment;
        return doc;
    }

    private List<Ast.Entry> parseEntriesUntil(Lexer.Kind end) throws Errors.KilnException {
        List<Ast.Entry> entries = new ArrayList<>();
        while (peek(0).kind != end) {
            skipSeparators();
            if (peek(0).kind == end) break;
            entries.add(parseEntry());
        }
        return entries;
    }

    private Ast.Entry parseEntry() throws Errors.KilnException {
        Lexer.Token tok = advance();
        int l = tok.line, cl = tok.col;
        String comment = tok.comment;

        if (tok.kind == Lexer.Kind.INCLUDE) {
            comment = takeTrailingComment(comment);
            return new Ast.Entry("", "bare",
                    new Ast.IncludeNode(tok.strVal, l, cl), comment, l, cl);
        }

        if (tok.kind != Lexer.Kind.WORD && tok.kind != Lexer.Kind.STRING) {
            throw new Errors.KilnException(l, cl,
                    "expected key or @include, got " + tok.kind);
        }

        String key = tok.strVal;
        String style = tok.kind == Lexer.Kind.WORD ? "bare" : tok.style;

        Lexer.Kind nxt = peek(0).kind;

        if (nxt == Lexer.Kind.LBRACE || nxt == Lexer.Kind.ANCHOR) {
            Lexer.Token anchor = null;
            if (nxt == Lexer.Kind.ANCHOR) {
                anchor = advance();
                if (peek(0).kind != Lexer.Kind.LBRACE) {
                    Lexer.Token t = peek(0);
                    throw new Errors.KilnException(t.line, t.col,
                            "anchored block requires '{' after '&name'");
                }
            }
            expect(Lexer.Kind.LBRACE);
            List<Ast.Entry> inner = parseEntriesUntil(Lexer.Kind.RBRACE);
            expect(Lexer.Kind.RBRACE);
            checkDuplicateKeys(inner, "block '" + key + "'");
            Ast.ObjectNode obj = new Ast.ObjectNode(l, cl);
            obj.entries = inner;
            Ast.Node value;
            if (anchor != null) {
                value = new Ast.AnchorNode(anchor.strVal, obj, anchor.line, anchor.col);
            } else {
                value = obj;
            }
            comment = takeTrailingComment(comment);
            return new Ast.Entry(key, style, value, comment, l, cl);
        }

        expect(Lexer.Kind.COLON);
        nxt = peek(0).kind;
        Ast.Node value;
        if (nxt == Lexer.Kind.NEWLINE || nxt == Lexer.Kind.EOF
                || nxt == Lexer.Kind.RBRACE || nxt == Lexer.Kind.RBRACKET
                || nxt == Lexer.Kind.COMMA) {
            value = new Ast.NullNode(l, cl);
        } else {
            value = parseValue();
        }
        comment = takeTrailingComment(comment);
        return new Ast.Entry(key, style, value, comment, l, cl);
    }

    private Ast.Node parseValue() throws Errors.KilnException {
        Lexer.Token tok = advance();
        int l = tok.line, cl = tok.col;

        switch (tok.kind) {
            case LBRACE: {
                List<Ast.Entry> inner = parseEntriesUntil(Lexer.Kind.RBRACE);
                expect(Lexer.Kind.RBRACE);
                checkDuplicateKeys(inner, "inline object");
                Ast.ObjectNode obj = new Ast.ObjectNode(l, cl);
                obj.entries = inner;
                return obj;
            }
            case LBRACKET: {
                Ast.ArrayNode arr = new Ast.ArrayNode(l, cl);
                while (true) {
                    skipSeparators();
                    if (peek(0).kind == Lexer.Kind.RBRACKET) break;
                    arr.items.add(parseValue());
                }
                expect(Lexer.Kind.RBRACKET);
                return arr;
            }
            case STRING:
                return new Ast.StringNode(tok.strVal, tok.style, l, cl);
            case NUMBER:
                if (tok.style.equals("float")) {
                    return new Ast.FloatNode(tok.fltVal, l, cl);
                }
                return new Ast.IntNode(tok.intVal, l, cl);
            case BOOL:
                return new Ast.BoolNode(tok.boolVal, l, cl);
            case NULL:
                return new Ast.NullNode(l, cl);
            case ANCHOR: {
                Ast.Node val = parseValue();
                return new Ast.AnchorNode(tok.strVal, val, l, cl);
            }
            case REF:
                return new Ast.RefNode(tok.strVal, l, cl);
            case WORD:
                return new Ast.StringNode(tok.strVal, "bare", l, cl);
            default:
                throw new Errors.KilnException(l, cl, "expected value, got " + tok.kind);
        }
    }

    private void checkDuplicateKeys(List<Ast.Entry> entries, String scope) throws Errors.KilnException {
        Set<String> seen = new HashSet<>();
        for (Ast.Entry e : entries) {
            if (e.key.isEmpty()) continue;
            if (!seen.add(e.key)) {
                throw new Errors.KilnException(e.line, e.col,
                        "duplicate key '" + e.key + "' in " + scope);
            }
        }
    }
}
