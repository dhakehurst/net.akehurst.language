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

package net.akehurst.language.asmTransform.asm

import net.akehurst.language.grammar.api.GrammarRuleNameExt.asReferenceKey
import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.ReferenceKeyExt.asReferenceKey
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.key
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.grammar.api.GrammarRule
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.asm.optionsAsString
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.simple.Grammar2TransformRuleSet
import net.akehurst.language.agl.simple.Grammar2TypesDomainMapping
import net.akehurst.language.agl.simple.GrammarDomain2TransformDomain
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.*
import net.akehurst.language.asmTransform.api.*
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.asm.DefinitionAbstract
import net.akehurst.language.base.asm.DomainAbstract
import net.akehurst.language.base.asm.NamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.VariableAssignmentStatement
import net.akehurst.language.expressions.asm.IndexOperationDefault
import net.akehurst.language.expressions.asm.LiteralExpressionDefault
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.OnExpressionDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.grammar.api.*
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.UnionType
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.TypesDomainSimple

class AsmTransformDomainDefault(
    override val name: SimpleName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    namespace: List<AsmTransformNamespace> = emptyList()
) : AsmTransformDomain, DomainAbstract<AsmTransformNamespace, AsmTransformRuleSet>(namespace,options) {

    /**
     * DP44a: where a rule gives a name to a field marked 'ref' of a tuple built directly in a property assignment ('link := tuple { &dest := n }'),
     * recorded by the semantic analysis of a written transform; the processor warns where no references rule covers one
     */
    internal val namedMarkedTupleFields = mutableListOf<net.akehurst.language.agl.simple.TupleFieldCoverage.NamedField>()

    /**
     * DP32.7 (David 30 Dec 2026): where a written rule gives a name ('p := e', e a String, List<String> or reference) to a property derived
     * from the grammar or created, which the references definition may change into a 'ref' property later; recorded by the semantic analysis
     * of a written transform; the processor gives an ERROR (use '&p := e') for each whose property became 'ref'
     */
    internal val namesGivenToInferredProperties = mutableListOf<NameGivenToInferredProperty>()

    internal class NameGivenToInferredProperty(
        val ownerType: net.akehurst.language.types.api.TypeDefinition,
        val propertyName: String,
        val location: net.akehurst.language.sentence.api.InputLocation?,
        val where: String
    )

    companion object Companion {
        fun fromString(context: SentenceContext, transformStr: AsmTransformString): ProcessResult<AsmTransformDomain> {
            val proc = Agl.registry.agl.asmTransform.processor ?: error("Asm-Transform language not found!")
            val res = proc.process(
                sentence = transformStr.value,
                Agl.options {
                    semanticAnalysis { sentenceContext(context) }
                }
            )
            // errors are returned as issues of the result (as TypesDomainSimple.fromString does), not thrown
            return res
        }

        fun fromGrammarDomain(
            grammarDomain: GrammarDomain,
            typesDomain: TypesDomain = TypesDomainSimple(grammarDomain.allDefinitions.last().name),
            configuration: Grammar2TypesDomainMapping? = Grammar2TransformRuleSet.defaultConfiguration,
            /** where the grammar rules were written, if known: issues about the transformation rule generated for a rule are located there */
            grammarLocationMap: LocationMap? = null
        ): ProcessResult<AsmTransformDomain> {
            val atfg = GrammarDomain2TransformDomain.build(typesDomain, grammarDomain, configuration, grammarLocationMap)
            val trDomain = atfg.transDomain
            return ProcessResultDefault<AsmTransformDomain>(trDomain, processIssues=atfg.issues)
        }

    }

    override var typesDomain: TypesDomain? = null

    override fun findNamespaceOrCreate(qualifiedName: QualifiedName, imports: List<Import>): AsmTransformNamespace {
        val existing = findNamespaceOrNull(qualifiedName)
        return when(existing) {
            null -> {
                val ns = AsmTransformNamespaceDefault(qualifiedName = qualifiedName, import = imports)//, imports)
                addNamespace(ns)
                ns
            }
            else -> existing as AsmTransformNamespace
        }
    }

    override fun findTypeForGrammarRuleOrNull(grammarQualifiedName: QualifiedName, ruleName: GrammarRuleName): TypeInstance? {
        val ruleSet = this.findDefinitionByQualifiedNameOrNull(grammarQualifiedName)
        return ruleSet?.findAllRuleForGrammarRuleOrNull(ruleName)?.resolvedType
    }

}

