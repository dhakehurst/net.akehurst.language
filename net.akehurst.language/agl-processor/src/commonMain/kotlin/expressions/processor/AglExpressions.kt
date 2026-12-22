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

package net.akehurst.language.expressions.processor

import net.akehurst.language.types.processor.AglTypes
import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.grammar.api.Associativity
import net.akehurst.language.grammar.api.ChoiceIndicator
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.builder.typesDomain

object AglExpressions : LanguageObjectAbstract<Expression, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "Expressions"
    const val TYPES_API_NS_QN = "${NAMESPACE_NAME}.expressions.api"
    const val TYPES_ASM_NS_QN = "${NAMESPACE_NAME}.expressions.asm"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) }

    //TODO: future enhancement (David 2026-11-28, EP9): an operator 'value or default if absent', like Kotlin '?:',
    // e.g. `'a' + (x ?: '')`, since '+' (also on String) with a $nothing operand gives $nothing.
    //TODO: future enhancement (David 2026-11-20): enum literals in expressions (e.g. 'Colour.RED').
    // Today there is no syntax for them, 'Colour.RED' is read as navigation of a property 'Colour'.
    // (std.Type therefore offers isEnum/isData/... Boolean properties rather than a 'kind' enum.)
    override val grammarString = $$"""
        namespace $$NAMESPACE_NAME
          grammar $$NAME : $${AglBase.NAME} {
            
            override definition = function ;
            
            function = 'fun' IDENTIFIER '(' [parameter / ',']* ')' (':' typeReference)? '=' expression ;
            parameter = IDENTIFIER ':' typeReference ('=' expression)? ;
            
            expression
              = rootExpression
              | literalExpression
              | functionCall
              | navigationExpression
              | ternaryConditionExpression
              | infixExpression
              | prefixExpression
              | tuple
              | object
              | referenceLiteral
              | with
              | when
              | cast
              | typeTest
              | lambda
              | group
              | block
              ;
            rootExpression = '&'? propertyReference ;
            literalExpression = literal ;
            
            navigationExpression = navigationRoot navigationPart+ ;
            navigationRoot 
             = rootExpression
             | literalExpression
             | functionCall
             | group
            ;
            navigationPart
             = propertyCall
             | methodCall
             | indexOperation
            ;
            
            ternaryConditionExpression = expression '?' expression ':' expression ;
            
            infixExpression = [expression / INFIX_OPERATOR]2+ ;
            leaf INFIX_OPERATOR
              = 'or' | 'and' | 'xor'  // logical 
              | '==' | '!=' | '<=' | '>=' | '<' | '>'  // comparison
              | '/' | '*' | '%' | '+' | '-' // arithmetic
              ;
            
            // EP46 (David 2026-12-07): prefix operators, they bind tighter than as/is/infix/ternary, looser than navigation
            prefixExpression = PREFIX_OPERATOR expression ;
            leaf PREFIX_OPERATOR = 'not' | '-' ;
            
            functionCall = IDENTIFIER '(' argumentList ')' ;
            // VN9 (David 2026-12-14): an object of a generic type is constructed with its type arguments, e.g. Reference<T>() { ... }
            object = possiblyQualifiedName typeArgumentList? constructorArguments propertyAssignmentBlock ;
            constructorArguments = '(' [propertyAssignment / ',']* ')' ;
            // David 16 Dec 2026: a reference value, &{ 'scope:/a/b' : T } = Reference<T>() { locator := 'scope:/a/b' }
            referenceLiteral = '&' '{' STRING ':' typeReference '}' ;
            tuple = 'tuple' propertyAssignmentBlock ;
            propertyAssignmentBlock = '{' propertyAssignment*  '}' ;
            propertyAssignment = '&'? propertyName ASSIGN_OP expression ;
            leaf ASSIGN_OP = ':=' | '+=' ;
            propertyName = SPECIAL | IDENTIFIER ;
                
            with = 'with' '(' expression ')' expression ;
            
            when = 'when' whenSubject? '{' whenOption+ whenOptionElse '}' ;
            whenSubject = '(' expression ')' ;
            whenOption = expression '->' expression ;
            whenOptionElse = 'else' '->' expression ;
            
            // EP53 (David 2026-12-12): 'as', 'as?' and 'is' are operators of the infix chain (Kotlin precedence),
            // the syntax analyser merges an ungrouped chain to the left of 'as'/'is' into one flat chain,
            // so the nesting chosen by the parser does not matter, precedence is applied when it is evaluated or typed
            cast = expression CAST_OPERATOR typeReference ;
            leaf CAST_OPERATOR = 'as?' | 'as' ;
            typeTest = expression 'is' typeReference ;
            
            group = '(' expression ')' ;
            
            propertyCall = '.' '&'? propertyReference ;
            methodCall = '.' methodReference typeArgumentList? '(' argumentList ')' ;
            argumentList = [expression / ',']* ;
            
            lambda = '{' [IDENTIFIER / ',']+ '->' expression '}' ;
            
            // VN6 (David 2026-12-14): '{ e }' or '{ x := e1  y := e2 in e }', 'in' separates the variables from the result
            block = '{' blockVariables? expression '}' ;
            blockVariables = variableAssignment+ 'in' ;
            variableAssignment = variableDefinition ':=' expression ;
            variableDefinition = IDENTIFIER (':' typeReference)? ;
            
            propertyReference = SPECIAL | IDENTIFIER ;
            methodReference = IDENTIFIER ;
            indexOperation = '[' indexList ']' ;
            indexList = [expression / ',']+ ;
            
            typeReference = possiblyQualifiedName typeArgumentList? '?'?;
            typeArgumentList = '<' [ typeReference / ',']+ '>' ;
            
            // EP47 (David 2026-12-07): number literals are unsigned, '-' is the prefix operator (so '-3' is prefix '-' applied to 3)
            override literal = BOOLEAN | NATURAL | UNSIGNED_REAL | STRING ;
        
            leaf SPECIAL = '$' IDENTIFIER ;
            
            // later lines win: the ternary binds loosest, then the infix operators, then the prefix operators
            preference expression {
              ternaryConditionExpression on '?' right
              infixExpression ITEM on INFIX_OPERATOR right
              cast on CAST_OPERATOR left
              typeTest on 'is' left
              prefixExpression on INFIX_OPERATOR, CAST_OPERATOR, 'is', '?' left
            }
          }
      """.trimIndent()

    override val typesString: String = """
        namespace net.akehurst.language.expressions.api
          import std
          import net.akehurst.language.base.api
          interface AssignmentStatement {
            cmp val str rhs:Expression
          }
          interface CastExpression : Expression {
            
          }
          interface CreateObjectExpression : Expression {
            
          }
          interface CreateTupleExpression : Expression {
            cmp var str propertyAssignments:List<AssignmentStatement>
          }
          interface ReferenceLiteralExpression : CreateObjectExpression {
            val str locator: String
            cmp val str targetType: TypeReference
          }
          interface Expression {
            
          }
          interface GroupExpression : Expression {
            
          }
          interface IndexOperation : NavigationPart {
            cmp var str indices:List<Expression>
          }
          interface InfixExpression : Expression {
            cmp var str expressions:List<Expression>
          }
          interface LambdaExpression : Expression {
            
          }
          interface LiteralExpression : Expression {
            
          }
          interface MethodCall : NavigationPart {
            cmp var str arguments:List<Expression>
          }
          interface NavigationExpression : Expression {
            cmp var str parts:List<NavigationPart>
            cmp val str start:Expression
          }
          interface NavigationPart {
            
          }
          interface OnExpression : Expression {
            cmp val str expression:Expression
          }
          interface PrefixExpression : Expression {
            cmp val str expression:Expression
          }
          interface PropertyCall : NavigationPart {
            
          }
          interface RootExpression : Expression {
            
          }
          interface TypeReference {
            
          }
          interface TypeTestExpression : Expression {
            
          }
          interface TypeReferenceExpression : Expression {
            
          }
          interface WhenExpression : Expression {
            cmp var str options:List<WhenOption>
            cmp val str subject:Expression?
          }
          interface WhenOption {
            cmp val str condition:Expression
            cmp val str expression:Expression
          }
          interface WhenOptionElse {
            
          }
          interface WithExpression : Expression {
            cmp val str expression:Expression
            cmp val str withContext:Expression
          }
        namespace net.akehurst.language.expressions.asm
          import net.akehurst.language.expressions.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.types.api
          data AssignmentStatementDefault : AssignmentStatement {
            constructor(lhsPropertyName: String, rhs: Expression)
            val str lhsPropertyName: String
            cmp val str rhs: Expression
          }
          data CastExpressionDefault : CastExpression {
            constructor(expression: Expression, targetType: TypeReference, isSafe: Boolean)
            cmp val str expression: Expression
            cmp val str targetType: TypeReference
            val str isSafe: Boolean
          }
          data CreateObjectExpressionDefault : CreateObjectExpression, ExpressionAbstract {
            constructor(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArguments: List<AssignmentStatement>, typeArguments: List<TypeReference>)
            cmp var str constructorArguments: List<AssignmentStatement>
            ref val str possiblyQualifiedTypeName: PossiblyQualifiedName
            cmp var str propertyAssignments: List<AssignmentStatement>
            cmp val str typeArguments: List<TypeReference>
          }
          data ReferenceLiteralExpressionDefault : ReferenceLiteralExpression, ExpressionAbstract {
            constructor(locator: String, targetType: TypeReference)
            val str locator: String
            cmp val str targetType: TypeReference
          }
          data CreateTupleExpressionDefault : CreateTupleExpression, ExpressionAbstract {
            constructor(propertyAssignments: List<AssignmentStatement>)
            cmp var str propertyAssignments: List<AssignmentStatement>
          }
          data ExpressionAbstract : Expression {
            constructor()
          }
          data GroupExpressionDefault : GroupExpression {
            constructor(expression: Expression)
            cmp val str expression: Expression
          }
          data IndexOperationDefault : IndexOperation {
            constructor(indices: List<Expression>)
            cmp var str indices: List<Expression>
          }
          data InfixExpressionDefault : InfixExpression {
            constructor(expressions: List<Expression>, operators: List<String>)
            cmp var str expressions: List<Expression>
            var str operators: List<String>
          }
          data LambdaExpressionDefault : LambdaExpression {
            constructor(expression: Expression)
            cmp val str expression: Expression
          }
          data LiteralExpressionDefault : ExpressionAbstract, LiteralExpression {
            constructor(qualifiedTypeName: QualifiedName, value: Any)
            val str qualifiedTypeName: QualifiedName
            val str value: Any
          }
          data MethodCallDefault : MethodCall {
            constructor(methodName: String, arguments: List<Expression>, typeArguments: List<TypeReference>)
            cmp var str arguments: List<Expression>
            val str methodName: String
            cmp val str typeArguments: List<TypeReference>
          }
          data NavigationExpressionDefault : ExpressionAbstract, NavigationExpression {
            constructor(start: Expression, parts: List<NavigationPart>)
            cmp var str parts: List<NavigationPart>
            cmp val str start: Expression
          }
          data OnExpressionDefault : ExpressionAbstract, OnExpression {
            constructor(expression: Expression)
            cmp val str expression: Expression
            cmp var str propertyAssignments: List<AssignmentStatement>
          }
          data PrefixExpressionDefault : PrefixExpression {
            constructor(operator: String, expression: Expression)
            val str operator: String
            cmp val str expression: Expression
          }
          data PropertyCallDefault : PropertyCall {
            constructor(propertyName: String)
            val str propertyName: String
          }
          data RootExpressionDefault : ExpressionAbstract, RootExpression {
            constructor(name: String, asReference: Boolean)
            val str asReference: Boolean
            val str name: String
          }
          data TypeReferenceDefault : TypeReference {
            constructor(typeDefinition: TypeDefinition, typeArguments: List<TypeReference>, isNullable: Boolean)
            val str isNullable: Boolean
            ref val str typeDefinition: TypeDefinition
            cmp var str typeArguments: List<TypeReference>
          }
          data TypeTestExpressionDefault : TypeTestExpression {
            constructor(expression: Expression, targetType: TypeReference)
            cmp val str expression: Expression
            cmp val str targetType: TypeReference
          }
          data TypeReferenceExpressionDefault : TypeReferenceExpression {
            constructor(targetType: TypeReference)
            cmp val str targetType: TypeReference
          }
          data WhenExpressionDefault : ExpressionAbstract, WhenExpression {
            constructor(options: List<WhenOption>, elseOption: WhenOptionElse, subject: Expression?)
            cmp val str elseOption: WhenOptionElse
            cmp var str options: List<WhenOption>
            cmp val str subject: Expression?
          }
          data WhenOptionDefault : WhenOption {
            constructor(condition: Expression, expression: Expression)
            cmp val str condition: Expression
            cmp val str expression: Expression
          }
          data WhenOptionElseDefault : WhenOptionElse {
            constructor(expression: Expression)
            cmp val str expression: Expression
          }
          data WithExpressionDefault : ExpressionAbstract, WithExpression {
            constructor(withContext: Expression, expression: Expression)
            cmp val str expression: Expression
            cmp val str withContext: Expression
          }
    """.trimIndent()

    override val kompositeString = """
        namespace $NAMESPACE_NAME.expressions.api
            interface CreateTupleExpression {
                cmp propertyAssignments
            }
            interface CreateObjectExpression {
                cmp arguments
            }
            interface WithExpression {
                cmp withContext
                cmp expression
            }
            interface WhenExpression {
                cmp options
                cmp subject
            }
            interface WhenOption {
                cmp condition
                cmp expression
            }
            interface OnExpression {
                cmp expression
            }
            interface NavigationExpression {
                cmp start
                cmp parts
            }
            interface MethodCall {
                cmp arguments
            }
            interface IndexOperation {
                cmp indices
            }
            interface AssignmentStatement {
                cmp rhs
            }
            interface InfixExpression {
                cmp expressions
            }
            interface PrefixExpression {
                cmp expression
            }
        """.trimIndent()

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          asm-transform $NAME {
            import-types net.akehurst.language.expressions.api
            expression: Expression() {
        
            }
            rootExpression: RootExpression() {
        
            }
          }
    """.trimIndent()

    override val crossReferenceString = """
        namespace ${NAMESPACE_NAME}
    """.trimIndent() //TODO

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} : ${AglBase.NAME} { }
      """.trimIndent()

    override val formatString: String = """
        namespace ${NAMESPACE_NAME}
        
    """.trimIndent() // TODO

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    extendsGrammar(AglBase.defaultTargetGrammar.selfReference)

                    // override definition = function ;
                    concatenation("definition", overrideKind = OverrideKind.REPLACE) { ref("function") }
                    // function := 'fun' IDENTIFIER '(' [parameter sep ',']* ')' (':' typeReference)? '=' expression ;
                    concatenation("function") {
                        lit("fun"); ref("IDENTIFIER");
                        lit("("); spLst(0,-1) { ref("parameter"); lit(",") }; lit(")");
                        opt { grp{ lit(":"); ref("typeReference") } }
                        lit("="); ref("expression")
                    }
                    // parameter := IDENTIFIER ': typeReference ('=' expression)? ;
                    concatenation("parameter") {
                        ref("IDENTIFIER");
                        lit(":"); ref("typeReference")
                        opt { grp{ lit("="); ref("expression") } }
                    }

                    choice("expression") {
                        ref("rootExpression")
                        ref("literalExpression")
                        ref("functionCall")
                        ref("navigationExpression")
                        ref("ternaryConditionExpression")
                        ref("infixExpression")
                        ref("prefixExpression")
                        ref("tuple")
                        ref("object")
                        ref("referenceLiteral")
                        ref("with")
                        ref("when")
                        ref("cast")
                        ref("typeTest")
                        ref("lambda")
                        ref("group")
                        ref("block")
                    }
                    concatenation("rootExpression") {
                        opt { lit("&") }; ref("propertyReference")
                    }
                    concatenation("literalExpression") { ref("literal") }
                    concatenation("navigationExpression") {
                        ref("navigationRoot"); lst(1, -1) { ref("navigationPart") }
                    }
                    choice("navigationRoot") {
                        ref("rootExpression")
                        ref("literalExpression")
                        ref("functionCall")
                        ref("group")
                    }
                    choice("navigationPart") {
                        ref("propertyCall")
                        ref("methodCall")
                        ref("indexOperation")
                    }
                    concatenation("ternaryConditionExpression") {
                        ref("expression"); lit("?"); ref("expression"); lit(":"); ref("expression")
                    }
                    separatedList("infixExpression", 2, -1) {
                        ref("expression"); ref("INFIX_OPERATOR")
                    }
                    choice("INFIX_OPERATOR", isLeaf = true) {
                        // logical
                        lit("or"); lit("and"); lit("xor")
                        // comparison
                        lit("=="); lit("!="); lit("<="); lit(">="); lit("<"); lit(">");
                        // arithmetic
                        lit("/"); lit("*"); lit("%"); lit("+"); lit("-");
                    }
                    // EP46 (David 2026-12-07): prefixExpression = PREFIX_OPERATOR expression ;
                    concatenation("prefixExpression") { ref("PREFIX_OPERATOR"); ref("expression") }
                    choice("PREFIX_OPERATOR", isLeaf = true) {
                        lit("not"); lit("-")
                    }
                    concatenation("functionCall") {
                        ref("IDENTIFIER"); lit("("); ref("argumentList"); lit(")")
                    }
                    concatenation("object") {
                        ref("possiblyQualifiedName"); opt { ref("typeArgumentList") }; ref("constructorArguments"); ref("propertyAssignmentBlock")
                    }
                    concatenation("constructorArguments") {
                        lit("("); spLst(0, -1) { ref("propertyAssignment"); lit(",") }; lit(")");
                    }
                    concatenation("referenceLiteral") {
                        lit("&"); lit("{"); ref("STRING"); lit(":"); ref("typeReference"); lit("}")
                    }
                    concatenation("tuple") {
                        lit("tuple"); ref("propertyAssignmentBlock")
                    }
                    concatenation("propertyAssignmentBlock") {
                        lit("{"); lst(0, -1) { ref("propertyAssignment") }; lit("}")
                    }
                    concatenation("propertyAssignment") {
                        opt { lit("&") }; ref("propertyName"); ref("ASSIGN_OP"); ref("expression")
                    }
                    choice("ASSIGN_OP", isLeaf = true) {
                        lit(":=")
                        lit("+=")
                    }
                    choice("propertyName") {
                        ref("SPECIAL")
                        ref("IDENTIFIER")
                    }
                    concatenation("with") {
                        lit("with"); lit("("); ref("expression"); lit(")"); ref("expression")
                    }
                    concatenation("when") {
                        lit("when"); opt { ref("whenSubject") }; lit("{"); lst(1, -1) { ref("whenOption") }; ref("whenOptionElse"); lit("}")
                    }
                    concatenation("whenSubject") {
                        lit("("); ref("expression"); lit(")")
                    }
                    concatenation("whenOption") {
                        ref("expression"); lit("->"); ref("expression")
                    }
                    concatenation("whenOptionElse") {
                        lit("else"); lit("->"); ref("expression")
                    }
                    concatenation("cast") { ref("expression"); ref("CAST_OPERATOR"); ref("typeReference") }
                    choice("CAST_OPERATOR", isLeaf = true) {
                        lit("as?")
                        lit("as")
                    }
                    concatenation("typeTest") { ref("expression"); lit("is"); ref("typeReference") }
                    concatenation("group") { lit("("); ref("expression"); lit(")") }
                    concatenation("propertyCall") {
                        lit("."); opt { lit("&") }; ref("propertyReference")
                    }
                    concatenation("methodCall") {
                        lit("."); ref("methodReference"); opt { ref("typeArgumentList") }
                        lit("("); ref("argumentList"); lit(")")
                    }
                    separatedList("argumentList", 0, -1) {
                        ref("expression"); lit(",")
                    }
                    concatenation("lambda") { lit("{"); spLst(1, -1) { ref("IDENTIFIER"); lit(",") }; lit ("->"); ref("expression"); lit("}") }
                    // block = '{' variableAssignment* expression '}' ;
                    concatenation("block") { lit("{"); opt { ref("blockVariables") }; ref("expression"); lit("}") }
                    concatenation("blockVariables") { lst(1, -1) { ref("variableAssignment") }; lit("in") }
                    // variableAssignment = variableDefinition ':=' expression ;
                    concatenation("variableAssignment") { ref("variableDefinition"); lit(":="); ref("expression"); }
                    // variableDefinition = IDENTIFIER (':' typeReference)? ;
                    concatenation("variableDefinition") { ref("IDENTIFIER"); opt{ grp{ lit(":"); ref("typeReference") } } }
                    choice("propertyReference") {
                        ref("SPECIAL")
                        ref("IDENTIFIER")
                    }
                    concatenation("methodReference") { ref("IDENTIFIER") }
                    concatenation("indexOperation") {
                        lit("["); ref("indexList"); lit("]")
                    }
                    separatedList("indexList", 1, -1) {
                        ref("expression"); lit(",")
                    }
                    concatenation("typeReference") { ref("possiblyQualifiedName"); opt { ref("typeArgumentList") }; opt { lit("?") } }
                    concatenation("typeArgumentList") {
                        lit("<"); spLst(1, -1) { ref("typeReference"); lit(",") }; lit(">")
                    }

                    // EP47 (David 2026-12-07): number literals are unsigned, '-' is the prefix operator
                    choice("literal", OverrideKind.REPLACE) {
                        ref("BOOLEAN")
                        ref("NATURAL")
                        ref("UNSIGNED_REAL")
                        ref("STRING")
                    }
                    concatenation("SPECIAL", isLeaf = true) { lit("$"); ref("IDENTIFIER") }

                    // later lines win (formal proof Def 55): the ternary binds loosest: 'a > b ? c : d' is '(a > b) ? c : d', 'a ? b : c + d' is 'a ? b : (c + d)'
                    // (no lines for '->' are needed: with longest match '-' is never the token where '->' is, so an infix expression cannot continue there)
                    preference("expression") {
                        optionRight(listOf("ternaryConditionExpression"), ChoiceIndicator.NONE, -1, listOf("?"))
                        option(Associativity.RIGHT, listOf("infixExpression"), ChoiceIndicator.ITEM, -1) { ref("INFIX_OPERATOR") }
                        // EP53: as/is bind tighter than the ternary: 'a ? b : c as T' is 'a ? b : (c as T)'
                        // (their nesting with infix chains does not matter, the syntax analyser merges them into one flat chain)
                        option(Associativity.LEFT, listOf("cast"), ChoiceIndicator.NONE, -1) { ref("CAST_OPERATOR") }
                        option(Associativity.LEFT, listOf("typeTest"), ChoiceIndicator.NONE, -1) { lit("is") }
                        // prefix operators bind tighter than infix/as/is/ternary: '-a + b' is '(-a) + b', 'not a as T' is '(not a) as T'
                        option(Associativity.LEFT, listOf("prefixExpression"), ChoiceIndicator.NONE, -1) { ref("INFIX_OPERATOR"); ref("CAST_OPERATOR"); lit("is"); lit("?") }
                    }
                }
            }
        }
    }

    override val typesDomain by lazy {
        typesDomain(NAME, true, AglTypes.typesDomain.namespace) {
            grammarTypeNamespace("net.akehurst.language.expressions.api", listOf("std", "net.akehurst.language.base.api")) {
                interface_("WithExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "withContext", "Expression", false)
                }
                interface_("WhenOptionElse") {

                }
                interface_("WhenOption") {

                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                interface_("WhenExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAR, CMP, STR), "options", "List", false) {
                        typeArgument("WhenOption")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "subject", "Expression", true)
                }
                interface_("TypeTestExpression") {
                    supertype("Expression")
                }
                interface_("TypeReferenceExpression") {
                    supertype("Expression")
                }
                interface_("TypeReference") {

                }
                interface_("RootExpression") {
                    supertype("Expression")
                }
                interface_("PrefixExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                interface_("PropertyCall") {
                    supertype("NavigationPart")
                }
                interface_("OnExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                interface_("NavigationPart") {

                }
                interface_("NavigationExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAR, CMP, STR), "parts", "List", false) {
                        typeArgument("NavigationPart")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "start", "Expression", false)
                }
                interface_("MethodCall") {
                    supertype("NavigationPart")
                    propertyOf(setOf(VAR, CMP, STR), "arguments", "List", false) {
                        typeArgument("Expression")
                    }
                }
                interface_("LiteralExpression") {
                    supertype("Expression")
                }
                interface_("LambdaExpression") {
                    supertype("Expression")
                }
                interface_("InfixExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAR, CMP, STR), "expressions", "List", false) {
                        typeArgument("Expression")
                    }
                }
                interface_("IndexOperation") {
                    supertype("NavigationPart")
                    propertyOf(setOf(VAR, CMP, STR), "indices", "List", false) {
                        typeArgument("Expression")
                    }
                }
                interface_("GroupExpression") {
                    supertype("Expression")
                }
                interface_("Expression") {

                }
                interface_("CreateTupleExpression") {
                    supertype("Expression")
                    propertyOf(setOf(VAR, CMP, STR), "propertyAssignments", "List", false) {
                        typeArgument("AssignmentStatement")
                    }
                }
                interface_("CreateObjectExpression") {
                    supertype("Expression")
                }
                interface_("CastExpression") {
                    supertype("Expression")
                }
                interface_("ReferenceLiteralExpression") {
                    supertype("CreateObjectExpression")
                    propertyOf(setOf(VAL, STR), "locator", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                }
                interface_("AssignmentStatement") {

                    propertyOf(setOf(VAL, CMP, STR), "rhs", "Expression", false)
                }
            }
            namespace("net.akehurst.language.expressions.asm", listOf("net.akehurst.language.expressions.api", "std", "net.akehurst.language.base.api", "net.akehurst.language.types.api")) {
                data("WithExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("WithExpression")
                    constructor_ {
                        parameter(setOf(), "withContext", "Expression")
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "withContext", "Expression", false)
                }
                data("WhenOptionElseDefault") {
                    supertype("WhenOptionElse")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("WhenOptionDefault") {
                    supertype("WhenOption")
                    constructor_ {
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("WhenExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("WhenExpression")
                    constructor_ {
                        parameter(setOf(), "options", "List") { typeArgument("WhenOption") }
                        parameter(setOf(), "elseOption", "WhenOptionElse")
                        parameter(setOf(), "subject", "Expression", true)
                    }
                    propertyOf(setOf(VAL, CMP, STR), "elseOption", "WhenOptionElse", false)
                    propertyOf(setOf(VAR, CMP, STR), "options", "List", false) {
                        typeArgument("WhenOption")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "subject", "Expression", true)
                }
                data("TypeTestExpressionDefault") {
                    supertype("TypeTestExpression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                        parameter(setOf(), "targetType", "TypeReference")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                }
                data("TypeReferenceExpressionDefault") {
                    supertype("TypeReferenceExpression")
                    constructor_ {
                        parameter(setOf(), "targetType", "TypeReference")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                }
                data("TypeReferenceDefault") {
                    supertype("TypeReference")
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeReference") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeReference")
                    }
                }
                data("RootExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("RootExpression")
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "asReference", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "asReference", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "name", "String", false)
                }
                data("PrefixExpressionDefault") {
                    supertype("PrefixExpression")
                    constructor_ {
                        parameter(setOf(), "operator", "String")
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, STR), "operator", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("PropertyCallDefault") {
                    supertype("PropertyCall")
                    constructor_ {
                        parameter(setOf(), "propertyName", "String")
                    }
                    propertyOf(setOf(VAL, STR), "propertyName", "String", false)
                }
                data("OnExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("OnExpression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAR, CMP, STR), "propertyAssignments", "List", false) {
                        typeArgument("AssignmentStatement")
                    }
                }
                data("NavigationExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("NavigationExpression")
                    constructor_ {
                        parameter(setOf(), "start", "Expression")
                        parameter(setOf(), "parts", "List") { typeArgument("NavigationPart") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "parts", "List", false) {
                        typeArgument("NavigationPart")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "start", "Expression", false)
                }
                data("MethodCallDefault") {
                    supertype("MethodCall")
                    constructor_ {
                        parameter(setOf(), "methodName", "String")
                        parameter(setOf(), "arguments", "List") { typeArgument("Expression") }
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeReference") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "arguments", "List", false) {
                        typeArgument("Expression")
                    }
                    propertyOf(setOf(VAL, STR), "methodName", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeReference")
                    }
                }
                data("LiteralExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("LiteralExpression")
                    constructor_ {
                        parameter(setOf(), "qualifiedTypeName", "QualifiedName")
                        parameter(setOf(), "value", "Any")
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedTypeName", "QualifiedName", false)
                    propertyOf(setOf(VAL, STR), "value", "Any", false)
                }
                data("LambdaExpressionDefault") {
                    supertype("LambdaExpression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("InfixExpressionDefault") {
                    supertype("InfixExpression")
                    constructor_ {
                        parameter(setOf(), "expressions", "List") { typeArgument("Expression") }
                        parameter(setOf(), "operators", "List") { typeArgument("String") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "expressions", "List", false) {
                        typeArgument("Expression")
                    }
                    propertyOf(setOf(VAR, STR), "operators", "List", false) {
                        typeArgument("String")
                    }
                }
                data("IndexOperationDefault") {
                    supertype("IndexOperation")
                    constructor_ {
                        parameter(setOf(), "indices", "List") { typeArgument("Expression") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "indices", "List", false) {
                        typeArgument("Expression")
                    }
                }
                data("GroupExpressionDefault") {
                    supertype("GroupExpression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("ExpressionAbstract") {
                    supertype("Expression")
                    constructor_ {}
                }
                data("CreateTupleExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("CreateTupleExpression")
                    constructor_ {
                        parameter(setOf(), "propertyAssignments", "List") { typeArgument("AssignmentStatement") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "propertyAssignments", "List", false) {
                        typeArgument("AssignmentStatement")
                    }
                }
                data("CreateObjectExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("CreateObjectExpression")
                    constructor_ {
                        parameter(setOf(), "possiblyQualifiedTypeName", "PossiblyQualifiedName")
                        parameter(setOf(), "constructorArguments", "List") { typeArgument("AssignmentStatement") }
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeReference") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "constructorArguments", "List", false) {
                        typeArgument("AssignmentStatement")
                    }
                    propertyOf(setOf(VAL, REF, STR), "possiblyQualifiedTypeName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAR, CMP, STR), "propertyAssignments", "List", false) {
                        typeArgument("AssignmentStatement")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeReference")
                    }
                }
                data("ReferenceLiteralExpressionDefault") {
                    supertype("ExpressionAbstract")
                    supertype("ReferenceLiteralExpression")
                    constructor_ {
                        parameter(setOf(), "locator", "String")
                        parameter(setOf(), "targetType", "TypeReference")
                    }
                    propertyOf(setOf(VAL, STR), "locator", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                }
                data("CastExpressionDefault") {
                    supertype("CastExpression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                        parameter(setOf(), "targetType", "TypeReference")
                        parameter(setOf(), "isSafe", "Boolean")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                    propertyOf(setOf(VAL, STR), "isSafe", "Boolean", false)
                }
                data("AssignmentStatementDefault") {
                    supertype("AssignmentStatement")
                    constructor_ {
                        parameter(setOf(), "lhsPropertyName", "String")
                        parameter(setOf(), "rhs", "Expression")
                    }
                    propertyOf(setOf(VAL, STR), "lhsPropertyName", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "rhs", "Expression", false)
                }
            }
        }
    }

    override val asmTransformDomain by lazy {
        asmTransform(
            name = NAME,
            typesDomain = typesDomain,
            createTypes = false
        ) {
            namespace(qualifiedName = NAMESPACE_NAME) {
                ruleSet(NAME) {
                    importTypes("net.akehurst.language.expressions.api")
                    createObject("expression", "Expression") { /* custom syntax analyser */ }
                    createObject("rootExpression", "RootExpression") { /* custom syntax analyser */ }
                    //TODO
                }
            }
        }
    }

    override val crossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            declarationsFor(NAMESPACE_NAME) {

            }
        }
    }

    override val formatDomain by lazy {
        formatDomain(NAME) {
            namespace(NAMESPACE_NAME) {

//            TODO("not implemented")
            }
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME, sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                }
            }
        }
    }

    override val defaultTargetGrammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule = "expression"

    override val syntaxAnalyser by lazy { ExpressionsSyntaxAnalyser() }
    override val semanticAnalyser by lazy { ExpressionsSemanticAnalyser() }
    override val completionProvider by lazy { ExpressionsCompletionProvider() }


    override fun toString() = "${AglGrammar.NAMESPACE_NAME}.${AglGrammar.NAME}"
}