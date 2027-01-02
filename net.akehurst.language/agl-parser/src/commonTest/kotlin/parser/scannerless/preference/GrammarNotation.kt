/**
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.parser.leftcorner.preference

import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.runtime.structure.runtimeRuleSet
import net.akehurst.language.parser.api.OptionNum
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.parser.api.RulePosition
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.sppt.api.SpptWalker
import net.akehurst.language.sppt.api.TreeData
import net.akehurst.language.sppt.api.PathFunction

/**
 * A short notation for the small grammars of these tests, the one used in the reports of the faults:
 * rules separated by " ; ", e.g. `S = E ; E = 'v' | add ; add = E '+' E ; L = [E/'+']{2,-1} ; M = E{1,2} ; O = E? ; PREF E { add on '+' left }`.
 * `||` makes an ambiguous choice, `<e>` an empty option, `"..."` a pattern; a preference line is `rule[#option] on op,op left|right|none`, `B<-A` a spine.
 */
internal object GrammarNotation {

    private sealed class R
    private class Ch(val options: List<List<String>>, val ambiguous: Boolean) : R()
    private class Li(val min: Int, val max: Int, val item: String) : R()
    private class SLi(val min: Int, val max: Int, val item: String, val sep: String) : R()
    private class Op(val item: String) : R()
    private class Line(val spine: String?, val rule: String, val option: Int, val ops: List<String>, val assoc: String)

    fun ruleSet(text: String): RuntimeRuleSet {
        val rules = LinkedHashMap<String, R>()
        val prefs = LinkedHashMap<String, List<Line>>()
        for (part in text.split(" ; ").map { it.trim() }) {
            if (part.startsWith("PREF ")) {
                val e = part.removePrefix("PREF ").substringBefore(" ").trim()
                prefs[e] = part.substringAfter("{").substringBeforeLast("}").split(" , ").map { l ->
                    val w = l.trim().split(" ")
                    val spine = if ("<-" in w[0]) w[0].substringBefore("<-") else null
                    val n = w[0].substringAfter("<-")
                    Line(spine, n.substringBefore("#"), if ("#" in n) n.substringAfter("#").toInt() else -1, w[2].split(","), w[3])
                }
                continue
            }
            val name = part.substringBefore(" = ").trim()
            val body = part.substringAfter(" = ").trim()
            val sl = Regex("^\\[(\\S+)/(\\S+)\\]\\{(\\d+),(-?\\d+)\\}$").find(body)
            val li = Regex("^(\\S+)\\{(\\d+),(-?\\d+)\\}$").find(body)
            val op = Regex("^([^\\s\"]+)\\?$").find(body)
            rules[name] = when {
                null != sl -> SLi(sl.groupValues[3].toInt(), sl.groupValues[4].toInt(), sl.groupValues[1], sl.groupValues[2])
                null != li -> Li(li.groupValues[2].toInt(), li.groupValues[3].toInt(), li.groupValues[1])
                null != op -> Op(op.groupValues[1])
                else -> {
                    val amb = " || " in body
                    Ch((if (amb) body.split(" || ") else body.split(" | ")).map { o -> o.trim().split(" ").filter { it != "<e>" } }, amb)
                }
            }
        }
        fun isTerm(s: String) = s.startsWith("'") || s.startsWith("\"")
        val terminals = (rules.values.flatMap {
            when (it) {
                is Ch -> it.options.flatten(); is Li -> listOf(it.item); is SLi -> listOf(it.item, it.sep); is Op -> listOf(it.item)
            }
        } + prefs.values.flatten().flatMap { it.ops }).filter { isTerm(it) }.distinct()
        return runtimeRuleSet {
            for (t in terminals) if (t.startsWith("'")) literal(t, t.substring(1, t.length - 1)) else pattern(t, t.substring(1, t.length - 1))
            for ((n, r) in rules) when (r) {
                is Ch -> if (r.options.size == 1) concatenation(n) { if (r.options[0].isEmpty()) empty() else r.options[0].forEach { ref(it) } }
                else choice(n, if (r.ambiguous) RuntimeRuleChoiceKind.AMBIGUOUS else RuntimeRuleChoiceKind.LONGEST_PRIORITY) {
                    r.options.forEach { o -> concatenation { if (o.isEmpty()) empty() else o.forEach { ref(it) } } }
                }
                is Li -> multi(n, r.min, r.max, r.item)
                is SLi -> sList(n, r.min, r.max, r.item, r.sep)
                is Op -> optional(n, r.item)
            }
            for ((e, lines) in prefs) preferenceFor(e) {
                for (l in lines) {
                    val spine = listOfNotNull(l.spine, l.rule)
                    val option = if (l.option >= 0) OptionNum(l.option) else when (rules[l.rule]) {
                        is Li -> RulePosition.OPTION_MULTI_ITEM
                        is SLi -> RulePosition.OPTION_SLIST_ITEM_OR_SEPERATOR
                        is Op -> RulePosition.OPTION_OPTIONAL_ITEM
                        else -> RulePosition.OPTION_NONE
                    }
                    when (l.assoc) {
                        "left" -> leftOption(spine, option, l.ops.toSet())
                        "right" -> rightOption(spine, option, l.ops.toSet())
                        "none" -> noneOption(spine, option, l.ops.toSet())
                        else -> error("associativity '${l.assoc}'")
                    }
                }
            }
        }
    }

    /** parse [sentence] with a new rule set built from [grammar]; pre-built automaton when [preBuilt]; null when the parse fails */
    fun parse(grammar: String, sentence: String, preBuilt: Boolean, goal: String = "S"): String? {
        val rrs = ruleSet(grammar)
        val parser = LeftCornerParser(ScannerOnDemand(RegexEnginePlatform, rrs.terminals), rrs)
        if (preBuilt) parser.buildFor(goal)
        val sppt = parser.parse(sentence, ParseOptionsDefault(goalRuleName = goal)).sppt ?: return null
        return compact(sppt)
    }

    /** the tree in one line, e.g. `S(E#1(R('+' E#0('v'))))`: `#n` is the option of a choice; empty leaves are left out */
    fun compact(sppt: SharedPackedParseTree): String {
        val sb = StringBuilder()
        sppt.traverseTreeDepthFirst(object : SpptWalker {
            override fun beginTree() {}
            override fun endTree() {}
            override fun skip(skipData: TreeData) {}
            override fun leaf(nodeInfo: SpptDataNodeInfo) {
                val n = nodeInfo.node
                if (n.rule.isEmptyTerminal.not() && n.rule.isEmptyListTerminal.not()) sb.append("${n.rule.tag} ")
            }
            override fun beginBranch(nodeInfo: SpptDataNodeInfo) {
                val n = nodeInfo.node
                sb.append("${n.rule.tag}${if (n.rule.isChoice) "#" + nodeInfo.alt.option.asIndex else ""}(")
            }
            override fun endBranch(nodeInfo: SpptDataNodeInfo) {
                if (sb.last() == ' ') sb.setLength(sb.length - 1)
                sb.append(") ")
            }
            override fun beginEmbedded(nodeInfo: SpptDataNodeInfo) {}
            override fun endEmbedded(nodeInfo: SpptDataNodeInfo) {}
            override fun treeError(msg: String, path: PathFunction) { sb.append("TREE-ERROR($msg) ") }
        }, false)
        return sb.toString().trim()
    }
}
