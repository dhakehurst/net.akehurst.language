/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.reference.asm.ReferencesExtension
import net.akehurst.language.reference.api.DeclarationsForNamespace
import net.akehurst.language.expressions.processor.asmSimple

import net.akehurst.language.format.processor.AglFormatIssues
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.completionProvider.CompletionProviderAbstract
import net.akehurst.language.agl.completionProvider.SpineDefault
import net.akehurst.language.agl.completionProvider.SentenceCompletion
import net.akehurst.language.regex.agl.regexMatcher
import net.akehurst.language.regex.api.RegexMatcher
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleSet
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserFromAsmTransformAbstract
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserFromTreeDataAbstract
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalysisStream
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.automaton.api.Automaton
import net.akehurst.language.format.processor.FormatterOverAsmSimple
import net.akehurst.language.format.processor.FormatterOverTypedObject
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.*
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple
import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.grammar.processor.AglGrammarIssues
import net.akehurst.language.parser.leftcorner.ParseResultDefault
import net.akehurst.language.issues.ram.plus
import net.akehurst.language.parser.api.ParseOptions
import net.akehurst.language.parser.api.ParseResult
import net.akehurst.language.parser.api.ParseStreamListener
import net.akehurst.language.parser.api.Parser
import net.akehurst.language.parser.api.RuleSet
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.parser.leftcorner.ParseOptionsDefault
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.scanner.api.ScanOptions
import net.akehurst.language.scanner.api.ScanResult
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.scanner.common.newInstance
import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sentence.common.SentenceDefault
import net.akehurst.language.sppt.api.SPPTParser
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.sppt.api.SpptDataNode
import net.akehurst.language.sppt.treedata.SPPTParserDefault
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.processor.TypesSemanticAnalyser
import net.akehurst.language.types.processor.TypeReferenceToCheck
import net.akehurst.language.types.processor.CompositeReferenceToCheck
import net.akehurst.language.types.builder.typesDomain

