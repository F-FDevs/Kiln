package kiln;

// Java/Lexer.java
import java.util.ArrayList;
import java.util.List;

public class Lexer {

    public enum Kind {
        WORD, STRING, NUMBER, BOOL, NULL,
        ANCHOR, REF, INCLUDE,
        LBRACE, RBRACE, LBRACKET, RBRACKET, COLON, COMMA, NEWLINE, EOF
    }

    public static class Token {
        public Kind kind;
        public String strVal = "";
        public long intVal = 0;
        public double fltVal = 0;
        public boolean boolVal = false;
        public String style = "";
        public int line;
        public int col;
        public String comment;

        public Token(Kind kind, int line, int col) {
            this.kind = kind; this.line = line; this.col = col;
        }
    }

    private final String src;
    private int pos = 0;
    private int line = 1;
    private int col = 1;
    private String lastComment = null;

    public Lexer(String src) {
        this.src = src;
    }

    private char peek(int offset) {
        int i = pos + offset;
        return i < src.length() ? src.charAt(i) : '\0';
    }

    private char advance() {
        char c = src.charAt(pos++);
        if (c == '\n') { line++; col = 1; } else { col++; }
        return c;
    }

    private Errors.KilnException error(String msg) {
        return new Errors.KilnException(line, col, msg);
    }

    private static boolean isBareStart(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '$';
    }

    private static boolean isBareCont(char c) {
        return isBareStart(c) || (c >= '0' && c <= '9') || c == '.' || c == '-' || c == '/';
    }

    private void skipWsAndComments() throws Errors.KilnException {
        while (pos < src.length()) {
            char c = peek(0);
            if (c == ' ' || c == '\t' || c == '\r') {
                advance();
            } else if (c == '>' && peek(1) == '>') {
                readComment();
            } else {
                break;
            }
        }
    }

    private void readComment() throws Errors.KilnException {
        int sl = line, sc = col;
        advance(); advance();
        StringBuilder buf = new StringBuilder();
        while (pos < src.length()) {
            if (peek(0) == '<' && peek(1) == '<') {
                advance(); advance();
                String text = buf.toString().trim();
                if (lastComment == null) lastComment = text;
                else lastComment = lastComment + "\n" + text;
                return;
            }
            buf.append(advance());
        }
        throw new Errors.KilnException(sl, sc, "unterminated comment");
    }

    public List<Token> tokenize() throws Errors.KilnException {
        List<Token> tokens = new ArrayList<>();
        while (true) {
            skipWsAndComments();
            if (pos >= src.length()) {
                tokens.add(new Token(Kind.EOF, line, col));
                return tokens;
            }
            char c = peek(0);
            int l = line, cl = col;
            if (c == '\n') {
                advance();
                Token t = new Token(Kind.NEWLINE, l, cl);
                t.comment = lastComment;
                lastComment = null;
                tokens.add(t);
                continue;
            }
            Token tok = nextToken();
            tok.comment = lastComment;
            lastComment = null;
            tokens.add(tok);
        }
    }

