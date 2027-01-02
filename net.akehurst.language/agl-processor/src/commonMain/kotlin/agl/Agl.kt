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

package net.akehurst.language.agl

import net.akehurst.language.agl.processor.LanguageProcessorAbstract
import net.akehurst.language.agl.processor.AglIssues
import kotlin.coroutines.cancellation.CancellationException
import net.akehurst.kotlinx.filesystem.api.DirectoryHandle
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.completion.processor.completionProviderWithDefinitions
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.agl.processor.*
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.*
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.format.asm.FormatDomainDefault
import net.akehurst.language.format.processor.FormatterOverTypedObject
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammar.asm.GrammarDomainDefault
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.agl.processor.FormatResultDefault
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.processor.M2MTransformResult
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterCombined
import net.akehurst.language.m2mTransform.processor.M2mCheckResult
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.objectgraph.api.ExecutionTraceListener
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.parser.api.ParseOptions
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.style.api.AglStyleDomain
import net.akehurst.language.style.asm.AglStyleDomainDefault
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple

/**
 * The entry point to AGL: create language processors, options and configurations,
 * and evaluate expressions, formats and model transforms.
 * See 5_Documentation/GETTING_STARTED.md.
 */
object Agl {

    /** the version of this AGL library */
    val version: String = BuildConfig.version
    val buildStamp: String = BuildConfig.buildStamp

    /** the registry of known languages, including the AGL DSLs themselves (`registry.agl.grammar`, `registry.agl.style`, ...) */
    val registry: LanguageRegistry = LanguageRegistryDefault()

    /**
     * Builds a language from the definition files of each of the [folder]s and registers it in [registry].
     *
     * Each folder is one language. Its definition files are found, by extension, in the folder and its subfolders:
     * grammar '.agl-grm', types '.agl-typ', asm-transform '.agl-trf', references '.agl-ref', style '.agl-sty', format '.agl-fmt', completion '.agl-cpl'.
     * Several files of one kind are one definition, a namespace given in several of them is one namespace.
     * A language may use the languages of the other folders (e.g. its grammar extends a grammar of another folder, or a definition imports a namespace
     * defined in another folder); it is then built from their definition files as well as its own. The order of the folders does not matter.
     *
     * The optional file 'language.agl-opt' in a folder (one 'key: value' per line, '//' starts a comment) can give:
     * 'identity' (default: the qualified name of the target grammar), 'grammar' (the target grammar, needed when the folder has more than one grammar
     * that no other grammar of the folder extends or uses) and 'goal' (the default goal rule).
     *
     * A grammar with the qualified name of a grammar already in the registry, or defined in more than one file, is an error.
     * The language of a folder with errors (or that uses one with errors) is not registered.
     *
     * @param folder the folders, one per language
     * @param registry the registry the languages are added to, by default a new registry (that has only the agl languages), so [Agl.registry] is not changed
     */
    suspend fun registerLanguage(folder: Iterable<DirectoryHandle>, registry: LanguageRegistry = LanguageRegistryDefault()): RegisterLanguageResult =
        LanguageFolderLoader(registry).load(folder)

    /** a configuration with nothing set */
    fun <AsmType : Any, ContextType : Any> configurationEmpty(): LanguageProcessorConfiguration<AsmType, ContextType> = LanguageProcessorConfigurationEmpty()

    /** a configuration that generates the types and asm-transform from the grammar; no syntax or semantic analyser is set */
    fun <AsmType : Any, ContextType : Any> configurationBase(): LanguageProcessorConfiguration<AsmType, ContextType> = LanguageProcessorConfigurationBase()

