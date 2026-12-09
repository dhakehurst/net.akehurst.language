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


package net.akehurst.language.asmTransform.processor

import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.reference.asm.findCrossReferenceTypeOrNull
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault

/**
 * EP49 (David 2026-12-09): the type named in a rule of [ruleSet] ('T()', 'as T', 'is T', '{ T -> ... }', type arguments),
 * the same when the rules are checked and when they are evaluated, null if not found.
 * A qualified name names the type directly. A simple name is looked up (as in the references DSL)
 *   1. in the types namespace of the grammar (the types of the rules),
 *   2. in the namespaces it imports, of extended or embedded grammars,
 *   3. in the namespaces of the rule set's 'import-types', in the order written,
 *   4. in std.
 */
fun TypesDomain.findAsmTransformTypeOrNull(ruleSet: AsmTransformRuleSet, name: PossiblyQualifiedName): TypeDefinition? {
    val grammarTypes = this.findNamespaceOrNull(ruleSet.qualifiedName)
    val imported = ruleSet.importTypes.mapNotNull { this.findNamespaceOrNull(it.asQualifiedName) } +
            listOfNotNull(this.findNamespaceOrNull(StdLibDefault.qualifiedName))
    return this.findCrossReferenceTypeOrNull(grammarTypes, imported.distinct(), name)
}
