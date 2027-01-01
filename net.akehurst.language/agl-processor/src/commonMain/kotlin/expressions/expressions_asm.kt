/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.expressions.asm

import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.base.api.ReferenceKeyExt.asReferenceKey
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.base.api.key
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.*
import net.akehurst.language.base.processor.escapeAglText
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.agl.expressions.processor.CustomFunctionBuilder
import net.akehurst.language.base.asm.DomainAbstract
import net.akehurst.language.base.asm.NamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.expressions.api.*
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeParameterMultiple.name

class CustomFunctionLib() : FunctionLib {
    /** hidden index by name (2_architecture/keyed-collections.md KL3) */
    private val _declaration = linkedMapOf<String, FunctionDefinitionFloating>()

    override val declaration: List<FunctionDefinitionFloating> get() = _declaration.values.toList()

    override fun findOwnedDeclarationOrNull(functionName: String): FunctionDefinitionFloating? {
        return _declaration[functionName]
    }

    fun registerFunction(name: String, init: CustomFunctionBuilder.() -> Unit) {
        val b = CustomFunctionBuilder(name)
        b.init()
        val fd = b.build()
        _declaration[name] = fd
    }
}

class ExpressionsDomainDefault(
    override val name: SimpleName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    namespaces: List<ExpressionsNamespace> = emptyList()
) : ExpressionsDomain, DomainAbstract<ExpressionsNamespace, FunctionDefinition>(namespaces, options) {

}

class ExpressionsNamespaceDefault(
    override val qualifiedName: QualifiedName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    import: List<Import> = emptyList()
) : ExpressionsNamespace, NamespaceAbstract<FunctionDefinition>(options, import) {

    override val function: List<FunctionDefinition> get() = super.definition
}

abstract class FunctionDefinitionAbstract(
    override val name: SimpleName,
    override val parameters: List<FunctionParameter>,
    override val returnTypeReference: TypeReference?,
    override val body: Expression?
) : FunctionDefinitionFloating {

    override var execution: ((args: List<*>) -> Any?)? = null
    override var executionSuspend: (suspend (args: List<*>) -> Any?)? = null
}

class FunctionDefinitionFloatingDefault(
    name: SimpleName,
    parameters: List<FunctionParameter>,
    returnTypeReference: TypeReference?,
    body: Expression
) : FunctionDefinitionFloating, Formatable, FunctionDefinitionAbstract(name, parameters, returnTypeReference, body) {

    override fun asString(indent: Indent, imports: List<Import>): String = "fun ${name.value}()${returnTypeReference?.let { ": ${it.asString(indent, imports)}" }}"
}

class FunctionDefinitionDefault(
    override val namespace: Namespace<FunctionDefinition>,
    name: SimpleName,
    parameters: List<FunctionParameter>,
    returnTypeReference: TypeReference?,
    body: Expression
) : FunctionDefinitionFloating, FunctionDefinitionAbstract(name, parameters, returnTypeReference, body), FunctionDefinition {

    override val options: OptionHolder = OptionHolderDefault(null, emptyMap())

    // --- Definition ---
    override val qualifiedName: QualifiedName get() = namespace.qualifiedName.append(this.name)

    override fun asString(indent: Indent, imports: List<Import>): String = "fun ${name.value}()${returnTypeReference?.let { ": ${it.asString(indent, imports)}" }}"
}

class FunctionParameterDefault(
    override val name: String,
    override val typeRef: TypeReference,
    override val defaultValueExpression: Expression?
) : FunctionParameter {

}

abstract class ExpressionAbstract : Expression {

    /**
     * defaults to 'toString' if not overriden in subclass
     */
    override fun asString(indent: Indent, imports: List<Import>): String = toString()
}

data class CreateTupleExpressionDefault(
    override val propertyAssignments: List<VariableAssignmentStatement>
) : ExpressionAbstract(), CreateTupleExpression {

    /**
     * DP33a: the tuple type this literal is built against, as the type resolver chose it (of a union, the one alternative that accepts it),
     * so that the interpreter gives the tuple the same 'ref' marks; null if not known or if typed against different types (not data, so not in equals)
     */
    private var _expectedTupleType: Any? = null

    internal fun recordExpectedTupleType(type: net.akehurst.language.types.api.TupleTypeInstance?) {
        _expectedTupleType = when (_expectedTupleType) {
            null -> type ?: ExpectedTupleTypeNone
            type ?: ExpectedTupleTypeNone -> _expectedTupleType
            else -> ExpectedTupleTypeConflict
        }
    }

    internal val expectedTupleTypeOrNull: net.akehurst.language.types.api.TupleTypeInstance?
        get() = _expectedTupleType as? net.akehurst.language.types.api.TupleTypeInstance

    internal object ExpectedTupleTypeNone
    internal object ExpectedTupleTypeConflict

    override fun asString(indent: Indent, imports: List<Import>): String {
        // the empty tuple (DP48d) as an object with no assignments: 'tuple { }'
        if (propertyAssignments.isEmpty()) return "tuple { }"
        val sb = StringBuilder()
        sb.append("tuple {\n")
        val ni = indent.inc
        val props = propertyAssignments.joinToString(separator = "\n") { "${ni}${it.asString(ni, imports)}" }
        sb.append("${props}\n")
        sb.append("${indent}}")
        return sb.toString()
    }

    override fun toString(): String = "tuple { ... }"
}

