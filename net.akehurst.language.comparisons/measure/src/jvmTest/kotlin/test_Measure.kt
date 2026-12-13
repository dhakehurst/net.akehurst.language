package net.akehurst.language.comparisons.measure

// AGL performance measurements, see ../../../README.md for the run protocol and the meaning of every column.
// Run from the comparisons folder:  ./gradlew :measure:jvmTest   with the environment below.
//
// Env:
//   MEASURE_OUT        output folder (Gradle default: the build folder, measure-out)
//   MEASURE_CORPORA    comma list of corpus-name prefixes (default: all corpora)
//   MEASURE_MODES      comma list of TIME, FIRST, TREES, COUNT, ABLATION, TYPING, FULLSIZE, BNF, EXPORT (default TIME)
//   MEASURE_R          measured repetitions for warm timing (default 10); MEASURE_W warm-up passes (default 3)
//   MEASURE_R_FIRST    repetitions of the first parse, each in a new processor (default 3)
//   MEASURE_MAX        max sentences per corpus; MEASURE_EVERY only every n-th sentence (default 1)
//   MEASURE_TIMEOUT_S  per-parse time limit in seconds; a parse over it is a timeout, not a rejection (default 120)
//   MEASURE_LANGUAGES  the language-repository languages folder (default: the one in this checkout)
//   MEASURE_JAVA_DIR   the Java corpus folder (Gradle default: :measure-baselines:fetchJavaCorpus); MEASURE_JAVA_LIST a file list
//   MEASURE_CUTS       typing workload: cut points per sentence (default 10)
//   MEASURE_NOSHARE    set: no structural sharing of equal rules between grammars (needs the patch; per-site copies of vistraq)
// COUNT and ABLATION need the instrumentation patch (instrument/agl-instrument.patch); without it they write a NOPATCH file.

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmbedded
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.automaton.leftcorner.AutomatonCore
import net.akehurst.language.automaton.leftcorner.ParserStateSet
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import org.openjdk.jol.info.GraphLayout
import java.io.File
import java.io.PrintWriter
import java.lang.management.ManagementFactory
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test

class test_Measure {

    /** grammar: the grammar text; target: target grammar name (null = last); goal: goal rule (null = default) */
    data class Corpus(val name: String, val grammar: () -> String, val goal: String?, val target: String?, val sentences: () -> List<Pair<String, String>>)

    val out = File(System.getenv("MEASURE_OUT") ?: "build/measure-out").also { it.mkdirs() }
    val modes = (System.getenv("MEASURE_MODES") ?: "TIME").split(",").map { it.trim() }.toSet()
    val R = System.getenv("MEASURE_R")?.toIntOrNull() ?: 10
    val W = System.getenv("MEASURE_W")?.toIntOrNull() ?: 3
    val RF = System.getenv("MEASURE_R_FIRST")?.toIntOrNull() ?: 3
    val maxS = System.getenv("MEASURE_MAX")?.toIntOrNull() ?: Int.MAX_VALUE
    val every = (System.getenv("MEASURE_EVERY")?.toIntOrNull() ?: 1).coerceAtLeast(1)
    val timeoutS = System.getenv("MEASURE_TIMEOUT_S")?.toLong() ?: 120L
    val cuts = System.getenv("MEASURE_CUTS")?.toIntOrNull() ?: 10
    val repo = File(System.getenv("MEASURE_LANGUAGES") ?: "../../net.akehurst.language/language-repository/languages")

    // ---------------- corpora ----------------
    fun file(p: String) = (if (p.startsWith("/")) File(p) else File(repo, p))
    fun dirFiles(dir: File, ext: String) = dir.walkTopDown().filter { it.isFile && it.name.endsWith(ext) }
        .map { it.relativeTo(dir).path to it.readText() }.sortedBy { it.first }.toList()
    fun lines(f: File) = f.readLines().mapIndexedNotNull { i, t -> t.trim().takeIf { it.isNotEmpty() && !it.startsWith("//") }?.let { "line${i + 1}" to it } }
    fun linesFor(f: File, goal: String): List<Pair<String, String>> {
        var g: String? = null
        val res = mutableListOf<Pair<String, String>>()
        f.readLines().forEachIndexed { i, raw ->
            val line = raw.trim()
            when {
                line.isEmpty() -> Unit
                line.startsWith("//#") -> g = line.substringAfter("//#").trim().ifEmpty { null }
                line.startsWith("//") -> Unit
                g == goal -> res += Pair("line${i + 1}", line)
            }
        }
        return res
    }
    fun javaFiles(): List<Pair<String, String>> {
        val dir = File(System.getenv("MEASURE_JAVA_DIR") ?: error("MEASURE_JAVA_DIR not set (Gradle sets it to the downloaded corpus)"))
        // MEASURE_JAVA_LIST: a file with one path per line, in that order (e.g. corpus/java50.txt); relative paths are in MEASURE_JAVA_DIR
        System.getenv("MEASURE_JAVA_LIST")?.let { l ->
            return File(l).readLines().map { it.trim() }.filter { it.isNotEmpty() }.map { p -> p to (if (File(p).isAbsolute) File(p) else File(dir, p)).readText() }
        }
        return dir.walkTopDown().filter { it.isFile && it.name.endsWith(".java") }.map { it.relativeTo(dir).path to it.readText() }.sortedBy { it.second.length }.toList()
    }

