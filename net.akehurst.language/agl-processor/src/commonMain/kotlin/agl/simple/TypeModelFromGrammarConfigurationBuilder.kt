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

package net.akehurst.language.agl.simple

import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.grammar.api.*
import net.akehurst.language.types.api.*

interface Grammar2TypesDomainMapping {
    fun typeNameFor(rule: GrammarRule): SimpleName
    fun propertyNameFor(context: Grammar, ruleItem: RuleItem, ruleItemType: TypeDefinition): PropertyName

    /**
     * Part IV N1 (David 31 Dec 2026): the type of the transformation rule written for rule [ruleName] of grammar [grammar],
     * where it is not the type generated for that rule; a generated rule that uses the rule then uses this type. Null if none.
     */
    fun writtenRuleTypeOrNull(grammar: QualifiedName, ruleName: GrammarRuleName): TypeInstance? = null
}

fun String.lower() = when {
    this.uppercase() == this -> this.lowercase()
    else -> this.replaceFirstChar { it.lowercase() }
}

class TypesDomainFromGrammarConfigurationDefault() : Grammar2TypesDomainMapping {
    override fun typeNameFor(rule: GrammarRule): SimpleName = SimpleName(rule.name.value.replaceFirstChar { it.titlecase() })
    override fun propertyNameFor(context: Grammar, ruleItem: RuleItem, ruleItemType: TypeDefinition): PropertyName {
        val baseName = baseNameFor(ruleItem, ruleItemType)
        val name = when (ruleItemType) {
            is PrimitiveType -> baseName
            is UnionType -> baseName
            is CollectionType -> when (ruleItem) {
                is NonTerminal -> ruleItem.ruleReference.value.lower()
                // an embedded rule is named like a non-terminal, also when its rule is a list rule (a List, A33)
                is Embedded -> baseName
                is Terminal -> Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value
                is Group -> Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value
                else -> "${baseName}List"
            }

            is TupleType -> baseName
            is DataType -> baseName
            else -> baseName
        }
        return PropertyName(name) //prefix + name
    }

    private fun baseNameFor(ruleItem: RuleItem, ruleItemType: TypeDefinition):String = when (ruleItem) {
        is Terminal -> when (ruleItemType) {
            is PrimitiveType -> Grammar2TransformRuleSet.UNNAMED_PRIMITIVE_PROPERTY_NAME.value
            is CollectionType -> Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value
            is TupleType -> Grammar2TransformRuleSet.UNNAMED_TUPLE_PROPERTY_NAME.value
            else -> Grammar2TransformRuleSet.UNNAMED_PRIMITIVE_PROPERTY_NAME.value
        }

        //is Embedded -> "${ruleItem.embeddedGrammarReference.resolved!!.name}_${ruleItem.embeddedGoalName.lower()}"
        is Embedded -> ruleItem.embeddedGoalName.value.lower()
        is NonTerminal -> ruleItem.ruleReference.value.lower()
        is Group -> Grammar2TransformRuleSet.UNNAMED_GROUP_PROPERTY_NAME.value
        is Choice -> Grammar2TransformRuleSet.UNNAMED_CHOICE_PROPERTY_NAME.value
        is OptionalItem -> baseNameFor(ruleItem.item,ruleItemType)
        is ListOfItems -> baseNameFor(ruleItem.item,ruleItemType)
        else -> error("Internal error, unhandled subtype of RuleItem")
    }.replaceFirstChar { it.lowercase() }
}