data class CreateObjectExpressionDefault(
    override val possiblyQualifiedTypeName: PossiblyQualifiedName,
    override val constructorArguments: List<VariableAssignmentStatement>,
    override val typeArguments: List<TypeReference> = emptyList()
) : ExpressionAbstract(), CreateObjectExpression {

    override var propertyAssignments: List<VariableAssignmentStatement> = emptyList()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val pqn = when {
            imports.any { it.value == possiblyQualifiedTypeName.asQualifiedName(null).front.value } -> possiblyQualifiedTypeName.simpleName.value
            else -> possiblyQualifiedTypeName.value
        }
        val cArgs = constructorArguments.joinToString(separator = ", ") { it.asString(Indent(), imports) }
        val tArgs = when {
            typeArguments.isEmpty() -> ""
            else -> typeArguments.joinToString(prefix = "<", separator = ", ", postfix = ">") { it.asString(Indent(), imports) }
        }
        sb.append("$pqn$tArgs($cArgs) {")
        if (propertyAssignments.isEmpty()) {
            sb.append(" }")
        } else {
            sb.append("\n")
            val ni = indent.inc
            val props = propertyAssignments.joinToString(separator = "\n") { "${ni}${it.asString(ni, imports)}" }
            sb.append("${props}\n")
            sb.append("${indent}}")
        }
        return sb.toString()
    }

    override fun toString(): String = "$possiblyQualifiedTypeName { ... }"
}

/**
 * '&{ 'scope:/a/b' : T }' (David 16 Dec 2026): a reference value, it constructs an unresolved std Reference<T> with the given locator,
 * so it is the object construction 'Reference<T>() { locator := 'scope:/a/b' }' written in its own (shorter) notation
 */
class ReferenceLiteralExpressionDefault(
    override val locator: String,
    override val targetType: TypeReference
) : ExpressionAbstract(), ReferenceLiteralExpression {

    override val possiblyQualifiedTypeName: PossiblyQualifiedName get() = StdLibDefault.Reference.qualifiedName
    override val typeArguments: List<TypeReference> get() = listOf(targetType)
    override val constructorArguments: List<VariableAssignmentStatement> get() = emptyList()
    override val propertyAssignments: List<VariableAssignmentStatement> by lazy {
        listOf(
            VariableAssignmentStatementDefault(
                VariableDefinitionDefault("locator", null),
                LiteralExpressionDefault(StdLibDefault.String.qualifiedTypeName, locator)
            )
        )
    }

    override fun asString(indent: Indent, imports: List<Import>): String =
        "&{ ${LiteralExpressionDefault.stringLiteral(locator)} : ${targetType.asString(indent, imports)} }"

    override fun equals(other: Any?): Boolean = other is ReferenceLiteralExpression && other.locator == this.locator && other.targetType == this.targetType
    override fun hashCode(): Int = arrayOf(locator, targetType).contentHashCode()
    override fun toString(): String = this.asString()
}

data class FunctionCallDefault(
    override val possiblyQualifiedName: PossiblyQualifiedName,
    override val arguments: List<Expression>
) : ExpressionAbstract(), FunctionCall {
    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val pqn = when {
            imports.any { it.value == possiblyQualifiedName.asQualifiedName(null).front.value } -> possiblyQualifiedName.simpleName.value
            else -> possiblyQualifiedName.value
        }
        val cArgs = arguments.joinToString(separator = ", ") { it.asString(Indent(), imports) }
        sb.append("$pqn($cArgs)")
        return sb.toString()
    }

    override fun toString(): String = "$possiblyQualifiedName(...)"
}

class WithExpressionDefault(
    override val withContext: Expression,
    override val expression: Expression
) : ExpressionAbstract(), WithExpression {

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("with(${withContext.asString(indent, imports)}) ")
        val ni = indent.inc
        sb.append(expression.asString(indent, imports))
        return sb.toString()
    }

    override fun toString(): String = "with($withContext) $expression"
}

class WhenExpressionDefault(
    override val options: List<WhenOption>,
    override val elseOption: WhenOptionElse,
    override val subject: Expression? = null
) : ExpressionAbstract(), WhenExpression {

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val ni = indent.inc
        sb.append(subject?.let { "when (${it.asString(indent, imports)}) {\n" } ?: "when {\n")
        val ni2 = ni.inc
        val opts = options.joinToString(separator = "\n") { "$ni${it.condition.asString(ni, imports)} -> ${it.expression.asString(ni, imports)}" }
        sb.append("${opts}\n")
        val elseOpt = elseOption.expression.asString(ni, imports)
        sb.append("${ni}else -> $elseOpt\n")
        sb.append("$indent}")
        return sb.toString()
    }

    override fun toString(): String = "when ${subject?.let { "($it) " } ?: ""}{ ${options.joinToString(separator = " ") { it.toString() }} }"
}

