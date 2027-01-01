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

package net.akehurst.language.m2mTransform.asm

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.asm.DefinitionAbstract
import net.akehurst.language.base.asm.DomainAbstract
import net.akehurst.language.base.asm.NamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.base.asm.optionsAsString
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.asm.NamedTypeReferenceDefault
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.m2mTransform.api.*
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.math.exp

class M2mTransformDomainDefault(
    override val name: SimpleName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    namespace: List<M2mTransformNamespace> = emptyList()
) : M2mTransformDomain, DomainAbstract<M2mTransformNamespace, M2mTransformRuleSet>(namespace, options) {

    override val allTransformRuleSet: List<M2mTransformRuleSet> get() = allDefinitions
    override val allTransformTest: List<M2mTransformTest> get() = namespace.flatMap { it.testDefinition }

    override fun findNamespaceOrCreate(qualifiedName: QualifiedName, imports: List<Import>): M2mTransformNamespace {
        TODO("not implemented")
    }

    override fun findTestDefinitionByQualifiedNameOrNull(qualifiedName: QualifiedName): M2mTransformTest? {
        return (findNamespaceOrNull(qualifiedName.front) as? M2mTransformNamespace)?.findOwnedTestDefinitionOrNull(qualifiedName.last)
    }
}

class M2mTransformNamespaceDefault(
    override val qualifiedName: QualifiedName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    import: List<Import> = mutableListOf()
) : M2mTransformNamespace, NamespaceAbstract<M2mTransformRuleSet>(options, import) {

    override val testDefinition: List<M2mTransformTest> get() = _testDefinition.values.toList()

    protected val _testDefinition = linkedMapOf<SimpleName, M2mTransformTest>() //order is important

    override fun createOwnedTransformRuleSet(
        name: SimpleName,
        extends: List<M2MTransformDefinition>,
        options: OptionHolder
    ): M2mTransformRuleSet {
        TODO("not implemented")
    }

    override fun findOwnedTestDefinitionOrNull(simpleName: SimpleName): M2mTransformTest? {
        return _testDefinition[simpleName]
    }

    override fun addTestDefinition(value: M2mTransformTest) {
        check(_testDefinition.containsKey(value.name).not()) { "M2mTransformNamespace '${qualifiedName}' already contains a test definition named '${value.name}'" }
        _testDefinition[value.name] = value
    }

    /** like the namespace of Base, but the definitions in their order (not sorted), then the tests */
    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("namespace $qualifiedName\n")
        val newIndent = indent.inc
        sb.append(optionsAsString(options, newIndent))
        import.forEach { sb.append("${newIndent}import ${it.value}\n") }
        val defs = (definition + testDefinition).joinToString(separator = "\n") { "$newIndent${it.asString(newIndent, import)}" }
        sb.append(defs)
        return sb.toString()
    }

    override fun merge(value: Namespace<M2mTransformRuleSet>) {
        super.merge(value) // imports added, rule sets cannot be cloned
        check((value as M2mTransformNamespace).testDefinition.isEmpty()) {
            "Cannot merge namespace '${qualifiedName}': its test definitions (${value.testDefinition.joinToString { "'${it.name}'" }}) cannot be cloned into another namespace"
        }
    }
}

