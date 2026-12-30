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

package net.akehurst.language.types.asm

import net.akehurst.language.types.api.MethodDefinition
import net.akehurst.language.types.api.MethodDefinitionResolved
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance

/**
 * DP32.10a (David 29 Dec 2026): only a method declaration that redefines nothing (a first declaration) gives a default; a redefinition inherits it.
 * The declarations whose parameter [index] gives the default that a call of this method takes when it leaves that parameter out:
 * this declaration if it gives one, otherwise the first declaration above it on each supertype path (one for a diamond, several only
 * where W12 reports the type). Empty if the parameter has no default. A resolved view is followed to the declaration it was made from.
 */
fun MethodDefinition.firstDeclarationsOfDefault(index: Int): Set<MethodDefinition> {
    val visited = mutableSetOf<TypeDefinition>()
    fun of(m: MethodDefinition): Set<MethodDefinition> {
        val decl = (m as? MethodDefinitionResolved)?.original ?: m
        if (null != decl.parameters.getOrNull(index)?.defaultValue) return setOf(decl)
        fun above(td: TypeDefinition): Set<MethodDefinition> = td.supertypes.mapNotNull { it.resolvedDefinitionOrNull }.flatMap { sd ->
            when {
                visited.add(sd).not() -> emptySet()
                else -> sd.method.firstOrNull { it.name == decl.name && it.parameters.size == decl.parameters.size }?.let { of(it) } ?: above(sd)
            }
        }.toSet()
        return above(decl.owner)
    }
    return of(this)
}

/** DP32.10a: true if parameter [index] of this method may be left out, its own or an inherited first declaration gives it a default */
fun MethodDefinition.parameterHasDefault(index: Int): Boolean = firstDeclarationsOfDefault(index).isNotEmpty()

/**
 * DP32.10a: this type seen as its (direct or indirect) supertype [target], with the type arguments applied, once for each distinct view
 * (e.g. 'D : S<Integer>, S<String>' seen through each direct supertype); empty if [target] is not above it
 */
fun TypeInstance.viewsAsSupertype(target: TypeDefinition): Set<TypeInstance> = (this as? TypeInstanceAbstract)?.asSupertypes(target) ?: emptySet()
