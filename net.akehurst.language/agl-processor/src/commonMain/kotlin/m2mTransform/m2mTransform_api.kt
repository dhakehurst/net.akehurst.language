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

package net.akehurst.language.m2mTransform.api

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.ResolvableReference
import kotlin.jvm.JvmExposeBoxed
import kotlin.jvm.JvmInline

import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace

interface M2mTransformDomain : Domain<M2mTransformNamespace, M2mTransformRuleSet> {
    override val namespace: List<M2mTransformNamespace>
    val allTransformRuleSet: List<M2mTransformRuleSet>
    val allTransformTest: List<M2mTransformTest>

    fun findNamespaceOrCreate(qualifiedName: QualifiedName, imports: List<Import>): M2mTransformNamespace
    fun findTestDefinitionByQualifiedNameOrNull(qualifiedName: QualifiedName): M2mTransformTest?

}

interface M2mTransformNamespace : Namespace<M2mTransformRuleSet> {

    val testDefinition: List<M2mTransformTest>

    fun createOwnedTransformRuleSet(name: SimpleName, extends: List<M2MTransformDefinition>, options: OptionHolder): M2mTransformRuleSet

    fun findOwnedTestDefinitionOrNull(simpleName: SimpleName): M2mTransformTest?

    fun addTestDefinition(value: M2mTransformTest)

    override fun merge(value: Namespace<M2mTransformRuleSet>)
}

/**
 * entries in an M2mTransformNamespace, either a RuleSet or a Test
 */
interface M2MTransformDefinition : Definition<M2mTransformRuleSet>

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class DomainReference @JvmExposeBoxed constructor(val value: String)

interface M2mTransformRuleSet : M2MTransformDefinition {
    override val namespace: M2mTransformNamespace

    /** the domain parameters, in the order written; names are unique */
    val domainParameter: List<DomainParameter>
    val domainParameterResolved: Map<DomainReference, TypesDomain>
    val extends: List<DefinitionReference<M2mTransformRuleSet>>

    /**
     * Types in these namespaces can be referenced non-qualified; a simple name that more than one of them has is ambiguous
     * (an ERROR, M2M-048). A name none of them has is looked up in all namespaces of the types domain (see M2mTypeNames).
     */
    val importTypes: List<Import>

    /** the top rules of [allRule] */
    val topRule: List<M2mTransformRule>

    /** the rules defined in this transform, in the order written; names are unique (checked by the semantic analyser) */
    val rule: List<M2mTransformRule>

    /**
     * the rules of this transform and the rules it inherits from the transforms it extends;
     * a rule of this transform replaces an inherited rule with the same name (it is marked 'override')
     */
    val allRule: List<M2mTransformRule>

    fun findOwnedDomainParameterOrNull(domainRef: DomainReference): DomainParameter?

    /** the rule of this transform named [name] */
    fun findOwnedRuleOrNull(name: SimpleName): M2mTransformRule?

    /** the rule of [allRule] named [name] */
    fun findAllRuleOrNull(name: SimpleName): M2mTransformRule?

    fun addImportType(value: Import)
    fun addRule(rule: M2mTransformRule)

    fun resolveDomainParameter(ref: DomainReference, typesDomain: TypesDomain)

    fun merge(value: M2mTransformRuleSet)
}

/** 'name : TypesDomainName' in the parameters of a transform or transform test */
interface DomainParameter {
    val name: DomainReference
    val typesDomainName: SimpleName
}

/** asString gives the rule in the M2mTransform language */
interface M2mTransformRule : Formatable {
    val isTop: Boolean

    /** true if marked 'override': it replaces a rule with the same name inherited from an extended transform */
    val isOverride: Boolean
    val name: SimpleName
    val parameters: List<VariableDefinition>
    /** the rules this rule extends, by name as written (TP6 a: a reference is typed by its target, its key is the name), resolved in the owning rule set */
    val extends: List<ResolvableReference<ReferenceKey, M2mTransformRule>>

    /** the domain signatures, in the order written; domains are unique */
    val domainSignature: List<DomainSignature>

    fun findOwnedDomainSignatureOrNull(domainRef: DomainReference): DomainSignature?

    fun conformsTo(other: M2mTransformRule): Boolean
}

interface DomainSignature {
    val domainRef: DomainReference
    val variable: VariableDefinition

    /** 'unique domain ..' (David 30 Dec 2026): each object of the other domains relates by the rule to only one object of this domain */
    val isUnique: Boolean
}

interface VariableDefinition {
    val name: SimpleName
    val typeRef: TypeReference
    val type: TypeInstance?

    fun resolveType(tm: TypesDomain): List<LanguageIssue>
}

interface M2mTransformAbstractRule : M2mTransformRule {

}

interface M2mTransformPatternRule : M2mTransformRule {
    /** the pivot variables, in the order written; names are unique */
    val pivot: List<VariableDefinition>

