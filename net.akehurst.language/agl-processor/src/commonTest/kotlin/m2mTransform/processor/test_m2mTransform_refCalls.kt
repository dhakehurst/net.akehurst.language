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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * DP58e X4, X5 (Part III, "Determinism, at most once", David 30 Dec 2026): a call that gives neither an owned place nor a target object
 * (a 'ref' property) keeps what the property held before the run if the call holds for it; else it takes the 'top' entry, else the only
 * owned one (several: ERROR); it waits while a unit can still make an owned entry. A trace entry is recorded as soon as the object exists,
 * so objects that refer to each other do not wait for each other.
 */
class test_m2mTransform_refCalls {

    private companion object {
        val TYPES = """
            namespace drawing
              import std
              data Disc {
                constructor(val label: String)
                var size: String?
              }
              data Drawing {
                constructor(val name: String)
                cmp var main: Disc?
                cmp var disc: List<Disc>
              }
              data Pointer {
                constructor(val name: String)
                ref var to: Disc?
              }
              data Ping {
                constructor(val name: String)
                ref var to: Pong?
              }
              data Pong {
                constructor(val name: String)
                ref var back: Ping?
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }

        fun header(rules: String) =
            "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        fun targetGraph(): ObjectGraphAccessorMutator = objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        fun run(ogD: ObjectGraphAccessorMutator, rules: String, source: String, existing: List<TypedObject> = emptyList()): M2MTransformResult {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            return Agl.transform(
                M2mTransformString(header(rules)),
                typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
                accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),
                domains = mapOf(DomainReference("s") to input(source), DomainReference("d") to existing),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference("d")
            )
        }

        fun codes(res: M2MTransformResult) = res.issues.all.mapNotNull { it.code?.value }

        fun ofType(res: M2MTransformResult, name: String) = res.targets.filter { it.type.typeName.value == name }

        fun prop(og: ObjectGraphAccessorMutator, o: TypedObject, name: String): Any? = og.getProperty(o, name).let { if (og.isNothing(it)) null else og.untyped(it) }

        const val RADIUS_TO_DISC = """
            relation RadiusToDisc {
              domain s r: Radius { number == x }
              domain d t: Disc { label == x }
            }
        """

        const val POINTER_TO = """
            top relation CircleToPointer {
              domain s c: Circle { name == n  radius == r }
              domain d p: Pointer { name == n  to == t }
              where { relate RadiusToDisc { s := r  d := t } }
            }
        """

        const val DRAWING_MAIN = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n  main == m }
              where { relate RadiusToDisc { s := r  d := m } }
            }
        """
    }

