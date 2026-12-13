package net.akehurst.language.comparisons.measure

// AGL on the JS target (Node and headless Chromium). The corpus comes from the JVM test's EXPORT mode; its folder is
// MEASURE_JS_CORPUS when Gradle runs (measureJsConfig in build.gradle.kts). Node reads it with fs, the browser with
// synchronous requests to Karma's /absolute/ file server (karma.config.d/measure.js). Results go to the console as
// lines starting with "MEASUREJS," (run/run-js.sh collects them):
//   MEASUREJS,<platform>,<corpus>,<index>,<chars>,<outcome>,<firstMs>,<secondMs>,<warmMedMs>,<warmQ1Ms>,<warmQ3Ms>
// first = new processor (automaton built on demand), second = same processor again; warm = after W warm-up passes over
// the corpus with one shared processor, R measured passes (median, IQR).

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser
import kotlin.test.Test

class test_MeasureJs {
    val corpusDir = MEASURE_JS_CORPUS
    val R = MEASURE_JS_R
    val W = MEASURE_JS_W
    val isNode: Boolean = js("typeof window === 'undefined'") as Boolean
    val platform = if (isNode) "node" else "browser"

    fun read(path: String): String = if (isNode) {
        val fs = js("process.getBuiltinModule('fs')"); fs.readFileSync(path, "utf8") as String
    } else {
        val x = js("new XMLHttpRequest()"); x.open("GET", "/absolute$path", false); x.send(null)
        if ((x.status as Int) != 200) error("cannot read $path: ${x.status}"); x.responseText as String
    }
    fun now(): Double = js("performance.now()") as Double

    fun proc(grammar: String, target: String?): LanguageProcessor<Any, Any> = try { proc0(grammar, target) } catch (e: Throwable) {
        println("MEASUREJS-ERROR " + (e.cause ?: e).stackTraceToString()); throw e
    }
    fun proc0(grammar: String, target: String?): LanguageProcessor<Any, Any> = Agl.processorFromString<Any, Any>(
        grammar,
        configuration = Agl.configuration(Agl.configurationBase<Any, Any>()) { target?.let { targetGrammarName(it) } },
        aglOptions = Agl.options { semanticAnalysis { sentenceContext(contextFromGrammarRegistry(Agl.registry)); option(AglGrammarSemanticAnalyser.OPTIONS_KEY_AMBIGUITY_ANALYSIS, false) } }
    ).let { r -> r.processor ?: error("no processor: ${r.issues}") }

    fun parse(p: LanguageProcessor<Any, Any>, goal: String?, s: String): Pair<Double, String> {
        val opts = Agl.parseOptions { goal?.let { goalRuleName(it) } }
        val t0 = now()
        val r = try { p.parse(s, opts) } catch (e: Throwable) { return Pair(now() - t0, "EXCEPTION") }
        val t = now() - t0
        return Pair(t, if (r.sppt != null && r.issues.errors.isEmpty()) "OK" else "REJECTED")
    }
    fun mqq(xs: List<Double>): String { val s = xs.sorted(); fun q(f: Double): Double { val x = f * (s.size - 1); val i = x.toInt(); return if (i + 1 < s.size) s[i] + (x - i) * (s[i + 1] - s[i]) else s[i] }; return "${q(.5)},${q(.25)},${q(.75)}" }

    @Test
    fun measure() {
        // register AGL's own languages (Base, Expressions, ...) so that grammars extending them resolve, as in the JVM harness
        Agl.registry.agl.let { listOf(it.base, it.expressions, it.grammar, it.types, it.asmTransform, it.crossReference, it.style, it.format, it.completion) }
        println("MEASUREJS-ENV,$platform,${js("typeof navigator !== 'undefined' ? navigator.userAgent : ('node ' + process.version)")},R=$R,W=$W")
        for (name in read("$corpusDir/manifest.txt").lines().map { it.trim() }.filter { it.isNotEmpty() }.distinct()) {
            val d = "$corpusDir/$name"
            val meta = read("$d/meta.txt").lines()
            val target = meta[0].ifEmpty { null }; val goal = meta[1].ifEmpty { null }; val n = meta[2].toInt()
            val g = read("$d/grammar.agl-grm")
            val ss = (0 until n).map { read("$d/$it.txt") }
            val first = ss.map { s -> val p = proc(g, target); val a = parse(p, goal, s); Triple(a.first, parse(p, goal, s).first, a.second) }
            val shared = proc(g, target)
            repeat(W) { ss.forEach { parse(shared, goal, it) } }
            val warm = ss.map { mutableListOf<Double>() }
            repeat(R) { ss.forEachIndexed { i, s -> warm[i] += parse(shared, goal, s).first } }
            ss.forEachIndexed { i, s -> println("MEASUREJS,$platform,$name,$i,${s.length},${first[i].third},${first[i].first},${first[i].second},${mqq(warm[i])}") }
        }
        println("MEASUREJS-DONE,$platform")
    }
}