class WhenOptionDefault(
    override val condition: Expression,
    override val expression: Expression
) : WhenOption {
    override fun toString(): String = "$condition -> $expression"
}

class WhenOptionElseDefault(
    override val expression: Expression
) : WhenOptionElse {

    override fun toString(): String = "else -> $expression"
}

class OnExpressionDefault(
    override val expression: Expression
) : ExpressionAbstract(), OnExpression {
    override var propertyAssignments: List<VariableAssignmentStatement> = emptyList()
}

data class RootExpressionDefault(
    override val name: String,
    override val asReference: Boolean = false
) : ExpressionAbstract(), RootExpression {
    companion object {
        val NOTHING = RootExpressionDefault("\$nothing")
        val SELF = RootExpressionDefault("\$self")
        val ERROR = RootExpressionDefault("\$error")
    }

    override val isNothing: Boolean get() = NOTHING == this
    override val isSelf: Boolean get() = SELF == this

    override fun toString(): String = if (asReference) "&$name" else name
    override fun hashCode(): Int = name.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is RootExpressionDefault -> false
        else -> other.name == this.name && other.asReference == this.asReference
    }
}

data class LiteralExpressionDefault(
    override val qualifiedTypeName: QualifiedName,
    override val value: Any
) : ExpressionAbstract(), LiteralExpression {

    override fun asString(indent: Indent, imports: List<Import>): String {
        return when {
            qualifiedTypeName == StdLibDefault.String.qualifiedTypeName -> return stringLiteral(value.toString())
            else -> value.toString()
        }
    }

    companion object {
        /** a STRING as written: in single quotes, with the agl escapes (EP65, EP66), as the syntax analyser reads it back */
        fun stringLiteral(value: String): String = "'${escapeAglText(value, "'")}'"
    }

    override fun toString(): String = this.asString()
}

data class NavigationExpressionDefault(
    override val start: Expression,
    override val parts: List<NavigationPart>
) : ExpressionAbstract(), NavigationExpression {

    /**
     * the text ([asString]) of each prefix of this navigation with at least one part, shortest first, the last being the whole navigation:
     * the keys of kept values (Part II K4, DP49.3), computed once
     */
    internal val prefixKeys: List<String> by lazy {
        val indent = Indent("", "  ")
        val sb = StringBuilder(start.asString(indent, emptyList()))
        parts.map { sb.append(it.asString(indent, emptyList())); sb.toString() }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append(start.asString(indent, imports))
        for (part in parts) {
            sb.append(part.asString(indent, imports))
        }
        return sb.toString()
    }

    override fun toString(): String = "$start${parts.joinToString(separator = "")}"
}

data class PropertyCallDefault(
    override val propertyName: String,
    override val asReference: Boolean = false
) : PropertyCall {
    companion object {
        /** the special property '.\$type' of every value: its runtime type, a value of type 'std.Type' */
        const val TYPE = "\$type"
        /** RQ4 (David 23 Dec 2026): 'T.\$self' is the type T itself (a TypeLiteralExpression); after anything else it is an ERROR (RQ7) */
        const val SELF = "\$self"
        /** identity design v5.1 rule 2: '.\$identity', the identity of an object, always a List (List<Any>?), \$nothing when it has none (yet) */
        const val IDENTITY = "\$identity"
        /** identity design v5.1 rule 6: '.\$qualifiedIdentity', the identity with those of the uniqueness parents (Any?), \$nothing when it has none */
        const val QUALIFIED_IDENTITY = "\$qualifiedIdentity"
        /** identity design v5.1 rule 6: '.\$qualifiedPath', the qualified identity as names only (List<String>?), for messages and display */
        const val QUALIFIED_PATH = "\$qualifiedPath"
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append(".")
        if (asReference) sb.append("&")
        sb.append(propertyName)
        return sb.toString()
    }

    override fun toString(): String = if (asReference) ".&$propertyName" else ".$propertyName"
}

data class MethodCallDefault(
    override val methodName: String,
    override val arguments: List<Expression>,
    override val typeArguments: List<TypeReference> = emptyList()
) : MethodCall {

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append(".")
        sb.append(methodName)
        if (typeArguments.isNotEmpty()) sb.append(typeArguments.joinToString(prefix = "<", postfix = ">", separator = ", ") { it.asString(indent, imports) })
        sb.append("(")
        sb.append(arguments.joinToString(separator = ", ") { it.asString(indent, imports) })
        sb.append(")")
        return sb.toString()
    }


    override fun toString(): String = ".$methodName${if (typeArguments.isEmpty()) "" else typeArguments.joinToString(prefix = "<", postfix = ">")}(${arguments.joinToString()})"
}

