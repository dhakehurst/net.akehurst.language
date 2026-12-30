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

package net.akehurst.language.m2mTransformTest.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * m2m code fixes from the formal definition review (28 Dec 2026), checked with the test runner in the directions given
 */
class test_m2mTransform_formalReviewFixes {

    private companion object {
        fun run(aTypes: String, bTypes: String, transform: String, testText: String): M2mTransformTestResult {
            val at = TypesDomainSimple.fromString(SimpleName("A"), SentenceContextAny(), TypesString(aTypes)).let { assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString()); it.asm!! }
            val bt = TypesDomainSimple.fromString(SimpleName("B"), SentenceContextAny(), TypesString(bTypes)).let { assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString()); it.asm!! }
            val typeDomains = mapOf(DomainReference("a") to at, DomainReference("b") to bt)
            val m2m = Agl.m2mTransformDomain(M2mTransformString(transform), typeDomains).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
            val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
                testText,
                Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
            )
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            return M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains)
        }
    }

    /** R4: a named element of a list template is a variable with that element as its value in every direction */
    @Test
    fun R4_named_list_template_element_bound_in_every_direction() {
        val res = run(
            "namespace a  import std  data Holder { val name: String  val info: String }",
            "namespace b  import std  data Node { val child: List<Slot> }  data Slot { val key: String  val content: String }",
            """
            namespace test
            transform T(a: A, b: B) {
                import-types a
                import-types b
                top relation H2N {
                    domain a h: Holder { name == nm  info == inf }
                    domain b n: Node { child == [ Slot { key == 'block'  content == nm }, ix: Slot { key == 'index'  content == ic } ] }
                    where { relate Info(expected := ix.content) { a := inf  b := ic } }
                }
                relation Info(expected: String) {
                    domain a x: String == expected
                    domain b y: String == expected
                }
            }
            """.trimIndent(),
            """
            namespace test
            transform-test TT for T {
                test-case Named {
                    domain a := Holder() { name := 'x'  info := 'I' }
                    domain b := Node() { child := List(Slot() { key := 'block'  content := 'x' }, Slot() { key := 'index'  content := 'I' }) }
                    expect holds H2N direction a
                    expect holds H2N direction b
                }
                test-case NamedToA {
                    domain b := Node() { child := List(Slot() { key := 'block'  content := 'x' }, Slot() { key := 'index'  content := 'I' }) }
                    expect target a := Holder() { name := 'x'  info := 'I' }
                }
            }
            """.trimIndent()
        )
        assertTrue(res.passed, res.asString())
    }

    /** R3d: 'relate opt' relates a nullable value to an element that is in a list only when the value is set, in every direction */
    @Test
    fun R3_relate_opt_nullable_value_to_optional_list_element() {
        val res = run(
            "namespace a  import std  data Box { val id: String  val label: String? }",
            "namespace b  import std  data Card { cmp val entry: List<Entry> }  data Entry { val key: String  val value: String }",
            """
            namespace test
            transform T(a: A, b: B) {
                import-types a
                import-types b
                top relation Box2Card {
                    domain a x: Box { id == i  label == lb }
                    domain b c: Card { entry == [ Entry { key == 'id'  value == i } & ls:... ] }
                    where { relate opt Label2Entry { a := lb  b := ls } }
                }
                relation Label2Entry {
                    domain a v: String { }
                    domain b e: Entry { key == 'label'  value == v }
                }
            }
            """.trimIndent(),
            """
            namespace test
            transform-test TT for T {
                test-case WithLabel {
                    domain a := Box() { id := 'a'  label := 'L' }
                    domain b := Card() { entry := List(Entry() { key := 'id'  value := 'a' }, Entry() { key := 'label'  value := 'L' }) }
                    expect holds Box2Card direction a
                    expect holds Box2Card direction b
                }
                test-case WithLabelToA {
                    domain b := Card() { entry := List(Entry() { key := 'id'  value := 'a' }, Entry() { key := 'label'  value := 'L' }) }
                    expect target a := Box() { id := 'a'  label := 'L' }
                }
                test-case WithLabelToB {
                    domain a := Box() { id := 'a'  label := 'L' }
                    expect target b := Card() { entry := List(Entry() { key := 'id'  value := 'a' }, Entry() { key := 'label'  value := 'L' }) }
                }
                test-case WithoutLabel {
                    domain a := Box() { id := 'a' }
                    domain b := Card() { entry := List(Entry() { key := 'id'  value := 'a' }) }
                    expect holds Box2Card direction a
                    expect holds Box2Card direction b
                }
                test-case WithoutLabelToA {
                    domain b := Card() { entry := List(Entry() { key := 'id'  value := 'a' }) }
                    expect target a := Box() { id := 'a' }
                }
                test-case WithoutLabelToB {
                    domain a := Box() { id := 'a' }
                    expect target b := Card() { entry := List(Entry() { key := 'id'  value := 'a' }) }
                }
            }
            """.trimIndent()
        )
        assertTrue(res.passed, res.asString())
    }

    /** R2: a call to a mapping that does not map towards the target domain does not evaluate its arguments */
    @Test
    fun R2_skipped_map_call_does_not_evaluate_its_arguments() {
        val res = run(
            "namespace a  import std  data Part { val id: String  cmp val info: Info? }  data Info { val text: String }",
            "namespace b  import std  data Block { val id: String }  data Entry { val key: String  val value: String }",
            """
            namespace test
            transform T(a: A, b: B) {
                import-types a
                import-types b
                top relation Part2Block(lookup: List<Entry>) {
                    domain a p: Part { id == i  info == inf }
                    domain b k: Block { id == i }
                    where { map Entry2Info { b := lookup.filter({ e -> e.key == i }).first  a := inf } }
                }
                mapping Entry2Info {
                    domain b e: Entry { value == v }
                    domain a inf: Info := Info() { text := v }
                }
            }
            """.trimIndent(),
            """
            namespace test
            transform-test TT for T {
                test-case Save {
                    domain a := Part() { id := 'x' }
                    expect target b := Block() { id := 'x' }
                }
            }
            """.trimIndent()
        )
        assertTrue(res.passed, res.asString())
    }
}
