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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.asmTransform.processor.AsmTransformIssues
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.completion.asm.AglCompletionDomainDefault
import net.akehurst.language.completion.processor.completionProviderWithDefinitions
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.simple.CompletionProviderSimple
import net.akehurst.language.agl.simple.Grammar2TransformRuleSet
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.agl.simple.SyntaxAnalyserSimple
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.format.asm.FormatDomainDefault
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.parser.leftcorner.LeftCornerParser
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.regex.agl.RegexEngineAgl
import net.akehurst.language.regex.agl.RegexEnginePlatform
import net.akehurst.language.regex.api.RegexEngineKind
import net.akehurst.language.scanner.api.ScannerKind
import net.akehurst.language.scanner.api.Scanner
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.scanner.common.ScannerClassic
import net.akehurst.language.scanner.common.ScannerOnDemand
import net.akehurst.language.style.asm.AglStyleDomainDefault
import net.akehurst.language.types.asm.TypesDomainSimple


internal class LanguageProcessorConfigurationEmpty<AsmType : Any, ContextType : Any>(
    override var targetGrammarName: PossiblyQualifiedName? = null,
    override var defaultGoalRuleName: GrammarRuleName? = null,
    override var targetCrossReferenceName: PossiblyQualifiedName? = null,

    override val grammarString: GrammarString? = null,
    override val typesString: TypesString? = null,
    override val asmTransformString: AsmTransformString? = null,
    override val crossReferenceString: CrossReferenceString? = null,
    override val styleString: StyleString? = null,
    override val formatString: FormatString? = null,
    override val completionString: CompletionString? = null,

    override val regexEngineKind: RegexEngineKind = RegexEngineKind.PLATFORM,
    override val scannerKind: ScannerKind = ScannerKind.OnDemand,
    override val scannerResolver: ScannerResolver<AsmType, ContextType>? = null,
    override val parserResolver: ParserResolver<AsmType, ContextType>? = null,
    override var transformResolver: TransformResolver<AsmType, ContextType>? = null,
    override var typesResolver: TypesResolver<AsmType, ContextType>? = null,
    override var crossReferenceResolver: CrossReferenceResolver<AsmType, ContextType>? = null,
    override var crossReferenceExtendedResolver: CrossReferenceExtendedResolver<AsmType, ContextType>? = null,
    override var syntaxAnalyserResolver: SyntaxAnalyserResolver<AsmType, ContextType>? = null,
    override var semanticAnalyserResolver: SemanticAnalyserResolver<AsmType, ContextType>? = null,

    override var formatResolver: FormatResolver<AsmType, ContextType>? = null,
    override var styleResolver: StyleResolver<AsmType, ContextType>? = null,
    override var completionResolver: CompletionResolver<AsmType, ContextType>? = null,
    override var completionProviderResolver: CompletionProviderResolver<AsmType, ContextType>? = null

) : LanguageProcessorConfiguration<AsmType, ContextType>

