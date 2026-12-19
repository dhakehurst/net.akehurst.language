/**
 * Copyright (C) 2018 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.api.processor

import kotlin.jvm.JvmExposeBoxed
import kotlin.jvm.JvmInline

import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.PublicValueType
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransformTest.api.M2mTransformTestDomain
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.style.api.AglStyleDomain
import net.akehurst.language.types.api.TypesDomain

interface GrammarRegistry {
    val grammars: List<Grammar>

    fun registerGrammar(grammar: Grammar)
    fun findGrammarOrNull(localNamespace: Namespace<Grammar>, nameOrQName: PossiblyQualifiedName): Grammar?
}

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class LanguageIdentity @JvmExposeBoxed constructor(override val value: String) : PublicValueType {
    val last: String get() = value.split(".").last()
}

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class GrammarString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class TypesString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class AsmTransformString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class CrossReferenceString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class StyleString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class FormatString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

/** text of the AGL completion language, customises the completion items offered for a language */
// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class CompletionString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class M2mTransformString @JvmExposeBoxed constructor(override val value: String) : PublicValueType

interface LanguageRegistry : GrammarRegistry {

    val agl: AglLanguages

    val languages: Map<LanguageIdentity, LanguageDefinition<*, *>>

    /**
     * initialise languages if required.
     */
    fun initialise()

    /**
     * create and register a LanguageDefinition as specified
     */
    fun <AsmType : Any, ContextType : Any> register(
        identity: LanguageIdentity,
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>?,
        buildForDefaultGoal: Boolean,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>
    ): LanguageDefinition<AsmType, ContextType>

    /**
     * register an existing LanguageDefinition (and its grammars); it is an error if a language with its identity is already registered
     */
    fun <AsmType : Any, ContextType : Any> registerFromDefinition(definition: LanguageDefinition<AsmType, ContextType>): LanguageDefinition<AsmType, ContextType>

    fun unregister(identity: LanguageIdentity)

    fun <AsmType : Any, ContextType : Any> findOrNull(identity: LanguageIdentity): LanguageDefinition<AsmType, ContextType>?

    fun <AsmType : Any, ContextType : Any> findOrPlaceholder(
        identity: LanguageIdentity,
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = null,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>? = null
    ): LanguageDefinition<AsmType, ContextType>
}

interface AglLanguages {
    val baseLanguageIdentity: LanguageIdentity
    val expressionsLanguageIdentity: LanguageIdentity
    val grammarLanguageIdentity: LanguageIdentity
    val typesLanguageIdentity: LanguageIdentity
    val crossReferenceLanguageIdentity: LanguageIdentity
    val asmTransformLanguageIdentity: LanguageIdentity
    val m2mTransformLanguageIdentity: LanguageIdentity
    val m2mTransformTestLanguageIdentity: LanguageIdentity
    val styleLanguageIdentity: LanguageIdentity
    val formatLanguageIdentity: LanguageIdentity
    val completionLanguageIdentity: LanguageIdentity

    val base: LanguageDefinition<Any, SentenceContext>
    val expressions: LanguageDefinition<Expression, SentenceContext>

    /**
     * Semantic Analysis requires a context containing any other referenced grammars or parts thereof.
     * E.g. contextFromRegistryGrammars()
     */
    val grammar: LanguageDefinition<GrammarDomain, SentenceContext>

    /**
     * Semantic Analysis requires a context containing any other referenced TypeDefinitions or namespaces.
     * E.g. contextFromRegistryTypes()
     */
    val types: LanguageDefinition<TypesDomain, SentenceContext>

    /**
     * Semantic Analysis requires a context containing any referenced TypeDefinitions, i.e. the types related to a Grammar.
     * Currently this means containing the TypesDomain that references are being defined over TODO: proper context containment of types
     * E.g.
     * typesDomain = AsmTransformDomainDefault.fromGrammarDomain(grammarDomain).asm?.typesDomain!!
     * contextFromTypesDomain(typesDomain)
     */
    val crossReference: LanguageDefinition<CrossReferenceDomain, SentenceContext>

    /**
     * Semantic Analysis requires a context containing any referenced Grammar Items or TypeDefinitions.
     * Currently this means containing the GrammarDomain and the TypesDomain it is mapped to TODO: proper context containment of types and grammar items
     * E.g.
     * contextFromGrammarAndTypesDomain(p.grammarDomain!!, p.baseTypesDomain)
     */
    val asmTransform: LanguageDefinition<AsmTransformDomain, SentenceContext>

