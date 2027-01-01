/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.grammarTypemodel.api

import net.akehurst.language.base.api.Import
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesNamespace

/**
 * key of [net.akehurst.language.types.api.PropertyDeclaration.metaInfo] marking a property derived from a grammar rule (not declared by the user).
 * The references definition changes such a property, when it refers to something, into a 'ref' property of the referred to type (EP36/EP37).
 */
const val META_INFO_DERIVED_FROM_GRAMMAR = "derivedFromGrammar"

//TODO: why is this needed..the grammar->Type mapping should be in the transform !
interface GrammarTypesNamespace : TypesNamespace {
    /**
     * grammarRuleName -> TypeUsage
     */
    val allRuleNameToType: Map<GrammarRuleName, TypeInstance>

    val allTypesByRuleName: Collection<Pair<GrammarRuleName, TypeInstance>>

    fun findVisibleTypeForGrammarRuleOrNull(ruleName: GrammarRuleName, excludingImports:Set<Import> = emptySet()): TypeInstance?

    fun setTypeForGrammarRule(grammarRuleName: GrammarRuleName, typeUse: TypeInstance)
}

/**
 * rule types (Part IV, rule-types review Q7): a rule that has no type of its own (a list, optional or embedded rule, a choice typed
 * String, a list or a tuple) gives no type name; where [typeName] is the name such a rule's type would have, the words of the hint
 * "rule s has no type of its own; its values have type X", else null
 */
fun net.akehurst.language.types.api.TypesDomain.ruleWithoutOwnTypeNoteOrNull(typeName: String): String? {
    val simple = typeName.substringAfterLast('.')
    for (ns in this.namespace.filterIsInstance<GrammarTypesNamespace>()) {
        for ((rn, t) in ns.allRuleNameToType) {
            val capital = rn.value.replaceFirstChar { it.uppercaseChar() }
            if (capital == simple && t.resolvedDefinitionOrNull?.name?.value != simple) {
                return "rule '${rn.value}' has no type of its own; its values have type '${t.signature(null, 0)}'"
            }
        }
    }
    return null
}