data class LambdaExpressionDefault(
    override val variables: List<String>,
    override val expression: Expression
) : LambdaExpression {

    override fun asString(indent: Indent, imports: List<Import>): String = when {
        // EP50: no parameter, the implicit 'it'
        variables.isEmpty() -> "{ ${expression.asString(indent, imports)} }"
        else -> "{ ${variables.joinToString()} -> ${expression.asString(indent, imports)} }"
    }

    override fun toString(): String = when {
        variables.isEmpty() -> "{ $expression }"
        else -> "{ ${variables.joinToString()} -> $expression }"
    }
}

data class StatementBlockExpressionDefault(
    override val assignment: List<VariableAssignmentStatement>,
    override val expression: Expression
) : StatementBlockExpression {

    override fun asString(indent: Indent, imports: List<Import>): String {
        return when {
            assignment.isEmpty() -> "{ ${expression.asString(Indent(), imports)} }"
            else -> {
                val ni = indent.inc
                // VN6: 'in' separates the variables from the result
                val ass = assignment.joinToString(separator = "\n") { "$ni${it.asString(ni, imports)}" }
                "{\n$ass\n${ni}in ${expression.asString(ni, imports)}\n$indent}"
            }
        }
    }

    override fun toString(): String = "{ ... }"
}

data class IndexOperationDefault(
    override val indices: List<Expression>
) : IndexOperation {

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("[")
        sb.append(indices.joinToString(separator = ", ") { it.asString(indent, imports) })
        sb.append("]")
        return sb.toString()
    }

    override fun toString(): String = "[${indices.joinToString { it.toString() }}]"
}

class VariableAssignmentStatementDefault(
    override val variable: VariableDefinition,
    override val rhs: Expression,
    override val isReference: Boolean = false
) : VariableAssignmentStatement {

    private val refPrefix get() = if (isReference) "&" else ""

    override fun asString(indent: Indent, imports: List<Import>): String = "$refPrefix${variable.asString(indent, imports)} := ${rhs.asString(indent, imports)}"

    override fun toString(): String = "$refPrefix$variable := $rhs"

}

class VariableDefinitionDefault(
    override val name: String,
    override val typeRef: TypeReference?,
) : VariableDefinition {
    override fun asString(indent: Indent, imports: List<Import>): String = when (typeRef) {
        null -> name
        else -> "$name: ${typeRef.asString(indent, imports)}"
    }

    override fun toString(): String = "$name : $typeRef"
}

class TernaryConditionExpressionDefault(
    override val condition: Expression,
    override val trueExpression: Expression,
    override val falseExpression: Expression
) : TernaryConditionExpression {

    override fun asString(indent: Indent, imports: List<Import>): String {
        return "${condition.asString(indent, imports)} ? ${trueExpression.asString(indent, imports)} : ${falseExpression.asString(indent, imports)}"
    }

    override fun toString(): String = "${condition} ? $trueExpression : $falseExpression"
}

