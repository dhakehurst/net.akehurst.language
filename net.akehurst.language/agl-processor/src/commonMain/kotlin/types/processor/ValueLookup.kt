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

package net.akehurst.language.types.processor

import net.akehurst.language.expressions.api.FunctionCall
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.types.api.PropertyDeclaration
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.isValueKind

/**
 * Lookup properties of value types (Part I W14 "Lookup properties", value lookups, David 1 January 2027):
 * a value type may declare `drv q: T? = lookup(c, n)`, where T is a data or interface type and c (the context) and n (the name) are stored
 * properties of the value type. The value is found, not stored: it is the object that a reference to T with text n, standing in the object
 * that c names, would find in the domain searched.
 */
object ValueLookup {

    /** the name of the lookup form in a derivation */
    const val FUNCTION_NAME = "lookup"

    /** the two stored properties a lookup reads: the context and the name */
    data class Form(val contextProperty: String, val nameProperty: String)

    /** the derivation [text] as a lookup form, if it is one: a call of 'lookup' with two plain names as arguments */
    fun formOfText(text: String): Form? {
        val e = TypesDefiningExpressions.parse(text) as? FunctionCall ?: return null
        if (e.possiblyQualifiedName.value != FUNCTION_NAME || e.arguments.size != 2) return null
        val names = e.arguments.map { a -> (a as? RootExpression)?.takeIf { it.isSelf.not() && it.isNothing.not() && it.asReference.not() }?.name }
        return when {
            names.any { null == it } -> null
            else -> Form(names[0]!!, names[1]!!)
        }
    }

    /** whether the derivation [text] calls 'lookup' (well formed or not) */
    fun callsLookup(text: String): Boolean = (TypesDefiningExpressions.parse(text) as? FunctionCall)?.possiblyQualifiedName?.value == FUNCTION_NAME

    /** the lookup form of [p], if it is a lookup property: a derived property of a value type whose derivation is a lookup form */
    fun formOf(p: PropertyDeclaration): Form? {
        val decl = TypesDefiningExpressions.declarationOf(p)
        if (decl.owner.isValueKind.not()) return null
        val text = TypesDefiningExpressions.derivationOf(decl) ?: return null
        return formOfText(text)
    }

    fun isLookupProperty(p: PropertyDeclaration): Boolean = null != formOf(p)

    /** the properties of [td] set by its constructor parameters */
    fun constructorPropertiesOf(td: ValueType): Set<PropertyDeclaration> = td.constructors.flatMap { it.parameters }.mapNotNull { it.property }.toSet()

    /** the properties written in the body of value type [td] (those that no constructor parameter sets) */
    fun bodyPropertiesOf(td: ValueType): List<PropertyDeclaration> = constructorPropertiesOf(td).let { cps -> td.property.filter { it !in cps } }

    /** the stored properties of value interface [td] (W17), which the value types below it set by their constructors */
    fun storedPropertiesOf(td: InterfaceType): Set<PropertyDeclaration> = td.property.filter { it.isStored }.toSet()

    /** whether [td] may be what a lookup finds: a data or interface type, not a value interface (W17: its objects have no identity) */
    fun canBeFound(td: TypeDefinition?): Boolean = td is net.akehurst.language.types.api.DataType || (td is InterfaceType && td.isValue.not())
}
