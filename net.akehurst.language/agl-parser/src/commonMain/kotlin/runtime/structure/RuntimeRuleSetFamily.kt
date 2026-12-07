/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.runtime.structure

/**
 * The membership of a rule set in a family of rule sets that share one automaton.
 *
 * Rules of different rule sets (e.g. a grammar and the grammars that extend it) that are equal,
 * with the same name, kind, body, preference rules and, recursively, equal rules in their body,
 * reach the same rules (formal proof, Def 'Reach'), so their rule positions have the same transitions
 * (Lemma 'Locality of the automaton'). Each class of equal rules is one rule of the [canonical] rule set,
 * and the automaton of every member is built over the canonical rules.
 *
 * A parse of a member runs over the canonical rules; the trees it gives out hold the member's own rules ([toOwn]).
 * Skip rules are not shared: they stay the member's own rules.
 */
class RuntimeRuleSetFamilyMember(
    val canonical: RuntimeRuleSet,
    /** own rule number -> canonical rule (null for skip rules) */
    private val _toCanonical: Array<RuntimeRule?>,
    /** canonical rule number -> own rule (null where the class has no rule of this member) */
    private val _toOwn: Array<RuntimeRule?>,
    private val member: RuntimeRuleSet
) {

    /** the canonical rule for a rule of the member; skip rules and rules shared by all rule sets are their own canonical rule */
    fun toCanonical(rule: RuntimeRule): RuntimeRule = when {
        rule.ruleSetNumber != member.number -> rule
        rule.number < 0 -> when {
            rule.isGoal -> canonical.goalRuleFor[toCanonical((rule.rhs as RuntimeRuleRhsGoal).userGoalRuleItem)] as RuntimeRule
            else -> rule
        }

        else -> _toCanonical[rule.number] ?: rule
    }

    /** the member's own rule for a canonical rule; other rules (skip rules, rules shared by all rule sets, other rule sets) are unchanged */
    fun toOwn(rule: RuntimeRule): RuntimeRule = when {
        rule.ruleSetNumber != canonical.number -> rule
        rule.number < 0 -> when {
            rule.isGoal -> member.goalRuleFor[toOwn((rule.rhs as RuntimeRuleRhsGoal).userGoalRuleItem)] as RuntimeRule
            else -> rule
        }

        else -> _toOwn[rule.number] ?: error("Internal Error: canonical rule '${rule.tag}' has no rule in '${member.qualifiedName}'")
    }

    /** as [toOwn], but a canonical rule that has no rule in this member (e.g. a terminal of another member) is unchanged */
    fun toOwnOrSelf(rule: RuntimeRule): RuntimeRule = when {
        rule.ruleSetNumber != canonical.number || rule.number < 0 -> toOwn(rule)
        else -> _toOwn[rule.number] ?: rule
    }
}

object RuntimeRuleSetFamily {

