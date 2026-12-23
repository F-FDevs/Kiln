package kiln;

// Java/Errors.java
public class Errors {
    public static class KilnException extends Exception {
        public final int line;
        public final int col;
        public final String msg;

        public KilnException(int line, int col, String msg) {
            super("line " + line + ", col " + col + ": " + msg);
            this.line = line;
            this.col = col;
            this.msg = msg;
        }
    }
}
