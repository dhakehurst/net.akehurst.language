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

package net.akehurst.language.expressions.processor

import net.akehurst.language.base.processor.unquoteAglString
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asSimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.base.processor.BaseSyntaxAnalyser
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.*
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.api.PropertyCharacteristic

/**
 * [nullableUnionAlternativeIssue]: the issue for 'A | B?' (a '?' on one alternative of a union), for a language that extends Expressions and has
 * its own code for it (Types: TYP-015); none by default.
 */
class ExpressionsSyntaxAnalyser(
    private val nullableUnionAlternativeIssue: net.akehurst.language.issues.api.LanguageIssueDefinition? = null
) : SyntaxAnalyserByMethodRegistrationAbstract<Expression>() {

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("Base") to BaseSyntaxAnalyser()
    )

    override fun registerHandlers() {
        super.register(this::unit)
        super.register(this::namespace)
        super.register(this::definition)
        super.register(this::function)
        super.register(this::parameter)
        super.register(this::expression)
        super.register(this::rootExpression)
        super.register(this::literalExpression)
        super.register(this::navigationExpression)
        super.register(this::typeLiteral)
        super.register(this::typeLiteralSuffix)
        super.register(this::navigationRoot)
        super.register(this::navigationPartList)
        super.register(this::navigationPart)
        super.register(this::ternaryConditionExpression)
        super.register(this::infixExpression)
        super.register(this::prefixExpression)
        super.registerFor("object", this::object_)
        super.register(this::functionCall)
        super.register(this::constructorArguments)
        super.register(this::tuple)
        super.register(this::referenceLiteral)
        super.register(this::tupleField)
        super.register(this::propertyAssignmentBlock)
        super.register(this::propertyAssignment)
        super.register(this::propertyName)
        super.register(this::with)
        super.registerFor("when", this::when_)
        super.register(this::whenSubject)
        super.register(this::whenOption)
        super.register(this::whenOptionElse)
        super.register(this::cast)
        super.register(this::typeTest)
        super.register(this::group)
        super.register(this::propertyCall)
        super.register(this::methodCall)
        super.register(this::argumentList)
        super.register(this::lambda)
        super.register(this::block)
        super.register(this::blockVariables)
        super.register(this::variableAssignment)
        super.register(this::variableDefinition)
        super.register(this::propertyReference)
        super.register(this::methodReference)
        super.register(this::indexOperation)
        super.register(this::indexList)
        super.register(this::typeReference)
        super.register(this::typeReferenceItem)
        super.register(this::namedTypeReference)
        super.register(this::groupedTypeReference)
        super.register(this::typeArgumentList)
        super.register(this::typeArgument)
        super.register(this::typeArgumentName)
        super.register(this::typeArgumentFieldName)
        super.register(this::cmp_ref)
        super.register(this::literal)
    }

    data class PropertyValue(
        val asmObject: Any,
        val value: String
    )

    // override unit from BaseSyntaxAnalyser
    // unit = option* namespace* ;
    fun unit(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ExpressionsDomain {
        val options = children[0] as List<Pair<String, String>>
        val namespace = children[1] as List<ExpressionsNamespace>
        return domainFor(options.toMap(), namespace, locationForNode(sentence, nodeInfo.node)) { optHolder, nss ->
            ExpressionsDomainDefault(SimpleName("Unit"), optHolder, nss)
        }
    }

    // override namespace from BaseSyntaxAnalyser
    fun namespace(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ExpressionsNamespace {
        val pqn = children[1] as PossiblyQualifiedName
        val options = children[2] as List<Pair<String, String>>
        val import = children[3] as List<Import>
        val definition = children[4] as List<(ns: ExpressionsNamespace) -> FunctionDefinition>

        val ns = namespaceFor(pqn.asQualifiedName(null), options.toMap(), import, locationForNode(sentence, nodeInfo.node)) { optHolder, imps ->
            ExpressionsNamespaceDefault(pqn.asQualifiedName(null), optHolder, imps)
        }
        definition.forEach {
            val def = it.invoke(ns)
            addDefinitionOrReport(ns, def, locationForNode(sentence, nodeInfo.node), ExpressionsIssues.EXP_032_DUPLICATE_DEFINITION)
        }
        return ns
    }

    // override definition = function ;
    private fun definition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (ns: ExpressionsNamespace) -> FunctionDefinition =
        children[0] as ((ns: ExpressionsNamespace) -> FunctionDefinition)

    // function := 'fun' IDENTIFIER '(' [parameter sep ',']* ')' (':' typeReference)? '=' expression ;
    private fun function(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (ns: ExpressionsNamespace) -> FunctionDefinition {
        val name = children[1] as String
        val parameters = (children[3] as List<Any>).toSeparatedList<Any, FunctionParameter, String>().items
        val retType = (children[5]  as? List<*>)?.let{ it[1] as TypeReference}
        val body = children[7] as Expression
        return { namespace ->
            FunctionDefinitionDefault(namespace, SimpleName(name), parameters, retType, body)
        }
    }

    // parameter := IDENTIFIER ': typeReference ('=' expression)? ;
    private fun parameter(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): FunctionParameter {
        val name = children[0] as String
        val typeRef = children[2] as TypeReference
        val defaultExpr = (children[3] as? List<*>)?.let { it[1] as Expression } // the optional group ('=' expression)
        return FunctionParameterDefault(name, typeRef, defaultExpr)
    }

    // expression = root | literal | navigation | tuple  | object | with | when | cast | typeTest | group | block
    private fun expression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[0] as Expression

    // rootExpression = '&'? propertyReference ;
    private fun rootExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): RootExpression {
        val asReference = null != children[0]
        val v = children[1] as String
        return when {
            asReference -> RootExpressionDefault(v, true)
            v.startsWith("\$") -> when (v) {
                RootExpressionDefault.NOTHING.name -> RootExpressionDefault.NOTHING
                RootExpressionDefault.SELF.name -> RootExpressionDefault.SELF
                else -> RootExpressionDefault(v)
            }

            else -> RootExpressionDefault(v)
        }
    }

    // literalExpression = literal ;
    private fun literalExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[0] as Expression

    // override literal = BOOLEAN | NATURAL | UNSIGNED_REAL | STRING ;  (EP47: unsigned, '-' is a prefix operator)
    private fun literal(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): LiteralExpression = when (nodeInfo.alt.option.asIndex) {
        0 -> LiteralExpressionDefault(StdLibDefault.Boolean.qualifiedTypeName, (children[0] as String).toBoolean())
        1 -> LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, (children[0] as String).toLong())
        2 -> LiteralExpressionDefault(StdLibDefault.Real.qualifiedTypeName, (children[0] as String).toDouble())
        3 -> LiteralExpressionDefault(StdLibDefault.String.qualifiedTypeName, unquoteString(children[0] as String))
        else -> error("Internal error: alternative ${nodeInfo.alt.option} not handled for 'literal'")
    }

    /** the text of a STRING literal without its surrounding quotes, with the agl escapes replaced (EP65) */
    private fun unquoteString(text: String): String = unquoteAglString(text)

    // navigation = navigationRoot navigationPartList ;
    private fun navigationExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression {
        val navigationRoot = children[0] as Expression
        val parts = children[1] as List<NavigationPart>
        return typeLiteralNavigationOrNull(navigationRoot, parts) ?: NavigationExpressionDefault(navigationRoot, parts)
    }

    /**
     * RQ4 (David 23 Dec 2026): 'a.b.T.\$self' (a name, then property calls without '&') is the type literal of 'a.b.T',
     * followed by the rest of the navigation if there is one; null if [root] and [parts] do not start that way.
     * Whether 'a' is a variable or a property instead (an ERROR, RQ7) is checked by the type resolver.
     */
    private fun typeLiteralNavigationOrNull(root: Expression, parts: List<NavigationPart>): Expression? {
        if (root !is RootExpression || root.asReference || root.name.startsWith("\$")) return null
        val selfIndex = parts.indexOfFirst { it is PropertyCall && PropertyCallDefault.SELF == it.propertyName }
        if (selfIndex < 0) return null
        val nameParts = parts.subList(0, selfIndex)
        if (nameParts.any { it !is PropertyCall || it.asReference || it.propertyName.startsWith("\$") }) return null
        if ((parts[selfIndex] as PropertyCall).asReference) return null
        val name = (listOf(root.name) + nameParts.map { (it as PropertyCall).propertyName }).joinToString(".")
        val literal = TypeLiteralExpressionDefault(NamedTypeReferenceDefault(name.asPossiblyQualifiedName, emptyList(), false))
        val rest = parts.subList(selfIndex + 1, parts.size)
        return when {
            rest.isEmpty() -> literal
            else -> NavigationExpressionDefault(literal, rest)
        }
    }

    // typeLiteral = possiblyQualifiedName typeLiteralSuffix '.' '\$self' ;
    private fun typeLiteral(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeLiteralExpression {
        val pqn = children[0] as PossiblyQualifiedName
        val (targs, isNullable) = children[1] as Pair<List<TypeReference>, Boolean>
        return TypeLiteralExpressionDefault(NamedTypeReferenceDefault(pqn, targs, isNullable))
    }

    // typeLiteralSuffix = typeArgumentList '?'? | '?' ;
    private fun typeLiteralSuffix(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<List<TypeReference>, Boolean> = when (nodeInfo.alt.option.asIndex) {
        0 -> Pair(unnamedTypeArguments(children[0] as List<Any>, "a type literal", nodeInfo, sentence), null != children[1])
        else -> Pair(emptyList(), true)
    }

    // navigationRoot = root | literal | functionCall | group;
    private fun navigationRoot(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[0] as Expression

    // navigationPartList = navigationPart+ ;
    private fun navigationPartList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<NavigationPart> =
        children as List<NavigationPart>

    // navigationPart = propertyCall | methodCall | indexOperation ;
    private fun navigationPart(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence) =
        children[0]

    // ternaryConditionExpression := expression '?' expression ':' expression ;
    private fun ternaryConditionExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TernaryConditionExpression {
        val expression = children[0] as Expression
        val trueExpression = children[2] as Expression
        val falseExpression = children[4] as Expression
        return TernaryConditionExpressionDefault(expression, trueExpression, falseExpression)
    }

    // infix = [expression / INFIX_OPERATOR]2+ ;
    private fun infixExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression {
        val chain = InfixChain()
        for (c in children) {
            when (c) {
                is Expression -> chain.addOperand(c)
                is String -> chain.operators.add(c)
            }
        }
        return chain.build()
    }

    // cast = expression CAST_OPERATOR typeReference ;
    // leaf CAST_OPERATOR = 'as?' | 'as' ;
    private fun cast(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression {
        val chain = InfixChain()
        chain.addOperand(children[0] as Expression)
        chain.operators.add(children[1] as String)
        chain.expressions.add(TypeReferenceExpressionDefault(children[2] as TypeReference))
        return chain.build()
    }

    // typeTest = expression 'is' typeReference ;
    private fun typeTest(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression {
        val chain = InfixChain()
        chain.addOperand(children[0] as Expression)
        chain.operators.add(InfixExpressionDefault.TYPE_TEST)
        chain.expressions.add(TypeReferenceExpressionDefault(children[2] as TypeReference))
        return chain.build()
    }

    /**
     * An infix chain, kept flat as written; operator precedence is semantic,
     * it is applied by the interpreter and type resolver, see InfixExpressionDefault.groupedByPrecedence.
     * EP53 (David 2026-12-12): 'as', 'as?' and 'is' are operators of the chain, with a TypeReferenceExpression as their operand.
     * An operand that is itself an ungrouped chain (an InfixExpression, or a cast / type test, which the parser may have nested
     * either way, e.g. 'a is T or b is U' as '(a is T or b) is U') is merged into this chain,
     * so the result does not depend on how the parser nested it. Grouped operands ('(...)') are GroupExpressions and stay operands.
     * A chain of only 'as'/'as?'/'is' (e.g. 'a as T', 'a as T is U') has one possible structure: it is given as CastExpression/TypeTestExpression.
     */
    private class InfixChain {
        val expressions = mutableListOf<Expression>()
        val operators = mutableListOf<String>()

        fun addOperand(e: Expression) {
            when (e) {
                is InfixExpression -> {
                    addOperand(e.expressions.first())
                    for (i in e.operators.indices) {
                        operators.add(e.operators[i])
                        addOperand(e.expressions[i + 1])
                    }
                }

                is CastExpression -> {
                    addOperand(e.expression)
                    operators.add(if (e.isSafe) InfixExpressionDefault.CAST_SAFE else InfixExpressionDefault.CAST)
                    expressions.add(TypeReferenceExpressionDefault(e.targetType))
                }

                is TypeTestExpression -> {
                    addOperand(e.expression)
                    operators.add(InfixExpressionDefault.TYPE_TEST)
                    expressions.add(TypeReferenceExpressionDefault(e.targetType))
                }

                else -> expressions.add(e)
            }
        }

        fun build(): Expression = when {
            operators.all { it in InfixExpressionDefault.TYPE_OPERATORS } -> InfixExpressionDefault.groupByPrecedence(expressions, operators)
            else -> InfixExpressionDefault(expressions, operators)
        }
    }

    // prefixExpression = PREFIX_OPERATOR expression ;
    // leaf PREFIX_OPERATOR = 'not' | '-' ;
    private fun prefixExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PrefixExpression {
        val operator = children[0] as String
        val expression = children[1] as Expression
        return PrefixExpressionDefault(operator, expression)
    }

    // functionCall = IDENTIFIER '(' argumentList ')' ;
    private fun functionCall(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): FunctionCall {
        val n = children[0] as String
        val args = children[2] as List<Expression>
        return FunctionCallDefault(n.asSimpleName, args)
    }

    // object = possiblyQualifiedName typeArgumentList? constructorArguments propertyAssignmentBlock ;
    private fun object_(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): CreateObjectExpression {
        val pqn = children[0] as PossiblyQualifiedName
        val typeArguments = (children[1] as List<Any>?)?.let { unnamedTypeArguments(it, "'${pqn.value}'", nodeInfo, sentence) } ?: emptyList()
        val args = children[2] as List<VariableAssignmentStatement>
        val propertyAssignments = children[3] as List<VariableAssignmentStatement>
        val exp = CreateObjectExpressionDefault(pqn, args, typeArguments)
        exp.propertyAssignments = propertyAssignments
        return exp
    }

    // constructorArguments = '(' [ assignment / ',' ]* ')' ;
    private fun constructorArguments(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<VariableAssignmentStatement> =
        (children[1] as List<Any>).toSeparatedList<Any, VariableAssignmentStatement, String>().items

    // referenceLiteral = '&' '{' STRING ':' typeReference '}' ;
    private fun referenceLiteral(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ReferenceLiteralExpression {
        val locator = unquoteString(children[2] as String)
        val targetType = children[4] as TypeReference
        return ReferenceLiteralExpressionDefault(locator, targetType)
    }

    // tuple = 'tuple' '{' tupleField* '}' ;
    private fun tuple(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): CreateTupleExpression {
        val propertyAssignments = children[2] as List<VariableAssignmentStatement>
        return CreateTupleExpressionDefault(propertyAssignments)
    }

    // tupleField = '&'? propertyName (':' typeReference)? ASSIGN_OP expression ;
    // C8b (David 28 Dec 2026): the declared type, if given, is the type of the field (a nullable one makes the field a catch point)
    private fun tupleField(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): VariableAssignmentStatement {
        val isReference = null != children[0]
        val name = children[1] as String
        val typeRef = (children[2] as? List<*>)?.let { it[1] as TypeReference }
        val rhs = children[4] as Expression
        return VariableAssignmentStatementDefault(VariableDefinitionDefault(name, typeRef), rhs, isReference)
    }

    // propertyAssignmentBlock = '{' propertyAssignment*  '}' ;
    private fun propertyAssignmentBlock(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<VariableAssignmentStatement> =
        children[1] as List<VariableAssignmentStatement>

    // propertyAssignment = '&'? propertyName ASSIGN_OP expression ;
    private fun propertyAssignment(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): VariableAssignmentStatement {
        val isReference = null != children[0]
        val lhsPropertyName = children[1] as String
        val rhs = children[3] as Expression
        val variable = VariableDefinitionDefault(lhsPropertyName, null) //TODO: should this be reused ?
        return VariableAssignmentStatementDefault(variable, rhs, isReference) //TODO: should this be reused !?
    }

    // propertyName = IDENTIFIER | SPECIAL
    private fun propertyName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence) =
        children[0] as String

    // with = 'with' '(' expression ')' expression ;
    private fun with(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WithExpression {
        val withContext = children[2] as Expression
        val expression = children[4] as Expression
        return WithExpressionDefault(withContext, expression)
    }

    // when = 'when' whenSubject? '{' whenOption+ whenOptionElse '}' ;
    private fun when_(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WhenExpression {
        val subject = children[1] as Expression?
        val optionList = children[3] as List<WhenOption>
        val whenOptionElse = children[4] as WhenOptionElse
        return WhenExpressionDefault(optionList, whenOptionElse, subject)
    }

    // whenSubject = '(' expression ')' ;
    private fun whenSubject(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[1] as Expression

    // whenOption = expression '->' expression ;
    private fun whenOption(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WhenOption {
        val condition = children[0] as Expression
        val expression = children[2] as Expression
        return WhenOptionDefault(condition, expression)
    }

    // whenOption = 'else' '->' expression ;
    private fun whenOptionElse(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WhenOptionElse {
        val expression = children[2] as Expression
        return WhenOptionElseDefault(expression)
    }

    // group = '(' expression ')' ;
    private fun group(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): GroupExpression {
        val expression = children[1] as Expression
        return GroupExpressionDefault(expression)
    }

    // propertyCall = '.' '&'? propertyReference ;
    private fun propertyCall(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PropertyCall {
        val asReference = null != children[1]
        val id = children[2] as String
        return PropertyCallDefault(id, asReference)
    }

    // methodCall = '.' methodReference typeArgumentList? '(' argumentList ')'  ;
    private fun methodCall(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): MethodCall {
        val methodReference = children[1] as String
        val typeArguments = (children[2] as List<Any>?)?.let { unnamedTypeArguments(it, "method '$methodReference'", nodeInfo, sentence) } ?: emptyList()
        // EP50 (David 2026-12-09): a block with no assignments given to a method, '{ e }', is a lambda with the implicit parameter 'it'
        val argumentList = (children[4] as List<Expression>).map { arg ->
            when {
                arg is StatementBlockExpression && arg.assignment.isEmpty() -> LambdaExpressionDefault(emptyList(), arg.expression)
                else -> arg
            }
        }
        return MethodCallDefault(methodReference, argumentList, typeArguments)
    }

    // argumentList = [expression / ',']* ;
    private fun argumentList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<Expression> {
        return (children as List<Any>).toSeparatedList<Any, Expression, String>().items
    }

    // lambda = '{' [IDENTIFIER / ',']+ '->' expression '}' ;
    private fun lambda(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): LambdaExpression {
        val idList = (children[1] as List<String>).toSeparatedList<String, String, String>().items
        val expression = children[3] as Expression
        return LambdaExpressionDefault(idList, expression)
    }

    // block = '{' blockVariables? expression '}' ;
    private fun block(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): StatementBlockExpression {
        val assignments = (children[1] as List<VariableAssignmentStatement>?) ?: emptyList()
        val expression = children[2] as Expression
        return StatementBlockExpressionDefault(assignments, expression)
    }

    // blockVariables = variableAssignment+ 'in' ;
    private fun blockVariables(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<VariableAssignmentStatement> =
        children[0] as List<VariableAssignmentStatement>

    // variableAssignment = variableDefinition ':=' expression ;
    private fun variableAssignment(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): VariableAssignmentStatement {
        val variable = children[0] as VariableDefinition
        val rhs = children[2] as Expression
        return VariableAssignmentStatementDefault(variable, rhs)
    }

    // variableDefinition = IDENTIFIER (':' typeReference)? ;
    private fun variableDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): VariableDefinition {
        val name = children[0] as String
        val typeRef = (children[1] as? List<*>)?.let { it[1] as TypeReference }
        return VariableDefinitionDefault(name, typeRef)
    }

    // indexOperation = '[' indexList ']' ;
    private fun indexOperation(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): IndexOperation {
        val expr = children[1] as List<Expression>
        return IndexOperationDefault(expr)
    }

    // indexList = [expression / ',']+ ;
    private fun indexList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<Expression> =
        children.toSeparatedList<Any?, Expression, String>().items

    // propertyReference = IDENTIFIER | SPECIAL
    private fun propertyReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence) =
        children[0] as String

    //methodReference = IDENTIFIER ;
    private fun methodReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence) =
        children[0] as String

    // typeReference = [typeReferenceItem / '|']+ ;
    private fun typeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeReference {
        val items = (children as List<Any>).toSeparatedList<Any, TypeReference, String>().items
        return when (items.size) {
            1 -> items[0]
            else -> {
                // 'A | B?' is the union '(A | B)?', but does not read like it (union types design, David 26 Dec 2026)
                if (items.any { it.isNullable && it !is UnionTypeReference }) {
                    when (nullableUnionAlternativeIssue) {
                        null -> issues.warn(
                            locationForNode(sentence, nodeInfo.node), null,
                            "A '?' on one alternative makes the whole union nullable",
                            "Write (A | B)? to show that the whole union is nullable (see 'Union types' in the expressions documentation)."
                        )

                        else -> issues.warn(locationForNode(sentence, nodeInfo.node), nullableUnionAlternativeIssue, "A '?' on one alternative makes the whole union nullable")
                    }
                }
                UnionTypeReferenceDefault(items, false)
            }
        }
    }

    // typeReferenceItem = namedTypeReference | groupedTypeReference ;
    private fun typeReferenceItem(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeReference =
        children[0] as TypeReference

    // namedTypeReference = possiblyQualifiedName typeArgumentList? '?'? ;
    private fun namedTypeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeReference {
        val pqn = children[0] as PossiblyQualifiedName
        val targs = children[1] as List<Any>?
        val isNullable = children[2] != null
        val isTupleTypeName = pqn.simpleName == StdLibDefault.TupleType.name && (pqn is SimpleName || pqn == StdLibDefault.TupleType.qualifiedName)
        val named = targs?.filterIsInstance<TupleTypeFieldReference>() ?: emptyList()
        return when {
            // DP43a (David 29 Dec 2026): 'TupleType<a: A, ...>' (all type arguments named, or none given) is a tuple type
            isTupleTypeName && null != targs && named.size == targs.size -> TupleTypeReferenceDefault(pqn, named, isNullable)
            else -> {
                if (named.isNotEmpty()) {
                    issues.error(
                        locationForNode(sentence, nodeInfo.node), ExpressionsIssues.EXP_041_TYPE_ARGUMENT_NAMED,
                        when {
                            isTupleTypeName -> "Every type argument of 'TupleType' names a field, e.g. 'TupleType<a: String, n: Integer>'"
                            else -> "A named type argument ('${named.first().name}: ...') is a tuple field, only 'TupleType' takes them, not '${pqn.value}'"
                        }
                    )
                }
                NamedTypeReferenceDefault(pqn, targs?.map { if (it is TupleTypeFieldReference) it.typeRef else it as TypeReference } ?: emptyList(), isNullable)
            }
        }
    }

    // groupedTypeReference = '(' typeReference ')' '?'? ;
    private fun groupedTypeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeReference {
        val tr = children[1] as TypeReference
        val isNullable = children[3] != null
        return when {
            isNullable.not() || tr.isNullable -> tr
            tr is UnionTypeReference -> UnionTypeReferenceDefault(tr.alternatives, true)
            tr is NamedTypeReference -> NamedTypeReferenceDefault(tr.typeDefinition, tr.typeArguments, true)
            tr is TupleTypeReference -> TupleTypeReferenceDefault(tr.typeName, tr.field, true)
            else -> tr
        }
    }

    /** the type arguments [targs] given to [what], which takes no named ones (tuple fields): each named one is an ERROR (EXP-041), its type is used */
    private fun unnamedTypeArguments(targs: List<Any>, what: String, nodeInfo: SpptDataNodeInfo, sentence: Sentence): List<TypeReference> = targs.map {
        when (it) {
            is TupleTypeFieldReference -> {
                issues.error(
                    locationForNode(sentence, nodeInfo.node), ExpressionsIssues.EXP_041_TYPE_ARGUMENT_NAMED,
                    "A named type argument ('${it.name}: ...') is a tuple field, $what takes none; write a tuple type as 'TupleType<${it.name}: ...>'"
                )
                it.typeRef
            }

            else -> it as TypeReference
        }
    }

    // typeArgumentList = '<' [ typeArgument / ',']* '>' ;
    // a type argument is a TypeReference, or a TupleTypeFieldReference if it is named
    private fun typeArgumentList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<Any> {
        val list = children[1] as List<Any>
        val slist = list.toSeparatedList<Any, Any, String>()
        return slist.items
    }

    // typeArgument = typeArgumentName? typeReference ;
    private fun typeArgument(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Any {
        val argName = children[0] as Pair<PropertyCharacteristic?, String>?
        val typeRef = children[1] as TypeReference
        return when (argName) {
            null -> typeRef
            else -> TupleTypeFieldReferenceDefault(argName.second, setOfNotNull(argName.first), typeRef)
        }
    }

    // typeArgumentName = cmp_ref? typeArgumentFieldName ':' ;
    private fun typeArgumentName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<PropertyCharacteristic?, String> =
        Pair(children[0] as PropertyCharacteristic?, children[1] as String)

    // typeArgumentFieldName = propertyName ;
    private fun typeArgumentFieldName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        children[0] as String

    // cmp_ref = 'cmp' | 'ref' ;
    private fun cmp_ref(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PropertyCharacteristic =
        when (children[0] as String) {
            "cmp" -> PropertyCharacteristic.COMPOSITE
            "ref" -> PropertyCharacteristic.REFERENCE
            else -> error("Value not allowed '${children[0]}'")
        }

}