    // AGL's own languages: the hand-written corpus language-repository/languages/agl/<Dsl>/valid,
    // parsed with the registry's grammar for that DSL, from the goal in the folder's test_AllLanguages.options ('goal: <rule>').
    // A first line '#<goal>' is the file's own goal (as in test_AllLanguages); it is stripped and must equal the folder goal.
    fun aglDir(dsl: String) = file("agl/$dsl")
    fun aglGoal(dsl: String): String = File(aglDir(dsl), "test_AllLanguages.options").readLines()
        .map { it.substringBefore("//").trim() }.first { it.startsWith("goal:") }.substringAfter("goal:").trim()
    fun aglFiles(dsl: String): List<Pair<String, String>> {
        val goal = aglGoal(dsl)
        val d = File(aglDir(dsl), "valid")
        return (d.listFiles() ?: emptyArray()).filter { it.isFile }.sortedBy { it.name }.map { f ->
            val t = f.readText()
            val s = if (t.startsWith("#")) {
                val g = t.substringBefore("\n").substringAfter("#").trim()
                check(g == goal) { "${f.path}: own goal '$g' differs from folder goal '$goal'" }
                t.substringAfter("\n")
            } else t
            "agl/$dsl/valid/${f.name}" to s
        }
    }
    fun aglLang(name: String, dsl: String, def: () -> net.akehurst.language.api.processor.LanguageDefinition<*, *>) =
        // target = the registry processor's target grammar (the definition string of Format puts Template last)
        Corpus("agl-$name", { def().grammarString!!.value }, aglGoal(dsl), def().processor!!.targetGrammar!!.name.value) { aglFiles(dsl) }

    val scFile by lazy { file("Statecharts/version_/valid.txt") }
    val scGoals: List<String> by lazy { scFile.readLines().map { it.trim() }.filter { it.startsWith("//#") }.map { it.substringAfter("//#").trim() }.filter { it.isNotEmpty() }.distinct() }