class AsmTransformNamespaceDefault(
    override val qualifiedName: QualifiedName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    import: List<Import> = mutableListOf()
) : AsmTransformNamespace, NamespaceAbstract<AsmTransformRuleSet>(options,import) {

    override fun createOwnedTransformRuleSet(name: SimpleName, extends: List<DefinitionReference<AsmTransformRuleSet>>, options: OptionHolder): AsmTransformRuleSet = AsmTransformRuleSetDefault(
        namespace = this,
        name = name,
        argExtends = extends,
        options = options,
        _rules = emptyList()
    )

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("namespace $qualifiedName\n")
        val newIndent = indent.inc
        sb.append(optionsAsString(options, newIndent))
        if (import.isNotEmpty()) {
            val importStr = import
                .sortedBy { it.value }
                .joinToString(separator = "\n") { "${newIndent}import ${it.value}" }
            sb.append(importStr)
            sb.append("\n")
        }
        val defs = definition
            .sortedBy { it.name.value }
            .joinToString(separator = "\n") { "$newIndent${it.asString(newIndent)}" }
        sb.append(defs)
        return sb.toString()
    }
}

class AsmTransformRuleSetDefault(
    override val namespace: AsmTransformNamespace,
    override val name: SimpleName,
    argExtends: List<DefinitionReference<AsmTransformRuleSet>> = emptyList(),
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    _rules: List<AsmTransformationRule>
) : AsmTransformRuleSet, DefinitionAbstract<AsmTransformRuleSet>() {

    override val extends: List<DefinitionReference<AsmTransformRuleSet>> = argExtends.toMutableList() //clone the list so it can be modified

    override val importTypes: List<Import> = mutableListOf()

    override val rule: List<AsmTransformationRule> = _rules.toMutableList()

    /** hidden index of [rule] by grammar rule name (first wins), maintained by [setRule] (2_architecture/keyed-collections.md KL3) */
    private val _ruleIndex = mutableMapOf<GrammarRuleName, AsmTransformationRule>().also { idx -> rule.forEach { idx.getOrPut(it.grammarRule.key.asGrammarRuleName) { it } } }

    override val modifyObjectRules: List<ModifyObjectRule> get() = rule.filterIsInstance<ModifyObjectRule>()

    init {
        namespace.addDefinition(this)
    }

    override fun addImportType(value:Import) {
        if (this.importTypes.contains(value).not()) {
            (this.importTypes as MutableList).add(value)
        }
    }

    override fun findOwnedRuleForGrammarRuleOrNull(grmRuleName: GrammarRuleName): AsmTransformationRule? =
        _ruleIndex[grmRuleName]

    override fun findAllRuleForGrammarRuleOrNull(grmRuleName: GrammarRuleName): AsmTransformationRule? {
        return findOwnedRuleForGrammarRuleOrNull(grmRuleName)
            ?: this.extends.firstNotNullOfOrNull {
                // an extended rule set that cannot be resolved is reported as an ERROR by the semantic analyser (EH5); it has no rules
                it.resolved?.findAllRuleForGrammarRuleOrNull(grmRuleName)
            }
    }

    override fun cloneTo(ns: AsmTransformNamespace): AsmTransformRuleSet {
        val rrs = AsmTransformRuleSetDefault(
            namespace = ns,
            name = this.name,
            argExtends = this.extends.map { it.cloneTo(ns) },
            options = this.options,
            _rules = this.rule.toMutableList()//should clone content, rules should be ok to share, they do not ref the RuleSet and are immutable
        )
        this.importTypes.forEach { rrs.addImportType(it) }
        return rrs
    }

    fun addExtends(other:DefinitionReference<AsmTransformRuleSet>) {
        (this.extends as MutableList).add(other)
    }

    override fun setRule(rule: AsmTransformationRule) {
        val list = this.rule as MutableList
        when (val i = list.indexOfFirst { it.grammarRule.key.asGrammarRuleName == rule.grammarRule.key.asGrammarRuleName }) {
            -1 -> list.add(rule)
            else -> list[i] = rule // replaces the rule for the same grammar rule
        }
        _ruleIndex[rule.grammarRule.key.asGrammarRuleName] = list.first { it.grammarRule.key.asGrammarRuleName == rule.grammarRule.key.asGrammarRuleName }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val extStr = when {
            this.extends.isEmpty() -> " "
            else -> {
                val refsStr = extends.map {
                    when {
                        it.localNamespace == this.namespace -> it.reference.asPossiblyQualifiedName.simpleName.value
                        else -> it.reference.asString(".")
                    }
                }
                " : ${refsStr.joinToString(separator = ", ") { it }}" //TODO import affect!
            }
        }
        sb.append("asm-transform $name$extStr{\n")
        val newIndent = indent.inc
        sb.append(optionsAsString(options, newIndent))
        if (importTypes.isNotEmpty()) {
            val importStr = importTypes
                .sortedBy { it.value }
                .joinToString(separator = "\n") { "${newIndent}import-types ${it.value}" }
            sb.append(importStr)
            sb.append("\n")
        }
        val rulesStr = rule
            .sortedBy {
                it.grammarRule.key.asGrammarRuleName.value
            }.map {
                it.asString(newIndent, importTypes)
            }.joinToString(separator = "\n")
        sb.append(rulesStr)
        sb.append("\n${indent}}")
        return sb.toString()
    }

    override fun toString(): String  = "asm-transform ${this.qualifiedName.value} {...}"
}

