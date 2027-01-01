/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.simple

import net.akehurst.language.asmTransform.processor.AsmTransformIssues
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.grammar.api.GrammarRuleNameExt.asReferenceKey
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.base.api.key
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.kotlinx.collections.topologicalSort
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.api.AsmTransformNamespace
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.asmTransform.api.AsmTransformationRule
import net.akehurst.language.asmTransform.asm.*
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.expressions.api.*
import net.akehurst.language.asmTransform.processor.AsmTransformInterpreter
import net.akehurst.language.expressions.asm.*
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammar.asm.OverrideRuleDefault
import net.akehurst.language.grammarTypemodel.api.GrammarTypesNamespace
import net.akehurst.language.grammarTypemodel.api.META_INFO_DERIVED_FROM_GRAMMAR
import net.akehurst.language.types.asm.PropertyDeclarationAbstract
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.types.asm.UnionTypeInstance
import net.akehurst.language.types.asm.StructuredTypeSimpleAbstract
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import net.akehurst.language.types.asm.compositeIfCanHoldObject
import net.akehurst.language.types.builder.META_INFO_BUILDER_COMPOSITE
import net.akehurst.language.types.builder.finaliseBuilderComposite
import net.akehurst.kotlinx.utils.capitalise
import kotlin.reflect.KClass


internal class ConstructAndModify<TP : DataType, TR : AsmTransformationRule>(
    val construct: (TP) -> TR,
    val modify: (TR) -> Unit
)

/**
 * A GrammarModel contains a number of Grammar Definitions grouped into various namespaces.
 * Each Grammar maps to:
 *   - A TransformRuleSet with a TransformRule for each GrammarRule.
 *   - A TypeNamespace that contains the type-definition of the result of each GrammarRules TransformRule
 *
 *   The default mapping is as follows:
 *   transform GrammarModel2TransformModel {
 *     relate Grammar2Namespaces {
 *       grm : Grammar {
 *          ns <-> namespace.qualifiedName
 *          gqn <-> qualifiedName
 *       }
 *       tgt: Tuple(tpNs:TypeNamespace, trNs:TransformNamespace, trRs:TransformRuleSet) {
 *          tpNs <-> TypeNamespace { gqn <-> qualifiedName }
 *          trNs <-> TransformNamespace {  ns <-> qualifiedName  }
 *       }
 *       where {  Grammar2TransformRuleSet(grm, tgt.trRs)  }
 *     }
 *
 *     relate Grammar2TransformRuleSet {
 *        grm : Grammar { n <-> name }
 *        trRs:TransformRuleSet { n <-> name }
 *        where { GrammarRule2TransformRule.foreachOf(grm.grammarRules, trRs.rules) }
 *     }
 *
 *     relate GrammarRule2TransformRule {
 *       gr : GrammarRule
 *       tr : TransformRule
 *     }
 *   }
 *
 */
internal class GrammarDomain2TransformDomain(
    /** base type model, could be empty if can create types, else must hold all types needed **/
    val typesDomain: TypesDomain,
    val grammarDomain: GrammarDomain,
    val configuration: Grammar2TypesDomainMapping? = Grammar2TransformRuleSet.defaultConfiguration,
    /** DP29a: the appends (grammar, rule) that keep the inherited rule's data type, see [Grammar2TransformRuleSet.keepsInheritedType] */
    val keepInheritedType: Set<Pair<QualifiedName, GrammarRuleName>> = emptySet(),
    /** where the grammar rules were written, if known: issues about a rule's generated transformation rule are located there */
    val grammarLocationMap: LocationMap? = null
) {
    companion object {
        /**
         * DP29a: an append 'override R +=| β' keeps the inherited rule's data type T when every alternative is then below T (each new alternative
         * owned by the extending grammar and compatible with T gets T as supertype); the rules that use R then keep their types (no EP30/EP31 cascade).
         * Compatibility needs the types of the new alternatives, which depend on which rules keep their types, so the types are built on
         * fresh domains until the set of appends that keep their type is consistent then built once on [typesDomain].
         */
        fun build(
            typesDomain: TypesDomain,
            grammarDomain: GrammarDomain,
            configuration: Grammar2TypesDomainMapping?,
            grammarLocationMap: LocationMap? = null
        ): GrammarDomain2TransformDomain {
            val appends = grammarDomain.allDefinitions.flatMap { it.allExtendsResolved + it }.distinct()
                .flatMap { g -> g.grammarRule.filter { it is OverrideRule && it.overrideKind == OverrideKind.APPEND_ALTERNATIVE } }
            var keep = emptySet<Pair<QualifiedName, GrammarRuleName>>()
            if (appends.isNotEmpty()) {
                fun dryRun(k: Set<Pair<QualifiedName, GrammarRuleName>>) =
                    GrammarDomain2TransformDomain(TypesDomainSimple(typesDomain.name), grammarDomain, configuration, k).also { it.build() }.appendsKeepingType()
                // an append on top of an append that keeps its type sees the kept type only in the next step, so repeat until nothing changes;
                // should it not settle, drop the appends whose alternatives are not all below the inherited type, until it does (it only shrinks)
                var steps = 0
                var next = dryRun(keep)
                while (next != keep && steps < 10) {
                    keep = next
                    next = dryRun(keep)
                    steps++
                }
                while (next.containsAll(keep).not()) {
                    keep = keep.intersect(next)
                    next = dryRun(keep)
                }
            }
            return GrammarDomain2TransformDomain(typesDomain, grammarDomain, configuration, keep, grammarLocationMap).also { it.build() }
        }
    }

    val issues = IssueHolder(LanguageProcessorPhase.SYNTAX_ANALYSIS)

    val transDomain = AsmTransformDomainDefault(
        name = grammarDomain.allDefinitions.last().name,
        namespace = emptyList()
    ).also {
        it.typesDomain = typesDomain
    }

    private val _map = mutableMapOf<QualifiedName, Grammar2Namespaces>()

    private fun createGrammar2Namespaces(grammar: Grammar): Grammar2Namespaces {
        return Grammar2Namespaces(issues, typesDomain, transDomain, grammar, _map, configuration, keepInheritedType, grammarLocationMap).also {
            _map[grammar.qualifiedName] = it
        }
    }

    private fun resolveReferencedGrammars(grammar: Grammar) {
        grammar.extends.forEach {
            val exg = it.resolved ?: error("Grammar Reference '${it.reference.asString(".")}' is not resolved.")
            val g2n = _map[exg.qualifiedName]
            _map[exg.qualifiedName] = g2n ?: error("Grammar2Namespaces not created for '${exg.qualifiedName.value}'.")
        }
        //FIXME: fixe recursion of embedded grammars here
        grammar.allResolvedEmbeddedGrammars.forEach { ebg ->
            val g2n = _map[ebg.qualifiedName] ?: error("Grammar2Namespaces not created for '${ebg.qualifiedName.value}'.")
            _map[ebg.qualifiedName] = g2n
        }
    }

    fun build(): AsmTransformDomain {
        val unsortedGrammars = mutableSetOf<Grammar>()
        grammarDomain.allDefinitions.forEach {
            unsortedGrammars.addAll(it.allExtendsResolved)
            unsortedGrammars.addAll(it.allResolvedEmbeddedGrammars)
            unsortedGrammars.add(it)
        }
        val sortedGrammars = unsortedGrammars.topologicalSort { g1, g2 ->
            when {
                // cannot have an 'extends' loop in grammars
                g1.allExtendsResolved.contains(g2) -> 1
                g2.allExtendsResolved.contains(g1) -> -1
                else -> when {
                    // can have an embedded grammar loop, but sort with the best effort
                    g1.allResolvedEmbeddedGrammars.contains(g2) && g2.allResolvedEmbeddedGrammars.contains(g1) -> 0
                    g1.allResolvedEmbeddedGrammars.contains(g2) -> 1
                    g2.allResolvedEmbeddedGrammars.contains(g1) -> -1
                    else -> 0
                }
            }
        }
        val g2ns = sortedGrammars.map { createGrammar2Namespaces(it) }
        g2ns.forEach { resolveReferencedGrammars(it.grammar) }

        typesDomain.addNamespace(StdLibDefault)
        g2ns.forEach { it.buildNamespace(it.grammar.qualifiedName) }
        typesDomain.resolveImports()

        g2ns.forEach { it.buildTransformNamespace(it.grammar) }
        val g2ts = g2ns.map { it.build() }
        g2ts.forEach { it.buildTypesForRules() }
        g2ts.forEach { it.build() }
        // all types and their supertypes now exist: the type arguments that are a join
        g2ts.forEach { it.completeJoinTypeArguments() }
        // DP49: the generated rules of '||' choices, made from the finished rules of their alternatives
        g2ts.forEach { it.finishAmbiguousRules() }
        // M6: supplied data types are used as written, the generated rules are checked against them
        g2ts.forEach { it.checkSuppliedDataTypes() }
        // all types now exist: a generated property whose type cannot hold an object with identity is not 'cmp' (TP4)
        finaliseBuilderComposite(typesDomain)
        pullUpCommonProperties(g2ts.flatMap { it.choiceSupertypes })
        addCompatibleOverrideSupertypes(g2ts.flatMap { it.overrideSupertypeCandidates })
        _g2ts = g2ts
        return transDomain
    }

    private var _g2ts: List<Grammar2TransformRuleSet> = emptyList()

    /** DP29a: after [build], the appends whose alternatives are all below the inherited data type (none nullable) */
    fun appendsKeepingType(): Set<Pair<QualifiedName, GrammarRuleName>> = _g2ts.flatMap { it.appendTypings }
        .filter { at ->
            val t = at.inheritedType
            null != t && at.nullable.not() && at.valueTypes.isNotEmpty() && at.valueTypes.all { vt ->
                val dt = vt.resolvedDefinitionOrNull as? DataType
                null != dt && (dt == t || dt.allSuperTypes.any { it.resolvedDefinitionOrNull == t })
            }
        }.map { it.rule }.toSet()

}

/**
 * EP22 (strong typing): the supertype made for a grammar choice declares the properties that all its alternatives have
 * (same name, same type, same characteristics), e.g. for 'ext = sub | sub2' the type Ext gets 'id' if Sub and Sub2 both have it.
 * A property that is nullable in only some alternatives is pulled up nullable and read-only (val), see 'Types generated from a grammar' in the types documentation.
 * Repeated until nothing changes, so a choice whose alternatives are choices also gets them.
 */
private fun pullUpCommonProperties(choiceSupertypes: List<DataType>) {
    var changed = true
    while (changed) {
        changed = false
        for (dt in choiceSupertypes) {
            val subs = dt.subtypes.mapNotNull { it.resolvedDefinitionOrNull as? StructuredType }
            if (subs.isEmpty() || subs.size != dt.subtypes.size) continue
            val first = subs.first()
            for (pd in first.allProperty) {
                val pn = pd.name
                if (null != dt.findAllPropertyOrNull(pn)) continue
                // the same type, except that it may be nullable in some alternatives (then it is nullable in the supertype)
                val sig = pd.typeInstance.signature(null, 0).removeSuffix("?")
                val others = subs.map { it.findAllPropertyOrNull(pn) }
                val all = others.all { o -> null != o && o.typeInstance.signature(null, 0).removeSuffix("?") == sig && o.characteristics == pd.characteristics }
                if (all) {
                    val nullable = others.any { it!!.typeInstance.isNullable }
                    val ti = when {
                        nullable && pd.typeInstance.isNullable.not() -> pd.typeInstance.resolvedDefinition.type(pd.typeInstance.typeArguments, true)
                        else -> pd.typeInstance
                    }
                    // (David 26 Dec 2026) var only if every alternative has it with the identical type, otherwise val:
                    // a var makes the type invariant (Q5), so a subtype could not redefine 'Expression?' as 'Expression'
                    val identical = others.all { it!!.typeInstance.isNullable == pd.typeInstance.isNullable }
                    val characteristics = when {
                        identical -> pd.characteristics
                        else -> pd.characteristics - PropertyCharacteristic.READ_WRITE + PropertyCharacteristic.READ_ONLY
                    }
                    val pulledUp = dt.appendPropertyStored(pn, ti, characteristics)
                    // derived from the grammar if the properties of the alternatives are (EP36)
                    if (others.all { "true" == it!!.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR] }) {
                        (pulledUp as? PropertyDeclarationAbstract)?.metaInfo?.set(META_INFO_DERIVED_FROM_GRAMMAR, "true")
                    }
                    changed = true
                }
            }
        }
    }
}

/**
 * (David 26 Dec 2026) the type of a replacing override is a subtype of the overridden rule's type only if it is compatible with it:
 * it has every property of that type, with a conforming type (the same type if the inherited property is var), see 'Redefined properties'
 * in the types documentation. Otherwise it would inherit properties its objects never get; it is then not a subtype, and the rules that use
 * the overridden rule already have their own types in the overriding grammar (EP30/EP31 b).
 * Repeated until nothing changes, as a new supertype can make a property type conform.
 */
private fun addCompatibleOverrideSupertypes(candidates: List<Pair<DataType, DataType>>) {
    fun compatible(sub: DataType, overridden: DataType): Boolean = overridden.allProperty.all { op ->
        val sp = sub.findAllPropertyOrNull(op.name)
        null != sp && sp.typeInstance.conformsTo(op.typeInstance) && (op.isReadWrite.not() || op.typeInstance.conformsTo(sp.typeInstance))
    }
    val remaining = candidates.distinct().toMutableList()
    var changed = true
    while (changed) {
        changed = false
        val iter = remaining.iterator()
        while (iter.hasNext()) {
            val (sub, overridden) = iter.next()
            when {
                sub.supertypes.any { it.resolvedDefinition == overridden } -> iter.remove()
                compatible(sub, overridden) -> {
                    sub.addSupertype(overridden.namespace.createTypeInstance(null, overridden.qualifiedName))
                    overridden.addSubtype(sub.type())
                    iter.remove()
                    changed = true
                }
            }
        }
    }
}

internal class Grammar2Namespaces(
    val issues: IssueHolder,
    val typesDomain: TypesDomain,
    val transDomain: AsmTransformDomain,
    val grammar: Grammar,
    val grm2Ns: Map<QualifiedName, Grammar2Namespaces>,
    val configuration: Grammar2TypesDomainMapping?,
    val keepInheritedType: Set<Pair<QualifiedName, GrammarRuleName>> = emptySet(),
    val grammarLocationMap: LocationMap? = null
) {
    var tpNs: GrammarTypesNamespace? = null
    var trNs: AsmTransformNamespace? = null
    var g2rs: Grammar2TransformRuleSet? = null

    fun buildNamespace(qualifiedName: QualifiedName) =
        GrammarTypesNamespaceSimple.findOrCreateGrammarNamespace(typesDomain, qualifiedName).also { gns ->
            grammar.allExtendsResolved.map {
                it.qualifiedName.asImport
            }.forEach {
                gns.addImport(it)
            }
            grammar.allResolvedEmbeddedGrammars.map {
                it.qualifiedName.asImport
            }.forEach {
                gns.addImport(it)
            }
        }

    fun buildTransformNamespace(grammar: Grammar): AsmTransformNamespace {
        val nsImports = grammar.extendsResolved.filterNot { it.namespace == grammar.namespace }.map { it.namespace.qualifiedName.asImport }
        return transDomain.findNamespaceOrCreate(grammar.namespace.qualifiedName, nsImports)
    }

    fun build(): Grammar2TransformRuleSet {
        val gnsqn = grammar.namespace.qualifiedName
        val gqn = grammar.qualifiedName
        tpNs = typesDomain.findNamespaceOrNull(gqn) as GrammarTypesNamespace
        trNs = transDomain.findNamespaceOrNull(gnsqn) as AsmTransformNamespace?
            ?: error("Trans namespace '${gnsqn}' is not created.")

        g2rs = Grammar2TransformRuleSet(issues, typesDomain, transDomain, tpNs!!, trNs!!, grammar, grm2Ns, configuration, keepInheritedType, grammarLocationMap)
        return g2rs!!
    }

    private fun findOrCreateGrammarNamespace(qualifiedName: QualifiedName) =
        GrammarTypesNamespaceSimple.findOrCreateGrammarNamespace(typesDomain, qualifiedName)

}

