/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.expressions.api

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.Definition
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.base.api.Import
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace

interface ExpressionsDomain : Domain<ExpressionsNamespace, FunctionDefinition>, Expression {

}

interface ExpressionsNamespace : Namespace<FunctionDefinition> {
    val function: List<FunctionDefinition>
}

interface FunctionDefinitionFloating {
    val name: SimpleName
    val parameters: List<FunctionParameter>
    val returnTypeReference: TypeReference?
    val body: Expression?

    // to assist execution by reflection without having MPP reflection support
    val execution: ((args: List<*>) -> Any?)?
    val executionSuspend: (suspend (args: List<*>) -> Any?)?
}

interface FunctionDefinition : FunctionDefinitionFloating, Definition<FunctionDefinition> {

}

interface FunctionParameter {
    val name: String
    val typeRef: TypeReference
    val defaultValueExpression: Expression?
}

interface Expression : Formatable {
}

interface RootExpression : Expression {
    val name: String

    /** '&name': the value is read as a reference (not the element it refers to), see [PropertyCall.asReference] */
    val asReference: Boolean get() = false
    val isNothing: Boolean
    val isSelf: Boolean
}

interface LiteralExpression : Expression {
    val qualifiedTypeName: QualifiedName
    val value: Any
}

interface CreateObjectExpression : Expression {
    val possiblyQualifiedTypeName: PossiblyQualifiedName

    /** e.g. 'T' in 'Reference<T>() { ... }', empty if none are written (VN9) */
    val typeArguments: List<TypeReference>
    val constructorArguments: List<VariableAssignmentStatement>
    val propertyAssignments: List<VariableAssignmentStatement>
}

/**
 * a reference value (David 16 Dec 2026), e.g. '&{ 'scope:/a/b' : T }': constructs an unresolved std Reference<T> with the given locator,
 * the same as 'Reference<T>() { locator := 'scope:/a/b' }'
 */
interface ReferenceLiteralExpression : CreateObjectExpression {
    /** the locator text, e.g. 'scope:/a/b', 'scope:a/b', 'global:/x/y' (see ReferenceLocator) */
    val locator: String

    /** T, the type of the referred element */
    val targetType: TypeReference
}

interface FunctionCall : Expression {
    val possiblyQualifiedName: PossiblyQualifiedName
    val arguments: List<Expression>
}

interface CreateTupleExpression : Expression {
    val propertyAssignments: List<VariableAssignmentStatement>
}

interface OnExpression : Expression {
    val expression: Expression
    val propertyAssignments: List<VariableAssignmentStatement>
}

interface NavigationExpression : Expression {
    val start: Expression
    val parts: List<NavigationPart>
}

interface NavigationPart : Formatable {

}

interface PropertyCall : NavigationPart {
    val propertyName: String

    /**
     * '.&name': a reference property is read as the reference itself,
     * without '&' a resolved reference gives the element it refers to
     */
    val asReference: Boolean get() = false
}

interface MethodCall : NavigationPart {
    val methodName: String
    val arguments: List<Expression>

    /** e.g. 'Kind' in '.toEnum<Kind>()', empty if none are written */
    val typeArguments: List<TypeReference>
}

interface LambdaExpression : Expression {
    val variables: List<String>
    val expression: Expression
}

interface StatementBlockExpression : Expression {
    val assignment: List<VariableAssignmentStatement>
    val expression: Expression
}

interface IndexOperation : NavigationPart {
    val indices: List<Expression>
}

interface VariableAssignmentStatement : Expression {
    val variable: VariableDefinition
    val rhs: Expression

    /** '&p := e' sets the reference of the 'ref' property p (the reference itself, or a name of its target), 'p := e' sets its value */
    val isReference: Boolean

    override fun asString(indent: Indent, imports: List<Import>): String
}

interface VariableDefinition {
    val name: String
    val typeRef: TypeReference?

    fun asString(indent: Indent, imports: List<Import> = emptyList()): String
}

interface WithExpression : Expression {
    val withContext: Expression
    val expression: Expression
}

interface WhenExpression : Expression {
    /**
     * EP52 (David 2026-12-10): 'when (subject) { v -> r ... }': each option's [WhenOption.condition] is a value compared with the subject ('=='),
     * null for 'when { c -> r ... }' where each condition is a Boolean
     */
    val subject: Expression? get() = null
    val options: List<WhenOption>
    val elseOption: WhenOptionElse
}

interface WhenOption {
    val condition: Expression
    val expression: Expression
}

interface WhenOptionElse {
    val expression: Expression
}

interface TernaryConditionExpression : Expression {
    val condition: Expression
    val trueExpression: Expression
    val falseExpression: Expression
}