internal class LanguageProcessorConfigurationBase<AsmType : Any, ContextType : Any>(
    override var targetGrammarName: PossiblyQualifiedName? = null,
    override var defaultGoalRuleName: GrammarRuleName? = null,
    override var targetCrossReferenceName: PossiblyQualifiedName? = null,

    override val grammarString: GrammarString? = null,
    override val typesString: TypesString? = null,
    override val asmTransformString: AsmTransformString? = null,
    override val crossReferenceString: CrossReferenceString? = null,
    override val styleString: StyleString? = null,
    override val formatString: FormatString? = null,
    override val completionString: CompletionString? = null,

    override val regexEngineKind: RegexEngineKind = RegexEngineKind.PLATFORM,
    override val scannerKind: ScannerKind = ScannerKind.OnDemand,

    override val scannerResolver: ScannerResolver<AsmType, ContextType>? = { defaultScannerFor(it, scannerKind, regexEngineKind) },
    override val parserResolver: ParserResolver<AsmType, ContextType>? = { p ->
        ProcessResultDefault(p.targetRuleSet?.let { LeftCornerParser(p.scanner!!, it) })
    },
    override var typesResolver: TypesResolver<AsmType, ContextType>? = { p ->
        TypesDomainSimple.fromString((p.targetGrammar?.name ?: p.grammarDomain!!.name), contextFromGrammar(p.grammarDomain!!), p.configuration.typesString ?: TypesString(""))
    },
    //override val asmFactoryResolver: AsmFactoryResolver<AsmFactory<AsmType,*,*>>? = null,
    override var transformResolver: TransformResolver<AsmType, ContextType>? = { p ->
        p.configuration.asmTransformString?.let {
            AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(p.grammarDomain!!, p.baseTypesDomain), it)
        } ?: AsmTransformDomainDefault.fromGrammarDomain(p.grammarDomain!!, p.baseTypesDomain, grammarLocationMap = (p as? LanguageProcessorAbstract<*, *>)?.grammarLocationMap)
    },
    override var crossReferenceResolver: CrossReferenceResolver<AsmType, ContextType>? = { p ->
        CrossReferenceDomainDefault.fromString(contextForCrossReferences(p), p.configuration.crossReferenceString ?: CrossReferenceString(""), p.configuration.targetCrossReferenceName)
    },
    override var crossReferenceExtendedResolver: CrossReferenceExtendedResolver<AsmType, ContextType>? = { p ->
        extendedCrossReferencesFromRegistry(Agl.registry, p.configuration.crossReferenceString, null)
    },
    override var syntaxAnalyserResolver: SyntaxAnalyserResolver<AsmType, ContextType>? = null,
    override var semanticAnalyserResolver: SemanticAnalyserResolver<AsmType, ContextType>? = null,
    override var formatResolver: FormatResolver<AsmType, ContextType>? = { p ->
        FormatDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), p.configuration.formatString ?: FormatString(""))
    },
    override var styleResolver: StyleResolver<AsmType, ContextType>? = { p ->
        AglStyleDomainDefault.fromString(contextFromGrammar(p.grammarDomain!!).union(contextFromTypesDomain(p.typesDomain)), p.configuration.styleString ?: StyleString(""))
    },
    override var completionResolver: CompletionResolver<AsmType, ContextType>? = { p ->
        AglCompletionDomainDefault.fromString(p.grammarDomain?.let { contextFromGrammar(it) }, p.configuration.completionString ?: CompletionString(""))
    },
    // no default provider, but the completion definitions (completionString) are applied to the default items, if there are any
    override var completionProviderResolver: CompletionProviderResolver<AsmType, ContextType>? = { p ->
        completionProviderWithDefinitions(p, null)
    },
) : LanguageProcessorConfiguration<AsmType, ContextType>

