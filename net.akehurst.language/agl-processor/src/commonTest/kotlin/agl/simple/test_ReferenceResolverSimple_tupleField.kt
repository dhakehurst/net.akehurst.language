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
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.issues.api.LanguageIssueKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * DP44a (David 29 Dec 2026): a name at a field marked 'ref' of a tuple resolves through a references rule whose navigation ends at the field,
 * 'property link.dest refers-to Decl', or 'forall legs { property dest refers-to Decl }' for a collection of tuples.
 */
class test_ReferenceResolverSimple_tupleField {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                rule = NAME '{' decl* '}' 'use' names ;
                names = NAME+ ;
                decl = NAME ':' NAME ';' ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Rule {
                var name: String
                cmp var declaration: List<Decl>
                var link: TupleType<ref dest: Decl, n: Integer>
                var leg: List<TupleType<ref dest: Decl>>
              }
              data Decl {
                var name: String
                var value: String
              }
        """.trimIndent()
        val TRANSFORM = """
            namespace test
            asm-transform Test {
                import-types test.model
                rule: Rule() {
                    name := child[0]
                    declaration := with(child[2]) children as List<Decl>
                    link := tuple { &dest := (child[5] as List<String>)[0]  n := 1 }
                    leg := (child[5] as List<String>).map({ s -> { t: TupleType<ref dest: Decl> := tuple { &dest := s } in t } })
                }
                decl: Decl() { name := child[0]  value := child[2] }
                names: children as List<String>
            }
        """.trimIndent()

        fun processor(references: String) = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR),
            typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(TRANSFORM),
            referenceStr = CrossReferenceString(references)
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!

        val processor = processor(
            """
            namespace test
              references model {
                refer-to Decl by name
                in Rule {
                  property link.dest refers-to Decl
                  forall leg {
                    property dest refers-to Decl
                  }
                }
              }
            """.trimIndent()
        )
    }

    private fun process(sentence: String): AsmStructure {
        val res = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        return res.asm!!.root.first() as AsmStructure
    }

    @Test
    fun name_at_marked_field_resolves_through_navigation() {
        val rule = process("r { a : x ; b : y ; } use b")
        val link = rule.getProperty(PropertyValueName("link")) as AsmStructure
        val ref = link.getProperty(PropertyValueName("dest")) as AsmReference
        assertNotNull(ref.value, rule.asString())
        assertEquals("b", ref.value!!.getProperty(PropertyValueName("name")))
    }

    @Test
    fun names_at_marked_fields_of_collection_of_tuples_resolve_with_forall() {
        val rule = process("r { a : x ; b : y ; } use b a")
        val leg = rule.getProperty(PropertyValueName("leg")).let { (it as? AsmList)?.elements ?: it as List<*> }
        val names = leg.map { t -> ((t as AsmStructure).getProperty(PropertyValueName("dest")) as AsmReference).value?.getProperty(PropertyValueName("name")) }
        assertEquals(listOf("b", "a"), names, rule.asString())
    }

    @Test
    fun navigation_to_unmarked_tuple_field__error() {
        val pr = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM),
            referenceStr = CrossReferenceString(
                """
                namespace test
                  references model {
                    refer-to Decl by name
                    in Rule {
                      property link.n refers-to Decl
                    }
                  }
                """.trimIndent()
            )
        )
        pr.processor?.crossReferenceDomain
        val issues = (pr.issues.all + (pr.processor?.allIssues?.all ?: emptySet())).filter { it.code == ReferencesIssues.REF_050_TUPLE_FIELD_NOT_REF.code }
        assertTrue(issues.isNotEmpty(), pr.issues.toString() + pr.processor?.allIssues)
        assertEquals(ReferencesIssues.REF_050_TUPLE_FIELD_NOT_REF.hint, issues.first().hint)
    }

    @Test
    fun name_at_marked_field_not_found__error() {
        val res = processor.process("r { a : x ; } use z", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(res.allIssues.errors.any { it.code == ReferencesIssues.REF_037_NOT_RESOLVED.code }, res.allIssues.toString())
    }

    @Test
    fun navigation_to_missing_tuple_field__error() {
        val pr = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM),
            referenceStr = CrossReferenceString("namespace test\n  references model {\n    refer-to Decl by name\n    in Rule { property link.zz refers-to Decl }\n  }")
        )
        pr.processor?.crossReferenceDomain
        val all = pr.issues.all + (pr.processor?.allIssues?.all ?: emptySet())
        assertTrue(all.any { it.code == ReferencesIssues.REF_020_REFERRING_PROPERTY_NOT_FOUND.code }, all.toString())
    }

    @Test
    fun name_given_to_uncovered_field__warning_and_unresolved_reference__error() {
        // only 'leg.dest' is covered: the transform gives 'link.dest' a name directly (static WARNING), and its reference is reported at resolution
        val pr = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM),
            referenceStr = CrossReferenceString("namespace test\n  references model {\n    refer-to Decl by name\n    in Rule { forall leg { property dest refers-to Decl } }\n  }")
        )
        val proc = pr.processor!!
        proc.crossReferenceDomain
        val definitionIssues = pr.issues.all + proc.allIssues.all
        val warnings = definitionIssues.filter { it.code == ReferencesIssues.REF_051_TUPLE_FIELD_NO_RULE.code }
        assertEquals(1, warnings.size, definitionIssues.toString())
        assertEquals(LanguageIssueKind.WARNING, warnings.first().kind)
        assertEquals(ReferencesIssues.REF_051_TUPLE_FIELD_NO_RULE.hint, warnings.first().hint)
        assertTrue(warnings.first().message.contains("'link.dest'"), warnings.first().message)

        val res = proc.process("r { a : x ; b : y ; } use b", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        val errors = res.allIssues.errors.filter { it.code == ReferencesIssues.REF_052_TUPLE_FIELD_REFERENCE_NO_RULE.code }
        assertEquals(1, errors.size, res.allIssues.toString())
        assertEquals(ReferencesIssues.REF_052_TUPLE_FIELD_REFERENCE_NO_RULE.hint, errors.first().hint)
    }

    @Test
    fun covered_fields__no_warning() {
        val pr = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM),
            referenceStr = CrossReferenceString("namespace test\n  references model {\n    refer-to Decl by name\n    in Rule { property link.dest refers-to Decl  forall leg { property dest refers-to Decl } }\n  }")
        )
        pr.processor!!.crossReferenceDomain
        val all = pr.issues.all + pr.processor!!.allIssues.all
        assertTrue(all.none { it.code == ReferencesIssues.REF_051_TUPLE_FIELD_NO_RULE.code }, all.toString())
    }
}
