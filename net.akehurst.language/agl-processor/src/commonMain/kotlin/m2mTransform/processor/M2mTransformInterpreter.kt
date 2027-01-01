/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *          http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.m2mTransform.processor

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.agl.m2mTransform.processor.interpreter.ExecutionStep
import net.akehurst.language.agl.m2mTransform.processor.interpreter.M2mPatternExecutor2
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.CreateObjectExpression
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.InfixExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.asm.ExpressionExt.freeVariables
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.*
import net.akehurst.language.m2mTransform.processor.TemplateMatchResult.Companion.merge
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ExecutionTraceListener
import net.akehurst.language.objectgraph.api.TraceStep
import net.akehurst.language.objectgraph.api.TraceStepKind
import net.akehurst.language.objectgraph.api.traceStep
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers.extendsRule
import net.akehurst.language.objectgraph.api.withTypeCache
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault

data class M2MTransformResult(
    val issues: IssueHolder,
    val record: Map<M2mTransformRule, MappingRecord>,
    val targetDomainRef: DomainReference,
    /** #93: the objects given in the target domain (the existing target model), in their order */
    val existingTargets: List<TypedObject> = emptyList(),
    /** DP58e X6: targets of called bindings that no object of the target model contains; they are top-level objects of the model, after the others */
    val unownedTargets: List<TypedObject> = emptyList(),
    /** DP99a: objects built to replace a partner of another type whose replacement failed (the old object stands at its place): not in the model */
    val withdrawnTargets: List<TypedObject> = emptyList()
) {
    /**
     * the target model after the transform: the objects given in the target domain ([existingTargets]), then the targets of the top rules that are not among them
     * (leaving out those of bindings made by a call for an owned place: their objects are contained there);
     * a record that is also kept for an extended rule (rule extends as override) is counted once.
     * A target that could not be made (\$nothing, e.g. no constructor fitted) is left out (FR3, David 24 Dec 2026):
     * its match, with \$nothing as target, is kept in [record], and the cause is an issue
     */
    val targets: List<TypedObject>
        get() {
            // the same entry (same entryId) can be in the records of more than one rule: it is counted once, at its first place
            val alts = mutableListOf<Map<DomainReference, TypedObject>>()
            val seenIds = mutableSetOf<Int>()
            val noIdAlts = mutableListOf<Map<DomainReference, TypedObject>>() // records not made by a transform execution have no entry ids
            record.values.filter { it.rule.isTop }.forEach { rec ->
                rec.alternatives.forEachIndexed { i, alt ->
                    val id = rec.entryIds[i]
                    when {
                        // DP56a/DP62a: a binding of a top rule made by a call for an owned place has its object in that place, not at the top level
                        null != rec.places.getOrNull(i) && rec.tops.getOrNull(i) != true -> Unit

                        MappingRecord.NO_ID == id -> if (noIdAlts.none { it === alt }) {
                            noIdAlts.add(alt); alts.add(alt)
                        }

                        seenIds.add(id) -> alts.add(alt)
                        else -> Unit
                    }
                }
            }
            val built = alts.mapNotNull { it[targetDomainRef] }.filterNot { it.isNothing }
            // #93 (David 29 Dec 2026): the whole updated model: the given objects in their order (updated in place, unmatched ones kept), then the new top-level objects
            // two bindings that correspond to the same object (Part III: they give it the same identity) record it twice: it is listed once
            val res = existingTargets.toMutableList()
            val seen = existingTargets.groupBy { identityHashCodeOf(it.untyped) }.mapValues { it.value.toMutableList() }.toMutableMap()
            built.forEach { b ->
                // values (e.g. Strings) have no identity: each binding's value is listed
                if (b.untyped is String || b.untyped is Number || b.untyped is Boolean || b.untyped is Char) {
                    res.add(b); return@forEach
                }
                val sameHash = seen.getOrPut(identityHashCodeOf(b.untyped)) { mutableListOf() }
                if (sameHash.none { it.untyped === b.untyped }) {
                    sameHash.add(b); res.add(b)
                }
            }
            unownedTargets.forEach { b ->
                val sameHash = seen.getOrPut(identityHashCodeOf(b.untyped)) { mutableListOf() }
                if (sameHash.none { it.untyped === b.untyped }) {
                    sameHash.add(b); res.add(b)
                }
            }
            return if (withdrawnTargets.isEmpty()) res else res.filter { r -> withdrawnTargets.none { it.untyped === r.untyped } }
        }

    fun asString(indent: Indent = Indent()): String {
        val sb = StringBuilder()
        sb.appendLine("${indent}M2M Transform Result:")
        for ((k, v) in record) {
            val recIndent = indent.inc
            sb.appendLine("${recIndent}rule ${k.name}:")
            sb.appendLine(v.asString(recIndent.inc))
        }
        return sb.toString()
    }
}

data class TemplateMatchAlternatives(
    val alternatives: List<TemplateMatchResult>
) {
    val isMatch: Boolean get() = alternatives.isNotEmpty()

    fun merge(): TemplateMatchResult = this.alternatives.merge()

    fun withVariable(name: String, value: TypedObject): TemplateMatchAlternatives {
        return TemplateMatchAlternatives(
            this.alternatives.map { it.withVariable(name, value) }.filter { it.isMatch }
        )
    }
}

/**
 * check mode (TX1 b, David 2026-12-24): a property template 'p == e' whose expression uses a variable that has no value yet.
 * It is evaluated, and compared with [lhs] (the property's value), once every domain of the relation has been matched
 * (another domain's template may bind the variable), see [TemplateMatchResult.deferred].
 */
data class TemplateDeferredCheck(
    val accessorMutator: ObjectGraphAccessorMutator,
    val lhs: TypedObject,
    val expression: Expression
)

data class TemplateMatchResult(
    val isMatch: Boolean,
    val matchedVariables: Map<String, TypedObject>,
    /** check mode only: the property templates still to be compared, when the variables of their expressions have values */
    val deferred: List<TemplateDeferredCheck> = emptyList()
) {
    companion object {
        fun EMPTY() = TemplateMatchResult(true, emptyMap())
        fun Collection<TemplateMatchResult>.merge() = this.fold(TemplateMatchResult.EMPTY()) { acc, it -> acc.merge(it) }
    }

    fun getValueNamed(name: String): TypedObject? {
        return this.matchedVariables[name]
    }

    /**
     * as QVT Relations: every occurrence of a variable denotes the same value.
     * If the variable is already bound to a different value, the result is no match.
     */
    fun withVariable(name: String, value: TypedObject): TemplateMatchResult {
        val existing = matchedVariables[name]
        return when {
            null == existing -> TemplateMatchResult(this.isMatch, matchedVariables + Pair(name, value), deferred)
            existing == value -> this
            else -> TemplateMatchResult(false, matchedVariables, deferred)
        }
    }

    /**
     * as QVT Relations: a variable bound in both results must have equal values, else the merged result is no match.
     */
    fun merge(other: TemplateMatchResult): TemplateMatchResult {
        val sameValues = other.matchedVariables.all { (name, value) ->
            val existing = this.matchedVariables[name]
            null == existing || existing == value
        }
        return TemplateMatchResult(this.isMatch && other.isMatch && sameValues, this.matchedVariables + other.matchedVariables, this.deferred + other.deferred)
    }
}

data class MappingRecord(
    val rule: M2mTransformRule,
    /**
     * multiple source objects (or combinations of sources) could be matched by each top rule
     */
    val alternatives: List<Map<DomainReference, TypedObject>>,
    /**
     * for each alternative, the values of the rule's parameters it was applied with (MT13: a rule called with other
     * arguments for the same source has another result)
     */
    val arguments: List<Map<String, TypedObject>> = alternatives.map { emptyMap() },
    /**
     * for each alternative, an id of the entry: an entry that is also recorded for another rule (an extended rule, an abstract rule)
     * has the same id there, [NO_ID] if not known
     */
    val entryIds: List<Int> = alternatives.map { NO_ID },
    /**
     * DP56a (David 30 Dec 2026): for each alternative, the owned ('cmp') place the caller gave its target (the untyped owner object and the property),
     * null for an application with no owned place (applied as 'top', or called for a 'ref' property); part of the trace key
     */
    val places: List<Pair<Any, String>?> = alternatives.map { null },
    /**
     * DP58e Z7 (David 30 Dec 2026): for each alternative, whether it is the entry of a binding applied as 'top'. Its place (in [places]) is then the
     * owned place its own template gives (owner and property), or null if the template gives none
     */
    val tops: List<Boolean> = alternatives.map { false }
) {
    companion object {
        const val NO_ID = -1

        fun EMPTY(rule: M2mTransformRule) = MappingRecord(rule, emptyList())
        fun Collection<MappingRecord>.merge(rule: M2mTransformRule) = this.fold(MappingRecord.EMPTY(rule)) { acc, it -> acc.merge(it) }
    }

    fun merge(other: MappingRecord): MappingRecord {
        check(rule == other.rule) { "Can only merge MappingRecord if rules are the same." }
        return MappingRecord(rule, alternatives + other.alternatives, arguments + other.arguments, entryIds + other.entryIds, places + other.places, tops + other.tops)
    }

    /** true if alternative 'rec' has one of the given values for each domain in 'source' */
    fun bySourceMatches(rec: Map<DomainReference, TypedObject>, source: Map<DomainReference, List<TypedObject>>): Boolean =
        source.all { (k, v) ->
            val alt = rec[k]
            null != alt && v.any { alt.accessor.equalTo(alt, it) }
        }

    /** the indices of the alternatives that [bySource] returns */
    fun bySourceIndices(source: Map<DomainReference, List<TypedObject>>): List<Int> =
        alternatives.indices.filter { i ->
            val rec = alternatives[i]
            source.all { (k, v) ->
                val alt = rec[k]!!
                v.any { alt.accessor.equalTo(alt, it) }
            }
        }

    fun bySource(source: Map<DomainReference, List<TypedObject>>): List<Map<DomainReference, TypedObject>> {
        return alternatives.filter { rec ->
            source.all { (k, v) ->
                val alt = rec[k]!!
                v.any { alt.accessor.equalTo(alt, it) }
                //v.contains(rec[k]!!)
            }
        }

    }

    fun asString(indent: Indent = Indent()): String {
        val sb = StringBuilder()
        sb.appendLine("${indent}MappingRecord:")
        for (i in alternatives.indices) {
            val altIndent = indent.inc
            val entryIndent = altIndent.inc
            sb.appendLine("${altIndent}$i:")
            sb.append(alternatives[i].entries.joinToString("") { "${entryIndent}domain ${it.key.value} ${it.value}\n" })
        }
        return sb.toString()
    }

}

class M2mTransformExecutionContext(

) {
    //val evaluationContext: EvaluationContext


}