    private Token nextToken() throws Errors.KilnException {
        char c = peek(0);
        int l = line, cl = col;

        if (c == '{') { advance(); return new Token(Kind.LBRACE, l, cl); }
        if (c == '}') { advance(); return new Token(Kind.RBRACE, l, cl); }
        if (c == '[') { advance(); return new Token(Kind.LBRACKET, l, cl); }
        if (c == ']') { advance(); return new Token(Kind.RBRACKET, l, cl); }
        if (c == ':') { advance(); return new Token(Kind.COLON, l, cl); }
        if (c == ',') { advance(); return new Token(Kind.COMMA, l, cl); }

        if (c == '&') {
            advance();
            String name = readBareWord();
            if (name.isEmpty()) throw new Errors.KilnException(l, cl, "expected anchor name");
            Token t = new Token(Kind.ANCHOR, l, cl);
            t.strVal = name;
            return t;
        }
        if (c == '*') {
            advance();
            String name = readBareWord();
            if (name.isEmpty()) throw new Errors.KilnException(l, cl, "expected reference name");
            Token t = new Token(Kind.REF, l, cl);
            t.strVal = name;
            return t;
        }
        if (c == '@') {
            advance();
            String word = readBareWord();
            if (!word.equals("include")) {
                throw new Errors.KilnException(l, cl, "unknown directive '@" + word + "'");
            }
            skipWsAndComments();
            char q = peek(0);
            if (q != '"' && q != '\'') {
                throw new Errors.KilnException(line, col, "@include expects a quoted path");
            }
            String s = readSimpleString(q);
            Token t = new Token(Kind.INCLUDE, l, cl);
            t.strVal = s;
            return t;
        }
        if (c == '"') {
            if (peek(1) == '"' && peek(2) == '"') {
                Token t = new Token(Kind.STRING, l, cl);
                t.strVal = readTripleString();
                t.style = "\"\"\"";
                return t;
            }
            Token t = new Token(Kind.STRING, l, cl);
            t.strVal = readSimpleString('"');
            t.style = "\"";
            return t;
        }
        if (c == '\'') {
            Token t = new Token(Kind.STRING, l, cl);
            t.strVal = readSimpleString('\'');
            t.style = "'";
            return t;
        }
        if (c == '`') {
            Token t = new Token(Kind.STRING, l, cl);
            t.strVal = readRawString();
            t.style = "`";
            return t;
        }

        if (c == '+' || c == '-' || (c >= '0' && c <= '9')) {
            return readNumber();
        }

        if (isBareStart(c) || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
            String word = readBareWord();
            if (word.equals("true")) {
                Token t = new Token(Kind.BOOL, l, cl);
                t.boolVal = true;
                return t;
            }
            if (word.equals("false")) {
                Token t = new Token(Kind.BOOL, l, cl);
                t.boolVal = false;
                return t;
            }
            if (word.equals("null")) {
                return new Token(Kind.NULL, l, cl);
            }
            Token t = new Token(Kind.WORD, l, cl);
            t.strVal = word;
            return t;
        }

        throw new Errors.KilnException(l, cl, "unexpected character '" + c + "'");
    }

