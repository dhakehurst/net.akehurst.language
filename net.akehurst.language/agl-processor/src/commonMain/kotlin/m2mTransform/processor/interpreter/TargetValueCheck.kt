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

package net.akehurst.language.agl.m2mTransform.processor.interpreter

import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.processor.M2mTransformIssues
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault

/**
 * The target of a model-to-model transform must not hold objects of the source domains (D13):
 * a value given to a target constructor or property, or put into a target collection, must not be (or contain) an object
 * whose type is declared in a source TypesDomain and not in the target TypesDomain.
 * std types are never source types. If the source and target are the same TypesDomain nothing is reported.
 */
object TargetValueTypes {

    /** the source domain declaring [td], or null if [td] is a std type, is in [target], or is in no source domain */
    fun sourceDomainDeclaring(td: TypeDefinition, target: TypesDomain, sources: List<TypesDomain>): TypesDomain? = when {
        td.namespace.qualifiedName == StdLibDefault.qualifiedName -> null
        null != target.findTypeByQualifiedNameOrNull(td.qualifiedName) -> null
        else -> sources.firstOrNull { it !== target && null != it.findTypeByQualifiedNameOrNull(td.qualifiedName) }
    }

    /** the first type in [type], or in its type arguments (e.g. the element type of a collection), that is a source type */
    fun firstSourceTypeIn(type: TypeInstance, target: TypesDomain, sources: List<TypesDomain>): Pair<TypeDefinition, TypesDomain>? {
        val td = type.resolvedDefinitionOrNull ?: return null
        sourceDomainDeclaring(td, target, sources)?.let { return Pair(td, it) }
        return type.typeArguments.firstNotNullOfOrNull { firstSourceTypeIn(it.type, target, sources) }
    }
}

/**
 * Checks, at run time, the values put into target objects (D13), reporting an error for each value that is,
 * or is a collection holding, an object of a source domain type.
 * The answer is cached per type, so a check costs a map lookup per value (and per element of a collection value).
 */
class TargetValueCheck(
    val target: TypesDomain,
    val sources: List<TypesDomain>,
    val issues: IssueHolder
) {
    // the answer per type, found by identity: a transform uses few types, and hashing a TypeDefinition (its qualified name) costs more
    private val _checkedTypes = ArrayList<TypeDefinition>()
    private val _sourceDomains = ArrayList<TypesDomain?>()

    private fun sourceDomainOf(td: TypeDefinition): TypesDomain? {
        for (i in _checkedTypes.indices) {
            if (_checkedTypes[i] === td) return _sourceDomains[i]
        }
        val sd = TargetValueTypes.sourceDomainDeclaring(td, target, sources)
        _checkedTypes.add(td)
        _sourceDomains.add(sd)
        return sd
    }

    /** the first object in [value] (itself, or an element of it if it is a collection) whose type is a source type */
    private fun firstSourceObjectIn(value: TypedObject): Pair<TypeDefinition, TypesDomain>? {
        if (value.isNothing) return null
        val td = value.type.resolvedDefinitionOrNull ?: return null
        sourceDomainOf(td)?.let { return Pair(td, it) }
        if (value.type.isCollection) {
            var found: Pair<TypeDefinition, TypesDomain>? = null
            value.forEachIndexed { _, el -> if (null == found) found = firstSourceObjectIn(el) }
            return found
        }
        return null
    }

    /**
     * reports an error if [value] is, or holds, an object of a source domain type.
     * [what] says where the value goes, e.g. "property 'p' of 'T'", [valueText] is the expression (or variable) that gave it
     */
    fun check(value: TypedObject, valueText: (() -> String)?, what: () -> String) {
        val found = firstSourceObjectIn(value) ?: return
        val (td, domain) = found
        val from = valueText?.let { "The value of '${it()}'" } ?: "The value"
        issues.error(
            null, M2mTransformIssues.M2M_013_SOURCE_OBJECT_IN_TARGET,
            "$from for ${what()} is, or holds, an object of type '${td.qualifiedName.value}' of source domain '${domain.name.value}'; " +
                    "a target object must not hold source objects"
        )
    }
}