class M2mTransformExecution(
    val targetTransform: M2mTransformRuleSet,
    val targetDomainRef: DomainReference,
    val domainAccessorMutator: Map<DomainReference, ObjectGraphAccessorMutator>,
    val issues: IssueHolder,
    /** if given, told about each step of the transform (rule set, rules, 'when', 'where'); null means no tracing */
    val traceListener: ExecutionTraceListener? = null,
    /**
     * if not null, the execution only checks (QVT 'checkonly'): nothing is created or changed,
     * and these are the objects of every domain (the objects of [targetDomainRef] are the candidates a binding must match)
     */
    val checkDomainGraphs: Map<DomainReference, List<TypedObject>>? = null,
    /**
     * the deletion switch (#93 Q10, David 30 Dec 2026), the same value for check and enforce: off, target objects with no source are kept
     * (WARNING M2M-119) and check is one-directional; on, those matching a rule's target template are deleted and check is two-directional
     */
    val deleteUnmatched: Boolean = false
) {
    val checkOnly: Boolean get() = null != checkDomainGraphs

    /** the deletion switch on (J2): an element of a related collection ([collection] null: the top level) left in no pair, judged at the end */
    class ExtraCandidate(val collection: TypedObject?, val position: Int, val element: TypedObject)

    /** check mode, the deletion switch on: the extras found in related collections */
    val checkExtraCandidates = mutableListOf<ExtraCandidate>()

    /**
     * enforce's choice of P, steps (i), (ii) (recheck3 E1, recheck4 A1): the partners of the top bindings in a choice that check accepts on the target
     * before the run (for each rule, the source objects of a binding and its partner); a binding applied as 'top' takes its partner from here
     * when it is one of its matches
     */
    var preferredTopPartners: Map<M2mTransformRule, List<Pair<Map<DomainReference, TypedObject>, TypedObject>>> = emptyMap()

    /**
     * enforce's choice of P (i), (ii) (David 31 Dec 2026, 16:56 CET): the pairs of the calls and collection calls in the choice that check accepts on the
     * target before the run (the called rule, its source objects, the partner); a called binding with several matches takes one of these partners
     */
    var preferredCallPairs: List<Triple<M2mTransformRule, Map<DomainReference, TypedObject>, TypedObject>> = emptyList()

    /**
     * the partners [preferredCallPairs] gives a called binding of [rule] (or of a rule it extends, as check judges the called rule) for [sources];
     * empty if none
     */
    fun preferredCallPartners(rule: M2mTransformRule, sources: Map<DomainReference, TypedObject>): List<TypedObject> =
        preferredCallPairs.filter { (r, srcs, _) ->
            (r === rule || rule.extendsRule(r) { n -> targetTransform.findAllRuleOrNull(n) }) && srcs.size == sources.size && sources.all { (d, o) ->
                val am = domainAccessorMutator[d]
                srcs[d]?.let { s -> null != am && am.untyped(s) === am.untyped(o) } == true
            }
        }.map { it.third }

    /** the partner [preferredTopPartners] gives the binding of [rule] for [sources], null if none */
    fun preferredTopPartner(rule: M2mTransformRule, sources: Map<DomainReference, TypedObject>): TypedObject? =
        preferredTopPartners[rule]?.firstOrNull { (srcs, _) ->
            srcs.size == sources.size && sources.all { (d, o) ->
                val am = domainAccessorMutator[d]
                srcs[d]?.let { s -> null != am && am.untyped(s) === am.untyped(o) } == true
            }
        }?.second

    /**
     * recheck4 A1, recheck5 D (2'), (4'): check holds when some choice of partners for the whole transform holds. Check is run again with other
     * choices: [choicePreset] says, for each choice point in the order they are met, how many fitting candidates to pass over (0: the first);
     * [choiceTaken] and [choiceHasMore] tell what this run took at each point and whether a later candidate could still fit there;
     * [choiceExhausted] is set when a point has fewer fitting candidates than its preset asks (this choice does not exist).
     */
    var choicePreset: List<Int> = emptyList()
    val choiceTaken = mutableListOf<Int>()
    val choiceHasMore = mutableListOf<Boolean>()
    var choiceExhausted = false

    /** the first choice point whose preset could not be met, -1 if none */
    var choiceExhaustedAt = -1

    /** the number of fitting candidates to pass over at the next choice point */
    fun nextChoiceSkip(): Int = if (0 < probing) 0 else choicePreset.getOrElse(choiceTaken.size) { 0 }

    /** the next choice point took the fitting candidate after [skipped] others; [hasMore]: a later candidate could still fit; [found]: one was taken */
    fun choiceMade(skipped: Int, hasMore: Boolean, found: Boolean) {
        if (0 < probing) return
        if (found.not() && skipped > 0 && choiceExhausted.not()) {
            choiceExhausted = true
            choiceExhaustedAt = choiceTaken.size
        }
        choiceTaken.add(skipped)
        choiceHasMore.add(found && hasMore)
    }

    /** how type names of the transform are resolved, as by the semantic analyser (m2m 'import-types') */
    val typeNames: M2mTypeNames by lazy { M2mTypeNames(targetTransform) }

    /**
     * while true, template matching defers a property template whose expression uses a variable that has no value yet
     * (see [TemplateDeferredCheck]); set only while the domains of a rule are matched: in check mode (TX1 b) the domains of a checked relation,
     * in a transform the source domains of a rule (IV1), the deferred templates are compared once the variables are bound
     */
    var deferUnboundTemplateExpressions: Boolean = false

    // IV1: for each relation, null if it can be enforced towards [targetDomainRef], else the reason why not (reported once)
    private val _notEnforceable = mutableMapOf<M2MTransformRelation, String?>()

    /**
     * IV1 (David 24 Dec 2026): true if [rule] cannot be enforced towards [targetDomainRef] (see [M2mEnforceDirection]);
     * the first time, that is reported as an ERROR. The caller skips the relation.
     */
    fun cannotEnforce(rule: M2MTransformRelation): Boolean {
        if (_notEnforceable.containsKey(rule).not()) {
            val problems = M2mEnforceDirection.problems(rule, targetDomainRef)
            // DP61: a call cannot find a value for a domain that is a source in this direction
            val callProblems = M2mCheckDirection.unboundSourceArguments(rule, targetDomainRef)
            val reason = when {
                problems.isNotEmpty() -> M2mEnforceDirection.message(rule, targetDomainRef, problems)
                callProblems.isNotEmpty() -> M2mCheckDirection.unboundSourceArgumentsMessage(rule, targetDomainRef, callProblems)
                else -> null
            }
            _notEnforceable[rule] = reason
            reason?.let { issues.error(null, M2mTransformIssues.M2M_015_NOT_ENFORCEABLE, it) }
        }
        return null != _notEnforceable[rule]
    }

    // MT-Q35: for each relation (and the domain variables given by a 'where' call), null if its 'when' can be evaluated towards [targetDomainRef] in a check
    private val _notCheckable = mutableMapOf<Pair<M2MTransformRelation, Set<String>>, String?>()

    /**
     * MT-Q35 (David 26 Dec 2026): in check mode, true if the 'when' of [rule] uses a variable that has no value before [targetDomainRef]
     * is matched (see [M2mCheckDirection]); [alsoBound] are the variables a 'where' call gives values for.
     * The first time, that is reported as an ERROR. The caller skips the relation.
     */
    fun cannotCheck(rule: M2MTransformRelation, alsoBound: Set<String> = emptySet()): Boolean {
        val key = Pair(rule, alsoBound)
        if (_notCheckable.containsKey(key).not()) {
            val problems = M2mCheckDirection.problems(rule, targetDomainRef, alsoBound)
            // DP61: a call cannot find a value for a domain that is a source in this direction
            val callProblems = M2mCheckDirection.unboundSourceArguments(rule, targetDomainRef)
            val reason = when {
                problems.isNotEmpty() -> M2mCheckDirection.message(rule, targetDomainRef, problems)
                callProblems.isNotEmpty() -> M2mCheckDirection.unboundSourceArgumentsMessage(rule, targetDomainRef, callProblems)
                else -> null
            }
            // reported once per relation and direction, even if called with different arguments
            if (null != reason && _notCheckable.none { it.key.first == rule && null != it.value }) issues.error(null, M2mTransformIssues.M2M_108_NOT_CHECKABLE, reason)
            _notCheckable[key] = reason
        }
        return null != _notCheckable[key]
    }

    // each accessor-mutator once (two domains may have the same one)
    private val distinctAccessorMutators = domainAccessorMutator.values.fold(mutableListOf<ObjectGraphAccessorMutator>()) { acc, am -> if (acc.none { it === am }) acc.add(am); acc }

    /**
     * how many ERRORs have been raised so far in this execution: to its holder, and to the holders of its accessor-mutators
     * (a read of an object reports to the accessor of that object). FR2 (David 24 Dec 2026): used to see whether an evaluation raised an ERROR
     */
    fun errorsRaisedCount(): Int = issues.raisedCount(LanguageIssueKind.ERROR) + distinctAccessorMutators.sumOf { it.issues.raisedCount(LanguageIssueKind.ERROR) }

    /** in check mode: the bindings of each relation checked so far, held / not held / not applicable */
    class CheckOutcome {
        val held = mutableListOf<M2mCheckBinding>()
        val notHeld = mutableListOf<M2mCheckBinding>()
        val notApplicable = mutableListOf<M2mCheckBinding>()
    }

    val checkOutcome = mutableMapOf<M2mTransformRule, CheckOutcome>()

    val executionContext = M2mTransformExecutionContext()

    val records: Map<M2mTransformRule, MappingRecord> = mutableMapOf()

    /** A1: the 'related'/'mapped' calls being answered (rule and source values), see M2mTransformInterpreterCombined.relatedInModels */
    val relatedInProgress = mutableListOf<Pair<M2mTransformRule, Map<DomainReference, TypedObject>>>()

    // B1b-B6 and nested waits (1') (David 28 Dec 2026): a 'when' only asks the models; in enforce an answer may have to wait

    /** enforce: the source objects given to the transform, the models a 'related'/'mapped' call asks */
    var enforceDomainGraphs: Map<DomainReference, List<TypedObject>> = emptyMap()

    /** DP105a: the domain a lookup read in a source template searches, per source domain (its given objects) */
    internal val sourceLookupRoots = HashMap<DomainReference, M2mLiveRoots>()

    /** #93 enforce: the target model (the objects given in the target domain and those built), to find and update existing partners */
    internal var targetPartners: M2mTargetPartners? = null

    /** enforce (D4, D5, X4, Z3, DP57a): while above 0, templates are matched against the target as it was before the run */
    var beforeRunDepth = 0

    /** the value of property [name] of [obj] before the run, when matching as before the run and the run changed it; else null */
    fun valueBeforeRun(obj: TypedObject, name: String, asReference: Boolean): TypedObject? =
        if (beforeRunDepth > 0) targetPartners?.valueBefore(obj, name, asReference) else null

    /** runs [body] judging templates on the target as it was before the run */
    inline fun <T> asBeforeRun(body: () -> T): T {
        beforeRunDepth++
        try {
            return body()
        } finally {
            beforeRunDepth--
        }
    }

    /**
     * #93 (repaired step 1): while a 'where' call runs, the place its caller gives the call's target (the caller's object and the property set to it),
     * null if the caller does not place it; the called relation's root object is looked for there
     */
    internal val placeStack = mutableListOf<Pair<TypedObject, String>?>()

    /** DP58e X4: a call for a 'ref' property whose setting waits until no unit can make an owned entry for its rule and source values */
    internal class DeferredRefCall(
        val owner: TypedObject, val property: String, val rule: M2mTransformRule,
        val source: Map<DomainReference, List<TypedObject>>, val ruleArguments: Map<String, TypedObject>,
        val placeStack: List<Pair<TypedObject, String>?>
    )

    internal val deferredRefCalls = mutableListOf<DeferredRefCall>()

    /** DP58e X4: whether a rule is called somewhere for a target placed in an owned property (cache) */
    internal val ownedCallSite = mutableMapOf<M2mTransformRule, Boolean>()

    /** DP55a, DP66a: what a rule's target template reads, and what applying a rule can set (caches) */
    /** the rules whose 'when' is being evaluated, outermost first (the first is the asking unit's rule when no unit is applied yet) */
    internal val whenOwners = mutableListOf<M2mTransformRule>()

    /** DP65a: for a binding 'when' call, the partners that already gave a binding of the asking source match (left out to find a further one) */
    internal val excludedPartners = mutableMapOf<RuleCall, List<TypedObject>>()

    /** DP65a: for a binding 'when' call, the partner it must give (the earlier calls of the combination being searched) */
    internal val forcedPartners = mutableMapOf<RuleCall, TypedObject>()

    /** DP65a: the binding 'when' calls of a rule, with the variable each binds (cache) */
    internal val bindingCallSiteCache = mutableMapOf<M2mTransformRule, List<Pair<RuleWhen, String>>>()

    /**
     * DP65a (David 31 Dec 2026): an application of a called rule with binding 'when' calls: its rule, source values (with the target object it is about),
     * arguments, the place and the top binding of its unit; applied again in the further-binding rounds so that a later partner gives a further binding
     */
    internal class CalledApplication(
        val rule: M2mTransformRule, val source: Map<DomainReference, List<TypedObject>>, val ruleArguments: Map<String, TypedObject>,
        val place: Pair<TypedObject, String>?, val topUnit: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>
    )

    internal val calledApplications = mutableListOf<CalledApplication>()

    /** DP55a: what a rule's target template reads: type, property, and whether the property is one of the root object's (the partner's) */
    internal val readPairsCache = mutableMapOf<M2mTransformRule, List<Triple<TypeInstance, String, Boolean>>>()

    /** DP55a, DP66a: what applying a rule can set: the root object's properties (judged by value, per unit), and the rest (judged by type) */
    internal val setPairsCache = mutableMapOf<M2mTransformRule, Pair<List<Pair<TypeInstance, String>>, List<Pair<TypeInstance, String>>>>()

    /** DP55a, DP66a (David 31 Dec 2026): a read of a target value: type and property, and the object read if it is known */
    internal class TargetRead(val type: TypeInstance, val property: String, val obj: TypedObject?)

    /** DP55a, DP66a: a unit that is not finished, one binding of [rule] ([source] null: not known which) */
    internal class UnfinishedUnit(val rule: M2mTransformRule, val source: Map<DomainReference, TypedObject>?, val ruleArguments: Map<String, TypedObject>)

    /**
     * DP55a, DP66a: the root target values that follow from a binding of a relation alone: [values] by property name (those whose expression uses only
     * the binding's variables), [args] the constructor arguments (null if one of them does not follow), [pivots] the pivot properties (null if one does not follow)
     */
    internal class UnitRootValues(val type: TypeInstance, val values: Map<String, TypedObject>, val args: Map<String, TypedObject>?, val pivots: Map<String, TypedObject>?)

    /** DP55a, DP66a: for a binding of a rule (by its source values): whether its source templates match (null: not a relation, not judged), and its root values */
    internal class UnitInfo(val applies: Boolean, val roots: List<UnitRootValues>?)

    internal val unitInfoCache = mutableMapOf<M2mTransformRule, MutableMap<Map<DomainReference, M2mTraceKey>, UnitInfo>>()

    /** the binding whose 'when' is being evaluated, outermost first, while no unit is applied yet (the asking unit, DP55a/DP66a) */
    internal val askingUnits = mutableListOf<Pair<M2mTransformRule, Map<DomainReference, TypedObject>>>()

    /** enforce: the top bindings (by source values) of each top rule already tried in the first pass (applied, not applying, or waiting) */
    internal val topBindingsDone = mutableMapOf<M2mTransformRule, MutableSet<Map<DomainReference, M2mTraceKey>>>()

    /** speed only: per top rule, how many of its top bindings, from the first, are done ([topBindingsDone] only grows) */
    internal val topBindingsDonePrefix = mutableMapOf<M2mTransformRule, Int>()

    /** enforce: the possible top bindings of a top rule: one input object of a fitting type per source domain (cache) */
    internal val topRuleBindingsCache = mutableMapOf<M2mTransformRule, List<Map<DomainReference, TypedObject>>>()

    /** enforce: the top bindings whose 'when' gave an ERROR (D1 (4) and others): they are not applied, and not tried again in a later pass */
    internal val erroredTopBindings = mutableMapOf<M2mTransformRule, MutableSet<Map<DomainReference, M2mTraceKey>>>()

    /** enforce: the rule arguments the top rules are applied with */
    internal var topRuleArguments: Map<String, TypedObject> = emptyMap()

    internal fun sourceKey(source: Map<DomainReference, TypedObject>): Map<DomainReference, M2mTraceKey> = source.mapValues { M2mTraceKey(M2mTraceKey.traceValue(it.value)) }


    /** enforce: set by the evaluation of a 'when' that could not be answered yet (it gave false and must wait) */
    var whenWaited = false

    /** enforce: the top rules that still have bindings to apply (that could still build a partner) */
    val pendingTopRules = mutableListOf<M2mTransformRule>()

    /** enforce: a top binding (a unit) that waits for an answer */
    class PostponedUnit(val rule: M2mTransformRule, val source: Map<DomainReference, List<TypedObject>>, val ruleArguments: Map<String, TypedObject>)

    val postponedUnits = mutableListOf<PostponedUnit>()

    /** DP110a: a binding's value for a property that waits for a lookup: how to compute it again and how to set it */
    class LookupWish(
        val evaluate: () -> Pair<TypedObject, net.akehurst.language.agl.m2mTransform.processor.interpreter.LookupReads>,
        val apply: (TypedObject) -> Unit,
        val bindingText: String
    )

    /**
     * DP109a, DP110a (David 1 January 2027): a property of [obj] whose value reads a lookup of the target: set when its own wait ends;
     * [unit] is the top unit that set it (its deferred questions about an ancestor read it as it is); [wishes] the values bindings want for it, first its own
     */
    class PendingLookup(val obj: TypedObject, val property: String, val unit: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>?, val wishes: MutableList<LookupWish>) {
        /** what the values read when last computed: the lookup types, and whether a property that waits */
        var types: List<net.akehurst.language.types.api.TypeInstance> = emptyList()
        var readPending: Boolean = false
        /** [lookupSettled] when the values were last computed */
        var computedAt: Int = -1

        /** false once it is no longer in [pendingLookups] */
        var alive: Boolean = true

        /** its place in the order of [pendingLookups] */
        var seq: Int = 0
    }

    /** DP109a: steps of a binding skipped because a constructor value (not of a top unit's root object) waits for a lookup */
    class PendingSteps(
        val unit: Pair<M2mTransformRule, Map<DomainReference, TypedObject>>?,
        val place: Pair<TypedObject, String>?,
        var reads: net.akehurst.language.agl.m2mTransform.processor.interpreter.LookupReads,
        val rerun: () -> Pair<Boolean, net.akehurst.language.agl.m2mTransform.processor.interpreter.LookupReads>
    ) {
        /** [lookupSettled] when they were handed over */
        var computedAt: Int = -1
    }

    val pendingSteps = mutableListOf<PendingSteps>()

    /** DP109a: the last settling, when every unit is finished: values that wait are read as they are */
    var lookupsFinal = false

    /** DP109a: the 'where' call just reached waits (its arguments read a lookup that may still change): what they read */
    var stepWaitReads: net.akehurst.language.agl.m2mTransform.processor.interpreter.LookupReads? = null

    /** DP109a: the 'where' call about to run is a step of a pattern executor (only such a call can wait for a lookup) */
    var whereFromStep = false

    /** DP109a: skipped steps are being run again (the rest of their unit is done) */
    var lookupsRerun = false

    /** DP110a: how many properties that waited have been set so far */
    var lookupSettled = 0

    /** DP110a: the properties that wait for a lookup, in the order they began to wait */
    val pendingLookups = mutableListOf<PendingLookup>()

    /** speed only: the [pendingLookups] by their object (as [M2mTraceKey.same]), and every one added, in order */
    internal val pendingLookupsByObject = HashMap<M2mTraceKey, MutableList<PendingLookup>>()
    internal val pendingLookupLog = mutableListOf<PendingLookup>()

    /**
     * speed only (a match waits for a property that waits): per property name, how much of [pendingLookupLog] is indexed, and the pending lookups by the
     * hash of the value of that property of their object (a constructor value: it never changes)
     */
    internal val pendingLookupsByValue = HashMap<String, Pair<IntArray, HashMap<Int, MutableList<PendingLookup>>>>()

    /** speed only: the [pendingLookups] by the lookup types their values read, when last computed ([PendingLookup.types]) */
    internal val pendingLookupsByTypes = LinkedHashMap<List<net.akehurst.language.types.api.TypeInstance>, LinkedHashSet<PendingLookup>>()

    /** sets [PendingLookup.types] of [p], keeping [pendingLookupsByTypes] */
    fun setPendingTypes(p: PendingLookup, types: List<net.akehurst.language.types.api.TypeInstance>) {
        if (p.alive) ungroup(p)
        p.types = types
        if (p.alive) pendingLookupsByTypes.getOrPut(types) { LinkedHashSet() }.add(p)
    }

    private fun ungroup(p: PendingLookup) {
        pendingLookupsByTypes[p.types]?.let { g ->
            g.remove(p)
            if (g.isEmpty()) pendingLookupsByTypes.remove(p.types)
        }
    }

    fun addPendingLookup(p: PendingLookup) {
        p.seq = pendingLookupLog.size
        pendingLookupsByTypes.getOrPut(p.types) { LinkedHashSet() }.add(p)
        pendingLookups.add(p)
        pendingLookupLog.add(p)
        pendingLookupsByObject.getOrPut(M2mTraceKey(M2mTraceKey.traceValue(p.obj))) { mutableListOf() }.add(p)
    }

    fun removePendingLookup(p: PendingLookup) {
        pendingLookups.remove(p)
        ungroup(p)
        p.alive = false
        pendingLookupsByObject[M2mTraceKey(M2mTraceKey.traceValue(p.obj))]?.remove(p)
    }

    /** the pending lookup of [property] of [obj], if any */
    fun pendingLookupOf(obj: TypedObject, property: String): PendingLookup? =
        pendingLookupsByObject[M2mTraceKey(M2mTraceKey.traceValue(obj))]?.firstOrNull { it.property == property }

    /** DP109a: the root constructor value of the binding just applied read a lookup that may still change: the binding waits */
    var bodyWaitedForLookup = false

    /** enforce: B2 point 4, the bindings left wait only for each other; a wait not under 'not' is false, under 'not' an ERROR */
    var finalRound = false

    /** enforce: the bindings being applied, outermost first (rule and source values): a unit and the bindings its 'where' calls reach */
    val unitStack = mutableListOf<Pair<M2mTransformRule, Map<DomainReference, TypedObject>>>()

    /** nested waits (1'): the bindings below the top binding that the unit being applied has built so far, and the calls its 'when's asked about bindings that were not ancestors */
    val unitBuilt = mutableListOf<Pair<M2mTransformRule, Map<DomainReference, TypedObject>>>()
    val unitAsked = mutableListOf<Pair<M2mTransformRule, Map<DomainReference, TypedObject>>>()

    /** enforce: the unit's bindings the pre-evaluation of nested 'when's is inside (their calls are deferred, (1')) */
    val preEvaluationPath = mutableListOf<Pair<M2mTransformRule, Map<DomainReference, TypedObject>>>()

    /** enforce: a call about an ancestor binding met in the pre-evaluation, which takes no part in it */
    var deferredCallMet = false

    /** enforce, B5: the 'when's used, evaluated again at the end */
    class UsedWhen(val rule: M2mTransformRule, val whenExpression: Expression, val evc: EvaluationContext, val holds: Boolean, val bound: Map<String, TypedObject>)

    val usedWhens = mutableListOf<UsedWhen>()

    /** DP65a, enforce: a binding applied for one combination of the partners of its rule's binding 'when' calls (variable to partner) */
    class WhenPartnerBinding(val rule: M2mTransformRule, val matched: Map<String, TypedObject>, val partners: Map<String, TypedObject>)

    val whenPartnerBindings = mutableListOf<WhenPartnerBinding>()

    /** enforce, B5: true while the used 'when's are evaluated again */
    var recheck = false

    /** enforce: the objects of the target model so far, those the rules built (the target values of the records) */
    fun targetModelObjects(): List<TypedObject> {
        // each object once, rule by rule in the order of the records; built again only after an entry was added (before: for every question, comparing
        // each object with all found so far, which was cubic in the number of entries over a run)
        if (_targetModelObjectsVersion != _recordsVersion) {
            val found = mutableListOf<TypedObject>()
            val keys = mutableSetOf<M2mTraceKey>()
            records.values.forEach { rec -> rec.alternatives.forEach { alt -> alt[targetDomainRef]?.let { o -> if (keys.add(M2mTraceKey(M2mTraceKey.traceValue(o)))) found.add(o) } } }
            _targetModelObjects = found
            _targetModelObjectsVersion = _recordsVersion
        }
        return _targetModelObjects
    }

    /** enforce, B2: a binding that has not run yet could still build an object of [type] ([builtTypes] of a rule: the types it can build) */
    /** the units that waited and are being tried again in the current round, not yet tried */
    val retryingUnits = mutableListOf<PostponedUnit>()

    fun couldStillBuild(type: TypeInstance?, builtTypes: (M2mTransformRule) -> List<TypeInstance>): Boolean {
        val waiting = postponedUnits.map { it.rule } + retryingUnits.map { it.rule }
        val rules = when {
            finalRound -> waiting
            else -> pendingTopRules + waiting
        }
        return rules.any { r -> null == type || builtTypes(r).any { it.conformsTo(type) } }
    }

    /**
     * the variable bindings each rule was applied for, a rule is applied at most once for the same binding.
     * A binding is the same if each variable holds the same object: compared by the values' own equals/hashCode
     * (an AsmStructure by its fixed identity), after resolving an AsmReference to its target (see [bindingIdentity]).
     */
    val appliedBindings = mutableMapOf<M2mTransformRule, MutableSet<Map<String, Any>>>()

    /** each variable's value as the object it holds: an AsmReference is resolved to its target, if resolved */
    /** the key of a binding for 'applied at most once' (B25-E, David 28 Dec 2026): objects by the same object, values by Kotlin value (1 and 1.0 apart) */
    fun bindingIdentity(binding: Map<String, TypedObject>): Map<String, Any> =
        binding.mapValues { (_, v) -> M2mTraceKey(M2mTraceKey.traceValue(v)) }

    val targetAccessorMutator = domainAccessorMutator[targetDomainRef] ?: error("ObjectGraph not found for domain '$targetDomainRef'")

    /** checks that values put into target objects hold no source objects (D13) */
    val targetValueCheck: net.akehurst.language.agl.m2mTransform.processor.interpreter.TargetValueCheck by lazy {
        net.akehurst.language.agl.m2mTransform.processor.interpreter.TargetValueCheck(
            targetAccessorMutator.typesDomain,
            domainAccessorMutator.values.filter { it !== targetAccessorMutator }.map { it.typesDomain },
            issues
        )
    }

    /**
     * the lists of each rule's record: an entry is appended in place (copying the record for each entry is O(n^2) in the number of entries).
     * records[rule] is created once and holds these lists, so it always shows every entry added so far.
     * Readers either copy (filter/map) before anything else is recorded, or read records[rule] again after a rule was applied.
     */
    private class RecordLists(
        val alternatives: MutableList<Map<DomainReference, TypedObject>> = mutableListOf(),
        val arguments: MutableList<Map<String, TypedObject>> = mutableListOf(),
        val entryIds: MutableList<Int> = mutableListOf(),
        val places: MutableList<Pair<Any, String>?> = mutableListOf(),
        val tops: MutableList<Boolean> = mutableListOf()
    )

    private val recordLists = mutableMapOf<M2mTransformRule, RecordLists>()
    private var nextEntryId = 0

    private fun recordListsFor(rule: M2mTransformRule): RecordLists = recordLists.getOrPut(rule) {
        RecordLists().also { (records as MutableMap)[rule] = MappingRecord(rule, it.alternatives, it.arguments, it.entryIds, it.places, it.tops) }
    }

    /** counts the entries added; [targetModelObjects] is built again when it changed */
    private var _recordsVersion = 0

    /** changes whenever an entry is added, so whenever [targetModelObjects] may give other objects */
    val targetModelVersion: Int get() = _recordsVersion

    /**
     * the index of 'related' questions ([M2mRelatedIndex]): for a target type and a String constructor 'val' property, the positions of the
     * candidate objects by the value of that property, with the version of the candidates it was built for
     */
    internal val relatedIndex = mutableMapOf<Pair<String, String>, Triple<Int, List<TypedObject>, Map<String, List<Int>>>>()

    /** for [relatedIndex]: the value of a String constructor 'val' of an object, by property name and object (it never changes) */
    internal val relatedIndexValue = mutableMapOf<String, net.akehurst.language.agl.simple.IdentityMap<Any, Any>>()

    /** 'related' questions: the target model objects of a type, with the [targetModelVersion] they were listed for */
    internal val relatedCandidates = mutableMapOf<String, Pair<Int, List<TypedObject>>>()
    private var _targetModelObjectsVersion = -1
    private var _targetModelObjects: List<TypedObject> = emptyList()

    private fun append(rule: M2mTransformRule, mapping: Map<DomainReference, TypedObject>, arguments: Map<String, TypedObject>, entryId: Int, place: Pair<Any, String>?, top: Boolean = false) {
        _recordsVersion++
        val lists = recordListsFor(rule)
        // the lists are read by index, they always have the same size
        lists.alternatives.add(mapping)
        lists.arguments.add(arguments)
        lists.entryIds.add(entryId)
        lists.places.add(place)
        lists.tops.add(top)
    }

    /**
     * DP114a step (3) (DP114 review A7): removes the trace entries whose partner in the target domain is one of [gone] (by sameness), in every rule's
     * record; an entry recorded for several rules goes from each
     */
    fun removeEntriesWithTargetIn(gone: Collection<TypedObject>) {
        if (gone.isEmpty()) return
        val og = targetAccessorMutator
        val keys = net.akehurst.language.agl.simple.IdentitySet<Any>().also { s -> gone.forEach { s.add(og.untyped(it)) } }
        recordLists.values.forEach { l ->
            val drop = l.alternatives.indices.filter { i -> l.alternatives[i][targetDomainRef]?.let { t -> og.isNothing(t).not() && keys.contains(og.untyped(t)) } == true }
            drop.asReversed().forEach { i ->
                l.alternatives.removeAt(i); l.arguments.removeAt(i); l.entryIds.removeAt(i); l.places.removeAt(i); l.tops.removeAt(i)
            }
            if (drop.isNotEmpty()) _recordsVersion++
        }
    }

    /** DP114a (W3): the reports of identity rule 10 made at the end of the run, withdrawn where they no longer hold after an undo */
    var rule10Reports: List<net.akehurst.language.issues.api.LanguageIssue> = emptyList()

    /** DP94a, DP114a (A8, W3): the reports of the resolution of names made at the end of the run, withdrawn where they no longer hold after an undo */
    var resolutionReports: List<net.akehurst.language.issues.api.LanguageIssue> = emptyList()

    /** a new entry for 'rule'; 'arguments' are the values of the rule's parameters the rule was applied with */
    /**
     * 'unique domain' (David 30 Dec 2026, conditions (3) and (4)): the pairs chosen so far, for each rule that marks a domain 'unique';
     * a pair counts for the applied rule and for every rule it extends (recheck5 C6)
     */
    private val _uniquePairs = mutableMapOf<M2mTransformRule, MutableList<Map<DomainReference, TypedObject>>>()

    private fun same(a: TypedObject, b: TypedObject): Boolean {
        val og = domainAccessorMutator.values.firstOrNull() ?: return a === b
        if (og.untyped(a) === og.untyped(b)) return true
        // Q21 as corrected by value-interface review A3 (1 Jan 2027): an object of a value type is counted by ==, whatever the domain's
        // (declared) type is, so the object's own type decides, also below a value interface or a plain interface
        fun byValue(t: TypedObject): Boolean = t.type.isCollection.not() && og.typeFor(og.untyped(t), t.type).resolvedDefinitionOrNull.let { d ->
            d is net.akehurst.language.types.api.PrimitiveType || d is net.akehurst.language.types.api.EnumType || d is net.akehurst.language.types.api.ValueType
        }
        return byValue(a) && byValue(b) && og.equalTo(a, b)
    }

    /**
     * 'unique domain' (3), (4): the pair [mapping] of [rule] (target in [targetDomainRef]) is chosen; returns why it breaks a 'unique' marker of the rule
     * or of a rule it extends (another object of the other domain already relates to a different object of the marked domain), else null and it is kept
     */
    fun chooseUniquePair(rule: M2mTransformRule, mapping: Map<DomainReference, TypedObject>): String? =
        uniquePairConflict(rule, mapping) ?: run {
            if (0 == probing) uniqueRules(rule).filter { r -> r.domainSignature.any { it.isUnique } }.forEach { r -> _uniquePairs.getOrPut(r) { mutableListOf() }.add(mapping) }
            null
        }

    /**
     * check mode, while > 0: a call is only tried (the elements of a collection call, judged against the pairs chosen before it); it makes no choice
     * point and chooses no pair ('unique' pairs, [checkPairs]), so that what is tried does not count as chosen
     */
    var probing: Int = 0

    /** check mode: [block] only tries calls (see [probing]) */
    inline fun <T> probe(block: () -> T): T {
        probing++
        try {
            return block()
        } finally {
            probing--
        }
    }

    /**
     * check mode, enforce's choice of P (i), (ii) (David 31 Dec 2026, 16:56 CET): the pairs this check chose for the calls and collection calls
     * (rule, the source objects, the partner), in the order chosen; enforce prefers them when a call has several matches
     */
    val checkPairs = mutableListOf<Triple<M2mTransformRule, Map<DomainReference, TypedObject>, TypedObject>>()

    /** check mode: the pair of [rule] with the [sources] and [partner] is chosen by a call or a collection call */
    fun chooseCheckPair(rule: M2mTransformRule, sources: Map<DomainReference, TypedObject>, partner: TypedObject) {
        if (0 == probing) checkPairs.add(Triple(rule, sources, partner))
    }

    private fun uniqueRules(rule: M2mTransformRule): List<M2mTransformRule> =
        listOf(rule) + targetTransform.allRule.filter { r -> r !== rule && rule.extendsRule(r) { n -> targetTransform.findAllRuleOrNull(n) } }

    /**
     * why a pair of [rule] with the [source] objects and a new object of [newDomain] (one that no pair holds yet) would break a 'unique' marker:
     * only a marked [newDomain] can be broken, when a source object already relates to another object of it; null if it would not
     */
    fun uniquePairConflictNew(rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, newDomain: DomainReference): String? {
        for (r in uniqueRules(rule)) {
            if (r.domainSignature.none { it.isUnique && it.domainRef == newDomain }) continue
            val pairs = _uniquePairs[r] ?: emptyList()
            for ((e, me) in source) {
                if (pairs.any { p -> p[e]?.let { same(it, me) } == true && null != p[newDomain] }) return "by rule '${r.name.value}', domain '${newDomain.value}' is 'unique', but the object of domain '${e.value}' already relates to another object of '${newDomain.value}'"
            }
        }
        return null
    }

    /** why the pair [mapping] of [rule] would break a 'unique' marker against the pairs chosen so far, null if it would not (nothing is recorded) */
    fun uniquePairConflict(rule: M2mTransformRule, mapping: Map<DomainReference, TypedObject>): String? {
        val rules = uniqueRules(rule)
        for (r in rules) {
            val marked = r.domainSignature.filter { it.isUnique }.map { it.domainRef }
            if (marked.isEmpty()) continue
            val pairs = _uniquePairs[r] ?: emptyList()
            for (d in marked) {
                val md = mapping[d] ?: continue
                for (e in mapping.keys.filter { it != d }) {
                    val me = mapping[e] ?: continue
                    val other = pairs.firstOrNull { p -> p[e]?.let { same(it, me) } == true && p[d]?.let { same(it, md).not() } == true }
                    if (null != other) return "by rule '${r.name.value}', domain '${d.value}' is 'unique', but the object of domain '${e.value}' already relates to another object of '${d.value}'"
                }
            }
        }
        return null
    }

    /**
     * a new entry for [rule]. [topPlace]: DP58e Z7 (David 30 Dec 2026), for a binding applied as 'top', the owned place (owner, property) its own
     * template gives; [isTop] marks such a binding (its place is [topPlace], or none)
     */
    fun addRecord(rule: M2mTransformRule, mapping: Map<DomainReference, TypedObject>, arguments: Map<String, TypedObject> = emptyMap(), isTop: Boolean = false, topPlace: Pair<TypedObject, String>? = null) {
        val place = when {
            checkOnly -> null
            isTop -> topPlace?.let { (o, p) -> Pair(targetAccessorMutator.untyped(o), p) }
            else -> ownedPlace()?.let { (o, p) -> Pair(targetAccessorMutator.untyped(o), p) }
        }
        warnTopAndOwnedPlace(rule, mapping, arguments, place, isTop && checkOnly.not())
        append(rule, mapping, arguments, nextEntryId++, place, isTop && checkOnly.not())
    }

    /**
     * DP58e Z7 (David 30 Dec 2026): the index of the entry of [rule] for the source values of [source] (target left out) and [arguments] at the
     * owned place ([owner], [property]), null if there is none
     */
    fun entryAt(rule: M2mTransformRule, source: Map<DomainReference, TypedObject>, arguments: Map<String, TypedObject>, owner: TypedObject, property: String): Int? {
        val lists = recordLists[rule] ?: return null
        val o = targetAccessorMutator.untyped(owner)
        return lists.alternatives.indices.firstOrNull { i ->
            val pl = lists.places[i]
            null != pl && pl.first === o && pl.second == property &&
                    source.all { (d, v) -> d == targetDomainRef || lists.alternatives[i][d]?.let { M2mTraceKey.same(it, v) } ?: false } &&
                    lists.arguments[i].keys == arguments.keys && arguments.all { (k, v) -> M2mTraceKey.same(v, lists.arguments[i][k]!!) }
        }
    }

    /** DP58e Z7: entry [index] of [rule] is (also) the entry of the binding applied as 'top' at the same place */
    fun markTopEntry(rule: M2mTransformRule, index: Int) {
        recordLists[rule]?.let { it.tops[index] = true }
    }

    /**
     * DP56a (David 30 Dec 2026): the owned place the caller of the binding being applied gives its target: the place of [placeStack]
     * when its property is composite ('cmp', or a composite association end); null otherwise (no place, or a 'ref' property)
     */
    fun ownedPlace(): Pair<TypedObject, String>? {
        val place = placeStack.lastOrNull() ?: return null
        val (owner, prop) = place
        if (targetAccessorMutator.isNothing(owner)) return null
        val type = targetAccessorMutator.typeFor(targetAccessorMutator.untyped(owner), owner.type)
        val p = AssociationEnds.allProperty(type).firstOrNull { it.name.value == prop } ?: return null
        return if (p.isComposite) place else null
    }

    private val _warnedTopAndOwned = mutableSetOf<Int>()

    /**
     * DP62a (David 30 Dec 2026): the same source binding of a rule applied as 'top' (no owned place) and by a call that gives an owned place
     * has two trace entries, so two objects are built: a WARNING naming the source objects and both places
     */
    private fun warnTopAndOwnedPlace(rule: M2mTransformRule, mapping: Map<DomainReference, TypedObject>, arguments: Map<String, TypedObject>, place: Pair<Any, String>?, isTop: Boolean) {
        if (rule.isTop.not()) return
        val lists = recordLists[rule] ?: return
        val src = mapping.filterKeys { it != targetDomainRef }
        lists.alternatives.indices.forEach { i ->
            val other = lists.places[i]
            // DP58e Z7: a 'top' entry has the place its own template gives; the warning is for a 'top' entry and a call's entry at another owned place
            val otherTop = lists.tops[i] || null == other
            val thisTop = isTop || null == place
            if (otherTop == thisTop) return@forEach
            if (null != other && null != place && other.first === place.first && other.second == place.second) return@forEach
            val alt = lists.alternatives[i]
            val sameSource = src.all { (d, v) -> alt[d]?.let { M2mTraceKey.same(it, v) } ?: false }
            val sameArgs = lists.arguments[i].keys == arguments.keys && arguments.all { (k, v) -> M2mTraceKey.same(v, lists.arguments[i][k]!!) }
            if (sameSource && sameArgs && _warnedTopAndOwned.add(lists.entryIds[i])) {
                val owned = (if (thisTop) other else place) ?: place ?: other!!
                val srcText = src.entries.joinToString { (d, v) -> "'${v.type.typeName.value}' of domain '${d.value}'" }
                issues.warn(
                    null, M2mTransformIssues.M2M_125_TOP_AND_OWNED_PLACE,
                    "Rule '${rule.name.value}' is applied as 'top' and by a call that places its target in property '${owned.second}' of a '${targetAccessorMutator.typeFor(owned.first, StdLibDefault.AnyType).typeName.value}', for the same source (${srcText}): two objects are built, one where the 'top' application puts it and one in that property."
                )
            }
        }
    }

    /** 'rule' has a record (possibly empty) from now on */
    fun ensureRecord(rule: M2mTransformRule) {
        recordListsFor(rule)
    }

    /** entry 'index' of the record of 'fromRule' is also an entry of 'rule' (same entry id) */
    fun addRecordCopiedFrom(rule: M2mTransformRule, fromRule: M2mTransformRule, index: Int, arguments: Map<String, TypedObject> = emptyMap()) {
        val from = recordLists[fromRule] ?: error("No record for rule '${fromRule.name.value}'") // should never happen, called only for an existing entry
        append(rule, from.alternatives[index], arguments, from.entryIds[index], from.places[index], from.tops[index])
    }

    /**
     * DP56a, "Rule inside itself" (D7, recheck2 D8): an application of a rule to source values while it runs, and the objects that
     * come out of it: those it builds, and those built by applications whose target argument or place comes out of it ([ancestors])
     */
    internal class ApplicationFrame(val rule: M2mTransformRule, val source: Map<DomainReference, TypedObject>, val arguments: Map<String, TypedObject>, val ancestors: List<ApplicationFrame>) {
        val out = mutableSetOf<M2mSame>()
    }

    internal val applicationFrames = mutableListOf<ApplicationFrame>()

    /** the frames of [applicationFrames] that an application whose target argument or place is one of [given] comes out of */
    internal fun framesGivingOneOf(given: List<TypedObject>): List<ApplicationFrame> {
        val keys = given.filterNot { targetAccessorMutator.isNothing(it) }.map { M2mSame(targetAccessorMutator.untyped(it)) }
        val direct = applicationFrames.filter { f -> keys.any { it in f.out } }
        return (direct + direct.flatMap { it.ancestors }).distinct()
    }

    /** an object was built (its candidate kept) by the application that runs now: it comes out of it and of the applications that one comes out of */
    internal fun objectBuilt(obj: TypedObject) {
        val f = applicationFrames.lastOrNull() ?: return
        val k = M2mSame(targetAccessorMutator.untyped(obj))
        f.out.add(k)
        f.ancestors.forEach { it.out.add(k) }
    }

    fun errorIssue(msg: String) {
        issues.error(null, null, msg)
    }

    fun warnIssue(msg: String) {
        issues.warn(null, null, msg)
    }

    fun warnIssue(issueDefinition: LanguageIssueDefinition, msg: String) {
        issues.warn(null, issueDefinition, msg)
    }

    /** cache of [M2mTransformInterpreterCombined]'s 'whereReachesCallWhen' (the rules do not change during a transform) */
    val whereReachesCallWhen = mutableMapOf<M2mTransformRule, Boolean>()

    fun infoIssue(msg: String) {
        issues.info(null, null, msg)
    }

    /**
     * for recording main execution steps: [body] is run as a step of the trace (if there is a [traceListener])
     */
    inline fun <T> evaluationStep(kind: TraceStepKind, element: Any, namedValues: Map<String, TypedObject>, noinline text: () -> String, body: () -> T): T =
        traceListener.traceStep({ TraceStep(kind, element, null, namedValues, text) }, { null }) { body() }

    /**
     * for recording minor execution steps: a note on the current step of the trace (if there is a [traceListener])
     */
    fun evaluationTrace(msg: String) {
        traceListener?.note(null, msg)
    }
}