internal class Grammar2TransformRuleSet(
    val issues: IssueHolder,
    val typesDomain: TypesDomain,
    val transDomain: AsmTransformDomain,
    val grammarTypeNamespace: GrammarTypesNamespace,
    val transformNamespace: AsmTransformNamespace,
    val grammar: Grammar,
    val grm2Ns: Map<QualifiedName, Grammar2Namespaces>,
    val configuration: Grammar2TypesDomainMapping?,
    /** DP29a: the appends (grammar, rule) that keep the inherited rule's data type */
    val keepInheritedType: Set<Pair<QualifiedName, GrammarRuleName>> = emptySet(),
    /** where the grammar rules were written, if known */
    val grammarLocationMap: LocationMap? = null
) {

    /** DP29a: how an append was typed: the inherited data type (null if not a data type), the value types of the alternatives */
    class AppendTyping(val rule: Pair<QualifiedName, GrammarRuleName>, val inheritedType: DataType?, val valueTypes: List<TypeInstance>, val nullable: Boolean)

    val appendTypings = mutableListOf<AppendTyping>()

    /**
     * DP29a: the inherited rule of an append that keeps the inherited rule's type (in [keepInheritedType]), null otherwise;
     * the rules that use the append then resolve as if they used the inherited rule (no EP30/EP31 cascade)
     */
    private fun keptAppendBaseOrNull(rule: GrammarRule): GrammarRule? = when {
        rule is OverrideRule && rule.overrideKind == OverrideKind.APPEND_ALTERNATIVE && Pair(rule.grammar.qualifiedName, rule.name) in keepInheritedType ->
            rule.grammar.findInheritedResolvedGrammarRuleList(rule.name).singleOrNull()

        else -> null
    }

    /** DP29a: the rule an append that keeps its type stands for, following appends on appends (the rule itself if not such an append) */
    private fun keptAppendOriginOrSelf(rule: GrammarRule): GrammarRule {
        var r = rule
        while (true) r = keptAppendBaseOrNull(r) ?: return r
    }

    companion object {
        val defaultConfiguration = TypesDomainFromGrammarConfigurationDefault()

        /** the field of the tuple holding the value of a reading, and the lambda variable, in the generated rule of an '||' choice (DP49) */
        private const val READING_VALUE = "v"
        private const val READING_VARIABLE = "x"

        val UNNAMED_PRIMITIVE_PROPERTY_NAME = PropertyName("\$value")
        val UNNAMED_LIST_PROPERTY_NAME = PropertyName("\$list")
        val UNNAMED_TUPLE_PROPERTY_NAME = PropertyName("\$tuple")
        val UNNAMED_GROUP_PROPERTY_NAME = PropertyName("\$group")
        val UNNAMED_CHOICE_PROPERTY_NAME = PropertyName("\$choice")


        fun TypeInstance.toNoActionTrRule() = this.let { t -> asmTransformationRule(t, RootExpressionDefault.NOTHING) }
        fun TypeInstance.toLeafAsStringTrRule() = this.let { t ->
            asmTransformationRule(t, RootExpressionDefault.SELF)//("leaf"))
        }

        fun TypeInstance.toListTrRule() = this.let { t -> asmTransformationRule(t, RootExpressionDefault("children")) }
        fun TypeInstance.toSListItemsTrRule() =
            this.let { t -> asmTransformationRule(t, NavigationExpressionDefault(RootExpressionDefault("children"), listOf(PropertyCallDefault("items")))) }

        fun TypeInstance.toSubtypeTrRule() = this.let { t -> asmTransformationRule(t, EXPRESSION_CHILD(0)) }
        fun EXPRESSION_CHILD(childIndex: Int) = NavigationExpressionDefault(
            start = RootExpressionDefault("child"),
            parts = listOf(IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, childIndex.toLong()))))
        )

        fun EXPRESSION_CHILD_i_prop(childIndex: Int, pName: PropertyName) = NavigationExpressionDefault(
            start = RootExpressionDefault("child"),
            parts = listOf(
                IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, childIndex.toLong()))),
                PropertyCallDefault(pName.value)
            )
        )

        val EXPRESSION_CHILDREN = RootExpressionDefault("children")

        private fun List<AsmTransformationRule>.allOfType(typeDecl: TypeDefinition) = this.all { it.resolvedType.resolvedDefinition == typeDecl }
        private fun List<AsmTransformationRule>.allOfTypeIs(klass: KClass<*>) = this.all { klass.isInstance(it.resolvedType.resolvedDefinition) }
        // tuple types match when they are equal (same named, typed fields, in any order), see TupleTypeInstanceSimple.equals
        private fun List<AsmTransformationRule>.allTrTupleTypesMatch() = 1 == this.map { tr -> tr.resolvedType }.toSet().size
        private fun List<TypeInstance>.allTupleTypesMatch() = 1 == this.toSet().size
    }

    private var _transformRuleSet: AsmTransformRuleSet? = null
    private val _uniquePropertyNames = mutableMapOf<Pair<StructuredType, PropertyName>, Int>()
    private val _grRuleNameToType = mutableMapOf<GrammarRuleName, TypeInstance>()
    private val _grRuleItemToType = mutableMapOf<RuleItem, TypeInstance>()

    /**
     * the tuple types of concatenations whose fields are still being made: a choice that refers to one through a recursive rule
     * (e.g. 'e = ... | instate ; instate = e 'is' e | ...') sees it with no fields yet, which does not mean it has none
     */
    private val _tuplesInProgress = mutableListOf<TypeInstance>()
    private fun TypeInstance.isTupleInProgress() = _tuplesInProgress.any { it === this }

    /**
     * the distinct alternatives for a union: a tuple whose fields are still being made is kept as it is, by identity,
     * since it equals every other such tuple until its fields are known (two recursive alternatives such as
     * 'F = D '(' P ')' | D '(' I? ')'' would otherwise become one, losing the second)
     */
    private fun List<TypeInstance>.distinctAlternatives(): List<TypeInstance> {
        val res = mutableListOf<TypeInstance>()
        for (t in this) {
            val keep = when {
                t.isTupleInProgress() -> res.none { it === t }
                else -> res.none { it.isTupleInProgress().not() && it == t }
            }
            if (keep) res.add(t)
        }
        return res
    }
    private val _grRuleNameToTrRule = mutableMapOf<GrammarRuleName, AsmTransformationRule>()

    /** the data types made as the supertype of the alternatives of a grammar choice (EP22) */
    val choiceSupertypes = mutableListOf<DataType>()

    /**
     * (subtype, overridden type) for a replacing override: the type of the override (or, for a union, each alternative owned by this grammar)
     * becomes a subtype of the overridden rule's type only if it is compatible with it, see [addCompatibleOverrideSupertypes]
     */
    val overrideSupertypeCandidates = mutableListOf<Pair<DataType, DataType>>()

    /**
     * type arguments that are the join (the normalised union, see UnionTypes.join) of other types: the element type of a separated list
     * and of a choice of lists. The join depends on supertypes that later rules may add (e.g. a choice rule),
     * so each is given Any until all types of all grammars exist, then set by [completeJoinTypeArguments]
     */
    private val _joinTypeArguments = mutableListOf<() -> Unit>()

    /** the type argument at [index] of [typeArgs] (given Any until then) becomes the join of [types] once all types exist */
    private fun joinTypeArgumentLater(typeArgs: MutableList<TypeArgument>, index: Int, types: () -> List<TypeInstance>) {
        while (typeArgs.size <= index) typeArgs.add(StdLibDefault.AnyType.asTypeArgument)
        typeArgs[index] = StdLibDefault.AnyType.asTypeArgument
        _joinTypeArguments.add {
            val ts = types()
            val j = joinOf(ts)
            typeArgs[index] = when {
                // C5a: recursion is guarded only through a name; a join that contains the very type it is an argument of
                // (e.g. 'expr = root | mul ; mul = [expr / '*']2+', whose element type is 'Expr | String' with Expr containing the list)
                // is given a (generated) name, else it would be an anonymous union containing itself
                j is UnionTypeInstance && ts.any { reachesTypeArguments(it, typeArgs) } -> namedJoin(ts).asTypeArgument
                else -> j.asTypeArgument
            }
        }
    }

    /** whether [type], through its type arguments and the alternatives of unions, contains a type whose type argument list is [typeArgs] */
    private fun reachesTypeArguments(type: TypeInstance, typeArgs: List<TypeArgument>): Boolean {
        val visitedDefs = mutableSetOf<TypeDefinition>()
        val visited = mutableListOf<TypeInstance>()
        fun reaches(t: TypeInstance): Boolean {
            if (visited.any { it === t }) return false
            visited.add(t)
            if (t.typeArguments === typeArgs) return true
            if (t.typeArguments.any { reaches(it.type) }) return true
            if (t is UnionTypeInstance) return t.writtenAlternatives.any { reaches(it) }
            val def = t.resolvedDefinitionOrNull
            return def is UnionType && visitedDefs.add(def) && def.alternatives.any { reaches(it) }
        }
        return reaches(type)
    }

    /** a named union of [types], e.g. 'union Expr$1 = Expr | String', for a join that is recursive (see [joinTypeArgumentLater]) */
    private fun namedJoin(types: List<TypeInstance>): TypeInstance {
        val alternatives = types.map { UnionTypes.withNullability(it, false) }.distinct()
        val base = alternatives.firstOrNull { it.resolvedDefinitionOrNull is UnionType }?.typeName?.value ?: "Join"
        var n = 1
        while (true) {
            val name = SimpleName("$base\$$n")
            val found = grammarTypeNamespace.findOwnedTypeOrNull(name)
            when {
                null == found -> break
                found is UnionType && found.alternatives == alternatives -> break
                else -> n++
            }
        }
        val ut = grammarTypeNamespace.findOwnedUnionTypeOrCreate(SimpleName("$base\$$n")) { u -> alternatives.forEach { u.addAlternative(it) } }
        return UnionTypes.withNullability(ut.type(), types.any { it.isNullable })
    }

    /**
     * the join of [types]: their normalised union (DP1a), which never merges collections of the same kind;
     * where a list type is merged (a choice of lists) the generator does it itself, see [typeForChoiceOfLists]
     */
    private fun joinOf(types: List<TypeInstance>): TypeInstance = when {
        types.isEmpty() -> StdLibDefault.AnyType
        else -> UnionTypes.unionOf(grammarTypeNamespace, types)
    }

    /** in the order they were made, so a join of types that are themselves joins (nested lists) sees them complete */
    fun completeJoinTypeArguments() {
        _joinTypeArguments.forEach { it.invoke() }
        _joinTypeArguments.clear()
    }

    /** a separated list is ListSeparated<E, I, S>, I the item type, S the separator type, E (of the elements, items and separators) their join */
    private fun setListSeparatedTypeArguments(typeArgs: MutableList<TypeArgument>, itemType: TypeInstance, separatorType: TypeInstance) {
        typeArgs.clear()
        joinTypeArgumentLater(typeArgs, 0) { listOf(itemType, separatorType) }
        typeArgs.add(itemType.asTypeArgument)
        typeArgs.add(separatorType.asTypeArgument)
    }

    private val TypeInstance.isListOrListSeparated get() = resolvedDefinitionOrNull.let { it == StdLibDefault.List || it == StdLibDefault.ListSeparated }

    /**
     * a choice whose alternatives are all lists (simple or separated) is typed by the join of the alternatives' types:
     * all separated lists give ListSeparated<join of E, join of I, join of S>, otherwise a List of the join of the element types
     */
    private fun typeForChoiceOfLists(listTypes: List<TypeInstance>): TypeInstance {
        fun argsAt(i: Int) = listTypes.map { it.typeArguments.getOrNull(i)?.type ?: StdLibDefault.AnyType }
        val typeArgs = mutableListOf<TypeArgument>()
        return when {
            listTypes.all { it.resolvedDefinitionOrNull == StdLibDefault.ListSeparated } -> {
                (0..2).forEach { i -> joinTypeArgumentLater(typeArgs, i) { argsAt(i) } }
                StdLibDefault.ListSeparated.type(typeArgs)
            }

            else -> {
                joinTypeArgumentLater(typeArgs, 0) { argsAt(0) }
                StdLibDefault.List.type(typeArgs)
            }
        }
    }

    /**
     * EP30/EP31 (b) (David 2026-12-03): inherited rules whose type is derived again in this grammar, because a rule they use
     * (directly or through other rules) is overridden here, so their types (owned by this grammar's types namespace) use the overriding types
     */
    private val _retypedInherited = mutableSetOf<GrammarRule>()
    private val _ownerCache = mutableMapOf<GrammarRule, Grammar2TransformRuleSet>()

    /** the rules (by name) reachable from the rhs of 'rule', each as resolved in 'context' (not following embedded grammars) */
    private fun reachableResolved(rule: GrammarRule, context: Grammar): Map<GrammarRuleName, GrammarRule> {
        val result = mutableMapOf<GrammarRuleName, GrammarRule>()
        val todo = ArrayDeque(listOf(rule))
        while (todo.isNotEmpty()) {
            val r = todo.removeFirst()
            for (nt in r.rhs.allNonTerminal) {
                val ref = nt.referencedRuleOrNull(context)?.let { keptAppendOriginOrSelf(it) } ?: continue
                if (result.containsKey(ref.name).not()) {
                    result[ref.name] = ref
                    todo.addLast(ref)
                }
            }
        }
        return result
    }

    private fun sameResolution(a: Map<GrammarRuleName, GrammarRule>, b: Map<GrammarRuleName, GrammarRule>) =
        a.size == b.size && a.all { (n, r) -> b[n] === r }

    /**
     * the rule set whose types namespace owns the type of 'rule' (as used in this grammar): this one for a rule of this grammar,
     * or an inherited rule that uses a rule overridden here (EP30/EP31 b); otherwise the grammar that defines the rule,
     * or an extended grammar that already derived it again with the same resolution of the rules it uses
     */
    // TODO #73: copies of the same rule in several extending grammars cannot share declarations (references, is/as)
    internal fun ownerFor(rule: GrammarRule): Grammar2TransformRuleSet = when {
        rule.grammar.qualifiedName == this.grammar.qualifiedName -> this
        _retypedInherited.any { it === rule } -> this
        else -> _ownerCache.getOrPut(rule) {
            val here = reachableResolved(rule, this.grammar)
            val defining = grm2Ns[rule.grammar.qualifiedName]?.g2rs
                ?: error("Grammar2TransformRuleSet not created for '${rule.grammar.qualifiedName.value}'.")
            when {
                sameResolution(reachableResolved(rule, rule.grammar), here) -> defining
                else -> this.grammar.allExtendsResolved
                    .mapNotNull { grm2Ns[it.qualifiedName]?.g2rs }
                    .firstOrNull { p -> p._retypedInherited.any { it === rule } && sameResolution(reachableResolved(rule, p.grammar), here) }
                    ?: this.also { _retypedInherited.add(rule) }
            }
        }
    }
    private val _grRuleItemToTrRule = mutableMapOf<RuleItem, AsmTransformationRule>()

    // owning grammar rule name -> next integer to use
    private val _unnamedUnionNames = mutableMapOf<GrammarRuleName, Int>()

    /**
     * builds a DataType for each non-leaf rule
     * uses String for leaf rules
     */
    fun buildTypesForRules() {
        // DP30a: a rule used only inside leaves has no type
        val nonSkipRules = grammar.resolvedGrammarRule.filter { it.isSkip.not() && it.name !in grammar.allResolvedTextOnlyRuleName }
        for (gr in nonSkipRules) {
            val tt = typeForRhs(gr, gr.rhs)
            _grRuleNameToType[gr.name] = tt
        }
        // inherited rules that use a rule overridden here (EP30/EP31 b), also those not reached from this grammar's own rules
        val inherited = grammar.allResolvedGrammarRule.filter {
            it.isSkip.not() && it.isLeaf.not() && it.grammar.qualifiedName != grammar.qualifiedName && it.name !in grammar.allResolvedTextOnlyRuleName
        }
        for (gr in inherited) {
            if (ownerFor(gr) === this && null == _grRuleNameToType[gr.name]) {
                _grRuleNameToType[gr.name] = typeForRhs(gr, gr.rhs)
            }
        }
    }

    fun build(): AsmTransformRuleSet {
        //val nonSkipRules = grammar.allResolvedGrammarRule.filter { it.isSkip.not() }
        val nonSkipRules = grammar.resolvedGrammarRule.filter { it.isSkip.not() && it.name !in grammar.allResolvedTextOnlyRuleName }
        for (gr in nonSkipRules) {
            createOrFindTrRuleForGrammarRule(gr)
        }
        for (gr in _retypedInherited.toList()) {
            createOrFindTrRuleForGrammarRule(gr)
        }
        val trRules = mutableListOf<AsmTransformationRule>()
        // TODO: why iterate here?...just add to transformModel & namespace when first created !
        this._grRuleNameToTrRule.entries.forEach {
            val key = it.key
            val value = it.value
            trRules.add(value)
            (grammarTypeNamespace as GrammarTypesNamespaceSimple).allRuleNameToType[key] = value.resolvedType
        }
        val extends = grammar.extends.map {
            val rqn = it.resolved?.qualifiedName ?: error("Should already be resolved")
            val trs = grm2Ns[rqn]?.g2rs?._transformRuleSet ?: error("Extended TransformRuleSet not built!")
            DefinitionReferenceDefault<AsmTransformRuleSet>(this.transformNamespace, it.reference).also { it.resolved = trs }
        }
        _transformRuleSet = AsmTransformRuleSetDefault(
            namespace = transformNamespace,
            name = grammar.name,
            _rules = trRules,
            argExtends = extends,
        ) //TODO: options
        // import types from type-namespace for each grammar
        val typeImports = grammar.extends.map { it.resolved!!.qualifiedName.asImport } + grammar.qualifiedName.asImport
        typeImports.forEach { _transformRuleSet!!.addImportType(it) }
        return _transformRuleSet!!
    }

    fun findTypeForRuleName(ruleName: GrammarRuleName) =
        this._grRuleNameToType[ruleName]

    /**
     * DP27: the inherited rule whose body the hidden rule 'R$base' holds, when 'gr' is such a hidden rule and the inherited rule keeps
     * the type of the grammar that owns it (it uses no rule retyped here); null otherwise
     */
    private fun inheritedRuleOfHiddenBaseOrNull(gr: GrammarRule): GrammarRule? {
        val appender = gr.grammar.grammarRule.filterIsInstance<OverrideRuleDefault>()
            .firstOrNull { it.hiddenBaseRuleOrNull === gr } ?: return null
        val base = gr.grammar.findInheritedResolvedGrammarRuleList(appender.name).singleOrNull() ?: return null
        return base.takeIf { ownerFor(it) !== this }
    }

    fun typeForRhs(gr: GrammarRule, rhs: RuleItem): TypeInstance {
        if (gr is OverrideRule && gr.overrideKind == OverrideKind.SUBSTITUTION) {
            substitutedRuleTypeOrNull(gr)?.let { _grRuleNameToType[gr.name] = it; return it }
        }
        // DP29a: an append that keeps the inherited rule's type
        keptAppendBaseOrNull(gr)?.let { base ->
            val owner = ownerFor(base)
            if (owner !== this) {
                val t = owner.typeForRhs(base, base.rhs)
                _grRuleNameToType[gr.name] = t
                return t
            }
        }
        // DP27: 'R$base' has the type of the inherited rule R
        inheritedRuleOfHiddenBaseOrNull(gr)?.let { base ->
            val t = ownerFor(base).typeForRhs(base, base.rhs)
            _grRuleNameToType[gr.name] = t
            return t
        }
        val type = when (rhs) {
            is EmptyRule -> createOrFindDefaultTypeForRule(gr)
            is Terminal -> createOrFindDefaultTypeForRule(gr)
            is NonTerminal -> createOrFindDefaultTypeForRule(gr)
            // rule types (David 30 December 2026): a rule of one embedded item has the type of that item, no data type of its own
            is Embedded -> handOnRuleTypeOrNull(gr, rhs) ?: createOrFindDefaultTypeForRule(gr)
            is Concatenation -> createOrFindDefaultTypeForRule(gr)
            // Q14, DP49: an '||' rule gives all its readings, Ambiguity<T> with T the type the same choice written with '|' has
            is ChoiceAmbiguous -> ambiguityOf(typeForRhsChoice(rhs, gr))
            is Choice -> typeForRhsChoice(rhs, gr)
            // rule types (David 30 December 2026): an optional rule has the type of its item made nullable, no data type of its own
            is OptionalItem -> handOnRuleTypeOrNull(gr, rhs) ?: createOrFindDefaultTypeForRule(gr)
            // A33: a rule that is a list has the list as its value, no data type of its own
            is ListOfItems -> listRuleTypeOrNull(gr, rhs) ?: createOrFindDefaultTypeForRule(gr)
            is Group -> createOrFindDefaultTypeForRule(gr) //TODO: needs bespoke method
            else -> error("Internal error, unhandled subtype of rule '${gr.name}'.rhs '${rhs::class.simpleName}' when creating TypeNamespace from grammar '${grammar.qualifiedName}'")
        }
        _grRuleNameToType[gr.name] = type
        return type
    }

    /**
     * A33: the type of a (non-leaf) rule whose right-hand side is a list, 'Xs = X*' is List<X> (no data type Xs), also 'Z = 'z'+' is List<String>;
     * null when the items give no value (e.g. '('a' 'b')*'), then the rule keeps a data type with no properties.
     * Only for rules that create their own type (normal rules and replacing overrides).
     */
    /**
     * rule types (David 30 December 2026, Part IV): an optional rule 's = x?' and a rule of one embedded item 's = G::x'
     * only hand a value on, so, like a list rule, they have the type of that value and no data type of their own;
     * null for a leaf rule and for an override that is not a replace (those are typed as before)
     */
    private fun handOnRuleTypeOrNull(gr: GrammarRule, rhs: RuleItem): TypeInstance? {
        if (gr.isLeaf || (gr is OverrideRule && gr.overrideKind != OverrideKind.REPLACE)) return null
        return typeForRuleItem(rhs, false)
    }

    /** whether the type of rule [gr] is one it hands on (see handOnRuleTypeOrNull), not a data type of its own */
    internal fun isHandOnRule(gr: GrammarRule): Boolean = when (gr.rhs) {
        is Embedded, is OptionalItem -> !(gr.isLeaf || (gr is OverrideRule && gr.overrideKind != OverrideKind.REPLACE))
        else -> false
    }

    private fun listRuleTypeOrNull(gr: GrammarRule, rhs: ListOfItems): TypeInstance? {
        if (gr.isLeaf || (gr is OverrideRule && gr.overrideKind != OverrideKind.REPLACE)) return null
        val t = typeForRuleItem(rhs, false)
        return when {
            t.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition -> null
            t.typeArguments.any { it.type.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition } -> null
            else -> t
        }
    }

    /**
     * the name of the type of rule [gr]: from the configuration, else [default]; for the hidden rule 'r$base' of an append (DP39)
     * 'RBase' (UpperCamelCase of 'r' followed by 'Base'), numbered 'RBase2', ... when a rule of the grammar or a type of the namespace has that name
     */
    private fun typeNameForRule(gr: GrammarRule, default: () -> SimpleName): SimpleName = when {
        OverrideRuleDefault.isHiddenBaseRule(gr) -> _hiddenBaseTypeNames.getOrPut(gr) {
            val stem = gr.name.value.removeSuffix("\$base").capitalise + "Base"
            val taken = grammar.allResolvedGrammarRule.filterNot { OverrideRuleDefault.isHiddenBaseRule(it) }
                .map { (this.configuration?.typeNameFor(it) ?: SimpleName(it.name.value.capitalise)).value }.toSet() +
                    _hiddenBaseTypeNames.values.map { it.value }
            val name = generateSequence(1) { it + 1 }.map { n -> if (1 == n) stem else "$stem$n" }
                .first { it !in taken && null == grammarTypeNamespace.findOwnedTypeOrNull(SimpleName(it)) }
            SimpleName(name)
        }

        else -> this.configuration?.typeNameFor(gr) ?: default()
    }

    private val _hiddenBaseTypeNames = mutableMapOf<GrammarRule, SimpleName>()

    /**
     * create/find a DataType for non-leaf rule
     * uses String for leaf rules
     */
    private fun createOrFindDefaultTypeForRule(gr: GrammarRule): TypeInstance {
        val existing = findTypeForRuleName(gr.name)
        return if(null==existing) {
            val tn = typeNameForRule(gr) { SimpleName(gr.name.value) }
            when {
                gr.isLeaf -> StdLibDefault.String
                gr is NormalRule -> ownedDataTypeForRule(tn, gr)
                gr is OverrideRule -> when (gr.overrideKind) {
                    // C13a: an append is typed as the new choice, like a replace (a subtype of the inherited type only if compatible)
                    OverrideKind.APPEND_ALTERNATIVE -> ownedDataTypeForRule(tn, gr)
                    OverrideKind.REPLACE -> ownedDataTypeForRule(tn, gr)
                    OverrideKind.SUBSTITUTION -> substitutedRuleTypeOrNull(gr)
                        ?: grammarTypeNamespace.findVisibleTypeByPossiblyQualifiedNameOrNull(tn)?.type()
                        ?: error("Type for override (substitution) rule '${gr.qualifiedName}' not found")
                }

                else -> error("Subtype of GrammarRule '${gr::class.simpleName}' not supported")
            }
        } else {
            existing
        }
    }

    /**
     * the data type named [tn] for the rule [gr]: the one already in the namespace (e.g. declared in a types definition) or a new one.
     * Part IV section F (David 29 Dec 2026): a type of another kind with that name (interface, union, value or singleton type, e.g. from a
     * types definition) is not an error of that type, nor of the grammar rule: the generated transformation rule 'gr: T() { .. }' creates an
     * object of a type that is not a data type, the same error as for a written rule (ATR-024), located at the grammar rule [gr].
     * So that the rest can still be built, the rule then gets a data type with the next free numbered name.
     */
    private fun ownedDataTypeForRule(tn: SimpleName, gr: GrammarRule): TypeInstance {
        val found = grammarTypeNamespace.findOwnedTypeOrNull(tn)
        return when {
            null == found -> grammarTypeNamespace.createOwnedDataTypeNamed(tn).type()
            found is DataType -> {
                // M6: a supplied type, used exactly as written, the generated rule is checked against it
                _suppliedTypeRule[found] = gr
                found.type()
            }
            else -> {
                val kind = when (found) {
                    is InterfaceType -> "it is an interface"
                    else -> "it is not a data type"
                }
                issues.error(
                    grammarLocationMap?.get(gr), AsmTransformIssues.ATR_024_CANNOT_CREATE.code,
                    "Cannot create an object of '${found.qualifiedName.value}' (in the transformation rule generated for grammar rule '${gr.name.value}' of grammar '${gr.grammar.qualifiedName.value}'): $kind",
                    AsmTransformIssues.generatedRuleCannotCreateHint(gr.name.value, tn.value)
                )
                var n = 2
                while (null != grammarTypeNamespace.findOwnedTypeOrNull(SimpleName("${tn.value}$n"))) n++
                grammarTypeNamespace.createOwnedDataTypeNamed(SimpleName("${tn.value}$n")).type()
            }
        }
    }

    /**
     * M6 (David 29 Dec 2026, Part IV 'A supplied data type with a generated rule's name'): the supplied (given) data types used as the types
     * of grammar rules, with their rule; given types are never altered, generated properties they lack are not added
     */
    private val _suppliedTypeRule = mutableMapOf<DataType, GrammarRule>()

    private fun suppliedTypeIssue(gr: GrammarRule, code: LanguageIssueDefinition, message: String) {
        issues.error(grammarLocationMap?.get(gr), code.code, message, AsmTransformIssues.generatedRuleSuppliedTypeHint(gr.name.value))
    }

    /**
     * M6: for a supplied data type [et] (the type of rule gr), the property [name] the generated rule sets must be declared, and the generated
     * value type [type] must conform to it; otherwise an error about the generated rule, and the property is not set (null). Null if [et] is not supplied.
     */
    private fun suppliedPropertyOrError(et: StructuredType, name: PropertyName, type: TypeInstance): Pair<Boolean, PropertyDeclaration?>? {
        val gr = _suppliedTypeRule[et as? DataType ?: return null] ?: return null
        val pd = et.findAllPropertyOrNull(name)
        return when {
            null == pd -> {
                suppliedTypeIssue(
                    gr, AsmTransformIssues.ATR_013_PROPERTY_NOT_FOUND,
                    "Type '${et.qualifiedName.value}' has no property '${name.value}' (set by the transformation rule generated for grammar rule '${gr.name.value}'), a supplied type is not changed"
                )
                Pair(false, null)
            }
            // an unresolved property type is a problem of the types definition
            null == pd.typeInstance.resolvedDefinitionOrNull -> Pair(true, pd)
            // EP27: a written name stored in a 'ref' property is an unresolved reference
            pd.isReference && type.conformsTo(StdLibDefault.String.nullable()) -> Pair(true, pd)
            pd.isReference && type.isListOrListSeparated -> Pair(true, pd)
            type.conformsTo(pd.typeInstance).not() -> {
                suppliedTypeIssue(
                    gr, AsmTransformIssues.ATR_014_VALUE_TYPE,
                    "Property '${name.value}' of supplied type '${et.qualifiedName.value}' has type '${pd.typeInstance.signature(null, 0)}' but the transformation rule generated for grammar rule '${gr.name.value}' gives it a value of type '${type.signature(null, 0)}'"
                )
                Pair(false, pd)
            }
            else -> Pair(true, pd)
        }
    }

    /**
     * M6: a supplied data type whose constructors all need a parameter (without a default) that the generated rule does not give
     * (it gives none, only properties) cannot be created by it
     */
    fun checkSuppliedDataTypes() {
        for ((dt, gr) in _suppliedTypeRule) {
            val ctors = dt.constructors
            if (ctors.isEmpty()) continue
            val tr = _grRuleNameToTrRule[gr.name] ?: continue
            val given = ((tr.expression as? CreateObjectExpression)?.propertyAssignments ?: emptyList()).map { it.variable.name }.toSet()
            val usable = ctors.any { c -> c.parameters.all { p -> null != p.defaultValue || (null != p.property && p.name.value in given) } }
            if (usable.not()) {
                val missing = ctors.first().parameters.filter { p -> null == p.defaultValue && (null == p.property || p.name.value !in given) }.map { it.name.value }
                suppliedTypeIssue(
                    gr, AsmTransformIssues.ATR_024_CANNOT_CREATE,
                    "Cannot create an object of supplied type '${dt.qualifiedName.value}' in the transformation rule generated for grammar rule '${gr.name.value}': it does not give constructor parameter(s) ${missing.joinToString { "'$it'" }}"
                )
            }
        }
    }

    /** '==' keeps the type of the rule it takes (owned by that rule's grammar) */
    private fun substitutedRuleTypeOrNull(gr: OverrideRule): TypeInstance? {
        val r = gr.overriddenRuleOrNull ?: return null
        return grm2Ns[r.grammar.qualifiedName]?.g2rs?.findTypeForRuleName(r.name)
    }

    /**
     * a choice of data types becomes a union (rather than a data type that is the supertype of the alternatives)
     * when the rule creates its own type (normal rule or replacing override) and
     * at least one alternative type is owned by another grammar's types namespace
     */
    private fun choiceNeedsUnion(choiceRule: GrammarRule, subtypeTypes: List<TypeInstance>): Boolean {
        val createsOwnType = when (choiceRule) {
            is NormalRule -> true
            is OverrideRule -> choiceRule.overrideKind == OverrideKind.REPLACE || choiceRule.overrideKind == OverrideKind.APPEND_ALTERNATIVE
            else -> false
        }
        return createsOwnType && subtypeTypes.any { it.resolvedDefinition.namespace != grammarTypeNamespace }
    }

    /**
     * the DataType of the rule that a replacing override rule overrides, null if not an override or the type is not a DataType
     */
    private fun overriddenDataTypeOrNull(rule: GrammarRule): DataType? {
        if (rule !is OverrideRule || (rule.overrideKind != OverrideKind.REPLACE && rule.overrideKind != OverrideKind.APPEND_ALTERNATIVE)) return null
        val superRule = grammar.extendsResolved.firstNotNullOfOrNull { it.findAllGrammarRuleOrNull(rule.name) } ?: return null
        val owner = grm2Ns[superRule.grammar.qualifiedName]?.g2rs ?: return null
        // rule types (Part IV, rule-types review Q5): only a data type generated for the rule itself; an optional rule or a rule of one
        // embedded item ('R = G::x') has the type of another rule, which a new alternative must not become a subtype of
        if (owner.isHandOnRule(superRule)) return null
        return owner.findTypeForRuleName(superRule.name)?.resolvedDefinition as? DataType
    }

    /**
     * all alternatives of a choice give this (tuple) type; each alternative can take its values from different children,
     * so the transform keeps one 'when' option per alternative
     */
    private fun TypeInstance.toWhenAlternativeTrRule(subtypeTransforms: List<AsmTransformationRule>): AsmTransformationRule =
        asmTransformationRule(type = this, expression = whenAlternativeExpression(subtypeTransforms))

    /**
     * 'when { 0 == \$alternative -> e0 ... else -> e(k-1) }' over the expressions of the alternatives (each evaluated in the choice node):
     * the last alternative is the 'else' branch (Part IV review L5)
     */
    private fun whenAlternativeExpression(alternativeTransforms: List<AsmTransformationRule>): Expression {
        if (alternativeTransforms.isEmpty()) return RootExpressionDefault.NOTHING
        val options = alternativeTransforms.dropLast(1).mapIndexed { idx, it ->
            WhenOptionDefault(
                condition = InfixExpressionDefault(
                    listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, idx.toLong()), RootExpressionDefault("\$alternative")),
                    listOf("==")
                ),
                expression = it.expression
            )
        }
        return WhenExpressionDefault(options, WhenOptionElseDefault(alternativeTransforms.last().expression))
    }

    /**
     * the value of a choice (A15/A35): child[0] when every alternative is a single non-terminal, terminal, embedded or empty item
     * (its value is the child), otherwise the expression of the alternative read (a list, optional or group alternative is a pseudo node
     * whose value its expression makes, a concatenation alternative's items are the choice node's children)
     */
    private fun choiceValueExpression(choice: Choice, alternativeTransforms: List<AsmTransformationRule>): Expression = when {
        choice.alternative.all { it is TangibleItem } -> EXPRESSION_CHILD(0)
        else -> whenAlternativeExpression(alternativeTransforms)
    }

    /**
     * the choice rules of this grammar that a choice alternative of [rule] refers to directly (an alternative that is a non-terminal
     * for a choice rule): the edges of the graph whose cycles are the choice cycles (Part IV 'Choice cycles', review decision C5a)
     */
    private fun choiceAlternativeRules(rule: GrammarRule): List<GrammarRule> = when (val rhs = rule.rhs) {
        // an '||' rule does not hand on the value of an alternative, it holds all of them in an Ambiguity (Q14, DP49)
        is ChoiceAmbiguous -> emptyList()
        is Choice -> rhs.alternative.mapNotNull { alt ->
            (alt as? NonTerminal)?.referencedRuleOrNull(this.grammar)?.takeIf { it.isLeaf.not() && it.rhs is Choice && it.rhs !is ChoiceAmbiguous }
        }
        else -> emptyList()
    }

    /**
     * the choice rules on a choice cycle with [rule] ('A = B | 'a' ; B = A | 'b'', or 'A = A | 'a''), [rule] included; empty if there is no such cycle.
     * The rules of one cycle all have the values of the alternatives of all of them, except the references to each other, which add no values (F18).
     */
    private fun choiceCycleOf(rule: GrammarRule): Set<GrammarRule> {
        fun reachable(from: GrammarRule): Set<GrammarRule> {
            val seen = LinkedHashSet<GrammarRule>()
            val todo = ArrayDeque(choiceAlternativeRules(from))
            while (todo.isNotEmpty()) {
                val r = todo.removeFirst()
                if (seen.add(r)) todo.addAll(choiceAlternativeRules(r))
            }
            return seen
        }
        val fromRule = reachable(rule)
        return when {
            rule !in fromRule -> emptySet()
            else -> fromRule.filter { it == rule || rule in reachable(it) }.toSet()
        }
    }

    /** Q14, DP49: the type of the value of an ambiguous choice whose readings have type [t] */
    private fun ambiguityOf(t: TypeInstance): TypeInstance = StdLibDefault.Ambiguity.type(listOf(t.asTypeArgument))

    private fun typeForRhsChoice(choice: Choice, choiceRule: GrammarRule): TypeInstance {
        return when (choice.alternative.size) {
            1 -> error("Internal Error: choice should have more than one alternative")
            else -> {
                // F18 (Part IV 'Choice cycles', review decision C5a, David 27 Dec 2026): on a choice cycle a reference to a rule of the cycle adds no values,
                // it is dropped (so the generator does not overflow the stack); each rule of the cycle has the alternatives of all of them
                val cycle = choiceCycleOf(choiceRule)
                val alternatives = when {
                    cycle.isEmpty() -> choice.alternative
                    else -> cycle.flatMap { (it.rhs as Choice).alternative }.filter { alt ->
                        val ref = (alt as? NonTerminal)?.referencedRuleOrNull(this.grammar)
                        null == ref || ref !in cycle
                    }.distinct()
                }
                // A27b: an alternative gives its value (a literal its String), as when the choice is written as a rule
                val alternativeTypes: List<TypeInstance> = alternatives.map { typeForRuleItem(it, false) }
                val ca = ChoiceAlternativeTypes(alternativeTypes)
                val subtypeTypes = ca.values
                val type = when {
                    // only empty alternatives ($nothing)
                    subtypeTypes.isEmpty() -> StdLibDefault.NothingType
                    // one kind of value left, e.g. 'X | ' (X and nothing) is X? (A33)
                    ca.singleOrNull() != null -> ca.singleOrNull()!!
                    subtypeTypes.all { it.resolvedDefinition is PrimitiveType } -> StdLibDefault.String
                    subtypeTypes.all { it.resolvedDefinition is DataType } -> when {
                        choiceNeedsUnion(choiceRule, subtypeTypes) -> {
                            // some alternative types are owned by another grammar's namespace,
                            // use a union so that those types are not given a supertype from this grammar
                            val existing = findTypeForRuleName(choiceRule.name)
                            existing?.let { UnionTypes.withNullability(it, false) } ?: run {
                                val name = typeNameForRule(choiceRule) { SimpleName(choiceRule.name.value) }
                                val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                                    subtypeTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                                }
                                unionType.type()
                            }
                        }

                        else -> createOrFindDefaultTypeForRule(choiceRule).let { UnionTypes.withNullability(it, false) }
                    }

                    subtypeTypes.all { it.isListOrListSeparated } -> typeForChoiceOfLists(subtypeTypes)

                    subtypeTypes.all { it.resolvedDefinition is TupleType } -> when {
                        // a tuple whose fields are still being made (a recursive rule) can't be compared yet: a union of the alternatives
                        subtypeTypes.none { it.isTupleInProgress() } && subtypeTypes.allTupleTypesMatch() -> {
                            val t = subtypeTypes.first()
                            // DP48d: a choice of equal tuples, also of empty tuples (literal-only alternatives), is that tuple
                            t
                        }

                        else -> {
                            val name = typeNameForRule(choiceRule) { SimpleName(choiceRule.name.value.capitalise) }
                            val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                                subtypeTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                            }
                            unionType.type()
                        }
                    }

                    else -> {
                        val name = typeNameForRule(choiceRule) { SimpleName(choiceRule.name.value.capitalise) }
                        val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                            subtypeTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                        }
                        unionType.type()
                    }
                }
                // A15/A35: a choice with a nullable alternative is nullable
                ca.withNullability(type)
            }
        }
    }

    /**
     * the value types of the alternatives of a choice, normalised (A15/A35, A33): [values] without '?' and without Nothing
     * (the type of '$nothing', e.g. from an unnamed empty alternative), [nullable] if some alternative is nullable or Nothing
     */
    private inner class ChoiceAlternativeTypes(private val alternativeTypes: List<TypeInstance>) {
        private fun isNothing(t: TypeInstance) = t.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition
        val nullable: Boolean = alternativeTypes.any { it.isNullable || isNothing(it) }
        val values: List<TypeInstance> = alternativeTypes.filter { isNothing(it).not() }.map { UnionTypes.withNullability(it, false) }

        /** the one value type, if all alternatives give the same (and none is a tuple still being made, whose fields are not yet known) */
        fun singleOrNull(): TypeInstance? = when {
            values.isEmpty() -> null
            values.any { it.isTupleInProgress() } -> null
            1 == values.distinct().size && (values.size < alternativeTypes.size || values.first().resolvedDefinitionOrNull !is DataType) -> values.first()
            else -> null
        }

        fun withNullability(t: TypeInstance): TypeInstance = when {
            isNothing(t) -> t
            nullable -> UnionTypes.withNullability(t, true)
            else -> t
        }
    }

    // Type for a GrammarRule is in some cases different to type for a rule item when part of something else in a rule
    private fun typeForRuleItem(ruleItem: RuleItem, forProperty: Boolean): TypeInstance {
        val existing = _grRuleItemToType[ruleItem]
        return if (null != existing) {
            existing
        } else {
            val ti: TypeInstance = when (ruleItem) {
                is EmptyRule -> typeForRuleItemEmpty(ruleItem, forProperty)
                is Terminal -> typeForRuleItemTerminal(ruleItem, forProperty)
                is NonTerminal -> typeForRuleItemNonTerminal(ruleItem, forProperty)
                is Embedded -> typeForRuleItemEmbedded(ruleItem, forProperty)
                is Concatenation -> typeForRuleItemConcatenation(ruleItem, ruleItem.items)
                is ChoiceAmbiguous -> ambiguityOf(typeForRuleItemChoice(ruleItem, forProperty))
                is Choice -> typeForRuleItemChoice(ruleItem, forProperty)
                is OptionalItem -> typeForRuleItemOptional(ruleItem, forProperty)
                is SimpleList -> typeForRuleItemListSimple(ruleItem, forProperty)
                is SeparatedList -> typeForRuleItemListSeparated(ruleItem, forProperty)
                is Group -> typeForRuleItemGroup(ruleItem, forProperty)
                else -> error("Internal error, unhandled subtype of RuleItem")
            }
            _grRuleItemToType[ruleItem]=ti
            ti
        }
    }

    private fun typeForRuleItemEmpty(ruleItem: EmptyRule, forProperty: Boolean): TypeInstance = StdLibDefault.NothingType

    private fun typeForRuleItemTerminal(ruleItem: Terminal, forProperty: Boolean): TypeInstance = when {
        forProperty -> StdLibDefault.NothingType
        else  -> StdLibDefault.String
    }

    /** Part IV N1: the type of the rule written for [rule] in the transform, where it differs from the generated type; null if none */
    private fun writtenRuleTypeOrNull(rule: GrammarRule): TypeInstance? = this.configuration?.writtenRuleTypeOrNull(this.grammar.qualifiedName, rule.name)

    private fun typeForRuleItemNonTerminal(ruleItem: NonTerminal, forProperty: Boolean): TypeInstance {
        val refRule = ruleItem.referencedRuleOrNull(this.grammar)
        val written = refRule?.let { writtenRuleTypeOrNull(it) }
        return when {
            null == refRule -> StdLibDefault.NothingType
            // N1 (David 31 Dec 2026): a non-terminal has the type of the transform's rule for it, also of a rule written in the transform
            null != written -> written
            refRule.isLeaf ->StdLibDefault.String
            // A27b: an empty rule 'E = ;' is an ordinary rule, a sequence of no items, its type is the data type E
            refRule.grammar.qualifiedName != this.grammar.qualifiedName && ownerFor(refRule) !== this -> {
                // rule is inherited (not overridden here, and uses no rule overridden here), its type is owned by the grammar that defines the rule
                // (or an extended grammar that derived it again)
                ownerFor(refRule).typeForRhs(refRule, refRule.rhs)
            }
            else -> {
                typeForRhs(refRule,refRule.rhs)
            }
        }
    }

    private fun typeForRuleItemEmbedded(ruleItem: Embedded, forProperty: Boolean): TypeInstance {
        val g2ns = transformForEmbedded(ruleItem)
        //val t = g2ns.g2rs!!.findTypeForRuleName(ruleItem.embeddedGoalName) ?: error("Internal error: type for '${ruleItem.embeddedGoalName}' not found")
        val embeddedGrammarRule = g2ns.grammar.findAllGrammarRuleOrNull(ruleItem.embeddedGoalName) ?: error("Grammar rule named '${ruleItem.embeddedGoalName.value}' not found")
        // N1, rule-types review Q2: the embedded item has the type of the rule that runs, also of a rule written for it in the transform
        this.configuration?.writtenRuleTypeOrNull(g2ns.grammar.qualifiedName, embeddedGrammarRule.name)?.let { return it }
        val t = g2ns.g2rs!!.typeForRhs(embeddedGrammarRule, embeddedGrammarRule.rhs) ?: error("Internal error: type for '${ruleItem.embeddedGoalName}' not found")
        return t
    }

    private fun typeForRuleItemConcatenation(ruleItem: RuleItem, items: List<RuleItem>): TypeInstance {
        //To avoid recursion issue, create and cache type & tr-rule before creating assignments
        //val assignments = mutableListOf<AssignmentStatement>()
        val typeArgs = mutableListOf<TypeArgumentNamed>()
        val ti = grammarTypeNamespace.createTupleTypeInstance(typeArgs, false)
        this._grRuleItemToType[ruleItem] = ti

        //create fake DataType to hold property defs
        val ttSub = object : StructuredTypeSimpleAbstract() {
            override val namespace: TypesNamespace = grammarTypeNamespace
            override val name: SimpleName = SimpleName("TupleTypeSubstitute-${tupleCount++}")

            override fun signature(context: TypesNamespace?, currentDepth: Int): String {
                TODO("not implemented")
            }

            override fun findInOrCloneTo(other: TypesDomain): StructuredType {
                TODO("not implemented")
            }
        }
        _tuplesInProgress.add(ti)
        val props = items.mapIndexedNotNull { idx, it -> createPropertyDeclaration(ttSub, it, idx) }
        _tuplesInProgress.removeAll { it === ti }
        typeArgs.addAll(props.map { TypeArgumentNamedSimple(it.name, it.typeInstance, compositeIfCanHoldObject(it.typeInstance)) })

        // DP48d: no item gives a property: the empty tuple TupleType<> (whether it gives a property is decided by givesProperty)
        return ti
    }

    /**
     * Part IV table, property column: whether [item], an item of a concatenation, gives a property (DP48d, B28):
     * literals and empty give none; a concatenation (or group of two or more items) gives none if none of its items gives one
     * (its value is the empty tuple); an optional or list gives none if its item gives none; a choice gives its value
     */
    private fun givesProperty(item: RuleItem): Boolean {
        val one = groupOfOneContent(item)
        return when {
            null != one -> givesProperty(one)
            else -> when (item) {
                is EmptyRule, is Terminal -> false
                is NonTerminal -> null != item.referencedRuleOrNull(this.grammar)
                is Embedded -> true
                is OptionalItem -> givesProperty(item.item)
                is ListOfItems -> givesProperty(item.item)
                is Group -> when (val c = item.groupedContent) {
                    is Choice -> givesProperty(c)
                    else -> typeForRuleItem(item, true).let { it !is TupleTypeInstance || it.typeArguments.isNotEmpty() }
                }
                is Concatenation -> typeForRuleItem(item, true).let { it !is TupleTypeInstance || it.typeArguments.isNotEmpty() }
                is Choice -> typeForRuleItem(item, true).resolvedDefinitionOrNull != StdLibDefault.NothingType.resolvedDefinition
                else -> true
            }
        }
    }

    private fun typeForRuleItemChoice(choice: Choice, forProperty: Boolean): TypeInstance {
        // A27b: an inline choice has the type of the same choice written as a rule: each alternative gives its value (a literal its String)
        val ca = ChoiceAlternativeTypes(choice.alternative.map { typeForRuleItem(it, false) })
        val subtypeTypes = ca.values
        val type = when {
            subtypeTypes.isEmpty() -> StdLibDefault.NothingType
            ca.singleOrNull() != null -> ca.singleOrNull()!!

            subtypeTypes.all { it == StdLibDefault.String } -> StdLibDefault.String

            subtypeTypes.all { it.resolvedDefinition is DataType } -> {
                val name = typeNameForChoiceItem(choice)
                val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                    subtypeTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                }
                unionType.type()
            }

            subtypeTypes.all { it.isListOrListSeparated } -> typeForChoiceOfLists(subtypeTypes)

            subtypeTypes.all { it.resolvedDefinition is TupleType } && subtypeTypes.none { it.isTupleInProgress() } && subtypeTypes.allTupleTypesMatch() -> {
                val t = subtypeTypes.first()
                // DP48d: also for empty tuples (literal-only alternatives)
                t
            }

            else -> {
                val name = typeNameForChoiceItem(choice)
                val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                    subtypeTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                }
                unionType.type()
            }
        }
        return ca.withNullability(type)
    }

    private fun typeForRuleItemOptional(ruleItem: OptionalItem, forProperty: Boolean): TypeInstance {
        val tt = typeForRuleItem(ruleItem.item, forProperty) //TODO: could cause recursion overflow
        return when (tt) {
            StdLibDefault.NothingType -> StdLibDefault.NothingType
            else ->  tt.nullable() // keeps the type arguments (e.g. of a tuple or list)
        }
    }

    private fun typeForRuleItemListSimple(ruleItem: SimpleList, forProperty: Boolean): TypeInstance {
        // There will be an extra pseudo node for the list
        //  multi { items ...  }
        // the type is given to the rule item before the item type is made, so that a list that contains itself
        // (e.g. 'L = X* ; X = 'a' | L', recursion through a type argument is guarded) finds it, its type argument is set afterwards
        val typeArgs = mutableListOf<TypeArgument>()
        val type = StdLibDefault.List.type(typeArgs)
        _grRuleItemToType[ruleItem] = type
        val typeForItem = typeForRuleItem(ruleItem.item, forProperty)
        typeArgs.add(typeForItem.asTypeArgument)
        return type
    }

    private fun typeForRuleItemListSeparated(ruleItem: SeparatedList, forProperty: Boolean): TypeInstance {
        // the separator decides whether the type is a ListSeparated or (separator gives no value) a List;
        // that type is given to the rule item before the item type is made, so that a list that contains itself
        // (e.g. 'L = [X / ',']* ; X = 'a' | L', recursion through a type argument is guarded) finds it, its type arguments are set afterwards
        // whether the separator gives a value is a question about properties (a literal gives none), also when the list is a whole rule
        val typeForSep = typeForRuleItem(ruleItem.separator, true)
        val typeArgs = mutableListOf<TypeArgument>()
        val sepGivesNoValue = typeForSep == StdLibDefault.NothingType || !givesProperty(ruleItem.separator)
        val type = when {
            sepGivesNoValue -> StdLibDefault.List.type(typeArgs)
            else -> StdLibDefault.ListSeparated.type(typeArgs)
        }
        _grRuleItemToType[ruleItem] = type
        val typeForItem = typeForRuleItem(ruleItem.item, forProperty)
        return when {
            typeForItem == StdLibDefault.NothingType -> StdLibDefault.NothingType

            sepGivesNoValue -> {
                typeArgs.add(typeForItem.asTypeArgument)
                type
            }

            else -> {
                setListSeparatedTypeArguments(typeArgs, typeForItem, typeForSep)
                type
            }
        }
    }

    /**
     * C12c (David 28 Dec 2026): a group of exactly one item is transparent, '(b)' has the type, value and property name of 'b';
     * the item, or null if [item] is not such a group (a group of a choice is the choice, a group of two or more items a tuple)
     */
    private fun groupOfOneContent(item: RuleItem): RuleItem? {
        if (item !is Group) return null
        return when (val c = item.groupedContent) {
            is Choice -> null
            is Concatenation -> c.items.singleOrNull()
            else -> c
        }
    }

    /**
     * the parse node of a group is the node of its content when the content is itself a pseudo node (optional, list, group);
     * otherwise (a non-terminal, terminal, embedded or a concatenation of one item) the group node holds the item as its child[0]
     */
    private fun groupNodeIsContentNode(group: Group): Boolean = when (group.groupedContent) {
        is OptionalItem, is ListOfItems, is Group, is Choice -> true
        else -> false
    }

    /** where the value of the content of a group of one item is, given where the group's value is ([groupAccess], e.g. child[i]) */
    private fun groupContentAccess(group: Group, groupAccess: Expression): Expression = when {
        groupNodeIsContentNode(group) -> groupAccess
        else -> {
            val contentParts = listOf(PropertyCallDefault("child"), IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, 0L))))
            // one flat navigation (child[1].child[0]), the same expression as the parsed text
            when (groupAccess) {
                is NavigationExpression -> NavigationExpressionDefault(start = groupAccess.start, parts = groupAccess.parts + contentParts)
                else -> NavigationExpressionDefault(start = groupAccess, parts = contentParts)
            }
        }
    }

    private fun typeForRuleItemGroup(group: Group, forProperty: Boolean): TypeInstance {
        val content = group.groupedContent
        val one = groupOfOneContent(group)
        return when {
            content is Choice -> typeForRuleItemChoice(content, forProperty)
            // C12c: brackets around one item change nothing
            null != one -> typeForRuleItem(one, forProperty)
            else -> {
                val items = when (content) {
                    is Concatenation -> content.items
                    else -> listOf(content)
                }
                typeForRuleItemConcatenation(group, items)
            }
        }
    }

    private fun createPropertyDeclaration(et: StructuredType, ruleItem: RuleItem, childIndex: Int): PropertyDeclaration? {
        val groupContent = groupOfOneContent(ruleItem)
        return when {
            // C12c: '(b)' gives the property that 'b' gives
            null != groupContent -> createPropertyDeclaration(et, groupContent, childIndex)
            else -> createPropertyDeclarationNotGroupOfOne(et, ruleItem, childIndex)
        }
    }

    private fun createPropertyDeclarationNotGroupOfOne(et: StructuredType, ruleItem: RuleItem, childIndex: Int): PropertyDeclaration? {
        return when (ruleItem) {
            // Empty and Terminals do not create properties
            is EmptyRule -> null
            is Terminal -> null
            // diff result for non-terms that are refs to Lists or Optional
            is NonTerminal -> {
                val refRule = ruleItem.referencedRuleOrNull(this.grammar)
                createPropertyDeclarationForReferencedRule(refRule, et, ruleItem, childIndex)
            }

            else -> {
                val ti = typeForRuleItem(ruleItem, true)
                val n = when (ruleItem) {
                    is OptionalItem -> propertyNameFor(ruleItem.item, ti.resolvedDefinition)
                    is ListOfItems -> propertyNameFor(ruleItem.item, ti.resolvedDefinition)
                    else -> propertyNameFor(ruleItem, ti.resolvedDefinition)
                }
                val ass = when {
                    ti.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                    !givesProperty(ruleItem) -> null // DP48d
                    else -> createUniquePropertyDeclaration(et, n, ti, childIndex)
                }
                ass
            }
        }
    }

    private fun createPropertyDeclarationForReferencedRule(
        refRule: GrammarRule?,
        et: StructuredType,
        ruleItem: SimpleItem,
        childIndex: Int
    ): PropertyDeclaration? {
        val rhs = refRule?.rhs
        val written = refRule?.let { writtenRuleTypeOrNull(it) }
        return when {
            // N1, R4: a rule with a written rule always gives a property, of the written rule's type
            null != written -> createUniquePropertyDeclaration(et, propertyNameFor(ruleItem, written.resolvedDefinition), written, childIndex)
            else -> createPropertyDeclarationForReferencedRuleRhs(rhs, et, ruleItem, childIndex)
        }
    }

    private fun createPropertyDeclarationForReferencedRuleRhs(rhs: RuleItem?, et: StructuredType, ruleItem: SimpleItem, childIndex: Int): PropertyDeclaration? {
        return when (rhs) {
            // If rhs is directly  List
            is ListOfItems -> {
                val ignore = when (rhs) {
                    is SimpleList -> when (transparentItem(rhs.item)) {
                        is Terminal -> true
                        else -> false
                    }

                    is SeparatedList -> when (transparentItem(rhs.item)) {
                        is Terminal -> true
                        else -> false
                    }

                    else -> error("Internal Error: not handled ${rhs::class.simpleName}")
                }
                if (ignore) {
                    null
                } else {
                    val propType = typeForRuleItem(rhs, true) //to get list type
                    val pName = propertyNameFor(ruleItem, propType.resolvedDefinition)
                    createUniquePropertyDeclaration(et, pName, propType, childIndex)
                }
            }
            else -> {
                val propType = typeForRuleItem(ruleItem, true)
                val pName = propertyNameFor(ruleItem, propType.resolvedDefinition)
                createUniquePropertyDeclaration(et, pName, propType, childIndex)
            }
        }
    }

    private fun markBuilderComposite(pd: PropertyDeclaration) {
        (pd as? PropertyDeclarationAbstract)?.metaInfo?.set(META_INFO_BUILDER_COMPOSITE, "true")
    }

    /** a property derived from the grammar, the references definition may change it into a 'ref' property (EP36) */
    private fun markDerived(pd: PropertyDeclaration) {
        (pd as? PropertyDeclarationAbstract)?.metaInfo?.set(META_INFO_DERIVED_FROM_GRAMMAR, "true")
    }

    private fun createUniquePropertyDeclaration(et: StructuredType, name: PropertyName, type: TypeInstance, childIndex: Int): PropertyDeclaration? {
        val uniqueName = createUniquePropertyNameFor(et, name)
        // M6: a supplied type is not changed (the error is given where the rule's transformation rule is made)
        if (_suppliedTypeRule.containsKey(et as? DataType)) return et.findAllPropertyOrNull(uniqueName)
        // 'cmp' is removed once all types are built if the type cannot hold an object with identity (TP4), see finaliseBuilderComposite
        // 'var': a stored property says 'val' or 'var' (David 26 Dec 2026), the properties of generated types can be changed
        val characteristics = setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE)
        // a property already declared by the user (types given for the grammar namespace) is used as declared
        val pd = et.findOwnedPropertyOrNull(uniqueName)
            ?: et.appendPropertyStored(uniqueName, type, characteristics).also { markDerived(it); markBuilderComposite(it) }
        return pd
    }

    private fun <TP : DataType, TR : AsmTransformationRule> findOrCreateTrRule(rule: GrammarRule, cnm: ConstructAndModify<TP, TR>): AsmTransformationRule {
        val ruleName = rule.name
        val existing = _grRuleNameToTrRule[ruleName]
        return if (null == existing) {
            val tt = _grRuleNameToType[rule.name]
                ?: error("Type for Rule '${rule.name}' not created.")
            val tr = cnm.construct(tt.resolvedDefinition as TP)
            tr.grammarRule = ResolvableReferenceDefault(rule.name.asReferenceKey, rule)
            tr.resolveTypeAs(tt)
            _grRuleNameToTrRule[ruleName] = tr
            cnm.modify(tr)
            tr
        } else {
            existing
        }
    }

    private fun transformForEmbedded(ruleItem: Embedded): Grammar2Namespaces {
        val embGrammar = ruleItem.embeddedGrammarReference.resolved!!
        val g2ns: Grammar2Namespaces = grm2Ns[embGrammar.qualifiedName]
            ?: error("Grammar2Namespaces not created for '${embGrammar.qualifiedName.value}'.")
        return g2ns
    }

    fun findTrRuleForGrammarRuleOrNull(gr: GrammarRule): AsmTransformationRule? {
        val owner = ownerFor(gr)
        return when {
            owner === this -> _grRuleNameToTrRule[gr.name]
            else -> owner.findTrRuleForGrammarRuleOrNull(gr)
                ?: error("TransformationRule not found for '${gr.grammar.qualifiedName}.${gr.name}'")
        }
    }

    private fun createOrFindTrRuleForGrammarRule(gr: GrammarRule): AsmTransformationRule {
        val tr = findTrRuleForGrammarRuleOrNull(gr)
        return when {
            null != tr -> tr
            null != inheritedRuleOfHiddenBaseOrNull(gr) -> {
                // DP27: 'R$base' has the value of the inherited rule R, its node has the children of R's body
                val base = inheritedRuleOfHiddenBaseOrNull(gr)!!
                val baseTr = findTrRuleForGrammarRuleOrNull(base) ?: error("TransformationRule not found for '${base.grammar.qualifiedName}.${base.name}'")
                val trRule = asmTransformationRule(baseTr.resolvedType, baseTr.expression)
                trRule.grammarRule = ResolvableReferenceDefault(gr.name.asReferenceKey, gr)
                _grRuleNameToTrRule[gr.name] = trRule
                trRule
            }

            gr.isLeaf -> {
                val t = StdLibDefault.String
                val trRule = t.toLeafAsStringTrRule()
                trRule.grammarRule = ResolvableReferenceDefault(gr.name.asReferenceKey, gr)
                _grRuleNameToTrRule[gr.name] = trRule
                trRule
            }

            else -> {
                val rhs = gr.rhs
                val trRule = trRuleForRhs(gr, rhs)
                trRule.grammarRule = ResolvableReferenceDefault(gr.name.asReferenceKey, gr)
                _grRuleNameToTrRule[gr.name] = trRule
                trRule
            }
        }
    }

    private fun trRuleForRhs(gr: GrammarRule, rhs: RuleItem): AsmTransformationRule {
        return when (rhs) {
            is EmptyRule -> trRuleForRhsItemList(gr, emptyList())
            is Terminal -> trRuleForRhsItemList(gr, listOf(rhs))
            is NonTerminal -> trRuleForRhsItemList(gr, listOf(rhs))
            // rule types (David 30 December 2026): the inner root's value, as the item; the rule has no node of its own, so child[0] is the inner value
            is Embedded -> when {
                isHandOnRule(gr) -> asmTransformationRule(_grRuleNameToType[gr.name] ?: typeForRhs(gr, rhs), EXPRESSION_CHILD(0))
                else -> trRuleForRhsItemList(gr, listOf(rhs))
            }
            is Concatenation -> trRuleForRhsItemList(gr, rhs.items)
            is ChoiceAmbiguous -> trRuleForAmbiguousChoice(rhs, _grRuleNameToType[gr.name] ?: typeForRhs(gr, rhs))
            is Choice -> trRuleForRhsChoice(rhs, gr)
            // rule types (David 30 December 2026): an optional rule hands on the child's value or $nothing, as the optional item does
            is OptionalItem -> when {
                isHandOnRule(gr) -> trRuleForRuleItem(rhs, false).let { asmTransformationRule(_grRuleNameToType[gr.name] ?: typeForRhs(gr, rhs), it.expression) }
                else -> trRuleForRhsOptional(gr, rhs)
            }
            // A33: a rule that is a list has the list as its value (its node is the list node), see listRuleTypeOrNull
            is ListOfItems -> when (_grRuleNameToType[gr.name]?.isListOrListSeparated) {
                true -> trRuleForRuleItem(rhs, false).let { asmTransformationRule(_grRuleNameToType[gr.name]!!, it.expression) }
                else -> when (rhs) {
                    is SimpleList -> trRuleForRhsListSimple(gr, rhs)
                    is SeparatedList -> trRuleForRhsListSeparated(gr, rhs)
                    else -> error("Internal error, unhandled subtype of ListOfItems '${rhs::class.simpleName}'")
                }
            }
            is Group -> trRuleForRhsGroup(gr, rhs)
            else -> error("Internal error, unhandled subtype of rule '${gr.name}'.rhs '${rhs::class.simpleName}' when creating TypeNamespace from grammar '${grammar.qualifiedName}'")
        }
    }

    private fun trRuleForRhsItemList(rule: GrammarRule, items: List<RuleItem>): AsmTransformationRule {
        val trRule = findOrCreateTrRule(
            rule, ConstructAndModify(
                construct = {
                    asmTransformationRule(
                        type = it.type(),
                        expression = CreateObjectExpressionDefault(it.qualifiedName, emptyList())
                    )
                },
                modify = { tr ->
                    val ass = items.mapIndexedNotNull { idx, it ->
                        createPropertyDeclarationAndAssignment(tr.resolvedType.resolvedDefinition as StructuredType, it, idx)
                    }
                    (tr.expression as CreateObjectExpressionDefault).propertyAssignments = ass
                })
        )
        return trRule
    }

    /** DP49: the '||' choices whose generated rule is finished by [finishAmbiguousRules], with the rules of their alternatives */
    private val _ambiguousToFinish = mutableListOf<Pair<MutableList<VariableAssignmentStatement>, List<AsmTransformationRule>>>()

    /**
     * DP49 (Part IV 'A rule for an || rule' (5)): the generated rule of an '||' choice is, for each alternative with a reading, in order,
     * its generated expression with 'child' = its place '\$ambiguity[k]'; the results form the Ambiguity:
     * 'Ambiguity(alternative := List(when { \$ambiguity[0] != \$nothing -> tuple { v := e0 } else -> \$nothing }, ...)
     *   .filter({ x -> x != \$nothing }).map({ x -> x.v }))'.
     * The filter tests the place, not the value, so a reading whose value is \$nothing (e.g. of an alternative 'X?') is kept.
     * The expressions of the alternatives are finished only when all rules are (the rules of concatenations get their assignments later),
     * so the argument is added by [finishAmbiguousRules].
     */
    private fun trRuleForAmbiguousChoice(choice: Choice, type: TypeInstance): AsmTransformationRule {
        val alternativeTransforms = choice.alternative.map { alt ->
            val itemTr = trRuleForRuleItem(alt, false)
            when {
                alt is Concatenation -> itemTr
                // the value of a single item alternative is its child
                itemTr.expression == RootExpressionDefault.SELF -> asmTransformationRule(itemTr.resolvedType, EXPRESSION_CHILD(0))
                else -> asmTransformationRule(itemTr.resolvedType, WithExpressionDefault(withContext = EXPRESSION_CHILD(0), expression = itemTr.expression))
            }
        }
        // Part IV (Q14): the readings' type is the join of the alternatives' types, a union or a supertype as for '|':
        // when it is the choice's generated data type, the alternatives' data types are its subtypes, as for '|'
        val readingsDataType = type.typeArguments.firstOrNull()?.type?.resolvedDefinitionOrNull as? DataType
        if (null != readingsDataType && readingsDataType.namespace == grammarTypeNamespace) {
            val alternativeDataTypes = alternativeTransforms.map { it.resolvedType.resolvedDefinitionOrNull }
            if (alternativeDataTypes.all { it is DataType }) {
                if (choiceSupertypes.none { it === readingsDataType }) choiceSupertypes.add(readingsDataType)
                val supertype = readingsDataType.namespace.createTypeInstance(null, readingsDataType.qualifiedName)
                alternativeDataTypes.filterIsInstance<DataType>().distinct().forEach { subType ->
                    if (subType != readingsDataType && subType.supertypes.none { it.resolvedDefinition == readingsDataType }) {
                        subType.addSupertype(supertype)
                        readingsDataType.addSubtype(subType.type())
                    }
                }
            }
        }
        val args = mutableListOf<VariableAssignmentStatement>()
        _ambiguousToFinish.add(Pair(args, alternativeTransforms))
        return asmTransformationRule(type, CreateObjectExpressionDefault(SimpleName("Ambiguity"), args))
    }

    fun finishAmbiguousRules() {
        _ambiguousToFinish.forEach { (args, alternativeTransforms) ->
            val readings = alternativeTransforms.mapIndexed { k, tr ->
                val place = NavigationExpressionDefault(RootExpressionDefault(AsmTransformInterpreter.AMBIGUITY.value), listOf(IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, k.toLong())))))
                WhenExpressionDefault(
                    listOf(
                        WhenOptionDefault(
                            InfixExpressionDefault(listOf(place, RootExpressionDefault.NOTHING), listOf("!=")),
                            CreateTupleExpressionDefault(listOf(VariableAssignmentStatementDefault(VariableDefinitionDefault(READING_VALUE, null), withChildAs(tr.expression, place))))
                        )
                    ),
                    WhenOptionElseDefault(RootExpressionDefault.NOTHING)
                )
            }
            val x = RootExpressionDefault(READING_VARIABLE)
            val list = NavigationExpressionDefault(
                FunctionCallDefault(SimpleName("List"), readings), listOf(
                    MethodCallDefault("filter", listOf(LambdaExpressionDefault(listOf(READING_VARIABLE), InfixExpressionDefault(listOf(x, RootExpressionDefault.NOTHING), listOf("!="))))),
                    MethodCallDefault("map", listOf(LambdaExpressionDefault(listOf(READING_VARIABLE), NavigationExpressionDefault(x, listOf(PropertyCallDefault(READING_VALUE)))))),
                )
            )
            args.add(VariableAssignmentStatementDefault(VariableDefinitionDefault("alternative", null), list))
        }
        _ambiguousToFinish.clear()
    }

    /**
     * a copy of the generated expression [e] in which 'child' and 'children' of the node are [place] (DP49); the body of a 'with'
     * and of a lambda are not changed, there 'child' is another node
     */
    private fun withChildAs(e: Expression, place: Expression): Expression {
        fun r(x: Expression): Expression = withChildAs(x, place)
        fun ra(a: VariableAssignmentStatement): VariableAssignmentStatement = VariableAssignmentStatementDefault(a.variable, r(a.rhs), a.isReference)
        fun isChildRoot(x: Expression) = x is RootExpression && x.asReference.not() && (x.name == AsmTransformInterpreter.CHILD.value || x.name == AsmTransformInterpreter.CHILDREN.value)
        fun rp(p: NavigationPart): NavigationPart = when (p) {
            is MethodCall -> MethodCallDefault(p.methodName, p.arguments.map { r(it) }, p.typeArguments)
            is IndexOperation -> IndexOperationDefault(p.indices.map { r(it) })
            else -> p
        }
        return when (e) {
            is RootExpression -> if (isChildRoot(e)) place else e
            is NavigationExpression -> when {
                isChildRoot(e.start) -> NavigationExpressionDefault((place as NavigationExpression).start, place.parts + e.parts.map { rp(it) })
                else -> NavigationExpressionDefault(r(e.start), e.parts.map { rp(it) })
            }
            is WithExpression -> WithExpressionDefault(r(e.withContext), e.expression)
            is WhenExpression -> WhenExpressionDefault(
                e.options.map { WhenOptionDefault(r(it.condition), r(it.expression)) },
                WhenOptionElseDefault(r(e.elseOption.expression)),
                e.subject?.let { r(it) }
            )
            is CreateObjectExpression -> CreateObjectExpressionDefault(e.possiblyQualifiedTypeName, e.constructorArguments.map { ra(it) }, e.typeArguments).also {
                it.propertyAssignments = e.propertyAssignments.map { a -> ra(a) }
            }
            is CreateTupleExpression -> CreateTupleExpressionDefault(e.propertyAssignments.map { ra(it) })
            is InfixExpression -> InfixExpressionDefault(e.expressions.map { r(it) }, e.operators)
            is FunctionCall -> FunctionCallDefault(e.possiblyQualifiedName, e.arguments.map { r(it) })
            is CastExpression -> CastExpressionDefault(r(e.expression), e.targetType, e.isSafe)
            is PrefixExpression -> PrefixExpressionDefault(e.operator, r(e.expression))
            is GroupExpression -> GroupExpressionDefault(r(e.expression))
            is TernaryConditionExpression -> TernaryConditionExpressionDefault(r(e.condition), r(e.trueExpression), r(e.falseExpression))
            else -> e
        }
    }

    private fun trRuleForRhsChoice(choice: Choice, choiceRule: GrammarRule): AsmTransformationRule {
        return when (choice.alternative.size) {
            1 -> error("Internal Error: choice should have more than one alternative")
            else -> {
                // F18: an alternative that refers to a rule on the same choice cycle is not followed (see typeForRhsChoice),
                // its value is the value of that rule (of the type of that rule); the other alternatives decide the kind of type
                val cycle = choiceCycleOf(choiceRule)
                fun refersToCycle(item: RuleItem) = cycle.isNotEmpty() && (item as? NonTerminal)?.referencedRuleOrNull(this.grammar)?.let { it in cycle } ?: false
                val allSubtypeTransforms = choice.alternative.map {
                    val itemTr = when {
                        refersToCycle(it) -> {
                            val ref = (it as NonTerminal).referencedRuleOrNull(this.grammar)!!
                            asmTransformationRule(findTypeForRuleName(ref.name) ?: typeForRhs(ref, ref.rhs), RootExpressionDefault.SELF)
                        }
                        else -> trRuleForRuleItem(it, false)
                    }
                    when (it) {
                        is Concatenation -> itemTr
                        else -> {
                            val expr = WithExpressionDefault(withContext = EXPRESSION_CHILD(0), expression = itemTr.expression)
                            asmTransformationRule(itemTr.resolvedType, expr)
                        }
                    }
                }
                val subtypeTransforms = choice.alternative.indices.filter { refersToCycle(choice.alternative[it]).not() }.map { allSubtypeTransforms[it] }
                    .ifEmpty { allSubtypeTransforms }
                val ca = ChoiceAlternativeTypes(subtypeTransforms.map { it.resolvedType })
                val valueTypes = ca.values
                // A15/A35: the value of the choice is the value of the alternative read; only when every alternative is a single
                // non-terminal, terminal or embedded item is that the choice node's child[0]; a list, optional or group alternative is a pseudo node
                val valueExpr = choiceValueExpression(choice, allSubtypeTransforms)
                val single = ca.singleOrNull()
                if (choiceRule is OverrideRule && choiceRule.overrideKind == OverrideKind.APPEND_ALTERNATIVE) {
                    appendTypings.add(AppendTyping(Pair(choiceRule.grammar.qualifiedName, choiceRule.name), overriddenDataTypeOrNull(choiceRule), valueTypes, ca.nullable))
                }
                val keptType = _grRuleNameToType[choiceRule.name]?.takeIf { null != keptAppendBaseOrNull(choiceRule) && it.resolvedDefinition.namespace != grammarTypeNamespace }
                when {
                    // DP29a: the append keeps the inherited data type, each alternative owned by this grammar gets it as supertype if compatible
                    null != keptType -> {
                        val overridden = keptType.resolvedDefinition as DataType
                        valueTypes.forEach {
                            val subType = it.resolvedDefinition as? DataType
                            if (null != subType && subType.namespace == grammarTypeNamespace && subType != overridden && subType.supertypes.none { it.resolvedDefinition == overridden }) {
                                overrideSupertypeCandidates.add(Pair(subType, overridden))
                            }
                        }
                        asmTransformationRule(keptType, valueExpr)
                    }

                    valueTypes.isEmpty() -> {
                        StdLibDefault.NothingType.toNoActionTrRule()
                    }

                    null != single -> asmTransformationRule(ca.withNullability(single), valueExpr)

                    valueTypes.all { it.resolvedDefinition is PrimitiveType } -> asmTransformationRule(
                        type = ca.withNullability(StdLibDefault.String),
                        expression = valueExpr
                    )

                    valueTypes.all { it.resolvedDefinition is DataType } && _grRuleNameToType[choiceRule.name]?.resolvedDefinition is UnionType -> {
                        // union, see typeForRhsChoice; alternatives owned by this grammar get the type of the overridden rule as supertype
                        _grRuleNameToTrRule[choiceRule.name] ?: run {
                            val ut = _grRuleNameToType[choiceRule.name]!!
                            val tr = asmTransformationRule(type = ut, expression = valueExpr)
                            tr.grammarRule = ResolvableReferenceDefault(choiceRule.name.asReferenceKey, choiceRule)
                            _grRuleNameToTrRule[choiceRule.name] = tr
                            val overridden = overriddenDataTypeOrNull(choiceRule)
                            if (null != overridden) {
                                valueTypes.forEach {
                                    val subType = it.resolvedDefinition as DataType
                                    if (subType.namespace == grammarTypeNamespace && subType != overridden && subType.supertypes.none { it.resolvedDefinition == overridden }) {
                                        overrideSupertypeCandidates.add(Pair(subType, overridden))
                                    }
                                }
                            }
                            tr
                        }
                    }

                    valueTypes.all { it.resolvedDefinition is DataType } -> findOrCreateTrRule(
                        choiceRule,
                        ConstructAndModify(
                            construct = {
                                asmTransformationRule(
                                    type = ca.withNullability(it.type()),
                                    expression = valueExpr
                                )
                            },
                            modify = { tr ->
                                val dt = tr.resolvedType.resolvedDefinition as DataType
                                if (choiceSupertypes.none { it === dt }) choiceSupertypes.add(dt)
                                val dti = dt.namespace.createTypeInstance(null,dt.qualifiedName)
                                valueTypes.forEach {
                                    val subType = it.resolvedDefinition as DataType
                                    // only the types made here: the type of a rule written in the transform is not changed (N1, M6)
                                    if (typesDomain.findTypeByQualifiedNameOrNull(subType.qualifiedName) === subType) {
                                        subType.addSupertype(dti)
                                        dt.addSubtype(subType.type())
                                    }
                                }
                                // a replacing override rule's type is a subtype of the type of the overridden rule, if compatible with it
                                val overridden = overriddenDataTypeOrNull(choiceRule)
                                if (null != overridden && overridden != dt && dt.supertypes.none { it.resolvedDefinition == overridden }) {
                                    overrideSupertypeCandidates.add(Pair(dt, overridden))
                                }
                            })
                    )

                    valueTypes.all { it.isListOrListSeparated } -> asmTransformationRule(ca.withNullability(typeForChoiceOfLists(valueTypes)), valueExpr)

                    valueTypes.all { it.resolvedDefinition is TupleType } -> when {
                        valueTypes.allTupleTypesMatch() -> {
                            val t = valueTypes.first()
                            ca.withNullability(t).toWhenAlternativeTrRule(allSubtypeTransforms)
                        }

                        else -> {
                            val name = typeNameForRule(choiceRule) { SimpleName(choiceRule.name.value.capitalise) }
                            val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                                valueTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                            }
                            asmTransformationRule(
                                type = ca.withNullability(unionType.type()),
                                expression = whenAlternativeExpression(allSubtypeTransforms)
                            )
                        }
                    }

                    else -> {
                        val name = typeNameForRule(choiceRule) { SimpleName(choiceRule.name.value.capitalise) }
                        val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                            valueTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                        }
                        asmTransformationRule(
                            type = ca.withNullability(unionType.type()),
                            expression = whenAlternativeExpression(allSubtypeTransforms)
                        )
                    }
                }.also { it.setUnionMemberIndexFor(allSubtypeTransforms) }
            }
        }
    }

    /**
     * where this rule's type is a union (made for a choice), map each option of the choice to its union member,
     * [subtypeTransforms] are the rules of the options, in order
     */
    private fun AsmTransformationRule.setUnionMemberIndexFor(subtypeTransforms: List<AsmTransformationRule>) {
        val union = this.resolvedType.resolvedDefinitionOrNull as? UnionType ?: return
        this.setUnionMemberIndexByOption(unionMemberIndexByOption(union, subtypeTransforms.map { it.resolvedType }))
    }

    private fun trRuleForRhsOptional(rule: GrammarRule, optItem: OptionalItem): AsmTransformationRule {
        val trRule = findOrCreateTrRule(
            rule, ConstructAndModify(
                construct = {
                    asmTransformationRule(
                        type = it.type(),
                        expression = CreateObjectExpressionDefault(it.qualifiedName, emptyList())
                    )
                },
                modify = { tr ->
                    val et: StructuredType = tr.resolvedType.resolvedDefinition as StructuredType
                    val t = trRuleForRuleItem(optItem, true)
                    val ass = when {
                        // no property if list of non-leaf literals
                        t.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                        !givesProperty(optItem) -> null // DP48d
                        else -> {
                            val childIndex = 0 //always first and only child
                            val pName = propertyNameFor(optItem.item, t.resolvedType.resolvedDefinition)
                            val rhs = EXPRESSION_CHILD(childIndex)
                            createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, rhs)
                        }
                    }
                    (tr.expression as CreateObjectExpressionDefault).propertyAssignments = listOf(ass).filterNotNull()
                })
        )
        return trRule
    }

    private fun trRuleForRhsListSimple(rule: GrammarRule, listItem: SimpleList): AsmTransformationRule {
        val trRule = findOrCreateTrRule(
            rule, ConstructAndModify(
                construct = {
                    asmTransformationRule(
                        type = it.type(),
                        expression = CreateObjectExpressionDefault(it.qualifiedName, emptyList())
                    )
                },
                modify = { tr ->
                    val et: StructuredType = tr.resolvedType.resolvedDefinition as StructuredType
                    val t = trRuleForRuleItem(listItem, true)
                    val ass = when {
                        // no property if list of non-leaf literals
                        t.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                        !givesProperty(listItem) -> null // DP48d
                        else -> {
                            val childIndex = 0 //always first and only child
                            val pName = propertyNameFor(listItem.item, t.resolvedType.resolvedDefinition)
                            val rhs = EXPRESSION_CHILDREN
                            createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, rhs)
                        }
                    }
                    (tr.expression as CreateObjectExpressionDefault).propertyAssignments = listOf(ass).filterNotNull()
                })
        )
        return trRule
    }

    private fun trRuleForRhsListSeparated(rule: GrammarRule, listItem: SeparatedList): AsmTransformationRule {
        val trRule = findOrCreateTrRule(
            rule, ConstructAndModify(
                construct = {
                    asmTransformationRule(
                        type = it.type(),
                        expression = CreateObjectExpressionDefault(it.qualifiedName, emptyList())
                    )
                },
                modify = { tr ->
                    val et: StructuredType = tr.resolvedType.resolvedDefinition as StructuredType
                    val t = trRuleForRuleItem(listItem, true)
                    val ass = when {
                        // no property if list of non-leaf literals
                        t.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                        !givesProperty(listItem) -> null // DP48d
                        else -> {
                            val childIndex = 0 //always first and only child
                            val pName = propertyNameFor(listItem.item, t.resolvedType.resolvedDefinition)
                            val rhs = t.expression
                            createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, rhs)
                        }
                    }
                    (tr.expression as CreateObjectExpressionDefault).propertyAssignments = listOf(ass).filterNotNull()
                }
            ))
        return trRule
    }

    private fun trRuleForRhsGroup(rule: GrammarRule, group: Group): AsmTransformationRule =
        trRuleForRuleItemGroup(group, false)

    // Type for a GrammarRule is in some cases different to type for a rule item when part of something else in a rule
    private fun trRuleForRuleItem(ruleItem: RuleItem, forProperty: Boolean): AsmTransformationRule {
        val existing = _grRuleItemToTrRule[ruleItem]
        return if (null != existing) {
            existing
        } else {
            val trRule: AsmTransformationRule = when (ruleItem) {
                is EmptyRule -> trRuleForRuleItemEmpty(ruleItem, forProperty)
                is Terminal -> trRuleForRuleItemTerminal(ruleItem, forProperty)
                is NonTerminal -> trRuleForRuleItemNonTerminal(ruleItem, forProperty)
                is Embedded -> trRuleForRuleItemEmbedded(ruleItem, forProperty)
                is Concatenation -> trRuleForRuleItemConcatenation(ruleItem, ruleItem.items)
                is ChoiceAmbiguous -> trRuleForAmbiguousChoice(ruleItem, typeForRuleItem(ruleItem, forProperty))
                is Choice -> trRuleForRuleItemChoice(ruleItem, forProperty)
                is OptionalItem -> trRuleForRuleItemOptional(ruleItem, forProperty)
                is SimpleList -> trRuleForRuleItemListSimple(ruleItem, forProperty)
                is SeparatedList -> trRuleForRuleItemListSeparated(ruleItem, forProperty)
                is Group -> trRuleForRuleItemGroup(ruleItem, forProperty)
                else -> error("Internal error, unhandled subtype of RuleItem")
            }
            _grRuleItemToTrRule[ruleItem] = trRule
            trRule
        }
    }

    private fun trRuleForRuleItemEmpty(ruleItem: EmptyRule, forProperty: Boolean): AsmTransformationRule {
        return StdLibDefault.NothingType.toNoActionTrRule()
    }

    private fun trRuleForRuleItemTerminal(ruleItem: Terminal, forProperty: Boolean): AsmTransformationRule {
        return if (forProperty) {
            StdLibDefault.NothingType.toNoActionTrRule()
        } else {
            StdLibDefault.String.toLeafAsStringTrRule()
        }
    }

    private fun trRuleForRuleItemNonTerminal(ruleItem: NonTerminal, forProperty: Boolean): AsmTransformationRule {
        val refRule = ruleItem.referencedRuleOrNull(this.grammar)
        return when {
            null == refRule -> StdLibDefault.NothingType.toNoActionTrRule()
            refRule.isLeaf -> asmTransformationRule(StdLibDefault.String, RootExpressionDefault.SELF)
            // N1 (David 31 Dec 2026): the value of a rule with a written rule has the written rule's type
            null != writtenRuleTypeOrNull(refRule) -> asmTransformationRule(writtenRuleTypeOrNull(refRule)!!, RootExpressionDefault.SELF)
            // A27b: an empty rule 'E = ;' gives its object E() { }
            else -> {
                val trForRefRule = createOrFindTrRuleForGrammarRule(refRule)
                asmTransformationRule(trForRefRule.resolvedType, RootExpressionDefault.SELF)
            }
        }
    }

    private fun trRuleForRuleItemEmbedded(ruleItem: Embedded, forProperty: Boolean): AsmTransformationRule {
        val g2ns = transformForEmbedded(ruleItem)
        val g2rs = g2ns.g2rs!!
        // N1, rule-types review Q2: the embedded item has the type of the rule that runs, also of a rule written for it in the transform
        this.configuration?.writtenRuleTypeOrNull(g2ns.grammar.qualifiedName, ruleItem.embeddedGoalName)?.let { return asmTransformationRule(it, RootExpressionDefault.SELF) }
        // the goal may be a rule the embedded grammar inherits from a grammar it extends: its type is found where the rule is owned
        val t = g2rs.findTypeForRuleName(ruleItem.embeddedGoalName)
            ?: ruleItem.embeddedGrammarReference.resolved?.findAllGrammarRuleOrNull(ruleItem.embeddedGoalName)?.let { gr -> g2rs.ownerFor(gr).findTypeForRuleName(gr.name) }
            ?: error("Internal error: type for '${ruleItem.embeddedGoalName}' not found")
//        val t = g2ns.tpNs!!.findVisibleTypeForGrammarRuleOrNull(ruleItem.embeddedGoalName) ?: error("Internal error: type for '${ruleItem.embeddedGoalName}' not found")
        return asmTransformationRule(t, RootExpressionDefault.SELF)
    }

    private fun trRuleForRuleItemChoice(choice: Choice, forProperty: Boolean): AsmTransformationRule {
        // A27b: an inline choice has the type and value of the same choice written as a rule: each alternative gives its value (a literal its String)
        val subtypeTransforms = choice.alternative.map {
            val itemTr = trRuleForRuleItem(it, false)
            when (it) {
                is Concatenation -> itemTr
                else -> {
                    val expr = WithExpressionDefault(withContext = EXPRESSION_CHILD(0), expression = itemTr.expression)
                    asmTransformationRule(itemTr.resolvedType, expr)
                }
            }
        }
        val ca = ChoiceAlternativeTypes(subtypeTransforms.map { it.resolvedType })
        val valueTypes = ca.values
        val valueExpr = choiceValueExpression(choice, subtypeTransforms)
        val single = ca.singleOrNull()
        return when {
            valueTypes.isEmpty() -> StdLibDefault.NothingType.toNoActionTrRule()

            null != single -> asmTransformationRule(ca.withNullability(single), valueExpr)

            valueTypes.all { it == StdLibDefault.String } -> asmTransformationRule(ca.withNullability(StdLibDefault.String), valueExpr)

            valueTypes.all { it.resolvedDefinition is DataType } -> {
                val name = typeNameForChoiceItem(choice)
                val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                    valueTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                }
                asmTransformationRule(ca.withNullability(unionType.type()), valueExpr)
            }

            valueTypes.all { it.isListOrListSeparated } -> asmTransformationRule(ca.withNullability(typeForChoiceOfLists(valueTypes)), valueExpr)

            valueTypes.all { it.resolvedDefinition is TupleType } && valueTypes.allTupleTypesMatch() -> {
                val t = valueTypes.first()
                ca.withNullability(t).toWhenAlternativeTrRule(subtypeTransforms)
            }

            else -> {
                val name = typeNameForChoiceItem(choice)
                val unionType = grammarTypeNamespace.findOwnedUnionTypeOrCreate(name) { ut ->
                    valueTypes.distinctAlternatives().forEach { ut.addAlternative(it) }
                }
                asmTransformationRule(
                    type = ca.withNullability(unionType.type()),
                    expression = whenAlternativeExpression(subtypeTransforms)
                )
            }
        }.also { it.setUnionMemberIndexFor(subtypeTransforms) }
    }

    private var tupleCount = 0
    private fun trRuleForRuleItemConcatenation(ruleItem: RuleItem, items: List<RuleItem>): AsmTransformationRule {
        //To avoid recursion issue, create and cache type & tr-rule before creating assignments
        val assignments = mutableListOf<VariableAssignmentStatement>()
        val typeArgs = mutableListOf<TypeArgumentNamed>()
        val ti = grammarTypeNamespace.createTupleTypeInstance(typeArgs, false)
        val tr = asmTransformationRule(ti, CreateTupleExpressionDefault(assignments))
        this._grRuleItemToTrRule[ruleItem] = tr

        //create dummy DataType to hold property defs
        val ttSub = object : StructuredTypeSimpleAbstract() {
            override val namespace: TypesNamespace = grammarTypeNamespace
            override val name: SimpleName = SimpleName("TupleTypeSubstitute-${tupleCount++}")

            override fun signature(context: TypesNamespace?, currentDepth: Int): String {
                TODO("not implemented")
            }

            override fun findInOrCloneTo(other: TypesDomain): StructuredType {
                TODO("not implemented")
            }
        }
        //val ttSub = DataTypeSimple(grammarTypeNamespace, SimpleName("TupleTypeSubstitute-${tupleCount++}"))
        val asses = items.mapIndexedNotNull { idx, it -> createPropertyDeclarationAndAssignment(ttSub, it, idx) }
        val props = ttSub.property
        //grammarTypeNamespace.removeDefinition(ttSub)

        assignments.addAll(asses)
        typeArgs.addAll(props.map { TypeArgumentNamedSimple(it.name, it.typeInstance, compositeIfCanHoldObject(it.typeInstance)) })

        // DP48d: no item gives a property: 'tuple { }', the empty tuple
        return tr
    }

    private fun trRuleForRuleItemOptional(ruleItem: OptionalItem, forProperty: Boolean): AsmTransformationRule {
        val trRule = trRuleForRuleItem(ruleItem.item, forProperty) //TODO: could cause recursion overflow
        return when (trRule.resolvedType.resolvedDefinition) {
            StdLibDefault.NothingType.resolvedDefinition -> StdLibDefault.NothingType.toNoActionTrRule()

            else -> {
                val optType = trRule.resolvedType.nullable()
                val expr = when (ruleItem.item) {
                    //is Choice -> WithExpressionSimple(withContext = EXPRESSION_CHILD(0), expression = trRule.expression)
                    //is OptionalItem -> WithExpressionSimple(withContext = EXPRESSION_CHILD(0), expression = trRule.expression)
                    //is SimpleList -> WithExpressionSimple(withContext = EXPRESSION_CHILD(0), expression = trRule.expression)
                    //is SeparatedList -> WithExpressionSimple(withContext = EXPRESSION_CHILD(0), expression = trRule.expression)
                    // is Group -> WithExpressionSimple(withContext = EXPRESSION_CHILD(0), expression = trRule.expression)
                    // else -> trRule.expression //EXPRESSION_CHILD(0)
                    else -> WithExpressionDefault(withContext = EXPRESSION_CHILD(0), expression = trRule.expression)
                }
                val optTr = asmTransformationRule(optType, expr)
                _grRuleItemToTrRule[ruleItem] = optTr
                optTr
            }
        }
    }

    private fun trRuleForRuleItemListSimple(ruleItem: SimpleList, forProperty: Boolean): AsmTransformationRule {
        // There will be an extra pseudo node for the list
        //  multi { items ...  }
        val listItem = ruleItem.item
        val (tr, itemType) = when (listItem) {
            is NonTerminal -> {
                // assign type to rule item before getting arg types to avoid recursion overflow
                val typeArgs = mutableListOf<TypeArgument>()
                val ti = StdLibDefault.List.type(typeArgs)
                val tr = asmTransformationRule(ti, RootExpressionDefault("children"))
                _grRuleItemToTrRule[ruleItem] = tr
                val trRuleForItem = trRuleForRuleItem(ruleItem.item, forProperty)
                typeArgs.add(trRuleForItem.resolvedType.asTypeArgument)
                Pair(tr, trRuleForItem.resolvedType.resolvedDefinition)
            }

            else -> {
                // assign type to rule item before getting arg types to avoid recursion overflow
                val typeArgs = mutableListOf<TypeArgument>()
                val ti = StdLibDefault.List.type(typeArgs)
                val nav = mutableListOf<NavigationPart>()
                val exp = NavigationExpressionDefault(
                    RootExpressionDefault("children"),
                    nav
                )
                val tr = asmTransformationRule(ti, exp)
                _grRuleItemToTrRule[ruleItem] = tr
                val trRuleForItem = trRuleForRuleItem(ruleItem.item, forProperty)
                nav.add(
                    MethodCallDefault(
                        "map", listOf(
                            LambdaExpressionDefault(
                                listOf("it"),
                                WithExpressionDefault(
                                    RootExpressionDefault("it"),
                                    trRuleForItem.expression
                                )
                            )
                        )
                    )
                )
                typeArgs.add(trRuleForItem.resolvedType.asTypeArgument)
                Pair(tr, trRuleForItem.resolvedType.resolvedDefinition)
            }
        }

        return when (itemType) {
            StdLibDefault.NothingType.resolvedDefinition -> {
                _grRuleItemToTrRule.remove(ruleItem)
                StdLibDefault.NothingType.toNoActionTrRule()
            }

            else -> tr
        }
    }

    private fun trRuleForRuleItemListSeparated(ruleItem: SeparatedList, forProperty: Boolean): AsmTransformationRule {
        // assign type to rule item before getting arg types to avoid recursion overflow
        val typeArgs = mutableListOf<TypeArgument>()
        val t = StdLibDefault.ListSeparated.type(typeArgs).toListTrRule() //TODO: needs action for sep-lists!
        _grRuleItemToTrRule[ruleItem] = t
        val trRuleForItem = trRuleForRuleItem(ruleItem.item, forProperty)
        // as for the type (typeForRuleItemListSeparated): whether the separator gives a value is a question about properties
        val trRuleForSep = trRuleForRuleItem(ruleItem.separator, true)
        val sepGivesNoValue = trRuleForSep.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition || !givesProperty(ruleItem.separator)
        return when {
            trRuleForItem.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> {
                _grRuleItemToTrRule.remove(ruleItem)
                StdLibDefault.NothingType.toNoActionTrRule()
            }

            // a group item is a pseudo node, its value comes from its own transform (TF5)
            sepGivesNoValue && ruleItem.item is Group -> {
                val exp = NavigationExpressionDefault(
                    RootExpressionDefault("children"),
                    listOf(
                        PropertyCallDefault("items"),
                        MethodCallDefault("map", listOf(LambdaExpressionDefault(listOf("it"), WithExpressionDefault(RootExpressionDefault("it"), trRuleForItem.expression))))
                    )
                )
                val lt = asmTransformationRule(StdLibDefault.List.type(listOf(trRuleForItem.resolvedType.asTypeArgument)), exp)
                _grRuleItemToTrRule[ruleItem] = lt
                lt
            }

            sepGivesNoValue -> {
                val lt = StdLibDefault.List.type(listOf(trRuleForItem.resolvedType.asTypeArgument)).toSListItemsTrRule()
                _grRuleItemToTrRule[ruleItem] = lt
                lt
            }

            // a group item or separator is a pseudo node, its value comes from its own transform (TF5),
            // rule and leaf items/separators already have their values
            ruleItem.item is Group || ruleItem.separator is Group -> {
                setListSeparatedTypeArguments(typeArgs, trRuleForItem.resolvedType, trRuleForSep.resolvedType)
                fun mapLambda(tr: AsmTransformationRule) = LambdaExpressionDefault(listOf("it"), WithExpressionDefault(RootExpressionDefault("it"), tr.expression))
                val exp = NavigationExpressionDefault(
                    RootExpressionDefault("children"),
                    listOf(MethodCallDefault("mapSeparated", listOf(mapLambda(trRuleForItem), mapLambda(trRuleForSep))))
                )
                val tr = asmTransformationRule(t.resolvedType, exp)
                _grRuleItemToTrRule[ruleItem] = tr
                tr
            }

            else -> {
                setListSeparatedTypeArguments(typeArgs, trRuleForItem.resolvedType, trRuleForSep.resolvedType)
                t
            }
        }
    }

    private fun trRuleForRuleItemGroup(group: Group, forProperty: Boolean): AsmTransformationRule {
        val content = group.groupedContent
        val one = groupOfOneContent(group)
        return when {
            content is Choice -> trRuleForRuleItemChoice(content, forProperty)
            // C12c: brackets around one item change nothing, the value is that of the item (in the group's node, or its child[0])
            null != one -> {
                val inner = trRuleForRuleItem(one, forProperty)
                when {
                    inner.resolvedType.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition -> inner
                    groupNodeIsContentNode(group) -> asmTransformationRule(inner.resolvedType, inner.expression)
                    else -> asmTransformationRule(inner.resolvedType, WithExpressionDefault(withContext = EXPRESSION_CHILD(0), expression = inner.expression))
                }
            }
            else -> {
                // val contentTr = trRuleForGroupContent(group, content)
                val items = when (content) {
                    is Concatenation -> content.items
                    else -> listOf(content)
                }
                trRuleForRuleItemConcatenation(group, items)
            }
        }
    }
    /*
        private fun trRuleForGroupContent(group:Group, content:RuleItem) = when (content) {
            is EmptyRule -> trRuleForRuleItemConcatenation(group, emptyList())
            is Terminal -> trRuleForRuleItemConcatenation(group, listOf(content))
            is NonTerminal -> trRuleForRuleItemConcatenation(group,listOf(content))
            is Embedded -> trRuleForRuleItemConcatenation(group,listOf(content))
            is Concatenation -> trRuleForRuleItemConcatenation(group,content.items)
            //is Choice -> trRuleForRhsChoice(rhs, gr)
            is OptionalItem -> trRuleForRuleItemConcatenation(group,listOf(content.item))
            is SimpleList -> trRuleForRuleItemConcatenation(group,listOf(content))
            is SeparatedList -> trRuleForRhsListSeparated(gr, rhs)
            is Group -> trRuleForRhsGroup(gr, rhs)
            else -> error("Internal error, unhandled subtype of rule '${gr.name}'.rhs '${rhs::class.simpleName}' when creating TypeNamespace from grammar '${grammar.qualifiedName}'")
        }
        */

    /**
     * the property (and its assignment) for [ruleItem], the item at [childIndex] of a concatenation;
     * [childAccess] is where its value is in the parse node (child[childIndex], or inside a group of one item, C12c)
     */
    private fun createPropertyDeclarationAndAssignment(
        et: StructuredType, ruleItem: RuleItem, childIndex: Int,
        childAccess: Expression = EXPRESSION_CHILD(childIndex)
    ): VariableAssignmentStatement? {
        val groupContent = groupOfOneContent(ruleItem)
        return when {
            // C12c: '(b)' gives the property that 'b' gives, with the same name
            null != groupContent -> createPropertyDeclarationAndAssignment(et, groupContent, childIndex, groupContentAccess(ruleItem as Group, childAccess))
            else -> when (ruleItem) {
                // Empty and Terminals do not create properties
                is EmptyRule -> null
                is Terminal -> null
                // diff result for non-terms that are refs to Lists or Optional
                is NonTerminal -> {
                    val refRule = ruleItem.referencedRuleOrNull(this.grammar)
                    createPropertyDeclarationAndAssignmentForReferencedRule(refRule, et, ruleItem, childIndex, childAccess)
                }

                else -> {
                    val tr = trRuleForRuleItem(ruleItem, true)
                    val rhs = when (ruleItem) {
                        is Terminal,
                        is NonTerminal -> childAccess // contraction of with(child[i]) $self
                        else -> WithExpressionDefault(
                            withContext = childAccess,
                            expression = tr.expression
                        )
                    }
                    val n = when (ruleItem) {
                        is OptionalItem -> propertyNameFor(transparentItem(ruleItem.item), tr.resolvedType.resolvedDefinition)
                        is ListOfItems -> propertyNameFor(transparentItem(ruleItem.item), tr.resolvedType.resolvedDefinition)
                        else -> propertyNameFor(ruleItem, tr.resolvedType.resolvedDefinition)
                    }
                    val ass = when {
                        tr.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                        !givesProperty(ruleItem) -> null // DP48d
                        else -> createUniquePropertyDeclarationAndAssignment(et, n, tr.resolvedType, childIndex, rhs)
                    }
                    ass
                }
            }
        }
    }

    /** C12c: the item inside any groups of one item ('((b))' is 'b') */
    private fun transparentItem(item: RuleItem): RuleItem = groupOfOneContent(item)?.let { transparentItem(it) } ?: item

    private fun createPropertyDeclarationAndAssignment_old(et: StructuredType, ruleItem: RuleItem, childIndex: Int): VariableAssignmentStatement? {
        //val et: StructuredType = cor.resolvedType.declaration as StructuredType
        return when (ruleItem) {
            is EmptyRule -> null
            is Terminal -> null //createUniquePropertyDeclaration(et, UNNAMED_STRING_VALUE, propType)
            is Embedded -> createPropertyDeclarationForEmbedded(et, ruleItem, childIndex)

            is NonTerminal -> {
                val refRule = ruleItem.referencedRuleOrNull(this.grammar)
                createPropertyDeclarationAndAssignmentForReferencedRule(refRule, et, ruleItem, childIndex)
            }

            is Concatenation -> TODO("Concatenation")
            is Choice -> {
                val tr = trRuleForRuleItem(ruleItem, true)
                when (tr.resolvedType.resolvedDefinition) {
                    StdLibDefault.NothingType.resolvedDefinition -> null
                    else -> {
                        val n = propertyNameFor(ruleItem, tr.resolvedType.resolvedDefinition)
                        val rhs = tr.expression
                        createUniquePropertyDeclarationAndAssignment(et, n, tr.resolvedType, childIndex, rhs)
                    }
                }
            }

            is OptionalItem -> {
                val t = trRuleForRuleItem(ruleItem, true)
                when {
                    t.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                    else -> {
                        val pName = propertyNameFor(ruleItem.item, t.resolvedType.resolvedDefinition)
                        val exp = when (ruleItem.item) {
                            // is EmptyRule, is Terminal, is NonTerminal -> t.expression
                            else -> WithExpressionDefault(withContext = EXPRESSION_CHILD(childIndex), expression = t.expression)
                        }
                        createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, exp)
                    }
                }
            }

            is SimpleList -> {
                val t = trRuleForRuleItem(ruleItem, true)
                when {
                    t.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                    else -> {
                        val pName = propertyNameFor(ruleItem.item, t.resolvedType.resolvedDefinition)
                        val rhs = when {
                            else -> WithExpressionDefault(
                                EXPRESSION_CHILD(childIndex),
                                t.expression
                            )
                        }
                        //createUniquePropertyDeclarationAndAssignment(et, cor, pName, t.resolvedType, childIndex, EXPRESSION_CHILDREN)
                        createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, rhs)
                    }
                }
            }

            is SeparatedList -> {
                val t = trRuleForRuleItem(ruleItem, true)
                when {
                    t.resolvedType.resolvedDefinition == StdLibDefault.NothingType.resolvedDefinition -> null
                    else -> {
                        val pName = propertyNameFor(ruleItem.item, t.resolvedType.resolvedDefinition)
                        createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, EXPRESSION_CHILDREN)
                    }
                }
            }

            is Group -> {
                val gt = trRuleForRuleItemGroup(ruleItem, true)
                when (gt.resolvedType.resolvedDefinition) {
                    StdLibDefault.NothingType.resolvedDefinition -> null
                    else -> {
                        val content = ruleItem.groupedContent
                        val pName = when (content) {
                            is Choice -> propertyNameFor(content, gt.resolvedType.resolvedDefinition)
                            else -> propertyNameFor(ruleItem, gt.resolvedType.resolvedDefinition)
                        }
                        val rhs = WithExpressionDefault(
                            withContext = EXPRESSION_CHILD(childIndex),
                            expression = gt.expression
                        )
                        createUniquePropertyDeclarationAndAssignment(et, pName, gt.resolvedType, childIndex, rhs)
                    }
                }
            }

            else -> error("Internal error, unhandled subtype of ConcatenationItem")
        }
    }

    private fun createPropertyDeclarationAndAssignmentForReferencedRule(
        refRule: GrammarRule?,
        et: StructuredType,
        ruleItem: SimpleItem,
        childIndex: Int,
        childAccess: Expression = EXPRESSION_CHILD(childIndex)
    ): VariableAssignmentStatement? {
        // N1, R4 (David 31 Dec 2026): a rule with a written rule always gives a property, of the written rule's type
        refRule?.let { writtenRuleTypeOrNull(it) }?.let { written ->
            return createUniquePropertyDeclarationAndAssignment(et, propertyNameFor(ruleItem, written.resolvedDefinition), written, childIndex, childAccess)
        }
        val rhs = refRule?.rhs
        return when (rhs) {
            /*
            is Terminal -> {
                val t = SimpleTypeModelStdLib.String
                val pName = propertyNameFor(et, ruleItem, SimpleTypeModelStdLib.String.declaration)
                createUniquePropertyDeclarationAndAssignment(et, pName, t, childIndex, EXPRESSION_CHILD(childIndex)) // with(child[i]) $self
            }

            is NonTerminal -> {
                val propType = trRuleForRuleItem(ruleItem, true).resolvedType
                val pName = propertyNameFor(et, ruleItem, propType.declaration)
                createUniquePropertyDeclarationAndAssignment(et, pName, propType, childIndex, EXPRESSION_CHILD(childIndex)) // with(child[i]) $self
            }

            is Concatenation -> {
                error("Should never happen")
                //val t = trRuleForRuleItem(ruleItem, true)
                //val pName = propertyNameFor(et, ruleItem, t.resolvedType.declaration)
                //createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, EXPRESSION_CHILD(childIndex))
            }
*/
            // If rhs is directly  List
            is ListOfItems -> {
                val ignore = when (rhs) {
                    is SimpleList -> when (transparentItem(rhs.item)) {
                        is Terminal -> true
                        else -> false
                    }

                    is SeparatedList -> when (transparentItem(rhs.item)) {
                        is Terminal -> true
                        else -> false
                    }

                    else -> error("Internal Error: not handled ${rhs::class.simpleName}")
                }
                if (ignore) {
                    null
                } else {
                    val propTr = trRuleForRuleItem(rhs, true) //to get list type
                    val pName = propertyNameFor(ruleItem, propTr.resolvedType.resolvedDefinition)
                    val colItem = when (rhs) {
                        is SimpleList -> rhs.item
                        is SeparatedList -> rhs.item
                        else -> error("Internal Error: not handled ${rhs::class.simpleName}")
                    }
                    val colPName = propertyNameFor(colItem, propTr.resolvedType.resolvedDefinition)
                    // A33: a list rule's value is the list (no data type), unless its items give no value (then an object with no properties)
                    val refRuleType = ownerFor(refRule).findTypeForRuleName(refRule.name)
                    val value = when {
                        propTr.resolvedType.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinition -> null
                        true == refRuleType?.isListOrListSeparated -> childAccess
                        else -> NavigationExpressionDefault(start = childAccess, parts = listOf(PropertyCallDefault(colPName.value)))
                    }
                    value?.let { createUniquePropertyDeclarationAndAssignment(et, pName, propTr.resolvedType, childIndex, it) }
                }
            }

            //is Choice -> {
            //    error("Should never happen")
            // val choiceTr = trRuleForRhsChoice(rhs, refRule) //pName, rhs.alternative)
            // val pName = propertyNameFor(et, ruleItem, choiceTr.resolvedType.declaration)
            // val expr = choiceTr.expression
            // createUniquePropertyDeclarationAndAssignment(et, pName, choiceTr.resolvedType, childIndex, WithExpressionSimple(withContext = EXPRESSION_CHILD(childIndex), expression = expr))
            //}

            else -> {
                val propType = trRuleForRuleItem(ruleItem, true)
                val pName = propertyNameFor(ruleItem, propType.resolvedType.resolvedDefinition)
                createUniquePropertyDeclarationAndAssignment(et, pName, propType.resolvedType, childIndex, childAccess)
            }
        }
    }

    //TODO: combine with above by passing in TypeModel
    private fun createPropertyDeclarationForEmbedded(et: StructuredType, ruleItem: Embedded, childIndex: Int): VariableAssignmentStatement? {
        val g2ns = transformForEmbedded(ruleItem) //TODO: configuration
        val g2rs = g2ns.g2rs!!
        val refRule = ruleItem.referencedRule(ruleItem.embeddedGrammarReference.resolved!!) //TODO: check for null
        val rhs = refRule.rhs
        return when (rhs) {
            is Terminal -> {
                val pName = propertyNameFor(ruleItem, StdLibDefault.String.resolvedDefinition)
                createUniquePropertyDeclarationAndAssignment(et, pName, StdLibDefault.String, childIndex, EXPRESSION_CHILD(childIndex))
            }

            is Concatenation -> {
                val t = g2rs.trRuleForRuleItem(ruleItem, true)
                val pName = propertyNameFor(ruleItem, t.resolvedType.resolvedDefinition)
                createUniquePropertyDeclarationAndAssignment(et, pName, t.resolvedType, childIndex, EXPRESSION_CHILD(childIndex))
            }

            is ListOfItems -> {
                val ignore = when (rhs) {
                    is SimpleList -> when (transparentItem(rhs.item)) {
                        is Terminal -> true
                        else -> false
                    }

                    is SeparatedList -> when (transparentItem(rhs.item)) {
                        is Terminal -> true
                        else -> false
                    }

                    else -> error("Internal Error: not handled ${rhs::class.simpleName}")
                }
                if (ignore) {
                    null
                } else {
                    val propType = g2rs.trRuleForRuleItem(rhs, true) //to get list type
                    val pName = propertyNameFor(ruleItem, propType.resolvedType.resolvedDefinition)
                    createUniquePropertyDeclarationAndAssignment(et, pName, propType.resolvedType, childIndex, EXPRESSION_CHILD(childIndex))
                }
            }

            is Choice -> {
                val choiceType = g2rs.trRuleForRhsChoice(rhs, refRule) //pName, rhs.alternative)
                val pName = propertyNameFor(ruleItem, choiceType.resolvedType.resolvedDefinition)
                createUniquePropertyDeclarationAndAssignment(et, pName, choiceType.resolvedType, childIndex, EXPRESSION_CHILD(childIndex))
            }

            else -> {
                val propType = g2rs.trRuleForRuleItem(ruleItem, true)
                val pName = propertyNameFor(ruleItem, propType.resolvedType.resolvedDefinition)
                createUniquePropertyDeclarationAndAssignment(et, pName, propType.resolvedType, childIndex, EXPRESSION_CHILD(childIndex))
            }
        }
    }

    private fun propertyNameFor(ruleItem: RuleItem, ruleItemType: TypeDefinition): PropertyName {
        return when (configuration) {
            null -> when (ruleItem) {
                is EmptyRule -> error("should not happen")
                is Terminal -> when (ruleItemType) {
                    is PrimitiveType -> UNNAMED_PRIMITIVE_PROPERTY_NAME
                    is CollectionType -> UNNAMED_LIST_PROPERTY_NAME
                    is TupleType -> UNNAMED_TUPLE_PROPERTY_NAME
                    else -> UNNAMED_PRIMITIVE_PROPERTY_NAME
                }

                is Embedded -> PropertyName(ruleItem.embeddedGoalName.value.lower())
                //is Embedded -> "${ruleItem.embeddedGrammarReference.resolved!!.name}_${ruleItem.embeddedGoalName}"
                is NonTerminal -> PropertyName(ruleItem.ruleReference.value)
                is Group -> UNNAMED_GROUP_PROPERTY_NAME
                else -> error("Internal error, unhandled subtype of SimpleItem")
            }

            else -> configuration.propertyNameFor(this.grammar, ruleItem, ruleItemType)
        }
    }

    private val _choiceItemTypeNames = mutableMapOf<Choice, SimpleName>()

    /** the name of the union made for an inline choice; the same each time for the same choice (the types and the transform are made separately) */
    private fun typeNameForChoiceItem(choice: Choice): SimpleName = _choiceItemTypeNames.getOrPut(choice) { nextTypeNameForChoiceItem(choice) }

    private fun nextTypeNameForChoiceItem(choice: Choice): SimpleName {
        val ruleName = choice.owningRule.name
        val nextNum = _unnamedUnionNames.get(ruleName) ?: let {
            _unnamedUnionNames[ruleName] = 1
            1
        }
        _unnamedUnionNames[ruleName] = nextNum + 1
        return SimpleName("${ruleName.value.capitalise}\$$nextNum")
    }

    private fun createUniquePropertyDeclarationAndAssignment(
        et: StructuredType,
//        trRule: TransformationRuleAbstract,
        name: PropertyName,
        type: TypeInstance,
        childIndex: Int,
        rhsExpression: Expression
    ): VariableAssignmentStatement? {
        val uniqueName = createUniquePropertyNameFor(et, name)
        // M6: a supplied type is not changed; a property it lacks, or whose type the value does not conform to, is not set (error given)
        suppliedPropertyOrError(et, uniqueName, type)?.let { (ok, _) -> if (ok.not()) return null }
        // 'cmp' is removed once all types are built if the type cannot hold an object with identity (TP4), see finaliseBuilderComposite
        // 'var': a stored property says 'val' or 'var' (David 26 Dec 2026), the properties of generated types can be changed
        val characteristics = setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE)
        // a property already declared by the user (types given for the grammar namespace) is used as declared
        if (null == et.findOwnedPropertyOrNull(uniqueName)) {
            et.appendPropertyStored(uniqueName, type, characteristics).also { markDerived(it); markBuilderComposite(it) }
        }
        //(trRule as TransformationRuleAbstract).appendAssignment(lhsPropertyName = uniqueName, rhs = rhsExpression)
        val variable = VariableDefinitionDefault(uniqueName.value, null)
        val pd = et.findOwnedPropertyOrNull(uniqueName)
        return when (pd) {
            null -> VariableAssignmentStatementDefault(variable = variable, rhs = rhsExpression)
            // the references definition may change the property into a 'ref' property (EP36/EP37), then the rule sets its reference: '&p := child[i]'
            else -> GeneratedPropertyAssignment(variable, rhsExpression, pd, et.qualifiedName)
        }
    }

    private fun createUniquePropertyNameFor(et: StructuredType, name: PropertyName): PropertyName {
        val key = Pair(et, name)
        val nameCount = this._uniquePropertyNames[key]
        val uniqueName = if (null == nameCount) {
            this._uniquePropertyNames[key] = 2
            name
        } else {
            this._uniquePropertyNames[key] = nameCount + 1
            PropertyName("${name.value}$nameCount")
        }
        return uniqueName
    }
}