class M2mTransformRuleSetDefault(
    override val namespace: M2mTransformNamespace,
    override val name: SimpleName,
    override val domainParameter: List<DomainParameter>,
    argExtends: List<DefinitionReference<M2mTransformRuleSet>> = emptyList(),
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap()),
) : M2mTransformRuleSet, DefinitionAbstract<M2mTransformRuleSet>() {

    override val extends: List<DefinitionReference<M2mTransformRuleSet>> = argExtends.toMutableList()
    override val importTypes: List<Import> = mutableListOf()
    override val topRule: List<M2mTransformRule> get() = allRule.filter { it.isTop }
    override val rule: List<M2mTransformRule> = mutableListOf()
    override val allRule: List<M2mTransformRule> get() = allRuleVisiting(mutableListOf()).values.toList()

    override fun findOwnedDomainParameterOrNull(domainRef: DomainReference): DomainParameter? = domainParameter.firstOrNull { it.name == domainRef }
    override fun findOwnedRuleOrNull(name: SimpleName): M2mTransformRule? = rule.lastOrNull { it.name == name }
    override fun findAllRuleOrNull(name: SimpleName): M2mTransformRule? = findOwnedRuleOrNull(name) ?: findInheritedRuleVisiting(name, mutableListOf(this))

    private fun findInheritedRuleVisiting(name: SimpleName, visited: MutableList<M2mTransformRuleSet>): M2mTransformRule? {
        // as allRule: a later extended transform replaces a rule of an earlier one
        extends.asReversed().forEach { ref ->
            val sup = ref.resolved
            val found = when {
                null == sup -> null
                visited.any { it === sup } -> null
                sup is M2mTransformRuleSetDefault -> {
                    visited.add(sup)
                    sup.findOwnedRuleOrNull(name) ?: sup.findInheritedRuleVisiting(name, visited)
                }
                else -> sup.findAllRuleOrNull(name)
            }
            if (null != found) return found
        }
        return null
    }

    /** an extends cycle is an error found by the semantic analyser, here a transform already visited is skipped */
    private fun allRuleVisiting(visited: MutableList<M2mTransformRuleSet>): Map<SimpleName, M2mTransformRule> {
        visited.add(this)
        val result = linkedMapOf<SimpleName, M2mTransformRule>()
        extends.forEach { ref ->
            val sup = ref.resolved
            when {
                null == sup -> Unit
                visited.any { it === sup } -> Unit
                sup is M2mTransformRuleSetDefault -> result.putAll(sup.allRuleVisiting(visited))
                else -> sup.allRule.forEach { result[it.name] = it }
            }
        }
        rule.forEach { result[it.name] = it }
        return result
    }
    override val domainParameterResolved: Map<DomainReference, TypesDomain> get() = _domainParameterResolved

    init {
        namespace.addDefinition(this)
    }

    private val _domainParameterResolved = mutableMapOf<DomainReference, TypesDomain>()

    override fun addImportType(value: Import) {
        if (this.importTypes.contains(value).not()) {
            (this.importTypes as MutableList).add(value)
        }
    }

    override fun addRule(rule: M2mTransformRule) {
        check(null == this.findOwnedRuleOrNull(rule.name)) { "M2mTransformRuleSet '${qualifiedName}' already contains a rule named '${rule.name}'" }
        (this.rule as MutableList).add(rule)
    }

    override fun resolveDomainParameter(ref: DomainReference, typesDomain: TypesDomain) {
        _domainParameterResolved[ref] = typesDomain
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val params = domainParameter.joinToString(separator = ", ") { "${it.name.value}: ${it.typesDomainName.value}" }
        val ext = when {
            extends.isEmpty() -> ""
            else -> extends.joinToString(separator = ", ", prefix = " : ") { it.reference.asPossiblyQualifiedName.value }
        }
        val bodyIndent = indent.inc
        val sb = StringBuilder()
        sb.append("transform ${name.value}($params)$ext {\n")
        sb.append(optionsAsString(options, bodyIndent))
        importTypes.forEach { sb.append("${bodyIndent}import-types ${it.value}\n") }
        rule.forEach { sb.append("$bodyIndent${it.asString(bodyIndent, imports)}\n") }
        sb.append("$indent}")
        return sb.toString()
    }

    override fun merge(value: M2mTransformRuleSet) {
        check(this.domainParameter == value.domainParameter) { "Domain parameters must match" }
        (extends as MutableList).addAll(value.extends)
        (importTypes as MutableList).addAll(value.importTypes)
        value.rule.forEach {
            if (null != this.findOwnedRuleOrNull(it.name)) {
                error("M2mTransformRuleSet '${qualifiedName}' already contains a rule named '${it.name}', cannot merge another")
            } else {
                addRule(it)
            }
        }
    }
}


data class DomainParameterDefault(
    override val name: DomainReference,
    override val typesDomainName: SimpleName
) : DomainParameter

