// ANTLR 4 baseline driver for the AGL measurements (see ../../../README.md).
// Usage: ./gradlew :measure-baselines:antlr -Pargs="<lexerClass> <parserClass> <startRule> <fileList> <outCsv> [R] [W] [timeoutS]"
// fileList: one path per line (the corpus, in the order used by the AGL harness).
// For each file:
//   first : the parse with an empty DFA cache (interpreter.clearDFA() before it): ANTLR's equivalent of AGL's fresh lazy automaton
//   second: the parse right after (DFA cache filled by that file only)
//   warm  : after W warm-up passes over the whole corpus, R measured passes; median and IQR
// Also: allocated bytes of one warm parse (thread allocation counter), syntax errors, and at the end the ATN sizes and DFA cache size.
import org.antlr.v4.runtime.*;
import org.antlr.v4.runtime.atn.*;
import org.antlr.v4.runtime.dfa.DFA;
import org.antlr.v4.runtime.tree.ParseTree;
import java.io.*;
import java.lang.management.ManagementFactory;
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

public class AntlrDriver {
    static Constructor<?> lexC, parC; static Method start;
    static final com.sun.management.ThreadMXBean TMX = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
    record R(long us, int errors, long alloc, boolean timeout) {}
    static Parser lastParser;

    static R parse(String text, boolean clear) throws Exception {
        Lexer lx = (Lexer) lexC.newInstance(CharStreams.fromString(text));
        lx.removeErrorListeners();
        int[] errs = {0};
        BaseErrorListener el = new BaseErrorListener() { public void syntaxError(Recognizer<?,?> r, Object o, int l, int c, String m, RecognitionException e) { errs[0]++; } };
        lx.addErrorListener(el);
        Parser p = (Parser) parC.newInstance(new CommonTokenStream(lx));
        p.removeErrorListeners(); p.addErrorListener(el);
        if (clear) { p.getInterpreter().clearDFA(); lx.getInterpreter().clearDFA(); }
        long a0 = TMX.getCurrentThreadAllocatedBytes(); long t0 = System.nanoTime();
        start.invoke(p);   // lexing happens inside (CommonTokenStream is lazy): time = lex + parse, like AGL
        long t = (System.nanoTime() - t0) / 1000; long a = TMX.getCurrentThreadAllocatedBytes() - a0;
        lastParser = p;
        return new R(t, errs[0], a, false);
    }

    static ExecutorService ex = Executors.newSingleThreadExecutor(r -> { Thread t = new Thread(null, r, "parse", 1L << 30); t.setDaemon(true); return t; });
    static long timeoutS = 120;
    static R parseT(String text, boolean clear) throws Exception {
        Future<R> f = ex.submit(() -> parse(text, clear));
        try { return f.get(timeoutS, TimeUnit.SECONDS); } catch (TimeoutException e) { f.cancel(true); return new R(timeoutS * 1_000_000, -1, -1, true); }
    }

    static String mqq(long[] xs) { long[] s = xs.clone(); Arrays.sort(s); return String.format("%.0f,%.0f,%.0f", q(s, .5), q(s, .25), q(s, .75)); }
    static double q(long[] s, double f) { double x = f * (s.length - 1); int i = (int) x; return i + 1 < s.length ? s[i] + (x - i) * (s[i + 1] - s[i]) : s[i]; }

    static int dfaStates(DFA[] dfas) { int n = 0; for (DFA d : dfas) if (d != null) n += d.states.size(); return n; }

    public static void main(String[] a) throws Exception {
        Class<?> lc = Class.forName(a[0]), pc = Class.forName(a[1]);
        lexC = lc.getConstructor(CharStream.class); parC = pc.getConstructor(TokenStream.class); start = pc.getMethod(a[2]);
        List<String> files = Files.readAllLines(Paths.get(a[3])).stream().filter(s -> !s.isBlank()).toList();
        int R = a.length > 5 ? Integer.parseInt(a[5]) : 10, W = a.length > 6 ? Integer.parseInt(a[6]) : 3;
        if (a.length > 7) timeoutS = Long.parseLong(a[7]);
        List<String> texts = new ArrayList<>(); for (String f : files) texts.add(Files.readString(Paths.get(f)));
        int n = texts.size();
        long[] first = new long[n], second = new long[n], alloc = new long[n]; int[] errs = new int[n]; boolean[] to = new boolean[n];
        for (int i = 0; i < n; i++) { R x = parseT(texts.get(i), true); first[i] = x.us(); errs[i] = x.errors(); to[i] = x.timeout(); second[i] = to[i] ? -1 : parseT(texts.get(i), false).us(); }
        // ATN and DFA after a corpus pass from empty caches
        lastParser.getInterpreter().clearDFA();
        for (int i = 0; i < n; i++) if (!to[i]) parseT(texts.get(i), false);
        Parser p = lastParser;
        DFA[] pd = p.getInterpreter().decisionToDFA;
        String atnInfo = "parserAtnStates=" + p.getATN().states.size() + " parserDecisions=" + p.getATN().getNumberOfDecisions()
            + " parserSerializedAtnInts=" + new ATNSerializer(p.getATN()).serialize().size()
            + " parserDfaStatesAfterCorpus=" + dfaStates(pd);
        for (int w = 0; w < W; w++) for (int i = 0; i < n; i++) if (!to[i]) parseT(texts.get(i), false);
        long[][] warm = new long[n][R];
        for (int r = 0; r < R; r++) for (int i = 0; i < n; i++) { if (to[i]) { warm[i][r] = -1; continue; } R x = parseT(texts.get(i), false); warm[i][r] = x.us(); if (r == R - 1) alloc[i] = x.alloc(); }
        try (PrintWriter w = new PrintWriter(a[4])) {
            w.println("index,file,chars,outcome,errors,firstUs,secondUs,warmMedUs,warmQ1Us,warmQ3Us,allocBytes");
            for (int i = 0; i < n; i++) w.println(i + ",\"" + files.get(i) + "\"," + texts.get(i).length() + "," + (to[i] ? "TIMEOUT" : errs[i] == 0 ? "OK" : "REJECTED") + "," + errs[i] + "," + first[i] + "," + second[i] + "," + mqq(warm[i]) + "," + alloc[i]);
        }
        // JOL-free size of the DFA cache is not available; report state counts. The lexer ATN too.
        Lexer lx = (Lexer) lexC.newInstance(CharStreams.fromString(""));
        Files.writeString(Paths.get(a[4] + ".atn.txt"), atnInfo + " lexerAtnStates=" + lx.getATN().states.size() + " lexerDfaStates=" + dfaStates(lx.getInterpreter().decisionToDFA)
            + " jvm=" + System.getProperty("java.version") + " R=" + R + " W=" + W + "\n");
        ex.shutdownNow(); System.exit(0);
    }
}
