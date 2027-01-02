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
 * Issue #84, TE11a (David 2 Jan 2027, Part III "Initialised val"): a property template on a 'val' that has an initialiser is legal on every side,
 * and the property is never written: it is compared; a value other than the initialiser's is the Q11 ERROR (M2M-117), with nothing built where the
 * value is known before the build. DP122a: an object held by such a 'val' is updated like that of a plain 'val' of a found partner.
 */
class test_m2mTransform_initialisedVal {

    private companion object {
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc {
                constructor(label: String)
                val idn name: String = label
                val kind: String = 'disc'
                var size: String?
                cmp val mark: Mark = Mark() { }
                cmp val marks: List<Mark> = List(Mark() { })
                cmp val keys: List<Key> = List(Key(key := 'k') { })
              }
              data Mark {
                var size: String?
              }
              data Key {
                constructor(val idn key: String)
                var size: String?
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES))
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

        fun targetGraph(): ObjectGraphAccessorMutator =
            objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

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

        fun rules(discTemplate: String) = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  $discTemplate }
            }
        """
    }

    @Test
    fun template_gives_the_initialisers_value__built_without_error() {
        val res = run(targetGraph(), rules("kind == 'disc'  size == r"), "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(1, res.targets.size, text(res).toString())
        assertEquals("disc", (res.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("kind")).toString())
    }

    @Test
    fun template_leaves_the_initialised_val_out() {
        val res = run(targetGraph(), rules("size == r"), "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals("disc", (res.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("kind")).toString())
    }

    @Test
    fun template_gives_another_value__Q11_and_nothing_built() {
        val res = run(targetGraph(), rules("kind == r  size == r"), "circle c r 5")
        assertEquals(listOf("M2M-117"), codes(res).filter { it == "M2M-117" }, res.issues.toString())
        assertTrue(res.issues.errors.first { it.code?.value == "M2M-117" }.message.contains("initialiser"), res.issues.toString())
        assertEquals(0, res.targets.size, text(res).toString())
    }

    @Test
    fun found_partner__same_value__updated_without_error() {
        val ogD = targetGraph()
        val first = run(ogD, rules("kind == 'disc'  size == r"), "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, rules("kind == 'disc'  size == r"), "circle c r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        assertEquals("7", (second.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("size")).toString())
    }

    @Test
    fun found_partner__other_value__Q11() {
        val ogD = targetGraph()
        val first = run(ogD, rules("size == r"), "circle c r 5")
        val second = run(ogD, rules("kind == r  size == r"), "circle c r 7", first.targets)
        assertTrue(codes(second).contains("M2M-117"), second.issues.toString())
        assertEquals("disc", (first.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("kind")).toString())
    }

    @Test
    fun nested_template_updates_the_object_the_initialiser_made() {
        // DP122a: the object held by the initialised 'val' is updated like that of a plain 'val' of a found partner
        val res = run(targetGraph(), rules("mark == Mark { size == r }"), "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(1, res.targets.size, text(res).toString())
        val mark = (res.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("mark")) as AsmStructure
        assertEquals("5", mark.getProperty(PropertyValueName("size")).toString())
    }

    @Test
    fun identity_reads_the_initialised_val__takes_the_templates_value() {
        // DP121a: the identity 'name' is an initialised 'val'; the template gives it, so the existing partner is found by the template's value
        val ogD = targetGraph()
        val first = run(ogD, rules("size == r"), "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val rules2 = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == 'zz'  name == n  size == r }
            }
        """
        val second = run(ogD, rules2, "circle c r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        assertEquals("7", (second.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("size")).toString())
    }

    @Test
    fun identity_reads_the_initialised_val__built_object_differs__Q11() {
        // DP121a: no partner with the template's identity; the built object keeps its initialiser's value, the difference is the Q11 ERROR
        val rules2 = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == 'zz'  name == n  size == r }
            }
        """
        val res = run(targetGraph(), rules2, "circle c r 7")
        assertTrue(codes(res).contains("M2M-117"), res.issues.toString())
        assertEquals(0, res.targets.size, text(res).toString())
    }

    @Test
    fun bare_variable_as_the_value__not_computable() {
        // A7: a variable that stands alone as the template's value and that nothing else gives is not bound from the initialiser's value
        val res = run(targetGraph(), rules("kind == k  size == r"), "circle c r 5")
        assertTrue(codes(res).contains("M2M-015"), res.issues.toString())
        assertEquals(0, res.targets.size, text(res).toString())
    }

    @Test
    fun collection_template__element_with_identity_the_initialiser_made_is_updated() {
        // DP122a, T1: elements that the initialiser gave count for this template as elements that were there before; step 6 finds it by its identity
        val res = run(targetGraph(), rules("keys == [ k: Key { key == 'k'  size == r } ]"), "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(1, res.targets.size, text(res).toString())
        val keys = (res.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("keys")) as List<*>
        assertEquals(1, keys.size, text(res).toString())
        assertEquals("5", (keys[0] as AsmStructure).getProperty(PropertyValueName("size")).toString())
    }

    @Test
    fun collection_template__element_without_identity_that_matches_the_whole_template_is_kept() {
        // DP122a, T1: an element without identity is reused where it already matches the whole template, as for a plain 'val' of a found partner
        val res = run(targetGraph(), rules("marks == [ m: Mark { } ]  size == r"), "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val marks = (res.targets[0].untyped as AsmStructure).getProperty(PropertyValueName("marks")) as List<*>
        assertEquals(1, marks.size, text(res).toString())
    }

    @Test
    fun collection_template__element_without_identity_that_does_not_match__Q11() {
        // another element would be needed (the one there does not match the whole template): another value of the property itself
        val res = run(targetGraph(), rules("marks == [ m: Mark { size == r } ]"), "circle c r 5")
        assertTrue(codes(res).contains("M2M-117"), res.issues.toString())
        assertEquals(0, res.targets.size, text(res).toString())
    }

    @Test
    fun collection_template__another_element__Q11() {
        // DP122a: an added element needs another value of the property itself
        val res = run(targetGraph(), rules("keys == [ k: Key { key == 'k' }, k2: Key { key == 'other' } ]"), "circle c r 5")
        assertTrue(codes(res).contains("M2M-117"), res.issues.toString())
    }
}
