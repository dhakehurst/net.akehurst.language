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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.completion.processor.AglCompletion
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.asmTransform.processor.AsmTransform
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.format.processor.*
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.processor.*
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.m2mTransformTest.api.M2mTransformTestDomain
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTest
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.DeclarationsForNamespace
import net.akehurst.language.reference.processor.AglCrossReference
import net.akehurst.language.style.api.AglStyleDomain
import net.akehurst.language.style.api.StyleSet
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.processor.AglTypes

@Deprecated("Use contextFromRegistryGrammars")
fun contextFromGrammarRegistry(registry: GrammarRegistry = Agl.registry): SentenceContext {
    val context = SentenceContextAny()
    registry.grammars.forEach {
        context.addToScope(registry, it.qualifiedName.parts.map { it.value }, QualifiedName("Grammar"), null, it)
    }
    return context
}

/**
 * The context for an asm-transform definition:
 * the whole grammar domain ('grammar') and types domain ('types'), used by AsmTransformSemanticAnalyser,
 * and (CR6 a) the rules of the grammars (as [contextFromGrammar]) and the types (as [contextFromTypesDomain]), e.g. for completion.
 *
 * TODO: future enhancement (CR6 b, David 2026-11-17): a context of only the proper (rule and type) items,
 *  with another way to give the grammar domain and the types domain to AsmTransformSemanticAnalyser
 *  (it writes the types it creates into the types domain, and generates the default transform from the whole grammar domain).
 */
//@Deprecated("Currently no alternative, but to be replaced")
fun contextFromGrammarAndTypesDomain(grammarDomain: GrammarDomain, typesDomain: TypesDomain): SentenceContext {
    val domains = SentenceContextAny().also {
        it.addToScope(null, listOf("grammar"), QualifiedName("GrammarDomain"), null, grammarDomain)
        it.addToScope(null, listOf("types"), QualifiedName("TypesDomain"), null, typesDomain)
    }
    // the domain items first, they are found by name ('grammar', 'types') with any type
    return domains.union(contextFromGrammar(grammarDomain)).union(contextFromTypesDomain(typesDomain))
}

fun contextFromRegistryGrammars(registry: LanguageRegistry = Agl.registry): SentenceContext = registry.let {
    registry.initialise()
    contextFromLanguageDefinition(registry.languages.values, "Grammar") { lang -> lang.grammarDomain }
}

fun contextFromRegistryTypes(registry: LanguageRegistry = Agl.registry): SentenceContext = registry.let {
    registry.initialise()
    contextFromLanguageDefinition(registry.languages.values, "TypeDefinition") { lang -> lang.typesDomain }
}

fun contextFromRegistryAsmTransform(registry: LanguageRegistry = Agl.registry): SentenceContext = registry.let {
    registry.initialise()
    contextFromLanguageDefinition(registry.languages.values, "AsmTransformRuleSet") { lang -> lang.transformDomain }
}

fun contextFromRegistryStyles(registry: LanguageRegistry = Agl.registry): SentenceContext = registry.let {
    registry.initialise()
    contextFromLanguageDefinition(registry.languages.values, "StyleSet") { lang -> lang.styleDomain }
}

fun contextFromLanguageDefinition(languageList: Iterable<LanguageDefinition<*, *>>, definitionTypeName: String, domainFun: (lang: LanguageDefinition<*, *>) -> Domain<*, *>?): SentenceContext {
    val context = SentenceContextAny()
    languageList.forEach { lang ->
        domainFun.invoke(lang)?.namespace?.forEach { ns ->
            ns.definition.forEach { def ->
                context.addToScope(
                    null,
                    def.qualifiedName.parts.map { it.value },
                    QualifiedName(definitionTypeName),
                    null,
                    def
                )
            }
        }
    }
    return context
}

fun contextFromLanguageObject(languages: List<LanguageObject<*, *>>): SentenceContext {
    val context = SentenceContextAny()
    languages.forEach { lang ->
        context.addDefinitions(lang.grammarDomain, Grammar::class.simpleName!!) //TODO: use qualified names when kotlin.JS supports it
        context.addDefinitions(lang.typesDomain, TypeDefinition::class.simpleName!!)
        context.addDefinitions(lang.asmTransformDomain, AsmTransformRuleSet::class.simpleName!!)
        context.addDefinitions(lang.crossReferenceDomain, DeclarationsForNamespace::class.simpleName!!)
        context.addDefinitions(lang.styleDomain, StyleSet::class.simpleName!!)
    }
    return context
}

