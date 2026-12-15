/**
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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 'globally identify T by e' (GI1-GI6, David 15 Dec 2026): the identity (semanticQualifiedPath) of an element of type T is the value of 'e' (a List<String>),
 * instead of the identity deduced from the scopes. Name lookup (the scopes) does not change.
 */
class test_SemanticAnalyserSimple_globalIdentity {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = element* ;
                element = package | def | use ;
                package = 'package' ID '{' element* '}' ;
                def = 'def' ID 'global' qname ;
                use = 'use' ID ':' ref ;
                ref = [ID / '::']+ ;
                qname = [ID / '.']+ ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        fun referenceStr(globalLine: String) = CrossReferenceString(
            """
            namespace test.Test
                $globalLine
                identify Package by id
                identify Def by id
                identify Use by id
                scope Package { }
                references {
                    in Use { property ref refers-to Def }
                }
            """.trimIndent()
        )

        const val DEFAULT_LINE = "globally identify Def by qname"

        fun process(sentence: String, globalLine: String = DEFAULT_LINE): ProcessResult<Asm> {
            val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(globalLine)).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result
        }

        fun elements(result: ProcessResult<Asm>): List<AsmStructure> {
            val list = mutableListOf<AsmStructure>()
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        list.add(v); v.children.forEach { walk(it) }
                    }

                    is Collection<*> -> v.forEach { walk(it) }
                    else -> Unit
                }
            }
            result.asm!!.root.forEach { walk(it) }
            return list
        }

        /** the identity of each element of type 'typeName', in sentence order */
        fun identities(result: ProcessResult<Asm>, typeName: String): List<String?> =
            elements(result).filter { it.qualifiedTypeName.last.value == typeName }.map { it.semanticQualifiedPath?.joinToString("/") }

        fun definitionErrors(references: String): List<String> {
            val p = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr).processor!!
            val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(p.typesDomain), CrossReferenceString(references.trimIndent()))
            return res.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun declared_identity_replaces_the_deduced_one() {
        val result = process("package P { def d global x.y.z }")
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals(listOf("x/y/z"), identities(result, "Def"))
        // a type without 'globally identify' keeps the deduced identity
        assertEquals(listOf("P"), identities(result, "Package"))
    }

    @Test
    fun without_globally_identify_the_identity_is_deduced() {
        val result = process("package P { def d global x.y.z }", globalLine = "")
        assertEquals(emptyList(), result.allIssues.errors.map { it.message })
        assertEquals(listOf("P/d"), identities(result, "Def"))
    }

    @Test
    fun name_lookup_is_unchanged() {
        // GI1 (a): the element is still found by its names in the scopes, not by its declared identity
        val ok = process("package P { def d global x.y.z } use u : P::d")
        assertEquals(emptyList(), ok.allIssues.errors.map { it.message })
        val e = process("package P { def d global x.y.z } use u : x::y::z").allIssues.errors.map { it.message }
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].startsWith("Reference 'x.y.z' not resolved"), e.toString())
    }

    @Test
    fun reprocessing_with_a_declared_identity_still_resolves() {
        // the scope path (not the identity) is used to find an element in the scopes, also when the sentence is processed again
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(DEFAULT_LINE)).processor!!
        val context = contextAsmSimple()
        val options = Agl.options<Asm, net.akehurst.language.api.semanticAnalyser.SentenceContext> { semanticAnalysis { sentenceContext(context) } }
        val sentence = "package P { package Q { def d global a } use u : Q::d }"
        val r1 = processor.process(sentence, options)
        assertEquals(emptyList(), r1.allIssues.errors.map { it.message })
        val r2 = processor.process(sentence, options)
        assertEquals(emptyList(), r2.allIssues.errors.map { it.message })
        assertEquals(listOf("a"), identities(r2, "Def"))
    }

    @Test
    fun no_value__error_and_deduced_identity_kept() {
        // GI5
        val result = process("package P { def d global x }", globalLine = "globally identify Def by qname.filter({ s -> s != 'x' })")
        val e = result.allIssues.errors.map { it.message }
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("gives no global identity"), e.toString())
        assertEquals(listOf("P/d"), identities(result, "Def"))
    }

    @Test
    fun duplicate_declared_identities__error() {
        // GI6
        val e = process("def a global x.y def b global x.y def c global z").allIssues.errors.map { it.message }
        assertEquals(2, e.size, e.toString())
        assertTrue(e.all { it.startsWith("The global identity 'x/y'") }, e.toString())
    }

    @Test
    fun declared_identity_same_as_a_deduced_identity__error() {
        // GI6: declared and deduced identities are compared together
        val e = process("package P { } def d global P").allIssues.errors.map { it.message }
        assertEquals(2, e.size, e.toString())
        assertTrue(e.all { it.startsWith("The global identity 'P'") }, e.toString())
    }

    @Test
    fun definition__expression_must_be_a_List_of_String() {
        // GI3
        val e = definitionErrors(
            """
            namespace test.Test
                globally identify Def by id
            """
        )
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("it must be a List<String>"), e.toString())
        assertEquals(emptyList(), definitionErrors(
            """
            namespace test.Test
                globally identify Def by List(id)
            """
        ))
    }

    @Test
    fun definition__type_not_found() {
        val e = definitionErrors(
            """
            namespace test.Test
                globally identify Unknown by List('a')
            """
        )
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("Type to globally identify 'Unknown' not found"), e.toString())
    }

    @Test
    fun definition__property_not_found() {
        val e = definitionErrors(
            """
            namespace test.Test
                globally identify Def by nope
            """
        )
        assertTrue(e.isNotEmpty() && e.all { it.contains("globally identify Def") }, e.toString())
    }

    @Test
    fun definition__one_per_type() {
        val e = definitionErrors(
            """
            namespace test.Test
                globally identify Def by qname
                globally identify Def by List(id)
            """
        )
        assertEquals(1, e.size, e.toString())
        assertTrue(e[0].contains("more than one 'globally identify Def'"), e.toString())
    }

    @Test
    fun asString_round_trip() {
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(DEFAULT_LINE)).processor!!
        val str = processor.crossReferenceDomain.asString()
        assertTrue(str.contains("globally identify Def by qname"), str)
        val again = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = CrossReferenceString(str))
        assertTrue(again.issues.errors.isEmpty(), "$str\n${again.issues}")
        assertEquals(str, again.processor!!.crossReferenceDomain.asString())
    }
}