class AsmTransformationRuleDefault(
    override val expression: Expression
) : AsmTransformationRule {

    override var grammarRule: ResolvableReference<ReferenceKey, GrammarRule> = ResolvableReferenceDefault(GrammarRuleName("<unset>").asReferenceKey)
    override val modifyClauses: List<ModifyClause> = mutableListOf()
    fun addModifyClause(clause: ModifyClause) {
        (modifyClauses as MutableList).add(clause)
    }
    override val isResolved: Boolean get() = null!=this._resolvedType
    override val resolvedType: TypeInstance get() = _resolvedType ?: error("TransformationRule for '${grammarRule.key.asGrammarRuleName.value}' has not been resolved")

    private var _resolvedType: TypeInstance? = null

    override fun resolveTypeAs(type: TypeInstance) {
        _resolvedType = type
    }

    override var unionMemberIndexByOption: List<Int> = emptyList(); private set

    override fun setUnionMemberIndexByOption(value: List<Int>) {
        unionMemberIndexByOption = value
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        return "$indent${grammarRule.key.asGrammarRuleName}: ${expression.asString(indent, imports)}" + modifyClausesAsString(modifyClauses, indent, imports)
    }

    override fun toString(): String  = "${grammarRule.key.asGrammarRuleName.value}: ${expression}"
}