interface InfixExpression : Expression {
    val expressions: List<Expression>
    val operators: List<String>
}

interface CastExpression : Expression {
    val expression: Expression
    val targetType: TypeReference
    /** 'as?': a value that is not of the target type gives \$nothing with no warning ('as' gives a warning) */
    val isSafe: Boolean
}

/**
 * A prefix operator applied to an expression (EP46): 'not e' (Boolean) or '-e' (Integer, Real).
 * Binds tighter than as/is/infix/ternary, looser than navigation: '-a.b' is '-(a.b)'.
 */
interface PrefixExpression : Expression {
    val operator: String
    val expression: Expression
}

interface TypeTestExpression : Expression {
    val expression: Expression
    val targetType: TypeReference
}

/**
 * EP53 (David 2026-12-12): the type operand of 'as', 'as?' or 'is' in an infix chain ('a or b is T'),
 * the chain is ordered (Kotlin precedence) when it is evaluated or typed, giving a [CastExpression] or [TypeTestExpression]
 */
interface TypeReferenceExpression : Expression {
    val targetType: TypeReference
}

/**
 * RQ4 (David 23 Dec 2026): a type literal 'T.\$self' (also 'List<String>.\$self'), its value is the type itself, a 'std.Type'.
 * The type is checked statically; a root name that is a variable or a property of self is an ERROR (RQ7).
 */
interface TypeLiteralExpression : Expression {
    val targetType: NamedTypeReference
}

/**
 * A type as written in the expression language (asString gives it as written):
 * a [NamedTypeReference] ('a.b.T', 'List<String>', 'T?') or a [UnionTypeReference] ('A | B', '(A | B)?'), union types design (David 26 Dec 2026).
 */
interface TypeReference : Formatable {
    val isNullable: Boolean

    /** the type referred to, once resolved */
    val type: TypeInstance?

    fun resolveTypes(tm: TypesDomain): List<LanguageIssue>

    /**
     * as [resolveTypes], but a simple name is looked up as seen from [namespace] (David 25 Dec 2026, m2m templates):
     * its own types, then the namespaces it imports ('std' last); if more than one imported namespace has the name it is an ERROR.
     * A name that [namespace] does not see is looked up in all namespaces of [tm], again an ERROR if more than one has it.
     * A qualified name, or a null [namespace], is resolved as by [resolveTypes].
     */
    fun resolveTypesIn(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue>

    /**
     * as [resolveTypes], but each type name (also of the type arguments and union alternatives) is looked up by [candidates] (e.g. m2m 'import-types'):
     * none is not found (an issue), more than one is ambiguous: the reference is not resolved and the caller reports it.
     */
    fun resolveTypesBy(tm: TypesDomain, candidates: (PossiblyQualifiedName) -> List<TypeDefinition>): List<LanguageIssue>
}

/** a type referred to by its name, with type arguments ('a.b.T', 'List<String>', 'T?') */
interface NamedTypeReference : TypeReference {
    /** the type definition referred to, by its name as written (TP6 a, TP7: named after its target) */
    val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>

    /**
     * the name of the type: the name as written (the key of [typeDefinition], RQ10); for a reference made from the type definition itself
     * (e.g. from 'T.\$self.definition', a reference resolved to it with no key) the qualified name of that definition
     */
    val typeName: PossiblyQualifiedName
        get() = typeDefinition.reference.let { k ->
            when {
                k.part.isNotEmpty() -> k.asPossiblyQualifiedName
                else -> typeDefinition.resolved?.qualifiedName ?: error("TypeReference has neither a name nor a resolved type definition")
            }
        }
    val typeArguments: List<TypeReference>
}

/**
 * DP43a (David 29 Dec 2026): a tuple type written with its fields, 'TupleType<ref dest: Item, n: Integer>' (also 'TupleType<>');
 * the same syntax as in the types DSL
 */
interface TupleTypeReference : TypeReference {
    /** the name of the tuple type as written, 'TupleType' or 'std.TupleType' */
    val typeName: PossiblyQualifiedName

    /** the fields, in the order written */
    val field: List<TupleTypeFieldReference>
}

/** a field of a [TupleTypeReference]: its name, its mark ('cmp' or 'ref', none if empty) and its type */
interface TupleTypeFieldReference {
    val name: String
    val characteristics: Set<net.akehurst.language.types.api.PropertyCharacteristic>
    val typeRef: TypeReference
}

/** a union type written without a name ('A | B'); nullable if written '(A | B)?' or if an alternative is nullable */
interface UnionTypeReference : TypeReference {
    /** the alternatives as written */
    val alternatives: List<TypeReference>
}

interface GroupExpression : Expression {
    val expression: Expression
}
