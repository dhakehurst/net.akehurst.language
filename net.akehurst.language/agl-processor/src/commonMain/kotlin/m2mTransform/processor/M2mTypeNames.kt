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

import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault

/**
 * How a type name written in transform [ruleSet] is resolved, the same way by the semantic analyser and the interpreter
 * (domain variable types, constructor expressions, 'is', 'as', enum literals and other type names in expressions, rule parameters and pivots).
 *
 * Looked up in [domains] (given in order of preference by the caller):
 *  - a qualified name: the type with that name, in the first of the domains that has it.
 *  - a simple name: domain by domain, the types of that name in the namespaces of the domain named by the 'import-types' of the transform;
 *    else, domain by domain, those of all namespaces of the domain except 'std'; else the 'std' type.
 *    (So in an expression of a domain, a type of that domain comes first, as before; two namespaces of one domain with the name are ambiguous.)
 *
 * More than one candidate is ambiguous: the semantic analyser reports it (M2M-048) and asks for the qualified name.
 * Object templates are not resolved here: their simple names are seen from the namespace of the domain variable's type (432d04e1).
 */
class M2mTypeNames(val ruleSet: M2mTransformRuleSet) {

    private val _imports: List<QualifiedName> = ruleSet.importTypes.map { it.asQualifiedName }.distinct()
    private val _cache = mutableMapOf<Pair<PossiblyQualifiedName, List<TypesDomain>>, List<TypeDefinition>>()

    /** the types [name] can mean in [domains]: none = not found, more than one = ambiguous */
    fun candidates(name: PossiblyQualifiedName, domains: List<TypesDomain>): List<TypeDefinition> =
        _cache.getOrPut(Pair(name, domains)) { find(name, domains) }

    /** the type [name] means in [domains]; when ambiguous, the first candidate (the semantic analyser has reported it) */
    fun lookup(name: PossiblyQualifiedName, domains: List<TypesDomain>): TypeDefinition? = candidates(name, domains).firstOrNull()

    private fun find(name: PossiblyQualifiedName, domains: List<TypesDomain>): List<TypeDefinition> = when (name) {
        is QualifiedName -> listOfNotNull(domains.firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) })
        is SimpleName -> findSimple(name, domains)
    }

    private fun findSimple(name: SimpleName, domains: List<TypesDomain>): List<TypeDefinition> {
        val stdQn = StdLibDefault.qualifiedName
        for (d in domains) {
            val imported = _imports.mapNotNull { qn -> d.findNamespaceOrNull(qn)?.findOwnedTypeOrNull(name) }.distinct()
            if (imported.isNotEmpty()) return imported
        }
        for (d in domains) {
            val inDomain = d.namespace.filter { it.qualifiedName != stdQn }.mapNotNull { it.findOwnedTypeOrNull(name) }.distinct()
            if (inDomain.isNotEmpty()) return inDomain
        }
        return listOfNotNull(domains.firstNotNullOfOrNull { it.findNamespaceOrNull(stdQn)?.findOwnedTypeOrNull(name) } ?: StdLibDefault.findOwnedTypeOrNull(name))
    }
}