internal class LanguageProcessorConfigurationSimple(
    override var targetGrammarName: PossiblyQualifiedName? = null,
    override var defaultGoalRuleName: GrammarRuleName? = null,
    override var targetCrossReferenceName: PossiblyQualifiedName? = null,

    override val grammarString: GrammarString? = null,
    override val typesString: TypesString? = null,
    override val asmTransformString: AsmTransformString? = null,
    override val crossReferenceString: CrossReferenceString? = null,
    override val styleString: StyleString? = null,
    override val formatString: FormatString? = null,
    override val completionString: CompletionString? = null,

    override val regexEngineKind: RegexEngineKind = RegexEngineKind.PLATFORM,
    override val scannerKind: ScannerKind = ScannerKind.OnDemand,
    override val scannerResolver: ScannerResolver<Asm, SentenceContext>? = { defaultScannerFor(it, scannerKind, regexEngineKind) },
    override val parserResolver: ParserResolver<Asm, SentenceContext>? = { p ->
        ProcessResultDefault(
            p.targetRuleSet?.let { LeftCornerParser(p.scanner!!, it) },
        )
    },
    override var typesResolver: TypesResolver<Asm, SentenceContext>? = { p ->
        TypesDomainSimple.fromString((p.targetGrammar?.name ?: p.grammarDomain!!.name), contextFromGrammar(p.grammarDomain!!), p.configuration.typesString ?: TypesString(""))
    },
    //override val asmFactoryResolver: AsmFactoryResolver<AsmFactorySimple>? = { AsmFactorySimple() },
    override val transformResolver: TransformResolver<Asm, SentenceContext>? = { p ->
        p.configuration.asmTransformString?.let {
            AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(p.grammarDomain!!, p.baseTypesDomain), it)
        } ?: AsmTransformDomainDefault.fromGrammarDomain(p.grammarDomain!!, p.baseTypesDomain, grammarLocationMap = (p as? LanguageProcessorAbstract<*, *>)?.grammarLocationMap)
    },
    override var crossReferenceResolver: CrossReferenceResolver<Asm, SentenceContext>? = { p ->
        CrossReferenceDomainDefault.fromString(contextForCrossReferences(p), p.configuration.crossReferenceString ?: CrossReferenceString(""), p.configuration.targetCrossReferenceName)
    },
    override var crossReferenceExtendedResolver: CrossReferenceExtendedResolver<Asm, SentenceContext>? = { p ->
        extendedCrossReferencesFromRegistry(Agl.registry, p.configuration.crossReferenceString, null)
    },
    override var syntaxAnalyserResolver: SyntaxAnalyserResolver<Asm, SentenceContext>? = { p ->
        val tg = p.targetGrammar
        val trs = tg?.let { p.transformDomain.findNamespaceOrNull(it.namespace.qualifiedName)?.findOwnedDefinitionOrNull(it.name) }
        when (trs) {
            // e.g. the asm-transform has another namespace or name than the grammar (AT-Q3), an error rather than an exception
            null -> ProcessResultDefault<SyntaxAnalyser<Asm>>(null, processIssues = IssueHolder(LanguageProcessorPhase.ALL).also {
                it.error(null, AsmTransformIssues.ATR_101_NO_RULE_SET_FOR_GRAMMAR, "No asm-transform rule set for the target grammar '${tg?.qualifiedName?.value ?: "<none>"}', the namespace and name of an asm-transform must be those of its grammar")
            })

            else -> ProcessResultDefault(
                SyntaxAnalyserSimple(p.typesDomain, p.transformDomain, trs.qualifiedName), //FIXME
            )
        }
    },
    override var semanticAnalyserResolver: SemanticAnalyserResolver<Asm, SentenceContext>? = { p ->
        ProcessResultDefault(
            SemanticAnalyserSimple(p.typesDomain, p.crossReferenceDomain),
        )
    },
    override var formatResolver: FormatResolver<Asm, SentenceContext>? = { p ->
        FormatDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), p.configuration.formatString ?: FormatString(""))
    },
    override var styleResolver: StyleResolver<Asm, SentenceContext>? = { p ->
        AglStyleDomainDefault.fromString(contextFromGrammar(p.grammarDomain!!).union(contextFromTypesDomain(p.typesDomain)), p.configuration.styleString ?: StyleString(""))
    },
    override var completionResolver: CompletionResolver<Asm, SentenceContext>? = { p ->
        AglCompletionDomainDefault.fromString(p.grammarDomain?.let { contextFromGrammar(it) }, p.configuration.completionString ?: CompletionString(""))
    },
    override var completionProviderResolver: CompletionProviderResolver<Asm, SentenceContext>? = { p ->
        // the completion definitions (completionString), if any, are applied to the items of the simple provider
        completionProviderWithDefinitions(
            p,
            CompletionProviderSimple(
                p.targetGrammar!!, Grammar2TransformRuleSet.defaultConfiguration, p.typesDomain, p.crossReferenceDomain,
                p.targetGrammar?.let { tg -> p.transformDomain.findNamespaceOrNull(tg.namespace.qualifiedName)?.findOwnedDefinitionOrNull(tg.name) }
            ),
        )
    }
) : LanguageProcessorConfiguration<Asm, SentenceContext>

/**
 * Creates the scanner for the target grammar of [processor].
 * The grammar options '#scanner' and '#regexEngine' take priority over [scannerKind] and [regexEngineKind].
 * (An explicit 'scanner(...)' in a configuration replaces this resolver, so it takes priority over the grammar options.)
 */
internal fun defaultScannerFor(processor: LanguageProcessor<*, *>, scannerKind: ScannerKind, regexEngineKind: RegexEngineKind): ProcessResult<Scanner> {
    val issues = IssueHolder(LanguageProcessorPhase.ALL)
    val options = processor.targetGrammar?.options
    val sk = options?.get<Any>(AglGrammar.OPTION_scanner)?.let { v ->
        // an unknown value is reported, at the option, by the grammar semantic analyser (issue #20); the default is used
        ScannerKind.entries.firstOrNull { it.name == v.toString() }
    } ?: scannerKind
    val rek = options?.get<Any>(AglGrammar.OPTION_regexEngine)?.let { v ->
        RegexEngineKind.entries.firstOrNull { it.name == v.toString() }
    } ?: regexEngineKind
    val regexEngine = when (rek) {
        RegexEngineKind.PLATFORM -> RegexEnginePlatform
        RegexEngineKind.AGL -> RegexEngineAgl
    }
    val terminals = processor.targetRuleSet?.let { it.terminals + it.embeddedTerminals } ?: emptyList()
    val scanner = when (sk) {
        ScannerKind.Classic -> ScannerClassic(regexEngine, terminals)
        ScannerKind.OnDemand -> ScannerOnDemand(regexEngine, terminals)
    }
    return ProcessResultDefault(scanner, processIssues = issues)
}
