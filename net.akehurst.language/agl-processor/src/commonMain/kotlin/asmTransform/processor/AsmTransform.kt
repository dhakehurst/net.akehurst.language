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
          interface AsmTransformDomain {
            
          }
        namespace net.akehurst.language.asmTransform.asm
          import std
          import net.akehurst.language.base.asm
          import net.akehurst.language.asmTransform.api
          import net.akehurst.language.grammar.api
          import net.akehurst.language.types.api
          data AsmTransformationRuleDefault {
            ref var str grammarRule: GrammarRule
          }
          data ModifyObjectRuleDefault {
            ref val str typeDefinition: TypeDefinition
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
        namespace net.akehurst.language.asmTransform.asm
          references {
            in AsmTransformationRuleDefault {
              property grammarRule refers-to GrammarRule
            }
            in ModifyObjectRuleDefault {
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
        typesDomain(NAME, true, AglTypes.typesDomain.namespace) {
            namespace("net.akehurst.language.asmTransform.api", listOf("std", "net.akehurst.language.base.api")) {
                interface_("AsmTransformDomain") {}
            }
            namespace("net.akehurst.language.asmTransform.asm", listOf("std", "net.akehurst.language.base.asm", "net.akehurst.language.asmTransform.api", "net.akehurst.language.grammar.api", "net.akehurst.language.types.api")) {
                //TODO: the other types, currently only what completion (of asm-transform definitions) needs
                data("AsmTransformationRuleDefault") {
                    // a reference to the GrammarRule, by its name as written (TP6 a)
                    propertyOf(setOf(VAR, REF, STR), "grammarRule", "GrammarRule", false)
                }
                data("ModifyObjectRuleDefault") {
                    // a reference to the TypeDefinition, by its name as written (TP6 a)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false)
                }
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
                        "net.akehurst.language.asmTransform.api",
                        "net.akehurst.language.asmTransform.asm"
                    )
                    createObject("unit", "AsmTransformDomain") {

                    }
                    // custom SyntaxAnalyser, the assignment says which property the grammar rule name gives a value to (used for completion)
                    createObject("transformRule", "AsmTransformationRuleDefault") { assignment("grammarRule", "child[0]") }
                    transRule("grammarRuleName", "String", "child[0]")
                    // a modify rule and a modify clause share the block, its type name is completed as for a modify rule
                    createObject("modifyBlock", "ModifyObjectRuleDefault") { assignment("typeDefinition", "child[2]") }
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
                                nameOrQName := child[0]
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
            declarationsFor("net.akehurst.language.asmTransform.asm") {
                reference("AsmTransformationRuleDefault") { property("grammarRule", listOf("GrammarRule"), null) }
                // TypeDefinition is the type of the types in a context from a types domain (contextFromTypesDomain)
                reference("ModifyObjectRuleDefault") { property("typeDefinition", listOf("TypeDefinition"), null) }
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