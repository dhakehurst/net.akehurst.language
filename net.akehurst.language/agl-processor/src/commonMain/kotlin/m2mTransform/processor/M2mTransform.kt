/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.m2mTransform.processor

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
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.builder.typesDomain

object M2mTransform : LanguageObjectAbstract<M2mTransformDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "M2mTransform"

    /**
     * type name under which an M2mTransformRuleSet is put in a sentence context: a transform of the text may extend it (a library transform, MT20),
     * and a transform test may test it
     */
    val transformRuleSetItemTypeName = QualifiedName("net.akehurst.language.m2mTransform.api.M2mTransformRuleSet")
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) }

    // must give the same grammar as grammarDomain, which is the one used (test_M2mTransformGrammarString)
    override val grammarString: String = """
namespace $NAMESPACE_NAME

grammar $NAME : Base {
  override namespace = 'namespace' possiblyQualifiedName option* import* transform* ;
  transform = 'transform' IDENTIFIER '(' domainParams ')' extends? '{' option* typeImport* transformRule* '}' ;
  domainParams = [parameterDefinition / ','] 2+ ;
  parameterDefinition = IDENTIFIER ':' DOMAIN_NAME ;
  leaf DOMAIN_NAME = IDENTIFIER ;
  extends = ':' [possiblyQualifiedName / ',']+ ;
  typeImport = 'import-types' possiblyQualifiedName ;
  transformRule = abstractRule | relationRule | mappingRule | tableRule ;
  abstractRule = 'override'? 'abstract' 'top'? 'rule' ruleName ruleParameters? extends? '{' domainSignature* '}' ;
  relationRule = 'override'? 'top'? 'relation' ruleName ruleParameters? extends? '{' pivot* domainTemplate 2+ when? where? '}' ;
  mappingRule = 'override'? 'top'? 'mapping' ruleName ruleParameters? extends? '{' domainTemplate+ domainAssignment when? where? '}' ;
  tableRule = 'override'? 'top'? 'table' ruleName ruleParameters? extends? '{' unnamedDomainSignature 2+ values+ when? where? '}' ;
  ruleParameters = '(' [variableDefinition / ',']+ ')' ;
  pivot = 'pivot' variableDefinition ;
  domainPrimitive = 'primitive' 'domain' variableDefinition ;
  domainSignature = 'domain' domainReference variableDefinition ;
  unnamedDomainSignature = 'domain' domainReference ':' typeReference ;
  domainTemplate = domainSignature domainTemplateRhs ;
  domainTemplateRhs = domainPrimitiveRhs | domainObjectRhs ;
  domainPrimitiveRhs = '==' expression ;
  domainObjectRhs = propertyTemplateBlock ;
  domainAssignment = domainSignature ':=' expression ;
  variableDefinition = variableName ':' typeReference ;
  values = 'values' [expression / 'to'] 2+ ;
  typeReference = Expressions::typeReference ;
  expression = Expressions::expression ;
  when = 'when' '{' whenExpression '}' ;
  whenExpression = relationHolds | relationHoldsForAll | mappingHolds | mappingHoldsForAll | expression ;
  relationHolds = 'related' ruleCall ;
  relationHoldsForAll = 'related' 'all' ruleCall ;
  mappingHolds = 'mapped' ruleCall ;
  mappingHoldsForAll = 'mapped' 'all' ruleCall ;
  where = 'where' '{' whereExpression+ '}' ;
  whereExpression = callRelationForAll | callRelation | callMappingForAll | callMapping ;
  callRelation = 'relate' ruleCall ;
  callRelationForAll = 'relate' 'all' ruleCall ;
  callMapping = 'map' ruleCall ;
  callMappingForAll = 'map' 'all' ruleCall ;
  ruleCall = ruleName arguments? '{' argAssignment+ '}' ;
  arguments = '(' [argAssignment / ',']+ ')' ;
  argAssignment = variableName ':=' expression ;
  propertyTemplateRhs = objectTemplate | collectionTemplate | expression ;
  objectTemplate = ( variableName ':' )? typeReference propertyTemplateBlock ;
  propertyTemplateBlock = '{' propertyTemplate* '}' ;
  propertyTemplate = propertyReference '==' propertyTemplateRhs ; //TODO: support navigations on lhs
  collectionTemplate = ( variableName ':' )? '[' collectionGap? [propertyTemplateRhs / collectionSeparator]* collectionGap? ']' ;
  collectionSeparator = ',' | collectionGap ;
  collectionGap = ( variableName ':' )? '...' ;
  leaf domainReference = IDENTIFIER ;
  leaf ruleName = IDENTIFIER ;
  leaf propertyReference = IDENTIFIER ;
  leaf variableName = IDENTIFIER ;
  testUnit = option* import* testNamespace* ;
  testNamespace = 'namespace' possiblyQualifiedName option* import* transformTest* ;
  transformTest = 'transform-test' IDENTIFIER '(' domainParams ')' '{' testCase* '}' ;
  testCase = 'test-case' IDENTIFIER '{' testDomain 2+ '}' ;
  testDomain = 'domain' IDENTIFIER ':=' expression ;
}
    """


    override val typesString: String = """
        namespace net.akehurst.language.m2mTransform.api
          import std
          import net.akehurst.language.base.api
          interface M2mTransformDomain {
            
          }
        namespace net.akehurst.language.m2mTransform.asm
          import std
          import net.akehurst.language.base.asm
          import net.akehurst.language.m2mTransform.api
          
    """.trimIndent()

    override val kompositeString: String = """
        namespace net.akehurst.language.m2mTransform.api

    """.trimIndent()

    override val asmTransformString: String = """
        namespace $NAMESPACE_NAME

    """.trimIndent()

    override val crossReferenceString = """
        namespace $NAMESPACE_NAME

    """.trimIndent()

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} : ${AglBase.NAME} { }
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
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    extendsGrammar(AglBase.defaultTargetGrammar.selfReference)

                    concatenation("namespace", overrideKind = OverrideKind.REPLACE) {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("transform") }
                    }
                    concatenation("transform") {
                        lit("transform"); ref("IDENTIFIER"); lit("("); ref("domainParams"); lit(")"); opt { ref("extends") }
                        lit("{")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("typeImport") }
                        lst(0, -1) { ref("transformRule") }
                        lit("}")
                    }
                    separatedList("domainParams", 2, -1) { ref("parameterDefinition"); lit(",") }
                    concatenation("parameterDefinition") { ref("IDENTIFIER"); lit(":"); ref("DOMAIN_NAME") }
                    concatenation("DOMAIN_NAME", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("extends") { lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") } }
                    concatenation("typeImport") { lit("import-types"); ref("possiblyQualifiedName") }
                    choice("transformRule") {
                        ref("abstractRule")
                        ref("relationRule")
                        ref("mappingRule")
                        ref("tableRule")
                    }
                    concatenation("abstractRule") {
                        opt { lit("override") }; lit("abstract"); opt { lit("top") }; lit("rule"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(0, -1) { ref("domainSignature") }
                        lit("}")
                    }
                    concatenation("relationRule") {
                        opt { lit("override") }; opt { lit("top") }; lit("relation"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(0, -1) { ref("pivot") }
                        lst(2, -1) { ref("domainTemplate") }
                        opt { ref("when") }
                        opt { ref("where") }
                        lit("}")
                    }
                    concatenation("mappingRule") {
                        opt { lit("override") }; opt { lit("top") }; lit("mapping"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(1, -1) { ref("domainTemplate") }
                        ref("domainAssignment")
                        opt { ref("when") }
                        opt { ref("where") }
                        lit("}")
                    }
                    concatenation("tableRule") {
                        opt { lit("override") }; opt { lit("top") }; lit("table"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(2, -1) { ref("unnamedDomainSignature") }
                        lst(1, -1) { ref("values") }
                        opt { ref("when") }
                        opt { ref("where") }
                        lit("}")
                    }
                    concatenation("ruleParameters") {
                        lit("("); spLst(1, -1) { ref("variableDefinition"); lit(",") }; lit(")")
                    }
                    concatenation("pivot") { lit("pivot"); ref("variableDefinition") }
                    concatenation("domainPrimitive") { lit("primitive"); lit("domain"); ref("variableDefinition"); }
                    concatenation("domainSignature") {
                        lit("domain"); ref("domainReference"); ref("variableDefinition")
                    }
                    concatenation("unnamedDomainSignature") {
                        lit("domain"); ref("domainReference"); lit(":"); ref("typeReference")
                    }
                    concatenation("domainTemplate") {
                        ref("domainSignature"); ref("domainTemplateRhs")
                    }
                    choice("domainTemplateRhs") {
                        ref("domainPrimitiveRhs")
                        ref("domainObjectRhs")
                    }
                    concatenation("domainPrimitiveRhs") { lit("=="); ref("expression") }
                    concatenation("domainObjectRhs") { ref("propertyTemplateBlock") }
                    concatenation("domainAssignment") {
                        ref("domainSignature"); lit(":="); ref("expression")
                    }
                    concatenation("variableDefinition") { ref("variableName"); lit(":"); ref("typeReference") }
                    concatenation("values") { lit("values"); spLst(2, -1) { ref("expression"); lit("to") } }
                    concatenation("typeReference") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "typeReference") }
                    concatenation("expression") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "expression") }
                    concatenation("when") { lit("when"); lit("{"); ref("whenExpression"); lit("}") }
                    choice("whenExpression") {
                        ref("relationHolds")
                        ref("relationHoldsForAll")
                        ref("mappingHolds")
                        ref("mappingHoldsForAll")
                        ref("expression")
                    }
                    concatenation("relationHolds") { lit("related"); ref("ruleCall") }
                    concatenation("relationHoldsForAll") { lit("related"); lit("all"); ref("ruleCall") }
                    concatenation("mappingHolds") { lit("mapped"); ref("ruleCall") }
                    concatenation("mappingHoldsForAll") { lit("mapped"); lit("all"); ref("ruleCall") }

                    concatenation("where") { lit("where"); lit("{"); lst(1, -1) { ref("whereExpression") }; lit("}") }
                    choice("whereExpression") {
                        ref("callRelationForAll")
                        ref("callRelation")
                        ref("callMappingForAll")
                        ref("callMapping")
                    }
                    concatenation("callRelation") { lit("relate"); ref("ruleCall") }
                    concatenation("callRelationForAll") { lit("relate"); lit("all"); ref("ruleCall") }
                    concatenation("callMapping") { lit("map"); ref("ruleCall") }
                    concatenation("callMappingForAll") { lit("map"); lit("all"); ref("ruleCall") }

                    concatenation("ruleCall") {
                        ref("ruleName"); opt { ref("arguments") }; lit("{"); lst(1, -1) { ref("argAssignment") }; lit("}")
                    }
                    concatenation("arguments") { lit("("); spLst(1, -1) { ref("argAssignment"); lit(",") }; lit(")"); }
                    concatenation("argAssignment") { ref("variableName"); lit(":="); ref("expression") }

                    choice("propertyTemplateRhs") {
                        ref("objectTemplate")
                        ref("collectionTemplate")
                        ref("expression")
                    }
                    concatenation("objectTemplate") { opt { grp { ref("variableName"); lit(":") } }; ref("typeReference"); ref("propertyTemplateBlock") }
                    concatenation("propertyTemplateBlock") { lit("{"); lst(0, -1) { ref("propertyTemplate") }; lit("}") }
                    concatenation("propertyTemplate") { ref("propertyReference"); lit("=="); ref("propertyTemplateRhs") }
                    concatenation("collectionTemplate") {
                        opt { grp { ref("variableName"); lit(":") } }; lit("["); opt { ref("collectionGap") }; spLst(0, -1) { ref("propertyTemplateRhs"); ref("collectionSeparator") }; opt { ref("collectionGap") }; lit("]")
                    }
                    choice("collectionSeparator") {
                        lit(",")
                        ref("collectionGap")
                    }
                    concatenation("collectionGap") { opt { grp { ref("variableName"); lit(":") } }; lit("...") }

                    concatenation("domainReference", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("ruleName", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("propertyReference", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("variableName", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("testUnit") {
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("testNamespace") }
                    }
                    concatenation("testNamespace") {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("transformTest") }
                    }
                    concatenation("transformTest") {
                        lit("transform-test"); ref("IDENTIFIER"); lit("("); ref("domainParams"); lit(")"); lit("{")
                        lst(0, -1) { ref("testCase") }
                        lit("}")
                    }
                    concatenation("testCase") {
                        lit("test-case"); ref("IDENTIFIER"); lit("{")
                        lst(2, -1) { ref("testDomain") }
                        lit("}")
                    }
                    concatenation("testDomain") {
                        lit("domain"); ref("IDENTIFIER"); lit(":="); ref("expression")
                    }
                }
            }
        }
    }

    override val typesDomain by lazy {
        typesDomain(NAME, true, AglBase.typesDomain.namespace) {
            namespace("net.akehurst.language.m2mTransform.api", listOf("std", "net.akehurst.language.base.api")) {
                interface_("M2mTransformDomain") {}
            }
            namespace("net.akehurst.language.m2mTransform.asm", listOf("std", "net.akehurst.language.base.asm", "net.akehurst.language.m2mTransform.api")) {
                //TODO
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
                        "net.akehurst.language.m2mTransform.api",
                        "net.akehurst.language.m2mTransform.asm"
                    )
                    createObject("unit", "M2mTransformDomain") {

                    }
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            //TODO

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
        styleDomain(NAME,  sentenceContext = contextFromGrammar(AglStyle.grammarDomain, grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(AglExpressions.NAME) { //TODO: include from AglExpression not repeat
                    extends(AglBase.NAME)
                }
                styles(NAME) {
                    extends(AglBase.NAME)
                    tagRule("typeReference") {
                        declaration("foreground", "DarkBlue")
                    }
                    // TODO: no grammar rule is named 'propertyName' (the rule is 'propertyReference'), so this style is never used (MT5)
                    tagRule("propertyName") {
                        declaration("foreground", "Blue")
                    }
                }
            }
        }
    }

    override val defaultTargetGrammar: Grammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule: String = "unit"

    override val syntaxAnalyser: SyntaxAnalyser<M2mTransformDomain> by lazy { M2mTransformSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<M2mTransformDomain, SentenceContext> by lazy { M2mTransformSemanticAnalyser() }
    override val completionProvider: CompletionProvider<M2mTransformDomain, SentenceContext> by lazy { M2mTransformCompletionProvider() }

    override fun toString(): String = "${NAMESPACE_NAME}.${NAME}"

}