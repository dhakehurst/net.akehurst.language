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

package net.akehurst.language.asmTransform.api

import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.grammar.api.GrammarRule
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.VariableAssignmentStatement
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain

interface AsmTransformDomain : Domain<AsmTransformNamespace, AsmTransformRuleSet> {
    /**
     * Access to the TypeModel ensuring that the AsmTransform has first been evaluated
     */
    val typesDomain: TypesDomain?

    override val namespace: List<AsmTransformNamespace>

    fun findOrCreateNamespace(qualifiedName: QualifiedName, imports: List<Import>): AsmTransformNamespace
    fun findTypeForGrammarRule(grammarQualifiedName: QualifiedName, ruleName: GrammarRuleName): TypeInstance?

}

interface AsmTransformNamespace : Namespace<AsmTransformRuleSet> {
    fun createOwnedTransformRuleSet(name: SimpleName, extends: List<AsmTransformRuleSetReference>, options: OptionHolder): AsmTransformRuleSet
}

interface AsmTransformRuleSetReference : DefinitionReference<AsmTransformRuleSet> {
   fun cloneTo(ns: AsmTransformNamespace): AsmTransformRuleSetReference
}

interface AsmTransformRuleSet : Definition<AsmTransformRuleSet> {

    override val namespace: AsmTransformNamespace

    val extends: List<AsmTransformRuleSetReference>

    /**
     * Types in these namespaces can be referenced non-qualified
     * ordered so that 'first' imported name takes priority
     */
    val importTypes: List<Import>

    /**
     * map from grammar-rule name to TransformationRule
     */
    val rules: Map<GrammarRuleName, AsmTransformationRule>

    val modifyObjectRules: List<ModifyObjectRule>

    fun findOwnedTrRuleForGrammarRuleNamedOrNull(grmRuleName: GrammarRuleName): AsmTransformationRule?
    fun findAllTrRuleForGrammarRuleNamedOrNull(grmRuleName: GrammarRuleName): AsmTransformationRule?

    fun addImportType(value:Import)

    /**
     * set the rule for its GrammarRuleName (rules[rule.grammarRule.key] = rule)
     */
    fun setRule(rule: AsmTransformationRule)

    fun cloneTo(ns: AsmTransformNamespace): AsmTransformRuleSet
}

interface AsmTransformationRule {
    /** the grammar rule this transformation rule is for, by its name as written (TP6 a, TP7: named after its target) */
    var grammarRule: ResolvableReference<GrammarRuleName, GrammarRule>
    val expression: Expression

    /**
     * `modify (target) { u: T -> p := e ... }` clauses written after the rule, run in order after the rule's result is made,
     * see [ModifyClause]
     */
    val modifyClauses: List<ModifyClause>
    val isResolved: Boolean
    val resolvedType: TypeInstance

    /**
     * Where [resolvedType] is a union and the grammar rule is a choice: for each option of the choice (by index),
     * the index (in UnionType.alternatives) of the union member that the value of that option has, -1 where it is not known.
     * Empty otherwise. Computed statically, when the rule is built from the grammar or by semantic analysis of a written transform,
     * because the members of a union are distinct, so more than one option can have the same member.
     */
    val unionMemberIndexByOption: List<Int>

    fun resolveTypeAs(type: TypeInstance)
    fun setUnionMemberIndexByOption(value: List<Int>)
    fun asString(indent: Indent = Indent(), imports: List<Import> = emptyList()): String
}

interface SelfStatement {

}

/**
 * `grammarRuleName: { T -> p := e ... }`
 * modifies the object given by the first item of the grammar rule (child[0], e.g. created by a rule of a choice),
 * setting the given properties (usually from the following items), the result is that same object.
 * 'T' is the type of the grammar rule.
 */
interface ModifyObjectRule : AsmTransformationRule {
    /** the name, if given, for the object being modified, `{ u: T -> ... }` */
    val variableName: String?
    /** the type 'T' of the object modified, by its name as written (TP6 a) */
    val typeDefinition: ResolvableReference<PossiblyQualifiedName, TypeDefinition>
    val modifyStatements: List<VariableAssignmentStatement>
}

/**
 * `modify (target) { u: T -> p := e ... }`, written after a transformation rule.
 * After the rule's result is made, [target] is evaluated (`$result` is the rule's result, `self` the rule's parse node),
 * each object it gives (one object or the elements of a collection) that conforms to 'T' gets the properties set,
 * other objects and `$nothing` are skipped. Each right-hand side is evaluated as [target] is, with [variableName] (if given)
 * naming the object being modified. The rule's result is unchanged.
 */
interface ModifyClause {
    val target: Expression
    val variableName: String?
    /** the type 'T' of the object modified, by its name as written (TP6 a) */
    val typeDefinition: ResolvableReference<PossiblyQualifiedName, TypeDefinition>
    val modifyStatements: List<VariableAssignmentStatement>

    fun asString(indent: Indent = Indent(), imports: List<Import> = emptyList()): String
}