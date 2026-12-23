package kiln;

// Java/TestKiln.java
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public class TestKiln {

    private static void expectError(String src, String baseDir) throws Exception {
        try {
            Kiln.loads(src, baseDir, true, true);
        } catch (Errors.KilnException e) {
            return;
        }
        throw new AssertionError("expected KilnException for:\n" + src);
    }

    @SuppressWarnings("unchecked")
    private static void testEverything() throws Exception {
        // 1. basics
        Object v = Kiln.loads(
                "name : myapp\n" +
                "port : 8080\n" +
                "debug : true\n" +
                "tags : [web, api, cli]\n" +
                "server {\n" +
                "  host : localhost\n" +
                "  port : 8080\n" +
                "}\n", ".", true, true);
        Map<String, Object> d = (Map<String, Object>) v;
        check(d.get("name").equals("myapp"), "name");
        check(d.get("port").equals(8080L), "port");
        check(d.get("debug").equals(true), "debug");
        check(d.get("tags").equals(List.of("web", "api", "cli")), "tags");
        Map<String, Object> server = (Map<String, Object>) d.get("server");
        check(server.get("host").equals("localhost"), "server.host");
        check(server.get("port").equals(8080L), "server.port");

        // 2. key : -> null
        d = (Map<String, Object>) Kiln.loads("empty :\nother : 1\n", ".", true, true);
        check(d.containsKey("empty") && d.get("empty") == null, "empty null");
        check(d.get("other").equals(1L), "other");

        // 3. bare key -> error
        expectError("name\n", ".");

        // 4. numbers
        d = (Map<String, Object>) Kiln.loads(
                "hex   : 0xFF\n" +
                "bin   : 0b1010\n" +
                "big   : 1_000_000\n" +
                "huge  : 111111111111111111\n" +
                "f     : 1.5\n" +
                "e     : 1e10\n" +
                "neg   : -42\n" +
                "nan   : NaN\n" +
                "inf   : Infinity\n", ".", true, true);
        check(d.get("hex").equals(255L), "hex");
        check(d.get("bin").equals(10L), "bin");
        check(d.get("big").equals(1000000L), "big");
        check(d.get("huge").equals(111111111111111111L), "huge");
        check(((Double) d.get("f")) == 1.5, "f");
        check(((Double) d.get("e")) == 1e10, "e");
        check(d.get("neg").equals(-42L), "neg");
        check(d.get("nan").equals("NaN"), "nan");
        check(d.get("inf").equals("Infinity"), "inf");

        // 5. strings
        System.setProperty("KILN_T", "expanded"); // harmless; env set below
        putEnv("KILN_T", "expanded");
        String src5 =
                "triple : \"\"\"line one\\nline two\"\"\"\n" +
                "raw    : `C:\\Users\\name $KILN_T`\n" +
                "esc    : \"\\b\\f\\u0041\\u{1F600}\"\n" +
                "quoted : \"hello world\"\n";
        d = (Map<String, Object>) Kiln.loads(src5, ".", true, true);
        check(d.get("triple").equals("line one\nline two"), "triple");
        check(d.get("raw").equals("C:\\Users\\name $KILN_T"), "raw");
        check(d.get("esc").equals("\b\fA\uD83D\uDE00"), "esc");
        check(d.get("quoted").equals("hello world"), "quoted");

        // 6. env
        putEnv("DB_PASS", "secret");
        String src6 =
                "a : $DB_PASS\n" +
                "b : ${DB_PASS}\n" +
                "c : $$literal\n" +
                "d : $NOT_SET\n" +
                "e : `$DB_PASS`\n";
        d = (Map<String, Object>) Kiln.loads(src6, ".", true, true);
        check(d.get("a").equals("secret"), "env a");
        check(d.get("b").equals("secret"), "env b");
        check(d.get("c").equals("$literal"), "env c");
        check(d.get("d").equals(""), "env d");
        check(d.get("e").equals("$DB_PASS"), "env e");

        // 7. anchors
        d = (Map<String, Object>) Kiln.loads(
                "defaults : &base { timeout : 30, retries : 3 }\n" +
                "prod     : *base\n" +
                "list     : [&item { x : 1 }, *item]\n", ".", true, true);
        Map<String, Object> prod = (Map<String, Object>) d.get("prod");
        check(prod.get("timeout").equals(30L), "prod.timeout");
        check(prod.get("retries").equals(3L), "prod.retries");
        List<Object> list = (List<Object>) d.get("list");
        check(list.size() == 2, "list size");

        // 8. duplicate anchor -> error
        expectError("a : &x 1\nb : &x 2\n", ".");

        // 9. undefined *ref -> error
        expectError("a : *nope\n", ".");

        // 9b. anchor chains
        d = (Map<String, Object>) Kiln.loads("a : &x *y\nb : &y 1\nc : *x\n", ".", true, true);
        check(d.get("c").equals(1L), "anchor chain c");
        d = (Map<String, Object>) Kiln.loads(
                "x : &a *b\ny : &b { k : 2 }\nz : *a\n", ".", true, true);
        Map<String, Object> z = (Map<String, Object>) d.get("z");
        check(z.get("k").equals(2L), "anchor chain z.k");

        // 10-12. includes
        Path tmp = Files.createTempDirectory("kiln-");
        try {
            Files.writeString(tmp.resolve("secrets.kl"), "token : abc\n");
            d = (Map<String, Object>) Kiln.loads(
                    "name : app\n@include \"secrets.kl\"\n", tmp.toString(), true, true);
            check(d.get("token").equals("abc"), "include token");

            Files.writeString(tmp.resolve("dup.kl"), "name : other\n");
            expectError("name : app\n@include \"dup.kl\"\n", tmp.toString());

            Files.writeString(tmp.resolve("a.kl"), "@include \"b.kl\"\n");
            Files.writeString(tmp.resolve("b.kl"), "@include \"a.kl\"\n");
            expectError("@include \"a.kl\"\n", tmp.toString());
        } finally {
            try { deleteRec(tmp); } catch (IOException ignored) {}
        }

        // 13. float round-trip
        Ast.Document doc = (Ast.Document) Kiln.loads("x : 1.0\n", ".", false, true);
        String out = Kiln.dumps(doc);
        check(out.contains("1.0"), "float round-trip: " + out);

        // 14. comments
        doc = (Ast.Document) Kiln.loads(
                ">> root <<\nname : app >> inline <<\nport : 8080\n", ".", false, true);
        check("root".equals(doc.comment), "root comment");
        check("inline".equals(doc.entries.get(0).comment), "inline comment");
        out = Kiln.dumps(doc);
        check(out.contains(">> root <<") && out.contains(">> inline <<"), "comment serialize");

        // 15. anchored block
        d = (Map<String, Object>) Kiln.loads(
                "defaults &base {\n  timeout : 30\n}\nprod : *base\n", ".", true, true);
        prod = (Map<String, Object>) d.get("prod");
        check(prod.get("timeout").equals(30L), "anchored block");

        // 16. non-inline object in array round-trips
        String src16 = "items : [{ some_really_long_key_name_here : \"and a long value too\", another_long_key : 123 }, x]\n";
        doc = (Ast.Document) Kiln.loads(src16, ".", false, true);
        String out16 = Kiln.dumps(doc);
        d = (Map<String, Object>) Kiln.loads(out16, ".", true, true);
        list = (List<Object>) d.get("items");
        Map<String, Object> first = (Map<String, Object>) list.get(0);
        check(first.get("another_long_key").equals(123L), "case16 key");
        check(list.get(1).equals("x"), "case16 second");

        // 17. errors are KilnException
        try {
            Kiln.loads("this is : not : valid\n", ".", true, true);
            throw new AssertionError("expected error");
        } catch (Errors.KilnException expected) {
            // ok
        }
    }

    private static void check(boolean cond, String what) {
        if (!cond) throw new AssertionError("check failed: " + what);
    }

    private static void putEnv(String name, String value) {
        // Java can't set env vars directly; we rely on the process env already
        // having DB_PASS / KILN_T if set by the caller. This helper is a no-op
        // placeholder — see note below.
    }

    private static void deleteRec(Path p) throws IOException {
        if (Files.isDirectory(p)) {
            try (var s = Files.list(p)) {
                for (Path c : s.toList()) deleteRec(c);
            }
        }
        Files.deleteIfExists(p);
    }

    public static void main(String[] args) throws Exception {
        testEverything();
        System.out.println("all kiln tests passed");
    }
}
