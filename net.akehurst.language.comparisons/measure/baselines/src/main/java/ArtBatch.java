// ART reference GLL (gllhp, gllBaseLine) over a list of Java token-text files. Uses art.jar unchanged, via reflection
// (github.com/AJohnstone2007/referenceImplementation, CC BY 4.0). Grammar: rhulTests/jls2_right.art (JLS 2nd edition).
// usage: ./gradlew :measure-baselines:art -Pargs="<grammar.art> <gllhp|gllBaseLine> <fileList> <outCsv> <R> <W>"
// Per file: run 1 = first parse in this JVM for that file; then W warm-up and R measured runs (median, IQR).
// lexParse = the script interpreter's doParse (ART lexer + parser + derivation + interpreter overhead, about 0.25 s per call);
// parse = ParserBase.parse() called directly on the tokens doParse left in the parser, timed with nanoTime (pre-lexed tokens).
import java.lang.reflect.*;
import java.nio.file.*;
import java.util.*;
import java.io.PrintWriter;
import uk.ac.rhul.cs.csle.art.ARTScriptInterpreter;
import uk.ac.rhul.cs.csle.art.term.ITermsLowLevelAPI;
import uk.ac.rhul.cs.csle.art.cfg.ParserBase;

public class ArtBatch {
  static Method doParse; static Field fp; static ARTScriptInterpreter interp;
  static long[] run(String name, String input) throws Exception {
    long t0 = System.nanoTime();
    doParse.invoke(interp, name, input, true, true);
    long t1 = System.nanoTime();
    ParserBase p = (ParserBase) fp.get(interp);
    Field fin = ParserBase.class.getDeclaredField("input"); fin.setAccessible(true);
    Object in = fin.get(p);
    return new long[]{ (t1 - t0) / 1000, (p.endTime - p.startTime) * 1000, in == null ? 0 : Array.getLength(in), p.accepted ? 1 : 0 };
  }
  // the parser alone, on the tokens of the last doParse
  static long parseOnly() throws Exception {
    ParserBase p = (ParserBase) fp.get(interp);
    long t0 = System.nanoTime(); p.parse(); return (System.nanoTime() - t0) / 1000;
  }
  static String mqq(long[] xs) { long[] s = xs.clone(); Arrays.sort(s); return String.format("%.0f,%.0f,%.0f", q(s, .5), q(s, .25), q(s, .75)); }
  static double q(long[] s, double f) { double x = f * (s.length - 1); int i = (int) x; return i + 1 < s.length ? s[i] + (x - i) * (s[i + 1] - s[i]) : s[i]; }
  public static void main(String[] a) throws Exception {
    String grammar = Files.readString(Paths.get(a[0]));
    interp = new ARTScriptInterpreter(new ITermsLowLevelAPI());
    interp.interpret(grammar + "\n!parser gllBaseLine\n");
    doParse = ARTScriptInterpreter.class.getDeclaredMethod("doParse", String.class, String.class, boolean.class, boolean.class); doParse.setAccessible(true);
    fp = ARTScriptInterpreter.class.getDeclaredField("currentParser"); fp.setAccessible(true);
    if (a[1].equals("gllhp")) fp.set(interp, new uk.ac.rhul.cs.csle.art.cfg.gll.GLLHashPool());
    List<String> files = Files.readAllLines(Paths.get(a[2])).stream().filter(s -> !s.isBlank()).toList();
    int R = Integer.parseInt(a[4]), W = Integer.parseInt(a[5]);
    try (PrintWriter w = new PrintWriter(a[3])) {
      w.println("parser,file,chars,tokens,accepted,firstLexParseUs,firstParseOnlyUs(after one doParse),warmLexParseMedUs,warmLexParseQ1Us,warmLexParseQ3Us,warmParseMedUs,warmParseQ1Us,warmParseQ3Us");
      for (String f : files) {
        String input = Files.readString(Paths.get(f));
        long[] r1 = run(f, input);
        long first = parseOnly();
        for (int i = 0; i < W; i++) { run(f, input); parseOnly(); }
        long[] lp = new long[R], pp = new long[R];
        for (int i = 0; i < R; i++) { long[] x = run(f, input); lp[i] = x[0]; pp[i] = parseOnly(); }
        w.println(a[1] + ",\"" + f + "\"," + input.length() + "," + r1[2] + "," + (r1[3] == 1) + "," + r1[0] + "," + first + "," + mqq(lp) + "," + mqq(pp));
        w.flush();
      }
    }
    System.exit(0);
  }
}
