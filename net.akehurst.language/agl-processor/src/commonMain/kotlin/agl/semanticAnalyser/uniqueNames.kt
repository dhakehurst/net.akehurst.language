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

package net.akehurst.language.agl.semanticAnalyser

import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.Domain
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.ram.IssueHolder

/*
 * Uniqueness of names in keyed lists is checked by the semantic analysers, not by the syntax analysers
 * (2_architecture/keyed-collections.md KL7), so an ASM made in another way (e.g. by a transform or a builder) is checked too.
 * A duplicate stays in the list; the find functions return the first element with the name.
 */

/** every element of this list whose key an earlier element already has, in order */
internal fun <T, K> List<T>.laterDuplicateList(key: (T) -> K): List<T> {
    val seen = mutableSetOf<K>()
    return this.filter { seen.add(key(it)).not() }
}

/**
 * the location of [element], an element of [list]: elements that are equal share one entry of the location map (see [LocationMap.getAll]),
 * so the location is that of the same occurrence
 */
internal fun LocationMap.locationOfElement(element: Any, list: List<Any?>): InputLocation? {
    val occurrence = list.take(list.indexOfFirst { it === element }.coerceAtLeast(0)).count { it == element }
    return getAll(element).getOrNull(occurrence) ?: get(element)
}

/**
 * reports an error for each definition ([what] names its kind in the message) of a namespace of this domain whose name an earlier definition of the same namespace already has,
 * at the location of that definition, else of its namespace; [definition] gives the code and hint of the DSL
 */
internal fun Domain<*, *>.reportDuplicateDefinitionName(issues: IssueHolder, locationMap: LocationMap?, what: String = "definition", definition: LanguageIssueDefinition? = null) {
    this.namespace.forEach { ns ->
        ns.definition.laterDuplicateList { it.name }.forEach { def ->
            issues.error(
                locationMap?.locationOfElement(def, ns.definition) ?: locationMap?.get(ns), definition?.code,
                "Namespace '${ns.qualifiedName.value}' already contains a $what named '${def.name.value}'", definition?.hint
            )
        }
    }
}