/**
 * an assignment of a generated transform rule to a property derived from the grammar: the references definition may change the property
 * into a 'ref' property (EP36/EP37), then the rule sets its reference, '&p := child[i]' (DP32.7, David 30 Dec 2026).
 * The processor works on a copy of the generated types, so it sets [setsReference] once the references definition is known
 * (see [markGeneratedReferenceAssignments]).
 */
internal class GeneratedPropertyAssignment(
    variableDefinition: VariableDefinition,
    rhs: Expression,
    private val property: PropertyDeclaration,
    val ownerQualifiedName: QualifiedName
) : VariableAssignmentStatement by VariableAssignmentStatementDefault(variable = variableDefinition, rhs = rhs) {
    var setsReference: Boolean = false
    val propertyName: PropertyName get() = property.name
    override val isReference: Boolean get() = setsReference || property.isReference
    override fun asString(indent: Indent, imports: List<Import>): String = VariableAssignmentStatementDefault(variable, rhs, isReference).asString(indent, imports)
    override fun toString(): String = VariableAssignmentStatementDefault(variable, rhs, isReference).toString()
}

/**
 * DP32.7 (David 30 Dec 2026): each assignment of a generated rule in [rules] to a property that is a 'ref' property in [types]
 * (changed by the references definition, EP36) sets its reference, '&p := e'
 */
internal fun markGeneratedReferenceAssignments(rules: List<AsmTransformationRule>, types: TypesDomain) {
    fun walk(e: Expression?) {
        when (e) {
            null -> Unit
            is CreateObjectExpression -> {
                (e.constructorArguments + e.propertyAssignments).forEach { a ->
                    if (a is GeneratedPropertyAssignment) {
                        val owner = types.findTypeByQualifiedNameOrNull(a.ownerQualifiedName) as? StructuredType
                        if (true == owner?.findAllPropertyOrNull(a.propertyName)?.isReference) a.setsReference = true
                    }
                    walk(a.rhs)
                }
            }
            is CreateTupleExpression -> e.propertyAssignments.forEach { walk(it.rhs) }
            is WithExpression -> { walk(e.withContext); walk(e.expression) }
            is WhenExpression -> { walk(e.subject); e.options.forEach { walk(it.condition); walk(it.expression) }; walk(e.elseOption.expression) }
            is GroupExpression -> walk(e.expression)
            is CastExpression -> walk(e.expression)
            else -> Unit
        }
    }
    rules.forEach { walk(it.expression) }
}