fun SentenceContextAny.addDefinitions(domain: Domain<*, *>?, definitionTypeName: String) {
    domain?.let {
        domain.namespace?.forEach { ns ->
            ns.definition.forEach { def ->
                addToScope(
                    null,
                    def.qualifiedName.parts.map { it.value },
                    QualifiedName(definitionTypeName),
                    null,
                    def
                )
            }
        }
    }
}

class LanguageRegistryDefault : LanguageRegistry {

    private val _grammars = mutableMapOf<QualifiedName, Grammar>()

    // the registry may be used from several threads (e.g. an editor and direct calls), its maps are changed and read under this lock.
    // The lock is never held while the (lazy) agl languages are created, the lazies take it when they register.
    private val _registryLock = ReentrantLockCommon()
    private val _registry = mutableMapOf<LanguageIdentity, LanguageDefinition<*, *>>()

    override val languages: Map<LanguageIdentity, LanguageDefinition<*, *>> get() = _registryLock.withLock { _registry.toMap() }

    override val grammars: List<Grammar> get() = languages.flatMap { it.value.grammarDomain!!.allDefinitions.toList() }

    override val agl: AglLanguages = object : AglLanguages {
        override val baseLanguageIdentity: LanguageIdentity get() = AglBase.identity
        override val expressionsLanguageIdentity: LanguageIdentity get() = AglExpressions.identity
        override val grammarLanguageIdentity: LanguageIdentity get() = AglGrammar.identity
        override val typesLanguageIdentity: LanguageIdentity get() = AglTypes.identity
        override val crossReferenceLanguageIdentity: LanguageIdentity get() = AglCrossReference.identity
        override val asmTransformLanguageIdentity: LanguageIdentity get() = AsmTransform.identity
        override val m2mTransformLanguageIdentity: LanguageIdentity get() = M2mTransform.identity
        override val m2mTransformTestLanguageIdentity: LanguageIdentity get() = M2mTransformTest.identity
        override val styleLanguageIdentity: LanguageIdentity get() = AglStyle.identity
        override val formatLanguageIdentity: LanguageIdentity get() = AglFormat.identity
        override val completionLanguageIdentity: LanguageIdentity get() = AglCompletion.identity

        override val base: LanguageDefinition<Any, SentenceContext> by lazy {
            this@LanguageRegistryDefault.registerFromLanguageObject(AglBase)
        }

        override val expressions: LanguageDefinition<Expression, SentenceContext> by lazy {
            base //ensure base is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglExpressions)
        }

        override val grammar: LanguageDefinition<GrammarDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglGrammar)
        }

        override val types: LanguageDefinition<TypesDomain, SentenceContext> by lazy {
            base // ensure base is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglTypes)
        }

        override val asmTransform: LanguageDefinition<AsmTransformDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            expressions // ensure expressions is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AsmTransform)
        }

        override val m2mTransform: LanguageDefinition<M2mTransformDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            expressions // ensure expressions is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(M2mTransform)
        }

        override val m2mTransformTest: LanguageDefinition<M2mTransformTestDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            expressions // ensure expressions is instantiated
            m2mTransform // ensure m2mTransform is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(M2mTransformTest)
        }
        override val crossReference: LanguageDefinition<CrossReferenceDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            expressions // ensure expressions is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglCrossReference)
        }

        override val format by lazy {
            base //ensure base is instantiated
            expressions //ensure expressions is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglFormat)
        }

        override val style: LanguageDefinition<AglStyleDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglStyle)
        }

        override val completion: LanguageDefinition<AglCompletionDomain, SentenceContext> by lazy {
            base //ensure base is instantiated
            expressions //ensure expressions is instantiated
            this@LanguageRegistryDefault.registerFromLanguageObject(AglCompletion)
        }
    }

    override fun initialise() {
        agl.base
        agl.expressions
        agl.grammar
        agl.types
        agl.asmTransform
        agl.crossReference
        agl.m2mTransform
        agl.m2mTransformTest
        agl.format
        agl.style
        agl.completion
    }

    override fun <AsmType : Any, ContextType : Any> registerFromDefinition(definition: LanguageDefinition<AsmType, ContextType>): LanguageDefinition<AsmType, ContextType> = _registryLock.withLock {
        if (this._registry.containsKey(definition.identity)) {
            error("LanguageDefinition '${definition.identity}' is already registered, please unregister the old one first")
        } else {
            this._registry[definition.identity] = definition
            definition.grammarDomain?.allDefinitions?.forEach {
                registerGrammar(it)
            }
            definition
        }
    }

    override fun <AsmType : Any, ContextType : Any> register(
        identity: LanguageIdentity,
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>?,
        buildForDefaultGoal: Boolean,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>
    ): LanguageDefinition<AsmType, ContextType> = this.registerFromDefinition(
        LanguageDefinitionDefault<AsmType, ContextType>(
            identity = identity,
            aglOptions = aglOptions,
            buildForDefaultGoal = buildForDefaultGoal,
            initialConfiguration = configuration
        )
    )

    fun <AsmType : Any, ContextType : Any> registerFromLanguageObject(languageObject: LanguageObject<AsmType, ContextType>): LanguageDefinition<AsmType, ContextType> {
        return if (_registryLock.withLock { this._registry.containsKey(languageObject.identity) }) {
            error("LanguageDefinition '${languageObject.identity}' is already registered, please unregister the old one first")
        } else {
            val definition = LanguageDefinitionFromAsm<AsmType, ContextType>(
                identity = languageObject.identity,
                grammarDomain = languageObject.grammarDomain,
                buildForDefaultGoal = false,
                initialConfiguration = Agl.configurationFromLanguageObject(languageObject)
            )
            registerFromDefinition(definition) as LanguageDefinition<AsmType, ContextType>
        }
    }

    override fun unregister(identity: LanguageIdentity) {
        _registryLock.withLock {
            val definition = this._registry.remove(identity)
            definition?.grammarDomain?.allDefinitions?.forEach {
                unregisterGrammar(it.qualifiedName)
            }
        }
    }

    override fun <AsmType : Any, ContextType : Any> findOrNull(identity: LanguageIdentity): LanguageDefinition<AsmType, ContextType>? {
        // the agl languages are not registered until they are first accessed
        // thus need to check for them explicitly
        return when (identity) {
            agl.baseLanguageIdentity -> agl.base
            agl.expressionsLanguageIdentity -> agl.expressions
            agl.grammarLanguageIdentity -> agl.grammar
            agl.asmTransformLanguageIdentity -> agl.asmTransform
            agl.styleLanguageIdentity -> agl.style
            agl.formatLanguageIdentity -> agl.format
            agl.crossReferenceLanguageIdentity -> agl.crossReference
            else -> _registryLock.withLock { this._registry[identity] }
        } as LanguageDefinition<AsmType, ContextType>?
    }

    /**
     * try to find localNamespace.nameOrQName or if not found try to find nameOrQName
     */
    fun <AsmType : Any, ContextType : Any> findWithNamespaceOrNull(localNamespace: String, nameOrQName: String): LanguageDefinition<AsmType, ContextType>? {
        return findOrNull(LanguageIdentity("$localNamespace.$nameOrQName")) ?: findOrNull(LanguageIdentity(nameOrQName))
    }

    fun <AsmType : Any, ContextType : Any> createLanguageDefinition(
        identity: LanguageIdentity,
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>?,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>?
    ): LanguageDefinition<AsmType, ContextType> = LanguageDefinitionDefault<AsmType, ContextType>(
        identity = identity,
        aglOptions = aglOptions,
        buildForDefaultGoal = false,
        initialConfiguration = configuration ?: Agl.configurationEmpty()
    )

    override fun <AsmType : Any, ContextType : Any> findOrPlaceholder(
        identity: LanguageIdentity,
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>?,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>?
    ): LanguageDefinition<AsmType, ContextType> {
        // findOrNull first (without the lock) as it may create an agl language
        @Suppress("UNCHECKED_CAST")
        return this.findOrNull<AsmType, ContextType>(identity) ?: _registryLock.withLock {
            // check again under the lock, so that only one placeholder is registered when several threads ask at once
            (this._registry[identity] as LanguageDefinition<AsmType, ContextType>?) ?: run {
                val placeholder = createLanguageDefinition(identity, aglOptions, configuration)
                registerFromDefinition(placeholder)
            }
        }
    }

    fun findGrammarOrNullByQualifiedName(qualifiedName: QualifiedName): Grammar? = _registryLock.withLock { _grammars[qualifiedName] }

    override fun findGrammarOrNull(localNamespace: Namespace<Grammar>, nameOrQName: PossiblyQualifiedName): Grammar? =
        when (nameOrQName) {
            is QualifiedName -> findGrammarOrNullByQualifiedName(nameOrQName)
            is SimpleName -> findGrammarOrNullByQualifiedName(nameOrQName.asQualifiedName(localNamespace.qualifiedName))
        }

    override fun registerGrammar(grammar: Grammar) {
        _registryLock.withLock { _grammars[grammar.qualifiedName] = grammar }
    }

    fun unregisterGrammar(qualifiedName: QualifiedName) {
        _registryLock.withLock { _grammars.remove(qualifiedName) }
    }
}