    /** the domain templates, in the order written; domains are unique */
    val domainTemplate: List<DomainTemplate>

    val when_: Expression?
    val where: List<RuleWhere>

    fun findOwnedDomainTemplateOrNull(domainRef: DomainReference): DomainTemplate?
}

/** 'domain d v: T rhs' of a relation or mapping: the template [rhs] for domain [domainRef] (its signature is in domainSignature) */
interface DomainTemplate {
    val domainRef: DomainReference
    val rhs: PropertyTemplateRhs
}

/** 'd := expression': the value of [expression] for domain [domainRef] */
interface DomainAssignment {
    val domainRef: DomainReference
    val expression: Expression
}

/** 'name := expression': the value of [expression] for the rule parameter [name] */
interface ArgumentAssignment {
    val name: SimpleName
    val expression: Expression
}

interface RuleCall {
    val ruleName: SimpleName

    /** the arguments for the rule parameters, in the order written; names are unique */
    val ruleArgument: List<ArgumentAssignment>

    /** the values for the domains, in the order written; domains are unique */
    val domainArgument: List<DomainAssignment>

    fun findOwnedRuleArgumentOrNull(name: SimpleName): ArgumentAssignment?
    fun findOwnedDomainArgumentOrNull(domainRef: DomainReference): DomainAssignment?

    var resolved: M2mTransformRule?

    fun resolveAs(resolved: M2mTransformRule)
}

interface RuleWhen : Expression, RuleCall
interface RuleWhenRelationHolds : RuleWhen
interface RuleWhenRelationHoldsForAll : RuleWhen
interface RuleWhenMappingHolds : RuleWhen
interface RuleWhenMappingHoldsForAll : RuleWhen

interface RuleWhere : RuleCall
interface RuleWhereCallRelation : RuleWhere
interface RuleWhereCallRelationForAll : RuleWhereForAll
interface RuleWhereCallMapping : RuleWhere
interface RuleWhereCallMappingForAll : RuleWhereForAll

/** 'relate all' / 'map all', with the bounds on the number of elements related (R3d) */
interface RuleWhereForAll : RuleWhere {
    val bounds: CallBounds
}

/**
 * R3d (David 28 Dec 2026): the bounds of a collection call 'relate all[min..max]' / 'map all[min..max]';
 * [max] null is '*'; plain 'all' is [0..*]; 'opt' is the short form of [0..1] ([isOpt] keeps how it was written).
 * With max <= 1 the value of a domain may be a single (nullable) value instead of a collection: \$nothing is no element.
 */
interface CallBounds {
    val min: Int
    val max: Int?
    val isOpt: Boolean

    /** true if [count] elements are within the bounds */
    fun allows(count: Int): Boolean = count >= min && (null == max || count <= max!!)

    /** at most one element, so a domain value may be a single nullable value */
    val atMostOne: Boolean get() = max.let { null != it && it <= 1 }

    /** 'all', 'all[1..3]', 'all[0..*]' or 'opt' */
    fun keyword(): String = when {
        isOpt -> "opt"
        0 == min && null == max -> "all"
        else -> "all[$min..${max?.toString() ?: "*"}]"
    }
}

interface M2MTransformRelation : M2mTransformPatternRule {

}

/**
 * should only have two domains
 */
interface M2MTransformMapping : M2mTransformPatternRule {
    /**
     * 'domain d v: T := expression': the expression for constructing one domain from the other
     */
    val domainAssignment: List<DomainAssignment>

    fun findOwnedDomainAssignmentOrNull(domainRef: DomainReference): DomainAssignment?
}

interface M2MTransformTable : M2mTransformRule {
    /** the 'values' rows, in the order written */
    val row: List<TableRow>
}

/** 'values e1 to e2 ...': one value for each domain signature of the table, in the same order */
interface TableRow {
    val value: List<Expression>
}

/** asString gives the template in the M2mTransform language */
interface PropertyTemplateRhs : Formatable {
    val identifier: SimpleName?
    fun setIdentifierValue(value: SimpleName)
    /** resolves the type names of the template; a simple name is looked up as seen from [namespace] if given (see TypeReference.resolveTypesIn) */
    fun resolveTypes(tm: TypesDomain, namespace: TypesNamespace? = null): List<LanguageIssue> //TODO: use generic Issues ! and move this to semanticAnalyser
}

interface ObjectTemplate : PropertyTemplateRhs {
    val typeRef: TypeReference
    val type: TypeInstance?

    /** the property templates, in the order written; property names are unique */
    val propertyTemplate: List<PropertyTemplate>

    fun findOwnedPropertyTemplateOrNull(propertyName: SimpleName): PropertyTemplate?
}

interface CollectionTemplate : PropertyTemplateRhs {
    /** true if the template has a gap ('...') anywhere */
    val isSubset: Boolean

    /** the member templates, in the order written */
    val elements: List<PropertyTemplateRhs>