    /** a configuration that takes every part from the given [languageObject] */
    fun <AsmType : Any, ContextType : Any> configurationFromLanguageObject(languageObject: LanguageObject<AsmType, ContextType>): LanguageProcessorConfiguration<AsmType, ContextType> =
        //TODO: would a LanguageProcessorConfigurationFromLanguageObject be faster here, delaying instantiation until later!
        LanguageProcessorConfigurationBase(
            targetGrammarName = languageObject.defaultTargetGrammar.name,
            defaultGoalRuleName = GrammarRuleName(languageObject.defaultTargetGoalRule),
            grammarString = GrammarString(languageObject.grammarString),
            typesString = TypesString(languageObject.typesString),
            asmTransformString = AsmTransformString(languageObject.asmTransformString),
            crossReferenceString = CrossReferenceString(languageObject.crossReferenceString),
            styleString = StyleString(languageObject.styleString),
            formatString = FormatString(languageObject.formatString),
            completionString = CompletionString(languageObject.completionString),
            typesResolver = { p -> ProcessResultDefault<TypesDomain>(languageObject.typesDomain) },
            transformResolver = { p -> ProcessResultDefault<AsmTransformDomain>(languageObject.asmTransformDomain) },
            crossReferenceResolver = { p -> ProcessResultDefault<CrossReferenceDomain>(languageObject.crossReferenceDomain) },
            // a language object's references are built already, with what they extend
            crossReferenceExtendedResolver = null,
            syntaxAnalyserResolver = { p -> ProcessResultDefault<SyntaxAnalyser<AsmType>>(languageObject.syntaxAnalyser) },
            semanticAnalyserResolver = { p -> ProcessResultDefault<SemanticAnalyser<AsmType, ContextType>>(languageObject.semanticAnalyser) },
            formatResolver = { p -> ProcessResultDefault<AglFormatDomain>(languageObject.formatDomain) },
            styleResolver = { p -> ProcessResultDefault<AglStyleDomain>(languageObject.styleDomain) },
            completionResolver = { p -> ProcessResultDefault<AglCompletionDomain>(languageObject.completionDomain) },
            // the language object's provider, with its completion definitions applied (when it has any)
            completionProviderResolver = { p -> completionProviderWithDefinitions(p, languageObject.completionProvider) },
        )

    /** like [configurationBase], plus the default syntax analyser (builds an [Asm]) and the default semantic analyser */
    fun configurationSimple(): LanguageProcessorConfiguration<Asm, SentenceContext> = LanguageProcessorConfigurationSimple()

    /**
     * build a configuration for a language processor
     * (does not set the configuration, they must be passed as argument)
     */
    fun <AsmType : Any, ContextType : Any> configuration(
        base: LanguageProcessorConfiguration<AsmType, ContextType> = Agl.configurationBase(),
        init: LanguageProcessorConfigurationBuilder<AsmType, ContextType>.() -> Unit
    ): LanguageProcessorConfiguration<AsmType, ContextType> {
        val b = LanguageProcessorConfigurationBuilder<AsmType, ContextType>(base)
        b.init()
        return b.build()
    }

    /**
     * build a set of options for a parser
     * (does not set the options, they must be passed as argument)
     */
    fun parseOptions(base: ParseOptions = ParseOptionsDefault(), init: ParseOptionsBuilder.() -> Unit): ParseOptions {
        val b = ParseOptionsBuilder(base)
        b.init()
        return b.build()
    }

    /**
     * build a set of options for a language processor
     * (does not set the options, they must be passed as argument)
     */
    fun <AsmType : Any, ContextType : Any> options(
        base: ProcessOptions<AsmType, ContextType> = ProcessOptionsDefault(),
        init: ProcessOptionsBuilder<AsmType, ContextType>.() -> Unit
    ): ProcessOptions<AsmType, ContextType> {
        val b = ProcessOptionsBuilder<AsmType, ContextType>(base)
        b.init()
        return b.build()
    }

    /** create a processor for an already parsed grammar */
    fun <AsmType : Any, ContextType : Any> processorFromGrammar(
        grammarDomain: GrammarDomain,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>? = null
    ): LanguageProcessor<AsmType, ContextType> {
        val config = configuration ?: configurationBase()
        return LanguageProcessorDefault<AsmType, ContextType>(grammarDomain, config)
    }