class InfixExpressionDefault(
    override val expressions: List<Expression>,
    override val operators: List<String>
) : InfixExpression {
    companion object {
        /**
         * Precedence of the infix operators, higher binds tighter (as in Kotlin).
         * All operators are left-associative.
         * Precedence is semantic: the ASM keeps an infix chain flat, as written,
         * and the interpreter and type resolver use [groupedByPrecedence].
         * TODO: make the precedence table configurable
         */
        val OPERATOR_PRECEDENCE = mapOf(
            // EP53: 'as', 'as?' and 'is' are in the chain too, their right operand is a TypeReferenceExpression
            "as" to 9, "as?" to 9,
            "*" to 8, "/" to 8, "%" to 8,
            "+" to 7, "-" to 7,
            "is" to 6,
            "<" to 5, "<=" to 5, ">" to 5, ">=" to 5,
            "==" to 4, "!=" to 4,
            "and" to 3,
            "xor" to 2,
            "or" to 1,
        )

        /**
         * Groups the flat chain 'expressions' separated by 'operators' by [OPERATOR_PRECEDENCE] (precedence climbing).
         * Operands are not changed, so an operand that is itself an InfixExpression stays one operand.
         * Each InfixExpression in the result has exactly one operator.
         */
        fun groupByPrecedence(expressions: List<Expression>, operators: List<String>): Expression {
            var pos = 0
            fun parse(minPrec: Int): Expression {
                var lhs = expressions[pos]
                while (pos < operators.size) {
                    val op = operators[pos]
                    val prec = OPERATOR_PRECEDENCE[op] ?: 0
                    if (prec < minPrec) break
                    pos++
                    val rhs = parse(prec + 1)
                    lhs = when (op) {
                        CAST, CAST_SAFE -> CastExpressionDefault(lhs, (rhs as TypeReferenceExpression).targetType, CAST_SAFE == op)
                        TYPE_TEST -> TypeTestExpressionDefault(lhs, (rhs as TypeReferenceExpression).targetType)
                        else -> InfixExpressionDefault(listOf(lhs, rhs), listOf(op))
                    }
                }
                return lhs
            }
            return parse(0)
        }

        const val CAST = "as"
        const val CAST_SAFE = "as?"
        const val TYPE_TEST = "is"
        val TYPE_OPERATORS = setOf(CAST, CAST_SAFE, TYPE_TEST)
    }

    /**
     * This chain grouped by operator precedence, computed once on first use.
     * Is 'this' when there is only one operator.
     */
    /**
     * A30 (David 28 Dec 2026): the static types of the left and right operand of each operator, as the type resolver found them
     * (index = operator index); null where this chain was not typed. The interpreter reads them where the result for an absent operand
     * depends on the values that operand could have had ('\$nothing % 1' is 0 only for an Integer? operand).
     * Typed in two contexts with different operand types, the entry becomes [OperandTypesConflict] and is not used.
     */
    internal val staticOperandTypes: Array<Any?> by lazy { arrayOfNulls<Any?>(operators.size) }

    internal fun recordStaticOperandTypes(index: Int, lhs: TypeInstance, rhs: TypeInstance) {
        val types = Pair(lhs, rhs)
        staticOperandTypes[index] = when (staticOperandTypes[index]) {
            null, types -> types
            else -> OperandTypesConflict
        }
    }

    internal fun staticOperandTypesOrNull(index: Int): Pair<TypeInstance, TypeInstance>? {
        @Suppress("UNCHECKED_CAST") // only recordStaticOperandTypes writes the array, with a Pair<TypeInstance, TypeInstance> or OperandTypesConflict
        return staticOperandTypes.getOrNull(index) as? Pair<TypeInstance, TypeInstance>
    }

    internal object OperandTypesConflict

    val groupedByPrecedence: Expression by lazy {
        when {
            operators.size <= 1 && operators.none { it in TYPE_OPERATORS } -> this
            else -> groupByPrecedence(expressions, operators)
        }
    }

    override fun asString(indent: Indent, imports: List<Import>): String =
        expressions.first().asString(indent, imports) + operators.indices.joinToString(separator = "") { " ${operators[it]} ${expressions[it + 1].asString(indent, imports)}" }

    override fun toString(): String = "${expressions.first()}" + operators.indices.joinToString(separator = "") { " ${operators[it]} ${expressions[it + 1]}" }
}

/**
 * The infix chain grouped by operator precedence, see [InfixExpressionDefault.OPERATOR_PRECEDENCE].
 * Is 'this' when there is only one operator.
 */
val InfixExpression.groupedByPrecedence: Expression
    get() = when (this) {
        is InfixExpressionDefault -> this.groupedByPrecedence
        else -> when {
            operators.size <= 1 && operators.none { it in InfixExpressionDefault.TYPE_OPERATORS } -> this
            else -> InfixExpressionDefault.groupByPrecedence(expressions, operators)
        }
    }

class CastExpressionDefault(
    override val expression: Expression,
    override val targetType: TypeReference,
    override val isSafe: Boolean = false
) : CastExpression {
    private val op get() = if (isSafe) "as?" else "as"

    override fun asString(indent: Indent, imports: List<Import>): String {
        val ttn = targetType.asString(indent, imports)
        return "${expression.asString(indent, imports)} $op $ttn"
    }

    override fun toString(): String = "$expression $op $targetType"
}

class PrefixExpressionDefault(
    override val operator: String,
    override val expression: Expression
) : PrefixExpression {
    companion object {
        const val NOT = "not"
        const val MINUS = "-"
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val e = expression.asString(indent, imports)
        return when {
            NOT == operator -> "$operator $e"
            expression is PrefixExpression -> "$operator $e" // '- -a', not '--a'
            else -> "$operator$e"
        }
    }

    override fun toString(): String = when {
        NOT == operator || expression is PrefixExpression -> "$operator $expression"
        else -> "$operator$expression"
    }
}

class TypeReferenceExpressionDefault(
    override val targetType: TypeReference
) : TypeReferenceExpression {
    override fun asString(indent: Indent, imports: List<Import>): String = targetType.asString(indent, imports)
    override fun toString(): String = "$targetType"
}

/**
 * RQ4 (David 23 Dec 2026): the type reference written in [text] ('a.b.T', 'List<String>', 'T?'), as 'typeNamed' reads it;
 * null if [text] is not a type reference.
 */
