/**
 * Copyright (C) 2020 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.format.processor

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.Agl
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
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain


object AglFormat : LanguageObjectAbstract<AglFormatDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "Format"
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) } //TODO: should be AglExpressions

    override val grammarString = """
        namespace $NAMESPACE_NAME
        grammar Template {
            // no skip rules
            templateString = '"' templateContent* '"' ;
            templateContent = text | templateExpression ;
            text = RAW_TEXT ;
            templateExpression = templateExpressionProperty | templateExpressionList | templateExpressionEmbedded ;
            templateExpressionProperty = DOLLAR_IDENTIFIER ;
            templateExpressionList = '$[' $NAME::separatedList ']' ;
            templateExpressionEmbedded = '${'$'}{' $NAME::embeddedExpression '}' ;
            
            leaf DOLLAR_IDENTIFIER = "[$][a-zA-Z_][a-zA-Z_0-9-]*" ;
            leaf RAW_TEXT = "([^$\"\\]+|\\.)+" ;
        }
        
        grammar $NAME : ${AglExpressions.NAME} {
            override definition = format | function ;
            format = 'format' IDENTIFIER formatParameters? extends? '{' option* formatRule* '}' ;
            formatParameters = '(' [parameter / ',']* ')' ;
            extends = ':' [possiblyQualifiedName / ',']+ ;
            formatRule = typeReference '->' expression ;
            
            override literalExpression = literal | templateExpression ;
            templateExpression = Template::templateString ;
            
            viaFormatSet = 'via' possiblyQualifiedName ;
            //embeddedExpression is used from Template, but part of this grammar
            embeddedExpression = expression viaFormatSet? ;
            
            // separatedList is used from Template, but part of this grammar
            separatedList = expression 'sep' separator viaFormatSet? ;
            separator = STRING | rootExpression ;
        }
    """

    override val typesString: String = ""

    override val kompositeString: String = """
        namespace ${NAMESPACE_NAME}.format.api
          // TODO
    """.trimIndent()

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val crossReferenceString = """
        namespace net.akehurst.language.expressions.asm
          references {
            in TypeReferenceDefault {
              property possiblyQualifiedName refers-to TypeDefinition
            }
          }
    """.trimIndent()

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} : ${AglBase.NAME} {

          }
      """

    override val formatString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(name = NAME, registry = Agl.registry) {
            namespace(NAMESPACE_NAME) {
                grammar("Template") {
                    concatenation("templateString") {
                        lit("\""); lst(0, -1) { ref("templateContent") }; lit("\"")
                    }
                    choice("templateContent") {
                        ref("text")
                        ref("templateExpression")
                    }
                    concatenation("text") { ref("RAW_TEXT") }
                    choice("templateExpression") {
                        ref("templateExpressionProperty")
                        ref("templateExpressionList")
                        ref("templateExpressionEmbedded")
                    }
                    concatenation("templateExpressionProperty") { ref("DOLLAR_IDENTIFIER") }
                    concatenation("templateExpressionList") {
                        lit("\$["); ebd(NAME, "separatedList"); lit("]")
                    }
                    concatenation("templateExpressionEmbedded") {
                        lit("\${"); ebd(NAME, "embeddedExpression"); lit("}")
                    }
                    concatenation("DOLLAR_IDENTIFIER", isLeaf = true) { pat("[$][a-zA-Z_][a-zA-Z_0-9-]*") }
                    concatenation("RAW_TEXT", isLeaf = true) {
                        pat("([^\$\"\\\\]+|\\\\.)+")
                    }
                }
                grammar(NAME) {
                    extendsGrammar(AglExpressions.defaultTargetGrammar.selfReference)
                    choice("definition", overrideKind = OverrideKind.REPLACE) {
                        ref("format")
                        ref("function")
                    }
                    concatenation("format") {
                        lit("format"); ref("IDENTIFIER"); opt { ref("formatParameters") }; opt { ref("extends") }; lit("{");
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("formatRule") }
                        lit("}")
                    }
                    concatenation("formatParameters") {
                        lit("("); spLst(0, -1) { ref("parameter"); lit(",") }; lit(")")
                    }
                    concatenation("extends") {
                        lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") }
                    }
                    concatenation("formatRule") {
                        ref("typeReference"); lit("->"); ref("expression")
                    }
                    // override literalExpression += literal | templateExpression ;
                    choice("literalExpression", overrideKind = OverrideKind.REPLACE) {
                        ref("literal")
                        ref("templateExpression")
                    }
                    concatenation("templateExpression") {
                        ebd("Template", "templateString")
                    }
                    concatenation("viaFormatSet") { lit("via"); ref("possiblyQualifiedName") }
                    //embeddedExpression is used from Template, but part of this grammar
                    // embeddedExpression = expression viaFormatSet? ;
                    concatenation("embeddedExpression") { ref("expression"); opt { ref("viaFormatSet") } }
                    // separatedList is used from Template, but part of this grammar
                    // separatedList = expression 'sep' separator viaFormatSet? ;
                    concatenation("separatedList") {
                        ref("expression"); lit("sep"); ref("separator"); opt { ref("viaFormatSet") }
                    }
                    choice("separator") {
                        ref("STRING")
                        ref("rootExpression") // includes '$id' with 'SPECIAL'
                    }
                }
            }
        }
    }

    const val komposite = """
    """

    override val typesDomain: TypesDomain by lazy {
        //TODO: the types of the format domain; the expressions types are used for completion (TypeReferenceDefault)
        typesDomain(NAME, true, AglExpressions.typesDomain.namespace) { }
    }

    override val asmTransformDomain: AsmTransformDomain by lazy {
        asmTransform(
            name = NAME,
            typesDomain = typesDomain,
            createTypes = false
        ) {
            namespace(NAMESPACE_NAME) {
                ruleSet(NAME) {
                    //TODO: the other rules, currently only what completion (of format definitions) needs:
                    // the assignment says which property a type name gives a value to
                    importTypes("net.akehurst.language.base.api", "net.akehurst.language.expressions.asm")
                    createObject("typeReference", "TypeReferenceDefault") { /* custom SyntaxAnalyser */ assignment("possiblyQualifiedName", "child[0]") }
                    transRule("possiblyQualifiedName", "PossiblyQualifiedName", "children")
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            // TypeDefinition is the type of the types in a context from a types domain (contextFromTypesDomain)
            declarationsFor("net.akehurst.language.expressions.asm") {
                reference("TypeReferenceDefault") { property("possiblyQualifiedName", listOf("TypeDefinition"), null) }
            }
        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME, sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                    tagRule("DOLLAR_IDENTIFIER") {
                        declaration("foreground", "darkblue")
                        declaration("font-style", "italic")
                    }
                }
            }
        }
    }

    override val formatDomain by lazy {
        formatDomain(NAME) {
//            TODO("not implemented")
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val defaultTargetGrammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule = "unit"

    override val syntaxAnalyser: SyntaxAnalyser<AglFormatDomain>? by lazy { AglFormatSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<AglFormatDomain, SentenceContext>? by lazy { AglFormatSemanticAnalyser() }
    override val completionProvider: CompletionProvider<AglFormatDomain, SentenceContext>? by lazy { AglFormatCompletionProvider() }

}