data class DomainTemplateDefault(
    override val domainRef: DomainReference,
    override val rhs: PropertyTemplateRhs
) : DomainTemplate

data class DomainAssignmentDefault(
    override val domainRef: DomainReference,
    override val expression: Expression
) : DomainAssignment

data class ArgumentAssignmentDefault(
    override val name: SimpleName,
    override val expression: Expression
) : ArgumentAssignment

data class TableRowDefault(
    override val value: List<Expression>
) : TableRow

abstract class M2mTransformRuleAbstract(
) : M2mTransformRule {
    override val parameters: List<VariableDefinition> = mutableListOf()
    override val extends: List<ResolvableReference<ReferenceKey, M2mTransformRule>> = mutableListOf()
    override var isOverride: Boolean = false
    override val domainSignature: List<DomainSignature> = mutableListOf()

    override fun findOwnedDomainSignatureOrNull(domainRef: DomainReference): DomainSignature? = domainSignature.firstOrNull { it.domainRef == domainRef }

    /** 'override'? 'abstract'? 'top'? keyword name params? extends? */
    protected fun headerAsString(keyword: String, indent: Indent, imports: List<Import>): String {
        val ovr = if (isOverride) "override " else ""
        val abs = if (this is M2mTransformAbstractRule) "abstract " else ""
        val top = if (isTop) "top " else ""
        val params = when {
            parameters.isEmpty() -> ""
            else -> parameters.joinToString(separator = ", ", prefix = "(", postfix = ")") { it.asStringDefinition(indent, imports) }
        }
        val ext = when {
            extends.isEmpty() -> ""
            else -> extends.joinToString(separator = ", ", prefix = " : ") { it.reference.asString(".") }
        }
        return "$ovr$abs$top$keyword ${name.value}$params$ext"
    }

    protected fun bodyAsString(header: String, lines: List<String>, indent: Indent): String = when {
        lines.isEmpty() -> "$header { }"
        else -> "$header {\n" + lines.joinToString(separator = "") { "${indent.inc}$it\n" } + "$indent}"
    }

    protected fun signatureOf(domainRef: DomainReference): DomainSignature =
        findOwnedDomainSignatureOrNull(domainRef) ?: error("Rule '${name.value}' has no domain signature for domain '${domainRef.value}'")

    protected fun domainTemplateAsString(dt: DomainTemplate, indent: Indent, imports: List<Import>): String {
        val sig = signatureOf(dt.domainRef).asStringSignature(indent, imports)
        val rhs = dt.rhs
        return when (rhs) {
            is ObjectTemplate -> "$sig ${propertyTemplateBlockAsString(rhs.propertyTemplate, indent)}"
            is PropertyTemplateExpression -> "$sig == ${rhs.expression.asString(indent, imports)}"
            else -> error("A domain template of rule '${name.value}' cannot be a ${rhs::class.simpleName}")
        }
    }

    protected fun whenAndWhereAsString(when_: Expression?, where: List<RuleWhere>, indent: Indent, imports: List<Import>): List<String> {
        val lines = mutableListOf<String>()
        when_?.let { lines.add("when { ${it.asString(indent.inc, imports)} }") }
        if (where.isNotEmpty()) {
            val wIndent = indent.inc.inc
            val calls = where.joinToString(separator = "") { w ->
                val str = when (w) {
                    is Expression -> w.asString(wIndent, imports)
                    else -> error("Unsupported where call ${w::class.simpleName}")
                }
                "$wIndent$str\n"
            }
            lines.add("where {\n$calls${indent.inc}}")
        }
        return lines
    }

    override fun conformsTo(other: M2mTransformRule): Boolean = when {
        other === this -> true
        other == this -> true
        else -> this.extends.any { it.resolved?.conformsTo(other) ?: error("M2mTransformRule '${this.name}' is not Resolved") }
    }
}

