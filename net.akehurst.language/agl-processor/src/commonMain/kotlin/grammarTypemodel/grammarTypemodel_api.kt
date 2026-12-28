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

    /**
     * grammarRuleName -> the data type of the root object when that rule is the parse goal,
     * for a rule whose value is not an object (e.g. a list rule 'items = item*' has the root type Items { item: List<Item> })
     */
    val allRuleNameToRootType: Map<GrammarRuleName, TypeInstance>

    val allTypesByRuleName: Collection<Pair<GrammarRuleName, TypeInstance>>

    fun findVisibleTypeForGrammarRuleOrNull(ruleName: GrammarRuleName, excludingImports:Set<Import> = emptySet()): TypeInstance?

    fun setTypeForGrammarRule(grammarRuleName: GrammarRuleName, typeUse: TypeInstance)
}