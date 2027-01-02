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
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reference DSL: the entry of a scope item ('identify T by e entry x'), 'refers-to entry T' and 'import ... entry'.
 * Here a 'member' wraps a named 'def': the def is found by its name, the member is the entry of that name.
 */
class test_ReferenceResolverSimple_entry {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = member | alias | pick | entryImport | use ;
                member = 'member' def ;
                def = 'def' ID '{' item* '}' ;
                alias = 'alias' ID 'for' qname ;
                pick = 'pick' qname ;
                entryImport = 'import' 'entry' qname ;
                use = 'use' ID ':' qname ;
                qname = [ID / '::']+ ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    refer-to Def by id entry ${'$'}container
                    refer-to Alias by id alias-for qname
                    identify Use by id

                    scope Def {
                        import forall item of-type EntryImport entry qname
                    }

                    in Alias { property qname refers-to Def }
                    in Pick { property qname refers-to entry Member | Alias }
                    in EntryImport { property qname refers-to entry Member }
                    in Use { property qname refers-to Def }
                }
            """.trimIndent()
        )
        val processorResult = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr)
        val processor = processorResult.let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        /** the targets of the resolved references, as their type names */
        fun test(sentence: String, expectedErrors: List<String> = emptyList()): List<String> {
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            assertEquals(expectedErrors, result.allIssues.errors.map { it.message })
            return result.semanticAnalysis?.resolvedReferences?.map { it.target.toString().substringBefore("[") } ?: emptyList()
        }
    }

    @Test
    fun reference_dsl_asString_parses_again() {
        val asString = processor.crossReferenceDomain.asString()
        assertTrue(asString.contains("refer-to Def by id entry \$container"), asString)
        assertTrue(asString.contains("refers-to entry Member | Alias"), asString)
        assertTrue(asString.contains("import forall item of-type EntryImport entry qname"), asString)
        val again = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = CrossReferenceString(asString))
        assertTrue(again.issues.errors.isEmpty(), "$asString\n${again.issues}")
        assertEquals(asString, again.processor!!.crossReferenceDomain.asString())
    }

    @Test
    fun refers_to__gives_the_element() {
        assertEquals(listOf(":Def"), test("member def A { } use u : A"))
    }

    @Test
    fun refers_to_entry__gives_the_entry() {
        assertEquals(listOf(":Member"), test("member def A { } pick A"))
    }

    @Test
    fun refers_to_entry__qualified_name() {
        assertEquals(listOf(":Member"), test("member def P { member def X { } } pick P::X"))
    }

    @Test
    fun refers_to_entry__an_alias_is_its_own_entry() {
        // the alias resolves to the def, but its entry is the alias itself
        val targets = test("member def A { } alias B for A pick B")
        assertEquals(listOf(":Def", ":Alias"), targets)
    }

    @Test
    fun refers_to_entry__entry_of_a_wrong_type__not_resolved() {
        // 'import entry' refers to the entry of a Member only, the entry of an alias is the Alias
        test(
            "member def A { } alias B for A member def Q { import entry B }",
            listOf("Reference 'B' not resolved, to type(s) [Member] in scope '/Q'")
        )
    }

    @Test
    fun import_entry__the_items_of_the_entry_are_visible() {
        val targets = test("member def P { member def X { } } member def Q { import entry P::X use u : X }")
        assertEquals(listOf(":Member", ":Def"), targets)
    }

    @Test
    fun import_entry__other_items_are_not_visible() {
        test(
            "member def P { member def X { } member def Y { } } member def Q { import entry P::X use u : Y }",
            listOf("Reference 'Y' not resolved, to type(s) [Def] in scope '/Q'")
        )
    }

    @Test
    fun no_import__not_found() {
        test(
            "member def P { member def X { } } member def Q { use u : X }",
            listOf("Reference 'X' not resolved, to type(s) [Def] in scope '/Q'")
        )
    }

    @Test
    fun entry_for_a_type_looked_up_by_identity_index__error() {
        val refs = CrossReferenceString(
            """
            namespace test
                references Test {
                    globally-identify Def by List(id)
                    in Pick { property qname refers-to entry Def }
                }
            """.trimIndent()
        )
        val errors = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(processor.typesDomain), refs).allIssues.errors.map { it.message }
        assertTrue(errors.any { it.contains("'refers-to entry' finds the entry of a scope item, but the referred type(s) are looked up through the identity index") }, errors.toString())
    }

    @Test
    fun entry_with_unknown_property__error() {
        val refs = CrossReferenceString(
            """
            namespace test
                references Test {
                    refer-to Def by id entry notAProperty
                }
            """.trimIndent()
        )
        val errors = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(processor.typesDomain), refs).allIssues.errors.map { it.message }
        assertTrue(errors.any { it.contains("entry of 'Def'") }, errors.toString())
    }
}
