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

package net.akehurst.language.format.processor

import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.formatter.api.FormatSet
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain

/**
 * The type named [name] in a rule (or parameter) of the format set [set]:
 * a simple name is looked up first in the namespaces the format's namespace imports (in the order of the imports),
 * so that a type of that name in another namespace is not taken by mistake; otherwise (a qualified name, or a type in a
 * namespace that is not imported) the first type of that name in [typesDomains].
 */
internal fun formatTypeOrNull(typesDomains: List<TypesDomain>, set: FormatSet, name: PossiblyQualifiedName): TypeDefinition? {
    if (name is SimpleName) {
        set.namespace.import.forEach { imp ->
            typesDomains.forEach { td ->
                td.findNamespaceOrNull(imp.asQualifiedName)?.findOwnedTypeOrNull(name)?.let { return it }
            }
        }
    }
    return typesDomains.firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) }
}