    /**
     * Find the equal non-skip rules of the given rule sets (partition refinement over the rule graph),
     * and make a canonical rule set for each group of rule sets that have equal rules.
     * Sets [RuntimeRuleSet.family] of those rule sets. Must be called before any automaton of them is built.
     */
    fun share(ruleSets: Collection<RuntimeRuleSet>) {
        val sets = ruleSets.distinct().filter { it.family == null }
        if (sets.size < 2) return
        val rules = sets.flatMap { rs -> rs.runtimeRules.filter { it.isSkip.not() && it.number >= 0 } }
        val index = HashMap<RuntimeRule, Int>().also { m -> rules.forEachIndexed { i, r -> m[r] = i } }
        val prefFor = HashMap<RuntimeRule, RuntimePreferenceRule>().also { m ->
            sets.forEach { rs -> rs.precedenceRules.forEach { m[(it as RuntimePreferenceRule).contextRule] = it } }
        }
        // class of a rule outside 'rules' (skip rules, rules shared by all rule sets): its identity
        fun itemKey(r: RuntimeRule, cls: IntArray): Any = index[r]?.let { cls[it] } ?: r

        // initial classes: the rule itself without its items
        var cls = IntArray(rules.size)
        run {
            val keys = HashMap<List<Any?>, Int>()
            rules.forEachIndexed { i, r -> cls[i] = keys.getOrPut(localKey(r)) { keys.size } }
        }
        var numClasses = cls.max() + 1
        while (true) {
            val keys = HashMap<List<Any?>, Int>()
            val next = IntArray(rules.size)
            rules.forEachIndexed { i, r ->
                val k = listOf(
                    cls[i],
                    r.rhs.rhsItems.map { opt -> opt.map { itemKey(it as RuntimeRule, cls) } },
                    prefFor[r]?.let { pr ->
                        pr.options.map { o ->
                            listOf(o.precedence, o.spine.map { itemKey(it, cls) }, o.option, o.operators.map { itemKey(it, cls) }.toSet(), o.associativity)
                        }
                    }
                )
                next[i] = keys.getOrPut(k) { keys.size }
            }
            val n = keys.size
            cls = next
            if (n == numClasses) break
            numClasses = n
        }

        // rule sets that have a class in common form a family (union-find over the rule sets)
        val parent = IntArray(sets.size) { it }
        fun find(i: Int): Int {
            var x = i
            while (parent[x] != x) x = parent[x]
            return x
        }

        val setIndex = sets.withIndex().associate { (i, rs) -> Pair(rs.number, i) }
        val firstSetOfClass = IntArray(numClasses) { -1 }
        // only equal non-terminals join rule sets: rule sets that only have terminals in common gain nothing
        rules.forEachIndexed { i, r ->
            if (r.isTerminal) return@forEachIndexed
            val s = setIndex[r.ruleSetNumber]!!
            val c = cls[i]
            when (val f = firstSetOfClass[c]) {
                -1 -> firstSetOfClass[c] = s
                else -> {
                    val a = find(f)
                    val b = find(s)
                    if (a != b) parent[b] = a
                }
            }
        }
        val families = sets.indices.groupBy { find(it) }.values.filter { it.size > 1 }
        for (fam in families) {
            val famSets = fam.map { sets[it] }
            val famSetNumbers = famSets.map { it.number }.toSet()
            val famRules = rules.indices.filter { rules[it].ruleSetNumber in famSetNumbers }
            createFamily(famSets, famRules.map { Pair(rules[it], cls[it]) }, index, cls, prefFor)
        }
    }

    private fun localKey(r: RuntimeRule): List<Any?> {
        val rhs = r.rhs
        val rhsKey: List<Any?> = when (rhs) {
            is RuntimeRuleRhsEmpty -> listOf("EMPTY")
            is RuntimeRuleRhsEmptyList -> listOf("EMPTY_LIST")
            is RuntimeRuleRhsCommonTerminal -> listOf("COMMON", r)
            is RuntimeRuleRhsPattern -> listOf("PATTERN", rhs.patternUnescaped.value)
            is RuntimeRuleRhsLiteral -> listOf("LITERAL", rhs.literalUnescaped.value)
            is RuntimeRuleRhsEmbedded -> listOf("EMBEDDED", rhs.embeddedRuntimeRuleSet, rhs.embeddedStartRule)
            is RuntimeRuleRhsGoal -> listOf("GOAL", r)
            is RuntimeRuleRhsConcatenation -> listOf("CONCAT")
            is RuntimeRuleRhsChoice -> listOf("CHOICE", rhs.choiceKind, rhs.options.map { it::class.simpleName })
            is RuntimeRuleRhsOptional -> listOf("OPTIONAL")
            is RuntimeRuleRhsListSimple -> listOf("LIST", rhs.min, rhs.max)
            is RuntimeRuleRhsListSeparated -> listOf("SLIST", rhs.min, rhs.max)
        }
        return listOf(r.name, r.tag, r.isPseudo, rhsKey)
    }