    /**
     * Without a [combination]: the gap ('...' or 'name:...') before each member, and after the last one: size is elements.size + 1,
     * null where there is no gap. A gap matches zero or more elements that are not matched by a member.
     * With a [combination]: the segments of the combination, in the order written (no nulls).
     */
    val gaps: List<CollectionTemplateGap?>

    /**
     * How the parts of the collection make it up (RL2-RL9, David 26 Dec 2026): `,` concatenation, `&` partition/interleave, `|` union,
     * precedence `,` over `&` over `|`, parentheses allowed. Null when the template is a plain sequence of members and gaps
     * with no two gaps side by side (then [elements] and [gaps] say it all).
     * The leaves of the combination hold the member templates and segments; [elements] and [gaps] list them in the order written.
     */
    val combination: CollectionPartCombination?

    /**
     * the parts as written: the [combination], or for a plain sequence a ',' of its members and gaps.
     * [elements], [gaps] and [combination] can all be computed from it.
     */
    val part: CollectionPartCombination

    /** the position of the member template of [part] in [elements] */
    fun indexOf(part: CollectionPartElement): Int

    /** the position of the segment of [part] in [gaps] */
    fun indexOf(part: CollectionPartSegment): Int
}

/** a part of a [CollectionTemplate] that has a [CollectionTemplate.combination] */
interface CollectionPart

/** a member template of a combination */
interface CollectionPartElement : CollectionPart {
    val element: PropertyTemplateRhs
}

/** a segment ('...' or 'name:...') of a combination */
interface CollectionPartSegment : CollectionPart {
    val segment: CollectionTemplateGap
}

enum class CollectionCombinationKind(val separator: String) {
    /** `,` the parts follow each other, each a contiguous block, in the order written */
    CONCATENATION(","),

    /** `&` every element is in exactly one part; for an ordered collection each part keeps its order, parts are mixed freely */
    INTERLEAVE("&"),

    /** `|` every element is in at least one part (an element in several parts is one object) */
    UNION("|")
}

/** parts combined by one [kind] of separator */
interface CollectionPartCombination : CollectionPart {
    val kind: CollectionCombinationKind
    val part: List<CollectionPart>
}

/** '...' (name is null) or 'name:...' in a collection template */
interface CollectionTemplateGap {
    val name: SimpleName?

    /**
     * In a template with a combination: the 'where' call whose target argument is this segment's variable, so the segment holds
     * the elements that the called rule's template (for the template's domain) matches; null if no call fills it.
     * Set by the semantic analyser.
     */
    var guide: RuleCall?

    /** the domain of the template that holds this segment, set with [guide] */
    var guideDomain: DomainReference?

    fun setGuide(call: RuleCall?, domain: DomainReference?)
}

interface PropertyTemplate {
    val propertyName: SimpleName
    val rhs: PropertyTemplateRhs

    /**
     * true for '&p == e' (EP73, David 21 Dec 2026): the template is about the reference of the 'ref' property p (its key: a name or a reference),
     * false for 'p == e', about its value (for a 'ref' property, the referred object)
     */
    val isReference: Boolean
}



interface PropertyTemplateExpression : PropertyTemplateRhs {
    val expression: Expression
}

/** asString gives the test in the M2mTransform language */
interface M2mTransformTest : Formatable {
    val namespace: M2mTransformNamespace
    val name: SimpleName
    val qualifiedName: QualifiedName

    val options: OptionHolder

    /** the domain parameters, in the order written; names are unique */
    val domainParameter: List<DomainParameter>

    /** the test cases, in the order written; names are unique */
    val testCase: List<M2mTransformTestCase>

    fun findOwnedTestCaseOrNull(name: SimpleName): M2mTransformTestCase?

    fun merge(value: M2mTransformTest)
}

interface M2mTransformTestCase {
    val name: SimpleName

    /** 'domain d := expression' for each domain, in the order written; domains are unique */
    val domain: List<DomainAssignment>

    fun findOwnedDomainOrNull(domainRef: DomainReference): DomainAssignment?

    /** what the test case expects, in the order written; none means 'expect holds' */
    val expectation: List<M2mTransformTestExpectation>
}

/**
 * an 'expect ...' of a test case, see 5_Documentation/dsl/m2m-transform-test.md
 */
sealed interface M2mTransformTestExpectation

/**
 * 'expect holds' / 'expect not holds', optionally for one top relation and one direction (target domain):
 * without a relation all top relations, without a direction all directions
 */
interface M2mTransformTestExpectHolds : M2mTransformTestExpectation {
    /** false for 'expect not holds' */
    val holds: Boolean
    val relation: SimpleName?
    val direction: DomainReference?
}

/**
 * 'expect target d := expression': transforming the other domains towards domain 'd' creates an object equal to the value of 'expression'
 */
interface M2mTransformTestExpectTarget : M2mTransformTestExpectation {
    val domain: DomainReference
    val expression: Expression
}