    val allCorpora: List<Corpus> by lazy {
        val reg = Agl.registry.agl
        listOf(
            aglLang("grammar", "Grammar") { reg.grammar },
            aglLang("expressions", "Expressions") { reg.expressions },
            aglLang("types", "Types") { reg.types },
            aglLang("transform", "AsmTransform") { reg.asmTransform },
            aglLang("references", "CrossReferences") { reg.crossReference },
            aglLang("style", "Style") { reg.style },
            aglLang("format", "Format") { reg.format },
            aglLang("m2m", "M2mTransform") { reg.m2mTransform },
            aglLang("m2mtest", "M2mTransformTest") { reg.m2mTransformTest },
            aglLang("completion", "Completion") { reg.completion },
            aglLang("base", "Base") { reg.base },
            Corpus("sysml20-agl", { file("SysML/v2.0_2026-04/languages/agl/grammar.agl-grm").readText() }, null, null) { dirFiles(file("SysML/v2.0_2026-04/valid"), ".sysml") },
            Corpus("sysml20-std", { file("SysML/v2.0_2026-04/languages/standard/grammar.agl-grm").readText() }, null, null) { dirFiles(file("SysML/v2.0_2026-04/valid"), ".sysml") },
            Corpus("kerml10-agl", { file("KerML/v1.0_2026-04/languages/agl/grammar.agl-grm").readText() }, null, null) { dirFiles(file("KerML/v1.0_2026-04/valid"), ".kerml") },
            Corpus("kerml10-std", { file("KerML/v1.0_2026-04/languages/standard/grammar.agl-grm").readText() }, null, null) { dirFiles(file("KerML/v1.0_2026-04/valid"), ".kerml") },
            Corpus("dot", { file("dot/version_9.0.0/grammar.agl-grm").readText() }, null, null) { (dirFiles(file("dot/version_9.0.0/valid"), ".dot") + dirFiles(file("dot/version_9.0.0/valid"), ".gv")).sortedBy { it.first } },  // .gv: graphviz sentences
            Corpus("vistraq", { file("vistraq/version_/grammar.agl-grm").readText() }, "query", "Unit") { lines(file("vistraq/version_/valid.txt")) },
            // the per-site alternative measured for real: one renamed copy of Expressions for each place it is embedded
            Corpus("vistraq-persite", { perSiteCopies(file("vistraq/version_/grammar.agl-grm").readText(), "Expressions").also { File(out, "vistraq-persite.agl-grm").writeText(it) } }, "query", "Unit") { lines(file("vistraq/version_/valid.txt")) },
        ) + scGoals.map { gr ->
            val tg = gr.substringBefore("::"); val rule = gr.substringAfter("::")
            Corpus("sc-$tg-$rule", { file("Statecharts/version_/grammar.agl-grm").readText() }, rule, tg) { linesFor(scFile, gr) }
        } + listOf(
            Corpus("java8-aglOptm", { file("Java/version_8/languages/aglOptm/grammar.agl-grm").readText() }, "CompilationUnit", null, ::javaFiles),
            Corpus("java8-aglModular", { file("Java/version_8/languages/aglModular/grammar.agl-grm").readText() }, "CompilationUnit", null, ::javaFiles),
            Corpus("java8-aglSpec", { file("Java/version_8/languages/aglSpec/grammar.agl-grm").readText() }, "CompilationUnit", null, ::javaFiles),
            // the grammars-v4 ANTLR Java grammars written in AGL: the same grammar in AGL and in ANTLR (:measure-baselines:antlr)
            Corpus("java8-antlrOptm", { file("Java/version_8/languages/antlrOptm/grammar.agl-grm").readText() }, "compilationUnit", null, ::javaFiles),
            Corpus("java8-antlrSpec", { file("Java/version_8/languages/antlrSpec/grammar.agl-grm").readText() }, "compilationUnit", null, ::javaFiles),
        )
    }
    val corpora: List<Corpus> by lazy {
        val sel = System.getenv("MEASURE_CORPORA")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }
        if (sel == null) allCorpora.filter { !it.name.startsWith("java8") } else allCorpora.filter { c -> sel.any { c.name.startsWith(it) } }
    }

    // copy grammar [g] once per embedding site ("g::"), as g1, g2, ...; site k embeds gk. Text level: the grammar block is
    // found by brace matching from "grammar g " to its closing brace.
    fun perSiteCopies(text: String, g: String): String {
        val start = Regex("(?m)^grammar\\s+$g\\b").find(text)?.range?.first ?: error("grammar $g not found")
        var i = text.indexOf('{', start); var depth = 0
        while (true) { when (text[i]) { '{' -> depth++; '}' -> { depth--; if (depth == 0) break } }; i++ }
        val block = text.substring(start, i + 1)
        var k = 0
        val rest = (text.substring(0, start) + text.substring(i + 1)).replace(Regex("\\b$g::")) { k++; "$g$k::" }
        val copies = (1..k).joinToString("\n") { n -> block.replaceFirst(Regex("^grammar\\s+$g\\b"), "grammar $g$n") }
        // the copies go where the original was (before the grammars that embed them)
        return rest.substring(0, start) + copies + rest.substring(start)
    }

    // ---------------- processors ----------------
    fun proc(c: Corpus): LanguageProcessor<Any, Any> = Agl.processorFromString<Any, Any>(
        c.grammar(),
        configuration = Agl.configuration(Agl.configurationBase<Any, Any>()) { c.target?.let { targetGrammarName(it) } },
        aglOptions = Agl.options {
            semanticAnalysis {
                sentenceContext(contextFromGrammarRegistry(Agl.registry))
                option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false)
            }
        }
    ).let { r -> r.processor ?: error("no processor for ${c.name}: ${r.issues}") }

    fun rrsOf(p: LanguageProcessor<*, *>): RuntimeRuleSet =
        LeftCornerParser::class.java.getDeclaredField("runtimeRuleSet").also { it.isAccessible = true }.get(p.parser as LeftCornerParser) as RuntimeRuleSet
    @Suppress("UNCHECKED_CAST")
    fun stateSetsOf(rrs: RuntimeRuleSet): List<ParserStateSet> {
        fun mapField(name: String) = RuntimeRuleSet::class.java.getDeclaredField(name).also { it.isAccessible = true }.get(rrs) as Map<Any, ParserStateSet>
        val skip = RuntimeRuleSet::class.java.declaredFields.firstOrNull { it.name.startsWith("skipParserStateSet") }?.let { f ->
            f.isAccessible = true
            when (val v = f.get(rrs)) { is ParserStateSet -> v; is Lazy<*> -> if (v.isInitialized()) v.value as ParserStateSet? else null; else -> null }
        }
        return (mapField("states_cache").values.toList() + mapField("skipStateSet").values.toList() + listOfNotNull(skip)).distinct()
    }
    fun allRuleSets(root: RuntimeRuleSet): List<RuntimeRuleSet> {
        val seen = LinkedHashSet<RuntimeRuleSet>()
        fun walk(r: RuntimeRuleSet) { if (seen.add(r)) r.runtimeRules.mapNotNull { (it.rhs as? RuntimeRuleRhsEmbedded)?.embeddedRuntimeRuleSet }.forEach { walk(it) } }
        walk(root); return seen.toList()
    }
    fun coresOf(p: LanguageProcessor<*, *>): List<AutomatonCore> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<AutomatonCore, Boolean>())
        .let { seen -> allRuleSets(rrsOf(p)).flatMap { stateSetsOf(it) }.map { it.core }.filter { seen.add(it) } }
    fun lookaheadSetCount(c: AutomatonCore): Int = (AutomatonCore::class.java.getDeclaredField("lookaheadSets").also { it.isAccessible = true }.get(c) as Map<*, *>).size
    data class Size(val states: Int, val transitions: Int, val lookaheadSets: Int, val bytes: Long, val buildCacheBytes: Long)
    fun size(p: LanguageProcessor<*, *>, withBytes: Boolean): Size {
        val cs = coresOf(p)
        val roots = allRuleSets(rrsOf(p)).toTypedArray<Any>()
        var bytes = -1L; var cache = -1L
        if (withBytes) {
            bytes = GraphLayout.parseInstance(*roots).totalSize()
            val f = AutomatonCore::class.java.getDeclaredField("buildCache\$delegate").also { it.isAccessible = true }
            val saved = cs.map { f.get(it) }
            try { cs.forEach { f.set(it, null) }; cache = bytes - GraphLayout.parseInstance(*roots).totalSize() } finally { cs.forEachIndexed { i, c -> f.set(c, saved[i]) } }
        }
        return Size(cs.sumOf { it.allBuiltStates.size }, cs.sumOf { it.allBuiltTransitions.size }, cs.sumOf { lookaheadSetCount(it) }, bytes, cache)
    }
    fun buildAll(p: LanguageProcessor<*, *>, goal: String?) {
        p.buildFor(Agl.parseOptions { goal?.let { goalRuleName(it) } })
        val root = rrsOf(p)
        for (r in allRuleSets(root)) {
            r.skipParserStateSet?.build()
            if (r !== root) allRuleSets(root).flatMap { it.runtimeRules }.mapNotNull { it.rhs as? RuntimeRuleRhsEmbedded }.filter { it.embeddedRuntimeRuleSet === r }
                .map { it.embeddedStartRule.tag }.distinct().forEach { tag -> r.buildFor(tag, net.akehurst.language.automaton.api.AutomatonKind.LOOKAHEAD_1) }
        }
    }

    // ---------------- one parse ----------------
    val tmx = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
    val exec = Executors.newSingleThreadExecutor { r -> Thread(null, r, "measure-parse", 1L shl 30).also { it.isDaemon = true } }  // 1 GB stack: deep Java trees
    enum class Outcome { OK, REJECTED, TIMEOUT, EXCEPTION }
    data class P(val us: Long, val outcome: Outcome, val alloc: Long, val treeHash: Int, val result: Any?, val errors: String? = null)
    fun parse(p: LanguageProcessor<Any, Any>, goal: String?, s: String, keepResult: Boolean = false, treeHash: Boolean = false): P {
        val f = exec.submit<P> {
            val opts = Agl.parseOptions { goal?.let { goalRuleName(it) } }   // reportErrors = true (default): rejection includes the error report (expected terminals)
            val a0 = tmx.currentThreadAllocatedBytes
            val t0 = System.nanoTime()
            val r = try { p.parse(s, opts) } catch (e: Throwable) { return@submit P((System.nanoTime() - t0) / 1000, Outcome.EXCEPTION, -1, 0, e.toString()) }
            val t = (System.nanoTime() - t0) / 1000
            val alloc = tmx.currentThreadAllocatedBytes - a0
            val ok = r.sppt != null && r.issues.errors.isEmpty()
            P(t, if (ok) Outcome.OK else Outcome.REJECTED, alloc, if (treeHash && ok) r.sppt!!.toStringAll.hashCode() else 0, if (keepResult) r else null,
                if (ok) null else r.issues.errors.joinToString("\n"))
        }
        return try { f.get(timeoutS, TimeUnit.SECONDS) } catch (e: java.util.concurrent.TimeoutException) {
            f.cancel(true); P(timeoutS * 1_000_000, Outcome.TIMEOUT, -1, 0, null)
        }
    }

    // ---------------- statistics ----------------
    fun q(sorted: List<Long>, f: Double): Double { if (sorted.isEmpty()) return Double.NaN; val x = f * (sorted.size - 1); val i = x.toInt(); return if (i + 1 < sorted.size) sorted[i] + (x - i) * (sorted[i + 1] - sorted[i]) else sorted[i].toDouble() }
    fun mqq(xs: List<Long>): String { val s = xs.sorted(); return "%.0f,%.0f,%.0f".format(q(s, .5), q(s, .25), q(s, .75)) }
    fun gc() { repeat(2) { System.gc(); Thread.sleep(30) } }
    fun env() = "jvm=${System.getProperty("java.vm.name")} ${System.getProperty("java.version")} vendor=${System.getProperty("java.vm.vendor")} os=${System.getProperty("os.name")} ${System.getProperty("os.arch")} " +
        "cpus=${Runtime.getRuntime().availableProcessors()} maxHeap=${Runtime.getRuntime().maxMemory() / 1048576}MB args=${ManagementFactory.getRuntimeMXBean().inputArguments.filter { !it.startsWith("-Djavax") && !it.contains("proxy", true) }} " +
        "R=$R W=$W R_FIRST=$RF timeoutS=$timeoutS every=$every max=$maxS cuts=$cuts"
    fun csv(name: String, header: String, body: (PrintWriter) -> Unit) = PrintWriter(File(out, name)).use { w -> w.println(header); body(w) }
    fun q(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

    // ---------------- instrumentation (patch) via reflection, so that the harness compiles without it ----------------
    val hooks: Any? by lazy { try { Class.forName("net.akehurst.language.parser.leftcorner.MeasureHooks").getField("INSTANCE").get(null) } catch (e: Throwable) { null } }
    fun hook(name: String, vararg args: Any?): Any? = hooks!!.javaClass.methods.first { it.name == name && it.parameterCount == args.size }.invoke(hooks, *args)
    fun setHook(prop: String, v: Boolean) = hook("set" + prop.replaceFirstChar { it.uppercase() }, v)
    @Suppress("UNCHECKED_CAST") fun hookStats(): Map<String, Number> = hook("stats") as Map<String, Number>

    @Test
    fun measure() {
        File(out, "environment.txt").writeText(env() + (if (System.getenv("MEASURE_NOSHARE") != null) " noFamilySharing" else "") + "\n")
        if (System.getenv("MEASURE_NOSHARE") != null) { if (hooks == null) error("MEASURE_NOSHARE needs the instrumentation patch"); setHook("noFamilySharing", true) }
        for (c in corpora) {
            val ss = try { c.sentences().filterIndexed { i, _ -> i % every == 0 }.take(maxS) } catch (e: Throwable) { File(out, "${c.name}-ERROR.txt").writeText("sentences: $e"); continue }
            println("MEASURE ${java.time.LocalTime.now()} corpus ${c.name}: ${ss.size} sentences, ${ss.sumOf { it.second.length }} chars")
            try {
                if ("FULLSIZE" in modes) fullSize(c)
                if ("TIME" in modes) time(c, ss)
                if ("FIRST" in modes) first(c, ss)
                if ("TREES" in modes) trees(c, ss)
                if ("COUNT" in modes || "ABLATION" in modes) {
                    if (hooks == null) File(out, "${c.name}-NOPATCH.txt").writeText("COUNT/ABLATION need instrument/agl-instrument.patch\n") else ablation(c, ss, "ABLATION" in modes)
                }
                if ("TYPING" in modes) typing(c, ss)
                if ("BNF" in modes) bnf(c)
                if ("EXPORT" in modes) export(c, ss)
            } catch (e: Throwable) { File(out, "${c.name}-ERROR.txt").writeText(e.stackTraceToString()) }
        }
        exec.shutdownNow()
    }

    // FULLSIZE: the full automaton (goal, skip, embedded) built up front: time, size, bytes
    fun fullSize(c: Corpus) {
        val p = proc(c); gc()
        val t0 = System.nanoTime(); buildAll(p, c.goal); val ms = (System.nanoTime() - t0) / 1_000_000
        val s = size(p, true)
        csv("${c.name}-full.csv", "corpus,buildMs,states,transitions,lookaheadSets,bytes,buildCacheBytes") { it.println("${c.name},$ms,${s.states},${s.transitions},${s.lookaheadSets},${s.bytes},${s.buildCacheBytes}") }
    }

    // TIME: one processor (automaton built on demand by the first pass), W warm-up passes, then R measured passes.
    // Per sentence: median and IQR of the R times (us), allocated bytes of the last parse, and (every sentence) the JOL size of the parse result.
    fun time(c: Corpus, ss: List<Pair<String, String>>) {
        val p = proc(c)
        val pass0 = ss.map { parse(p, c.goal, it.second) }                           // builds the automaton
        repeat(W) { ss.forEach { (_, s) -> parse(p, c.goal, s) } }
        gc()
        val times = Array(ss.size) { LongArray(R) }
        val alloc = LongArray(ss.size)
        for (r in 0 until R) ss.forEachIndexed { i, (_, s) -> val x = parse(p, c.goal, s); times[i][r] = x.us; if (r == R - 1) alloc[i] = x.alloc }
        csv("${c.name}-time.csv", "corpus,index,name,chars,outcome,warmMedUs,warmQ1Us,warmQ3Us,allocBytes,resultBytes") { w ->
            ss.forEachIndexed { i, (n, s) ->
                val rb = if (pass0[i].outcome == Outcome.OK) (parse(p, c.goal, s, keepResult = true).result?.let { (it as net.akehurst.language.parser.api.ParseResult).sppt }?.let { GraphLayout.parseInstance(it).totalSize() } ?: -1) else -1
                w.println("${c.name},$i,${q(n)},${s.length},${pass0[i].outcome},${mqq(times[i].toList())},${alloc[i]},$rb")
            }
        }
        val sz = size(p, true)
        csv("${c.name}-time-automaton.csv", "corpus,states,transitions,lookaheadSets,bytes,buildCacheBytes") { it.println("${c.name},${sz.states},${sz.transitions},${sz.lookaheadSets},${sz.bytes},${sz.buildCacheBytes}") }
    }

    // FIRST: per sentence, R_FIRST times a new processor: parse 1 (automaton built on demand) and parse 2; bytes after parse 1 (first repetition only)
    fun first(c: Corpus, ss: List<Pair<String, String>>) {
        csv("${c.name}-first.csv", "corpus,index,name,chars,outcome,firstMedUs,firstQ1Us,firstQ3Us,secondMedUs,secondQ1Us,secondQ3Us,firstAllocBytes,states,transitions,automatonBytes,buildCacheBytes") { w ->
            ss.forEachIndexed { i, (n, s) ->
                val f = mutableListOf<Long>(); val sec = mutableListOf<Long>(); var oc = Outcome.OK; var a = -1L; var sz: Size? = null
                repeat(RF) { r ->
                    val p = proc(c); if (r == 0) gc()
                    val x = parse(p, c.goal, s); f += x.us; oc = x.outcome; if (r == 0) a = x.alloc
                    sec += parse(p, c.goal, s).us
                    if (r == 0) sz = size(p, true)
                }
                w.println("${c.name},$i,${q(n)},${s.length},$oc,${mqq(f)},${mqq(sec)},$a,${sz!!.states},${sz!!.transitions},${sz!!.bytes},${sz!!.buildCacheBytes}")
                w.flush()
            }
        }
    }

    // TREES: selected tree (toStringAll hash) with a fresh processor per sentence, one shared processor, and a fully built automaton
    fun trees(c: Corpus, ss: List<Pair<String, String>>) {
        val shared = proc(c)
        val full = proc(c).also { buildAll(it, c.goal) }
        var diff = 0; var compared = 0
        csv("${c.name}-trees.csv", "corpus,index,name,chars,freshOutcome,sharedOutcome,fullOutcome,freshHash,sharedHash,fullHash,same") { w ->
            ss.forEachIndexed { i, (n, s) ->
                val dump = System.getenv("MEASURE_TREE_DUMP")   // folder: write the three trees of a sentence whose trees differ
                val a = parse(proc(c), c.goal, s, keepResult = dump != null, treeHash = true); val b = parse(shared, c.goal, s, keepResult = dump != null, treeHash = true); val d = parse(full, c.goal, s, keepResult = dump != null, treeHash = true)
                val same = a.outcome == b.outcome && b.outcome == d.outcome && a.treeHash == b.treeHash && b.treeHash == d.treeHash
                if (!same && dump != null) listOf("fresh" to a, "shared" to b, "full" to d).forEach { (k, r) ->
                    File(dump).mkdirs()
                    File(dump, "${c.name}-$i-$k.txt").writeText((r.result as? net.akehurst.language.parser.api.ParseResult)?.sppt?.toStringAll ?: "${r.outcome}")
                }
                if (a.outcome == Outcome.OK || b.outcome == Outcome.OK || d.outcome == Outcome.OK) { compared++; if (!same) diff++ }
                w.println("${c.name},$i,${q(n)},${s.length},${a.outcome},${b.outcome},${d.outcome},${a.treeHash},${b.treeHash},${d.treeHash},$same")
            }
        }
        File(out, "${c.name}-trees-summary.txt").writeText("compared $compared differ $diff\n")
    }

    // COUNT and ABLATION. Configurations:
    //   lazy   : new processor per sentence, automaton built on demand by that sentence (canonical lookahead of the contexts met)
    //   merged : one processor with the whole automaton built first (lookahead merged over all contexts)
    //   none   : as lazy, but the parser ignores lookahead (MeasureHooks.noLookahead)
    // Per sentence and configuration: a counting parse (GSS nodes, distinct lambda, nodes per position, peak live nodes),
    // then (ABLATION) R warm timed parses on the same automaton with the counter off, and the allocated bytes of the last one.
    fun ablation(c: Corpus, ss: List<Pair<String, String>>, timed: Boolean) {
        val merged = proc(c).also { buildAll(it, c.goal) }
        val cfgs = if (timed) listOf("lazy", "merged", "none") else listOf("lazy")
        val keys = listOf("gssNodes", "gssSkipNodes", "gssNodesCreated", "gssPeakLive", "prevClasses", "distinctLambda", "positions", "nodesPerPosMax", "nodesPerPosMedian", "nodesPerStartMax", "nodesPerStartMedian")
        for (cfg in cfgs) {
            hook("resetAll")
            csv("${c.name}-count-$cfg.csv", "corpus,config,index,name,chars,outcome,treeHash," + keys.joinToString(",") + (if (timed) ",warmMedUs,warmQ1Us,warmQ3Us,allocBytes" else "")) { w ->
                ss.forEachIndexed { i, (n, s) ->
                    setHook("noLookahead", false)                  // the processor's own definition (grammar text) is parsed normally
                    val p = if (cfg == "merged") merged else proc(c)
                    setHook("noLookahead", cfg == "none")
                    if (cfg != "merged") parse(p, c.goal, s)        // build the lazy automaton for this sentence before counting
                    setHook("countNodes", true); hook("reset")
                    val dump = System.getenv("MEASURE_TREE_DUMP")
                    val x = parse(p, c.goal, s, keepResult = dump != null, treeHash = true)   // tree hash: the configurations must select the same tree
                    val st = hookStats()
                    if (dump != null) { File(dump).mkdirs(); File(dump, "${c.name}-$i-$cfg.txt").writeText((x.result as? net.akehurst.language.parser.api.ParseResult)?.sppt?.toStringAll ?: "${x.outcome}\n${x.errors}") }
                    setHook("countNodes", false)
                    var timing = ""
                    if (timed) {
                        repeat(W) { parse(p, c.goal, s) }
                        val ts = (0 until R).map { parse(p, c.goal, s) }
                        timing = "," + mqq(ts.map { it.us }) + "," + ts.last().alloc
                    }
                    w.println("${c.name},$cfg,$i,${q(n)},${s.length},${x.outcome},${x.treeHash}," + keys.joinToString(",") { st[it].toString() } + timing)
                    w.flush()
                }
            }
            File(out, "${c.name}-count-$cfg-lambdaAllParses.txt").writeText("${hookStats()["distinctLambdaAllParses"]}\n")
        }
        setHook("noLookahead", false)
    }

    // TYPING: each sentence cut at MEASURE_CUTS points (evenly by length, moved back to the end of the preceding token boundary
    // [whitespace]); every prefix parsed with a warm processor (automaton built by the whole corpus first); R timed parses each.
    fun typing(c: Corpus, ss: List<Pair<String, String>>) {
        val p = proc(c)
        ss.forEach { (_, s) -> parse(p, c.goal, s) }
        csv("${c.name}-typing.csv", "corpus,index,name,chars,cut,prefixChars,outcome,medUs,q1Us,q3Us,allocBytes") { w ->
            ss.forEachIndexed { i, (n, s) ->
                val pts = (1 until cuts).map { k -> (s.length.toLong() * k / cuts).toInt() }.map { pos ->
                    var j = pos; while (j > 0 && !s[j - 1].isWhitespace() && s[j].isLetterOrDigit() && s[j - 1].isLetterOrDigit()) j--; j  // cut between tokens where possible
                }.filter { it in 1 until s.length }.distinct()
                pts.forEachIndexed { k, pos ->
                    val pre = s.substring(0, pos)
                    repeat(1) { parse(p, c.goal, pre) }
                    val ts = (0 until R).map { parse(p, c.goal, pre) }
                    w.println("${c.name},$i,${q(n)},${s.length},$k,$pos,${ts.last().outcome},${mqq(ts.map { it.us })},${ts.last().alloc}")
                }
                w.flush()
            }
        }
    }

    // BNF: the corpus grammar as Bison input, from the runtime rules (extends, overrides and embedding already resolved).
    // Terminals (literals, patterns, leaf rules) become tokens; skip rules are left out (a Bison lexer drops them); an embedded
    // grammar's rules are included once, referenced from every embedding site; lists are expanded to left-recursive rules;
    // preference rules (AGL's disambiguation) are NOT translated, so Bison reports the conflicts they resolve.
    fun bnf(c: Corpus) {
        val p = proc(c)
        val root = rrsOf(p)
        val goalName = c.goal ?: p.targetGrammar!!.defaultGoalRule.name.value
        val start = root.findRuntimeRule(goalName)
        val names = HashMap<net.akehurst.language.agl.runtime.structure.RuntimeRule, String>()
        val tokens = LinkedHashMap<String, String>()   // token name -> comment
        val rules = LinkedHashMap<String, MutableList<String>>()
        val todo = ArrayDeque<net.akehurst.language.agl.runtime.structure.RuntimeRule>()
        var extra = 0
        fun id(r: net.akehurst.language.agl.runtime.structure.RuntimeRule): String? {
            val rhs = r.rhs
            if (rhs is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmpty || rhs is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmptyList) return null
            if (rhs is RuntimeRuleRhsEmbedded) return id(rhs.embeddedStartRule)
            return names.getOrPut(r) {
                val n = (if (r.isTerminal) "T" else "n") + "${r.ruleSetNumber}_${r.number}"
                if (r.isTerminal) tokens[n] = r.tag.replace("*/", "* /") else todo.add(r)
                n
            }
        }
        fun seq(items: List<net.akehurst.language.agl.runtime.structure.RuntimeRule>) = items.mapNotNull { id(it) }.joinToString(" ").ifEmpty { "%empty" }
        fun opt(rhs: net.akehurst.language.agl.runtime.structure.RuntimeRuleRhs): String = when (rhs) {
            is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsConcatenation -> seq(rhs.concatItems)
            is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsTerminal -> seq(listOf(rhs.rule))
            else -> seq(rhs.rhsItems.firstOrNull()?.map { it as net.akehurst.language.agl.runtime.structure.RuntimeRule } ?: emptyList())
        }
        fun fresh(base: String) = "${base}_x${extra++}"
        val startId = id(start) ?: error("start rule $goalName derives only empty")
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst(); val n = names[r]!!
            val alts = rules.getOrPut(n) { mutableListOf() }
            when (val rhs = r.rhs) {
                is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsConcatenation -> alts += seq(rhs.concatItems)
                is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsChoice -> rhs.options.forEach { alts += opt(it) }
                is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsOptional -> { alts += seq(listOf(rhs.optionalItem)); alts += "%empty" }
                is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSimple -> {
                    val it = id(rhs.repeatedRhsItem) ?: ""
                    if (rhs.max == -1) {
                        alts += if (rhs.min == 0) "%empty" else List(rhs.min) { _ -> it }.joinToString(" ")
                        alts += "$n $it"
                    } else (rhs.min..rhs.max).forEach { k -> alts += if (k == 0) "%empty" else List(k) { _ -> it }.joinToString(" ") }
                }
                is net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsListSeparated -> {
                    val it = id(rhs.repeatedRhsItem) ?: ""; val sp = id(rhs.separatorRhsItem) ?: ""
                    fun k(m: Int) = List(m) { _ -> it }.joinToString(" $sp ")
                    if (rhs.max == -1) {
                        if (rhs.min == 0) { val ne = fresh(n); alts += "%empty"; alts += ne; rules[ne] = mutableListOf(it, "$ne $sp $it") }
                        else { alts += k(rhs.min); alts += "$n $sp $it" }
                    } else (rhs.min..rhs.max).forEach { m -> alts += if (m == 0) "%empty" else k(m) }
                }
                else -> alts += "/* unhandled ${rhs::class.simpleName} */ %empty"
            }
        }
        val y = StringBuilder()
        y.append("/* ${c.name}: generated from the AGL runtime rules by test_Measure BNF mode. Start: $goalName */\n")
        tokens.forEach { (t, cm) -> y.append("%token $t /* ${cm.take(60).replace("\n", " ")} */\n") }
        y.append("%start $startId\n%%\n")
        rules.forEach { (n, alts) -> y.append("$n\n  : ${alts.distinct().joinToString("\n  | ")}\n  ;\n") }
        y.append("%%\n")
        File(out, "${c.name}.y").writeText(y.toString())
        File(out, "${c.name}-bnf.txt").writeText("tokens=${tokens.size} nonterminals=${rules.size} productions=${rules.values.sumOf { it.distinct().size }}\n")
    }

    // EXPORT: the corpus as plain files for the JS runner: <MEASURE_OUT>/js-corpus/<corpus>/{grammar.agl-grm, meta.txt, 0.txt, 1.txt, ...}
    // meta.txt: line 1 target grammar (or empty), line 2 goal rule (or empty), line 3 sentence count; manifest.txt lists the corpora.
    fun export(c: Corpus, ss: List<Pair<String, String>>) {
        val d = File(out, "js-corpus/${c.name}").also { it.mkdirs() }
        File(d, "grammar.agl-grm").writeText(c.grammar())
        File(d, "meta.txt").writeText("${c.target ?: ""}\n${c.goal ?: ""}\n${ss.size}\n")
        ss.forEachIndexed { i, (_, t) -> File(d, "$i.txt").writeText(t) }
        File(out, "js-corpus/manifest.txt").appendText(c.name + "\n")
    }
}
