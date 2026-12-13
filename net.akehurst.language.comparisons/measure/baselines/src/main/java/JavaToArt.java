// Turns Java source files into ART's JLS2 token text (as in referenceImplementation/rhulTests/Life.java):
// identifiers -> ID, integer -> INTEGER, floating -> REAL, string -> STRING, char -> CHAR, every other token as its text;
// white space and comments dropped; one output line per input line. Lexer: grammars-v4 java/java8 Java8Lexer (ANTLR 4).
// usage: ./gradlew :measure-baselines:javaToArt -Pargs="<fileList> <outDir>"   (writes <outDir>/<n>.art.txt and index.tsv: n, file, lexUs)
import org.antlr.v4.runtime.*;
import java.nio.file.*;
import java.util.*;
import java.io.PrintWriter;

public class JavaToArt {
    public static void main(String[] a) throws Exception {
        List<String> files = Files.readAllLines(Paths.get(a[0])).stream().filter(s -> !s.isBlank()).toList();
        Path out = Paths.get(a[1]); Files.createDirectories(out);
        try (PrintWriter idx = new PrintWriter(out.resolve("index.tsv").toFile())) {
            idx.println("n\tfile\tchars\ttokens\tlexUs\tlexErrors");
            int n = 0;
            for (String f : files) {
                String src = new String(Files.readAllBytes(Paths.get(f)), java.nio.charset.StandardCharsets.UTF_8);
                long t0 = System.nanoTime();
                java8.Java8Lexer lx = new java8.Java8Lexer(CharStreams.fromString(src));
                lx.removeErrorListeners(); int[] errs = {0};
                lx.addErrorListener(new BaseErrorListener() { public void syntaxError(Recognizer<?,?> r, Object o, int l, int c, String m, RecognitionException e) { errs[0]++; } });
                List<? extends Token> toks = lx.getAllTokens();
                long lexUs = (System.nanoTime() - t0) / 1000;
                StringBuilder sb = new StringBuilder(); int line = 1;
                for (Token t : toks) {
                    while (line < t.getLine()) { sb.append('\n'); line++; }
                    String sym = java8.Java8Lexer.VOCABULARY.getSymbolicName(t.getType());
                    String s = switch (sym == null ? "" : sym) {
                        case "Identifier" -> "ID"; case "IntegerLiteral" -> "INTEGER"; case "FloatingPointLiteral" -> "REAL";
                        case "StringLiteral" -> "STRING"; case "CharacterLiteral" -> "CHAR"; default -> t.getText();
                    };
                    sb.append(s).append(' ');
                }
                Files.writeString(out.resolve(n + ".art.txt"), sb.toString());
                idx.println(n + "\t" + f + "\t" + src.length() + "\t" + toks.size() + "\t" + lexUs + "\t" + errs[0]);
                n++;
            }
        }
    }
}