internal abstract class LanguageProcessorAbstract<AsmType : Any, ContextType : Any>(
) : LanguageProcessor<AsmType, ContextType> {

    override val allIssues = IssueHolder(LanguageProcessorPhase.ALL)

    /**
     * the errors in the definitions of the language (types, transform, references, format, completion), found when they are created (lazily).
     * They are also given in the result of every 'process', so that they are seen. Not cleared by 'clear', as the definitions are not created again.
     */
    private val _definitionErrors = IssueHolder(LanguageProcessorPhase.ALL)
    // set when a given transform definition has errors, see transformDomain
    private var _transformDefinitionFailed = false

    private fun addDefinitionIssues(definition: String, issues: IssueCollection<LanguageIssue>) {
        this.allIssues.addAllFrom(issues)
        issues.errors.forEach { _definitionErrors.addAll(listOf(it.copy(message = "In the $definition of the language: ${it.message}"))) }
    }

    // parses run in parallel, but the syntax and semantic analysers are shared (and keep state), so analysis is done one at a time
    private val analysisLock = ReentrantLockCommon()

    abstract override val targetRuleSet: RuleSet?
    protected abstract val mapToGrammar: (Int, Int) -> RuleItem?

    abstract override val grammarDomain: GrammarDomain

    override val scanner: Scanner? by lazy {
        val res = configuration.scannerResolver?.invoke(this)
        res?.let { this.allIssues.addAllFrom(res.allIssues) }
        res?.asm
    }

    override val parser: Parser? by lazy {
        //ScanOnDemandParser(this.runtimeRuleSet)
        val res = configuration.parserResolver?.invoke(this)
        res?.let { this.allIssues.addAllFrom(res.allIssues) }
        res?.asm
    }

    override val spptParser: SPPTParser by lazy {
        SPPTParserDefault((parser as LeftCornerParser).ruleSet, this.ruleSets as Map<String, RuntimeRuleSet>)
    }

    protected val defaultGoalRuleName: GrammarRuleName? by lazy {
        // one default goal (A28): the configured one, else the target grammar's
        configuration.defaultGoalRuleName
            ?: targetGrammar?.let { tg -> tg.options.get<String>(AglGrammar.OPTION_defaultGoalRule)?.let { GrammarRuleName(it) } ?: tg.defaultGoalRule?.name }
    }

    override val targetGrammar: Grammar? by lazy {
        this.grammarDomain.grammarNamedOrNull(configuration.targetGrammarName) ?: this.grammarDomain.primary
    }

    // the types definition as parsed (with its locations), its type references are checked once the transform domain has added the types from the grammar
    /** where the rules of the grammar were written, if the grammar was given as text (set by Agl.processorFromString) */
    internal var grammarLocationMap: LocationMap? = null

    private var _typesDefinition: Triple<TypesDomain, List<TypeReferenceToCheck>, LocationMap?>? = null
    private var _typesDefinitionCompositeReference: List<CompositeReferenceToCheck> = emptyList()

    override val baseTypesDomain: TypesDomain by lazy {
        val res = configuration.typesResolver?.invoke(this)
        res?.let { addDefinitionIssues("types definition", res.allIssues) }
        res?.asm?.let {
            _typesDefinition = Triple(it, TypesSemanticAnalyser.typeReferencesIn(it), res.syntaxAnalysis?.locationMap)
            _typesDefinitionCompositeReference = TypesSemanticAnalyser.compositeReferenceIn(it)
        }
        val td = res?.asm?.let { td -> GrammarTypesNamespaceSimple.withGrammarNamespaces(td, this.grammarDomain.allDefinitions.map { it.qualifiedName }) }
            ?: typesDomain((this.targetGrammar?.name ?: this.grammarDomain.name).value, true) {}
        // q29b.6 (David 2 January 2027, read the 'extends' line first): the types namespaces used by the references definitions of other
        // languages that this language's references extend are shared (the same objects), before the transform is built from these types;
        // a namespace of the same name that this language defines itself is reported by the references definition (REF-091)
        val shared = ReferencesExtension.typesNamespacesUsedBy(extendedCrossReferenceDefinitions)
        shared.forEach { ns -> if (null == td.findNamespaceOrNull(ns.qualifiedName)) td.addNamespace(ns) }
        // a shared namespace keeps the imports resolved in its own language (it is read-only here); the others may now import the shared ones
        @Suppress("UNCHECKED_CAST")
        if (shared.isNotEmpty()) td.namespace.filter { ns -> shared.none { it === ns } }.forEach { it.resolveImports(td as Domain<Namespace<TypeDefinition>, TypeDefinition>) }
        td
    }

    /** the references definitions of other languages that the references definition extends (q29b.6), read before the transform is built */
    internal val extendedCrossReferenceDefinitions: List<DeclarationsForNamespace> by lazy {
        configuration.crossReferenceExtendedResolver?.invoke(this) ?: emptyList()
    }

    // set when the references definition starts to be analysed (its resolver reads typesDomain, which must not start it again)
    private var _crossReferenceDomainStarted = false

    /**
     * the types, with the changes the references definition makes to them (EP36: referring properties become 'ref' properties),
     * so they are the same whatever was called before (e.g. whether a sentence was processed or not)
     */
    override val typesDomain: TypesDomain
        get() {
            if (_crossReferenceDomainStarted.not()) this.crossReferenceDomain
            return this.transformDomain.typesDomain ?: error("Should not happen")
        }

    override val transformDomain: AsmTransformDomain by lazy {
        val res = configuration.transformResolver?.invoke(this)
        res?.let { addDefinitionIssues("transform definition", res.allIssues) }
        val td = when {
            // no transform resolver: the default transform from the grammar
            null == res -> AsmTransformDomainDefault.fromGrammarDomain(this.grammarDomain, this.baseTypesDomain, grammarLocationMap = grammarLocationMap).asm ?: error("should not happen")
            // a transform definition was given but has errors: no fallback to the default transform (NC1 a),
            // the definition errors are reported by every process call and there is no syntax analysis
            null == res.asm -> {
                _transformDefinitionFailed = true
                if (res.allIssues.errors.isEmpty()) {
                    addDefinitionIssues("transform definition", IssueHolder(LanguageProcessorPhase.ALL).also { it.error(null, AglIssues.AGL_030_NO_ASM_TRANSFORM, "it gave no transform") })
                }
                AsmTransformDomainDefault(this.targetGrammar?.name ?: this.grammarDomain.name).also { it.typesDomain = this.baseTypesDomain }
            }

            else -> res.asm!!
        }
        val complete = td.typesDomain
        _typesDefinition?.let { (definition, refs, locMap) ->
            if (null != complete) {
                addDefinitionIssues("types definition", TypesSemanticAnalyser.checkImportsFound(definition, locMap, complete))
                addDefinitionIssues("types definition", TypesSemanticAnalyser.checkTypeReferencesFound(refs, locMap, complete))
                addDefinitionIssues("types definition", TypesSemanticAnalyser.checkCompositeReference(_typesDefinitionCompositeReference, locMap, complete))
                // std types (e.g. List) resolve only now, unless the definition includes std itself
                addDefinitionIssues("types definition", TypesSemanticAnalyser.checkStdSupertypes(definition, locMap, complete))
                // after checkCompositeReference, which gives a property marked 'ref' as a shorthand its marked tuple type (DP40a)
                addDefinitionIssues("types definition", TypesSemanticAnalyser.checkReferencesInKeys(definition, locMap, complete))
                addDefinitionIssues("types definition", TypesSemanticAnalyser.checkValueTypeProperties(definition, locMap))
                // only a written types definition (with locations): types generated from the grammar are not checked here
                if (null != locMap) addDefinitionIssues("types definition", TypesSemanticAnalyser.checkRedefinedProperties(definition, locMap, complete))
                if (null != locMap) addDefinitionIssues("types definition", TypesSemanticAnalyser.checkPropertiesFromSeveralSupertypes(definition, locMap, complete))
                if (null != locMap) addDefinitionIssues("types definition", TypesSemanticAnalyser.checkRedefinedMethods(definition, locMap, complete))
                if (null != locMap) addDefinitionIssues("types definition", TypesSemanticAnalyser.checkParameterDefaults(definition, locMap, complete))
                // issue #84: derivations, initialisers and method bodies
                if (null != locMap) addDefinitionIssues("types definition", net.akehurst.language.types.processor.TypesDefiningExpressionsCheck.check(definition, locMap, complete))
                // DP12 (David 29 Dec 2026): the written types as the default mapping (AsmStructures) implements them
                if (null != locMap) addDefinitionIssues(
                    "types definition",
                    TypesSemanticAnalyser.checkImplementations(
                        definition, locMap, complete,
                        net.akehurst.language.objectgraph.api.ObjectMappingPolicy.asmSimple(complete, null, net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault())
                    )
                )
            }
        }
        td
    }

    override val targetTransformRuleSet: AsmTransformRuleSet by lazy {
        targetGrammar?.let { transformDomain.findNamespaceOrNull(it.namespace.qualifiedName)?.findOwnedDefinitionOrNull(it.name) }
            ?: error("Target TransformRuleSet not found for grammar '${targetGrammar?.qualifiedName ?: "null"}'")
    }

    override fun targetTypeFor(goalRuleName: GrammarRuleName?): TypeInstance? {
        val grammar = this.targetGrammar ?: return null
        val goal = goalRuleName ?: this.defaultGoalRuleName ?: return null
        val ruleSet = this.transformDomain.findDefinitionByQualifiedNameOrNull(grammar.qualifiedName) ?: return null
        val trRule = ruleSet.findAllRuleForGrammarRuleOrNull(goal) ?: return null
        return when {
            trRule.isResolved -> trRule.resolvedType
            else -> null
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        _crossReferenceDomainStarted = true
        val res = configuration.crossReferenceResolver?.invoke(this)
        res?.let { addDefinitionIssues("references definition", res.allIssues) }
        val crd = res?.asm ?: CrossReferenceDomainDefault(this.targetGrammar?.name ?: grammarDomain.name)
        // DP44a: a name the transform gives to a marked tuple field that no references rule covers
        (this.transformDomain as? net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault)?.namedMarkedTupleFields?.let { named ->
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            named.forEach { nf ->
                if (nf.path !in net.akehurst.language.agl.simple.TupleFieldCoverage.coveredPaths(crd, nf.ownerType)) issues.warn(
                    nf.location, ReferencesIssues.REF_051_TUPLE_FIELD_NO_RULE,
                    "No refers-to rule for '${nf.path}' of '${nf.ownerType.name.value}', so the name given to it in ${nf.where} is not resolved"
                )
            }
            if (issues.isNotEmpty()) addDefinitionIssues("transform definition", issues)
        }
        // DP32.7 (David 30 Dec 2026): a property the references definition changed into a 'ref' property (EP36) is set by its reference,
        // '&p := e': the generated rules do so, a written rule that gives it a name with 'p := e' is an ERROR
        (this.transformDomain as? net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault)?.let { tdd ->
            val types = tdd.typesDomain ?: return@let
            net.akehurst.language.agl.simple.markGeneratedReferenceAssignments(tdd.allDefinitions.flatMap { it.rule }, types)
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            tdd.namesGivenToInferredProperties.forEach { n ->
                val owner = types.findTypeByQualifiedNameOrNull(n.ownerType.qualifiedName) as? net.akehurst.language.types.api.StructuredType
                val pd = owner?.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(n.propertyName))
                if (true == pd?.isReference) issues.error(
                    n.location, net.akehurst.language.asmTransform.processor.AsmTransformIssues.ATR_015_REFERENCE_ASSIGNMENT,
                    "Property '${n.propertyName}' of '${n.ownerType.name.value}' is a 'ref' property (the references definition refers from it), so '${n.propertyName} := ...' needs an object; use '&${n.propertyName} := ...' to set its reference from a name (in ${n.where})"
                )
            }
            if (issues.isNotEmpty()) addDefinitionIssues("transform definition", issues)
        }
        crd
    }

    override val syntaxAnalyser: SyntaxAnalyser<AsmType>? by lazy {
        // the references definition changes the referring properties of types derived from the grammar into 'ref' properties (EP36),
        // so it is analysed before any sentence is transformed into an asm
        this.crossReferenceDomain
        val res = configuration.syntaxAnalyserResolver?.invoke(this)
        when {
            // the transform definition has errors (set if the resolver used the transform domain), they say why there is no syntax analyser
            _transformDefinitionFailed -> null
            else -> {
                // errors (e.g. no asm-transform rule set for the target grammar) are part of every process result
                res?.let { addDefinitionIssues("syntax analyser", res.allIssues) }
                res?.asm
            }
        }
    }

    override val semanticAnalyser: SemanticAnalyser<AsmType, ContextType>? by lazy {
        val res = configuration.semanticAnalyserResolver?.invoke(this)
        res?.let { this.allIssues.addAllFrom(res.allIssues) }
        res?.asm
    }

    override val formatDomain: AglFormatDomain? by lazy {
        val res = configuration.formatResolver?.invoke(this)
        res?.let { addDefinitionIssues("format definition", res.allIssues) }
        res?.asm
    }

    override val completionDomain: AglCompletionDomain? by lazy {
        val res = configuration.completionResolver?.invoke(this)
        res?.let { addDefinitionIssues("completion definition", res.allIssues) }
        res?.asm
    }

    private var _formatDefinitionErrors: List<LanguageIssue> = emptyList()

    private val _formatDefinition by lazy {
        val res = configuration.formatResolver?.invoke(this)
        res?.let {
            this.allIssues.addAllFrom(res.allIssues)
            _formatDefinitionErrors = res.allIssues.errors
        }
        res
    }

    /** the format domain of the language, null when it has none or it has errors (formatAsm reports the definition errors) */
    private val _formatDomainOrNull: AglFormatDomain? get() = _formatDefinition?.let { res -> res.asm?.takeIf { res.allIssues.errors.isEmpty() } }

    override val formatter: Formatter? by lazy {
        _formatDomainOrNull?.let {
            //TODO: make a formatter Resolver !
            FormatterOverAsmSimple(it, typesDomain, this.allIssues, _formatDefinition?.syntaxAnalysis?.locationMap ?: LocationMapDefault()) as Formatter
        }
    }

    /** formats an ASM of Kotlin objects (not an AsmSimple), reading them by reflection with the types of the language */
    private val _formatterOverObjects: Formatter? by lazy {
        _formatDomainOrNull?.let {
            val locationMap = _formatDefinition?.syntaxAnalysis?.locationMap ?: LocationMapDefault()
            FormatterOverTypedObject(
                it,
                ObjectGraphAccessorMutatorByReflection(typesDomain, this.allIssues, locationMap, ObjectMappingPolicy.reflection(typesDomain))
            )
        }
    }

    override val completionProvider: CompletionProvider<AsmType, ContextType>? by lazy {
        val res = configuration.completionProviderResolver?.invoke(this)
        res?.let { this.allIssues.addAllFrom(res.allIssues) }
        res?.asm
    }

    override fun usedAutomatonFor(goalRuleName: String): Automaton = this.parser!!.ruleSet.usedAutomatonFor(goalRuleName)

    override fun interrupt(message: String) {
        this.parser?.interrupt(message)
        //TODO: interrupt other parts of the processor
    }

    override fun parseOptionsDefault(): ParseOptions = ParseOptionsDefault(
        goalRuleName = this.defaultGoalRuleName?.value
    )

    override fun optionsDefault(): ProcessOptions<AsmType, ContextType> =
        ProcessOptionsDefault<AsmType, ContextType>().also {
            it.parse.goalRuleName = this.defaultGoalRuleName?.value
        }

    override fun clear() {
        this.scanner?.reset()
        this.parser?.reset()
        this.syntaxAnalyser?.clear<AsmType>()
        this.semanticAnalyser?.clear()
        //this.formatter.clear()
        this.allIssues.clear()
    }

    override fun buildFor(options: ParseOptions?): LanguageProcessor<AsmType, ContextType> {
        var opts = options ?: parseOptionsDefault()
        if (null == opts.goalRuleName) {
            opts = opts.clone()
            opts.goalRuleName = this.defaultGoalRuleName?.value
        }
        this.parser?.buildFor(opts.goalRuleName ?: error("No goal rule: grammar '${this.targetGrammar?.qualifiedName?.value}' has no default goal rule and the options give none"))
        return this
    }

    override fun scan(sentence: String, options: ScanOptions?): ScanResult {
        // a new scanner for each scan, so that scans and parses can run at the same time
        return this.scanner?.newInstance()?.scan(SentenceDefault(sentence, null), options) //TODO: check do we need a sentenceID ?
            ?: error("The processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a Scanner")
    }

    override fun parse(sentence: String, options: ParseOptions?): ParseResult {//Pair<SharedPackedParseTree?, List<LanguageIssue>> {
        var opts = options ?: parseOptionsDefault()
        if (null == opts.goalRuleName) {
            opts = opts.clone()
            opts.goalRuleName = this.defaultGoalRuleName?.value
        }
        // B32a: a grammar may have no default goal (e.g. no rules of its own and bases with different goals), then the parse must name one
        if (null == opts.goalRuleName) {
            val issues = IssueHolder(LanguageProcessorPhase.PARSE)
            issues.error(
                null, AglGrammarIssues.GRM_032_NO_GOAL_RULE,
                "No goal rule: grammar '${this.targetGrammar?.qualifiedName?.value}' has no default goal rule and the parse options give none"
            )
            return ParseResultDefault(null, issues)
        }
        // each parse has its own scanner and runtime data, so the resets do not affect other parses running at the same time
        return this.parser?.parse(sentence, opts)?.also { scanner?.reset(); parser?.reset() }
            ?: error("The processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a Parser")
    }

    override fun syntaxAnalysis(
        sppt: SharedPackedParseTree,
        options: ProcessOptions<AsmType, ContextType>?
    ): SyntaxAnalysisResult<AsmType> {
        val opts = defaultOptions(options)
        val sa: SyntaxAnalyser<AsmType> = this.syntaxAnalyser
            ?: error("The processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a SyntaxAnalyser")
        return analysisLock.withLock {
            sa.clear<AsmType>()
            (sa as? SyntaxAnalyserFromTreeDataAbstract<*>)?.addToAsm = opts.syntaxAnalysis.addToAsm
            ownedResult(sa.transform(sppt) as SyntaxAnalysisResult<AsmType>)
        }
    }

    /*
     * The analysers are shared by all calls of this processor and keep their issues, location map and resolved references
     * in their own (mutable) fields, which they return in their result and clear at the start of the next call.
     * So a result that is returned to the caller must be a copy, made while the analysis lock is held,
     * else the next call (in this or another thread) changes the result the caller holds.
     */
    private fun ownedResult(r: SyntaxAnalysisResult<AsmType>): SyntaxAnalysisResult<AsmType> = SyntaxAnalysisResultDefault(
        r.asm,
        IssueHolder(LanguageProcessorPhase.SYNTAX_ANALYSIS, r.issues.all),
        when (val lm = r.locationMap) {
            is LocationMapDefault -> LocationMapDefault().also { it.addAll(lm) }
            else -> lm // other kinds of map cannot be copied here
        }
    )

    private fun ownedResult(r: SemanticAnalysisResult): SemanticAnalysisResult = SemanticAnalysisResultDefault(
        r.resolvedReferences.toList(),
        IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS, r.issues.all),
        r.semanticTags.toList()
    )

    override  fun semanticAnalysis(asm: AsmType, options: ProcessOptions<AsmType, ContextType>?): SemanticAnalysisResult {
        val opts = defaultOptions(options)
        val semAnalyser = this.semanticAnalyser
            ?: error("the processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a SemanticAnalyser")
        return analysisLock.withLock {
            semAnalyser.clear()
            val sentenceId = opts.parse.sentenceIdentity.invoke()
            val lm = opts.semanticAnalysis.locationMap
            ownedResult(semAnalyser.analyse(sentenceId, asm, lm, opts.semanticAnalysis))
        }
    }

    override fun process(sentence: String, options: ProcessOptions<AsmType, ContextType>?): ProcessResult<AsmType> {
        val opts = defaultOptions(options)
        val sa = this.syntaxAnalyser
        val issues = IssueHolder()
        val result = when {
            opts.syntaxAnalysis.enabled && opts.syntaxAnalysis.streaming -> when (sa) {
                null -> processTree(sentence, opts, issues)

                is SyntaxAnalyserFromAsmTransformAbstract<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    processStreaming(sentence, opts, sa as SyntaxAnalyserFromAsmTransformAbstract<AsmType, Any>, issues)
                }

                else -> {
                    issues.warn(null, AglIssues.AGL_031_STREAMING_NOT_SUPPORTED, "Streaming syntax analysis needs a syntax analyser that uses asm transform rules, '${sa?.let { it::class.simpleName }}' does not, so the sentence was parsed to a tree")
                    processTree(sentence, opts, issues)
                }
            }

            else -> processTree(sentence, opts, issues)
        }
        // errors in the language definitions (e.g. the references, created while processing) are part of every result
        issues.addAll(_definitionErrors)
        return result
    }

    private fun processTree(sentence: String, opts: ProcessOptions<AsmType, ContextType>, issues: IssueHolder): ProcessResult<AsmType> {
        val parseResult = this.parse(sentence, opts.parse)
        // TODO(issue #20, RC8): process the repaired tree. With parse error recovery (ParseOptions.errorRecoveryMaxRepairs > 0),
        //  parse() returns the tree of the repaired sentence together with the parse errors; for now it is not analysed here.
        //  Decided (1 Dec 2026): process() keeps stopping at parse errors by default (an ASM from a guessed repair is not trustworthy
        //  for batch use such as m2m or generation). When the editor/LSP work needs it, add an opt-in option to
        //  run syntax and semantic analysis on the repaired tree (partial ASM), so every syntax analyser must accept
        //  the zero-width repair leaves (SpptDataNode.isRepair) and the <ERROR> skip leaves, and reference errors caused by a repair must not add noise.
        val sppt = parseResult.sppt
        return if (null == sppt || parseResult.issues.errors.isNotEmpty() || opts.syntaxAnalysis.enabled.not()) {
            ProcessResultDefault(null, parseResult, processIssues = issues)
        } else if (null == this.syntaxAnalyser) {
            // no syntax analyser: an error, not an exception; the definition errors (added in process) say why, when there are any
            if (_definitionErrors.errors.isEmpty()) issues.error(null, AglIssues.AGL_032_NO_SYNTAX_ANALYSER, "The processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a SyntaxAnalyser")
            ProcessResultDefault(null, parseResult, processIssues = issues)
        } else {
            // the analysers are shared and keep state (e.g. the location map used by the semantic analysis), so they are used by one process at a time
            analysisLock.withLock {
                // the step of this sentence starts (Part I, Def. Domains)
                (this.syntaxAnalyser as? SyntaxAnalyserFromAsmTransformAbstract<*, *>)?.objectGraph?.beginStep()
                val synxResult: SyntaxAnalysisResult<AsmType> = this.syntaxAnalysis(sppt, opts)
                processAfterSyntaxAnalysis(parseResult, synxResult, opts, issues)
            }
        }
    }

    /**
     * The ASM is built while parsing, by a [SyntaxAnalysisStream] given to the parser as its stream listener.
     * A stream listener already in the parse options also gets the parse events.
     */
    private fun processStreaming(
        sentence: String,
        opts: ProcessOptions<AsmType, ContextType>,
        sa: SyntaxAnalyserFromAsmTransformAbstract<AsmType, Any>,
        issues: IssueHolder
    ): ProcessResult<AsmType> = analysisLock.withLock { // the syntax analyser is used during the parse
        sa.clear<AsmType>()
        // the step of this sentence starts (Part I, Def. Domains)
        sa.objectGraph.beginStep()
        val stream = SyntaxAnalysisStream(sa)
        val parseOpts = opts.parse.clone()
        val other = parseOpts.streamListener
        parseOpts.streamListener = if (null == other) stream else ParseStreamListenerBoth(other, stream)
        val parseResult = this.parse(sentence, parseOpts)
        val synxResult = stream.result?.let { ownedResult(it) }
        if (null == synxResult) {
            issues.info(null, AglIssues.AGL_033_NO_STREAMING_RESULT, "There was no result from the streaming SyntaxAnalyser")
            ProcessResultDefault(null, parseResult, processIssues = issues)
        } else {
            processAfterSyntaxAnalysis(parseResult, synxResult, opts, issues)
        }
    }

    private fun processAfterSyntaxAnalysis(
        parseResult: ParseResult,
        synxResult: SyntaxAnalysisResult<AsmType>,
        opts: ProcessOptions<AsmType, ContextType>,
        issues: IssueHolder
    ): ProcessResult<AsmType> {
        val asm = synxResult.asm
        val result = if (null == asm || opts.semanticAnalysis.enabled.not() || null == this.semanticAnalyser) {
            if (null == this.semanticAnalyser) issues.info(null, AglIssues.AGL_034_NO_SEMANTIC_ANALYSER, "There is no SemanticAnalyser configured")
            if (null == synxResult.asm) issues.info(null, AglIssues.AGL_035_NO_ASM, "There was no ASM returned by the SyntaxAnalyser")
            if (opts.semanticAnalysis.enabled.not()) issues.info(null, AglIssues.AGL_036_SEMANTIC_ANALYSIS_OFF, "Semantic Analysis is inactive (switched off) in the options")
            ProcessResultDefault(synxResult.asm, parseResult, synxResult, processIssues = issues)
        } else {
            opts.semanticAnalysis.locationMap = synxResult.locationMap
            val result = this.semanticAnalysis(asm, opts)
            ProcessResultDefault(synxResult.asm, parseResult, synxResult, result, issues)
        }
        // end of the step (Part I, Def. Domains): the tests on what the syntax analysis wrote, after the resolution (DP78a)
        (this.syntaxAnalyser as? SyntaxAnalyserFromAsmTransformAbstract<*, *>)?.objectGraph?.endOfStep(issues, (asm as? net.akehurst.language.asm.api.Asm)?.root ?: emptyList())
        return result
    }

    /** sends every parse event to [first], then to [second] */
    private class ParseStreamListenerBoth(val first: ParseStreamListener, val second: ParseStreamListener) : ParseStreamListener {
        override fun start(sentence: Sentence) {
            first.start(sentence); second.start(sentence)
        }

        override fun leaf(node: SpptDataNode) {
            first.leaf(node); second.leaf(node)
        }

        override fun skip(startPosition: Int, nextInputPosition: Int) {
            first.skip(startPosition, nextInputPosition); second.skip(startPosition, nextInputPosition)
        }

        override fun branch(node: SpptDataNode, numChildren: Int) {
            first.branch(node, numChildren); second.branch(node, numChildren)
        }

        override fun beginEmbedded(node: SpptDataNode) {
            first.beginEmbedded(node); second.beginEmbedded(node)
        }

        override fun endEmbedded(node: SpptDataNode) {
            first.endEmbedded(node); second.endEmbedded(node)
        }

        override fun finished(issues: IssueCollection<LanguageIssue>) {
            first.finished(issues); second.finished(issues)
        }

        override fun failed(issues: IssueCollection<LanguageIssue>, committedUpTo: Int) {
            first.failed(issues, committedUpTo); second.failed(issues, committedUpTo)
        }
    }

    override  fun format(sentence: String, options: ProcessOptions<AsmType, ContextType>?): FormatResult {
        val opts = defaultOptions(options)
        val parseResult = this.parse(sentence, opts.parse)
        return if (null == parseResult.sppt || parseResult.issues.errors.isNotEmpty()) { // a repaired tree (issue #20) is not formatted
            FormatResultDefault(emptyMap(), parseResult.issues)
        } else analysisLock.withLock { // the syntax analyser is shared, as in process()
            val synxResult = this.syntaxAnalysis(parseResult.sppt!!)
            if (null == synxResult.asm) {
                FormatResultDefault(emptyMap(), parseResult.issues + synxResult.issues)
            } else {
                val frmtResult = this.formatAsm(synxResult.asm!!)
                FormatResultDefault(frmtResult.output, parseResult.issues + synxResult.issues + frmtResult.issues)
            }
        }
    }

    override  fun formatAsm(asm: AsmType, options: ProcessOptions<AsmType, ContextType>?): FormatResult {
        val opts = defaultOptions(options)
        val formatSetName = this.targetGrammar!!.qualifiedName //TODO: make configuratble in options
        //val fm = formatModel?: error("the processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a FormatModel")
        // MA2 (David 2026-12-19): the format definition when the language has one (a format set for the grammar), otherwise asString;
        // an object whose type has no format rule is printed by its asString (FormatterOverTypedObject); a format definition with errors is an error
        val frmtr = when (asm) {
            is Asm -> this.formatter
            else -> _formatterOverObjects
        }
        val hasFormatSet = null != frmtr && null != frmtr.formatDomain.findFirstFormatSetByPossiblyQualifiedNameOrNull(formatSetName)
        return when {
            hasFormatSet -> frmtr!!.formatSelf(formatSetName, asm)
            _formatDefinitionErrors.isEmpty() && asm is Formatable -> FormatResultDefault(
                mapOf(FormatResultDefault.DEFAULT to asm.asString()),
                IssueHolder(LanguageProcessorPhase.FORMAT)
            )

            null != frmtr -> frmtr.formatSelf(formatSetName, asm) // reports the missing format set
            null == configuration.formatResolver -> error("the processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a Formatter")
            else -> {
                val issues = IssueHolder(LanguageProcessorPhase.FORMAT)
                issues.error(null, AglFormatIssues.FMT_012_DEFINITION_HAS_ERRORS, "The format definition of the language has errors, nothing is formatted.")
                _formatDefinitionErrors.forEach { issues.addAll(listOf(it.copy(message = "In the format definition of the language: ${it.message}"))) }
                FormatResultDefault(emptyMap(), issues)
            }
        }
    }

    /*
     * The parser returns spines for two readings of the text between a word start and 'position':
     *  - the word is unfinished: spines at the word start (usedPosition < position)
     *  - the word is complete: spines at 'position'
     * Both are offered: completions of the typed word (a literal that starts with it, but is not equal to it), from the word start,
     * and what is expected next, at 'position'. Each item has its own offeredPosition.
     * The result's offeredPosition is the word start if there are any completions of the typed word, otherwise 'position'.
     */
    override fun expectedTerminalsAt(sentence: String, position: Int, options: ProcessOptions<AsmType, ContextType>?): ExpectedAtResult {
        val opts = defaultOptions(options)
        val (parserExpectedAt, pos) = parserExpectedAtOrAtError(sentence, position, opts)
        val items = terminalItemsAt(sentence, parserExpectedAt, pos, opts)
            .ifEmpty { atFirstErrorIfNone(sentence, position, pos, opts) { pe, errPos -> terminalItemsAt(sentence, pe, errPos, opts) } }
        // the earliest position an item is offered at: a word start (or the error position), else 'pos'
        val offered = items.mapNotNull { it.offeredPosition }.minOrNull() ?: pos
        return ExpectedAtResultDefault(position, offered, items, IssueHolder(LanguageProcessorPhase.ALL))
    }

    /** the items of [expectedTerminalsAt] from [parserExpectedAt], the parser result at [pos] */
    private fun terminalItemsAt(sentence: String, parserExpectedAt: net.akehurst.language.parser.api.ExpectedAtResult, pos: Int, opts: ProcessOptions<AsmType, ContextType>): List<CompletionItem> {
        val byPosition = parserExpectedAt.spines.groupBy { it.usedPosition }
        val wordCompletions = byPosition.keys.filter { it < pos }.sorted().flatMap { wordStart ->
            val prefix = sentence.substring(wordStart, pos)
            byPosition[wordStart]!!
                .flatMap { it.expectedNextTerminals }
                .filter { it.isLiteral && it.unescapedTerminalValue.startsWith(prefix) && it.unescapedTerminalValue != prefix }
                .toSet()
                .flatMap { completionItemsForTerminal(it, opts) }
                .onEach { it.offeredPosition = wordStart }
        }
        val next = (byPosition[pos] ?: emptyList())
            .flatMap { it.expectedNextTerminals }
            .filter { it.isTerminal }
            .toSet()
            .flatMap { completionItemsForTerminal(it, opts) }
            .onEach { it.offeredPosition = pos }
        return wordCompletions + next
    }

    private fun completionItemsForTerminal(rule: Rule, opts: ProcessOptions<AsmType, ContextType>): List<CompletionItem> = when {
        rule.isEndOfText -> emptyList() // FIXME: maybe indicate EOT ?
        rule.isEmptyTerminal -> emptyList()
        rule.isEmptyListTerminal -> emptyList()
        else -> {
            val rr = rule as RuntimeRule
            val ruleItem = mapToGrammar(rr.ruleSetNumber, rr.number)
            when (ruleItem) {
                null -> emptyList()
                is Terminal -> CompletionProviderAbstract.provideForTangible(ruleItem, opts.completionProvider, targetGrammar)
                // e.g. the rhs of a leaf rule, that is not a single terminal
                else -> when {
                    ruleItem.owningRule.isLeaf -> listOf(
                        CompletionItem(CompletionItemKind.PATTERN, ruleItem.owningRule.name.value, "<${ruleItem.owningRule.name.value}>").apply {
                            detail = ruleItem
                            description = ruleItem.owningRule.let { r -> targetGrammar?.let { r.compressedLeafFor(it) } ?: r.compressedLeaf }.unescapedValue.value
                        }
                    )

                    else -> emptyList()
                }
            }
        }
    }

    override fun expectedItemsAt(sentence: String, position: Int, options: ProcessOptions<AsmType, ContextType>?): ExpectedAtResult {
        return when {
            null != completionProvider -> {
                val opts = defaultOptions(options)
                val (parserExpected, pos) = parserExpectedAtOrAtError(sentence, position, opts)
                val items = completionItemsAt(sentence, parserExpected, pos, opts)
                    .ifEmpty { atFirstErrorIfNone(sentence, position, pos, opts) { pe, errPos -> completionItemsAt(sentence, pe, errPos, opts) } }
                val all = when {
                    // TODO: future enhancement (David 2026-11-27, IC3): leave out items that cannot be followed by the text after the position
                    //  (needs a parse of the sentence with each item inserted, so expensive in time)
                    opts.completionProvider.omitLiteralsAlreadyAfterPosition -> {
                        val after = sentence.substring(skipEnd(sentence, position))
                        items.filterNot { it.kind == CompletionItemKind.LITERAL && isAtStartOf(it.text, after) }
                    }

                    else -> items
                }
                // the earliest position an item is offered at: a word start (or the error position), else 'pos'
                val offered = all.mapNotNull { it.offeredPosition }.minOrNull() ?: pos
                ExpectedAtResultDefault(position, offered, all, IssueHolder(LanguageProcessorPhase.ALL))
            }

            else -> expectedTerminalsAt(sentence, position, options)
        }
    }

    /**
     * the items of [expectedItemsAt] from [parserExpected], the parser result at [pos]:
     * completions of a typed word (from its start) and what is expected next (at [pos])
     */
    private fun completionItemsAt(sentence: String, parserExpected: net.akehurst.language.parser.api.ExpectedAtResult, pos: Int, opts: ProcessOptions<AsmType, ContextType>): List<CompletionItem> {
                // see comment on expectedTerminalsAt
                // not the spine that only expects end-of-text (the text so far being a complete sentence)
                val byPosition = parserExpected.spines
                    .filterNot { sp -> sp.expectedNextTerminals.all { it.isEndOfText } }
                    .groupBy { it.usedPosition }
                val wordCompletions = byPosition.keys.filter { it < pos }.sorted().flatMap { wordStart ->
                    val prefix = sentence.substring(wordStart, pos)
                    val spines = byPosition[wordStart]!!.map { rtSpine -> SpineDefault(rtSpine, mapToGrammar, targetGrammar) }.toSet()
                    completionProvider!!.provide(spines, optionsWithOwnSentence(sentence, wordStart, spines, opts).completionProvider)
                        .filter {
                            when (it.kind) {
                                CompletionItemKind.LITERAL -> prefix != it.text && it.text.startsWith(prefix) //do not include if terminal already complete
                                // a pattern whose match the typed word could be the start of, i.e. the word can be continued (issue #57, IC1)
                                CompletionItemKind.PATTERN -> patternOf(it)?.let { pattern -> canContinue(pattern, prefix) } ?: false
                                CompletionItemKind.SEGMENT -> false
                                // a name in the context that starts with the typed word (not already complete)
                                CompletionItemKind.REFERRED -> prefix != it.text && it.text.startsWith(prefix)
                            }
                        }
                        .onEach { it.offeredPosition = wordStart }
                }
                val nextSpines = (byPosition[pos] ?: emptyList()).map { rtSpine -> SpineDefault(rtSpine, mapToGrammar, targetGrammar) }.toSet()
                val next = completionProvider!!.provide(nextSpines, optionsWithOwnSentence(sentence, pos, nextSpines, opts).completionProvider)
                    .onEach { it.offeredPosition = pos }
                return wordCompletions + next
    }

    /**
     * q21/IC4 (David 2026-11-16, 2026-11-28): when nothing is offered at [position] (e.g. the text before it is an unfinished word
     * that nothing can continue) and the text before [position] has a parse error, the items expected at the first error position.
     * Empty if [pos] is already an error position (not [position]) or there is no error.
     */
    private fun atFirstErrorIfNone(
        sentence: String, position: Int, pos: Int, opts: ProcessOptions<AsmType, ContextType>,
        itemsAt: (net.akehurst.language.parser.api.ExpectedAtResult, Int) -> List<CompletionItem>
    ): List<CompletionItem> {
        val errorPosition = if (pos == position) firstErrorBefore(sentence, position, opts) else null
        return when (errorPosition) {
            null -> emptyList()
            else -> itemsAt(parser!!.expectedAt(sentence, errorPosition, opts.parse), errorPosition)
        }
    }

    /** the pattern (regex) of the grammar item of a PATTERN completion item, null if it has none */
    private fun patternOf(item: CompletionItem): String? = when (val d = item.detail) {
        is Terminal -> d.takeIf { it.isPattern }?.unescapedValue?.value
        is NonTerminal -> CompletionProviderAbstract.referencedRuleFor(d, targetGrammar).takeIf { it.isLeaf }?.let { r -> targetGrammar?.let { r.compressedLeafFor(it) } ?: r.compressedLeaf }?.unescapedValue?.value
        else -> null
    }

    /** the position after any skip text (e.g. white space) that starts at [position] in [sentence] */
    private fun skipEnd(sentence: String, position: Int): Int {
        val skips = targetGrammar?.allResolvedSkipTerminal ?: emptySet()
        var p = position
        while (p < sentence.length) {
            val ends = skips.mapNotNull { t ->
                val txt = t.unescapedValue.value
                when {
                    t.isPattern -> prefixMatcherFor(txt)?.matchAt(sentence, p)?.matchedText?.length
                    sentence.startsWith(txt, p) -> txt.length
                    else -> null
                }
            }.filter { it > 0 }
            if (ends.isEmpty()) break
            p += ends.max()
        }
        return p
    }

    /**
     * true if [text] is the start of [after], and is not just the start of a longer word in it
     * (a text ending in a letter, digit or '_' followed by one of those)
     */
    private fun isAtStartOf(text: String, after: String): Boolean {
        fun isWordChar(c: Char) = c.isLetterOrDigit() || c == '_'
        return when {
            text.isEmpty() || after.startsWith(text).not() -> false
            after.length > text.length && isWordChar(text.last()) && isWordChar(after[text.length]) -> false
            else -> true
        }
    }

    // the matcher for each pattern, so that a pattern is parsed once
    private val _prefixMatchers = mutableMapOf<String, RegexMatcher?>()

    /** true if [word] can be the start of a match of [pattern] (it is a match, or can be continued to one) */
    private fun canContinue(pattern: String, word: String): Boolean = prefixMatcherFor(pattern)?.isPrefixOfMatch(word) ?: false

    /** the (cached) agl regex matcher for [pattern], null if the agl regex parser does not support the pattern */
    private fun prefixMatcherFor(pattern: String): RegexMatcher? = _prefixMatchers.getOrPut(pattern) {
        try {
            regexMatcher(pattern)
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * [opts] with a completion context that also holds the definitions in the text before [position] (q22/q39).
     * The text before [position] usually does not parse, so the open rules of a spine are completed with generated text
     * ([SentenceCompletion]), the result is processed (issues ignored) into a copy of the given context.
     * The ASM and its location map are set as CompletionProviderOptions.sentenceAsm/sentenceLocationMap (CR5).
     * The given context is not changed. [opts] is returned as it is when there is no context, no semantic analyser,
     * or no completed text gives an ASM.
     * NOTE: a work-around, it could be replaced by error recovery in the parser that gives a partial tree.
     */
    private fun optionsWithOwnSentence(sentence: String, position: Int, spines: Set<SpineDefault>, opts: ProcessOptions<AsmType, ContextType>): ProcessOptions<AsmType, ContextType> {
        val givenContext = opts.completionProvider.sentenceContext as? SentenceContext
        return when {
            null == givenContext || null == this.semanticAnalyser -> opts
            else -> {
                val before = sentence.substring(0, position)
                val texts = spines.mapNotNull { SentenceCompletion.completionTextFor(it, targetGrammar) }.distinct().take(5)
                var result = opts
                for (txt in texts) {
                    val ctx = givenContext.union(SentenceContextAny())
                    val procOpts = opts.clone()
                    @Suppress("UNCHECKED_CAST")
                    procOpts.semanticAnalysis.sentenceContext = ctx as ContextType
                    // its own identity, so the given scopes are kept, and the (old) scope of this sentence is not replaced
                    val ownIdentity = Any()
                    procOpts.parse.sentenceIdentity = { ownIdentity }
                    // a failure here only means the own definitions are not offered
                    val res = runCatching { this.process(before + " " + txt, procOpts) }.getOrNull()
                    if (null != res?.asm) {
                        val withCtx = opts.clone()
                        withCtx.completionProvider.sentenceContext = ctx as ContextType
                        // CR5: the own sentence ASM, e.g. for its namespace and imports, positions before [position] are those of the sentence
                        withCtx.completionProvider.sentenceAsm = res.asm
                        withCtx.completionProvider.sentenceLocationMap = res.syntaxAnalysis?.locationMap
                        result = withCtx
                        break
                    }
                }
                result
            }
        }
    }

    /**
     * what the parser expects at [position], and the position it is for.
     * When the text before [position] does not parse (nothing is expected), it is what is expected at the first parse error.
     */
    private fun parserExpectedAtOrAtError(sentence: String, position: Int, opts: ProcessOptions<AsmType, ContextType>): Pair<net.akehurst.language.parser.api.ExpectedAtResult, Int> {
        val parser = this.parser ?: error("The processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a Parser")
        val atPosition = parser.expectedAt(sentence, position, opts.parse)
        val errorPosition = when {
            atPosition.spines.isNotEmpty() -> null
            else -> firstErrorBefore(sentence, position, opts)
        }
        return when (errorPosition) {
            null -> Pair(atPosition, position)
            else -> Pair(parser.expectedAt(sentence, errorPosition, opts.parse), errorPosition)
        }
    }

    /** the first position of a parse error in the text before [position], null if none */
    private fun firstErrorBefore(sentence: String, position: Int, opts: ProcessOptions<AsmType, ContextType>): Int? {
        val parser = this.parser ?: error("The processor for grammar '${this.targetGrammar?.qualifiedName}' was not configured with a Parser")
        return parser.parse(sentence.substring(0, position), opts.parse).issues.errors
            .mapNotNull { it.location?.position }
            .filter { it < position }
            .minOrNull()
    }

    internal fun defaultOptions(options: ProcessOptions<AsmType, ContextType>?): ProcessOptions<AsmType, ContextType> {
        var opts = options ?: optionsDefault()
        if (null == opts.parse.goalRuleName) {
            opts = opts.clone()
            opts.parse.goalRuleName = this.defaultGoalRuleName?.value
        }
        return opts
    }

    override fun toString(): String = "LanguageProcessor for : '${this.targetGrammar?.name?.value ?: this.grammarDomain.name.value}'"
}
