/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * identity design v5.1 rule 7 (duplicates, read off the identity index of the domain, Part D), rule 8 (shared) and rule 10 (iii):
 * two different objects with equal qualified identities are an ERROR (REF-077) at the end of the step, only the outermost pair is reported,
 * and it replaces REF-032 (a name twice in one scope) for types that have an identity.
 */
class test_IdentityDuplicates {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = pkg* ;
                pkg = 'pkg' ID '{' member* '}' ;
                member = cls | note ;
                cls = 'class' ID ;
                note = 'note' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        fun processor(body: String): LanguageProcessor<Asm, SentenceContext> =
            Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = CrossReferenceString("namespace test\nreferences Test {\n$body\n}")).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }

        fun process(p: LanguageProcessor<Asm, SentenceContext>, sentence: String, context: SentenceContext = contextAsmSimple(), sentenceId: String? = null): ProcessResult<Asm> {
            val result = p.process(sentence, Agl.options {
                parse { if (null != sentenceId) sentenceIdentity { sentenceId } }
                semanticAnalysis { sentenceContext(context) }
            })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            return result
        }

        fun codes(result: ProcessResult<Asm>): List<String> = result.allIssues.errors.map { it.code?.value ?: it.message }
    }

    @Test
    fun two_classes_of_one_name_in_one_package__duplicates_not_REF_032() {
        val p = processor("identify Pkg by id\nidentify Cls by id")
        val result = process(p, "pkg p { class A class A }")
        assertEquals(listOf("REF-077"), codes(result), result.allIssues.toString())
        assertTrue(result.allIssues.errors.all { it.message.contains("'p::A'") }, result.allIssues.toString())
    }

    @Test
    fun two_classes_of_one_name_in_two_packages_with_identity__no_duplicates() {
        val p = processor("identify Pkg by id\nidentify Cls by id")
        val result = process(p, "pkg p { class A } pkg q { class A }")
        assertEquals(emptyList(), codes(result))
    }

    @Test
    fun owner_without_identity_does_not_count__duplicates_in_the_domain() {
        // Pkg has no identity and no declared scope: the classes are unique in the whole domain (rule 6)
        val p = processor("identify Cls by id")
        val result = process(p, "pkg p { class A } pkg q { class A }")
        assertEquals(listOf("REF-077"), codes(result), result.allIssues.toString())
    }

    @Test
    fun only_the_outermost_pair_is_reported() {
        val p = processor("identify Pkg by id\nidentify Cls by id")
        val result = process(p, "pkg p { class A } pkg p { class A }")
        assertEquals(listOf("REF-077"), codes(result), result.allIssues.toString())
        assertTrue(result.allIssues.errors.all { it.message.contains("'test.Test.Pkg'") || it.message.contains("'Pkg'") }, result.allIssues.toString())
    }

    @Test
    fun shared_parts_are_not_duplicates() {
        val p = processor("identify shared Pkg by id\nidentify Cls by id")
        val result = process(p, "pkg p { class A } pkg p { class B }")
        assertEquals(emptyList(), codes(result), result.allIssues.toString())
    }

    @Test
    fun equal_children_of_shared_parts_are_duplicates() {
        val p = processor("identify shared Pkg by id\nidentify Cls by id")
        val result = process(p, "pkg p { class A } pkg p { class A }")
        assertEquals(listOf("REF-077"), codes(result), result.allIssues.toString())
        assertTrue(result.allIssues.errors.all { it.message.contains("'p::A'") }, result.allIssues.toString())
    }

    @Test
    fun a_type_without_identity_keeps_REF_032() {
        // Note has only a 'refer-to' line (a lookup name, no identity): two of one name in one scope stay REF-032
        val p = processor("identify Pkg by id\nrefer-to Note by id")
        val result = process(p, "pkg p { note n note n }")
        assertEquals(listOf("REF-032"), codes(result), result.allIssues.toString())
    }

    @Test
    fun globally_identified__duplicates_across_sentences_of_one_context() {
        val p = processor("globally-identify Pkg by List(id)")
        val context = contextAsmSimple()
        val r1 = process(p, "pkg p { }", context, "s1")
        assertEquals(emptyList(), codes(r1))
        val r2 = process(p, "pkg p { }", context, "s2")
        assertEquals(listOf("REF-077"), codes(r2), r2.allIssues.toString())
    }

    @Test
    fun parsing_a_sentence_again_replaces_its_index_entries() {
        val p = processor("globally-identify Pkg by List(id)")
        val context = contextAsmSimple()
        process(p, "pkg p { }", context, "s1")
        // s1 parsed again: its old objects leave the index, so the new 'p' is not a duplicate of the old one
        val again = process(p, "pkg p { }", context, "s1")
        assertEquals(emptyList(), codes(again), again.allIssues.toString())
        val r2 = process(p, "pkg q { }", context, "s2")
        assertEquals(emptyList(), codes(r2), r2.allIssues.toString())
    }
}
