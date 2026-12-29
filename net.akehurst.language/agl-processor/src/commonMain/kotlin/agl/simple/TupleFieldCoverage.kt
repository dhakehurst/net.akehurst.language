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
package net.akehurst.language.agl.simple

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.ReferenceExpression
import net.akehurst.language.reference.api.ReferenceExpressionCollection
import net.akehurst.language.reference.api.ReferenceExpressionProperty
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.TupleTypeInstance
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.asm.StdLibDefault

/**
 * DP44a (David 29 Dec 2026): a name at a field marked 'ref' of a tuple is resolved by a references rule whose navigation ends at the field,
 * 'in Rule { property link.dest refers-to Decl }', or 'forall leg { property dest refers-to Decl }' for a collection of tuples.
 * The paths here are written as the navigation from a property of the object to the field, 'link.dest' (a collection adds no step).
 */
internal object TupleFieldCoverage {

    /** the paths to tuple fields that the references rules for [type] or one of its supertypes cover, e.g. 'link.dest', 'leg.dest' */
    fun coveredPaths(crossReferenceDomain: CrossReferenceDomain, type: TypeDefinition): Set<String> {
        val types = listOf(type) + type.allSuperTypes.mapNotNull { it.resolvedDefinitionOrNull }
        return types.flatMap { t -> crossReferenceDomain.referencesForName(t.qualifiedName).flatMap { pathsOf(it, "") } }.toSet()
    }

    private fun pathsOf(re: ReferenceExpression, prefix: String): List<String> = when (re) {
        is ReferenceExpressionProperty -> listOf(prefix + re.referringPropertyPath.asString(Indent(), emptyList()))
        is ReferenceExpressionCollection -> re.referenceExpressionList.flatMap { pathsOf(it, prefix + re.expression.asString(Indent(), emptyList()) + ".") }
        else -> emptyList()
    }

    /**
     * the fields marked 'ref' in the tuples that a property of type [propertyType] holds, as paths after the property name:
     * through collections (no step) and fields of nested tuples (a step each); named unions are not entered (DP40a)
     */
    fun markedFieldPaths(propertyType: TypeInstance): List<List<String>> = when {
        propertyType is TupleTypeInstance -> propertyType.typeArguments.flatMap { f ->
            when {
                f.isReference -> listOf(listOf(f.name.value))
                else -> markedFieldPaths(f.type).map { listOf(f.name.value) + it }
            }
        }

        propertyType.resolvedDefinitionOrNull?.let { it == StdLibDefault.List || it == StdLibDefault.ListSeparated || it == StdLibDefault.Set || it == StdLibDefault.OrderedSet || it == StdLibDefault.Bag } == true ->
            propertyType.typeArguments.firstOrNull()?.let { markedFieldPaths(it.type) } ?: emptyList()

        else -> emptyList()
    }

    /** a place where a name is given to a marked tuple field: in an object of [ownerType], at [path] ('link.dest') */
    class NamedField(val ownerType: TypeDefinition, val path: String, val location: InputLocation?, val where: String)

    fun pathString(propertyName: String, fieldPath: List<String>): String = (listOf(propertyName) + fieldPath).joinToString(".")
}
