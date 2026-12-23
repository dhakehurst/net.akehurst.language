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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.types.processor.AglTypes
import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.CompletionProvider
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.asm.*
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.regex.api.CommonRegexPatterns
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.types.api.PropertyCharacteristic.*

object AsmTransform : LanguageObjectAbstract<AsmTransformDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "AsmTransform"
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) }

    // must be the same as [grammarDomain] (checked by test_asmTransformLanguage.process_grammarString_EQ_grammarModel)
    override val grammarString: String = """
namespace $NAMESPACE_NAME

grammar $NAME : Base {
    override namespace = 'namespace' possiblyQualifiedName option* import* asmTransform* ;
    asmTransform = 'asm-transform' IDENTIFIER extends? '{' option* typeImport* transformRule* '}' ;
    extends = ':' [possiblyQualifiedName / ',']+ ;
    typeImport = 'import-types' possiblyQualifiedName ;
    transformRule = grammarRuleName ':' transformRuleRhs modifyClause* ;
    transformRuleRhs = expressionRule | modifyRule ;
    expressionRule = expression ;
    modifyRule = modifyBlock ;
    modifyClause = 'modify' '(' expression ')' modifyBlock ;
    modifyBlock = '{' modifyVariable? possiblyQualifiedTypeName '->' assignmentStatement+ '}' ;
    modifyVariable = IDENTIFIER ':' ;
    assignmentStatement = '&'? propertyName ':=' expression ;
    propertyName = IDENTIFIER ;
    grammarRuleName = IDENTIFIER ;
    possiblyQualifiedTypeName = possiblyQualifiedName ;
    expression = ${AglExpressions.NAME}::expression ;
}
    """

    override val typesString: String = """
        namespace net.akehurst.language.asmTransform.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.grammar.api
          import net.akehurst.language.types.api
          import net.akehurst.language.expressions.api
          data AsmTransformDomain : Domain<AsmTransformNamespace, AsmTransformRuleSet> {
            constructor(val str name: SimpleName, options: OptionHolder = OptionHolder() { }, namespace: List<AsmTransformNamespace> = List())
            ref var str typesDomain: TypesDomain?
          }
          data AsmTransformNamespace : Namespace<AsmTransformRuleSet> {
            constructor(val str qualifiedName: QualifiedName, options: OptionHolder = OptionHolder() { }, import: List<Import> = List())
          }
          data AsmTransformRuleSet : Definition<AsmTransformRuleSet> {
            constructor(ref val str namespace: AsmTransformNamespace, val str name: SimpleName, argExtends: List<DefinitionReference<AsmTransformRuleSet>> = List(), cmp val str options: OptionHolder = OptionHolder() { }, _rules: List<AsmTransformationRule>)
            cmp var str extends: List<DefinitionReference<AsmTransformRuleSet>>
            var str importTypes: List<Import>
            cmp var str rule: List<AsmTransformationRule>
            val drv modifyObjectRules: List<ModifyObjectRule>
          }
          data AsmTransformationRule {
            constructor(cmp val str expression: Expression)
            ref var str grammarRule: GrammarRule
            cmp var str modifyClauses: List<ModifyClause>
            val drv isResolved: Boolean
            val drv resolvedType: TypeInstance
            val drv unionMemberIndexByOption: List<Integer>
          }
          data ModifyClause {
            constructor(cmp val str target: Expression, val str variableName: String?, typeDefinition: TypeDefinition, cmp val str modifyStatements: List<VariableAssignmentStatement>)
            ref val str typeDefinition: TypeDefinition
          }
          data ModifyObjectRule : AsmTransformationRule {
            constructor(typeDefinition: TypeDefinition, cmp val str modifyStatements: List<VariableAssignmentStatement>, val str variableName: String? = ${'$'}nothing)
            ref val str typeDefinition: TypeDefinition
            val drv expression: Expression
          }
          interface SelfStatement {
            
          }
    """.trimIndent()

    override val kompositeString: String = """
        namespace net.akehurst.language.asmTransform.api
          // TODO
    """

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """

    override val crossReferenceString = """
        namespace net.akehurst.language.asmTransform.api
          references {
            in AsmTransformationRule {
              property grammarRule refers-to GrammarRule
            }
            in ModifyObjectRule {
              property typeDefinition refers-to TypeDefinition
            }
          }
    """.trimIndent()

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} {
            $$ "${CommonRegexPatterns.LITERAL.escapedFoAgl.value}" {
              foreground: darkgreen;
              font-weight: bold;
            }
          }
      """

    override val formatString: String = """
        namespace $NAMESPACE_NAME
            // TODO
    """

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    extendsGrammar(AglBase.defaultTargetGrammar.selfReference)

                    concatenation("namespace", overrideKind = OverrideKind.REPLACE) {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("asmTransform") }
                    }
                    concatenation("asmTransform") {
                        lit("asm-transform"); ref("IDENTIFIER"); opt { ref("extends") }
                        lit("{")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("typeImport") }
                        lst(0, -1) { ref("transformRule") }
                        lit("}")
                    }
                    concatenation("extends") { lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") } }
                    concatenation("typeImport") { lit("import-types"); ref("possiblyQualifiedName") }
                    concatenation("transformRule") {
                        ref("grammarRuleName"); lit(":");ref("transformRuleRhs"); lst(0, -1) { ref("modifyClause") }
                    }
                    choice("transformRuleRhs") {
                        ref("expressionRule")
                        ref("modifyRule")
                    }
                    concatenation("expressionRule") {
                        ref("expression")
                    }
                    concatenation("modifyRule") { ref("modifyBlock") }
                    concatenation("modifyClause") {
                        lit("modify"); lit("("); ref("expression"); lit(")"); ref("modifyBlock")
                    }
                    concatenation("modifyBlock") {
                        lit("{"); opt { ref("modifyVariable") }; ref("possiblyQualifiedTypeName"); lit("->"); lst(1, -1) { ref("assignmentStatement") }; lit("}")
                    }
                    concatenation("modifyVariable") { ref("IDENTIFIER"); lit(":") }
                    concatenation("assignmentStatement") {
                        opt { lit("&") }; ref("propertyName"); lit(":="); ref("expression")
                    }
                    concatenation("propertyName") { ref("IDENTIFIER") }
                    concatenation("grammarRuleName") { ref("IDENTIFIER") }
                    concatenation("possiblyQualifiedTypeName") { ref("possiblyQualifiedName") }
                    concatenation("expression") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "expression") }
                }
            }
        }
    }

    override val typesDomain by lazy {
        typesDomain(NAME, true, AglExpressions.typesDomain.namespace) {
            // David 22 Dec 2026: one type per Kotlin interface, a concrete one is a data type whose implementation is the Kotlin class that implements it
            namespace(
                "net.akehurst.language.asmTransform.api",
                listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.grammar.api", "net.akehurst.language.types.api", "net.akehurst.language.expressions.api")
            ) {
                data("AsmTransformDomain", AsmTransformDomainDefault::class) {
                    supertype("Domain") { ref("AsmTransformNamespace"); ref("AsmTransformRuleSet") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "namespace", "List", defaultValue = "List()") {
                            typeArgument("AsmTransformNamespace")
                        }
                    }
                    // the types domain the transform was evaluated against, not owned
                    propertyOf(setOf(VAR, REF, STR), "typesDomain", "TypesDomain", true)
                }
                data("AsmTransformNamespace", AsmTransformNamespaceDefault::class) {
                    supertype("Namespace") { ref("AsmTransformRuleSet") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "import", "List", defaultValue = "List()") {
                            typeArgument("Import")
                        }
                    }
                }
                data("AsmTransformRuleSet", AsmTransformRuleSetDefault::class) {
                    supertype("Definition") { ref("AsmTransformRuleSet") }
                    constructor_ {
                        parameter(setOf(VAL, REF, STR), "namespace", "AsmTransformNamespace")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(), "argExtends", "List", defaultValue = "List()") {
                            typeArgument("DefinitionReference") {
                                typeArgument("AsmTransformRuleSet")
                            }
                        }
                        parameter(setOf(CMP, VAL, STR), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "_rules", "List") {
                            typeArgument("AsmTransformationRule")
                        }
                    }
                    propertyOf(setOf(CMP, VAR, STR), "extends", "List", false) {
                        typeArgument("DefinitionReference") {
                            typeArgument("AsmTransformRuleSet")
                        }
                    }
                    propertyOf(setOf(VAR, STR), "importTypes", "List", false) {
                        typeArgument("Import")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "rule", "List", false) {
                        typeArgument("AsmTransformationRule")
                    }
                    propertyOf(setOf(VAL, DER), "modifyObjectRules", "List", false) {
                        typeArgument("ModifyObjectRule")
                    }
                }
                data("AsmTransformationRule", AsmTransformationRuleDefault::class) {
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                    // a reference to the GrammarRule, by its name as written (TP6 a)
                    propertyOf(setOf(VAR, REF, STR), "grammarRule", "GrammarRule", false, kotlinHoldsReference = true)
                    propertyOf(setOf(CMP, VAR, STR), "modifyClauses", "List", false) {
                        typeArgument("ModifyClause")
                    }
                    // results of semantic analysis
                    propertyOf(setOf(VAL, DER), "isResolved", "Boolean", false)
                    propertyOf(setOf(VAL, DER), "resolvedType", "TypeInstance", false)
                    propertyOf(setOf(VAL, DER), "unionMemberIndexByOption", "List", false) {
                        typeArgument("Integer")
                    }
                }
                data("ModifyObjectRule", ModifyObjectRuleDefault::class) {
                    supertype("AsmTransformationRule")
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(CMP, VAL, STR), "modifyStatements", "List") {
                            typeArgument("VariableAssignmentStatement")
                        }
                        parameter(setOf(VAL, STR), "variableName", "String", true, defaultValue = "\$nothing")
                    }
                    // a reference to the TypeDefinition, by its name as written (TP6 a)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false, kotlinHoldsReference = true)
                    // made from the modify statements
                    propertyOf(setOf(VAL, DER), "expression", "Expression", false)
                }
                data("ModifyClause", ModifyClauseDefault::class) {
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "target", "Expression")
                        parameter(setOf(VAL, STR), "variableName", "String", true)
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(CMP, VAL, STR), "modifyStatements", "List") {
                            typeArgument("VariableAssignmentStatement")
                        }
                    }
                    // a reference to the TypeDefinition, by its name as written (TP6 a)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false, kotlinHoldsReference = true)
                }
                interface_("SelfStatement") {}
            }
        }
    }

    override val asmTransformDomain: AsmTransformDomain by lazy {
        asmTransform(
            name = NAME,
            typesDomain = typesDomain,
            createTypes = false
        ) {
            namespace(qualifiedName = NAMESPACE_NAME) {
                ruleSet(NAME) {
                    importTypes(
                        "net.akehurst.language.asmTransform.api"
                    )
                    createObject("unit", "AsmTransformDomain") {

                    }
                    // custom SyntaxAnalyser, the assignment says which property the grammar rule name gives a value to (used for completion)
                    createObject("transformRule", "AsmTransformationRule") { assignment("grammarRule", "child[0]") }
                    transRule("grammarRuleName", "String", "child[0]")
                    // a modify rule and a modify clause share the block, its type name is completed as for a modify rule
                    createObject("modifyBlock", "ModifyObjectRule") { assignment("typeDefinition", "child[2]") }
                    transRule("possiblyQualifiedTypeName", "String", "child[0]")
                    transRule("possiblyQualifiedName", "String", "\$matchedText")
                    //TODO: currently the types are not found in the typemodel
                    //    createObject("unit", "DefinitionBlock") {
                    //        assignment("definitions", "child[1]")
                    //    }
                    /*
                    createObject("grammar", "Grammar") {
                        assignment("namespace", "child[1]")
                        assignment("name", "child[1]")
                        assignment("options", "child[4]")
                    }


                    createObject("embedded", "Embedded") {
                        assignment("embeddedGoalName", "child[2].name")
                        assignment(
                            "embeddedGrammarReference",
                            """
                            GrammarReference {
                                localNamespace := ???
                                reference := child[0]
                            }
                            """.trimIndent()
                        )
                    }
                    createObject("terminal", "Terminal") {
                        assignment("value", "child[0].dropAtBothEnds(1)")
                        assignment("isPattern", "1 == \$alternative")
                    }

                    transRule("qualifiedName", "String", "children.join()")

                    leafStringRule("LITERAL")
                    leafStringRule("PATTERN")
                    leafStringRule("NATURAL")
                    leafStringRule("NATURAL_GT_ZERO")

                     */
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            // GrammarRule is the type of the rules in a context from a grammar (contextFromGrammar, used by contextFromGrammarAndTypesDomain)
            declarationsFor("net.akehurst.language.asmTransform.api") {
                reference("AsmTransformationRule") { property("grammarRule", listOf("GrammarRule"), null) }
                // TypeDefinition is the type of the types in a context from a types domain (contextFromTypesDomain)
                reference("ModifyObjectRule") { property("typeDefinition", listOf("TypeDefinition"), null) }
            }
        }
    }

    override val formatDomain: AglFormatDomain by lazy {
        formatDomain(NAME) {
//            TODO("not implemented")
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME,  sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                }
            }
        }
    }

    override val defaultTargetGrammar: Grammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule: String = "unit"

    override val syntaxAnalyser: SyntaxAnalyser<AsmTransformDomain> by lazy { AsmTransformSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<AsmTransformDomain, SentenceContext> by lazy { AsmTransformSemanticAnalyser() }
    override val completionProvider: CompletionProvider<AsmTransformDomain, SentenceContext> by lazy { AsmTransformCompletionProvider() }

    override fun toString(): String = "${NAMESPACE_NAME}.${NAME}"

}