fun typeReferenceFromStringOrNull(text: String): TypeReference? {
    var pos = 0
    fun skipWs() { while (pos < text.length && text[pos].isWhitespace()) pos++ }
    fun identifierOrNull(): String? {
        skipWs()
        val start = pos
        if (pos < text.length && (text[pos].isLetter() || '_' == text[pos])) pos++ else return null
        while (pos < text.length && (text[pos].isLetterOrDigit() || '_' == text[pos])) pos++
        return text.substring(start, pos)
    }
    fun accept(c: Char): Boolean {
        skipWs()
        return if (pos < text.length && c == text[pos]) { pos++; true } else false
    }
    fun typeReferenceOrNull(): TypeReference? {
        val names = mutableListOf(identifierOrNull() ?: return null)
        while (accept('.')) names.add(identifierOrNull() ?: return null)
        val targs = mutableListOf<TypeReference>()
        if (accept('<')) {
            do { targs.add(typeReferenceOrNull() ?: return null) } while (accept(','))
            if (accept('>').not()) return null
        }
        val isNullable = accept('?')
        return NamedTypeReferenceDefault(names.joinToString(".").asPossiblyQualifiedName, targs, isNullable)
    }
    val tr = typeReferenceOrNull()
    skipWs()
    return if (text.length == pos) tr else null
}

class TypeLiteralExpressionDefault(
    override val targetType: NamedTypeReference
) : TypeLiteralExpression {
    override fun asString(indent: Indent, imports: List<Import>): String = "${targetType.asString(indent, imports)}.${PropertyCallDefault.SELF}"
    override fun toString(): String = "$targetType.${PropertyCallDefault.SELF}"
}

class TypeTestExpressionDefault(
    override val expression: Expression,
    override val targetType: TypeReference
) : TypeTestExpression {
    override fun asString(indent: Indent, imports: List<Import>): String {
        val ttn = targetType.asString(indent, imports)
        return "${expression.asString(indent, imports)} is $ttn"
    }

    override fun toString(): String = "$expression is $targetType"
}

data class NamedTypeReferenceDefault(
    override val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>,
    override val typeArguments: List<TypeReference>,
    override val isNullable: Boolean
) : NamedTypeReference {

    /** a reference, not yet resolved, to the type definition named [possiblyQualifiedName] */
    constructor(possiblyQualifiedName: PossiblyQualifiedName, typeArguments: List<TypeReference>, isNullable: Boolean)
            : this(ResolvableReferenceDefault(possiblyQualifiedName.asReferenceKey), typeArguments, isNullable)

    private var _resolvedType: TypeInstance? = null
    override val type: TypeInstance? get() = _resolvedType

    override fun resolveTypes(tm: TypesDomain): List<LanguageIssue> = resolveTypesIn(tm, null)

    override fun resolveTypesIn(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue> {
        val issues = mutableListOf<LanguageIssue>()
        val tn = this.typeName
        // a name (the key, RQ10) is looked up in [tm]; a reference that is already resolved keeps its target when [tm] does not have the name
        // (e.g. a reference set by '&typeDefinition := \'std.String\'', resolved when it was set) or when it has no name (made from the type definition itself)
        val td = when {
            typeDefinition.reference.part.isEmpty() -> typeDefinition.resolved
            null != namespace && tn is SimpleName -> {
                val candidates = visibleTypesNamed(tm, namespace, tn)
                when {
                    candidates.size > 1 -> {
                        val names = candidates.joinToString { "'${it.qualifiedName.value}'" }
                        val msg = "Type name '${tn.value}' is ambiguous as seen from namespace '${namespace.qualifiedName.value}', it could be any of $names; use the qualified name."
                        issues.add(LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS, null, null, msg, data = null))
                        // not resolved, but no second (not found) issue
                        return issues
                    }

                    else -> candidates.firstOrNull() ?: typeDefinition.resolved
                }
            }

            else -> tm.findFirstDefinitionByPossiblyQualifiedNameOrNull(tn) ?: typeDefinition.resolved
        }
        val targs = typeArguments.mapNotNull {
            issues.addAll(it.resolveTypesIn(tm, namespace))
            it.type?.asTypeArgument
        }

        if (null == td) {
            typeDefinition.resolutionFailed()
            val msg = "Type '${this.typeName.value}' not found in TypesDomain '${tm.name.value}'."
            issues.add(LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS, null, null, msg, data = null))
        } else {
            typeDefinition.resolved = td
            _resolvedType = td.type(targs, isNullable)
        }
        return issues
    }

    override fun resolveTypesBy(tm: TypesDomain, candidates: (PossiblyQualifiedName) -> List<TypeDefinition>): List<LanguageIssue> {
        val issues = mutableListOf<LanguageIssue>()
        val found = when {
            typeDefinition.reference.part.isEmpty() -> listOfNotNull(typeDefinition.resolved)
            else -> candidates(this.typeName).ifEmpty { listOfNotNull(typeDefinition.resolved) }
        }
        val targs = typeArguments.mapNotNull {
            issues.addAll(it.resolveTypesBy(tm, candidates))
            it.type?.asTypeArgument
        }
        when {
            // ambiguous: not resolved, reported by the caller (no second, not found, issue)
            found.size > 1 -> Unit
            found.isEmpty() -> {
                typeDefinition.resolutionFailed()
                val msg = "Type '${this.typeName.value}' not found in TypesDomain '${tm.name.value}'."
                issues.add(LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS, null, null, msg, data = null))
            }

            else -> {
                typeDefinition.resolved = found.first()
                _resolvedType = found.first().type(targs, isNullable)
            }
        }
        return issues
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val tn = when {
            imports.any { it.asQualifiedName.value == typeName.value } -> typeName.simpleName.value
            else -> typeName.value
        }
        val targs = when {
            typeArguments.isEmpty() -> ""
            else -> "<${typeArguments.joinToString { it.asString(indent, imports) }}>"
        }
        val nullable = if (isNullable) "?" else ""
        return "$tn$targs$nullable"
    }

    override fun toString(): String = "${typeName.value}: $typeArguments ${if (isNullable) "?" else ""}"
}

