/**
 * Copyright (C) 2022 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.parser.api.ParseOptions
import net.akehurst.language.scanner.api.ScanOptions

/**
 * Options to configure the syntax analysis of a Shared Packed Parse Tree (SPPT)
 */
interface SyntaxAnalysisOptions<AsmType : Any> {
    /** false: `process` stops after parsing */
    var enabled: Boolean

    /**
     * true: `process` builds the ASM while parsing (no parse tree is kept), see `SyntaxAnalysisStream`.
     * Only for a syntax analyser that uses asm transform rules (SyntaxAnalyserFromAsmTransformAbstract);
     * for any other syntax analyser, `process` parses to a tree as usual and gives a warning.
     * An ambiguity is an error when streaming, and the parse stops.
     * The parse result has no tree (sppt is null).
     * false (default): parse to a tree, then walk it.
     */
    var streaming: Boolean

    /**
     * The ASM (a domain of an agl DSL) that the syntax analysis adds to, or null (default) for a new ASM.
     * Used to build one domain from several sentences (files): a namespace given in several of them is one namespace.
     * Only the syntax analysers of the agl DSLs use it, and only when the sentence is parsed to a tree (not streaming).
     */
    var addToAsm: AsmType?

    fun clone(): SyntaxAnalysisOptions<AsmType>
}

/**
 * What the reference resolver does with a reference that is already resolved (CN8, David 17 Dec 2026).
 * A reference that is skipped keeps its target, and is still listed in the result's resolved references.
 */
enum class ResolvedReferenceHandling {
    /** every reference resolved before this run is looked up again (default); a reference resolved in this run is never looked up again, whatever the option */
    RESOLVE_AGAIN,
    /** a resolved reference is not looked up again */
    SKIP_RESOLVED,
    /** a resolved reference held by an object that is not an AsmStructure (e.g. a Kotlin object) is not looked up again */
    SKIP_RESOLVED_IN_OBJECTS,
    /** a resolved reference is not looked up again while its target is in the context under its scope path */
    SKIP_IF_TARGET_IN_CONTEXT
}

/**
 * Options to configure the semantic analysis of an Abstract Syntax Model (ASM)
 */
interface SemanticAnalysisOptions<ContextType : Any> {
    /** false: `process` stops after syntax analysis */
    var enabled: Boolean
    /** the location in the sentence of each ASM object, set by syntax analysis */
    var locationMap: LocationMap
    /** the context the sentence is analysed in (e.g. `contextAsmSimple()`); if null, references are not built, checked or resolved */
    var sentenceContext: ContextType?
    /** build the scopes defined by the references DSL */
    var buildScope: Boolean

    /**
     * whether or not to replace items that already exist in the scope
     * true -> replace with new item
     * false -> do not replace, leave old item
     */
    var replaceIfItemAlreadyExistsInScope: Boolean

    /**
     * Report this kind of LanguageIssue if item already exists in scope.
     * If null, do not report replacements as an issue.
     */
    var ifItemAlreadyExistsInScopeIssueKind: LanguageIssueKind?

    /** report references that cannot be resolved */
    var checkReferences: Boolean
    /** set resolved references in the ASM */
    var resolveReferences: Boolean
    /** what the resolver does with a reference that is already resolved (e.g. when an analysed model is analysed again), see [ResolvedReferenceHandling] */
    var resolvedReferenceHandling: ResolvedReferenceHandling
    /** options for a specific semantic analyser */
    val other: Map<String, Any>

    fun clone(): SemanticAnalysisOptions<ContextType>
}

/**
 * Options for `expectedItemsAt` (code completion)
 */
interface CompletionProviderOptions<ContextType : Any> {
    var sentenceContext: ContextType?

    /**
     * depth of nested rules to search when constructing possible completions
     **/
    var depth: Int

    /**
     * list of (depth, ruleName) pairs
     */
    var path: List<Pair<Int, Int>>

    /**
     * true (default): optional items, and lists with min 0, are expanded both with and without the item(s).
     * false: they are left out, only the expansion without them is given.
     * TODO: future enhancement, more flexibility in configuring the output (e.g. show them as a placeholder)
     */
    var showOptionalItems: Boolean

    var provideValuesForPatternTerminals: Boolean

    /**
     * true: a LITERAL item is left out when its text is already the text after the completion position
     * (after any skip text, e.g. white space), e.g. no ']' for the position between '[' and ']' (issue #57, IC3a).
     * Only literals, and only an exact match of the text is checked, the rest of the sentence is not.
     * Default false.
     */
    var omitLiteralsAlreadyAfterPosition: Boolean

    /**
     * depth for named rules (rule name -> depth), used instead of the current depth when the rule is expanded.
     * Set by a completion definition (AGL completion language, 'depth' action).
     */
    var ruleDepth: Map<String, Int>

    /**
     * set by the processor: the ASM of the text before the completion position (completed with generated text so it can be processed),
     * null if none could be made. Used e.g. to find the namespace and imports of the sentence.
     */
    var sentenceAsm: Any?

    /** set by the processor: the locations of the elements of [sentenceAsm] (positions are in the sentence) */
    var sentenceLocationMap: LocationMap?

    val other: Map<String, Any>

    fun clone(): CompletionProviderOptions<ContextType>
}

/**
 * Options for formatting an ASM as text
 */
interface FormatOptions<SelfType : Any> {
    /** locationMap for the FormatString */
    var locationMap: LocationMap?

    /** named values available in format expressions */
    val environment: Map<String, SelfType>

    fun clone(): FormatOptions<SelfType>
}

/**
 * Options to configure the processing of a sentence, one group per phase.
 * Build them with `Agl.options { parse { ... } syntaxAnalysis { ... } semanticAnalysis { ... } completionProvider { ... } }`
 */
interface ProcessOptions<AsmType : Any, ContextType : Any> {
    val scan: ScanOptions
    val parse: ParseOptions
    val syntaxAnalysis: SyntaxAnalysisOptions<AsmType>
    val semanticAnalysis: SemanticAnalysisOptions<ContextType>
    val completionProvider: CompletionProviderOptions<ContextType>
    val format: FormatOptions<AsmType>

    fun clone(): ProcessOptions<AsmType, ContextType>
}