class ModifyObjectRuleDefault(
    override val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>,
    override val modifyStatements: List<VariableAssignmentStatement>,
    override val variableName: String? = null
) : ModifyObjectRule {

    /** a rule modifying an object of the type named [possiblyQualifiedTypeName] (a reference, not yet resolved) */
    constructor(possiblyQualifiedTypeName: PossiblyQualifiedName, modifyStatements: List<VariableAssignmentStatement>, variableName: String? = null)
            : this(ResolvableReferenceDefault(possiblyQualifiedTypeName.asReferenceKey), modifyStatements, variableName)

    override var grammarRule: ResolvableReference<ReferenceKey, GrammarRule> = ResolvableReferenceDefault(GrammarRuleName("<unset>").asReferenceKey)
    override val modifyClauses: List<ModifyClause> = mutableListOf()
    fun addModifyClause(clause: ModifyClause) {
        (modifyClauses as MutableList).add(clause)
    }

    // on child[0] { modifyStatements }
    override val expression: Expression = OnExpressionDefault(
        NavigationExpressionDefault(
            RootExpressionDefault("child"),
            listOf(IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, 0L))))
        )
    ).also { it.propertyAssignments = modifyStatements }

    override val isResolved: Boolean get() = null != this._resolvedType
    override val resolvedType: TypeInstance get() = _resolvedType ?: error("TransformationRule for '${grammarRule.key.asGrammarRuleName.value}' has not been resolved")

    private var _resolvedType: TypeInstance? = null

    override fun resolveTypeAs(type: TypeInstance) {
        _resolvedType = type
    }

    override var unionMemberIndexByOption: List<Int> = emptyList(); private set

    override fun setUnionMemberIndexByOption(value: List<Int>) {
        unionMemberIndexByOption = value
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val ni = indent.inc
        val stmts = modifyStatements.joinToString(separator = "\n") { "${ni}${it.asString(ni, imports)}" }
        val v = variableName?.let { "$it: " } ?: ""
        return "$indent${grammarRule.key.asGrammarRuleName}: { $v${typeDefinition.key.asString(".")} ->\n$stmts\n$indent}" + modifyClausesAsString(modifyClauses, indent, imports)
    }

    override fun toString(): String = "${grammarRule.key.asGrammarRuleName.value}: { ${variableName?.let { "$it: " } ?: ""}${typeDefinition.key.asString(".")} -> ${modifyStatements.joinToString(separator = " ")} }"
}

class ModifyClauseDefault(
    override val target: Expression,
    override val variableName: String?,
    override val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>,
    override val modifyStatements: List<VariableAssignmentStatement>
) : ModifyClause {

    /** a clause modifying the objects of the type named [possiblyQualifiedTypeName] (a reference, not yet resolved) */
    constructor(target: Expression, variableName: String?, possiblyQualifiedTypeName: PossiblyQualifiedName, modifyStatements: List<VariableAssignmentStatement>)
            : this(target, variableName, ResolvableReferenceDefault(possiblyQualifiedTypeName.asReferenceKey), modifyStatements)

    override fun asString(indent: Indent, imports: List<Import>): String {
        val ni = indent.inc
        val stmts = modifyStatements.joinToString(separator = "\n") { "${ni}${it.asString(ni, imports)}" }
        val v = variableName?.let { "$it: " } ?: ""
        return "${indent}modify (${target.asString(indent, imports)}) { $v${typeDefinition.key.asString(".")} ->\n$stmts\n$indent}"
    }

    override fun toString(): String = "modify ($target) { ${variableName?.let { "$it: " } ?: ""}${typeDefinition.key.asString(".")} -> ${modifyStatements.joinToString(separator = " ")} }"
}

/** the modify clauses of a rule, each on its own line after the rule, indented one more than the rule */
internal fun modifyClausesAsString(clauses: List<ModifyClause>, indent: Indent, imports: List<Import>): String =
    clauses.joinToString(separator = "") { "\n" + it.asString(indent.inc, imports) }

/**
 * for each of [optionType] (the type of the value of each option of a choice, null where not known),
 * the index of the member of [union] that it has: the member equal to it, else the first member it conforms to, -1 if there is none
 */
fun unionMemberIndexByOption(union: UnionType, optionType: List<TypeInstance?>): List<Int> = optionType.map { ot ->
    when (ot) {
        null -> -1
        else -> union.alternatives.indexOfFirst { it == ot }.takeIf { it >= 0 }
            ?: union.alternatives.indexOfFirst { ot.conformsTo(it) }
    }
}

internal fun asmTransformationRule(type: TypeInstance, expression: Expression): AsmTransformationRuleDefault {
    return AsmTransformationRuleDefault(
        expression
    ).also {
        it.resolveTypeAs(type)
    }
}

internal abstract class AsmTransformationStatementAbstract

internal abstract class SelfStatementAbstract : AsmTransformationStatementAbstract(), SelfStatement
/*
internal class LambdaSelfStatementSimple(
    val qualifiedTypeName: String
) : SelfStatementAbstract() {
    override fun toString(): String = "{ -> }"
}
*/
internal class ExpressionSelfStatementSimple(
    val expression: Expression
) : SelfStatementAbstract() {
    override fun toString(): String = "$expression"
}