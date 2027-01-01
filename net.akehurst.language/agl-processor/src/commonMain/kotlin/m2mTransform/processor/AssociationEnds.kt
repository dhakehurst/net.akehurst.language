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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.TypeInstance

/**
 * #93 (David 30 Dec 2026): m2m templates may name the ends of associations that own them ('association { end owned ... }'),
 * as well as the properties of a type. The value of such an end is a link, held outside the objects (the accessor-mutator keeps it).
 */
internal object AssociationEnds {

    /**
     * the properties owned by an association of the namespace of the type of [t] (or of one of its supertypes) whose owner is that type or a supertype,
     * resolved as properties of [t]
     */
    fun ownedBy(t: TypeInstance): List<PropertyDeclarationResolved> {
        val def = t.resolvedDefinitionOrNull ?: return emptyList()
        val defs = listOf(def) + def.allSuperTypes.mapNotNull { it.resolvedDefinitionOrNull }
        return defs.map { it.namespace }.distinct()
            .flatMap { it.association }
            .flatMap { it.ownedProperty }
            .filter { p -> defs.any { it === p.owner } }
            .distinctBy { it.name }
            .map { it.resolved(emptyMap()) }
    }

    /** the name of the opposite end of the association end [property] of the type of [t] (or of a supertype), null if it is not an association end */
    fun oppositeOf(t: TypeInstance, property: String): String? {
        val def = t.resolvedDefinitionOrNull ?: return null
        val defs = listOf(def) + def.allSuperTypes.mapNotNull { it.resolvedDefinitionOrNull }
        return defs.map { it.namespace }.distinct().flatMap { it.association }.firstNotNullOfOrNull { a ->
            val mine = a.property.firstOrNull { p -> p.name.value == property && defs.any { it === p.owner } }
            mine?.let { m -> a.property.firstOrNull { it !== m }?.name?.value }
        }
    }

    /** the properties of the type of [t] and the association ends it owns through associations */
    fun allProperty(t: TypeInstance): List<PropertyDeclarationResolved> {
        val own = t.allResolvedProperty
        return own + ownedBy(t).filter { a -> own.none { it.name == a.name } }
    }
}