    private fun createFamily(
        famSets: List<RuntimeRuleSet>,
        famRules: List<Pair<RuntimeRule, Int>>,
        index: Map<RuntimeRule, Int>,
        cls: IntArray,
        prefFor: Map<RuntimeRule, RuntimePreferenceRule>
    ) {
        val canonicalNumber = RuntimeRuleSet.nextRuntimeRuleSetNumber++
        // canonical rule number for each class of the family, in order of first appearance
        val canonOfClass = LinkedHashMap<Int, RuntimeRule>()
        val repOfClass = HashMap<Int, RuntimeRule>()
        for ((r, c) in famRules) {
            if (canonOfClass.containsKey(c).not()) {
                canonOfClass[c] = RuntimeRule(canonicalNumber, canonOfClass.size, r.name, false, r.isPseudo)
                repOfClass[c] = r
            }
        }

        fun canon(r: RuntimeRule): RuntimeRule = index[r]?.let { canonOfClass[cls[it]] } ?: r
        for ((c, cr) in canonOfClass) {
            cr.setRhs(canonicalRhs(cr, repOfClass[c]!!.rhs, ::canon))
        }
        val canonicalRules = canonOfClass.values.toList()
        val canonicalPrefs = canonOfClass.mapNotNull { (c, cr) ->
            prefFor[repOfClass[c]!!]?.let { pr ->
                RuntimePreferenceRule(cr, pr.options.map { o ->
                    RuntimePreferenceRule.RuntimePreferenceOption(o.precedence, o.spine.map { canon(it) }, o.option, o.operators.map { canon(it) }.toSet(), o.associativity)
                })
            }
        }
        val name = famSets.joinToString(prefix = "<family:", postfix = ">", separator = ",") { it.qualifiedName }
        val canonical = RuntimeRuleSet(canonicalNumber, name, canonicalRules, canonicalPrefs, famSets.first().skipRequiredBetweenTokens)
        for (rs in famSets) {
            val toCanonical = arrayOfNulls<RuntimeRule>(rs.runtimeRules.size)
            val toOwn = arrayOfNulls<RuntimeRule>(canonicalRules.size)
            for (r in rs.runtimeRules) {
                if (r.isSkip || r.number < 0) continue
                val cr = canon(r)
                toCanonical[r.number] = cr
                check(null == toOwn[cr.number]) { "Internal Error: two rules of '${rs.qualifiedName}' are equal: '${r.tag}'" }
                toOwn[cr.number] = r
            }
            rs.family = RuntimeRuleSetFamilyMember(canonical, toCanonical, toOwn, rs)
        }
    }

    private fun canonicalRhs(cr: RuntimeRule, rhs: RuntimeRuleRhs, canon: (RuntimeRule) -> RuntimeRule): RuntimeRuleRhs = when (rhs) {
        is RuntimeRuleRhsEmpty -> RuntimeRuleRhsEmpty(cr)
        is RuntimeRuleRhsEmptyList -> RuntimeRuleRhsEmptyList(cr)
        is RuntimeRuleRhsCommonTerminal -> RuntimeRuleRhsCommonTerminal(cr)
        is RuntimeRuleRhsPattern -> RuntimeRuleRhsPattern(cr, rhs.patternUnescaped)
        is RuntimeRuleRhsLiteral -> RuntimeRuleRhsLiteral(cr, rhs.literalUnescaped)
        is RuntimeRuleRhsEmbedded -> RuntimeRuleRhsEmbedded(cr, rhs.embeddedRuntimeRuleSet, rhs.embeddedStartRule)
        is RuntimeRuleRhsGoal -> error("Internal Error: goal rules are not in a rule set")
        is RuntimeRuleRhsConcatenation -> RuntimeRuleRhsConcatenation(cr, rhs.concatItems.map(canon))
        is RuntimeRuleRhsChoice -> RuntimeRuleRhsChoice(cr, rhs.choiceKind, rhs.options.map { canonicalRhs(cr, it, canon) })
        is RuntimeRuleRhsOptional -> RuntimeRuleRhsOptional(cr, canon(rhs.optionalItem))
        is RuntimeRuleRhsListSimple -> RuntimeRuleRhsListSimple(cr, rhs.min, rhs.max, canon(rhs.repeatedRhsItem))
        is RuntimeRuleRhsListSeparated -> RuntimeRuleRhsListSeparated(cr, rhs.min, rhs.max, canon(rhs.repeatedRhsItem), canon(rhs.separatorRhsItem))
    }
}