data class M2MTransformAbstractRuleDefault(
    override val isTop: Boolean,
    override val name: SimpleName
) : M2mTransformAbstractRule, M2mTransformRuleAbstract() {

    override fun asString(indent: Indent, imports: List<Import>): String =
        bodyAsString(headerAsString("rule", indent, imports), domainSignature.map { it.asStringSignature(indent.inc, imports) }, indent)
}

data class M2MTransformRelationDefault(
    override val isTop: Boolean,
    override val name: SimpleName
) : M2MTransformRelation, M2mTransformRuleAbstract() {

    override val pivot: List<VariableDefinition> = mutableListOf()
    override val domainTemplate: List<DomainTemplate> = mutableListOf()
    override fun findOwnedDomainTemplateOrNull(domainRef: DomainReference): DomainTemplate? = domainTemplate.firstOrNull { it.domainRef == domainRef }

    override var when_: Expression? = null
    override val where = mutableListOf<RuleWhere>()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val lines = pivot.map { "pivot ${it.asStringDefinition(indent.inc, imports)}" } +
                domainTemplate.map { domainTemplateAsString(it, indent.inc, imports) } +
                whenAndWhereAsString(when_, where, indent, imports)
        return bodyAsString(headerAsString("relation", indent, imports), lines, indent)
    }
}

data class M2MTransformMappingDefault(
    override val isTop: Boolean,
    override val name: SimpleName
) : M2MTransformMapping, M2mTransformRuleAbstract() {

    override val pivot: List<VariableDefinition> = mutableListOf()
    override val domainTemplate: List<DomainTemplate> = mutableListOf()
    override fun findOwnedDomainTemplateOrNull(domainRef: DomainReference): DomainTemplate? = domainTemplate.firstOrNull { it.domainRef == domainRef }
    override val domainAssignment: List<DomainAssignment> = mutableListOf()
    override fun findOwnedDomainAssignmentOrNull(domainRef: DomainReference): DomainAssignment? = domainAssignment.firstOrNull { it.domainRef == domainRef }

    override var when_: Expression? = null
    override val where = mutableListOf<RuleWhere>()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val lines = domainTemplate.map { domainTemplateAsString(it, indent.inc, imports) } +
                domainAssignment.map { "${signatureOf(it.domainRef).asStringSignature(indent.inc, imports)} := ${it.expression.asString(indent.inc, imports)}" } +
                whenAndWhereAsString(when_, where, indent, imports)
        return bodyAsString(headerAsString("mapping", indent, imports), lines, indent)
    }
}

data class M2MTransformTableDefault(
    override val isTop: Boolean,
    override val name: SimpleName
) : M2MTransformTable, M2mTransformRuleAbstract() {
    override val row: List<TableRow> = mutableListOf()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val lines = domainSignature.map { "domain ${it.domainRef.value} : ${it.variable.typeRef.asString(indent.inc, imports)}" } +
                row.map { r -> "values " + r.value.joinToString(separator = " to ") { it.asString(indent.inc, imports) } }
        return bodyAsString(headerAsString("table", indent, imports), lines, indent)
    }
}

data class DomainSignatureDefault(
    override val domainRef: DomainReference,
    override val variable: VariableDefinition,
    override val isUnique: Boolean = false
) : DomainSignature {

}

data class VariableDefinitionDefault(
    override val name: SimpleName,
    override val typeRef: TypeReference,
) : VariableDefinition {
    private var _resolvedType: TypeInstance? = null

    override val type: TypeInstance? get() = typeRef.type

    override fun resolveType(tm: TypesDomain): List<LanguageIssue> {
       return typeRef.resolveTypes(tm)
    }
}