    // X4, V3 (a): the call for the 'ref' property comes first, and waits for the owned entry that a later unit makes
    @Test
    fun ref_call_waits_for_the_owned_entry_of_a_later_unit() {
        val og = targetGraph()
        val res = run(og, POINTER_TO + DRAWING_MAIN + RADIUS_TO_DISC, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val pointer = ofType(res, "Pointer").single()
        val dr = ofType(res, "Drawing").single()
        assertTrue(ofType(res, "Disc").isEmpty(), res.targets.toString()) // no second Disc at the top level
        assertSame(prop(og, dr, "main"), prop(og, pointer, "to"))
    }

    // X4: the owned entry exists already when the call for the 'ref' property is made
    @Test
    fun ref_call_takes_the_only_owned_entry() {
        val og = targetGraph()
        val res = run(og, DRAWING_MAIN + POINTER_TO + RADIUS_TO_DISC, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val pointer = ofType(res, "Pointer").single()
        val dr = ofType(res, "Drawing").single()
        assertSame(prop(og, dr, "main"), prop(og, pointer, "to"))
    }

    // X4: two owned entries for the same source values: the call for the 'ref' property cannot choose
    @Test
    fun ref_call_with_two_owned_entries_is_an_error() {
        val rules = POINTER_TO + DRAWING_MAIN + """
            top relation CircleToDrawingB {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n + 'B'  main == m }
              where { relate RadiusToDisc { s := r  d := m } }
            }
        """ + RADIUS_TO_DISC
        val res = run(targetGraph(), rules, "circle c r 5")
        assertTrue(res.issues.errors.any { it.message.contains("results for the same source values") }, res.issues.toString())
    }

    // X4: the 'ref' property keeps what it held before the run when the call holds for it, judged on the target as it was before the run
    @Test
    fun ref_property_keeps_its_value_from_before_the_run() {
        val og = targetGraph()
        val drawingBoth = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n  main == m  disc == [ d2 ] }
              where {
                relate RadiusToDisc { s := r  d := m }
                relate RadiusToDisc2 { s := r  d := d2 }
              }
            }
            relation RadiusToDisc2 {
              domain s r: Radius { number == x }
              domain d t: Disc { label == x }
            }
        """
        val pointerTo2 = POINTER_TO.replace("relate RadiusToDisc {", "relate RadiusToDisc2 {")
        val first = run(og, pointerTo2 + drawingBoth + RADIUS_TO_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val dr1 = ofType(first, "Drawing").single()
        val inList = og.getProperty(dr1, "disc").let { l -> mutableListOf<Any>().also { r -> og.forEachIndexed(l) { _, e -> r.add(og.untyped(e)) } } }.single()
        val p1 = ofType(first, "Pointer").single()
        assertSame(inList, prop(og, p1, "to"))
        // now the pointer calls RadiusToDisc, whose owned entry is 'main'; the disc it refers to still matches RadiusToDisc's template: kept
        val second = run(og, drawingBoth + POINTER_TO + RADIUS_TO_DISC, "circle c r 5", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertSame(inList, prop(og, p1, "to"))
    }

    // recheck7 K6: with a 'unique' target side the call for the 'ref' property takes the owned entry ('main'), although X4 would keep the disc
    // it held before the run; without an owned or 'top' application for the source, the earlier value is still kept
    @Test
    fun unique_target_side_ref_call_takes_the_owned_entry_before_the_kept_value() {
        val og = targetGraph()
        val drawingBoth = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n  main == m  disc == [ d2 ] }
              where {
                relate RadiusToDisc { s := r  d := m }
                relate RadiusToDisc2 { s := r  d := d2 }
              }
            }
            relation RadiusToDisc2 {
              domain s r: Radius { number == x }
              domain d t: Disc { label == x }
            }
        """
        val pointerTo2 = POINTER_TO.replace("relate RadiusToDisc {", "relate RadiusToDisc2 {")
        val first = run(og, pointerTo2 + drawingBoth + RADIUS_TO_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val dr1 = ofType(first, "Drawing").single()
        val inList = og.getProperty(dr1, "disc").let { l -> mutableListOf<Any>().also { r -> og.forEachIndexed(l) { _, e -> r.add(og.untyped(e)) } } }.single()
        val main = prop(og, dr1, "main")
        val p1 = ofType(first, "Pointer").single()
        assertSame(inList, prop(og, p1, "to"))
        val uniqueDisc = RADIUS_TO_DISC.replace("domain d t: Disc", "unique domain d t: Disc")
        val second = run(og, drawingBoth + POINTER_TO + uniqueDisc, "circle c r 5", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertSame(main, prop(og, p1, "to"))
        // only the pointer calls the rule: no owned or 'top' application, so the earlier value is kept (X4)
        val og2 = targetGraph()
        val first2 = run(og2, pointerTo2 + drawingBoth + RADIUS_TO_DISC, "circle c r 5")
        val p2 = ofType(first2, "Pointer").single()
        val kept = prop(og2, p2, "to")
        val onlyPointer = POINTER_TO + uniqueDisc + drawingBoth.replace("relate RadiusToDisc { s := r  d := m }", "").replace("main == m  ", "")
        val third = run(og2, onlyPointer, "circle c r 5", first2.targets)
        assertTrue(third.issues.errors.isEmpty(), third.issues.toString())
        assertSame(kept, prop(og2, p2, "to"))
    }

    // X5: an entry is recorded once the object exists, so two objects that refer to each other do not wait for each other
    @Test
    fun objects_that_refer_to_each_other_do_not_wait() {
        val og = targetGraph()
        val rules = """
            top relation CircleToPing {
              domain s c: Circle { name == n }
              domain d p: Ping { name == n  to == q }
              where { relate CircleToPong { s := c  d := q } }
            }
            relation CircleToPong {
              domain s c: Circle { name == n }
              domain d q: Pong { name == n  back == p }
              where { relate CircleToPing { s := c  d := p } }
            }
        """
        val res = run(og, rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val ping = ofType(res, "Ping").single()
        val pong = ofType(res, "Pong").single()
        assertSame(og.untyped(pong), prop(og, ping, "to"))
        assertSame(og.untyped(ping), prop(og, pong, "back"))
        assertEquals(emptyList(), codes(res).filter { it == "M2M-126" })
    }

    // DP57a (David 30 Dec 2026): of several input objects that match a top binding's template, the one whose 'where' calls already hold is the partner
    @Test
    fun of_several_matches_the_one_whose_where_calls_hold_is_the_partner() {
        val og = targetGraph()
        val nine = run(og, DRAWING_MAIN + RADIUS_TO_DISC, "circle c r 9").targets.single()
        val five = run(og, DRAWING_MAIN + RADIUS_TO_DISC, "circle c r 5").targets.single()
        val res = run(og, DRAWING_MAIN + RADIUS_TO_DISC, "circle c r 5", listOf(nine, five))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        // the Drawing with the Disc 9 and that Disc are kept, unmatched
        assertEquals(listOf("M2M-119", "M2M-119"), codes(res))
        assertEquals("9", og.getProperty(og.getProperty(nine, "main"), "label").untyped.toString())
    }

    // DP57a at any depth (David 31 Dec 2026, 16:57 CET): the 'where' calls of a called rule count too. Both Drawings named c have a big Disc, so the
    // call RadiusToBigDisc holds for both; only its own call RadiusToDisc tells them apart. Judged one level deep, the first Drawing (9) would be taken
    @Test
    fun of_several_matches_the_one_whose_nested_where_calls_hold_is_the_partner() {
        val og = targetGraph()
        val build = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n  main == m }
              where { relate RadiusToBigDisc { s := r  d := m } }
            }
            relation RadiusToBigDisc {
              domain s r: Radius { number == x }
              domain d t: Disc { label == x  size == 'big' }
            }
        """
        val nine = run(og, build, "circle c r 9").targets.single()
        val five = run(og, build, "circle c r 5").targets.single()
        val rules = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n  main == m }
              where { relate RadiusToBigDisc { s := r  d := m } }
            }
            relation RadiusToBigDisc {
              domain s r: Radius { number == x }
              domain d t: Disc { size == 'big' }
              where { relate RadiusToDisc { s := r  d := t } }
            }
        """ + RADIUS_TO_DISC
        // circle q has no Drawing yet, so no choice of partners that check accepts exists before the run (enforce's choice of P (i), (ii)
        // do not apply) and the binding for circle c goes by DP57a
        val res = run(og, rules, "circle c r 5 circle q r 7", listOf(nine, five))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        // only the Drawing q is built; the Drawing with the Disc 9 is kept, unmatched, and keeps its Disc
        assertEquals(3, res.targets.size, res.targets.toString())
        assertTrue(res.issues.warnings.any { it.code?.value == "M2M-119" && it.message.contains("'Drawing'") && it.message.contains("'9'") }, res.issues.toString())
        assertTrue(res.issues.warnings.none { it.code?.value == "M2M-119" && it.message.contains("'Drawing'") && it.message.contains("'5'") }, res.issues.toString())
        assertEquals("9", og.getProperty(og.getProperty(nine, "main"), "label").untyped.toString())
        assertEquals("5", og.getProperty(og.getProperty(five, "main"), "label").untyped.toString())
    }

    // Part III, nested waits: a 'where' call given the rule's own target variable ('relate RadiusToDisc { s := r  d := t }' in RadiusToBigDisc, t its
    // own target) is about the object the rule's template resolves. When the template gives the constructor values, the template comes first (it finds
    // the existing Disc) and the call is enforced on that object; when it does not, the call gives the object, at the rule's own place ('main'), so it
    // finds the existing Disc there. Before, the call ran first in both cases, built another Disc and replaced the partner (a false M2M-119).
    @Test
    fun where_call_given_the_rules_own_target_is_about_its_partner() {
        val build = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == r }
              domain d dr: Drawing { name == n  main == m }
              where { relate RadiusToBigDisc { s := r  d := m } }
            }
            relation RadiusToBigDisc {
              domain s r: Radius { number == x }
              domain d t: Disc { label == x  size == 'big' }
            }
        """
        for (template in listOf("label == x  size == 'big'", "size == 'big'")) {
            val og = targetGraph()
            val five = run(og, build, "circle c r 5").targets.single()
            val disc = og.untyped(og.getProperty(five, "main"))
            val rules = """
                top relation CircleToDrawing {
                  domain s c: Circle { name == n  radius == r }
                  domain d dr: Drawing { name == n  main == m }
                  where { relate RadiusToBigDisc { s := r  d := m } }
                }
                relation RadiusToBigDisc {
                  domain s r: Radius { number == x }
                  domain d t: Disc { $template }
                  where { relate RadiusToDisc { s := r  d := t } }
                }
            """ + RADIUS_TO_DISC
            val res = run(og, rules, "circle c r 5", listOf(five))
            assertTrue(res.issues.all.isEmpty(), "$template: ${res.issues}")
            assertEquals(1, res.targets.size, template)
            assertSame(disc, og.untyped(og.getProperty(five, "main")), template)
        }
    }
}
