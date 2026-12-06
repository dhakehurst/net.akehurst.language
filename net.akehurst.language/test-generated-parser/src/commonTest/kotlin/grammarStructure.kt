/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.grammar.api.*

/**
 * A text that shows the whole structure of a GrammarDomain: the kind (class) of every element and all its values.
 * Unlike asString, two domains have the same structure text only if they are built of the same elements.
 */
fun GrammarDomain.structure(): String {
    val sb = StringBuilder()
    sb.appendLine("domain options=${options.ownOptions}")
    for (ns in namespace) {
        sb.appendLine("namespace ${ns.qualifiedName.value} options=${ns.options.ownOptions} import=${ns.import.map { it.value }}")
        for (g in ns.definition) {
            sb.appendLine("  grammar ${g.name.value} options=${g.options.ownOptions} extends=${g.extends.map { it.nameOrQName.value }}")
            for (r in g.grammarRule) {
                val kind = when (r) {
                    is OverrideRule -> "override(${r.overrideKind})"
                    else -> "rule"
                }
                val rhs = when (r) {
                    is OverrideRule -> r.overriddenRhs
                    else -> r.rhs
                }
                sb.appendLine("    $kind ${r.name.value} skip=${r.isSkip} leaf=${r.isLeaf} = ${rhs.structure()}")
            }
            for (p in g.preferenceRule) {
                sb.appendLine("    preference ${p.forItem.structure()}")
                for (o in p.optionList) {
                    sb.appendLine("      ${o.spine.parts.map { it.structure() }} ${o.choiceIndicator} ${o.choiceNumber} on ${o.onTerminals.map { it.structure() }} ${o.associativity}")
                }
            }
        }
    }
    return sb.toString()
}

fun RuleItem.structure(): String = when (this) {
    is Terminal -> "Terminal(${escapedValue.value}, pattern=$isPattern)"
    is NonTerminal -> "NonTerminal(${targetGrammar?.nameOrQName?.value}, ${ruleReference.value})"
    is Embedded -> "Embedded(${embeddedGrammarReference.nameOrQName.value}, ${embeddedGoalName.value})"
    is EmptyRule -> "Empty"
    is ChoiceAmbiguous -> "ChoiceAmbiguous(${alternative.joinToString { it.structure() }})"
    is Choice -> "Choice(${alternative.joinToString { it.structure() }})"
    is Concatenation -> "Concatenation(${items.joinToString { it.structure() }})"
    is Group -> "Group(${groupedContent.structure()})"
    is OptionalItem -> "Optional(${item.structure()})"
    is SeparatedList -> "SeparatedList($min, $max, ${item.structure()}, ${separator.structure()})"
    is SimpleList -> "SimpleList($min, $max, ${item.structure()})"
    else -> "?${this::class.simpleName}"
}
