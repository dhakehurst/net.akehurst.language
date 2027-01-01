/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.agl.processor

import net.akehurst.language.api.processor.LanguageObject
import net.akehurst.language.asmTransform.processor.AsmTransform
import net.akehurst.language.completion.processor.AglCompletion
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.format.processor.AglFormat
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTest
import net.akehurst.language.types.processor.AglTypes
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The built-in transforms are built with createTypes = false: building one must not add a namespace to the
 * language object's types domain, else its types no longer match its types string, depending on which
 * test happened to build the transform first.
 */
class test_LanguageObject_asmTransformAddsNoTypes {

    private fun check(lo: LanguageObject<*, *>) {
        val before = lo.typesDomain.namespace.map { it.qualifiedName }
        lo.asmTransformDomain // builds it if not yet built
        val ruleSetNames = lo.asmTransformDomain.allDefinitions.map { it.qualifiedName }
        val added = lo.typesDomain.namespace.map { it.qualifiedName } - before.toSet()
        assertTrue(added.isEmpty(), "namespaces added: $added")
        val emptyRuleSetNamespaces = ruleSetNames.filter { qn -> lo.typesDomain.findNamespaceOrNull(qn)?.definition?.isEmpty() == true }
        assertTrue(emptyRuleSetNamespaces.isEmpty(), "empty namespaces named after a rule set: $emptyRuleSetNamespaces")
    }

    @Test
    fun AglExpressions() = check(AglExpressions)

    @Test
    fun AglGrammar() = check(AglGrammar)

    @Test
    fun AglTypes() = check(AglTypes)

    @Test
    fun AglFormat() = check(AglFormat)

    @Test
    fun AglCompletion() = check(AglCompletion)

    @Test
    fun AsmTransform() = check(AsmTransform)

    @Test
    fun M2mTransform() = check(M2mTransform)

    @Test
    fun M2mTransformTest() = check(M2mTransformTest)
}
