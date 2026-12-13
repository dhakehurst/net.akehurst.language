# AGL measurements

Timing, memory, automaton sizes and selected trees of AGL, with ANTLR 4, ART's reference GLL and Bison as baselines.
Everything that can be downloaded (the Java corpus, the ANTLR grammars, ART) is downloaded at a pinned version and
checked by SHA-256; it is never kept in git. The AGL grammars and sentences are read directly from
`net.akehurst.language/language-repository/languages`; nothing is copied from there.

agl itself is built from the same checkout (`includeBuild` in `../settings.gradle`), not taken from a published version,
so a checkout of a release tag measures exactly that release.

## Running

From the `net.akehurst.language.comparisons` folder (Gradle 9.5, JDK 17 or later):

```
OUT=/some/folder bash measure/run/run.sh            # everything, in order
OUT=/some/folder bash measure/run/run.sh time-dsl   # one step
```

Steps: `sizes noshare time-dsl time-java50 count ablation gll antlr-java50 bison js` (see `run/run.sh`).
Nothing else should run on the machine meanwhile; the load average is logged every minute. All parsers run on the JDK
that runs Gradle, so AGL, ANTLR and ART are measured on the same JDK. Single parts can be run directly:

- `./gradlew :measure:jvmTest` with the `MEASURE_*` environment variables listed at the top of
  `src/jvmTest/kotlin/test_Measure.kt`.
- `./gradlew :measure:jsNodeTest`, `:measure:jsBrowserTest`, `:measure:wasmJsNodeTest` and `:measure:wasmJsBrowserTest` with `MEASURE_JS_CORPUS` (the EXPORT output), `MEASURE_JS_R`, `MEASURE_JS_W`.
- `./gradlew :measure-baselines:antlr -Pargs="..."`, `:measure-baselines:art`, `:measure-baselines:javaToArt` (arguments in the
  usage comment of each class in `baselines/src/main/java`).
- `./gradlew :measure-baselines:fetchJavaCorpus`, `:measure-baselines:fetchArt`, `:measure-baselines:gll20Tok`.

## Layout

- `src/jvmTest/kotlin/test_Measure.kt`: the JVM measurements. Modes:
  - `TIME`: warm timing (W warm-up passes, R measured; median and IQR per sentence), allocated bytes and retained parse-result bytes.
  - `FIRST`: first parse with a new processor, R_FIRST times; second parse; lazy automaton size, bytes and build cache.
  - `TREES`: selected tree with a fresh processor per sentence, one shared processor, and a fully built automaton.
  - `COUNT`, `ABLATION`: GSS nodes, distinct lookahead sets, nodes per position, peak live nodes; lazy, merged and
    no-lookahead parsing (time, nodes, bytes). These need the patch.
  - `TYPING`: prefixes at MEASURE_CUTS points of each sentence; rejection time including the error report.
  - `FULLSIZE`: the fully built automaton. `BNF`: Bison input from the runtime rules. `EXPORT`: the corpus as files for the JS runner.
- `src/webTest/kotlin/test_MeasureJs.kt`: AGL on Node and headless Chromium, compiled to JS and to Wasm (`karma.config.d/measure.js`).
- `instrument/agl-instrument.patch`: `MeasureHooks` in agl-parser (GSS node counting, a no-lookahead switch, a switch that turns off
  structural sharing between grammars). Applied only by the count, ablation and noshare steps and reverted afterwards;
  timing runs use the unchanged sources. The JVM test reaches the hooks by reflection, so it compiles either way.
  'No lookahead' keeps the end-of-text check of the outer parse and the follow check of embedded goals.
- `baselines/`: ANTLR 4.13.2 with the grammars-v4 Java 8, Java and DOT grammars, and two older ANTLR Java 8 grammars that
  grammars-v4 no longer has (`baselines/src/main/antlr`: `spec`, the very slow one, and `optm`); the AGL versions of these
  two are the antlrSpec and antlrOptm corpora; ART's `art.jar` (gllhp, gllBaseLine) with
  its JLS2 grammar. ART reads token text, not Java source (its `Life.java` is already token text): `JavaToArt` makes that
  text with the grammars-v4 Java 8 lexer. The download tasks and the OpenJDK 8 corpus are in `baselines/build.gradle.kts`.
- `bnf/bison-tables.sh`: Bison LALR(1), IELR(1) and canonical LR(1) states, conflicts and table bytes.
- `corpus/java50.txt`: the Java sample, every 50th file of the corpus by length (108 files).
  `corpus/gll20-src.txt`: the 20 Java files compared with ART, as token text (`gll20Tok`).

## Corpora

- AGL's own languages: `languages/agl/<Dsl>/valid` (11 DSLs), each parsed with AGL's grammar for that DSL.
- SysML v2.0 and KerML v1.0 (release 2026-04), each with the `agl` and the `standard` grammar.
- dot (including the graphviz sentences), vistraq, the Statechart sub-grammars.
- `vistraq-persite`: the vistraq grammar with one renamed copy of Expressions for each place it is embedded.
- Java 8: OpenJDK 8 GA (`jdk8u`, tag `jdk8-b132`): `langtools/test/tools/javac` and `jdk/src/share/classes/java`, 5,355 files,
  with the three agl Java 8 grammars (aglOptm, aglModular, aglSpec) and the grammars-v4 ANTLR Java grammars written in AGL
  (antlrOptm, antlrSpec), so the same grammar can be compared in AGL and in ANTLR.

## Run protocol

- One JVM per run, fixed heap (MEASURE_XMX, default 8 GB); parses run on a thread with a 1 GB stack. The JDK, flags and the
  agl commit go into `environment.txt` and `machine.txt`.
- Warm: one processor parses the corpus once (building the automaton on demand), then W more times as warm-up (default 3),
  then R measured passes (default 10). Each sentence reports the median and IQR of its R times.
- First: a new processor per sentence, R_FIRST times (default 3), with median and IQR. The second parse uses the same processor.
- `System.gc()` runs before each measured block, never between parses. Allocation uses the per-thread allocation counter.
- Outcome: OK = a tree and no errors. REJECTED = the parse finished with errors; the time includes the error report.
  TIMEOUT = over MEASURE_TIMEOUT_S (default 120 s). EXCEPTION is counted separately.
- Times are microseconds of `parse()` only; processor creation is not included.
