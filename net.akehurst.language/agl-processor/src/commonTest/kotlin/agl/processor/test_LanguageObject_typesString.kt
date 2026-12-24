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

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.contextAsmSimpleWithAsmPath
import net.akehurst.language.api.processor.LanguageObject
import net.akehurst.language.asmTransform.processor.AsmTransform
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.completion.processor.AglCompletion
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.format.processor.AglFormat
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTest
import net.akehurst.language.reference.processor.AglCrossReference
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.processor.AglTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The typesString of each agl language object is the original types definition;
 * the typesDomain is built in code as a generator would build it from that string.
 * Parsing the string (after the strings of the language objects whose types it uses) must give the namespaces of the built domain.
 */
class test_LanguageObject_typesString {

    private fun check(lo: LanguageObject<*, *>, vararg uses: LanguageObject<*, *>) {
        val str = (uses.map { it.typesString } + lo.typesString).filter { it.isNotBlank() }.joinToString("\n")
        val res = Agl.registry.agl.types.processor!!.process(
            str,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextAsmSimpleWithAsmPath())
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        res.asm!!.addNamespace(StdLibDefault)
        res.asm!!.resolveImports()
        // compare the namespaces of the built domain; the used strings may define more namespaces than the domain uses
        val qns = lo.typesDomain.namespace.map { it.qualifiedName }.filter { it.value != StdLibDefault.qualifiedName.value }
        val expected = qns.joinToString("\n") { lo.typesDomain.findNamespaceOrNull(it)!!.asString() }
        val actual = qns.joinToString("\n") { res.asm!!.findNamespaceOrNull(it)?.asString() ?: "<missing namespace ${it.value}>" }
        assertEquals(expected, actual)
    }

    @Test
    fun AglBase_typesString_EQ_typesDomain() = check(AglBase)

    @Test
    fun AglGrammar_typesString_EQ_typesDomain() = check(AglGrammar, AglBase)

    @Test
    fun AglExpressions_typesString_EQ_typesDomain() = check(AglExpressions, AglBase, AglGrammar, AglTypes)

    @Test
    fun AglTypes_typesString_EQ_typesDomain() = check(AglTypes, AglBase, AglGrammar)

    @Test
    fun AglStyle_typesString_EQ_typesDomain() = check(AglStyle, AglBase, AglGrammar, AglTypes)

    @Test
    fun AglCrossReference_typesString_EQ_typesDomain() = check(AglCrossReference, AglBase, AglGrammar, AglTypes, AglExpressions)

    @Test
    fun AglFormat_typesString_EQ_typesDomain() = check(AglFormat, AglBase, AglGrammar, AglTypes, AglExpressions)

    @Test
    fun AglCompletion_typesString_EQ_typesDomain() = check(AglCompletion, AglBase, AglGrammar, AglTypes, AglExpressions)

    @Test
    fun AsmTransform_typesString_EQ_typesDomain() = check(AsmTransform, AglBase, AglGrammar, AglTypes, AglExpressions)

    @Test
    fun M2mTransform_typesString_EQ_typesDomain() = check(M2mTransform, AglBase, AglGrammar, AglTypes, AglExpressions)

    @Test
    fun M2mTransformTest_typesString_EQ_typesDomain() = check(M2mTransformTest, AglBase, AglGrammar, AglTypes, AglExpressions, M2mTransform)
}
