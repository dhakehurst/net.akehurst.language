/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
 *
 */

package net.akehurst.language.agl.language.reference

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.issues.api.LanguageIssue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * References definitions that extend others (q29b): 'references Name : A, B { }', 'override', the flat form,
 * the target definition, and a definition extended from another registered language.
 */
class test_References_extends {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Refs {
                skip leaf WS = "\s+" ;
                unit = decl* ;
                decl = def | alias | use ;
                def = 'def' ID ;
                alias = 'alias' ID ;
                use = 'use' ref ;
                leaf ref = ID ;
                leaf ID = "[a-zA-Z]+" ;
            }
        """.trimIndent()

        fun processor(refs: String, target: String? = null): LanguageProcessor<Asm, SentenceContext> {
            val pr = Agl.processorFromStringSimple(
                GrammarString(grammarStr), referenceStr = CrossReferenceString(refs.trimIndent()),
                configurationBase = Agl.configuration(Agl.configurationSimple()) { targetCrossReferenceName(target) }
            )
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val proc = pr.processor!!
            proc.crossReferenceDomain
            return proc
        }

        fun definitionIssues(refs: String, target: String? = null): List<LanguageIssue> = processor(refs, target).allIssues.all.toList()
        fun codes(issues: List<LanguageIssue>) = issues.mapNotNull { it.code?.value }

        fun processErrors(proc: LanguageProcessor<Asm, SentenceContext>, sentence: String): List<String> =
            proc.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } }).allIssues.errors.map { it.message }
    }

    @Test
    fun extending_definition_has_the_lines_of_the_extended_one() {
        val proc = processor(
            """
            namespace test
                import test.Refs
                references Refs {
                    identify Def by id
                }
                references More : Refs {
                    in Use { property ref refers-to Def }
                }
            """
        )
        assertEquals(emptyList(), proc.allIssues.errors.map { it.message })
        assertEquals(emptyList(), processErrors(proc, "def a use a"))
        assertTrue(processErrors(proc, "def a use b").any { it.contains("'b' not resolved") })
    }

    @Test
    fun REF_083__line_with_an_inherited_key_not_marked_override() {
        val issues = definitionIssues(
            """
            namespace test
                import test.Refs
                references Refs { identify Def by id }
                references More : Refs { identify Def by List(id) }
            """
        )
        assertTrue(codes(issues).contains("REF-083"), issues.toString())
    }

    @Test
    fun override_replaces_the_inherited_line() {
        val issues = definitionIssues(
            """
            namespace test
                import test.Refs
                references Refs { identify Def by id }
                references More : Refs { override identify Def by List(id) }
            """
        )
        assertEquals(emptyList(), issues.filter { it.kind.name == "ERROR" }.map { it.message })
    }

    @Test
    fun REF_084__override_replaces_nothing() {
        val issues = definitionIssues(
            """
            namespace test
                import test.Refs
                references Refs { identify Def by id }
                references More : Refs { override identify Alias by id }
            """
        )
        assertTrue(codes(issues).contains("REF-084"), issues.toString())
    }

    @Test
    fun REF_085__two_extended_definitions_give_different_lines_for_one_key() {
        val refs = """
            namespace test
                import test.Refs
                references Refs { identify Def by id }
                references Other { identify Def by List(id) }
                references More : Refs, Other { %s }
            """
        assertTrue(codes(definitionIssues(refs.replace("%s", ""))).contains("REF-085"))
        assertEquals(emptyList(), codes(definitionIssues(refs.replace("%s", "override identify Def by id"))).filter { it == "REF-085" })
    }

    @Test
    fun REF_082__cycle() {
        val issues = definitionIssues(
            """
            namespace test
                import test.Refs
                references A : B { }
                references B : A { }
            """
        )
        assertTrue(codes(issues).contains("REF-082"), issues.toString())
    }

    @Test
    fun REF_080__extended_definition_not_found() {
        val issues = definitionIssues(
            """
            namespace test
                import test.Refs
                references More : Nope { }
            """
        )
        assertTrue(codes(issues).contains("REF-080"), issues.toString())
    }

    @Test
    fun REF_086__override_on_a_block() {
        val pr = Agl.processorFromStringSimple(
            GrammarString(grammarStr), referenceStr = CrossReferenceString(
                """
                namespace test
                    references Refs {
                        identify Def by id
                        override in Use { property ref refers-to Def }
                    }
                """.trimIndent()
            )
        )
        val issues = pr.issues.all.toList() + (pr.processor?.let { it.crossReferenceDomain; it.allIssues.all.toList() } ?: emptyList())
        assertTrue(codes(issues).contains("REF-086"), issues.toString())
    }

    @Test
    fun two_lines_with_one_key__reported_once_by_the_older_check_not_also_by_REF_092() {
        val issues = definitionIssues(
            """
            namespace test
                references Refs {
                    identify Def by id
                    identify Alias by id
                    in Use {
                        property ref refers-to Def
                        property ref refers-to Alias
                    }
                }
            """
        )
        assertTrue(codes(issues).contains("REF-015"), issues.toString())
        assertTrue(codes(issues).contains("REF-092").not(), issues.toString())
    }

    @Test
    fun REF_092__two_lines_with_one_key() {
        val issues = definitionIssues(
            """
            namespace test
                references Refs {
                    identify Def by id
                    identify Def by id
                }
            """
        )
        assertTrue(codes(issues).contains("REF-092"), issues.toString())
    }

    @Test
    fun several_definitions_extended_by_none__the_union_is_used() {
        val proc = processor(
            """
            namespace test
                import test.Refs
                references Refs { identify Def by id }
                references Other { in Use { property ref refers-to Def } }
            """
        )
        assertEquals(listOf("test.Refs", "test.Other"), proc.crossReferenceDomain.flatDefinition.map { it.qualifiedName.value })
        assertEquals(emptyList(), processErrors(proc, "def a use a"))
    }

    @Test
    fun target_named_in_the_configuration() {
        val refs = """
            namespace test
                import test.Refs
                references Refs { identify Def by id }
                references More : Refs { in Use { property ref refers-to Def } }
            """
        val proc = processor(refs, "test.Refs")
        assertEquals(listOf("test.Refs"), proc.crossReferenceDomain.flatDefinition.map { it.qualifiedName.value })
        assertTrue(codes(definitionIssues(refs, "test.Nope")).contains("REF-089"))
    }

    @Test
    fun extended_definition_of_a_registered_language__shared_with_its_types() {
        val baseGrammar = """
            namespace base
            grammar Base {
                skip leaf WS = "\s+" ;
                unit = def* ;
                def = 'def' ID ;
                leaf ID = "[a-zA-Z]+" ;
            }
        """.trimIndent()
        val baseRefs = """
            namespace base
                references Base { identify Def by id }
        """.trimIndent()
        val identity = LanguageIdentity("test.references.extends.Base")
        val baseDef = Agl.registry.findOrNull<Asm, SentenceContext>(identity) ?: Agl.registry.register(
            identity, null, false,
            Agl.configuration(Agl.configurationSimple()) {
                grammarString(GrammarString(baseGrammar))
                crossReferenceString(CrossReferenceString(baseRefs))
            }
        )
        val baseProc = baseDef.processor!!
        baseProc.crossReferenceDomain
        assertEquals(emptyList(), baseProc.allIssues.errors.map { it.message })

        val proc = processor(
            """
            namespace test
                import base.Base
                references Refs : base.Base {
                    // this grammar has a type 'Def' too, so the one of the base language is named by its qualified name
                    in Use { property ref refers-to base.Base.Def }
                }
            """
        )
        assertEquals(emptyList(), proc.allIssues.errors.map { it.message })
        // the types namespace of the base language is shared (the same object), not copied
        assertTrue(proc.typesDomain.findNamespaceOrNull(baseProc.typesDomain.findNamespaceOrNull(net.akehurst.language.base.api.QualifiedName("base.Base"))!!.qualifiedName)
            === baseProc.typesDomain.findNamespaceOrNull(net.akehurst.language.base.api.QualifiedName("base.Base")))

        // a Def of the base language is found from the extending language, in one context
        val ctx = contextAsmSimple()
        val baseOpts = Agl.options<Asm, SentenceContext> { parse { sentenceIdentity { "base" } }; semanticAnalysis { sentenceContext(ctx) } }
        assertEquals(emptyList(), baseProc.process("def a", baseOpts).allIssues.errors.map { it.message })
        val opts = Agl.options<Asm, SentenceContext> { parse { sentenceIdentity { "extending" } }; semanticAnalysis { sentenceContext(ctx) } }
        assertEquals(emptyList(), proc.process("use a", opts).allIssues.errors.map { it.message })
    }

}
