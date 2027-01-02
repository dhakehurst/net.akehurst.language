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
package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmPrimitive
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
import net.akehurst.language.objectgraph.api.ValueLookupResult
import net.akehurst.language.objectgraph.api.ValueLookupSearch
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * DP109a, DP110a (David 1 January 2027; Part III, DP66a paragraph, S9, S10, R13): a lookup that searches the target, read in a target template, waits like
 * a #93 wait. Only the property that reads the lookup waits: the object is built, the property is set when its own wait ends; a read of it waits for it;
 * a second binding's value for it is a wish (differing wishes are F13); values that wait for each other are an ERROR in every order (M2M-142).
 */
class test_m2mTransform_lookupWaits {

    private companion object {
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc {
                constructor(val label: String)
              }
              value DiscKey(val context: String, val name: String) {
                drv disc: Disc? = lookup(context, name)
              }
              data Link {
                constructor(val name: String)
                var toLabel: String?
              }
              data Mark {
                constructor(val name: String)
              }
              data Tag {
                constructor(val name: String)
              }
              data Holder {
                constructor(val name: String)
                cmp var tag: Tag?
              }
              data Note {
                constructor(val name: String)
                var key: DiscKey?
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }
        val refs by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Disc", "label")
                    identify("Link", "name")
                    identify("Mark", "name")
                    identify("Tag", "name")
                    identify("Holder", "name")
                }
            }
        }

        const val CIRCLE_TO_DISC = """
            top relation CircleToDisc {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
        """

        const val CONNECTION_TO_LINK = """
            top relation ConnectionToLink {
              domain s k: Connection { source == a  target == b }
              domain d l: Link { name == a  toLabel == (DiscKey(context := 'x', name := b) {}).disc.label }
            }
        """

        fun header(rules: String) = "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        /** the target graph with a stand-in search: the Disc among the domain's roots whose label is the name, whatever the context */
        fun targetGraph(): ObjectGraphAccessorMutator {
            val og = objectGraphSimpleAsm(drawing, refs, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            og.installValueLookupSearch(ValueLookupSearch { _, name, _, roots ->
                val n = (name as? AsmPrimitive)?.value ?: name
                val found = roots.filter { r -> (r as? AsmStructure)?.let { it.typeName.value == "Disc" && props(it, "label").toString() == n.toString() } == true }
                ValueLookupResult(found, emptyList(), roots)
            })
            return og
        }

        fun run(rules: String, source: String): M2MTransformResult {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            return Agl.transform(
                M2mTransformString(header(rules)),
                typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
                accessorMutators = mapOf(shapes.name to ogS, drawing.name to targetGraph()),
                domains = mapOf(DomainReference("s") to input(source), DomainReference("d") to emptyList()),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference("d"),
            )
        }

        fun codes(res: M2MTransformResult) = res.issues.all.mapNotNull { it.code?.value }

        fun props(obj: Any?, name: String): Any? = (obj as AsmStructure).getProperty(PropertyValueName(name))

        fun of(res: M2MTransformResult, type: String) = res.targets.map { it.untyped as AsmStructure }.filter { it.typeName.value == type }

        fun text(v: Any?): String? = when (v) {
            null, Unit -> null
            is AsmPrimitive -> v.value.toString()
            else -> if (v.toString() == "\$nothing" || v::class.simpleName == "AsmNothingSimple") null else v.toString()
        }
    }

    // DP110a: the Link is built at once; its toLabel reads the lookup of Disc b, which another unit still builds: it waits and is set at the end of its wait
    @Test
    fun property_reading_a_lookup_waits_for_the_object_another_unit_builds() {
        for (rules in listOf(CONNECTION_TO_LINK + CIRCLE_TO_DISC, CIRCLE_TO_DISC + CONNECTION_TO_LINK)) {
            val res = run(rules, "circle a circle b connect a to b")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val links = of(res, "Link")
            assertEquals(1, links.size, res.targets.toString())
            assertEquals("b", text(props(links[0], "toLabel")), rules)
        }
    }

    // S10: a 'when' that reads a property waiting for a lookup waits for it (it is not read as it is now, no value)
    @Test
    fun when_reading_a_property_that_waits_waits_for_it() {
        val mark = """
            top relation ConnectionToMark {
              domain s k: Connection { source == a  target == b }
              domain d m: Mark { name == a }
              when { related ConnectionToLink { s := k  d := x } and x.toLabel == 'b' }
            }
        """
        for (rules in listOf(CONNECTION_TO_LINK + mark + CIRCLE_TO_DISC, mark + CONNECTION_TO_LINK + CIRCLE_TO_DISC, CIRCLE_TO_DISC + mark + CONNECTION_TO_LINK)) {
            val res = run(rules, "circle a circle b connect a to b")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            assertEquals(listOf("a"), of(res, "Mark").map { text(props(it, "name")) }, rules)
        }
    }

    // S9: the Disc the lookup searches for is built by a unit that waits for the property that reads the lookup: a circle, an ERROR in every order
    @Test
    fun values_waiting_for_each_other_are_an_error_in_every_order() {
        val disc = """
            top relation ConnectionToDisc {
              domain s k: Connection { source == a  target == b }
              domain d t: Disc { label == b }
              when { related ConnectionToLink { s := k  d := x } and x.toLabel == b }
            }
        """
        for (rules in listOf(CONNECTION_TO_LINK + disc, disc + CONNECTION_TO_LINK)) {
            val res = run(rules, "connect a to b")
            assertTrue(codes(res).contains("M2M-142"), "$rules: ${res.issues}")
        }
    }

    // DP110a: a second binding that wants another value for the property that waits: F13 (M2M-118), in every order
    @Test
    fun differing_wishes_for_a_property_that_waits_are_F13() {
        val oneLink = """
            top relation ConnectionToOneLink {
              domain s k: Connection { source == a  target == b }
              domain d l: Link { name == 'one'  toLabel == (DiscKey(context := 'x', name := b) {}).disc.label }
            }
        """
        for (source in listOf("circle b circle d connect a to b connect c to d", "circle b circle d connect c to d connect a to b")) {
            val res = run(oneLink + CIRCLE_TO_DISC, source)
            assertTrue(codes(res).contains("M2M-118"), "$source: ${res.issues}")
        }
    }

    // DP109a: a constructor value of the root object that reads a lookup that may still change: the unit waits (nothing is built for it until then)
    @Test
    fun constructor_value_reading_a_lookup_makes_the_unit_wait() {
        val tag = """
            top relation ConnectionToTag {
              domain s k: Connection { source == a  target == b }
              domain d g: Tag { name == (DiscKey(context := 'x', name := b) {}).disc.label }
            }
        """
        for (rules in listOf(tag + CIRCLE_TO_DISC, CIRCLE_TO_DISC + tag)) {
            val res = run(rules, "circle a circle b connect a to b")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            assertEquals(listOf("b"), of(res, "Tag").map { text(props(it, "name")) }, rules)
        }
    }

    // DP105a: a lookup read in a source template searches the source domain, also where source and target have one accessor-mutator (before: the target)
    @Test
    fun lookup_in_a_source_template_searches_the_source() {
        val og = targetGraph()
        val str = { v: String -> og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v) }
        val disc = og.createStructureValue(net.akehurst.language.base.api.QualifiedName("drawing.Disc"), mapOf("label" to str("b")))
        val note = og.createStructureValue(net.akehurst.language.base.api.QualifiedName("drawing.Note"), mapOf("name" to str("n")))
        og.setProperty(note, "key", og.createStructureValue(net.akehurst.language.base.api.QualifiedName("drawing.DiscKey"), mapOf("context" to str("x"), "name" to str("b"))))
        val text = """
            namespace example
            transform Copy(s:${drawing.name.value}, d:${drawing.name.value}) {
              top relation NoteToLink {
                domain s n: Note { name == a  key == DiscKey { disc == x } }
                domain d l: Link { name == a  toLabel == x.label }
              }
            }
        """.trimIndent()
        val res = Agl.transform(
            M2mTransformString(text),
            typeDomains = mapOf(DomainReference("s") to drawing, DomainReference("d") to drawing),
            accessorMutators = mapOf(drawing.name to og),
            domains = mapOf(DomainReference("s") to listOf(disc, note), DomainReference("d") to emptyList()),
            ruleArguments = emptyMap(),
            targetDomainReference = DomainReference("d"),
        )
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("b"), of(res, "Link").map { text(props(it, "toLabel")) })
    }

    // DP109a: a constructor value of an object that is not the unit's root: that object (and what is built from it) waits, the rest is built at once
    @Test
    fun constructor_value_of_a_nested_object_makes_only_that_object_wait() {
        val holder = """
            top relation ConnectionToHolder {
              domain s k: Connection { source == a  target == b }
              domain d h: Holder { name == a  tag == Tag { name == (DiscKey(context := 'x', name := b) {}).disc.label } }
            }
        """
        for (rules in listOf(holder + CIRCLE_TO_DISC, CIRCLE_TO_DISC + holder)) {
            val res = run(rules, "circle a circle b connect a to b")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val h = of(res, "Holder")
            assertEquals(1, h.size, rules)
            assertEquals("b", text(props(props(h[0], "tag"), "name")), rules)
        }
    }

    // DP109a: a 'where' call whose arguments read a lookup of the target that may still change waits; what depends on its target waits with it
    @Test
    fun where_call_reading_a_lookup_waits() {
        val holder = """
            top relation ConnectionToHolder {
              domain s k: Connection { source == a  target == b }
              domain d h: Holder { name == a  tag == g }
              where { relate MakeTag(lbl := (DiscKey(context := 'x', name := b) {}).disc.label) { s := k  d := g } }
            }
            relation MakeTag(lbl: String) {
              domain s k: Connection { source == a }
              domain d g: Tag { name == lbl }
            }
        """
        for (rules in listOf(holder + CIRCLE_TO_DISC, CIRCLE_TO_DISC + holder)) {
            val res = run(rules, "circle a circle b connect a to b")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val h = of(res, "Holder")
            assertEquals(1, h.size, rules)
            assertEquals("b", text(props(props(h[0], "tag"), "name")), rules)
        }
    }

    // S9, S10 for mappings: an assignment in the '{ .. }' block of a mapping's target 'T(..) { p := e }' that reads a lookup waits as a relation's property does
    @Test
    fun mapping_construction_assignment_reading_a_lookup_waits() {
        val mapping = """
            top mapping ConnectionToLinkM {
              domain s k: Connection { source == a  target == b }
              domain d l: Link := Link(name := a) { toLabel := (DiscKey(context := 'x', name := b) {}).disc.label }
            }
        """
        for (rules in listOf(mapping + CIRCLE_TO_DISC, CIRCLE_TO_DISC + mapping)) {
            val res = run(rules, "circle a circle b connect a to b")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val links = of(res, "Link")
            assertEquals(1, links.size, res.targets.toString())
            assertEquals("b", text(props(links[0], "toLabel")), rules)
        }
    }

    // DP110a for mappings: two bindings of a mapping that give one Link differing values for the property that waits: F13 (M2M-118), in every order
    @Test
    fun mapping_construction_differing_wishes_are_F13() {
        val mapping = """
            top mapping ConnectionToOneLinkM {
              domain s k: Connection { source == a  target == b }
              domain d l: Link := Link(name := 'one') { toLabel := (DiscKey(context := 'x', name := b) {}).disc.label }
            }
        """
        for (source in listOf("circle b circle d connect a to b connect c to d", "circle b circle d connect c to d connect a to b")) {
            for (rules in listOf(mapping + CIRCLE_TO_DISC, CIRCLE_TO_DISC + mapping)) {
                val res = run(rules, source)
                assertTrue(codes(res).contains("M2M-118"), "$rules $source: ${res.issues}")
            }
        }
    }
}