    private String readBareWord() {
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = peek(0);
            if (c == '$' && peek(1) == '{') {
                sb.append(advance());
                sb.append(advance());
                while (pos < src.length() && peek(0) != '}') {
                    sb.append(advance());
                }
                if (pos < src.length()) sb.append(advance());
                continue;
            }
            if (isBareCont(c)) {
                sb.append(advance());
            } else {
                break;
            }
        }
        return sb.toString();
    }

    private String readSimpleString(char quote) throws Errors.KilnException {
        int l = line, cl = col;
        advance();
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = peek(0);
            if (c == quote) {
                advance();
                return sb.toString();
            }
            if (c == '\\') {
                advance();
                sb.append(readEscape());
            } else {
                sb.append(advance());
            }
        }
        throw new Errors.KilnException(l, cl, "unterminated string");
    }

    private String readTripleString() throws Errors.KilnException {
        int l = line, cl = col;
        for (int i = 0; i < 3; i++) advance();
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            if (peek(0) == '"' && peek(1) == '"' && peek(2) == '"') {
                for (int i = 0; i < 3; i++) advance();
                return sb.toString();
            }
            if (peek(0) == '\\') {
                advance();
                sb.append(readEscape());
            } else {
                sb.append(advance());
            }
        }
        throw new Errors.KilnException(l, cl, "unterminated triple string");
    }

    private String readRawString() throws Errors.KilnException {
        int l = line, cl = col;
        advance();
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            if (peek(0) == '`') {
                advance();
                return sb.toString();
            }
            sb.append(advance());
        }
        throw new Errors.KilnException(l, cl, "unterminated raw string");
    }

    private String readEscape() throws Errors.KilnException {
        char c = peek(0);
        switch (c) {
            case 'n': advance(); return "\n";
            case 't': advance(); return "\t";
            case 'r': advance(); return "\r";
            case 'b': advance(); return "\b";
            case 'f': advance(); return "\f";
            case '"': advance(); return "\"";
            case '\'': advance(); return "'";
            case '\\': advance(); return "\\";
            case 'u': {
                advance();
                if (peek(0) == '{') {
                    advance();
                    StringBuilder hex = new StringBuilder();
                    while (pos < src.length() && peek(0) != '}') hex.append(advance());
                    if (pos >= src.length()) throw error("unterminated \\u{...} escape");
                    advance();
                    int cp;
                    try {
                        cp = Integer.parseInt(hex.toString(), 16);
                    } catch (NumberFormatException e) {
                        throw error("invalid \\u{...} escape");
                    }
                    if (cp < 0 || cp > 0x10FFFF) throw error("invalid \\u{...} escape");
                    return new String(Character.toChars(cp));
                }
                StringBuilder hex = new StringBuilder();
                for (int i = 0; i < 4; i++) {
                    if (pos >= src.length()) throw error("truncated \\u escape");
                    hex.append(advance());
                }
                int cp;
                try {
                    cp = Integer.parseInt(hex.toString(), 16);
                } catch (NumberFormatException e) {
                    throw error("invalid \\u escape");
                }
                return String.valueOf((char) cp);
            }
            default:
                throw error("unknown escape '\\" + c + "'");
        }
    }

    private Token readNumber() throws Errors.KilnException {
        int l = line, cl = col;
        StringBuilder sb = new StringBuilder();
        if (peek(0) == '+' || peek(0) == '-') sb.append(advance());

        if (peek(0) == '0' && (peek(1) == 'x' || peek(1) == 'X')) {
            sb.append(advance());
            sb.append(advance());
            while (pos < src.length()) {
                char c = peek(0);
                if ((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F') || c == '_') {
                    sb.append(advance());
                } else break;
            }
            String text = sb.toString().replace("_", "");
            try {
                long n = Long.parseLong(text.substring(2), 16);
                if (text.startsWith("-")) n = -n;
                Token t = new Token(Kind.NUMBER, l, cl);
                t.intVal = n;
                t.style = "int";
                return t;
            } catch (NumberFormatException e) {
                throw new Errors.KilnException(l, cl, "invalid hex number '" + text + "'");
            }
        }

        if (peek(0) == '0' && (peek(1) == 'b' || peek(1) == 'B')) {
            sb.append(advance());
            sb.append(advance());
            while (pos < src.length()) {
                char c = peek(0);
                if (c == '0' || c == '1' || c == '_') {
                    sb.append(advance());
                } else break;
            }
            String text = sb.toString().replace("_", "");
            try {
                boolean neg = text.startsWith("-");
                String body = text.substring(neg ? 3 : 2);
                long n = Long.parseLong(body, 2);
                if (neg) n = -n;
                Token t = new Token(Kind.NUMBER, l, cl);
                t.intVal = n;
                t.style = "int";
                return t;
            } catch (NumberFormatException e) {
                throw new Errors.KilnException(l, cl, "invalid binary number '" + text + "'");
            }
        }

        while (pos < src.length()) {
            char c = peek(0);
            if ((c >= '0' && c <= '9') || c == '_') sb.append(advance());
            else break;
        }

        boolean isFloat = false;
        if (peek(0) == '.') {
            isFloat = true;
            sb.append(advance());
            while (pos < src.length()) {
                char c = peek(0);
                if ((c >= '0' && c <= '9') || c == '_') sb.append(advance());
                else break;
            }
        }
        if (peek(0) == 'e' || peek(0) == 'E') {
            isFloat = true;
            sb.append(advance());
            if (peek(0) == '+' || peek(0) == '-') sb.append(advance());
            if (!(peek(0) >= '0' && peek(0) <= '9')) {
                throw new Errors.KilnException(l, cl, "expected exponent digits");
            }
            while (pos < src.length()) {
                char c = peek(0);
                if (c >= '0' && c <= '9') sb.append(advance());
                else break;
            }
        }

        String text = sb.toString().replace("_", "");
        if (isFloat) {
            try {
                Token t = new Token(Kind.NUMBER, l, cl);
                t.fltVal = Double.parseDouble(text);
                t.style = "float";
                return t;
            } catch (NumberFormatException e) {
                throw new Errors.KilnException(l, cl, "invalid number '" + text + "'");
            }
        }
        try {
            Token t = new Token(Kind.NUMBER, l, cl);
            t.intVal = Long.parseLong(text, 10);
            t.style = "int";
            return t;
        } catch (NumberFormatException e) {
            throw new Errors.KilnException(l, cl, "invalid number '" + text + "'");
        }
    }
}
