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

package net.akehurst.language.documentation

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * enforce with calls in a 'when' (B1b, B2, nested waits): a call only asks the models, a binding whose answer may still change waits,
 * so the result does not depend on the order of the rules
 */
class test_M2m_whenEnforce {

    private companion object {
        val DRAWING_TYPES = """
            namespace drawing
              data Drawing { cmp val discs: List<Disc>  cmp val copies: List<Disc> }
              data Disc { val label: String  val size: String? }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }
        val ogS by lazy { objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()) }
        val ogD by lazy { objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()) }

        fun header(rules: String) =
            "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String, withUnit: Boolean = false): List<TypedObject> {
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            val its = (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
            return when {
                withUnit -> its + ogS.toTypedObject(u, StdLibDefault.AnyType)
                else -> its
            }
        }

        fun transformResult(rules: String, input: List<TypedObject>) = Agl.transform(
            M2mTransformString(header(rules)),
            typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
            accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),
            domains = mapOf(DomainReference("s") to input),
            ruleArguments = emptyMap(),
            targetDomainReference = DomainReference("d")
        )

        const val CIRCLE_TO_DISC = """
            top mapping CircleToDisc {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := n }
            }
        """

        fun disc(label: String) = "drawing.Disc() { label := '$label' }"
    }

    @Test
    fun call_waits_for_a_top_rule_written_later() {
        val result = transformResult(
            """
            top mapping CircleToCopy {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'copy' }
              when { mapped CircleToDisc { s := c  d := ${'$'}something } }
            }
            """ + CIRCLE_TO_DISC, input("circle c r 5")
        )
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertEquals(setOf(disc("c"), disc("copy")), result.targets.map { it.untyped.asString().trim() }.toSet())
    }

    @Test
    fun not_call_gives_the_same_result_in_any_rule_order() {
        val copy = """
            top mapping CircleToCopy {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'copy' }
              when { not mapped CircleToDisc { s := c  d := ${'$'}something } }
            }
            """
        val before = transformResult(copy + CIRCLE_TO_DISC, input("circle c r 5"))
        val after = transformResult(CIRCLE_TO_DISC + copy, input("circle c r 5"))
        assertTrue(before.issues.errors.isEmpty(), before.issues.toString())
        assertTrue(after.issues.errors.isEmpty(), after.issues.toString())
        assertEquals(listOf(disc("c")), before.targets.map { it.untyped.asString().trim() })
        assertEquals(listOf(disc("c")), after.targets.map { it.untyped.asString().trim() })
    }

    @Test
    fun rules_waiting_only_for_each_other_do_not_hold() {
        val result = transformResult(
            """
            top mapping A {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'a' }
              when { mapped B { s := c  d := ${'$'}something } }
            }
            top mapping B {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'b' }
              when { mapped A { s := c  d := ${'$'}something } }
            }
            """, input("circle c r 5")
        )
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertEquals(emptyList(), result.targets.map { it.untyped.asString().trim() })
    }

    @Test
    fun rules_waiting_only_for_each_other_under_not_is_an_error() {
        val result = transformResult(
            """
            top mapping A {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'a' }
              when { not mapped B { s := c  d := ${'$'}something } }
            }
            top mapping B {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'b' }
              when { not mapped A { s := c  d := ${'$'}something } }
            }
            """, input("circle c r 5")
        )
        assertTrue(result.issues.errors.any { it.code?.value == "M2M-110" }, result.issues.toString() + result.targets.map { it.untyped.asString().trim() })
        assertEquals(emptyList(), result.targets.map { it.untyped.asString().trim() })
    }

    @Test
    fun nested_when_waits_with_its_unit() {
        // the 'when' of CircleToCopy, reached through the 'where' of UnitToDrawing, asks about CircleToDisc, a top rule written later:
        // the whole unit of UnitToDrawing waits until CircleToDisc has run
        val result = transformResult(
            """
            top mapping UnitToDrawing {
              domain s u:Unit { itemList == its }
              domain d dr:Drawing := Drawing() { copies := cs }
              where { map all CircleToCopy { s := its  d := cs } }
            }
            mapping CircleToCopy {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'copy' }
              when { not mapped CircleToDisc { s := c  d := ${'$'}something } }
            }
            """ + CIRCLE_TO_DISC, input("circle c r 5  square s { 1 2 }", withUnit = true)
        )
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ts = result.targets.map { it.untyped.asString().trim() }
        assertTrue(ts.contains(disc("c")), ts.toString())
        assertTrue(ts.none { it.contains("'copy'") }, ts.toString())
    }

    @Test
    fun nested_when_asking_about_a_binding_beside_it_in_its_unit_is_an_error() {
        // CircleToCopy asks about CircleToDisc for the same circle, which the same unit builds beside it (not one of its callers)
        val result = transformResult(
            """
            top mapping UnitToDrawing {
              domain s u:Unit { itemList == its }
              domain d dr:Drawing := Drawing() { discs := ds  copies := cs }
              where {
                map all CircleToDisc { s := its  d := ds }
                map all CircleToCopy { s := its  d := cs }
              }
            }
            mapping CircleToDisc {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := n }
            }
            mapping CircleToCopy {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := 'copy' }
              when { mapped CircleToDisc { s := c  d := ${'$'}something } }
            }
            """, input("circle c r 5", withUnit = true)
        )
        assertTrue(result.issues.errors.any { it.code?.value == "M2M-111" }, result.issues.toString() + result.targets.map { it.untyped.asString().trim() })
    }
}
