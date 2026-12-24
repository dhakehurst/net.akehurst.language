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

package net.akehurst.language.m2mTransformTest.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.completionProvider.CompletionProviderAbstract
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
import net.akehurst.language.api.processor.CompletionProvider
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.m2mTransform.api.M2MTransformRelation
import net.akehurst.language.api.processor.Spine
import net.akehurst.language.api.processor.CompletionProviderOptions
import net.akehurst.language.api.processor.CompletionItemKind
import net.akehurst.language.api.processor.CompletionItem
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.m2mTransformTest.api.M2mTransformTestDomain
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.m2mTransformTest.asm.*
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.types.api.PropertyCharacteristic.*

/**
 * tests of m2m transforms ('transform-test Name for Transform { ... }'), see 5_Documentation/dsl/m2m-transform-test.md
 */
object M2mTransformTest : LanguageObjectAbstract<M2mTransformTestDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "M2mTransformTest"
    const val goalRuleName = "unit"

    /** extension of a file that holds transform tests */
    const val FILE_EXTENSION = "agl-mtt"

    /** type name under which an M2mTransformRuleSet is put in a sentence context, see [contextFromM2mTransformDomain] */
    val transformRuleSetItemTypeName get() = net.akehurst.language.m2mTransform.processor.M2mTransform.transformRuleSetItemTypeName

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) } //TODO: should be AglExpressions, as for AglCompletion

    override val grammarString: String = """
namespace $NAMESPACE_NAME
  grammar $NAME : Expressions {
    override definition = transformTest ;
    transformTest = 'transform-test' IDENTIFIER 'for' possiblyQualifiedName '{' testCase* '}' ;
    testCase = 'test-case' IDENTIFIER '{' testDomain+ expectation* '}' ;
    testDomain = 'domain' domainReference ':=' expression ;
    expectation = expectHolds | expectTarget ;
    expectHolds = 'expect' 'not'? 'holds' IDENTIFIER? direction? ;
    direction = 'direction' domainReference ;
    expectTarget = 'expect' 'target' domainReference ':=' expression ;
    leaf domainReference = IDENTIFIER ;
  }
    """.trimIndent()

    override val typesString: String = """
        namespace net.akehurst.language.m2mTransformTest.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.m2mTransform.api
          data M2mTransformTestDefinition : Definition<M2mTransformTestDefinition> {
            constructor(ref val str namespace: M2mTransformTestNamespace, val str name: SimpleName, cmp val str transform: DefinitionReference<M2mTransformRuleSet>, cmp val str options: OptionHolder = OptionHolder() { })
            val drv domainParameter: List<DomainParameter>
            cmp var str testCase: List<M2mTransformTestCase>
          }
          data M2mTransformTestDomain : Domain<M2mTransformTestNamespace, M2mTransformTestDefinition> {
            constructor(val str name: SimpleName, options: OptionHolder = OptionHolder() { }, namespace: List<M2mTransformTestNamespace> = List())
            val drv allTransformTest: List<M2mTransformTestDefinition>
          }
          data M2mTransformTestNamespace : Namespace<M2mTransformTestDefinition> {
            constructor(val str qualifiedName: QualifiedName, options: OptionHolder = OptionHolder() { }, import: List<Import> = List())
          }
    """.trimIndent()

    override val kompositeString: String = """
        namespace net.akehurst.language.m2mTransformTest.api
          // TODO
    """.trimIndent()

    override val asmTransformString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val crossReferenceString = """
        namespace $NAMESPACE_NAME
          // TODO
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
                grammar(NAME) {
                    extendsGrammar(AglExpressions.defaultTargetGrammar.selfReference)
                    concatenation("definition", overrideKind = OverrideKind.REPLACE) {
                        ref("transformTest")
                    }
                    concatenation("transformTest") {
                        lit("transform-test"); ref("IDENTIFIER"); lit("for"); ref("possiblyQualifiedName"); lit("{")
                        lst(0, -1) { ref("testCase") }
                        lit("}")
                    }
                    concatenation("testCase") {
                        lit("test-case"); ref("IDENTIFIER"); lit("{")
                        lst(1, -1) { ref("testDomain") }
                        lst(0, -1) { ref("expectation") }
                        lit("}")
                    }
                    concatenation("testDomain") {
                        lit("domain"); ref("domainReference"); lit(":="); ref("expression")
                    }
                    choice("expectation") {
                        ref("expectHolds")
                        ref("expectTarget")
                    }
                    concatenation("expectHolds") {
                        lit("expect"); opt { lit("not") }; lit("holds"); opt { ref("IDENTIFIER") }; opt { ref("direction") }
                    }
                    concatenation("direction") {
                        lit("direction"); ref("domainReference")
                    }
                    concatenation("expectTarget") {
                        lit("expect"); lit("target"); ref("domainReference"); lit(":="); ref("expression")
                    }
                    concatenation("domainReference", isLeaf = true) { ref("IDENTIFIER") }
                }
            }
        }
    }

    override val typesDomain: TypesDomain by lazy {
        typesDomain(NAME, true, M2mTransform.typesDomain.namespace) {
            // David 22 Dec 2026: one type per Kotlin interface, a concrete one is a data type whose implementation is the Kotlin class that implements it
            namespace("net.akehurst.language.m2mTransformTest.api", listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.m2mTransform.api")) {
                data("M2mTransformTestDomain", M2mTransformTestDomainDefault::class) {
                    supertype("Domain") { ref("M2mTransformTestNamespace"); ref("M2mTransformTestDefinition") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "namespace", "List", defaultValue = "List()") { typeArgument("M2mTransformTestNamespace") }
                    }
                    propertyOf(setOf(VAL, DER), "allTransformTest", "List", false) { typeArgument("M2mTransformTestDefinition") }
                }
                data("M2mTransformTestNamespace", M2mTransformTestNamespaceDefault::class) {
                    supertype("Namespace") { ref("M2mTransformTestDefinition") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "import", "List", defaultValue = "List()") { typeArgument("Import") }
                    }
                }
                data("M2mTransformTestDefinition", M2mTransformTestDefinitionDefault::class) {
                    supertype("Definition") { ref("M2mTransformTestDefinition") }
                    constructor_ {
                        parameter(setOf(VAL, REF, STR), "namespace", "M2mTransformTestNamespace")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(VAL, CMP, STR), "transform", "DefinitionReference") { typeArgument("M2mTransformRuleSet") }
                        parameter(setOf(VAL, CMP, STR), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                    }
                    propertyOf(setOf(VAL, DER), "domainParameter", "List", false) { typeArgument("DomainParameter") }
                    propertyOf(setOf(VAR, CMP, STR), "testCase", "List", false) { typeArgument("M2mTransformTestCase") }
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
                    //TODO: custom SyntaxAnalyser, the rules are not used
                    importTypes("net.akehurst.language.m2mTransformTest.api")
                    createObject("unit", "M2mTransformTestDomain") {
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

    override val styleDomain by lazy {
        styleDomain(NAME, sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                }
            }
        }
    }

    override val formatDomain by lazy {
        formatDomain(NAME) {
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val defaultTargetGrammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule = goalRuleName

    override val syntaxAnalyser: SyntaxAnalyser<M2mTransformTestDomain>? by lazy { M2mTransformTestSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<M2mTransformTestDomain, SentenceContext>? by lazy { M2mTransformTestSemanticAnalyser() }
    override val completionProvider: CompletionProvider<M2mTransformTestDomain, SentenceContext>? by lazy { M2mTransformTestCompletionProvider() }

    override fun toString(): String = "${NAMESPACE_NAME}.${NAME}"
}

/**
 * the default items, and where a name is expected the names of the transform under test (from the sentence context,
 * see [contextFromM2mTransformDomain]): its top relations after 'expect holds' / 'expect not holds', its domains for 'domain',
 * 'direction' and 'expect target'. The transform under test is that of the last transform-test before the position;
 * if it is not known, the names of every transform in the context are offered.
 */
class M2mTransformTestCompletionProvider : CompletionProviderAbstract<M2mTransformTestDomain, SentenceContext>() {

    override fun provide(nextExpected: Set<Spine>, options: CompletionProviderOptions<SentenceContext>): List<CompletionItem> {
        val context = options.sentenceContext
        val items = nextExpected.flatMap { spine ->
            val transforms = { transformsForCompletion(context, options.sentenceAsm) }
            when {
                null != context && expectsRelationName(spine) -> {
                    val names = transforms().flatMap { rs -> rs.allRule.filter { it.isTop && it is M2MTransformRelation }.map { it.name.value } }.distinct()
                    names.map { CompletionItem(CompletionItemKind.REFERRED, "relation", it) }.ifEmpty { provideDefaultForSpine(spine, options) }
                }

                null != context && expectsDomainReference(spine) -> {
                    val names = transforms().flatMap { rs -> rs.domainParameter.map { Pair(it.name.value, it.typesDomainName.value) } }.distinct()
                    names.map { (dr, dn) -> CompletionItem(CompletionItemKind.REFERRED, "domain", dr).also { it.description = dn } }.ifEmpty { provideDefaultForSpine(spine, options) }
                }

                else -> provideDefaultForSpine(spine, options)
            }
        }
        return defaultSortAndFilter(items)
    }

    /** the relation name after 'holds': child 3 of 'expectHolds = 'expect' 'not'? 'holds' IDENTIFIER? direction?' */
    private fun expectsRelationName(spine: Spine): Boolean =
        spine.elements.firstOrNull()?.let { it.rule.name.value == "expectHolds" && it.nextChildNumber == 3 } ?: false

    private fun expectsDomainReference(spine: Spine): Boolean =
        spine.expectedNextLeafNonTerminalOrTerminal.any { it.owningRule.name.value == "domainReference" }

    private fun transformsForCompletion(context: SentenceContext?, sentenceAsm: Any?): List<M2mTransformRuleSet> {
        if (null == context) return emptyList()
        val test = (sentenceAsm as? M2mTransformTestDomain)?.allTransformTest?.lastOrNull()
        val one = test?.let { it.transform.resolved ?: findTransformUnderTest(context, it) }
        return when (one) {
            null -> context.findOwnedItemList { it == M2mTransformTest.transformRuleSetItemTypeName }.mapNotNull { it.item as? M2mTransformRuleSet }.distinct()
            else -> listOf(one)
        }
    }
}