abstract class RuleCallAbstract(
    override val ruleName: SimpleName,
    override val ruleArgument: List<ArgumentAssignment>,
    override val domainArgument: List<DomainAssignment>,
) : RuleCall {
    override var resolved: M2mTransformRule? = null

    override fun findOwnedRuleArgumentOrNull(name: SimpleName): ArgumentAssignment? = ruleArgument.firstOrNull { it.name == name }
    override fun findOwnedDomainArgumentOrNull(domainRef: DomainReference): DomainAssignment? = domainArgument.firstOrNull { it.domainRef == domainRef }

    /** 'keyword name(ruleArguments) { domainArguments }' */
    protected fun callAsString(keyword: String, indent: Indent, imports: List<Import>): String {
        val ruleArgs = when {
            ruleArgument.isEmpty() -> ""
            else -> "(" + ruleArgument.joinToString(separator = ", ") { "${it.name.value} := ${it.expression.asString(indent, imports)}" } + ")"
        }
        val domArgs = domainArgument.joinToString(separator = " ") { "${it.domainRef.value} := ${it.expression.asString(indent, imports)}" }
        return "$keyword ${ruleName.value}$ruleArgs { $domArgs }"
    }

    override fun resolveAs(resolved: M2mTransformRule) {
        this.resolved = resolved
    }
}

class RuleWhenRelationHoldsDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
) : RuleWhenRelationHolds, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("related", indent, imports)

    override fun toString(): String = "related ${ruleName.value}(...)"
}

class RuleWhenRelationHoldsForAllDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
) : RuleWhenRelationHoldsForAll, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("related all", indent, imports)

    override fun toString(): String = "related all ${ruleName.value}(...)"
}

class RuleWhenMappingHoldsDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
) : RuleWhenMappingHolds, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("mapped", indent, imports)

    override fun toString(): String = "mapped ${ruleName.value}(...)"
}

class RuleWhenMappingHoldsForAllDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
) : RuleWhenMappingHoldsForAll, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("mapped all", indent, imports)

    override fun toString(): String = "mapped all ${ruleName.value}(...)"
}

class RuleWhereCallRelationDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
) : RuleWhereCallRelation, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("relate", indent, imports)

    override fun toString(): String = "relate ${ruleName.value}(...)"
}

class RuleWhereCallRelationForAllDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
    override val bounds: CallBounds = CallBoundsDefault.ANY,
) : RuleWhereCallRelationForAll, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("relate ${bounds.keyword()}", indent, imports)

    override fun toString(): String = "relate ${bounds.keyword()} ${ruleName.value}(...)"
}

class RuleWhereCallMappingDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
) : RuleWhereCallMapping, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("map", indent, imports)

    override fun toString(): String = "map ${ruleName.value}(...)"
}

class RuleWhereCallMappingForAllDefault(
    ruleName: SimpleName,
    ruleArgument: List<ArgumentAssignment>,
    domainArgument: List<DomainAssignment>,
    override val bounds: CallBounds = CallBoundsDefault.ANY,
) : RuleWhereCallMappingForAll, Expression, RuleCallAbstract(ruleName, ruleArgument, domainArgument) {

    override fun asString(indent: Indent, imports: List<Import>): String = callAsString("map ${bounds.keyword()}", indent, imports)

    override fun toString(): String = "map ${bounds.keyword()} ${ruleName.value}(...)"
}