//TODO: combine with suspending version
// replaced by M2mTransformInterpreterCombined (transform and transformSuspend); helpers moved to M2mTransformInterpreterHelpers
/*
class M2mTransformInterpreter(
    val m2m: M2mTransformDomain,
    val domainAccessorMutatorByDomainName: Map<SimpleName, ObjectGraphAccessorMutator>,
    val issues: IssueHolder = IssueHolder(LanguageProcessorPhase.INTERPRET)
) {

    companion object {
        const val RESULT = "§result"

        data class CoverOption<B, R>(val b: B, val r: R)

        /**
         * Finds all subsets (combinations) R of type R, where R is generated by C elements
         * that collectively cover all elements in List1 (T).
         *
         * @param cover The elements T that MUST ALL be covered (the requirements).
         * @param bySubsetsOf The elements C to choose from (the options).
         * @param matches A function returning Pair<Boolean, R> for a match/transformed R element.
         * @return A Set of Lists, representing all valid covering combinations of type R.
         */
        fun <T, B, R> findCoveringSubsets2(
            cover: Collection<T>,
            bySubsetsOf: Collection<B>,
            matches: (c: T, b: B) -> Pair<Boolean, R>
        ): List<List<R>> {

            // T_to_CoverMap: Map<t_element, Set<CoverOption>>
            val tToCoverMap: Map<T, List<R>> = cover.associateWith { tElement ->
                bySubsetsOf.mapNotNull { cElement ->
                    val (isMatch, rValue) = matches(tElement, cElement)
                    if (isMatch) rValue else null
                }
            }

            val cp = tToCoverMap.values.cartesianProduct()
            return cp
        }

        /**
         * Finds all subsets (combinations) R of type R, where R is generated by C elements
         * that collectively cover all elements in List1 (T).
         *
         * @param cover The elements T that MUST ALL be covered (the requirements).
         * @param bySubsetsOf The elements C to choose from (the options).
         * @param matches A function returning Pair<Boolean, R> for a match/transformed R element.
         * @return A Set of Lists, representing all valid covering combinations of type R.
         */
        fun <T, B, R> findCoveringSubsets(
            cover: Collection<T>,
            bySubsetsOf: Collection<B>,
            matches: (c: T, b: B) -> Pair<Boolean, R>
        ): Set<List<R>> {

            // --- STEP 1: Pre-process Mapping and R-Generation ---

            // T_to_CoverMap: Map<t_element, Set<CoverOption>>
            val tToCoverMap: Map<T, Set<CoverOption<B, R>>> = cover.associateWith { tElement ->
                bySubsetsOf.mapNotNull { cElement ->
                    val (isMatch, rValue) = matches(tElement, cElement)
                    if (isMatch) CoverOption(cElement, rValue) else null
                }.toSet()
            }

            // --- IMPOSSIBLE CHECK ---
            if (tToCoverMap.values.any { it.isEmpty() }) {
                return emptySet()
            }

            // --- STEP 2: Recursive Search for Minimal Covers ---

            val resultsR = mutableSetOf<Set<R>>()

            // Start the recursive search
            searchCovers(
                remainingT = cover.toMutableList(),
                tToCoverMap = tToCoverMap,
                currentCoverC = mutableSetOf(),
                currentCoverR = mutableSetOf(),
                resultsR = resultsR
            )

            // --- STEP 3: Combine Minimal R-Covers with Optional R-Elements (Finalization) ---
            return finalizeRResults(bySubsetsOf, tToCoverMap, resultsR, matches)
        }

        /**
         * Recursive helper function based on the set-covering heuristic.
         */
        private fun <T, C, R> searchCovers(
            remainingT: MutableList<T>,
            tToCoverMap: Map<T, Set<CoverOption<C, R>>>,
            currentCoverC: MutableSet<C>,
            currentCoverR: MutableSet<R>,
            resultsR: MutableSet<Set<R>>
        ) {
            // BASE CASE: All T elements covered.
            if (remainingT.isEmpty()) {
                resultsR.add(currentCoverR.toSet())
                return
            }

            val tToCover = remainingT.removeAt(0)
            val coverOptions = tToCoverMap[tToCover] ?: emptySet()

            for (option in coverOptions) {
                val bElement = option.b
                val rElement = option.r

                // CHOOSE: Only proceed if the C element hasn't been used yet (unique source).
                if (currentCoverC.add(bElement)) {
                    currentCoverR.add(rElement)

                    // PRUNE: Identify and remove other T elements covered by this C element.
                    val newlyCoveredT = remainingT.filter { t ->
                        tToCoverMap[t]?.any { it.b == bElement } == true
                    }.toMutableList()

                    remainingT.removeAll(newlyCoveredT.toSet())

                    // RECURSE
                    searchCovers(remainingT, tToCoverMap, currentCoverC, currentCoverR, resultsR)

                    // UNCHOOSE (Backtrack):
                    remainingT.addAll(newlyCoveredT)
                    currentCoverC.remove(bElement)
                    currentCoverR.remove(rElement)
                }
            }

            remainingT.add(tToCover)
        }

        /**
         * Combines the minimal R-covers with all combinations of "optional" R-elements.
         */
        private fun <T, B, R> finalizeRResults(
            col2: Collection<B>,
            tToCoverMap: Map<T, Set<CoverOption<B, R>>>,
            minimalRCovers: Set<Set<R>>,
            matches: (t: T, b: B) -> Pair<Boolean, R>
        ): Set<List<R>> {
            if (minimalRCovers.isEmpty()) return emptySet()

            // 1. Identify "Optional" R-elements (those not required for T coverage)
            val requiredCElements = tToCoverMap.values.flatten().map { it.b }.toSet()
            val cOptional = col2.toSet() - requiredCElements

            // 2. Map optional C elements to their R values.
            val optionalROptions = cOptional.mapNotNull { b ->
                // We need a T element to call 'matches'. Since the C element is optional,
                // its generated R value should be independent of the specific T. We use the first T.
                // This assumes 'matches' for an optional C element consistently returns the same R.
                tToCoverMap.keys.firstOrNull()?.let { t ->
                    val (isMatch, r) = matches(t, b)
                    if (isMatch) r else null
                }
            }.toSet()

            // 3. Generate the power set of optional R elements.
            val optionalRSubsets = powerSet(optionalROptions.toList())

            // 4. Combine every minimal R cover with every optional R subset.
            val allValidCombinations = mutableSetOf<List<R>>()
            for (minRCover in minimalRCovers) {
                for (optionalRSubset in optionalRSubsets) {
                    allValidCombinations.add((minRCover + optionalRSubset).toList())
                }
            }
            return allValidCombinations
        }

        /**
         * Helper to recursively generate the power set of R elements.
         */
        private fun <R> powerSet(list: List<R>): Set<Set<R>> {
            if (list.isEmpty()) return setOf(emptySet())
            val head = list.first()
            val tail = list.drop(1)
            val subsetsOfTail = powerSet(tail)
            val subsetsWithHead = subsetsOfTail.map { subset -> subset + head }.toSet()
            return subsetsOfTail + subsetsWithHead
        }

        fun <OT : Any> List<TemplateMatchAlternatives>.cartesianProduct(): TemplateMatchAlternatives {
            val lists = this.map { it.alternatives }
            val cp = lists.cartesianProduct()
            val alts = cp.map { it.merge() }
            return TemplateMatchAlternatives(alts)
        }

        fun <K, V> Map<K, List<V>>.cartesianProduct(): List<Map<K, V>> {
            val keys = this.keys.toList()
            val values = this.values.toList()
            val alts = values.cartesianProduct()
            return alts.map { alt ->
                alt.mapIndexed { i, v -> Pair(keys[i], v) }.toMap()
            }
        }

        /**
         * Calculates the Cartesian Product of a list of lists using an iterative approach.
         * This implementation is robust against StackOverflowError for a very large number of lists.
         *
         * @param lists The top list (T) where each element is a list (L1, L2, ...).
         * @return A Set of Lists, where each result list contains exactly one element
         * from each of the input lists.
         */
        fun <E> Collection<List<E>>.cartesianProduct(): List<List<E>> {
            // Edge Case: If the input is empty or contains an empty list, the product is empty.
            if (this.isEmpty() || this.any { it.isEmpty() }) {
                return emptyList()
            }
            // Start with a set containing a single empty list.
            // This represents the "combination" of the lists processed so far (which is none).
            var result: List<List<E>> = listOf(emptyList())

            // Iterate through each list in the input (L1, L2, L3, ...)
            for (currentList in this) {

                // Create a temporary set to store the new, extended combinations
                val nextResult = mutableListOf<List<E>>()

                // Inner Loop 1: Iterate over the existing partial combinations
                for (combination in result) {

                    // Inner Loop 2: Iterate over the elements in the current input list
                    for (element in currentList) {

                        // Create a new, longer combination by appending the element
                        // to the existing partial combination.
                        nextResult.add(combination + element)
                    }
                }

                // Update the main result set to the newly generated combinations
                result = nextResult
            }

            return result
        }

        val RuleWhere.domainArgumentNames: List<String> get() = this.domainArguments.flatMap { (_, v) -> v.freeVariables } //TODO: does not handle RuleWhen freeVars !
        val RuleCall.ruleArgumentNames: List<String> get() = this.ruleArguments.flatMap { (_, v) -> v.freeVariables } //TODO: does not handle RuleWhen freeVars !
    }

    /**
     * @param targetDomainRef reference to the domain that is the target of the transformation
     * @param domainGraphs the objects for each source domain, keyed by the domain reference
     */
    fun transform(targetTransform: M2mTransformRuleSet, targetDomainRef: DomainReference, ruleArguments: Map<String, TypedObject>, domainGraphs: Map<DomainReference, List<TypedObject>>): M2MTransformResult {
        val domainAccessorMutator = targetTransform.domainParameters.entries.associate { (k, v) ->
            Pair(k, domainAccessorMutatorByDomainName[v] ?: error("Domain ObjectGraph not found for domain $k"))
        }
        // issues raised before this call (earlier transforms on the same interpreter or accessor-mutators) are not part of this result
        val issuesBefore = issues.all.toSet()
        val accessorIssuesBefore = domainAccessorMutatorByDomainName.mapValues { (_, am) -> am.issues.all.toSet() }
        val m2mExecution = M2mTransformExecution(targetTransform, targetDomainRef, domainAccessorMutator, issues)
        m2mExecution.evaluationStep("Executing transform rule set '${targetTransform.qualifiedName}' with target domain '${targetDomainRef.value}'.")
        // the types do not change during a transform, so type lookups are cached
        domainAccessorMutatorByDomainName.values.withTypeCache {
            when {
                targetTransform.topRule.isEmpty() -> m2mExecution.errorIssue("No conforming top rule found for target domain '${targetDomainRef.value}'")
                else -> targetTransform.topRule.forEach { topRule ->
                    executeRule(m2mExecution, topRule, domainGraphs, ruleArguments)
                }
            }
        }
        val allIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        allIssues.addAll(issues.all.filter { it !in issuesBefore })
        domainAccessorMutatorByDomainName.forEach { (dn, am) ->
            val before = accessorIssuesBefore[dn] ?: emptySet()
            allIssues.addAll(am.issues.all.filter { it !in before })
        }
        return M2MTransformResult(allIssues, m2mExecution.records, targetDomainRef)
    }

    /**
     * executes a rule and all the when and whare clauses transitively there in.
     * mapping records from all rule executions are recorded in the m2mExecution.
     * returns the MappingRecord made specifically by executing this rule
     */
    private fun executeRule(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) = when (rule) {
        is M2mTransformAbstractRule -> executeAbstract(m2mExecution, rule, source, ruleArguments)
        is M2MTransformRelation -> executeRelation(m2mExecution, rule, source, ruleArguments)
        is M2MTransformMapping -> executeMapping(m2mExecution, rule, source, ruleArguments)
        is M2MTransformTable -> executeTable(m2mExecution, rule, source, ruleArguments)
        else -> error("Unknown rule type ${rule::class}")
    }

    private fun executeAbstract(m2mExecution: M2mTransformExecution, rule: M2mTransformAbstractRule, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) {
        val subrules = m2mExecution.targetTransform.rule.values.filter { r -> r !is M2mTransformAbstractRule && r.conformsTo(rule) }
        subrules.forEach { sr ->
            executeRule(m2mExecution, sr, source, ruleArguments)
            val rec = m2mExecution.records[sr]
            rec?.bySource(source)?.let {
                m2mExecution.addRecord(rule, it)
            }
        }
    }

    private fun executeMapping(m2mExecution: M2mTransformExecution, rule: M2MTransformMapping, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) {
        m2mExecution.evaluationStep("Executing mapping rule '${rule.name.value}'.")
        // for each domain reference get the match alternatives for each source object
        // Map of DomainReference -> List< TemplateMatchAlternatives per object >
        val domToListOfAlts = matchSourceVariables(m2mExecution, rule, source)
        when {
            domToListOfAlts.isEmpty() -> m2mExecution.warnIssue("No matches found in source domains for rule '${rule.name}'.")
            else -> {
                val altSources = domToListOfAlts
                    .map { (k, v) -> Pair(k, v.alternatives) }
                    .toMap()
                    .cartesianProduct()
                when {
                    altSources.isEmpty() -> emptyList() // no match for this rule - a valid situation
//                    1 < altSources.size -> error("Cannot execute mapping if multiple alternative top mapping matches for a single root object")
                    else -> altSources.map { alt ->
                        val expression = rule.expression[m2mExecution.targetDomainRef]
                        when (expression) {
                            null -> m2mExecution.errorIssue("No expression found for target domain ref '$${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                            else -> {
                                val allVars = alt.values.merge()
                                val evcForWhen = EvaluationContext.of(ruleArguments + allVars.matchedVariables)
                                if (isAlreadyApplied(m2mExecution, rule, allVars)) return@map Unit
                                val whenResult = rule.when_?.let {
                                    executeWhen(m2mExecution, rule, it, evcForWhen)
                                } ?: Pair(true, evcForWhen)
                                if (whenResult.first) {
                                    markApplied(m2mExecution, rule, allVars)
                                    val varsAfterWhen = whenResult.second// + allVars.matchedVariables
                                    // construct
                                    val tgtExpr = rule.expression[m2mExecution.targetDomainRef]
                                        ?: error("No expression found for target domain '${m2mExecution.targetDomainRef.value}'") // should never happen
                                    val lhsType = rule.domainSignature[m2mExecution.targetDomainRef]?.variable?.type
                                        ?: error("No domainSignature found for target domain '${m2mExecution.targetDomainRef.value}'") // should never happen
                                    val tgtObj = createFromExpression(m2mExecution, varsAfterWhen, lhsType, tgtExpr)
                                    val mapping = rule.domainSignature.entries.associate { (dr, ds) ->
                                        val v = when (dr) {
                                            m2mExecution.targetDomainRef -> tgtObj
                                            else -> varsAfterWhen.getOrInParent(ds.variable.name.value)
                                                ?: error("No variable found for '${ds.variable.name.value}' of domain '$dr'.") // should never be error!
                                        }
                                        Pair(dr, v)
                                    }
                                    m2mExecution.addRecord(rule, mapping)

                                    // where
                                    val varsAfterWhere = when {
                                        rule.where.isEmpty() -> varsAfterWhen
                                        else -> rule.where.fold(varsAfterWhen) { acc, it ->
                                            executeWhere(m2mExecution, rule, it, acc)
                                        }
                                    }

                                    // setProperties
                                    setPropertiesFromExpression(m2mExecution, tgtObj, varsAfterWhere, tgtExpr)

                                } else {
                                    m2mExecution.infoIssue("when clause evaluated to false for target domain ref '${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /*
    private fun executeRelation1(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) {
        m2mExecution.evaluationStep("Executing relation rule '${rule.name.value}'.")
        val domToListOfAlts = matchSourceVariables(m2mExecution, rule, source)
        when {
            domToListOfAlts.isEmpty() -> m2mExecution.warnIssue("No matches found in source domains for rule '${rule.name}'.")
            else -> {
                val altSources = domToListOfAlts
                    .map { (k, v) -> Pair(k, v.alternatives) }
                    .toMap()
                    .cartesianProduct()
                when {
                    altSources.isEmpty() -> emptyList() //no match for this rule - a valid situation
                    else -> altSources.map { alt ->
                        val allVars = alt.values.merge()
                        val whenResult = rule.when_?.let {
                            executeWhen(m2mExecution, rule, it, EvaluationContext.of(allVars.matchedVariables))
                        } ?: Pair(true, EvaluationContext.of(allVars.matchedVariables))
                        if (whenResult.first) {
                            val varsAfterWhen = whenResult.second //+ allVars.matchedVariables

                            rule.where.map {
                                checkRelation(m2mExecution, it.resolved as M2MTransformRelation, it.domainArguments, varsAfterWhen)
                            }

                            // construct
                            val template = rule.domainTemplate[m2mExecution.targetDomainRef] ?: error("...")
                            val lhsType = rule.domainSignature[m2mExecution.targetDomainRef]?.variable?.type ?: error("...")
                            val tgtVarName = rule.domainSignature[m2mExecution.targetDomainRef]!!.variable.name.value
                            val tgtName = template.identifier?.value ?: RESULT

                            val srcs = alt.entries.associate { (srcDomainRef, v) ->
                                val srcObjPat = rule.domainTemplate[srcDomainRef] ?: error("No object pattern found for domain '$srcDomainRef'")
                                val srcId = srcObjPat.identifier?.value ?: error("No identifier found for matched object in domain '$srcDomainRef'")
                                val src = v.getValueNamed(srcId) ?: error("No matched object found for identifier '$srcId'")
                                Pair(srcDomainRef, src)
                            }

                            val matchedVars = M2mPatternExecution("Matched variables after when clause", emptyList(), varsAfterWhen.namedValues.map { it.key }) {
                            }

                            val mappedVars = rule.domainTemplate.map { (k, v) -> v.identifier?.value ?: error("No identifier found for domain '$k'") }

                            val recordMapping = M2mPatternExecution("Record Mapping", mappedVars, emptyList()) { evc ->
                                val tgtObj = evc.getOrInParent(tgtVarName) ?: m2mExecution.targetAccessorMutator.nothing()
                                val mapping = srcs + Pair(m2mExecution.targetDomainRef, tgtObj)
                                m2mExecution.addRecord(rule, mapping)
                                evc
                            }
                            val whereExes = rule.where.map { rw ->
                                val whereRule = rw.resolved!! //FIXME: issue when not resolved
                                val whereTargetArgName = rw.domainArguments[m2mExecution.targetDomainRef].let {
                                    when (it) {
                                        is RootExpression -> it.name
                                        else -> error("not handled") //FIXME:
                                    }
                                }
                                val isWhereTargetAlreadyBound = false //TODO
                                val whereOutputs = if (isWhereTargetAlreadyBound || whereTargetArgName == null) emptyList() else listOf(whereTargetArgName)
                                val whereInputs = rw.ruleArgumentNames + rw.domainArgumentNames - whereOutputs
                                M2mPatternExecution("where ${rw}", whereInputs, whereOutputs) { evc ->
                                    executeWhere(m2mExecution, rule, rw, evc)
                                }
                            }
                            recordMapping.doMeBefore.addAll(whereExes) // called rules may refer to the mapping
                            val initExes = listOf(matchedVars, recordMapping) + whereExes
                            val precomputedVars = extractWhenAndWhereTargets(rule, m2mExecution.targetDomainRef)
                            val executor = M2mPatternExecutor(m2mExecution.issues, m2mExecution.targetAccessorMutator, initExes) //TODO: construct and build this during semantic analysis

                            executor.build(tgtName, template, lhsType) //TODO: no need to construct vars got from when
                            executor.execute(varsAfterWhen, tgtName)
                        } else {
                            m2mExecution.infoIssue("when clause evaluated to false for target domain ref '${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                        }
                    }
                }
            }
        }
    }
*/

    private fun executeRelation(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) {
        m2mExecution.evaluationStep("Executing relation rule '${rule.name.value}'.")
        val domToListOfAlts = matchSourceVariables(m2mExecution, rule, source)
        when {
            domToListOfAlts.isEmpty() -> m2mExecution.warnIssue("No matches found in source domains for rule '${rule.name}'.")
            else -> {
                val altSources = domToListOfAlts
                    .map { (k, v) -> Pair(k, v.alternatives) }
                    .toMap()
                    .cartesianProduct()
                when {
                    altSources.isEmpty() -> emptyList() //no match for this rule - a valid situation
                    else -> altSources.map { alt ->
                        val allVars = alt.values.merge()
                        if (isAlreadyApplied(m2mExecution, rule, allVars)) return@map Unit
                        val evcForWhen = EvaluationContext.of(ruleArguments + allVars.matchedVariables)
                        val whenResult = rule.when_?.let { executeWhen(m2mExecution, rule, it, evcForWhen) }
                            ?: Pair(true, evcForWhen)

                        if (whenResult.first) {
                            markApplied(m2mExecution, rule, allVars)
                            val whereClauseSteps = compileRelationWhereClause(m2mExecution, rule, whenResult.second)
                            executeRelationMainBody(m2mExecution, rule, alt, whenResult.second, whereClauseSteps)
                        } else {
                            m2mExecution.evaluationTrace("when clause evaluated to false for target domain ref '${m2mExecution.targetDomainRef.value}' of rule '${rule.name}'.")
                        }

                    }
                }
            }
        }
    }

    private fun compileRelationWhereClause(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        varsAfterWhen: EvaluationContext
    ): List<ExecutionStep> {
        val steps = mutableListOf<ExecutionStep>()

        // Assuming your where AST contains a list of relation calls (e.g. `mapped StringConvert`)
        for (call in rule.where) { // <-- Replace with your AST property
            val whereRule = call.resolved!!
            val whereTargetArgName = (call.domainArguments[m2mExecution.targetDomainRef] as? RootExpression)?.name
            // Determine direction strictly by checking if the variable is already bound in our environment context
            val isWhereTargetAlreadyBound = whereTargetArgName != null && varsAfterWhen.getOrInParent(whereTargetArgName) != null
            val whereOutputs = if (isWhereTargetAlreadyBound || whereTargetArgName == null) emptyList() else listOf(whereTargetArgName)
            val whereInputs = call.ruleArgumentNames + call.domainArgumentNames - whereOutputs
            val description = call.asString() // <-- Replace with your AST property

            val step = ExecutionStep(description, whereInputs, whereOutputs) { evc ->
                executeWhere(m2mExecution, rule, call, evc)
            }

            steps.add(step)
        }

        return steps
    }

    private fun executeRelationMainBody(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, srcMatch: Map<DomainReference, TemplateMatchResult>, varsAfterWhen: EvaluationContext, whereSteps: List<ExecutionStep>) {

        val template = rule.domainTemplate[m2mExecution.targetDomainRef] ?: error("...")
        val lhsType = rule.domainSignature[m2mExecution.targetDomainRef]?.variable?.type ?: error("...")
        val tgtName = template.identifier?.value ?: RESULT

        val srcs = srcMatch.entries.associate { (srcDomainRef, v) ->
            val srcObjPat = rule.domainTemplate[srcDomainRef] ?: error("...")
            val srcId = srcObjPat.identifier?.value ?: error("...")
            Pair(srcDomainRef, v.getValueNamed(srcId) ?: error("..."))
        }

        val mappedVars = rule.domainTemplate.map { (k, v) -> v.identifier?.value ?: error("...") }

        val recordMapping = ExecutionStep("Record Mapping", mappedVars + tgtName, emptyList()) { evc ->
            val tgtValue = evc.getOrInParent(tgtName) ?: error("Target value '$tgtName' not found in evaluation context.")
            val mapping = srcs + Pair(m2mExecution.targetDomainRef, tgtValue)
            m2mExecution.addRecord(rule, mapping)
        }
        val initVars = varsAfterWhen.namedValues.keys + whereSteps.flatMap { it.outputs }.toSet()
        val initExes = listOf(recordMapping) + whereSteps
        val executor = M2mPatternExecutor2(m2mExecution.issues, m2mExecution.targetAccessorMutator, initVars, initExes)
        executor.build(tgtName, template, lhsType)
        executor.execute(varsAfterWhen, tgtName)
    }

    /*
    private fun executeRelationMainBodyOld(m2mExecution: M2mTransformExecution, rule: M2MTransformRelation, srcMatch: Map<DomainReference, TemplateMatchResult>, varsAfterWhen: EvaluationContext) {

        val template = rule.domainTemplate[m2mExecution.targetDomainRef] ?: error("...")
        val lhsType = rule.domainSignature[m2mExecution.targetDomainRef]?.variable?.type ?: error("...")
        val tgtVarName = rule.domainSignature[m2mExecution.targetDomainRef]!!.variable.name.value
        val tgtName = template.identifier?.value ?: RESULT

        val srcs = srcMatch.entries.associate { (srcDomainRef, v) ->
            val srcObjPat = rule.domainTemplate[srcDomainRef] ?: error("...")
            val srcId = srcObjPat.identifier?.value ?: error("...")
            Pair(srcDomainRef, v.getValueNamed(srcId) ?: error("..."))
        }

        val matchedVars = M2mPatternExecution("Matched variables after when clause", emptyList(), varsAfterWhen.namedValues.map { it.key }) {}

        val mappedVars = rule.domainTemplate.map { (k, v) -> v.identifier?.value ?: error("...") }
        val recordMapping = M2mPatternExecution("Record Mapping", mappedVars, emptyList()) { evc ->
            val tgtObj = evc.getOrInParent(tgtVarName) ?: m2mExecution.targetAccessorMutator.nothing()
            val mapping = srcs + Pair(m2mExecution.targetDomainRef, tgtObj)
            m2mExecution.addRecord(rule, mapping)
            evc
        }

        val whereExes = rule.where.map { rw ->
            val whereRule = rw.resolved!!
            val whereTargetArgName = (rw.domainArguments[m2mExecution.targetDomainRef] as? RootExpression)?.name

            // Determine direction strictly by checking if the variable is already bound in our environment context
            val isWhereTargetAlreadyBound = whereTargetArgName != null && varsAfterWhen.getOrInParent(whereTargetArgName) != null

            val whereOutputs = if (isWhereTargetAlreadyBound || whereTargetArgName == null) emptyList() else listOf(whereTargetArgName)
            val whereInputs = rw.ruleArgumentNames + rw.domainArgumentNames - whereOutputs

            M2mPatternExecution("where ${rw}", whereInputs, whereOutputs) { evc ->
                executeWhere(m2mExecution, rule, rw, evc)

                // If the child relation populated/created a target object, unwrap it into the parent context
//                if (whereTargetArgName != null && evc.getOrInParent(whereTargetArgName) == null) {
//                    val childTargetValue = childRecord //?.get(m2mExecution.targetDomainRef)
//                    if (childTargetValue != null) {
//                        evc.setNamedValue(whereTargetArgName, childTargetValue)
//                    }
//                }
            }
        }
        val initExes = listOf(matchedVars, recordMapping) + whereExes
        val executor = M2mPatternExecutor(m2mExecution.issues, m2mExecution.targetAccessorMutator, initExes)

        executor.build(tgtName, template, lhsType)
        executor.execute(varsAfterWhen, tgtName)
    }
*/
    private fun extractWhenAndWhereTargets(rule: M2MTransformRelation, tgt: DomainReference): List<String> {
        val fromWhen = rule.when_?.let { extractWhenTarget(it, tgt) } ?: emptyList()

        val fromWhere = rule.where.mapNotNull {
            val exp = it.domainArguments[tgt]
            when (exp) {
                is RootExpression -> exp.name
                else -> null
            }
        }
        return fromWhen + fromWhere
    }

    private fun extractWhenTarget(exp: Expression, tgt: DomainReference): List<String> {
        return when (exp) {
            is RuleWhen -> {
                val exp = exp.domainArguments[tgt]
                when (exp) {
                    is RootExpression -> listOf(exp.name)
                    else -> emptyList()
                }
            }

            is InfixExpression -> exp.expressions.flatMap { extractWhenTarget(it, tgt) }
            //TODO: do we need any other cases here ?
            else -> emptyList()
        }
    }

    private fun executeTable(m2mExecution: M2mTransformExecution, rule: M2MTransformTable, source: Map<DomainReference, List<TypedObject>>, ruleArguments: Map<String, TypedObject>) {
        m2mExecution.evaluationStep("Executing table rule '${rule.name.value}'.")
        source.cartesianProduct().mapNotNull { srcAlt ->
            val mapping = rule.values.firstNotNullOfOrNull { vs ->
                val srcValues = srcAlt.mapNotNull { (srcDomainRef, v) ->
                    val srcObjectGraph = m2mExecution.domainAccessorMutator[srcDomainRef] ?: error("ObjectGraph not found for domain '$srcDomainRef'")
                    val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(srcObjectGraph)
                    val evc = EvaluationContext.of(emptyMap<String, TypedObject>()) //TODO: are there any variables !
                    val drExp = vs[srcDomainRef] ?: error("")
                    val value = exprInterp.evaluateExpression(evc, drExp)
                    val match = srcObjectGraph.equalTo(v, value)
                    if (match) {
                        Pair(srcDomainRef, value)
                    } else {
                        null
                    }
                }
                // if found a match, add the target value
                if (srcValues.isEmpty()) {
                    null
                } else {
                    val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(m2mExecution.targetAccessorMutator)
                    val evc = EvaluationContext.of(emptyMap<String, TypedObject>()) //TODO: are there any variables !
                    val drExp = vs[m2mExecution.targetDomainRef] ?: error("")
                    val value = exprInterp.evaluateExpression(evc, drExp)
                    srcValues + Pair(m2mExecution.targetDomainRef, value)
                }
            }?.toMap()
            mapping?.let {
                m2mExecution.addRecord(rule, mapping)
            }
        }
    }

    private fun matchSourceVariables(
        m2mExecution: M2mTransformExecution, //FIXME: only needed for 'issues' - just pass issues!
        rule: M2mTransformPatternRule,
        source: Map<DomainReference, List<TypedObject>>,
    ): Map<DomainReference, TemplateMatchAlternatives> {
        val srcDomainRefs = rule.domainSignature.filterKeys { k -> k != m2mExecution.targetDomainRef }
        val results = srcDomainRefs.map { (srcDomainRef, srcDomainItem) ->
            val srcDomainType = rule.domainSignature[srcDomainRef]?.variable?.type ?: error("Source domain type not found for domain '$srcDomainRef'")
            val srcOg = m2mExecution.domainAccessorMutator[srcDomainRef] ?: error("ObjectGraph not found for domain '$srcDomainRef'")
            val srcObjPat = rule.domainTemplate[srcDomainRef] ?: error("No object pattern found for domain '$srcDomainRef'")
            // match variables from source domain
            val srcList = source[srcDomainRef] ?: error("No source object found for domain '$srcDomainRef'")
            //filter list to only those objects whoes types match this rule
            val filtered = srcList.filter { it.type.conformsTo(srcDomainType) }
            val alts = filtered.map { src ->
                matchVariablesFromRhs(m2mExecution, EvaluationContext.of(emptyMap()), srcOg, src, srcObjPat)
            }.filter { it.isMatch }
            Pair(srcDomainRef, TemplateMatchAlternatives(alts.flatMap { it.alternatives }))
        }
        // results contains, for each source domain, a list of alternative MatchResults
        return results.toMap()
    }

    fun matchVariablesFromRhs(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        accessorMutator: ObjectGraphAccessorMutator,
        src: TypedObject,
        rhs: PropertyTemplateRhs
    ): TemplateMatchAlternatives =
        when (rhs) {
            is PropertyTemplateExpression -> {
                val mr = matchVariablesFromPropertyTemplateExpression(m2mExecution, evc, accessorMutator, src, rhs)
                // only keep the result if it is a match
                mr.takeIf { it.isMatch }?.let { TemplateMatchAlternatives(listOf(it)) } ?: TemplateMatchAlternatives(emptyList())
            }

            is ObjectTemplate -> matchVariablesFromObjectTemplate(m2mExecution, evc, rhs, accessorMutator, src)
            is CollectionTemplate -> matchVariablesFromCollectionTemplate(m2mExecution, evc, rhs, accessorMutator, src)
            else -> error("Unknown rhs type ${rhs::class}")
        }.let { tma ->
            rhs.identifier?.let { id ->
                tma.withVariable(id.value, src)
            } ?: tma
        }

    /**
     * always returns isMatch==true
     */
    fun matchVariablesFromPropertyTemplateExpression(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        accessorMutator: ObjectGraphAccessorMutator,
        lhs: TypedObject,
        rhs: PropertyTemplateExpression
    ): TemplateMatchResult {
        // either :
        // 1) rhs is a free-variable with no value set, in which case set it to the lhs
        // 2) rhs is an expression with a value that matches the lhs
        val expr = rhs.expression
        return when {
            expr is RootExpression && null == evc.getOrInParent(expr.name) -> {
                TemplateMatchResult(true, mapOf(expr.name to lhs))
            }

            else -> {
                val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(accessorMutator)
                val value = exprInterp.evaluateExpression(evc, expr)
                val isMatch = accessorMutator.equalTo(lhs, value)
                TemplateMatchResult(isMatch, emptyMap())
            }
        }
    }

    fun matchVariablesFromObjectTemplate(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        objectTemplate: ObjectTemplate,
        accessorMutator: ObjectGraphAccessorMutator,
        src: TypedObject
    ): TemplateMatchAlternatives {
        // as QVT Relations: an object template matches only an object (not nothing) that conforms to the template's type
        val objType = objectTemplate.type
        return when {
            src.isNothing -> TemplateMatchAlternatives(emptyList())
            null != objType && src.type.conformsTo(objType).not() -> TemplateMatchAlternatives(emptyList())
            objectTemplate.propertyTemplate.isEmpty() -> TemplateMatchAlternatives(listOf(TemplateMatchResult.EMPTY()))
            else -> {
                val propTemplateMatches = objectTemplate.propertyTemplate.map { (k, v) ->
                    val rhsPat = v.rhs
                    val lhs = src.getProperty(k.value)
                    matchVariablesFromRhs(m2mExecution, evc, accessorMutator, lhs, rhsPat)
                } //TODO: determine no match before cartesianProduct
                val result = propTemplateMatches.map { it.alternatives }.cartesianProduct()
                val alts = result.map { l -> l.merge() }.filter { it.isMatch }
                TemplateMatchAlternatives(alts)
            }
        }
    }

    fun matchVariablesFromCollectionTemplate(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        collectionTemplate: CollectionTemplate,
        accessorMutator: ObjectGraphAccessorMutator,
        src: TypedObject
    ): TemplateMatchAlternatives {
        val result = when {
            src.type.isCollection -> {
                // TODO: maybe a faster way to do it if NOT isSubset!
                val elements = mutableListOf<TypedObject>()
                accessorMutator.forEachIndexed(src) { idx, el -> elements.add(el) } //TODO: find a way not to 'collect' the list
                if (collectionTemplate.isSubset.not() && elements.size != collectionTemplate.elements.size) {
                    // TODO: should return a no match not error!
                    error("Collection size does not match template size: ${elements.size} != ${collectionTemplate.elements.size} ")
                }
                matchVariablesFromCollectionTemplateToElementsIn(m2mExecution, evc, collectionTemplate, accessorMutator, elements)
            }

            else -> error("src is not a collection")
        }
        return TemplateMatchAlternatives(result)
    }

    // get the different alternative combinations of objects from elements that (cover) match the defined templates
    // Set(  List(element-match per template)  )
    fun matchVariablesFromCollectionTemplateToElementsIn(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        collectionTemplate: CollectionTemplate,
        accessorMutator: ObjectGraphAccessorMutator,
        elements: List<TypedObject>
    ): List<TemplateMatchResult> {
        val options = findCoveringSubsets2(
            cover = collectionTemplate.elements,
            bySubsetsOf = elements
        ) { tp, el ->
            val mr = matchVariablesFromRhs(m2mExecution, evc, accessorMutator, el, tp)
            Pair(mr.alternatives.isNotEmpty(), mr)
        }
        val res = options.map { opt ->
            opt.flatMap { it.alternatives }.merge()
        }
        return res
    }

    fun executeWhen(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        when_: Expression,
        evc: EvaluationContext
        //matchedVariables: Map<String, TypedObject>,
    ): Pair<Boolean, EvaluationContext> {
        // TODO: use an extended Expression evaluator that handles the RuleWhen options, so we can have compound when-expressions
        return when (when_) {
            is RuleWhenRelationHolds, is RuleWhenMappingHolds -> when_.resolved?.let { rule ->
                // as QVT: a rule in 'when' is a precondition, it holds if the rule was applied with these source values
                val source = getSource(m2mExecution, rule, when_.domainArguments, evc)
                val found = findAppliedRecord(m2mExecution, rule, source) ?: run {
                    // as QVT, a rule in 'when' that was not yet applied for these values is applied first
                    if (m2mExecution.rulesAppliedForWhen.add(rule)) {
                        val ruleArguments = when_.ruleArguments.entries.associate { Pair(it.key.value, ExpressionsInterpreterOverTypedObjectCombined(m2mExecution.targetAccessorMutator).evaluateExpression(evc, it.value)) }
                        executeRule(m2mExecution, rule, source, ruleArguments)
                        m2mExecution.rulesAppliedForWhen.remove(rule)
                        findAppliedRecord(m2mExecution, rule, source)
                    } else null
                }
                found?.let { Pair(true, bindWhenTarget(m2mExecution, owningRule, when_, found[m2mExecution.targetDomainRef], evc)) } ?: Pair(false, evc)
            } ?: run {
                m2mExecution.errorIssue("In 'when' clause of rule '${owningRule.name.value}', rule '${when_.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                Pair(false, evc)
            }

            is RuleWhenRelationHoldsForAll, is RuleWhenMappingHoldsForAll -> when_.resolved?.let { rule ->
                val source = getSource(m2mExecution, rule, when_.domainArguments, evc)
                when (val elements = sourceElementsForAll(m2mExecution, owningRule, when_, source)) {
                    null -> Pair(false, evc)
                    else -> {
                        val found = elements.map { el ->
                            findAppliedRecord(m2mExecution, rule, el) ?: run {
                                // as QVT, a rule in 'when' that was not yet applied for these values is applied first
                                if (m2mExecution.rulesAppliedForWhen.add(rule)) {
                                    val ruleArguments = when_.ruleArguments.entries.associate { Pair(it.key.value, ExpressionsInterpreterOverTypedObjectCombined(m2mExecution.targetAccessorMutator).evaluateExpression(evc, it.value)) }
                                    executeRule(m2mExecution, rule, el, ruleArguments)
                                    m2mExecution.rulesAppliedForWhen.remove(rule)
                                    findAppliedRecord(m2mExecution, rule, el)
                                } else null
                            }
                        }
                        whenForAllResult(m2mExecution, owningRule, when_, rule, found, evc)
                    }
                }
            } ?: run {
                m2mExecution.errorIssue("In 'when' clause of rule '${owningRule.name.value}', rule '${when_.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                Pair(false, evc)
            }
            else -> {
                val srcOg = m2mExecution.domainAccessorMutator.entries.filterNot { it.key == m2mExecution.targetDomainRef }.first().value //should never be null!
                val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(srcOg) //FIXME: which og to use? all might be needed!
                //val evc = EvaluationContext.of(matchedVariables)
                val res = exprInterp.evaluateExpression(evc, when_)
                val v: Boolean = when {
                    res.type.conformsTo(StdLibDefault.Boolean) -> {
                        srcOg.valueOf(res) as Boolean
                    }

                    else -> TODO()
                }
                Pair(v, evc)
            }
        }
    }

    fun checkRelation(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformRelation,
        domainArguments: Map<DomainReference, Expression>,
        callerEvc: EvaluationContext
    ): Pair<Boolean, EvaluationContext> {

        // --- STEP 1: MAP INCOMING ARGUMENTS TO LOCAL PARAMETERS ---
        val localBindings = mutableMapOf<String, TypedObject>()
        rule.domainSignature.forEach { (domainRef, signature) ->
            val argExpr = domainArguments[domainRef]
            if (argExpr != null) {
                val og = m2mExecution.domainAccessorMutator[domainRef] ?: error("ObjectGraph not found for domain $domainRef")
                val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(og)
                val resolvedArg = exprInterp.evaluateExpression(callerEvc, argExpr)

                val localParamName = signature.variable.name.value
                localBindings[localParamName] = resolvedArg
            }
        }
        // Create an isolated child context for the relation's internal matching execution
        val childInitialEvc = EvaluationContext.of(localBindings)

        // --- STEP 2: INTERNAL DOMAIN PATTERN MATCHING ---
        // Gather all local variations that satisfy the internal patterns
        var currentAlternatives = listOf(childInitialEvc)

        rule.domainTemplate.forEach { (domainRef, objectTemplate) ->
            val og = m2mExecution.domainAccessorMutator[domainRef] ?: error("ObjectGraph not found for domain $domainRef")
            val nextAlternatives = mutableListOf<EvaluationContext>()

            for (altEvc in currentAlternatives) {
                val localParamName = rule.domainSignature[domainRef]?.variable?.name?.value ?: error("Domain signature name not found")
                val alreadyBoundObj = altEvc.getOrInParent(localParamName)

                if (alreadyBoundObj != null && !og.isNothing(alreadyBoundObj)) {
                    // Scenario A: The parameter was passed in by the caller. Validate it.
                    val matchResult = matchVariablesFromRhs(m2mExecution, altEvc, og, alreadyBoundObj, objectTemplate)
                    if (matchResult.alternatives.isNotEmpty()) {
                        matchResult.alternatives.forEach { nextAlternatives.add(altEvc.child(it.matchedVariables)) }
                    }
                } else {
                    // Scenario B: Parameter wasn't passed. Look it up using neighbors or trace records.
                    val candidateObjects = mutableListOf<TypedObject>()

                    // Fallback check 1: Trace records
                    val record = m2mExecution.records[rule]
                    record?.alternatives?.mapNotNull { it[domainRef] }?.let { candidateObjects.addAll(it) }

                    // Fallback check 2: Neighbor template tracking (like finding 'sm' from bound 'pd')
                    val targetVarName = rule.domainSignature[domainRef]!!.variable.name.value
                    val neighborCandidate = lookupTargetViaBoundNeighbors(m2mExecution, objectTemplate, targetVarName, altEvc)
                    if (neighborCandidate != null) candidateObjects.add(neighborCandidate)

                    for (candidate in candidateObjects) {
                        val matchResult = matchVariablesFromRhs(m2mExecution, altEvc, og, candidate, objectTemplate)
                        if (matchResult.alternatives.isNotEmpty()) {
                            matchResult.alternatives.forEach {
                                val newFrame = altEvc.child(it.matchedVariables)
                                newFrame.setNamedValue(localParamName, candidate)
                                nextAlternatives.add(newFrame)
                            }
                        }
                    }
                }
            }
            currentAlternatives = nextAlternatives
            if (currentAlternatives.isEmpty()) return Pair(false, callerEvc) // Early exit if any domain match falls through
        }

        // --- STEP 3: RECURSIVE CLAUSE VALIDATION ---
        // Find the first alternative context that satisfies internal pre/post conditions
        val winningAlternative = currentAlternatives.firstOrNull { altEvc ->
            // 1. Evaluate internal 'when' clause
            val whenPassed = rule.when_?.let {
                executeWhen(m2mExecution, rule, it, altEvc).first
            } ?: true

            if (!whenPassed) return@firstOrNull false

            // 2. Evaluate internal 'where' clauses
            val wherePassed = rule.where.all { rw ->
                val childWhereRule = rw.resolved!! as M2MTransformRelation
                checkRelation(m2mExecution, childWhereRule, rw.domainArguments, altEvc).first
            }

            wherePassed
        }

        // --- STEP 4: PREPARE PAIR RETURN FOR CALLER ---
        return if (winningAlternative != null) {
            // Create an isolated return frame on top of the caller context to receive values
            val outputFrame = callerEvc.child()

            rule.domainSignature.forEach { (domainRef, signature) ->
                val argExpr = domainArguments[domainRef]
                if (argExpr is RootExpression) { // E.g. mapping internal 'sm' back to caller's 'myStateMachineVar'
                    val localParamName = signature.variable.name.value
                    val resolvedValue = winningAlternative.getOrInParent(localParamName)
                    if (resolvedValue != null) {
                        outputFrame.setNamedValue(argExpr.name, resolvedValue)
                    }
                }
            }
            Pair(true, outputFrame)
        } else {
            Pair(false, callerEvc)
        }
    }

    /**
     * the record of 'rule' whose source values are the given ones, i.e. 'rule' was applied for them (as QVT 'when'),
     * null if 'rule' was not applied for them
     */
    private fun findAppliedRecord(m2mExecution: M2mTransformExecution, rule: M2mTransformRule, source: Map<DomainReference, List<TypedObject>>): Map<DomainReference, TypedObject>? {
        val rec = m2mExecution.records[rule] ?: return null
        return rec.alternatives.firstOrNull { mapping ->
            mapping.entries.all { (dr, v) ->
                when (dr) {
                    m2mExecution.targetDomainRef -> true // do not match it
                    else -> source[dr]?.any { //FIXME: this maybe not correct if multiple alternatives !
                        m2mExecution.domainAccessorMutator[dr]!!.equalTo(v, it)
                    } ?: false
                }
            }
        }
    }

    /**
     * binds the target-domain argument of a 'when' rule call to the given value
     */
    private fun bindWhenTarget(m2mExecution: M2mTransformExecution, owningRule: M2mTransformRule, when_: RuleWhen, tgtValue: TypedObject?, evc: EvaluationContext): EvaluationContext {
        val targetArg = when_.domainArguments[m2mExecution.targetDomainRef]
        return when (targetArg) {
            null -> {
                m2mExecution.errorIssue(
                    "Argument for target domain '${m2mExecution.targetDomainRef.value}' not found in rule call '${when_.ruleName.value}' in 'when' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                )
                evc
            }

            is RootExpression -> evc.child(mapOf(targetArg.name to (tgtValue ?: m2mExecution.targetAccessorMutator.nothing())))

            else -> {
                m2mExecution.warnIssue(
                    "Argument for target domain '${m2mExecution.targetDomainRef.value}' must be a variable, in rule call '${when_.ruleName.value}' in 'when' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                )
                evc
            }
        }
    }

    /**
     * true if 'rule' was already applied for the variables bound in 'matched' (as QVT, a rule is applied at most once for the same binding)
     */
    private fun isAlreadyApplied(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, matched: TemplateMatchResult): Boolean =
        m2mExecution.appliedBindings[rule]?.contains(m2mExecution.bindingIdentity(matched.matchedVariables)) ?: false

    private fun markApplied(m2mExecution: M2mTransformExecution, rule: M2mTransformPatternRule, matched: TemplateMatchResult) {
        m2mExecution.appliedBindings.getOrPut(rule) { mutableSetOf() }.add(m2mExecution.bindingIdentity(matched.matchedVariables))
    }

    private fun sameBinding(a: Map<String, TypedObject>, b: Map<String, TypedObject>): Boolean =
        a.keys == b.keys && a.all { (k, v) -> v.accessor.equalTo(v, b[k]!!) }

    /**
     * for 'related all' / 'mapped all': element i of each collection argument (as for 'map all' in a 'where' clause),
     * null (and an error issue) if an argument is not a collection
     */
    private fun sourceElementsForAll(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        when_: RuleWhen,
        source: Map<DomainReference, List<TypedObject>>
    ): List<Map<DomainReference, List<TypedObject>>>? {
        if (source.values.any { vs -> vs.any { it.type.isCollection.not() } }) {
            m2mExecution.errorIssue(
                "In 'when' clause of rule '${owningRule.name.value}' in '${m2mExecution.targetTransform.name.value}', the all call to rule '${when_.ruleName.value}' is expecting a collection."
            )
            return null
        }
        val sourceElements = mutableListOf<MutableMap<DomainReference, MutableList<TypedObject>>>()
        source.forEach { (dr, colls) ->
            val og = m2mExecution.domainAccessorMutator[dr] ?: error("ObjectGraph not found for domain '${dr.value}'")
            colls.forEach { coll ->
                og.forEachIndexed(coll) { idx, el ->
                    while (idx >= sourceElements.size) sourceElements.add(mutableMapOf())
                    sourceElements[idx].getOrPut(dr) { mutableListOf() }.add(el)
                }
            }
        }
        return sourceElements
    }

    /**
     * 'related all R {..}' / 'mapped all R {..}' holds if 'rule' was applied for every element, the target variable is bound to the list of results
     */
    private fun whenForAllResult(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        when_: RuleWhen,
        rule: M2mTransformRule,
        found: List<Map<DomainReference, TypedObject>?>,
        evc: EvaluationContext
    ): Pair<Boolean, EvaluationContext> = when {
        found.any { null == it } -> Pair(false, evc)
        else -> {
            val tgtElemType = rule.domainSignature[m2mExecution.targetDomainRef]?.variable?.type ?: StdLibDefault.AnyType
            val tgtType = StdLibDefault.List.type(listOf(tgtElemType.asTypeArgument))
            val tgtList = found.mapNotNull { it!![m2mExecution.targetDomainRef] }
            val tgtValue = m2mExecution.targetAccessorMutator.createCollection(tgtType, tgtList)
            Pair(true, bindWhenTarget(m2mExecution, owningRule, when_, tgtValue, evc))
        }
    }

    fun checkMapping(
        m2mExecution: M2mTransformExecution,
        rule: M2MTransformMapping,
        domainArguments: Map<DomainReference, Expression>,
        callerEvc: EvaluationContext
    ): Pair<Boolean, EvaluationContext> {
        val source = getSource(m2mExecution, rule, domainArguments, callerEvc)
        val found = findAppliedRecord(m2mExecution, rule, source) ?: return Pair(false, callerEvc)
        val targetArg = domainArguments[m2mExecution.targetDomainRef]
        val tgtValue = found[m2mExecution.targetDomainRef]
        return when {
            targetArg is RootExpression && null != tgtValue -> Pair(true, callerEvc.child(mapOf(targetArg.name to tgtValue)))
            else -> Pair(true, callerEvc)
        }
    }

    private fun lookupTargetViaBoundNeighbors(
        m2mExecution: M2mTransformExecution,
        template: PropertyTemplateRhs,
        tgtVarName: String,
        evc: EvaluationContext
    ): TypedObject? {
        if (template !is ObjectTemplate) return null

        // Scan properties of this template to find nested elements that are already bound
        template.propertyTemplate.forEach { (propName, propTemplate) ->
            val rhs = propTemplate.rhs
            if (rhs is ObjectTemplate) {
                val nestedId = rhs.identifier?.value
                val boundNeighbor = nestedId?.let { evc.getOrInParent(it) }

                if (boundNeighbor != null && !m2mExecution.targetAccessorMutator.isNothing(boundNeighbor)) {
                    // We found a bound neighbor (like 'pd' inside the StateMachine template)!
                    // Look at the nested template properties to see if it points back to our target variable name
                    rhs.propertyTemplate.forEach { (neighborPropName, neighborPropTemplate) ->
                        val neighborRhs = neighborPropTemplate.rhs
                        if (neighborRhs is PropertyTemplateExpression && neighborRhs.expression is RootExpression) {
                            if ((neighborRhs.expression as RootExpression).name == tgtVarName) {
                                // Jackpot! The neighbor's property (e.g., pd.observableStateMachine) points to our target variable (sm)
                                val candidate = boundNeighbor.getProperty(neighborPropName.value)
                                if (!m2mExecution.targetAccessorMutator.isNothing(candidate)) {
                                    return candidate
                                }
                            }
                        }
                    }
                }
                // Recurse deeper into nested object templates if needed
                val deepMatch = lookupTargetViaBoundNeighbors(m2mExecution, rhs, tgtVarName, evc)
                if (deepMatch != null) return deepMatch
            }
        }
        return null
    }

    /*
     * returns matchedVariables + variables set by executing the where
     */
    fun executeWhere(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        where: RuleWhere,
        evc: EvaluationContext
//        matchedVariables: Map<String, TypedObject>,
    ): EvaluationContext {
        val ruleArguments = where.ruleArguments.entries.associate {
            val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(m2mExecution.targetAccessorMutator)
            val value = exprInterp.evaluateExpression(evc, it.value)
            Pair(it.key.value, value)
        }
        return when (where) { //TODO: support more complex expressions - override the expression interpreter to intercept function calls as rule-calls
            is RuleWhereCallRelation, is RuleWhereCallMapping -> where.resolved?.let { rule ->
                val boundArgs = evaluateArguments(m2mExecution, where.domainArguments, evc)
                val tgtValue = executeRuleWhere(m2mExecution, owningRule, rule, ruleArguments, boundArgs)
                if (null == tgtValue) m2mExecution.warnIssue("In rule '${owningRule.name.value}' the 'where' clause matched nothing.")
                val targetArg = where.domainArguments[m2mExecution.targetDomainRef]
                when (targetArg) {
                    null -> {
                        m2mExecution.errorIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' not found in rule call '${where.ruleName.value}' in 'where' clause of TransformRuleSet '${m2mExecution.targetTransform.name.value}'."
                        )
                        evc
                    }

                    is RootExpression -> when (tgtValue) {
                        null -> evc.setNamedValue(targetArg.name, m2mExecution.targetAccessorMutator.nothing())
                        else -> evc.setNamedValue(targetArg.name, tgtValue)
                    }

                    else -> {
                        m2mExecution.warnIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' must be a variable, in rule call '${where.ruleName.value}' in 'where' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                        )
                        evc
                    }
                }
            } ?: run {
                m2mExecution.errorIssue("In 'where' clause of rule '${owningRule.name.value}', rule '${where.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                evc
            }

            is RuleWhereCallRelationForAll, is RuleWhereCallMappingForAll -> where.resolved?.let { rule ->
                val tgtElemType = rule.domainSignature[m2mExecution.targetDomainRef]?.variable?.type ?: StdLibDefault.AnyType
                val tgtType = StdLibDefault.List.type(listOf(tgtElemType.asTypeArgument)) //TODO: get this from tgt variable
                val boundArgs = evaluateArguments(m2mExecution, where.domainArguments, evc)
                val tgtValue = when {
                    boundArgs.all { (k, v) -> v.all { it.type.isCollection } } -> {
                        val sourceElements = mutableListOf<Map<DomainReference, List<TypedObject>>>()
                        val sourceCollType = mutableListOf<TypeInstance>()
                        boundArgs.entries.forEach { (dr, alts) ->
                            alts.forEach { to ->
                                sourceCollType.add(to.type)
                                val og = m2mExecution.domainAccessorMutator[dr]!!
                                og.forEachIndexed(to) { idx, el ->
                                    if (idx >= sourceElements.size) {
                                        sourceElements.add(mutableMapOf())
                                    }
                                    if (null == sourceElements[idx][dr]) {
                                        (sourceElements[idx] as MutableMap)[dr] = mutableListOf()
                                    }
                                    (sourceElements[idx][dr] as MutableList).add(el)
                                }
                            }
                        }
                        val tgtList = sourceElements.mapNotNull { src ->
                            executeRuleWhere(m2mExecution, owningRule, rule, ruleArguments, src)
                        }
                        // warn only when no element matched
                        if (sourceElements.isNotEmpty() && tgtList.isEmpty()) m2mExecution.warnIssue("In rule '${owningRule.name.value}' the 'where' clause matched nothing.")
                        //if(sourceCollType.all { it. }) //TODO: check all colls are type of tgt
                        when {
                            sourceCollType.isEmpty() -> m2mExecution.targetAccessorMutator.nothing()
                            else -> m2mExecution.targetAccessorMutator.createCollection(tgtType, tgtList)
                        }
                    }

                    else -> {
                        m2mExecution.errorIssue(
                            "In 'where' clause of rule '${owningRule.name.value}' in '${m2mExecution.targetTransform.name.value}', the all call to rule '${where.ruleName.value}' is expecting a collection."
                        )
                        null
                    }
                }
                val targetArg = where.domainArguments[m2mExecution.targetDomainRef]
                when (targetArg) {
                    null -> {
                        m2mExecution.errorIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' not found in rule call '${where.ruleName.value}' in 'where' clause of TransformRuleSet '${m2mExecution.targetTransform.name.value}'."
                        )
                        evc
                    }

                    is RootExpression -> when (tgtValue) {
                        null -> evc.setNamedValue(targetArg.name, m2mExecution.targetAccessorMutator.nothing())
                        else -> evc.setNamedValue(targetArg.name, tgtValue)
                    }

                    else -> {
                        m2mExecution.warnIssue(
                            "Argument for target domain '${m2mExecution.targetDomainRef.value}' must be a variable, in rule call '${where.ruleName.value}' in 'where' clause of rule '${m2mExecution.targetTransform.name.value}.${owningRule.name.value}'."
                        )
                        evc
                    }
                }
            } ?: run {
                m2mExecution.errorIssue("In 'where' clause of rule '${owningRule.name.value}', rule '${where.ruleName.value}' is unresolved in '${m2mExecution.targetTransform.name.value}'.")
                evc
            }

            else -> {
                m2mExecution.errorIssue("Cannot execute the 'where' clause.")
                evc
            }
        }
    }

    /*
     * returns null if the where-rule matches nothing
     */
    fun executeRuleWhere(
        m2mExecution: M2mTransformExecution,
        owningRule: M2mTransformRule,
        rule: M2mTransformRule,
        ruleArguments: Map<String, TypedObject>,
        source: Map<DomainReference, List<TypedObject>>,
    ): TypedObject? {
        var mappingRecord = m2mExecution.records[rule]
        val match = when {
            null == mappingRecord -> {
                executeRule(m2mExecution, rule, source, ruleArguments)
                mappingRecord = m2mExecution.records[rule]
                mappingRecord?.let { findMatchInMappingRecord(m2mExecution, mappingRecord, source) }
            }

            else -> {
                val matchFromExisting = findMatchInMappingRecord(m2mExecution, mappingRecord, source)
                when {
                    null == matchFromExisting -> {
                        executeRule(m2mExecution, rule, source, ruleArguments)
                        mappingRecord = m2mExecution.records[rule]
                        mappingRecord?.let { findMatchInMappingRecord(m2mExecution, mappingRecord, source) }
                    }

                    else -> matchFromExisting
                }
            }
        }

        return match // the caller warns if nothing matched
    }

    fun findMatchInMappingRecord(m2mExecution: M2mTransformExecution, record: MappingRecord, source: Map<DomainReference, List<TypedObject>>): TypedObject? {
        val alts = record.alternatives.filter { rec ->
            source.all { (k, v) ->
                val alt = rec[k]!!
                v.any { alt.accessor.equalTo(alt, it) }
            }
        }
        return when (alts.size) {
            0 -> null
            1 -> alts.first()[m2mExecution.targetDomainRef]
            else -> TODO("handle multiple matches from where")
        }
    }

    fun evaluateArguments(
        m2mExecution: M2mTransformExecution,
        arguments: Map<DomainReference, Expression>,
        evc: EvaluationContext
    ): Map<DomainReference, List<TypedObject>> {
        return arguments.mapNotNull { (domainRef, expr) ->
            if (expr is RootExpression) { // shortcut, saves evaluating a simple var name
                val value = evc.getOrInParent(expr.name)
                // a source value of $nothing is a value (it matches only $nothing), it is not unbound
                val isUnbound = null == value || (domainRef == m2mExecution.targetDomainRef && m2mExecution.targetAccessorMutator.isNothing(value))
                if (isUnbound.not()) {
                    Pair(domainRef, listOf(value!!))
                } else {
                    null // Omit from the map if it's currently unbound
                }
            } else {
                val og = m2mExecution.domainAccessorMutator[domainRef] ?: error("Domain Reference '${domainRef.value}' not found.")
                val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(og)
                val res = exprInterp.evaluateExpression(evc, expr)
                Pair(domainRef, listOf(res))
            }
        }.toMap()
    }

    fun getSource(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        arguments: Map<DomainReference, Expression>,
        evc: EvaluationContext
//        matchedVariables: Map<String, TypedObject>,
    ): Map<DomainReference, List<TypedObject>> {
        return (arguments - m2mExecution.targetDomainRef).mapValues { (k, v) ->
            val og = m2mExecution.domainAccessorMutator[k] ?: error("Cannot find ObjectGraph for domain reference '${k.value}'.")
            val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(og)
            //val evc = EvaluationContext.of(matchedVariables)
            val res = exprInterp.evaluateExpression(evc, v)
            listOf(res)
        }
    }

    //TODO: merge code with above efficiently
    fun evaluateArgs(
        m2mExecution: M2mTransformExecution,
        rule: M2mTransformRule,
        arguments: List<Expression>,
        matchedVariables: Map<String, TypedObject>,
    ): Map<DomainReference, List<TypedObject>> {
        val argsValues = arguments.mapIndexed { idx, argExpr ->
            val domainRef = rule.domainSignature.keys.elementAt(idx)
            Pair(domainRef, argExpr)
        }.associate { it }
        return argsValues.mapValues { (k, v) ->
            val og = m2mExecution.domainAccessorMutator[k] ?: error("Cannot find ObjectGraph for domain reference '${k.value}'.")
            val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(og)
            val evc = EvaluationContext.of(matchedVariables)
            val res = exprInterp.evaluateExpression(evc, v)
            listOf(res)
        }
    }


    fun createFromRhs(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        rhs: PropertyTemplateRhs
    ): Pair<TypedObject, Map<String, TypedObject>> = when (rhs) {
        is PropertyTemplateExpression -> createFromPropertyTemplateExpression(m2mExecution, evc, lhsType, rhs)
        is ObjectTemplate -> createFromObjectTemplate(m2mExecution, evc, lhsType, rhs)
        is CollectionTemplate -> createFromCollectionTemplate(m2mExecution, evc, lhsType, rhs)
        else -> error("Unknown rhs type ${rhs::class}")
    }

    fun createFromPropertyTemplateExpression(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        rhs: PropertyTemplateExpression
    ): Pair<TypedObject, Map<String, TypedObject>> {
        val o = createFromExpression(m2mExecution, evc, lhsType, rhs.expression)
        val mv = rhs.identifier?.let { mapOf(it.value to o) } ?: emptyMap()
        return Pair(o, mv)
    }

    /**
     * returns value of expression evaluated in context of provided variables
     */
    fun createFromExpression(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        expression: Expression
    ): TypedObject {
        val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(m2mExecution.targetAccessorMutator)
        return when (expression) {
            is CreateObjectExpression -> {
                //val evc = EvaluationContext.of(variables)
                exprInterp.constructObject(evc, expression)
            }

            else -> {
                //val evc = EvaluationContext.of(variables)
                val value = exprInterp.evaluateExpression(evc, expression)
                value
            }
        }
    }

    fun createFromObjectTemplate(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        objectTemplate: ObjectTemplate
    ): Pair<TypedObject, Map<String, TypedObject>> {
        val tplType = objectTemplate.type
        if (null == tplType) {
            error("Cannot construct object for ObjectTemplate type not resolved")
        } else {
            val decl = tplType.resolvedDefinition
            return when (decl) {
                is DataType, is ValueType -> {
                    val matchedVars = mutableMapOf<String, TypedObject>()
                    val constructors = when (decl) {
                        is DataType -> decl.constructors
                        is ValueType -> decl.constructors
                        else -> error("Type '${decl.qualifiedName.value}' has no constructors")
                    }
                    val possibleConArgNames = constructors.flatMap { it -> it.parameters.map { it.name.value } } //FIXME: this is not really accurate!
                    val conArgs = mutableMapOf<String, TypedObject>()
                    objectTemplate.propertyTemplate.forEach { (k, v) ->
                        if (possibleConArgNames.contains(k.value)) {
                            val propType = lhsType.findAllResolvedPropertyOrNull(PropertyName(k.value))?.typeInstance ?: StdLibDefault.AnyType
                            val (value, mv) = createFromRhs(m2mExecution, evc, propType, v.rhs)
                            matchedVars.putAll(mv)
                            conArgs[k.value] = value
                        }
                    }
                    val o = m2mExecution.targetAccessorMutator.createStructureValue(tplType.qualifiedTypeName, conArgs)
                    val mv = objectTemplate.identifier?.let { matchedVars + Pair(it.value, o) } ?: matchedVars
                    Pair(o, mv)
                }

                else -> error("Cannot construct object of type ${tplType.qualifiedTypeName.value}")
            }
        }
    }

    fun createFromCollectionTemplate(
        m2mExecution: M2mTransformExecution,
        evc: EvaluationContext,
        lhsType: TypeInstance,
        collectionTemplate: CollectionTemplate
    ): Pair<TypedObject, Map<String, TypedObject>> {
        //collection may already have been created, (via when/where/etc) and be a captured variable
        val existing = collectionTemplate.identifier?.let { evc.getOrInParent(it.value) }
        return when {
            null == existing -> {
                // create new collection from template elements
                val matchedVars = mutableMapOf<String, TypedObject>()
                val elements = collectionTemplate.elements.map {
                    val (o, mv) = createFromRhs(m2mExecution, evc, lhsType.typeArguments[0].type, it)
                    matchedVars.putAll(mv)
                    o
                }
                val col = m2mExecution.targetAccessorMutator.createCollection(lhsType, elements)
                val mv = collectionTemplate.identifier?.let { matchedVars + Pair(it.value, col) } ?: matchedVars
                Pair(col, mv)
            }

            else -> {
                // try to match template elements against existing collection elements, if not matched then create them.
                val elements = mutableListOf<TypedObject>()
                m2mExecution.targetAccessorMutator.forEachIndexed(existing) { idx, el -> elements.add(el) } //TODO: find a way not to 'collect' the list
                val matches = matchVariablesFromCollectionTemplateToElementsIn(m2mExecution, evc, collectionTemplate, m2mExecution.targetAccessorMutator, elements)

                when {
                    matches.isEmpty() -> {
                        // create new collection from template elements
                        val matchedVars = mutableMapOf<String, TypedObject>()
                        val elements = collectionTemplate.elements.map {
                            val (o, mv) = createFromRhs(m2mExecution, evc, lhsType.typeArguments[0].type, it)
                            matchedVars.putAll(mv)
                            o
                        }
                        val col = m2mExecution.targetAccessorMutator.createCollection(lhsType, elements)
                        val mv = collectionTemplate.identifier?.let { matchedVars + Pair(it.value, col) } ?: matchedVars
                        Pair(col, mv)
                    }

                    1 == matches.size -> {
                        val matched = matches.first()
                        matched.matchedVariables
                        TODO()
                    }

                    else -> TODO("not sue what to do here yet")
                }
            }
        }
    }

    fun setPropertiesFromRhs(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        rhs: PropertyTemplateRhs
    ) = when (rhs) {
        is PropertyTemplateExpression -> setPropertiesFromExpression(m2mExecution, obj, evc, rhs.expression)
        is ObjectTemplate -> setPropertiesFromObjectTemplate(m2mExecution, obj, evc, rhs)
        is CollectionTemplate -> setPropertiesFromCollectionTemplate(m2mExecution, obj, evc, rhs)
        else -> error("Unknown rhs type ${rhs::class}")
    }

    fun setPropertiesFromExpression(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        expression: Expression
    ) {
        val exprInterp = ExpressionsInterpreterOverTypedObjectCombined(m2mExecution.targetAccessorMutator)
        when (expression) {
            is CreateObjectExpression -> {
                exprInterp.propertyAssignmentBlock(evc, obj, expression.propertyAssignments)
            }

            else -> {
                // nothing to do, already done when createFromPropertyPatternExpression was called
            }
        }
    }

    fun setPropertiesFromObjectTemplate(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        objectTemplate: ObjectTemplate
    ) {
        val tplType = objectTemplate.type
        if (null == tplType) {
            error("Cannot setPropertiesFromObjectTemplate type not resolved")
        } else {
            val decl = tplType.resolvedDefinition
            return when (decl) {
                // only DataTypes have properties that can be set
                is DataType -> {
                    val propValues = mutableMapOf<String, TypedObject>()
                    objectTemplate.propertyTemplate.forEach { (k, v) ->
                        val propType = obj.type.findAllResolvedPropertyOrNull(PropertyName(k.value))?.typeInstance ?: StdLibDefault.AnyType

                        // TODO: if property is a constructor arg, it is already set, else it will have no value yet
                        // can we deduce this rather than getting all properties and just checking for nothing

                        val possiblePv = obj.getProperty(k.value)
                        val pv = when {
                            m2mExecution.targetAccessorMutator.isNothing(possiblePv) -> {
                                val (o, vars) = createFromRhs(m2mExecution, evc, propType, v.rhs)
                                setPropertiesFromRhs(m2mExecution, o, evc, v.rhs)
                                o
                            }

                            else -> {
                                setPropertiesFromRhs(m2mExecution, possiblePv, evc, v.rhs)
                                possiblePv
                            }
                        }
                        propValues[k.value] = pv
                    }
                }

                else -> Unit
            }
        }
    }

    fun setPropertiesFromCollectionTemplate(
        m2mExecution: M2mTransformExecution,
        obj: TypedObject,
        evc: EvaluationContext,
        collectionTemplate: CollectionTemplate
    ) {
        val elements = mutableListOf<TypedObject>()
        m2mExecution.targetAccessorMutator.forEachIndexed(obj) { i, el ->
            elements.add(el)
        }
        collectionTemplate.elements.map { elTemplate ->
            when {
                // if elTemplate is named, then it should be a variable we can et it
                null != elTemplate.identifier -> {
                    val el = evc.getOrInParent(elTemplate.identifier!!.value)
                    el?.let {
                        check(elements.contains(el)) //maybe not needed
                        setPropertiesFromRhs(m2mExecution, el, evc, elTemplate)
                    }
                }

                else -> TODO("How to identify a collection template element?")
            }
        }
    }

}
*/

/**
 * A value as the m2m trace compares it (B25-E, David 28 Dec 2026, "the m2m at-most-once trace compares by the same object and keeps 1 and 1.0 apart"):
 * objects are the same object (===); Strings, numbers (of the same kind), Booleans, enum literals, collections and Pairs by their Kotlin value.
 * A resolved AsmReference stands for the object it refers to.
 */
internal class M2mTraceKey(val value: Any) {
    companion object {
        fun traceValue(v: TypedObject): Any = when (val self = v.self) {
            is AsmReference -> self.value ?: self
            else -> self
        }

        fun same(a: TypedObject, b: TypedObject): Boolean = M2mTraceKey(traceValue(a)) == M2mTraceKey(traceValue(b))

        private fun isValue(v: Any): Boolean = when (v) {
            is String, is Number, is Boolean, is Char, is Enum<*>, Unit,
            is net.akehurst.language.asm.api.AsmPrimitive, is net.akehurst.language.asm.api.AsmEnumLiteral, is net.akehurst.language.asm.api.AsmNothing -> true
            is Collection<*>, is Map<*, *>, is Pair<*, *> -> true
            else -> false
        }
    }

    private val _isValue = isValue(value)
    override fun hashCode(): Int = if (_isValue) value.hashCode() else net.akehurst.language.agl.simple.identityHashCodeOf(value)
    override fun equals(other: Any?): Boolean = other is M2mTraceKey && when {
        _isValue -> other._isValue && value::class == other.value::class && value == other.value
        else -> value === other.value
    }

    override fun toString(): String = "$value"
}

