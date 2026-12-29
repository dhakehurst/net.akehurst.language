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
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * #93 (Part III, "Updating existing targets"): enforce finds the existing partner of a binding (by references identity, 'idn' key or pivots, Q9)
 * and updates it instead of building a new object; a differing 'val' is an ERROR (Q11), unmatched objects are kept with a WARNING (Q10),
 * two bindings that want different values for one property are an ERROR (F13), and the result is the whole updated model.
 */
class test_m2mTransform_updateTargets {

    private companion object {
        val DRAWING_TYPES = """
            namespace drawing
              data Disc {
                constructor(val label: String)
                var size: String?
                val kind: String?
              }
              data Keyed {
                constructor(val idn label: String)
                var size: String?
              }
              data Plain {
                var label: String?
                var size: String?
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }
        val discByLabel by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Disc", "label")
                }
            }
        }

        fun header(rules: String) =
            "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("item")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        fun targetGraph(refs: CrossReferenceDomain?): ObjectGraphAccessorMutator =
            objectGraphSimpleAsm(drawing, refs, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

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

        fun text(res: M2MTransformResult) = res.targets.map { it.untyped.asString().trim().replace(Regex("\\s+"), " ") }

        fun codes(res: M2MTransformResult) = res.issues.all.mapNotNull { it.code?.value }

        const val CIRCLE_TO_DISC = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
        """
    }

    @Test
    fun existing_object_found_by_identity_is_updated() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, CIRCLE_TO_DISC, "circle c r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        assertEquals("7", (second.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("size")).toString())
    }

    @Test
    fun enforcing_again_changes_nothing() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val before = text(first)
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6", first.targets)
        assertTrue(second.issues.all.isEmpty(), second.issues.toString())
        assertEquals(before, text(second))
        first.targets.zip(second.targets).forEach { (a, b) -> assertSame(a.untyped, b.untyped) }
    }

    @Test
    fun unmatched_existing_object_is_kept_with_warning() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(text(first), text(second))
        assertEquals(listOf("M2M-119"), codes(second))
    }

    @Test
    fun new_object_is_added_after_the_existing_ones() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle b r 6")
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(2, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        assertEquals("a", (second.targets[1].untyped as AsmStructure).getProperty(PropertyValueName("label")).toString())
    }

    @Test
    fun differing_val_is_an_error_and_leaves_the_object() {
        val ogD = targetGraph(discByLabel)
        val rules = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  kind == r }
            }
        """
        val first = run(ogD, rules, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, rules, "circle c r 7", first.targets)
        assertEquals(listOf("M2M-117"), codes(second), second.issues.toString())
        assertEquals("5", (first.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("kind")).toString())
    }

    @Test
    fun two_existing_objects_with_the_identity_are_ambiguous() {
        val ogD = targetGraph(discByLabel)
        val a = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        val b = run(ogD, CIRCLE_TO_DISC, "circle c r 6")
        val res = run(ogD, CIRCLE_TO_DISC, "circle c r 7", a.targets + b.targets)
        assertTrue(codes(res).contains("M2M-113"), res.issues.toString())
    }

    @Test
    fun two_bindings_wanting_different_values_conflict() {
        val ogD = targetGraph(discByLabel)
        val res = run(ogD, CIRCLE_TO_DISC, "circle c r 5 circle c r 6")
        assertTrue(codes(res).contains("M2M-118"), res.issues.toString())
        assertEquals(1, res.targets.size, text(res).toString())
    }

    @Test
    fun existing_object_found_by_idn_key() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToKeyed {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Keyed { label == n  size == r }
            }
        """
        val first = run(ogD, rules, "circle c r 5")
        val second = run(ogD, rules, "circle c r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
    }

    @Test
    fun existing_object_found_by_pivots() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToPlain {
              pivot n: String
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Plain { label == n  size == r }
            }
        """
        val first = run(ogD, rules, "circle c r 5")
        val second = run(ogD, rules, "circle c r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
    }
}