data class ObjectTemplateDefault(
    override val typeRef: TypeReference,
    override val propertyTemplate: List<PropertyTemplate>
) : ObjectTemplate {

    // used when type is known
    constructor(type: TypeInstance, propertyTemplate: List<PropertyTemplate>) : this(NamedTypeReferenceDefault(type.qualifiedTypeName, emptyList(), type.isNullable), propertyTemplate)

    override fun findOwnedPropertyTemplateOrNull(propertyName: SimpleName): PropertyTemplate? = propertyTemplate.firstOrNull { it.propertyName == propertyName }

    override var identifier: SimpleName? = null

    override val type: TypeInstance? get() = typeRef.type

    override fun setIdentifierValue(value: SimpleName) {
        this.identifier = value
    }

    override fun resolveTypes(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue> {
        return typeRef.resolveTypesIn(tm, namespace) + propertyTemplate.flatMap { it.rhs.resolveTypes(tm, namespace) }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val id = identifier?.let { "${it.value}:" } ?: ""
        return "$id${typeRef.asString(indent, imports)} ${propertyTemplateBlockAsString(propertyTemplate, indent)}"
    }
}

data class CollectionTemplateGapDefault(
    override val name: SimpleName?
) : CollectionTemplateGap {
    override var guide: RuleCall? = null
    override var guideDomain: DomainReference? = null
    override fun setGuide(call: RuleCall?, domain: DomainReference?) {
        this.guide = call
        this.guideDomain = domain
    }

    override fun toString(): String = name?.let { "${it.value}:..." } ?: "..."
}

data class CollectionPartElementDefault(override val element: PropertyTemplateRhs) : CollectionPartElement

data class CollectionPartSegmentDefault(override val segment: CollectionTemplateGap) : CollectionPartSegment

data class CollectionPartCombinationDefault(
    override val kind: CollectionCombinationKind,
    override val part: List<CollectionPart>
) : CollectionPartCombination

/**
 * Without a [combination], [elements] and [gaps] as given. With a [combination], [elements] and [gaps] are its member templates
 * and segments in the order written (the arguments must then be empty, or those same lists); a combination that is a plain
 * sequence (one ',' of members and segments, no two segments side by side) is kept as [elements] and [gaps] only, with no combination,
 * so a template has one form whoever builds it.
 */
class CollectionTemplateDefault(
    elements: List<PropertyTemplateRhs>,
    gaps: List<CollectionTemplateGap?>,
    combination: CollectionPartCombination? = null
) : CollectionTemplate {
    companion object {
        /** without gaps (isSubset false), or with one unnamed gap before the members (isSubset true) */
        fun of(isSubset: Boolean, elements: List<PropertyTemplateRhs>) = CollectionTemplateDefault(
            elements,
            List(elements.size + 1) { i -> if (isSubset && 0 == i) CollectionTemplateGapDefault(null) else null }
        )

        /** the elements and gaps of [c] if it is a plain sequence, else null */
        private fun plainOf(c: CollectionPartCombination): Pair<List<PropertyTemplateRhs>, List<CollectionTemplateGap?>>? {
            if (CollectionCombinationKind.CONCATENATION != c.kind) return null
            val els = mutableListOf<PropertyTemplateRhs>()
            val gs = mutableListOf<CollectionTemplateGap?>()
            var pending: CollectionTemplateGap? = null
            for (p in c.part) {
                when (p) {
                    is CollectionPartElement -> {
                        gs.add(pending); pending = null; els.add(p.element)
                    }

                    is CollectionPartSegment -> {
                        if (null != pending) return null
                        pending = p.segment
                    }

                    else -> return null
                }
            }
            gs.add(pending)
            return Pair(els, gs)
        }

        private fun leaves(p: CollectionPart, els: MutableList<PropertyTemplateRhs>, gs: MutableList<CollectionTemplateGap?>) {
            when (p) {
                is CollectionPartElement -> els.add(p.element)
                is CollectionPartSegment -> gs.add(p.segment)
                is CollectionPartCombination -> p.part.forEach { leaves(it, els, gs) }
                else -> error("Unsupported collection part '$p'")
            }
        }
    }

    /** the parts as written (see [CollectionTemplate.part]) */
    constructor(part: CollectionPartCombination) : this(emptyList(), emptyList(), part)

    override val elements: List<PropertyTemplateRhs>
    override val gaps: List<CollectionTemplateGap?>
    override val combination: CollectionPartCombination?
    override val part: CollectionPartCombination

    init {
        val plain = combination?.let { plainOf(it) }
        when {
            null == combination -> {
                check(gaps.size == elements.size + 1) { "gaps must have one more entry than elements" }
                this.elements = elements
                this.gaps = gaps
                this.combination = null
                this.part = CollectionPartCombinationDefault(CollectionCombinationKind.CONCATENATION, (0..elements.size).flatMap { i ->
                    listOfNotNull(gaps[i]?.let { CollectionPartSegmentDefault(it) }, elements.getOrNull(i)?.let { CollectionPartElementDefault(it) })
                })
            }

            else -> {
                val els = mutableListOf<PropertyTemplateRhs>()
                val gs = mutableListOf<CollectionTemplateGap?>()
                leaves(combination, els, gs)
                check(elements.isEmpty() || elements == els) { "with a combination, the elements are those of the combination" }
                check(gaps.isEmpty() || gaps == gs) { "with a combination, the gaps are the segments of the combination" }
                this.part = combination
                when (plain) {
                    null -> {
                        this.elements = els
                        this.gaps = gs
                        this.combination = combination
                    }

                    else -> {
                        this.elements = plain.first
                        this.gaps = plain.second
                        this.combination = null
                    }
                }
            }
        }
    }

    override fun indexOf(part: CollectionPartElement): Int = elements.indexOfFirst { it === part.element }
    override fun indexOf(part: CollectionPartSegment): Int = gaps.indexOfFirst { it === part.segment }

    override val isSubset: Boolean get() = gaps.any { null != it }

    override var identifier: SimpleName? = null
    override fun setIdentifierValue(value: SimpleName) {
        this.identifier = value
    }

    override fun resolveTypes(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue> {
        return elements.flatMap { it.resolveTypes(tm, namespace) }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val id = identifier?.let { "${it.value}:" } ?: ""
        val elIndent = indent.inc
        if (null != combination) {
            return "$id[\n$elIndent${partAsString(combination, elIndent, imports, null)}\n$indent]"
        }
        // a gap takes the place of the ',' between members
        val lines = mutableListOf<String>()
        for (i in 0..elements.size) {
            gaps[i]?.let { lines.add("$elIndent$it") }
            if (i < elements.size) {
                val needsComma = i + 1 < elements.size && null == gaps[i + 1]
                lines.add("$elIndent${elements[i].asString(elIndent)}" + if (needsComma) "," else "")
            }
        }
        return when {
            lines.isEmpty() -> "$id[ ]"
            else -> "$id[\n" + lines.joinToString(separator = "\n") + "\n$indent]"
        }
    }

    override fun hashCode(): Int = listOf(elements, gaps, combination).hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is CollectionTemplateDefault -> false
        else -> elements == other.elements && gaps == other.gaps && combination == other.combination
    }

    override fun toString(): String = "CollectionTemplateDefault(elements=$elements, gaps=$gaps, combination=$combination)"

    /** a combination is put in parentheses when it is a part of a combination of a different kind (RL7: clear, whatever the precedence) */
    private fun partAsString(part: CollectionPart, indent: Indent, imports: List<Import>, parentKind: CollectionCombinationKind?): String = when (part) {
        is CollectionPartElement -> part.element.asString(indent, imports)
        is CollectionPartSegment -> part.segment.toString()
        is CollectionPartCombination -> {
            val sep = when (part.kind) {
                CollectionCombinationKind.CONCATENATION -> ",\n$indent"
                else -> "\n$indent${part.kind.separator} "
            }
            val inner = part.part.joinToString(separator = sep) { partAsString(it, indent, imports, part.kind) }
            when (parentKind) {
                null -> inner
                else -> "( $inner )"
            }
        }

        else -> error("Unsupported collection part '$part'")
    }
}

data class PropertyTemplateDefault(
    override val propertyName: SimpleName,
    override val rhs: PropertyTemplateRhs,
    override val isReference: Boolean = false
) : PropertyTemplate {

}

class PropertyTemplateExpressionDefault(
    override val expression: Expression
) : PropertyTemplateExpression {
    override var identifier: SimpleName? = null
    override fun setIdentifierValue(value: SimpleName) {
        this.identifier = value
    }

    override fun resolveTypes(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue> {
        //TODO:
        return emptyList()
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val id = identifier?.let { "${it.value}:" } ?: ""
        val exp = expression.asString(indent, imports)
        return "$id$exp"
    }
}


data class M2MTransformTestDefault(
    override val namespace: M2mTransformNamespace,
    override val name: SimpleName,
    override val domainParameter: List<DomainParameter>,
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap()),
) : M2mTransformTest {

    init {
        namespace.addTestDefinition(this)
    }

    override val qualifiedName: QualifiedName get() = namespace.qualifiedName.append(this.name)
    override val testCase: List<M2mTransformTestCase> = mutableListOf()

    override fun findOwnedTestCaseOrNull(name: SimpleName): M2mTransformTestCase? = testCase.firstOrNull { it.name == name }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val params = domainParameter.joinToString(separator = ", ") { "${it.name.value}: ${it.typesDomainName.value}" }
        val caseIndent = indent.inc
        val lineIndent = caseIndent.inc
        val sb = StringBuilder()
        sb.append("transform-test ${name.value}($params) {\n")
        testCase.forEach { tc ->
            sb.append("${caseIndent}test-case ${tc.name.value} {\n")
            tc.domain.forEach { sb.append("${lineIndent}domain ${it.domainRef.value} := ${it.expression.asString(lineIndent, imports)}\n") }
            tc.expectation.forEach { ex ->
                val str = when (ex) {
                    is M2mTransformTestExpectHolds -> {
                        val not = if (ex.holds) "" else "not "
                        val rel = ex.relation?.let { " ${it.value}" } ?: ""
                        val dir = ex.direction?.let { " direction ${it.value}" } ?: ""
                        "expect ${not}holds$rel$dir"
                    }
                    is M2mTransformTestExpectTarget -> "expect target ${ex.domain.value} := ${ex.expression.asString(lineIndent, imports)}"
                }
                sb.append("$lineIndent$str\n")
            }
            sb.append("$caseIndent}\n")
        }
        sb.append("$indent}")
        return sb.toString()
    }

    override fun merge(value: M2mTransformTest) {
        check(this.domainParameter == value.domainParameter) { "Domain parameters must match" }
        value.testCase.forEach {
            if (null != this.findOwnedTestCaseOrNull(it.name)) {
                error("M2mTransformTest '${qualifiedName}' already contains a test-case named '${it.name}', cannot merge another")
            } else {
                (testCase as MutableList).add(it)
            }
        }
    }
}