    /**
     * Create a LanguageProcessor that builds an [Asm], from a grammar and, optionally, the other AGL DSLs.
     * Defaults:
     * - targetGrammar = last grammar defined in grammarDefinitionStr
     * - defaultGoalRuleName = first non skip rule in targetGrammar (or the grammar option '#defaultGoalRule')
     * - types and asm-transform generated from the grammar, unless given
     * - syntaxAnalyser = SyntaxAnalyserSimple, semanticAnalyser = SemanticAnalyserSimple
     *
     * The result holds the processor (null if no grammar could be created) and the issues found in the definitions.
     *
     * @param grammarDefinitionStr a string defining the grammar, may contain multiple grammars
     * @param typeStr types DSL
     * @param transformStr asm-transform DSL
     * @param referenceStr references (cross-reference) DSL
     * @param styleStr style DSL
     * @param formatterStr format DSL
     * @param configurationBase the configuration to start from
     * @param grammarAglOptions options to the AGL grammar processor for parsing the grammarDefinitionStr
     * @param completionStr completion DSL
     */
    fun processorFromStringSimple(
        grammarDefinitionStr: GrammarString,
        typeStr: TypesString? = null,
        transformStr: AsmTransformString? = null,
        referenceStr: CrossReferenceString? = null,
        styleStr: StyleString? = null,
        formatterStr: FormatString? = null,
        configurationBase: LanguageProcessorConfiguration<Asm, SentenceContext> = configurationSimple(),
        grammarAglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(registry)) } },
        completionStr: CompletionString? = null
    ): LanguageProcessorResult<Asm, SentenceContext> {
        val config = Agl.configuration(configurationBase) {
            if (null != completionStr) {
                completionString(completionStr)
            }
            if (null != typeStr) {
                typesResolver { p: LanguageProcessor<Asm, SentenceContext> ->
                    TypesDomainSimple.fromString(
                        (p.targetGrammar?.name ?: p.grammarDomain!!.name),
                        contextFromGrammar(p.grammarDomain!!),
                        typeStr
                    )
                }
            }
            if (null != transformStr) {
                transformResolver { p: LanguageProcessor<Asm, SentenceContext> ->
                    AsmTransformDomainDefault.fromString(
                        contextFromGrammarAndTypesDomain(p.grammarDomain!!, p.baseTypesDomain),
                        transformStr
                    )
                }
            }
            if (null != referenceStr) {
                crossReferenceResolver { p: LanguageProcessor<Asm, SentenceContext> -> CrossReferenceDomainDefault.fromString(contextForCrossReferences(p), referenceStr, p.configuration.targetCrossReferenceName) }
                crossReferenceExtendedResolver { _: LanguageProcessor<Asm, SentenceContext> -> extendedCrossReferencesFromRegistry(registry, referenceStr, null) }
            }
            if (null != styleStr) {
                styleResolver { p: LanguageProcessor<Asm, SentenceContext> -> AglStyleDomainDefault.fromString(contextFromGrammar(p.grammarDomain!!).union(contextFromTypesDomain(p.typesDomain)), styleStr) }
            }
            if (null != formatterStr) {
                formatResolver { p: LanguageProcessor<Asm, SentenceContext> -> Agl.formatDomain(formatterStr, p.typesDomain) }
            }
        }
        val proc = processorFromString(grammarDefinitionStr.value, config, grammarAglOptions)
        // The cross-reference domain is created lazily (types may be added to the processor before it is used),
        // so only check that the references string parses, and report its parse issues here.
        val refParseIssues = referenceStr?.let { registry.agl.crossReference.processor?.parse(it.value)?.issues?.toList() } ?: emptyList()
        // the style domain is only used by a LanguageDefinition, never by the processor, so at least the parse issues of the style string are reported here
        // TODO: also report the semantic issues of the style string (unknown selectors), without building the types domain before the processor is used
        val styleIssues = styleStr?.let { registry.agl.style.processor?.parse(it.value)?.issues?.toList() } ?: emptyList()
        return when {
            refParseIssues.isEmpty() && styleIssues.isEmpty() -> proc
            else -> LanguageProcessorResult(proc.processor, IssueHolder(LanguageProcessorPhase.ALL).also { it.addAllFrom(proc.issues); it.addAll(refParseIssues); it.addAll(styleIssues) })
        }
    }

    /**
     * Java can't (yet) handle Kotlin value classes, use this instead
     */
    fun processorFromStringSimpleJava(
        grammarDefinitionStr: String,
        typesStr: String? = null,
        asmTransformStr: String? = null,
        crossReferenceStr: String? = null,
        styleStr: String? = null,
        formatterStr: String? = null,
        configurationBase: LanguageProcessorConfiguration<Asm, SentenceContext> = configurationSimple(),
        grammarAglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(registry)) } },
        completionStr: String? = null
    ) = processorFromStringSimple(
        GrammarString(grammarDefinitionStr),
        typesStr?.let { TypesString(it) },
        asmTransformStr?.let { AsmTransformString(it) },
        crossReferenceStr?.let { CrossReferenceString(it) },
        styleStr?.let { StyleString(it) },
        formatterStr?.let { FormatString(it) },
        configurationBase,
        grammarAglOptions,
        completionStr?.let { CompletionString(it) }
    )

    /**
     * Create a LanguageProcessor from a grammar definition string
     *
     * @param grammarDefinitionStr a string defining the grammar, may contain multiple grammars
     * @param configuration options for configuring the created language processor
     * @param aglOptions options to the AGL grammar processor
     */
    fun <AsmType : Any, ContextType : Any> processorFromString(
        grammarDefinitionStr: String,
        configuration: LanguageProcessorConfiguration<AsmType, ContextType>? = configurationBase(),
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(Agl.registry)) } }
    ): LanguageProcessorResult<AsmType, ContextType> {
        return try {
            val res = Agl.grammarFromString<GrammarDomain, SentenceContext>(
                grammarDefinitionStr,
                aglOptions ?: Agl.registry.agl.grammar.processor!!.optionsDefault()
            )
            when {
                null == res.asm || res.asm!!.isEmpty -> LanguageProcessorResult(null, res.allIssues)
                // the grammar has errors (e.g. a rule that is not found), a processor cannot be built from it
                res.allIssues.errors.isNotEmpty() -> LanguageProcessorResult(null, res.allIssues)
                else -> {
                    val grammarDomain = res.asm ?: error("Unable to create processor for $grammarDefinitionStr")
                    val proc = processorFromGrammar(
                        grammarDomain,
                        configuration
                    )
                    (proc as? LanguageProcessorAbstract<*, *>)?.grammarLocationMap = res.syntaxAnalysis?.locationMap
                    LanguageProcessorResult(proc, res.allIssues)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            // EC4 (David 22 Dec 2026): a processor that cannot be built is an error issue of the result, not an exception
            val issues = IssueHolder(LanguageProcessorPhase.GRAMMAR)
            issues.error(null, AglIssues.AGL_020_PROCESSOR_NOT_CREATED, "Unable to create a processor from the grammar definition: ${e::class.simpleName}: ${e.message}")
            LanguageProcessorResult(null, issues)
        }
    }

    /** create a processor whose parts all come from the given [languageObject] */
    fun <AsmType : Any, ContextType : Any> processorFromLanguageObject(
        languageObject: LanguageObjectAbstract<AsmType, ContextType>
    ): LanguageProcessor<AsmType, ContextType> {
        return LanguageProcessorFromLanguageObject(languageObject)
    }

    /** same as `proc.process(sentence, aglOptions)` */
    fun <AsmType : Any, ContextType : Any> fromString(
        proc: LanguageProcessor<AsmType, ContextType>,
        aglOptions: ProcessOptions<AsmType, ContextType>,
        sentence: String
    ): ProcessResult<AsmType> {
        return proc.process(sentence, aglOptions)
    }

    /** parse a grammar definition string into a [GrammarDomain] */
    fun <AsmType : Any, ContextType : Any> grammarFromString(
        sentence: String?,
        aglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = Agl.options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(Agl.registry)) } }
    ): ProcessResult<GrammarDomain> {
        return if (null == sentence) {
            ProcessResultDefault(null)
        } else {
            val res = Agl.registry.agl.grammar.processor!!.process(sentence, aglOptions)
            ProcessResultDefault(res.asm ?: GrammarDomainDefault(SimpleName("fromString-error")), res.parse, res.syntaxAnalysis, res.semanticAnalysis)
        }
    }

    /**
     * Create a modifiable [LanguageDefinition] from the AGL DSL strings.
     * Its processor is created when first used, and recreated when a string is changed with [LanguageDefinition.update].
     */
    fun <AsmType : Any, ContextType : Any> languageDefinitionFromString(
        identity: LanguageIdentity,
        grammarDefinitionStr: GrammarString? = null,
        typesStr: TypesString? = null,
        asmTransformStr: AsmTransformString? = null,
        referenceStr: CrossReferenceString? = null,
        styleStr: StyleString? = null,
        formatterStr: FormatString? = null,
        completionStr: CompletionString? = null,
        configurationBase: LanguageProcessorConfiguration<AsmType, ContextType> = configurationBase(),
        grammarAglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(registry)) } }
    ): LanguageDefinition<AsmType, ContextType> {
        val config = Agl.configuration(configurationBase) {
            grammarString(grammarDefinitionStr)
            typesString(typesStr)
            transformString(asmTransformStr)
            crossReferenceString(referenceStr)
            styleString(styleStr)
            formatString(formatterStr)
            completionString(completionStr)
        }
        return LanguageDefinitionDefault(
            identity = identity,
            aglOptions = grammarAglOptions,
            buildForDefaultGoal = false,
            initialConfiguration = config
        )
    }

    /**
     * Like [languageDefinitionFromString], using [configurationSimple], so its processor builds an [Asm].
     * The [LanguageDefinition.styleDomain] holds the parsed styles.
     *
     * @param grammarDefinitionStr a string defining the grammar, may contain multiple grammars
     * @param grammarAglOptions options to the AGL grammar processor for parsing the grammarDefinitionStr
     */
    fun languageDefinitionFromStringSimple(
        identity: LanguageIdentity,
        grammarDefinitionStr: GrammarString? = null,
        typesStr: TypesString? = null,
        asmTransformStr: AsmTransformString? = null,
        referenceStr: CrossReferenceString? = null,
        styleStr: StyleString? = null,
        formatterStr: FormatString? = null,
        completionStr: CompletionString? = null,
        configurationBase: LanguageProcessorConfiguration<Asm, SentenceContext> = configurationSimple(),
        grammarAglOptions: ProcessOptions<GrammarDomain, SentenceContext>? = options { semanticAnalysis { sentenceContext(contextFromRegistryGrammars(registry)) } }
    ): LanguageDefinition<Asm, SentenceContext> {
        val config = Agl.configuration(configurationBase) {
            grammarString(grammarDefinitionStr)
            typesString(typesStr)
            transformString(asmTransformStr)
            crossReferenceString(referenceStr)
            styleString(styleStr)
            formatString(formatterStr)
            completionString(completionStr)
        }
        return LanguageDefinitionDefault(
            identity = identity,
            aglOptions = grammarAglOptions,
            buildForDefaultGoal = false,
            initialConfiguration = config
        )
    }

    /** parse a format DSL string, for objects of the given types */
    fun formatDomain(template: FormatString, typesDomain: TypesDomain): ProcessResult<AglFormatDomain> {
        return FormatDomainDefault.fromString(contextFromTypesDomain(typesDomain), template)
    }

    /** format [self] as text with the last format set in [formatDomain] */
    fun <SelfType : Any> format(
        formatDomain: AglFormatDomain,
        objectGraph: ObjectGraphAccessorMutator,
        self: SelfType,
        options: FormatOptions<SelfType> = FormatOptionsDefault()
    ): FormatResult {
        val formatter = FormatterOverTypedObject(formatDomain, objectGraph)
        // EC3: an issue, not an exception
        val formatSetName = formatDomain.allDefinitions.lastOrNull()?.qualifiedName
            ?: return FormatResultDefault(mapOf(FormatResultDefault.DEFAULT to ""), IssueHolder(LanguageProcessorPhase.FORMAT).also { it.error(null, AglIssues.AGL_021_NO_FORMAT_SET, "No format set found in the format domain.") })
        val namedValues = mutableMapOf<String, TypedObject>()
        options.environment.forEach { (k, v) ->
            namedValues[k] = objectGraph.toTypedObject(v, StdLibDefault.AnyType)
        }
        val evc = EvaluationContext.ofSelf(objectGraph.toTypedObject(self, StdLibDefault.AnyType), namedValues)
        val result = formatter.format(formatSetName, evc)
        return result
    }

    /** parse [template] (format DSL) and format [self] with it */
    fun <SelfType : Any> formatWithTemplate(
        template: FormatString,
        typesDomain: TypesDomain,
        objectGraph: ObjectGraphAccessorMutator,
        self: SelfType,
        options: FormatOptions<SelfType> = FormatOptionsDefault()
    ): FormatResult {
        val formatResult = formatDomain(template, typesDomain)
        // a format definition with errors is not used, its issues are the result (no sentence)
        if (formatResult.allIssues.errors.isNotEmpty() || null == formatResult.asm) {
            return FormatResultDefault(emptyMap(), formatResult.allIssues)
        }
        val formatDomain = formatResult.asm!!
        if (null==options.locationMap) {
            options.locationMap = formatResult.syntaxAnalysis?.locationMap
        }
        val result = format(formatDomain, objectGraph, self, options)
        return result
    }

    /**
     * format a Kotlin object [self] with [template] (format DSL);
     * the objects are accessed with [mappingPolicy], by default by reflection, with AsmStructures for types without a class (D9)
     */
    fun <SelfType : Any> formatByReflection(
        template: FormatString,
        typesDomain: TypesDomain,
        self: SelfType,
        options: FormatOptions<Any> = FormatOptionsDefault(),
        mappingPolicy: ObjectMappingPolicy? = null
    ): FormatResult {
        val issueHolder = IssueHolder(defaultPhase = LanguageProcessorPhase.FORMAT)
        val objectGraph = ObjectGraphAccessorMutatorByReflection(
            typesDomain, issueHolder, options.locationMap ?: LocationMapDefault(),
            mappingPolicy ?: ObjectMappingPolicy.reflection(typesDomain)
        )
        return formatWithTemplate(template, typesDomain, objectGraph, self, options)
    }

    /**
     * Evaluate an expression (AGL expressions DSL) with [self] as `${'$'}self`.
     * [accessorMutator] gives access to the objects, e.g. `objectGraphSimpleAsm(...)` for an Asm.
     */
    fun executeExpression(accessorMutator:ObjectGraphAccessorMutator, self:Any?, expression:String): TypedObject {
        val typedSelf = accessorMutator.toTypedObject(self, StdLibDefault.AnyType)
        val evc = EvaluationContext.ofSelf(typedSelf)
        return executeExpressionWithEvaluationContext(accessorMutator, evc, expression)
    }

    /** like [executeExpression], with a full [EvaluationContext] (self and named values) */
    fun executeExpressionWithEvaluationContext(accessorMutator:ObjectGraphAccessorMutator, evc:EvaluationContext, expression:String): TypedObject {
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(accessorMutator)
        val result = interpreter.evaluateStr(evc, expression)
        return result
    }

    /** like [executeExpression], where the object graph has suspending accessors */
    suspend fun executeExpressionSuspend(accessorMutator: ObjectGraphAccessorMutator, self:Any?, expression:String): TypedObject {
        val typedSelf = accessorMutator.toTypedObject(self, StdLibDefault.AnyType)
        val evc = EvaluationContext.ofSelf(typedSelf)
        return executeExpressionWithEvaluationContextSuspend(accessorMutator, evc, expression)
    }

    /** like [executeExpressionWithEvaluationContext], where the object graph has suspending accessors */
    suspend fun executeExpressionWithEvaluationContextSuspend(accessorMutator: ObjectGraphAccessorMutator, evc:EvaluationContext, expression:String): TypedObject {
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(accessorMutator)
        val result = interpreter.evaluateStrSuspend(evc, expression)
        return result
    }

    /** EP80: the function libs of [accessorMutators] other than the std one, each once */
    private fun functionLibsOf(accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>): List<FunctionLib> =
        accessorMutators.values.map { it.functionLib }.filter { it !== StdFunctionLib }.distinct()

    /** the transform named 'name' (qualified, or simple), or the first transform when 'name' is null */
    private fun selectTransform(m2m: M2mTransformDomain, name: PossiblyQualifiedName?): M2mTransformRuleSet? = when (name) {
        null -> m2m.allTransformRuleSet.firstOrNull()
        is QualifiedName -> m2m.allTransformRuleSet.firstOrNull { it.qualifiedName == name }
        else -> m2m.allTransformRuleSet.firstOrNull { it.name.value == name.value }
    }

    /**
     * Parse a model-to-model transform (m2m-transform DSL) once, so that it can be run many times with [transformDomain] or [transformDomainSuspend]
     * without parsing the text again on each call.
     *
     * @param m2m the text of the transform
     * @param typeDomains the types of each domain parameter of the transform
     * @param functionLibs the functions, other than the std ones, that the transform calls (EP80), so that the calls are typed;
     *   the same as those of the accessor-mutators it is run with
     * @return the parsed transforms; errors in the transform text are the issues of the result, check them before running it
     */
    fun m2mTransformDomain(
        m2m: M2mTransformString,
        typeDomains: Map<DomainReference, TypesDomain>,
        functionLibs: List<FunctionLib> = emptyList()
    ): ProcessResult<M2mTransformDomain> {
        val sentenceContext = SentenceContextAny()
        typeDomains.forEach { (k, v) ->
            sentenceContext.addToScope(null, listOf(v.name.value), QualifiedName("TypesDomain"), null, v)
        }
        functionLibs.forEachIndexed { i, lib ->
            sentenceContext.addToScope(null, listOf("\$functionLib$i"), M2mTransform.functionLibItemTypeName, null, lib)
        }
        return Agl.registry.agl.m2mTransform.processor!!.process(
            m2m.value,
            options = Agl.options {
                semanticAnalysis {
                    sentenceContext(sentenceContext)
                }
            }
        )
    }

    /**
     * Run a model-to-model transform (m2m-transform DSL).
     * The text is parsed on every call; to run the same transform many times, parse it once with [m2mTransformDomain]
     * and run it with [transformDomain].
     *
     * @param typeDomains the types of each domain parameter of the transform
     * @param accessorMutators how to access the objects of each types domain, keyed by the types domain name
     * @param domains the input objects of each source domain
     * @param ruleArguments values for rule parameters
     * @param targetDomainReference the domain to create
     * @param transformName the transform in [m2m] to run, a simple or qualified name; null runs the first transform in [m2m]
     * @param traceListener if given, told about each step of the transform (see [ExecutionTraceListener]); null means no tracing
     * @return the result; if the transform text has errors, they are its issues and the transform is not run
     */
    fun transform(
        m2m: M2mTransformString,
        typeDomains: Map<DomainReference, TypesDomain>,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        domains: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        targetDomainReference: DomainReference,
        transformName: PossiblyQualifiedName? = null,
        traceListener: ExecutionTraceListener? = null,
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = M2mTransformInterpreterCombined.MAX_CHECK_CHOICES
    ): M2MTransformResult {
        val res = m2mTransformDomain(m2m, typeDomains, functionLibsOf(accessorMutators))
        val m2mDomain = res.asm
        // errors in the transform text are returned in the result, the transform is not run (MT8)
        if (res.allIssues.errors.isNotEmpty() || null == m2mDomain) return textIssuesResult(res, targetDomainReference)
        return transformDomain(m2mDomain, accessorMutators, domains, ruleArguments, targetDomainReference, transformName, traceListener, deleteUnmatched, maxCheckChoices)
    }

    /**
     * Run a model-to-model transform that was parsed with [m2mTransformDomain]; nothing is parsed on this call.
     * Each call uses its own interpreter, so calls are independent of each other.
     *
     * TODO: streaming. The source of each domain is a List, so a caller with a Flow (e.g. from a Datastore read) collects it first,
     *  and the targets come out at the end. Measured 2026-11-27 (simple 1-to-1 mapping, JVM): about 18k-29k source items/s,
     *  faster than most network or database sources, so streaming would gain little. Revisit if a real datastore shows the
     *  transform as the bottleneck. A streamed transform would need rules that use one item at a time (no 'when' on another
     *  rule's result, no references to items not yet read, no tables, overrides or multi-domain rules), or else collect first;
     *  the MappingRecords also keep every source object.
     *
     * @param m2mDomain the parsed transforms, from [m2mTransformDomain]
     * @param accessorMutators how to access the objects of each types domain, keyed by the types domain name
     * @param domains the input objects of each source domain
     * @param ruleArguments values for rule parameters
     * @param targetDomainReference the domain to create
     * @param transformName the transform in [m2mDomain] to run, a simple or qualified name; null runs the first transform in [m2mDomain]
     * @param traceListener if given, told about each step of the transform (see [ExecutionTraceListener]); null means no tracing
     * @param deleteUnmatched the deletion switch (#93, David 30 Dec 2026): give the same value to check and enforce. Off (default): target objects that
     *   no source relates to are kept (WARNING M2M-119) and check is one-directional; on: those that match a rule's target template are deleted and check is two-directional
     * @param maxCheckChoices the most choices of partners for the whole transform that check (and enforce, on a target that has objects) tries for one direction;
     *   if none of them holds, WARNING M2M-136
     */
    fun transformDomain(
        m2mDomain: M2mTransformDomain,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        domains: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        targetDomainReference: DomainReference,
        transformName: PossiblyQualifiedName? = null,
        traceListener: ExecutionTraceListener? = null,
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = M2mTransformInterpreterCombined.MAX_CHECK_CHOICES
    ): M2MTransformResult {
        val issueHolder = IssueHolder(defaultPhase = LanguageProcessorPhase.INTERPRET)
        val interpreter = M2mTransformInterpreterCombined(m2mDomain, accessorMutators, issueHolder, traceListener)
        val tgtTransform = selectTransform(m2mDomain, transformName)
            ?: return transformNotFoundResult(issueHolder, transformName, targetDomainReference)
        return interpreter.transform(tgtTransform, targetDomainReference, ruleArguments, domains, deleteUnmatched, maxCheckChoices)
    }

    /** like [transform], where the object graphs have suspending accessors */
    suspend fun transformSuspend(
        m2m: M2mTransformString,
        typeDomains: Map<DomainReference, TypesDomain>,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        domains: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        targetDomainReference: DomainReference,
        transformName: PossiblyQualifiedName? = null,
        traceListener: ExecutionTraceListener? = null,
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = M2mTransformInterpreterCombined.MAX_CHECK_CHOICES
    ): M2MTransformResult {
        val res = m2mTransformDomain(m2m, typeDomains, functionLibsOf(accessorMutators))
        val m2mDomain = res.asm
        // errors in the transform text are returned in the result, the transform is not run (MT8)
        if (res.allIssues.errors.isNotEmpty() || null == m2mDomain) return textIssuesResult(res, targetDomainReference)
        return transformDomainSuspend(m2mDomain, accessorMutators, domains, ruleArguments, targetDomainReference, transformName, traceListener, deleteUnmatched, maxCheckChoices)
    }

    /** like [transformDomain], where the object graphs have suspending accessors */
    suspend fun transformDomainSuspend(
        m2mDomain: M2mTransformDomain,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        domains: Map<DomainReference, List<TypedObject>>,
        ruleArguments: Map<String, TypedObject>,
        targetDomainReference: DomainReference,
        transformName: PossiblyQualifiedName? = null,
        traceListener: ExecutionTraceListener? = null,
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = M2mTransformInterpreterCombined.MAX_CHECK_CHOICES
    ): M2MTransformResult {
        val issueHolder = IssueHolder(defaultPhase = LanguageProcessorPhase.INTERPRET)
        val interpreter = M2mTransformInterpreterCombined(m2mDomain, accessorMutators, issueHolder, traceListener)
        val tgtTransform = selectTransform(m2mDomain, transformName)
            ?: return transformNotFoundResult(issueHolder, transformName, targetDomainReference)
        return interpreter.transformSuspend(tgtTransform, targetDomainReference, ruleArguments, domains, deleteUnmatched, maxCheckChoices)
    }

    /**
     * Check (QVT 'checkonly') that the objects of the domains are consistent with each other by the top relations of a transform:
     * nothing is created or changed. See M2mTransformInterpreterCombined.check and 5_Documentation/dsl/m2m-transform.md.
     *
     * @param m2mDomain the parsed transforms, from [m2mTransformDomain]
     * @param accessorMutators how to access the objects of each types domain, keyed by the types domain name
     * @param domains the objects of each domain
     * @param directions the domains to check against the others, null means all domains of the transform
     * @param transformName the transform in [m2mDomain] to check, null means the first one
     * @param maxCheckChoices the most choices of partners for the whole transform tried for one direction; if none of them holds, WARNING M2M-136
     */
    fun checkDomain(
        m2mDomain: M2mTransformDomain,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        domains: Map<DomainReference, List<TypedObject>>,
        directions: Set<DomainReference>? = null,
        ruleArguments: Map<String, TypedObject> = emptyMap(),
        transformName: PossiblyQualifiedName? = null,
        traceListener: ExecutionTraceListener? = null,
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = M2mTransformInterpreterCombined.MAX_CHECK_CHOICES
    ): M2mCheckResult {
        val issueHolder = IssueHolder(defaultPhase = LanguageProcessorPhase.INTERPRET)
        val interpreter = M2mTransformInterpreterCombined(m2mDomain, accessorMutators, issueHolder, traceListener)
        val ruleSet = selectTransform(m2mDomain, transformName)
            ?: return M2mCheckResult(issueHolder.also { it.error(null, AglIssues.AGL_022_TRANSFORM_NOT_FOUND, "Transform '${transformName?.value}' not found.") }, emptyList())
        return interpreter.check(ruleSet, domains, directions ?: ruleSet.domainParameter.map { it.name }.toSet(), ruleArguments, deleteUnmatched, maxCheckChoices)
    }

    /** like [checkDomain], where the object graphs have suspending accessors */
    suspend fun checkDomainSuspend(
        m2mDomain: M2mTransformDomain,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        domains: Map<DomainReference, List<TypedObject>>,
        directions: Set<DomainReference>? = null,
        ruleArguments: Map<String, TypedObject> = emptyMap(),
        transformName: PossiblyQualifiedName? = null,
        traceListener: ExecutionTraceListener? = null,
        deleteUnmatched: Boolean = false,
        maxCheckChoices: Int = M2mTransformInterpreterCombined.MAX_CHECK_CHOICES
    ): M2mCheckResult {
        val issueHolder = IssueHolder(defaultPhase = LanguageProcessorPhase.INTERPRET)
        val interpreter = M2mTransformInterpreterCombined(m2mDomain, accessorMutators, issueHolder, traceListener)
        val ruleSet = selectTransform(m2mDomain, transformName)
            ?: return M2mCheckResult(issueHolder.also { it.error(null, AglIssues.AGL_022_TRANSFORM_NOT_FOUND, "Transform '${transformName?.value}' not found.") }, emptyList())
        return interpreter.checkSuspend(ruleSet, domains, directions ?: ruleSet.domainParameter.map { it.name }.toSet(), ruleArguments, deleteUnmatched, maxCheckChoices)
    }

    /** the result when the transform text has errors (or gives no transform): its issues, nothing run */
    private fun textIssuesResult(res: ProcessResult<M2mTransformDomain>, targetDomainReference: DomainReference): M2MTransformResult {
        val issueHolder = IssueHolder(defaultPhase = LanguageProcessorPhase.INTERPRET)
        issueHolder.addAll(res.allIssues.all)
        if (null == res.asm && res.allIssues.errors.isEmpty()) issueHolder.error(null, AglIssues.AGL_023_NO_TRANSFORM_IN_TEXT, "The transform text gave no transform.")
        return M2MTransformResult(issueHolder, emptyMap(), targetDomainReference)
    }

    private fun transformNotFoundResult(issueHolder: IssueHolder, transformName: PossiblyQualifiedName?, targetDomainReference: DomainReference): M2MTransformResult =
        M2MTransformResult(issueHolder.also { it.error(null, AglIssues.AGL_022_TRANSFORM_NOT_FOUND, "Transform '${transformName?.value}' not found.") }, emptyMap(), targetDomainReference)
}