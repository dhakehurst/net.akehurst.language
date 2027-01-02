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

package net.akehurst.language.reference.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP35-EP38 (David 2026-12-05):
 * - a property derived from the grammar that the references definition refers to becomes a 'ref' property of the referred to type (a union for 'A | B');
 * - in types given in advance a referring property must be declared 'ref';
 * - '&p' on a property not declared 'ref' is an error (type Nothing).
 */
class test_References_derivedPropertyBecomesReference {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = a | b | use | one ;
                a = 'a' ID ;
                b = 'b' ID ;
                use = 'use' ID ;
                one = 'one' ID ;
                leaf ID = "[a-z]+" ;
            }
            """.trimIndent()
        )

        fun processor(references: String, types: String? = null) = Agl.processorFromStringSimple(
            grammarStr, typeStr = types?.let { TypesString(it) }, referenceStr = CrossReferenceString(references.trimIndent())
        )

        fun property(proc: net.akehurst.language.api.processor.LanguageProcessor<*, *>, type: String, name: String) =
            (proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName(type)) as StructuredType).findOwnedPropertyOrNull(PropertyName(name))!!
    }

    @Test
    fun derived_property__becomes_ref_of_the_referred_to_type() {
        val res = processor(
            """
            namespace test
                references Test {
                    identify A by id
                    identify B by id
                    in Use { property id refers-to A | B }
                    in One { property id refers-to A }
                }
            """
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        proc.syntaxAnalyser // the references definition is analysed before any sentence is transformed
        val useId = property(proc, "test.Test.Use", "id")
        assertTrue(useId.isReference, useId.toString())
        val union = useId.typeInstance.resolvedDefinition
        assertTrue(union is UnionType, union.toString())
        assertEquals(setOf("A", "B"), union.alternatives.map { it.typeName.value }.toSet())
        val oneId = property(proc, "test.Test.One", "id")
        assertTrue(oneId.isReference, oneId.toString())
        assertEquals("A", oneId.typeInstance.typeName.value)
        // not referred to: unchanged
        assertEquals(false, property(proc, "test.Test.A", "id").isReference)

        val r = proc.process("a x one x use y b y", Agl.options { semanticAnalysis { sentenceContext(net.akehurst.language.agl.simple.contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
    }

    // the types are the same whatever was called before: reading typesDomain first gives the 'ref' properties too
    @Test
    fun derived_property__is_ref_when_typesDomain_is_read_first() {
        val res = processor(
            """
            namespace test
                references Test {
                    identify A by id
                    in One { property id refers-to A }
                }
            """
        )
        val proc = res.processor!!
        val oneId = property(proc, "test.Test.One", "id")
        assertTrue(oneId.isReference, oneId.toString())
        assertEquals("A", oneId.typeInstance.typeName.value)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
    }

    @Test
    fun given_type__referring_property_not_ref__error() {
        val res = processor(
            """
            namespace test
                references Test {
                    identify A by id
                    in One { property id refers-to A }
                }
            """,
            """
            namespace test.Test
              import std
              data Unit { cmp val item: List<Item> }
              data Item {}
              data A : Item { val str id: String }
              data B : Item { val str id: String }
              data Use : Item { val str id: String }
              data One : Item { val str id: String }
            """.trimIndent()
        )
        val proc = res.processor!!
        val r = proc.process("a x one x", Agl.options { semanticAnalysis { sentenceContext(net.akehurst.language.agl.simple.contextAsmSimple()) } })
        val messages = r.allIssues.errors.map { it.message }
        assertTrue(messages.any { it.contains("For references in 'One' referring property 'id' of 'test.Test.One' is not declared 'ref'") }, messages.toString())
    }

    @Test
    fun ampersand_on_property_not_ref__error() {
        val res = processor(
            """
            namespace test
                references Test {
                    identify A by &id
                }
            """
        )
        val proc = res.processor!!
        val r = proc.process("a x", Agl.options { semanticAnalysis { sentenceContext(net.akehurst.language.agl.simple.contextAsmSimple()) } })
        val messages = r.allIssues.errors.map { it.message }
        assertTrue(messages.any { it.contains("'&id': property 'id' of 'A' is not declared 'ref'") }, messages.toString())
    }

    // EP43 (David 2026-12-06): a property of a type created by '#create-missing-types' is inferred, like one derived from the grammar
    @Test
    fun created_missing_type_property__becomes_ref_of_the_referred_to_type() {
        val res = Agl.processorFromStringSimple(
            grammarStr,
            transformStr = net.akehurst.language.api.processor.AsmTransformString(
                """
                #override-default-transform
                #create-missing-types
                namespace test
                asm-transform Test {
                    use: Usage() { &target := child[1] as String }
                }
                """.trimIndent()
            ),
            referenceStr = CrossReferenceString(
                """
                namespace test
                    references Test {
                        identify A by id
                        in Usage { property target refers-to A }
                    }
                """.trimIndent()
            )
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        proc.syntaxAnalyser // the references definition is analysed before any sentence is transformed
        val target = property(proc, "test.Test.Usage", "target")
        assertTrue(target.isReference, target.toString())
        assertEquals("A", target.typeInstance.typeName.value, (target.typeInstance.resolvedDefinition as? UnionType)?.alternatives?.map { it.qualifiedTypeName.value }.toString())
        val r = proc.process("a x use x", Agl.options { semanticAnalysis { sentenceContext(net.akehurst.language.agl.simple.contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
    }

    // EP27 + EP36: a given 'ref' property with its real target type may be set from a written name by a '#create-missing-types' transform
    @Test
    fun given_ref_property__set_from_written_name_with_create_missing_types__no_error() {
        val res = Agl.processorFromStringSimple(
            grammarStr,
            typeStr = TypesString(
                """
                namespace test.Test
                  import std
                  data Unit { cmp val item: List<Item> }
                  data Item {}
                  data A : Item { val str id: String }
                  data B : Item { val str id: String }
                  data One : Item { val str id: String }
                  data Usage : Item { ref val target: A }
                """.trimIndent()
            ),
            transformStr = net.akehurst.language.api.processor.AsmTransformString(
                """
                #override-default-transform
                #create-missing-types
                namespace test
                asm-transform Test {
                    use: Usage() { &target := child[1] as String }
                }
                """.trimIndent()
            ),
            referenceStr = CrossReferenceString(
                """
                namespace test
                    references Test {
                        identify A by id
                        in Usage { property target refers-to A }
                    }
                """.trimIndent()
            )
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        val r = proc.process("a x use x", Agl.options { semanticAnalysis { sentenceContext(net.akehurst.language.agl.simple.contextAsmSimple()) } })
        assertEquals(emptyList(), r.allIssues.errors.map { it.message })
    }
}