data class M2mTransformTestCaseDefault(
    override val name: SimpleName
) : M2mTransformTestCase {
    override val domain: List<DomainAssignment> = mutableListOf()
    override val expectation = mutableListOf<M2mTransformTestExpectation>()

    override fun findOwnedDomainOrNull(domainRef: DomainReference): DomainAssignment? = domain.firstOrNull { it.domainRef == domainRef }
}

data class M2mTransformTestExpectHoldsDefault(
    override val holds: Boolean,
    override val relation: SimpleName?,
    override val direction: DomainReference?
) : M2mTransformTestExpectHolds

data class M2mTransformTestExpectTargetDefault(
    override val domain: DomainReference,
    override val expression: Expression
) : M2mTransformTestExpectTarget

// --- asString helpers: the text of the M2mTransform language ---

internal fun VariableDefinition.asStringDefinition(indent: Indent, imports: List<Import>): String = "${name.value}: ${typeRef.asString(indent, imports)}"

internal fun DomainSignature.asStringSignature(indent: Indent, imports: List<Import>): String =
    "${if (isUnique) "unique " else ""}domain ${domainRef.value} ${variable.asStringDefinition(indent, imports)}"

/** '{ p == rhs ... }', one property template per line */
internal fun propertyTemplateBlockAsString(propertyTemplate: List<PropertyTemplate>, indent: Indent): String = when {
    propertyTemplate.isEmpty() -> "{ }"
    else -> {
        val propIndent = indent.inc
        "{\n" + propertyTemplate.joinToString(separator = "\n") { "$propIndent${if (it.isReference) "&" else ""}${it.propertyName.value} == ${it.rhs.asString(propIndent)}" } + "\n$indent}"
    }
}

internal fun optionsAndLinesAsString(lines: List<String>, indent: Indent): String = lines.joinToString(separator = "") { "$indent$it\n" }

/** R3d: the bounds of 'relate all[min..max]' / 'map all[min..max]' / 'opt' */
data class CallBoundsDefault(override val min: Int, override val max: Int?, override val isOpt: Boolean = false) : CallBounds {
    companion object {
        val ANY = CallBoundsDefault(0, null)
        val OPT = CallBoundsDefault(0, 1, true)
    }

    override fun toString(): String = keyword()
}