    /**
     * Semantic Analysis requires a context containing any referenced TypeDefinitions or other M2M RuleSets.
     * Currently this means containing the GrammarDomain and the TypesDomain it is mapped to TODO: proper context containment of types and grammar items
     * E.g.
     * context = SentenceContextAny()
     * typeDomains.forEach { (k, v) ->
     *    context.addToScope(null, listOf(v.name.value), QualifiedName("TypesDomain"), null, v)
     * }
     */
    val m2mTransform: LanguageDefinition<M2mTransformDomain, SentenceContext>

    /**
     * Semantic Analysis requires a context containing the transforms that are tested.
     * E.g. contextFromM2mTransformDomain(m2mTransformDomain)
     */
    val m2mTransformTest: LanguageDefinition<M2mTransformTestDomain, SentenceContext>
    val style: LanguageDefinition<AglStyleDomain, SentenceContext>
    val format: LanguageDefinition<AglFormatDomain, SentenceContext>

    /**
     * Semantic Analysis can use a context containing the grammar the completions are for, to check the rule names.
     * E.g. contextFromGrammar(grammarDomain)
     */
    val completion: LanguageDefinition<AglCompletionDomain, SentenceContext>
}


/**
 * mutable, you can change the language components for a definition
 */
interface LanguageDefinition<AsmType : Any, ContextType : Any> {

    val identity: LanguageIdentity
    val isModifiable: Boolean

    val grammarString: GrammarString?
    val grammarDomain: GrammarDomain?
    val targetGrammar: Grammar?
    val targetGrammarName: PossiblyQualifiedName?
    val defaultGoalRule: GrammarRuleName?

    val typesString: TypesString?
    val typesDomain: TypesDomain?

    val asmTransformString: AsmTransformString?
    val transformDomain: AsmTransformDomain?

    val crossReferenceString: CrossReferenceString?
    val crossReferenceDomain: CrossReferenceDomain?

    var configuration: LanguageProcessorConfiguration<AsmType, ContextType>

    val syntaxAnalyser: SyntaxAnalyser<AsmType>?
    val semanticAnalyser: SemanticAnalyser<AsmType, ContextType>?

    val formatString: FormatString?

    //val formatterModel:AglFormatterModel?
    val formatter: Formatter?

    /** the options for parsing/processing the grammarStr for this language */
    //var aglOptions: ProcessOptions<DefinitionBlock<Grammar>, GrammarContext>?
    val processor: LanguageProcessor<AsmType, ContextType>?

    val styleString: StyleString?
    val styleDomain: AglStyleDomain?

    /** customises the completion items (AGL completion language) */
    val completionString: CompletionString?

    val issues: IssueCollection<LanguageIssue>

    val processorObservers: MutableList<(LanguageProcessor<AsmType, ContextType>?, LanguageProcessor<AsmType, ContextType>?) -> Unit>
    val grammarStrObservers: MutableList<(GrammarString?, GrammarString?) -> Unit>
    val grammarObservers: MutableList<(GrammarDomain?, GrammarDomain?) -> Unit>
    val typesStrObservers: MutableList<(TypesString?, TypesString?) -> Unit>
    val asmTransformStrObservers: MutableList<(AsmTransformString?, AsmTransformString?) -> Unit>
    val crossReferenceStrObservers: MutableList<(CrossReferenceString?, CrossReferenceString?) -> Unit>

    //val crossReferenceModelObservers: MutableList<(CrossReferenceModel?, CrossReferenceModel?) -> Unit>
    val formatterStrObservers: MutableList<(FormatString?, FormatString?) -> Unit>

    //val formatterObservers: MutableList<(AglFormatterModel?, AglFormatterModel?) -> Unit>
    val styleStrObservers: MutableList<(StyleString?, StyleString?) -> Unit>
    val completionStrObservers: MutableList<(CompletionString?, CompletionString?) -> Unit>
    //val styleObservers: MutableList<(AglStyleModel?, AglStyleModel?) -> Unit>

    fun update(
        grammarString: GrammarString? = null,
        typesString: TypesString? = null,
        asmTransformString: AsmTransformString? = null,
        crossReferenceString: CrossReferenceString? = null,
        styleString: StyleString? = null,
        formatString: FormatString? = null,
        completionString: CompletionString? = null,
    )
}