data class TupleTypeFieldReferenceDefault(
    override val name: String,
    override val characteristics: Set<net.akehurst.language.types.api.PropertyCharacteristic>,
    override val typeRef: TypeReference
) : TupleTypeFieldReference {
    fun asString(indent: Indent, imports: List<Import>): String {
        val mark = characteristics.joinToString(separator = "") { "${it.asString()} " }
        return "$mark$name: ${typeRef.asString(indent, imports)}"
    }

    override fun toString(): String = asString(Indent(), emptyList())
}

/** DP43a (David 29 Dec 2026): a tuple type written with its fields, 'TupleType<ref dest: Item, n: Integer>' */
data class TupleTypeReferenceDefault(
    override val typeName: PossiblyQualifiedName,
    override val field: List<TupleTypeFieldReference>,
    override val isNullable: Boolean
) : TupleTypeReference {

    private var _resolvedType: TypeInstance? = null
    override val type: TypeInstance? get() = _resolvedType

    override fun resolveTypes(tm: TypesDomain): List<LanguageIssue> = resolveTypesIn(tm, null)

    override fun resolveTypesIn(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue> =
        resolveFields { it.resolveTypesIn(tm, namespace) }

    override fun resolveTypesBy(tm: TypesDomain, candidates: (PossiblyQualifiedName) -> List<TypeDefinition>): List<LanguageIssue> =
        resolveFields { it.resolveTypesBy(tm, candidates) }

    private fun resolveFields(resolve: (TypeReference) -> List<LanguageIssue>): List<LanguageIssue> {
        val issues = field.flatMap { resolve(it.typeRef) }
        val targs = field.map { f ->
            val t = f.typeRef.type ?: return issues
            net.akehurst.language.types.asm.TypeArgumentNamedSimple(net.akehurst.language.types.api.PropertyName(f.name), t, f.characteristics)
        }
        _resolvedType = StdLibDefault.TupleType.typeTuple(targs, isNullable)
        return issues
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val tn = when {
            imports.any { it.asQualifiedName.value == typeName.value } -> typeName.simpleName.value
            else -> typeName.value
        }
        val nullable = if (isNullable) "?" else ""
        return "$tn<${field.joinToString { (it as? TupleTypeFieldReferenceDefault)?.asString(indent, imports) ?: it.toString() }}>$nullable"
    }

    override fun toString(): String = asString(Indent(), emptyList())
}

/** the type reference as written, for messages */
val TypeReference.asWritten: String get() = this.asString(Indent(), emptyList())

/**
 * a union type written without a name ('A | B'), union types design (David 26 Dec 2026);
 * its type is the normalised union of its alternatives (see [net.akehurst.language.types.asm.UnionTypes])
 */
data class UnionTypeReferenceDefault(
    override val alternatives: List<TypeReference>,
    override val isNullable: Boolean
) : UnionTypeReference {

    private var _resolvedType: TypeInstance? = null
    override val type: TypeInstance? get() = _resolvedType

    override fun resolveTypes(tm: TypesDomain): List<LanguageIssue> = resolveTypesIn(tm, null)

    override fun resolveTypesIn(tm: TypesDomain, namespace: TypesNamespace?): List<LanguageIssue> {
        val issues = alternatives.flatMap { it.resolveTypesIn(tm, namespace) }
        val types = alternatives.map { it.type }
        if (types.all { null != it }) {
            val ns = namespace ?: types.first()!!.namespace
            val u = UnionTypes.unionOf(ns, types.map { it!! })
            _resolvedType = if (isNullable) u.nullable() else u
        }
        return issues
    }

    override fun resolveTypesBy(tm: TypesDomain, candidates: (PossiblyQualifiedName) -> List<TypeDefinition>): List<LanguageIssue> {
        val issues = alternatives.flatMap { it.resolveTypesBy(tm, candidates) }
        val types = alternatives.map { it.type }
        if (types.all { null != it }) {
            val u = UnionTypes.unionOf(types.first()!!.namespace, types.map { it!! })
            _resolvedType = if (isNullable) u.nullable() else u
        }
        return issues
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val alts = alternatives.joinToString(separator = " | ") {
            when (it) {
                is UnionTypeReference -> if (it.isNullable) it.asString(indent, imports) else "(${it.asString(indent, imports)})"
                else -> it.asString(indent, imports)
            }
        }
        return if (isNullable) "($alts)?" else alts
    }

    override fun toString(): String = asString(Indent(), emptyList())
}

/**
 * the types named [name] as seen from [namespace]: its own type; else those of the namespaces it imports, except 'std'
 * (more than one = ambiguous); else the 'std' type; else those of all namespaces of [tm], except 'std' (more than one = ambiguous); else the 'std' type
 */
private fun visibleTypesNamed(tm: TypesDomain, namespace: TypesNamespace, name: SimpleName): List<TypeDefinition> {
    namespace.findOwnedTypeOrNull(name)?.let { return listOf(it) }
    val stdQn = StdLibDefault.qualifiedName
    val std = (tm.findNamespaceOrNull(stdQn) as? TypesNamespace)?.findOwnedTypeOrNull(name)
    val imported = namespace.import.map { it.asQualifiedName }.filter { it != stdQn }.distinct()
        .mapNotNull { (tm.findNamespaceOrNull(it) as? TypesNamespace)?.findOwnedTypeOrNull(name) }.distinct()
    if (imported.isNotEmpty()) return imported
    val importsStd = namespace.import.any { it.asQualifiedName == stdQn }
    if (importsStd && null != std) return listOf(std)
    val all = tm.namespace.filter { it.qualifiedName != stdQn }.mapNotNull { it.findOwnedTypeOrNull(name) }.distinct()
    if (all.isNotEmpty()) return all
    return listOfNotNull(std)
}

class GroupExpressionDefault(
    override val expression: Expression
) : GroupExpression {
    override fun asString(indent: Indent, imports: List<Import>): String = "(${expression.asString(indent, imports)})"

    override fun toString(): String = "($expression)"
}

object ExpressionExt {
    val Expression.freeVariables
        get():List<String> = when (this) {
            is CastExpression -> this.expression.freeVariables
            is CreateObjectExpression -> this.constructorArguments.flatMap { it.freeVariables } + this.propertyAssignments.flatMap { it.freeVariables }
            is CreateTupleExpression -> this.propertyAssignments.flatMap { it.freeVariables }
            is FunctionCall -> this.arguments.flatMap { it.freeVariables }
            is GroupExpression -> this.expression.freeVariables
            is InfixExpression -> this.expressions.flatMap { it.freeVariables }
            is PrefixExpression -> this.expression.freeVariables
            is LambdaExpression -> this.expression.freeVariables - this.variables.ifEmpty { listOf("it") }.toSet()
            is LiteralExpression -> emptyList()
            is NavigationExpression -> this.start.freeVariables + this.parts.flatMap { part ->
                when (part) {
                    is PropertyCall -> emptyList()
                    is MethodCall -> part.arguments.flatMap { it.freeVariables }
                    is IndexOperation -> part.indices.flatMap { it.freeVariables }
                    else -> error("Unsupported NavigationPart subtype ${part::class.simpleName}")
                }
            }
            is OnExpression -> this.expression.freeVariables + this.propertyAssignments.flatMap { it.freeVariables }
            is RootExpression -> if (isNothing) emptyList() else listOf(name)
            is StatementBlockExpression -> this.assignment.flatMap { it.freeVariables } + this.expression.freeVariables
            is TernaryConditionExpression -> this.condition.freeVariables + this.trueExpression.freeVariables + this.falseExpression.freeVariables
            is TypeTestExpression -> this.expression.freeVariables
            is TypeReferenceExpression -> emptyList()
            is TypeLiteralExpression -> emptyList()
            is VariableAssignmentStatement -> this.rhs.freeVariables
            is WithExpression -> this.withContext.freeVariables + this.expression.freeVariables
            is WhenExpression -> (this.subject?.freeVariables ?: emptyList()) + this.options.flatMap { it.condition.freeVariables + it.expression.freeVariables } + this.elseOption.expression.freeVariables
            else -> error("Unsupported Expression subtype ${this::class.simpleName}")
        }
}

/**
 * the same expression, where the last property read gives a reference itself ('&name' or '.&name'), not the element it refers to.
 * Used by processors that work on the referring side of references (e.g. reference resolution, formatting).
 */
fun Expression.withLastStepAsReference(): Expression = when (this) {
    is RootExpression -> when {
        this.name.startsWith("\$") || this.asReference -> this
        else -> RootExpressionDefault(this.name, true)
    }

    is NavigationExpression -> {
        val last = this.parts.lastOrNull()
        when {
            null == last -> NavigationExpressionDefault(this.start.withLastStepAsReference(), this.parts)
            last is PropertyCall && last.propertyName.startsWith("\$").not() && last.asReference.not() ->
                NavigationExpressionDefault(this.start, this.parts.dropLast(1) + PropertyCallDefault(last.propertyName, true))

            else -> this
        }
    }

    else -> this
}
