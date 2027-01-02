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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reference DSL: 'identify T by e in-scope p'. An element names its owner (it is not contained in it):
 * it is added to the scope named by the name path 'p' instead of the scope it is in.
 * The owner may be in the same sentence (before or after) or in another sentence of the context.
 */
class test_ReferenceResolverSimple_inScope {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = statement* ;
                statement = def | port | part | connect ;
                def = 'def' ID ;
                port = 'port' ID 'of' owner ;
                part = 'part' ID ':' type 'in' owner ;
                connect = 'connect' partRef '.' portRef 'in' owner ;
                owner = [ID / '::']+ ;
                type = [ID / '::']+ ;
                partRef = [ID / '::']+ ;
                portRef = [ID / '::']+ ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    refer-to Port by id in-scope &owner.reference
                    refer-to Part by id in-scope &owner.reference

                    scope Def { }

                    in Port { property owner refers-to Def }
                    in Part {
                        property owner refers-to Def
                        property type refers-to Def
                    }
                    in Connect {
                        property owner refers-to Def
                        property partRef refers-to Part from owner
                        property portRef refers-to Port from partRef.type
                    }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun process(sentence: String, context: SentenceContext, id: String) =
            processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })

        /** processes each sentence (a sentence of its own, in order) in one context, returns the error messages of each */
        fun test(vararg sentences: String): List<List<String>> = testGoal(null, *sentences)

        /** as test, each sentence parsed from goal rule 'goal' (default: the first rule) */
        fun testGoal(goal: String?, vararg sentences: String): List<List<String>> {
            val context = contextAsmSimple()
            return sentences.mapIndexed { i, s ->
                val result = when (goal) {
                    null -> process(s, context, "s$i")
                    else -> processor.process(s, Agl.options { parse { goalRuleName(goal); sentenceIdentity { "s$i" } }; semanticAnalysis { sentenceContext(context) } })
                }
                assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
                result.allIssues.errors.map { it.message }
            }
        }

        fun referenceErrors(refs: String): List<String> {
            val res = Agl.registry.agl.crossReference.processor!!.process(refs, Agl.options { semanticAnalysis { sentenceContext(contextFromTypesDomain(processor.typesDomain)) } })
            return res.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun reference_dsl_asString_parses_again() {
        val asString = processor.crossReferenceDomain.asString()
        assertTrue(asString.contains("refer-to Port by id in-scope &owner.reference"), asString)
        val again = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = CrossReferenceString(asString))
        assertTrue(again.issues.errors.isEmpty(), "$asString\n${again.issues}")
        assertEquals(asString, again.processor!!.crossReferenceDomain.asString())
    }

    @Test
    fun same_name_in_two_owners__not_a_duplicate() = assertEquals(
        listOf(emptyList<String>()),
        test("def A def B port p of A port p of B")
    )

    @Test
    fun same_name_in_one_owner__duplicate() = assertEquals(
        listOf(listOf("'p' with type 'test.Test.Port' already exists in scope /A")),
        test("def A port p of A port p of A")
    )

    @Test
    fun chain_through_part_to_port_of_its_type() = assertEquals(
        listOf(emptyList<String>()),
        test("def Heater def Machine port power of Heater port power of Machine part h : Heater in Machine connect h . power in Machine")
    )

    @Test
    fun port_not_of_the_parts_type__not_resolved() = assertEquals(
        listOf(listOf("Reference 'water' not resolved, to type(s) [Port] in scope '/'")),
        test("def Heater def Machine port water of Machine part h : Heater in Machine connect h . water in Machine")
    )

    @Test
    fun part_of_another_owner__not_resolved() = assertEquals(
        listOf(listOf("Reference 'h' not resolved, to type(s) [Part] in scope '/'", "In 'from partRef.type', the result is not an element")),
        test("def Heater def Machine def Other port power of Heater part h : Heater in Other connect h . power in Machine")
    )

    @Test
    fun owner_after_the_element__in_its_scope() = assertEquals(
        listOf(emptyList<String>()),
        test("port power of Heater part h : Heater in Machine connect h . power in Machine def Heater def Machine")
    )

    @Test
    fun across_sentences() = assertEquals(
        listOf(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList<String>()),
        test("def Heater", "def Machine", "port power of Heater", "port power of Machine", "part h : Heater in Machine", "connect h . power in Machine")
    )

    @Test
    fun across_sentences__each_sentence_one_statement() = assertEquals(
        listOf(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList<String>()),
        testGoal("statement", "def Heater", "def Machine", "port power of Heater", "port power of Machine", "part h : Heater in Machine", "connect h . power in Machine")
    )

    @Test
    fun across_sentences__same_name_in_two_owners__not_a_duplicate() = assertEquals(
        listOf(emptyList(), emptyList(), emptyList<String>()),
        test("def A def B", "port p of A", "port p of B")
    )

    @Test
    fun across_sentences__wrong_port() = assertEquals(
        listOf(emptyList(), emptyList(), emptyList(), listOf("Reference 'other' not resolved, to type(s) [Port] in scope '/'")),
        test("def Heater def Machine", "port power of Heater", "part h : Heater in Machine", "connect h . other in Machine")
    )

    @Test
    fun in_scope_not_a_name_path__error() {
        val errs = referenceErrors(
            """
            namespace test
                references Test {
                    identify Def by id
                    refer-to Port by id in-scope 1
                }
            """.trimIndent()
        )
        assertEquals(listOf("In root scope, in-scope of 'Port', '1' has type 'std.Integer', it must be a String, a List<String> or a ReferenceKey (a name path)"), errs)
    }

    @Test
    fun in_scope_unknown_property__error() {
        val errs = referenceErrors(
            """
            namespace test
                references Test {
                    identify Def by id
                    refer-to Port by id in-scope nosuch
                }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].startsWith("In root scope, in-scope of 'Port', 'nosuch'"), errs.toString())
    }

    @Test
    fun in_scope_string__one_name() {
        val refs = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    refer-to Port by id in-scope owner
                    scope Def { }
                    in Connect {
                        property owner refers-to Def
                        property portRef refers-to Port from owner
                    }
                }
            """.trimIndent()
        )
        val p = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = refs).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
        val res = p.process("def A def B port p of A port p of B connect x . p in B", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertEquals(emptyList(), res.allIssues.errors.map { it.message })
    }

    @Test
    fun scope_created_by_in_scope__gets_the_type_of_its_owner_element() {
        val root = net.akehurst.language.scope.asm.ScopeSimple(null, net.akehurst.language.scope.asm.ScopeSimple.ROOT_ID, net.akehurst.language.base.api.QualifiedName("§root"))
        val a = root.createOrGetChildScope("A", net.akehurst.language.scope.api.SCOPE_FOR_TYPE_UNKNOWN)
        assertEquals(net.akehurst.language.scope.api.SCOPE_FOR_TYPE_UNKNOWN, a.forTypeName)
        val again = root.createOrGetChildScope("A", net.akehurst.language.base.api.QualifiedName("test.Test.Def"))
        assertTrue(a === again)
        assertEquals(net.akehurst.language.base.api.QualifiedName("test.Test.Def"), a.forTypeName)
        // a known type is not replaced
        root.createOrGetChildScope("A", net.akehurst.language.base.api.QualifiedName("test.Test.Other"))
        assertEquals(net.akehurst.language.base.api.QualifiedName("test.Test.Def"), a.forTypeName)
    }
}
