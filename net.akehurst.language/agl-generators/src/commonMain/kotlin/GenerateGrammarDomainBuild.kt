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

package net.akehurst.language.agl.generators

import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.agl.processor.contextFromGrammarRegistry
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.OptionHolder
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.format.processor.FormatterOverTypedObject
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.expressions.asm.FunctionDefinitionAbstract
import net.akehurst.language.regex.api.EscapedLiteral
import net.akehurst.language.regex.api.EscapedPattern

class GenerateGrammarDomainBuild(
    val grammarTypesDomain: TypesDomain = AglGrammar.typesDomain
) {

    companion object Companion {
        val generatedFormat = $$"""
            namespace net.akehurst.language.grammar.generate
              import std
              import net.akehurst.language.base.api
              import net.akehurst.language.base.asm
              import net.akehurst.language.grammar.api
              import net.akehurst.language.grammar.asm

              // implemented in Kotlin, see GenerateGrammarDomainBuild.formatDomain
              fun ktStr(value: String): String = value
              fun ktLit(escapedValue: String): String = escapedValue
              fun ktPat(escapedValue: String): String = escapedValue
              fun ktOptions(holder: OptionHolder): String = ''

              fun skipLeafArgs(isSkip: Boolean, isLeaf: Boolean): String = "${when { isSkip -> ', isSkip = true' else -> '' }}${when { isLeaf -> ', isLeaf = true' else -> '' }}"

              format Builder {
                GrammarDomainDefault -> "
                  grammarDomain(${ktStr(name.value)}, registry = Agl.registry) {
                    ${ktOptions(options)}
                    $[namespace sep $EOL]
                  }
                "
                GrammarNamespaceDefault -> "
                  namespace(${ktStr(qualifiedName.value)}) {
                    ${ktOptions(options)}
                    $[import sep $EOL]
                    $[definition sep $EOL]
                  }
                "
                Import -> "import(${ktStr(value)})"
                GrammarDefault -> "
                  grammar(${ktStr(name.value)}) {
                    ${ktOptions(options)}
                    $[extends sep $EOL]
                    $[grammarRule sep $EOL]
                    $[preferenceRule sep $EOL]
                  }
                "
                DefinitionReferenceDefault -> "extends(${ktStr(nameOrQName.value)})"
                NormalRuleDefault -> "${rule(ktStr(name.value), skipLeafArgs(isSkip, isLeaf), rhs)}"
                OverrideRuleDefault -> "${rule(ktStr(name.value), ', overrideKind = OverrideKind.' + overrideKind + skipLeafArgs(isSkip, isLeaf), overriddenRhs)}"
                PreferenceRuleDefault -> "
                  preference(${forItem via ItemArgs}) {
                    $[optionList sep $EOL]
                  }
                "
                PreferenceOptionDefault -> "option(Associativity.$associativity, listOf($[spine.parts sep ', ' via ItemArgs]), ChoiceIndicator.$choiceIndicator, $choiceNumber) { $[onTerminals sep '; ' via Item] }"
              }

              // n = the rule name as Kotlin source, a = the further named arguments, rhs = the rule's rhs
              fun rule(n: String, a: String, rhs: RuleItem): String = when {
                rhs is ConcatenationDefault -> "concatenation($n$a) { $[(rhs as ConcatenationDefault).items sep '; ' via Item] }"
                rhs is ChoiceLongestDefault -> "
                  choice($n$a) {
                    $[(rhs as ChoiceLongestDefault).alternative sep $EOL via Alternative]
                  }
                "
                rhs is ChoiceAmbiguousDefault -> "
                  choiceAmbiguous($n$a) {
                    $[(rhs as ChoiceAmbiguousDefault).alternative sep $EOL via Alternative]
                  }
                "
                rhs is OptionalItemDefault -> "optional($n$a) { ${(rhs as OptionalItemDefault).item via Item} }"
                rhs is SimpleListDefault -> "list($n, ${(rhs as SimpleListDefault).min}, ${(rhs as SimpleListDefault).max}$a) { ${(rhs as SimpleListDefault).item via Item} }"
                rhs is SeparatedListDefault -> "separatedList($n, ${(rhs as SeparatedListDefault).min}, ${(rhs as SeparatedListDefault).max}$a) { ${(rhs as SeparatedListDefault).item via Item}; ${(rhs as SeparatedListDefault).separator via Item} }"
                rhs is EmptyRuleDefault -> "empty($n$a)"
                else -> "concatenation($n$a) { ${rhs via Item} }"
              }

              // an alternative of a choice
              format Alternative {
                ConcatenationDefault -> "concat { $[items sep '; ' via Item] }"
                RuleItem -> "${$self via Item}"
              }

              // an alternative of a grouped choice
              format GroupAlternative {
                ConcatenationDefault -> "alt { $[items sep '; ' via Item] }"
                RuleItem -> "alt { ${$self via Item} }"
              }

              // an item inside a builder block
              format Item {
                TerminalDefault -> when {
                  isPattern -> "pat(${ktPat(escapedValue.value)})"
                  else -> "lit(${ktLit(escapedValue.value)})"
                }
                NonTerminalDefault -> "ref(${$self via ItemArgs})"
                EmbeddedDefault -> "ebd(${ktStr(embeddedGrammarReference.nameOrQName.value)}, ${ktStr(embeddedGoalName.value)})"
                OptionalItemDefault -> "opt { ${item via Item} }"
                SimpleListDefault -> "lst($min, $max) { ${item via Item} }"
                SeparatedListDefault -> "spLst($min, $max) { ${item via Item}; ${separator via Item} }"
                GroupDefault -> "${groupedContent via GroupContent}"
                ChoiceLongestDefault -> "chc { $[alternative sep '; ' via GroupAlternative] }"
                ChoiceAmbiguousDefault -> "chcAmbiguous { $[alternative sep '; ' via GroupAlternative] }"
                EmptyRuleDefault -> ""
              }

              // the content of a group (a grouped choice is not wrapped in a group)
              format GroupContent {
                ConcatenationDefault -> "grp { $[items sep '; ' via Item] }"
                RuleItem -> "grp { ${$self via Item} }"
              }

              // a terminal or non-terminal as the arguments of a builder function
              format ItemArgs {
                TerminalDefault -> "${ktLit(escapedValue.value)}"
                NonTerminalDefault -> when {
                  $nothing == targetGrammar -> "${ktStr(ruleReference.value)}"
                  else -> "${ktStr(ruleReference.value)}, ${ktStr(targetGrammar.nameOrQName.value)}"
                }
              }
        """

        const val BUILDER_FORMAT_SET = "net.akehurst.language.grammar.generate.Builder"

        /**
         * the format domain defined by [formatString] over [typesDomain],
         * with the Kotlin implementations of the functions declared in [generatedFormat] set
         */
        fun formatDomainFor(formatString: String, typesDomain: TypesDomain): AglFormatDomain {
            val res = Agl.formatDomain(FormatString(formatString), typesDomain)
            check(res.allIssues.errors.isEmpty()) { res.allIssues.errors.joinToString("\n") }
            val fd = res.asm!!
            fun fn(name: String) = fd.findFirstFunctionDefinitionByNameOrNull(SimpleName(name)) as FunctionDefinitionAbstract
            fn("ktStr").execution = { args -> kotlinStringLiteral(args[0] as String) }
            fn("ktLit").execution = { args -> kotlinStringLiteral(EscapedLiteral(args[0] as String).unescapedFromAgl.value) }
            fn("ktPat").execution = { args -> kotlinStringLiteral(EscapedPattern(args[0] as String).unescapedFromAgl.value) }
            fn("ktOptions").execution = { args ->
                (args[0] as OptionHolder).ownOptions.entries.joinToString("\n") { (k, v) -> "option(${kotlinStringLiteral(k)}, ${kotlinStringLiteral(v.toString())})" }
            }
            return fd
        }

        /** parse [grammarString] with the agl grammar processor, the grammars may only extend/embed grammars in [grammarString] or in the registry */
        fun parseGrammar(grammarString: GrammarString): ProcessResult<GrammarDomain> {
            val res = Agl.registry.agl.grammar.processor!!.process(
                sentence = grammarString.value,
                options = Agl.options {
                    semanticAnalysis {
                        sentenceContext(contextFromRegistryGrammars())
                    }
                }
            )
            check(res.allIssues.errors.isEmpty()) { res.allIssues.errors.joinToString("\n") }
            return res
        }
    }

    val formatDomain: AglFormatDomain by lazy { formatDomainFor(generatedFormat, grammarTypesDomain) }
    val formatSet get() = formatDomain.findDefinitionByQualifiedNameOrNull(BUILDER_FORMAT_SET.asQualifiedName)!!

    fun generateFromString(grammarString: GrammarString): String {
        val res = parseGrammar(grammarString)
        return generateFromAsm(res.asm!!, res.syntaxAnalysis?.locationMap ?: LocationMapDefault())
    }

    /** the Kotlin source text of a call of the grammarDomain builder that builds [asm] */
    fun generateFromAsm(asm: GrammarDomain, locationMap: LocationMap): String {
        val issues = IssueHolder(LanguageProcessorPhase.FORMAT)
        val og = ObjectGraphAccessorMutatorByReflection(grammarTypesDomain, issues, locationMap)
        val formatter = FormatterOverTypedObject(formatDomain, og)

        val tp = grammarTypesDomain.findFirstDefinitionByNameOrNull(SimpleName("GrammarDomain"))!!.type()
        val tobj = og.toTypedObject(asm, tp)
        val res = formatter.formatSelf(formatSet.qualifiedName, tobj)
        check(res.issues.errors.isEmpty()) { res.issues.errors.joinToString("\n") }
        return reindentKotlin(res.sentence!!)
    }
}
