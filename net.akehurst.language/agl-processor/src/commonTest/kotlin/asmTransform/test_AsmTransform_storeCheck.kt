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
package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.expressions.processor.ExpressionsIssues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Findings F6 and F7: what a creation block, a modify rule or a modify clause may set.
 * - Only the constructor sets an 'idn' property or a property of a value type (B25-E check A1): ATR-030, statically.
 * - A modify rule or clause is checked on the run-time declaration of the property (Part IV L2): EXP-149.
 * - The store check (Part I Q5, Part IV P4): the value must fit the property's type in the object's run-time type: EXP-150.
 * In both run-time cases the property is not set.
 */
class test_AsmTransform_storeCheck {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = a | b | c ;
                a = 'a' NAME ;
                b = 'b' NAME ;
                c = 'c' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Unit {
                cmp var item: List<A>
              }
              data A {
                var name: String
                val p: Any
                val q: String?
              }
              data B : A {
                val p: String
              }
              data C : A {
                drv q: String?
              }
        """.trimIndent()

        fun transform(clause: String) = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children as List<A> }
                    $clause
                item: child[0] as A
                a: A() { name := child[1]  p := child[1] }
                b: B() { name := child[1]  p := child[1] }
                c: C() { name := child[1]  p := child[1] }
            }
        """.trimIndent()

        fun processor(trf: String) = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(trf))
    }

    @Test
    fun modify_clause__value_fits_the_supertype_but_not_the_subtype__not_set() {
        val proc = processor(transform($$"modify ($result.item) { u: A -> p := 1 }")).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("a x b y")
        val errors = res.allIssues.errors.toList()
        assertEquals(listOf(ExpressionsIssues.EXP_150_STORE_CHECK.code), errors.map { it.code }, errors.toString())
        assertTrue(errors[0].message.contains("test.model.B"), errors[0].message)
        val expected = """
            test.model.Unit() { item := List(
              test.model.A() {
                name := 'x'
                p := 1
              },
              test.model.B() {
                name := 'y'
                p := 'y'
              }
            ) }
        """.trimIndent()
        assertEquals(expected, res.asm!!.asString().trim())
    }

    @Test
    fun modify_clause__value_fits_the_subtype__set() {
        val proc = processor(transform($$"modify ($result.item) { u: A -> p := u.name + '!' }")).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("a x b y")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertTrue(res.asm!!.asString().contains("p := 'y!'"), res.asm!!.asString())
    }

    @Test
    fun modify_clause__property_derived_in_the_runtime_type__not_set() {
        val proc = processor(transform($$"modify ($result.item) { u: A -> q := 'set' }")).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("a x c z")
        val errors = res.allIssues.errors.toList()
        assertEquals(listOf(ExpressionsIssues.EXP_149_PROPERTY_NOT_SETTABLE.code), errors.map { it.code }, errors.toString())
        assertTrue(errors[0].message.contains("derived"), errors[0].message)
        val asm = res.asm!!.asString()
        assertEquals(1, Regex("q := 'set'").findAll(asm).count(), asm)
    }

    @Test
    fun creation_block_sets_idn__ATR_030() {
        val types = """
            namespace test.model
              import std
              data Unit {
                cmp var item: List<K>
              }
              data K {
                constructor(val idn id: String)
              }
        """.trimIndent()
        val trf = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children as List<K> }
                item: child[0] as K
                a: K(id := child[1]) { }
                b: K(id := child[1]) { id := 'other' }
                c: K(id := child[1]) { }
                    modify (${'$'}result) { k: K -> id := 'again' }
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(trf)).processor!!
        proc.transformDomain // the transform is checked when it is first used
        val atr031 = proc.allIssues.errors.filter { it.code == AsmTransformIssues.ATR_031_CONSTRUCTOR_ONLY_PROPERTY.code }
        assertEquals(2, atr031.size, proc.allIssues.toString())
        atr031.forEach { assertEquals(AsmTransformIssues.ATR_031_CONSTRUCTOR_ONLY_PROPERTY.hint, it.hint) }
    }

    @Test
    fun initialised_val_set_in_creation_block_and_modify_clause__EXP_154() {
        // issue #84 (TE5, W15 iv): only the initialiser sets an initialised 'val'
        val types = """
            namespace test.model
              import std
              data Unit {
                cmp var item: List<K>
              }
              data K {
                constructor(n: String)
                val v: String = n + '!'
                var w: String = n
              }
        """.trimIndent()
        val trf = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { item := children as List<K> }
                item: child[0] as K
                a: K(n := child[1]) { w := 'set' }
                b: K(n := child[1]) { v := 'other' }
                c: K(n := child[1]) { }
                    modify (${'$'}result) { k: K -> v := 'again' }
            }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(trf)).processor!!
        proc.transformDomain // the transform is checked when it is first used
        val exp154 = proc.allIssues.errors.filter { it.code == ExpressionsIssues.EXP_154_INITIALISED_VAL_SET.code }
        assertEquals(2, exp154.size, proc.allIssues.toString())
        assertTrue(exp154.all { it.message.contains("'test.model.K.v'") || it.message.contains("'K.v'") || it.message.contains("'v'") }, exp154.toString())
    }

    @Test
    fun modify_clause__property_initialised_val_in_the_runtime_type__not_set() {
        // issue #84 (TE5) with Part IV L2: the subtype redefines the property as a 'val' with an initialiser
        val types = """
            namespace test.model
              import std
              data Unit {
                cmp var item: List<A>
              }
              data A {
                var name: String
                val p: Any
                val q: String?
              }
              data B : A {
                val p: String
              }
              data C : A {
                val q: String? = 'init'
              }
        """.trimIndent()
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(transform($$"modify ($result.item) { u: A -> q := 'set' }")))
            .also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("a x c z")
        val errors = res.allIssues.errors.toList()
        assertEquals(listOf(ExpressionsIssues.EXP_149_PROPERTY_NOT_SETTABLE.code), errors.map { it.code }, errors.toString())
        assertTrue(errors[0].message.contains("initialiser"), errors[0].message)
        val asm = res.asm!!.asString()
        assertEquals(1, Regex("q := 'set'").findAll(asm).count(), asm)
        assertEquals(1, Regex("q := 'init'").findAll(asm).count(), asm)
    }
}
