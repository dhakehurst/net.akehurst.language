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
import net.akehurst.language.expressions.asm.*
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
              | typeLiteral
              ;
            rootExpression = '&'? propertyReference ;
            literalExpression = literal ;
            
            navigationExpression = navigationRoot navigationPart+ ;
            navigationRoot 
             = rootExpression
             | literalExpression
             | functionCall
             | group
             | typeLiteral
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
            // C8b (David 28 Dec 2026): a tuple field may declare its type, 'tuple { x: T? := e }'; a field of nullable type is a catch point
            tuple = 'tuple' '{' tupleField* '}' ;
            tupleField = '&'? propertyName (':' typeReference)? ASSIGN_OP expression ;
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
            
            // RQ4 (David 23 Dec 2026): 'T.$self' is a type literal; a plain 'a.b.T.$self' is parsed as a navigation and changed by
            // the syntax analyser, this rule gives the forms a navigation cannot have: 'List<String>.$self', 'T?.$self'
            typeLiteral = possiblyQualifiedName typeLiteralSuffix '.' '$self' ;
            typeLiteralSuffix = typeArgumentList '?'? | '?' ;
            // a union of types when more than one ('A | B'), 'A | B?' is the same as '(A | B)?' (with a warning)
            typeReference = [typeReferenceItem / '|']+ ;
            typeReferenceItem = namedTypeReference | groupedTypeReference ;
            namedTypeReference = possiblyQualifiedName typeArgumentList? '?'? ;
            groupedTypeReference = '(' typeReference ')' '?'? ;
            // DP43a (David 29 Dec 2026): the type syntax of the types DSL, a named type argument is a tuple field ('TupleType<ref dest: Item>')
            typeArgumentList = '<' [ typeArgument / ',']* '>' ;
            typeArgument = typeArgumentName? typeReference ;
            typeArgumentName = cmp_ref? typeArgumentFieldName ':' ;
            typeArgumentFieldName = propertyName ;
            cmp_ref = 'cmp' | 'ref' ;
            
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
          import net.akehurst.language.types.api
          data CastExpression : Expression {
            constructor(expression: Expression, targetType: TypeReference, isSafe: Boolean = false)
            cmp val str expression: Expression
            cmp val str targetType: TypeReference
            val str isSafe: Boolean
          }
          data CreateObjectExpression : Expression {
            constructor(possiblyQualifiedTypeName: PossiblyQualifiedName, constructorArguments: List<VariableAssignmentStatement>, typeArguments: List<TypeReference> = List())
            cmp val str possiblyQualifiedTypeName: PossiblyQualifiedName
            cmp val str constructorArguments: List<VariableAssignmentStatement>
            cmp val str typeArguments: List<TypeReference>
            cmp var str propertyAssignments: List<VariableAssignmentStatement>
          }
          data CreateTupleExpression : Expression {
            constructor(propertyAssignments: List<VariableAssignmentStatement>)
            cmp val str propertyAssignments: List<VariableAssignmentStatement>
          }
          data FunctionCall : Expression {
            constructor(possiblyQualifiedName: PossiblyQualifiedName, arguments: List<Expression>)
            cmp val str possiblyQualifiedName: PossiblyQualifiedName
            cmp val str arguments: List<Expression>
          }
          data FunctionParameter {
            constructor(val str name: String, cmp val str typeRef: TypeReference, cmp val str defaultValueExpression: Expression?)
          }
          data GroupExpression : Expression {
            constructor(expression: Expression)
            cmp val str expression: Expression
          }
          data IndexOperation : NavigationPart {
            constructor(indices: List<Expression>)
            cmp val str indices: List<Expression>
          }
          data InfixExpression : Expression {
            constructor(expressions: List<Expression>, operators: List<String>)
            cmp val str expressions: List<Expression>
            val str operators: List<String>
          }
          data LambdaExpression : Expression {
            constructor(variables: List<String>, expression: Expression)
            val str variables: List<String>
            cmp val str expression: Expression
          }
          data LiteralExpression : Expression {
            constructor(qualifiedTypeName: QualifiedName, value: Any)
            val str qualifiedTypeName: QualifiedName
            val str value: Any
          }
          data MethodCall : NavigationPart {
            constructor(methodName: String, arguments: List<Expression>, typeArguments: List<TypeReference> = List())
            val str methodName: String
            cmp val str arguments: List<Expression>
            cmp val str typeArguments: List<TypeReference>
          }
          data NavigationExpression : Expression {
            constructor(start: Expression, parts: List<NavigationPart>)
            cmp val str start: Expression
            cmp val str parts: List<NavigationPart>
          }
          data OnExpression : Expression {
            constructor(expression: Expression)
            cmp val str expression: Expression
            cmp var str propertyAssignments: List<VariableAssignmentStatement>
          }
          data PrefixExpression : Expression {
            constructor(operator: String, expression: Expression)
            val str operator: String
            cmp val str expression: Expression
          }
          data PropertyCall : NavigationPart {
            constructor(propertyName: String, asReference: Boolean = false)
            val str propertyName: String
            val str asReference: Boolean
          }
          data ReferenceLiteralExpression : CreateObjectExpression {
            constructor(locator: String, targetType: TypeReference)
            val str locator: String
            cmp val str targetType: TypeReference
            drv possiblyQualifiedTypeName: PossiblyQualifiedName
            drv constructorArguments: List<VariableAssignmentStatement>
            drv typeArguments: List<TypeReference>
          }
          data RootExpression : Expression {
            constructor(name: String, asReference: Boolean = false)
            val str name: String
            val str asReference: Boolean
          }
          data StatementBlockExpression : Expression {
            constructor(assignment: List<VariableAssignmentStatement>, expression: Expression)
            cmp val str assignment: List<VariableAssignmentStatement>
            cmp val str expression: Expression
          }
          data TernaryConditionExpression : Expression {
            constructor(condition: Expression, trueExpression: Expression, falseExpression: Expression)
            cmp val str condition: Expression
            cmp val str trueExpression: Expression
            cmp val str falseExpression: Expression
          }
          data NamedTypeReference : TypeReference {
            constructor(ref val str typeDefinition: TypeDefinition, typeArguments: List<TypeReference>, isNullable: Boolean)
            cmp val str typeArguments: List<TypeReference>
            val str isNullable: Boolean
          }
          data UnionTypeReference : TypeReference {
            constructor(alternatives: List<TypeReference>, isNullable: Boolean)
            cmp val str alternatives: List<TypeReference>
            val str isNullable: Boolean
          }
          data TupleTypeReference : TypeReference {
            constructor(typeName: PossiblyQualifiedName, field: List<TupleTypeFieldReference>, isNullable: Boolean)
            cmp val str typeName: PossiblyQualifiedName
            cmp val str field: List<TupleTypeFieldReference>
            val str isNullable: Boolean
          }
          data TupleTypeFieldReference {
            constructor(name: String, characteristics: Set<PropertyCharacteristic>, typeRef: TypeReference)
            val str name: String
            val str characteristics: Set<PropertyCharacteristic>
            cmp val str typeRef: TypeReference
          }
          data TypeReferenceExpression : Expression {
            constructor(targetType: TypeReference)
            cmp val str targetType: TypeReference
          }
          data TypeLiteralExpression : Expression {
            constructor(cmp val str targetType: NamedTypeReference)
          }
          data TypeTestExpression : Expression {
            constructor(expression: Expression, targetType: TypeReference)
            cmp val str expression: Expression
            cmp val str targetType: TypeReference
          }
          data VariableAssignmentStatement : Expression {
            constructor(variable: VariableDefinition, rhs: Expression, isReference: Boolean = false)
            cmp val str variable: VariableDefinition
            cmp val str rhs: Expression
            val str isReference: Boolean
          }
          data VariableDefinition {
            constructor(name: String, typeRef: TypeReference?)
            val str name: String
            cmp val str typeRef: TypeReference?
          }
          data WhenExpression : Expression {
            constructor(options: List<WhenOption>, elseOption: WhenOptionElse, subject: Expression? = ${'$'}nothing)
            cmp val str subject: Expression?
            cmp val str options: List<WhenOption>
            cmp val str elseOption: WhenOptionElse
          }
          data WhenOption {
            constructor(condition: Expression, expression: Expression)
            cmp val str condition: Expression
            cmp val str expression: Expression
          }
          data WhenOptionElse {
            constructor(expression: Expression)
            cmp val str expression: Expression
          }
          data WithExpression : Expression {
            constructor(withContext: Expression, expression: Expression)
            cmp val str withContext: Expression
            cmp val str expression: Expression
          }
          interface Expression {
            
          }
          interface NavigationPart {
            
          }
          interface TypeReference {
            
          }
    """.trimIndent()

    override val kompositeString = """
        namespace ${NAMESPACE_NAME}.expressions.api
            interface CreateObjectExpression {
                cmp constructorArguments
                cmp typeArguments
                cmp propertyAssignments
            }
            interface ReferenceLiteralExpression {
                cmp targetType
            }
            interface FunctionCall {
                cmp arguments
            }
            interface CreateTupleExpression {
                cmp propertyAssignments
            }
            interface OnExpression {
                cmp expression
                cmp propertyAssignments
            }
            interface NavigationExpression {
                cmp start
                cmp parts
            }
            interface MethodCall {
                cmp arguments
                cmp typeArguments
            }
            interface IndexOperation {
                cmp indices
            }
            interface LambdaExpression {
                cmp expression
            }
            interface StatementBlockExpression {
                cmp assignment
                cmp expression
            }
            interface VariableAssignmentStatement {
                cmp variable
                cmp rhs
            }
            interface VariableDefinition {
                cmp typeRef
            }
            interface WithExpression {
                cmp withContext
                cmp expression
            }
            interface WhenExpression {
                cmp subject
                cmp options
                cmp elseOption
            }
            interface WhenOption {
                cmp condition
                cmp expression
            }
            interface WhenOptionElse {
                cmp expression
            }
            interface TernaryConditionExpression {
                cmp condition
                cmp trueExpression
                cmp falseExpression
            }
            interface InfixExpression {
                cmp expressions
            }
            interface CastExpression {
                cmp expression
                cmp targetType
            }
            interface PrefixExpression {
                cmp expression
            }
            interface TypeTestExpression {
                cmp expression
                cmp targetType
            }
            interface TypeReferenceExpression {
                cmp targetType
            }
            interface TypeLiteralExpression {
                cmp targetType
            }
            interface NamedTypeReference {
                cmp typeArguments
            }
            interface UnionTypeReference {
                cmp alternatives
            }
            interface TupleTypeReference {
                cmp field
            }
            interface TupleTypeFieldReference {
                cmp typeRef
            }
            interface GroupExpression {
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
        namespace $NAMESPACE_NAME
          references $NAME { }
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
                        ref("typeLiteral")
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
                        ref("typeLiteral")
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
                        lit("tuple"); lit("{"); lst(0, -1) { ref("tupleField") }; lit("}")
                    }
                    concatenation("tupleField") {
                        opt { lit("&") }; ref("propertyName"); opt { grp { lit(":"); ref("typeReference") } }; ref("ASSIGN_OP"); ref("expression")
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
                    // RQ4 (David 23 Dec 2026): type literal, the forms a navigation cannot have ('List<String>.$self', 'T?.$self')
                    concatenation("typeLiteral") { ref("possiblyQualifiedName"); ref("typeLiteralSuffix"); lit("."); lit("\$self") }
                    choice("typeLiteralSuffix") {
                        concat { ref("typeArgumentList"); opt { lit("?") } }
                        concat { lit("?") }
                    }
                    separatedList("typeReference", 1, -1) { ref("typeReferenceItem"); lit("|") }
                    choice("typeReferenceItem") {
                        ref("namedTypeReference")
                        ref("groupedTypeReference")
                    }
                    concatenation("namedTypeReference") { ref("possiblyQualifiedName"); opt { ref("typeArgumentList") }; opt { lit("?") } }
                    concatenation("groupedTypeReference") { lit("("); ref("typeReference"); lit(")"); opt { lit("?") } }
                    concatenation("typeArgumentList") {
                        lit("<"); spLst(0, -1) { ref("typeArgument"); lit(",") }; lit(">")
                    }
                    concatenation("typeArgument") { opt { ref("typeArgumentName") }; ref("typeReference") }
                    concatenation("typeArgumentName") { opt { ref("cmp_ref") }; ref("typeArgumentFieldName"); lit(":") }
                    concatenation("typeArgumentFieldName") { ref("propertyName") }
                    choice("cmp_ref") {
                        lit("cmp")
                        lit("ref")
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
            // David 22 Dec 2026 (try-out): one type per Kotlin interface, a concrete one is a data type whose implementation is the Kotlin class that implements it
            grammarTypeNamespace("net.akehurst.language.expressions.api", listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.types.api")) {
                interface_("Expression") {}
                interface_("NavigationPart") {}
                interface_("TypeReference") {}
                data("RootExpression", RootExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "asReference", "Boolean", defaultValue = "false")
                    }
                    propertyOf(setOf(VAL, STR), "name", "String", false)
                    propertyOf(setOf(VAL, STR), "asReference", "Boolean", false)
                }
                data("LiteralExpression", LiteralExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "qualifiedTypeName", "QualifiedName")
                        parameter(setOf(), "value", "Any")
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedTypeName", "QualifiedName", false)
                    propertyOf(setOf(VAL, STR), "value", "Any", false)
                }
                data("CreateObjectExpression", CreateObjectExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "possiblyQualifiedTypeName", "PossiblyQualifiedName")
                        parameter(setOf(), "constructorArguments", "List") { typeArgument("VariableAssignmentStatement") }
                        parameter(setOf(), "typeArguments", "List", defaultValue = "List()") { typeArgument("TypeReference") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "possiblyQualifiedTypeName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAL, CMP, STR), "constructorArguments", "List", false) { typeArgument("VariableAssignmentStatement") }
                    propertyOf(setOf(VAL, CMP, STR), "typeArguments", "List", false) { typeArgument("TypeReference") }
                    propertyOf(setOf(VAR, CMP, STR), "propertyAssignments", "List", false) { typeArgument("VariableAssignmentStatement") }
                }
                data("ReferenceLiteralExpression", ReferenceLiteralExpressionDefault::class) {
                    supertype("CreateObjectExpression")
                    constructor_ {
                        parameter(setOf(), "locator", "String")
                        parameter(setOf(), "targetType", "TypeReference")
                    }
                    propertyOf(setOf(VAL, STR), "locator", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                    // derived in the Kotlin class: Reference<targetType>, no constructor arguments
                    propertyOf(setOf(VAL, DER), "possiblyQualifiedTypeName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAL, DER), "constructorArguments", "List", false) { typeArgument("VariableAssignmentStatement") }
                    propertyOf(setOf(VAL, DER), "typeArguments", "List", false) { typeArgument("TypeReference") }
                }
                data("FunctionCall", FunctionCallDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "possiblyQualifiedName", "PossiblyQualifiedName")
                        parameter(setOf(), "arguments", "List") { typeArgument("Expression") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "possiblyQualifiedName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAL, CMP, STR), "arguments", "List", false) { typeArgument("Expression") }
                }
                data("CreateTupleExpression", CreateTupleExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "propertyAssignments", "List") { typeArgument("VariableAssignmentStatement") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "propertyAssignments", "List", false) { typeArgument("VariableAssignmentStatement") }
                }
                data("OnExpression", OnExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAR, CMP, STR), "propertyAssignments", "List", false) { typeArgument("VariableAssignmentStatement") }
                }
                data("NavigationExpression", NavigationExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "start", "Expression")
                        parameter(setOf(), "parts", "List") { typeArgument("NavigationPart") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "start", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "parts", "List", false) { typeArgument("NavigationPart") }
                }
                data("PropertyCall", PropertyCallDefault::class) {
                    supertype("NavigationPart")
                    constructor_ {
                        parameter(setOf(), "propertyName", "String")
                        parameter(setOf(), "asReference", "Boolean", defaultValue = "false")
                    }
                    propertyOf(setOf(VAL, STR), "propertyName", "String", false)
                    propertyOf(setOf(VAL, STR), "asReference", "Boolean", false)
                }
                data("MethodCall", MethodCallDefault::class) {
                    supertype("NavigationPart")
                    constructor_ {
                        parameter(setOf(), "methodName", "String")
                        parameter(setOf(), "arguments", "List") { typeArgument("Expression") }
                        parameter(setOf(), "typeArguments", "List", defaultValue = "List()") { typeArgument("TypeReference") }
                    }
                    propertyOf(setOf(VAL, STR), "methodName", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "arguments", "List", false) { typeArgument("Expression") }
                    propertyOf(setOf(VAL, CMP, STR), "typeArguments", "List", false) { typeArgument("TypeReference") }
                }
                data("IndexOperation", IndexOperationDefault::class) {
                    supertype("NavigationPart")
                    constructor_ {
                        parameter(setOf(), "indices", "List") { typeArgument("Expression") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "indices", "List", false) { typeArgument("Expression") }
                }
                data("LambdaExpression", LambdaExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "variables", "List") { typeArgument("String") }
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, STR), "variables", "List", false) { typeArgument("String") }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("StatementBlockExpression", StatementBlockExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "assignment", "List") { typeArgument("VariableAssignmentStatement") }
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "assignment", "List", false) { typeArgument("VariableAssignmentStatement") }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("VariableAssignmentStatement", VariableAssignmentStatementDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "variable", "VariableDefinition")
                        parameter(setOf(), "rhs", "Expression")
                        parameter(setOf(), "isReference", "Boolean", defaultValue = "false")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "variable", "VariableDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "rhs", "Expression", false)
                    propertyOf(setOf(VAL, STR), "isReference", "Boolean", false)
                }
                data("VariableDefinition", VariableDefinitionDefault::class) {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "typeRef", "TypeReference", true)
                    }
                    propertyOf(setOf(VAL, STR), "name", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeRef", "TypeReference", true)
                }
                data("WithExpression", WithExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "withContext", "Expression")
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "withContext", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("WhenExpression", WhenExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "options", "List") { typeArgument("WhenOption") }
                        parameter(setOf(), "elseOption", "WhenOptionElse")
                        parameter(setOf(), "subject", "Expression", true, defaultValue = "\$nothing")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "subject", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "options", "List", false) { typeArgument("WhenOption") }
                    propertyOf(setOf(VAL, CMP, STR), "elseOption", "WhenOptionElse", false)
                }
                data("FunctionParameter", FunctionParameterDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "String")
                        parameter(setOf(VAL, CMP, STR), "typeRef", "TypeReference")
                        parameter(setOf(VAL, CMP, STR), "defaultValueExpression", "Expression", true)
                    }
                }
                data("WhenOption", WhenOptionDefault::class) {
                    constructor_ {
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("WhenOptionElse", WhenOptionElseDefault::class) {
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("TernaryConditionExpression", TernaryConditionExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "trueExpression", "Expression")
                        parameter(setOf(), "falseExpression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "trueExpression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "falseExpression", "Expression", false)
                }
                data("InfixExpression", InfixExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "expressions", "List") { typeArgument("Expression") }
                        parameter(setOf(), "operators", "List") { typeArgument("String") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expressions", "List", false) { typeArgument("Expression") }
                    propertyOf(setOf(VAL, STR), "operators", "List", false) { typeArgument("String") }
                }
                data("CastExpression", CastExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                        parameter(setOf(), "targetType", "TypeReference")
                        parameter(setOf(), "isSafe", "Boolean", defaultValue = "false")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                    propertyOf(setOf(VAL, STR), "isSafe", "Boolean", false)
                }
                data("PrefixExpression", PrefixExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "operator", "String")
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, STR), "operator", "String", false)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                }
                data("TypeTestExpression", TypeTestExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                        parameter(setOf(), "targetType", "TypeReference")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                }
                data("TypeReferenceExpression", TypeReferenceExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "targetType", "TypeReference")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "targetType", "TypeReference", false)
                }
                data("TypeLiteralExpression", TypeLiteralExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "targetType", "NamedTypeReference")
                    }
                }
                data("NamedTypeReference", NamedTypeReferenceDefault::class) {
                    supertype("TypeReference")
                    constructor_ {
                        // RQ2: the parameter defines the 'ref' property (a plain parameter would only be an argument)
                        parameter(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", kotlinHoldsReference = true)
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeReference") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "typeArguments", "List", false) { typeArgument("TypeReference") }
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                }
                data("UnionTypeReference", UnionTypeReferenceDefault::class) {
                    supertype("TypeReference")
                    constructor_ {
                        parameter(setOf(), "alternatives", "List") { typeArgument("TypeReference") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "alternatives", "List", false) { typeArgument("TypeReference") }
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                }
                data("TupleTypeReference", TupleTypeReferenceDefault::class) {
                    supertype("TypeReference")
                    constructor_ {
                        parameter(setOf(), "typeName", "PossiblyQualifiedName")
                        parameter(setOf(), "field", "List") { typeArgument("TupleTypeFieldReference") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "typeName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAL, CMP, STR), "field", "List", false) { typeArgument("TupleTypeFieldReference") }
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                }
                data("TupleTypeFieldReference", TupleTypeFieldReferenceDefault::class) {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "characteristics", "Set") { typeArgument("PropertyCharacteristic") }
                        parameter(setOf(), "typeRef", "TypeReference")
                    }
                    propertyOf(setOf(VAL, STR), "name", "String", false)
                    propertyOf(setOf(VAL, STR), "characteristics", "Set", false) { typeArgument("PropertyCharacteristic") }
                    propertyOf(setOf(VAL, CMP, STR), "typeRef", "TypeReference", false)
                }
                data("GroupExpression", GroupExpressionDefault::class) {
                    supertype("Expression")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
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
            declarationsFor("$NAMESPACE_NAME.$NAME") {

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