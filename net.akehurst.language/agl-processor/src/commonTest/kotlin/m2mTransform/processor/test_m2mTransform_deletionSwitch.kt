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
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.kotlinx.utils.ReferenceKey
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The deletion switch (#93 Q10, J1-J3, List order (c), references (c), David 30 Dec 2026): one parameter of check and enforce, default off.
 * Off: extras are kept (M2M-119), check is one-directional, a List keeps its extras in blocks. On: extras matching a template are deleted, check is two-directional.
 */
class test_m2mTransform_deletionSwitch {

    private companion object {
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc {
                constructor(val label: String)
                var size: String?
              }
              data Schema {
                constructor(val name: String)
                cmp var table: List<Table>
                cmp var key: List<Key>
              }
              data Table {
                constructor(val name: String)
                var size: String?
              }
              data Key {
                constructor(val name: String)
                ref var table: Table?
              }
              data Board {
                constructor(val name: String)
                cmp var disc: Set<Disc>
              }
              value Tag(val text: String)
              data Sheet {
                constructor(val name: String)
                var first: Tag?
                var second: Tag?
              }
              value DiscKey(val context: String, val name: String) {
                drv disc: Disc? = lookup(context, name)
              }
              data Note {
                constructor(val name: String)
                var key: DiscKey?
              }
              data Pin {
                constructor(val name: String)
              }
              data Label {
                constructor(val name: String)
              }
              data Guard {
                constructor(val name: String)
              }
              association {
                end owned ref var disc: Disc?
                end owned ref var pin: List<Pin>
              }
              association {
                end ref var marked: Disc?
                end owned ref var note: List<Label>
              }
              association {
                end ref var guarded: Disc
                end owned ref var guard: List<Guard>
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }
        val discByLabel by lazy { crossReferenceDomain("Drawing") { declarationsFor("drawing") { identify("Disc", "label") } } }
        val tableInSchema by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Schema", "name")
                    scope("Schema") { identify("Table", "name") }
                }
            }
        }

        const val CIRCLE_TO_DISC = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
        """

        const val SCHEMA_RULES = """
            top relation SquareToSchema {
              domain s sq: Square { name == n  point == ps }
              domain d sc: Schema { name == n  table == ts }
              where { relate all PointToTable { s := ps  d := ts } }
            }
            relation PointToTable {
              domain s p: Point { number == x  number2 == y }
              domain d t: Table { name == x  size == y }
            }
        """

        fun header(rules: String) = "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        fun targetGraph(refs: CrossReferenceDomain?): ObjectGraphAccessorMutator =
            objectGraphSimpleAsm(drawing, refs, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        fun run(ogD: ObjectGraphAccessorMutator, rules: String, source: String, existing: List<TypedObject> = emptyList(), delete: Boolean = false): M2MTransformResult {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            return Agl.transform(
                M2mTransformString(header(rules)),
                typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
                accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),
                domains = mapOf(DomainReference("s") to input(source), DomainReference("d") to existing),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference("d"),
                deleteUnmatched = delete
            )
        }

        fun check(ogD: ObjectGraphAccessorMutator, rules: String, source: String, targets: List<TypedObject>, delete: Boolean, maxChoices: Int = 1000): M2mCheckResult {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val m2m = Agl.m2mTransformDomain(M2mTransformString(header(rules)), mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing)).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                it.asm!!
            }
            return Agl.checkDomain(
                m2m, mapOf(shapes.name to ogS, drawing.name to ogD),
                mapOf(DomainReference("s") to input(source), DomainReference("d") to targets),
                directions = setOf(DomainReference("d")),
                deleteUnmatched = delete,
                maxCheckChoices = maxChoices
            )
        }

        fun codes(res: M2MTransformResult) = res.issues.all.mapNotNull { it.code?.value }

        fun props(obj: Any?, name: String): Any? = (obj as AsmStructure).getProperty(PropertyValueName(name))

        fun names(objs: Any?): List<String> = (objs as List<*>).map { props(it, "name").toString() }

        fun make(og: ObjectGraphAccessorMutator, type: String, name: String): TypedObject =
            og.createStructureValue(type.asPossiblyQualifiedName, mapOf("name" to og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, name)))

        fun disc(og: ObjectGraphAccessorMutator, targets: List<TypedObject>, label: String): TypedObject =
            targets.first { props(it.untyped, "label").toString() == label }.let { og.toTypedObject(it.untyped, it.type) }
    }

    // --- DP89a (David 31 Dec 2026): links with no written name do not keep an extra; deleting it unlinks both sides ---

    @Test
    fun extra_linked_by_an_association_owned_end_is_deleted_and_unlinked() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val pin = make(ogD, "Pin", "p")
        ogD.setProperty(pin, "disc", disc(ogD, first.targets, "b"))
        assertEquals("b", props(ogD.getProperty(pin, "disc").untyped, "label").toString())
        // check, switch on: the linked disc is an extra that would be deleted
        val chk = check(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets + pin, delete = true)
        assertFalse(chk.holds, chk.issues.toString())
        assertTrue(chk.issues.warnings.none { it.code?.value == "M2M-129" }, chk.issues.toString())
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets + pin, delete = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertTrue(codes(second).none { it == "M2M-129" || it == "M2M-139" }, second.issues.toString())
        assertEquals(listOf("a"), second.targets.filter { (it.untyped as AsmStructure).typeName.value == "Disc" }.map { props(it.untyped, "label").toString() })
        // unlinked on both sides: the kept pin no longer navigates to the deleted disc
        assertTrue(ogD.isNothing(ogD.getProperty(pin, "disc")), ogD.getProperty(pin, "disc").toString())
    }

    @Test
    fun extra_linked_by_a_class_owned_end_set_by_a_write_is_deleted_and_unlinked() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val label = make(ogD, "Label", "l")
        val b = disc(ogD, first.targets, "b")
        ogD.setProperty(label, "marked", b)
        assertEquals(1, countOf(ogD, ogD.getProperty(b, "note")))
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets + label, delete = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertTrue(codes(second).none { it == "M2M-129" || it == "M2M-139" }, second.issues.toString())
        assertEquals(1, second.targets.count { (it.untyped as AsmStructure).typeName.value == "Disc" })
        assertTrue(ogD.isNothing(ogD.getProperty(label, "marked")), ogD.getProperty(label, "marked").toString())
        assertEquals(0, countOf(ogD, ogD.getProperty(b, "note")))
    }

    @Test
    fun extra_held_by_a_written_name_at_a_class_owned_end_is_kept() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val label = make(ogD, "Label", "l")
        val b = disc(ogD, first.targets, "b")
        // a name written on the label (as parsing makes it), resolved to disc b
        (label.untyped as AsmStructure).setProperty(PropertyValueName("marked"), AsmReferenceSimple(ReferenceKey(listOf("b")), b.untyped as AsmStructure))
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets + label, delete = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertTrue(codes(second).contains("M2M-129"), second.issues.toString())
        assertEquals(2, second.targets.count { (it.untyped as AsmStructure).typeName.value == "Disc" })
    }

    @Test
    fun extra_at_a_non_nullable_single_end_of_a_kept_object_is_kept() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val guard = make(ogD, "Guard", "g")
        val b = disc(ogD, first.targets, "b")
        ogD.setProperty(guard, "guarded", b)
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets + guard, delete = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertTrue(codes(second).contains("M2M-139"), second.issues.toString())
        assertEquals(2, second.targets.count { (it.untyped as AsmStructure).typeName.value == "Disc" })
        assertEquals("b", props(ogD.getProperty(guard, "guarded").untyped, "label").toString())
    }

    // DP108a (David 1 Jan 2027): an object that a lookup of a value held by a kept object finds is not an extra (it stays, M2M-129)
    @Test
    fun extra_found_by_a_lookup_of_a_value_held_by_a_kept_object_is_kept() {
        val ogD = targetGraph(discByLabel)
        // a stand-in search: the Disc among the roots whose label is the name, whatever the context
        ogD.installValueLookupSearch(net.akehurst.language.objectgraph.api.ValueLookupSearch { context, name, _, roots ->
            val n = (name as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: name
            val found = roots.filter { r -> (r as? AsmStructure)?.let { it.typeName.value == "Disc" && props(it, "label").toString() == n.toString() } == true }
            net.akehurst.language.objectgraph.api.ValueLookupResult(found, emptyList(), roots)
        })
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6 circle c r 7")
        val note = make(ogD, "Note", "n")
        val str = { v: String -> ogD.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v) }
        ogD.setProperty(note, "key", ogD.createStructureValue("DiscKey".asPossiblyQualifiedName, mapOf("context" to str("x"), "name" to str("b"))))
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets + note, delete = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertTrue(codes(second).contains("M2M-129"), second.issues.toString())
        // b is found by the note's key and stays; c is found by nothing and is deleted
        assertEquals(listOf("a", "b"), second.targets.filter { (it.untyped as AsmStructure).typeName.value == "Disc" }.map { props(it.untyped, "label").toString() })
    }

    private fun countOf(og: ObjectGraphAccessorMutator, v: TypedObject): Int {
        var n = 0
        if (og.isNothing(v).not()) og.forEachIndexed(v) { _, _ -> n++ }
        return n
    }

    @Test
    fun top_level_extra_kept_with_switch_off() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(2, second.targets.size)
        assertEquals(listOf("M2M-119"), codes(second))
    }

    @Test
    fun top_level_extra_deleted_with_switch_on() {
        val ogD = targetGraph(discByLabel)
        val first = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6")
        val second = run(ogD, CIRCLE_TO_DISC, "circle a r 5", first.targets, delete = true)
        assertTrue(second.issues.all.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size)
        assertEquals("a", props(second.targets[0].untyped, "label").toString())
    }

    @Test
    fun list_extra_kept_in_its_block_with_switch_off() {
        val ogD = targetGraph(tableInSchema)
        val first = run(ogD, SCHEMA_RULES, "square s { 1 2, 5 6, 3 4 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        assertEquals(listOf("1", "5", "3"), names(props(first.targets[0].untyped, "table")))
        // relate-all with an extra: the extra stays after its partner (it was dropped before), and a warning
        val second = run(ogD, SCHEMA_RULES, "square s { 1 2, 3 4 }", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(listOf("1", "5", "3"), names(props(second.targets[0].untyped, "table")))
        assertTrue(codes(second).contains("M2M-119"), second.issues.toString())
    }

    @Test
    fun list_blocks_written_in_source_order() {
        val ogD = targetGraph(tableInSchema)
        val first = run(ogD, SCHEMA_RULES, "square s { 1 2, 5 6, 3 4 }")
        // List order (c): the blocks [1, 5] and [3] are written in source order 3, 1
        val second = run(ogD, SCHEMA_RULES, "square s { 3 4, 1 2 }", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(listOf("3", "1", "5"), names(props(second.targets[0].untyped, "table")))
    }

    @Test
    fun list_extra_deleted_with_switch_on() {
        val ogD = targetGraph(tableInSchema)
        val first = run(ogD, SCHEMA_RULES, "square s { 1 2, 5 6, 3 4 }")
        val second = run(ogD, SCHEMA_RULES, "square s { 1 2, 3 4 }", first.targets, delete = true)
        assertTrue(second.issues.all.isEmpty(), second.issues.toString())
        assertEquals(listOf("1", "3"), names(props(second.targets[0].untyped, "table")))
    }

    @Test
    fun check_one_directional_with_switch_off_two_directional_with_it_on() {
        val ogD = targetGraph(tableInSchema)
        val model = run(ogD, SCHEMA_RULES, "square s { 1 2, 5 6, 3 4 }").targets
        // the source relates 1 and 3; 5 is an extra between them
        val off = check(ogD, SCHEMA_RULES, "square s { 1 2, 3 4 }", model, delete = false)
        assertTrue(off.holds, off.asString())
        val on = check(ogD, SCHEMA_RULES, "square s { 1 2, 3 4 }", model, delete = true)
        assertFalse(on.holds, on.asString())
        assertEquals(1, on.unmatched.size, on.asString())
        // partners out of source order do not hold, in either setting
        val order = check(ogD, SCHEMA_RULES, "square s { 3 4, 1 2 }", model, delete = false)
        assertFalse(order.holds, order.asString())
    }

    @Test
    fun check_after_enforce_holds_in_the_same_setting() {
        listOf(false, true).forEach { delete ->
            val ogD = targetGraph(tableInSchema)
            val first = run(ogD, SCHEMA_RULES, "square s { 1 2, 5 6, 3 4 }")
            val second = run(ogD, SCHEMA_RULES, "square s { 3 4, 1 2 }", first.targets, delete = delete)
            assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
            val res = check(ogD, SCHEMA_RULES, "square s { 3 4, 1 2 }", second.targets, delete)
            assertTrue(res.holds, "delete=$delete: ${res.asString()}")
        }
    }

    @Test
    fun top_level_extra_makes_check_fail_with_switch_on() {
        val ogD = targetGraph(discByLabel)
        val model = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle b r 6").targets
        assertTrue(check(ogD, CIRCLE_TO_DISC, "circle a r 5", model, delete = false).holds)
        val on = check(ogD, CIRCLE_TO_DISC, "circle a r 5", model, delete = true)
        assertFalse(on.holds, on.asString())
    }

    // --- 'unique domain' (David 30 Dec 2026, (3) and (4)): independent of the switch ---

    private val UNIQUE_CIRCLE = CIRCLE_TO_DISC.replace("domain s c: Circle", "unique domain s c: Circle")

    @Test
    fun sources_share_a_partner_without_unique() {
        val ogD = targetGraph(discByLabel)
        val res = run(ogD, CIRCLE_TO_DISC, "circle a r 5 circle a r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(1, res.targets.size)
        assertTrue(check(ogD, CIRCLE_TO_DISC, "circle a r 5 circle a r 5", res.targets, delete = false).holds)
    }

    @Test
    fun second_source_for_one_partner_is_an_error_with_unique() {
        val ogD = targetGraph(discByLabel)
        val res = run(ogD, UNIQUE_CIRCLE, "circle a r 5 circle a r 5")
        assertTrue(codes(res).contains("M2M-132"), res.issues.toString())
        val model = run(targetGraph(discByLabel), CIRCLE_TO_DISC, "circle a r 5").targets
        val chk = check(ogD, UNIQUE_CIRCLE, "circle a r 5 circle a r 5", model, delete = false)
        assertFalse(chk.holds, chk.asString())
    }

    // 'unique domain' in enforce: the ERROR comes before anything is built or changed for the second binding (its partner keeps its values)
    @Test
    fun unique_error_comes_before_the_binding_changes_anything() {
        val ogD = targetGraph(discByLabel)
        val res = run(ogD, UNIQUE_CIRCLE, "circle a r 5 circle a r 6")
        assertTrue(codes(res).contains("M2M-132"), res.issues.toString())
        assertTrue(codes(res).contains("M2M-118").not(), res.issues.toString())
        assertEquals(1, res.targets.size, res.targets.toString())
        assertEquals("5", props(res.targets[0].untyped, "size").toString())
    }

    // Q21 (David 31 Dec 2026, 22:41 CET): on a 'unique' domain of a value type, "only one" is counted by ==, so two equal values are one
    private val UNIQUE_VALUE = """
        top relation SquareToSheet {
          domain s sq: Square { name == n }
          domain d sh: Sheet { name == n  first == t1  second == t2 }
          where {
            relate SquareToTag { s := sq  d := t1 }
            relate SquareToTag { s := sq  d := t2 }
          }
        }
        relation SquareToTag {
          domain s q: Square { name == n }
          unique domain d t: Tag { text == n }
        }
    """

    @Test
    fun unique_value_domain_counts_equal_values_as_one() {
        val ogD = targetGraph(null)
        // enforce: the square relates to two Tag values, one at each place; they are equal, so 'unique' holds
        val res = run(ogD, UNIQUE_VALUE, "square s { 1 2 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(codes(res).contains("M2M-132").not(), res.issues.toString())
        val sheet = res.targets.single()
        assertEquals("s", props(props(sheet.untyped, "first"), "text").toString())
        assertEquals("s", props(props(sheet.untyped, "second"), "text").toString())
        // check on the result: holds
        val chk = check(ogD, UNIQUE_VALUE, "square s { 1 2 }", res.targets, delete = false)
        assertTrue(chk.holds, chk.asString())
        // a Tag that is not equal breaks 'unique': the square would relate to two different Tags (the relation itself also fails there)
        val ogT = ogD
        ogT.setProperty(ogT.toTypedObject(sheet.untyped, sheet.type), "second", ogT.createStructureValue("Tag".asPossiblyQualifiedName, mapOf("text" to ogT.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "x"))))
        assertFalse(check(ogD, UNIQUE_VALUE, "square s { 1 2 }", res.targets, delete = false).holds)
    }

    // Q24 (David 31 Dec 2026, 22:44 CET): with more than two domains, 'unique' on d is read per pair: each object of every other domain relates
    // to only one object of d
    @Test
    fun unique_with_three_domains_is_read_per_pair() {
        fun run3(label: String): M2MTransformResult {
            val text = """
                namespace example
                transform Three(s:${shapes.name.value}, t:${shapes.name.value}, d:${drawing.name.value}) {
                  top relation CirclesToDisc {
                    domain s c: Circle { name == n }
                    domain t c2: Circle { name == m }
                    unique domain d x: Disc { label == $label }
                  }
                }
            """.trimIndent()
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            return Agl.transform(
                M2mTransformString(text),
                typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("t") to shapes, DomainReference("d") to drawing),
                accessorMutators = mapOf(shapes.name to ogS, drawing.name to targetGraph(discByLabel)),
                domains = mapOf(DomainReference("s") to input("circle a r 1"), DomainReference("t") to input("circle x r 1 circle y r 1")),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference("d")
            )
        }
        // the disc depends on the s circle only: (a, x) and (a, y) give the one disc 'a'; each s and each t circle relates to one disc
        val shared = run3("n")
        assertTrue(shared.issues.errors.isEmpty(), shared.issues.toString())
        assertEquals(1, shared.targets.size, shared.targets.toString())
        // the disc depends on both: circle a of s would relate to the two discs 'ax' and 'ay', which 'unique' on d forbids for the pair (s, d)
        val perPair = run3("n + m")
        assertTrue(codes(perPair).contains("M2M-132"), perPair.issues.toString())
        assertEquals(1, perPair.targets.size, perPair.targets.toString())
    }

    // Q23 (David 31 Dec 2026): an extending rule may add 'unique' (it only narrows the extending rule); dropping it is a static ERROR (M2M-138)
    @Test
    fun an_extending_rule_may_add_unique() {
        val rules = """
            relation CircleToDiscBase {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
            top relation CircleToDisc : CircleToDiscBase {
              unique domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
        """
        val res = run(targetGraph(discByLabel), rules, "circle a r 5 circle a r 5")
        assertTrue(codes(res).contains("M2M-138").not(), res.issues.toString())
        assertTrue(codes(res).contains("M2M-132"), res.issues.toString())
    }

    // 'unique domain' on a mapping (its target written as a construction finds its partner as a relation's does): tested by enforce and check alike
    private val UNIQUE_CIRCLE_MAPPING = """
        top mapping CircleToDisc {
          unique domain s c: Circle { name == n  radius == Radius { number == r } }
          domain d t: Disc := Disc(label := n) { size := r }
        }
    """

    @Test
    fun second_source_for_one_mapping_partner_is_an_error_with_unique() {
        val ogD = targetGraph(discByLabel)
        val res = run(ogD, UNIQUE_CIRCLE_MAPPING, "circle a r 5 circle a r 5")
        assertTrue(codes(res).contains("M2M-132"), res.issues.toString())
        val shared = run(targetGraph(discByLabel), UNIQUE_CIRCLE_MAPPING.replace("unique ", ""), "circle a r 5 circle a r 5")
        assertTrue(shared.issues.errors.isEmpty(), shared.issues.toString())
        assertEquals(1, shared.targets.size, shared.targets.toString())
        val chk = check(ogD, UNIQUE_CIRCLE_MAPPING, "circle a r 5 circle a r 5", shared.targets, delete = false)
        assertFalse(chk.holds, chk.asString())
        assertTrue(check(ogD, UNIQUE_CIRCLE_MAPPING, "circle a r 5", shared.targets, delete = false).holds)
    }

    // recheck4 A1, recheck5 D (David 30 Dec 2026): check holds when some choice of partners for the whole transform holds. Circle a fits the discs
    // x and y, circle b only x (OnlyX); with a 'unique' circle side the first choice (a with x) leaves nothing for b, the next one (a with y) holds
    private val CHOICE_RULES = """
        top relation CircleToDiscOfSize {
          unique domain s c: Circle { name == n  radius == Radius { number == r } }
          domain d t: Disc { size == r }
          where { relate OnlyX { s := c  d := t } }
        }
        relation OnlyX {
          domain s c: Circle { name == 'b' }
          domain d t: Disc { label == 'x' }
        }
    """

    @Test
    fun check_tries_another_choice_of_partners_for_the_whole_transform() {
        val ogD = targetGraph(discByLabel)
        val model = run(ogD, CIRCLE_TO_DISC, "circle x r 5 circle y r 5").targets
        assertEquals(2, model.size)
        val res = check(ogD, CHOICE_RULES, "circle a r 5 circle b r 5", model, delete = false)
        assertTrue(res.holds, res.asString())
        // without the marker both circles may share d1
        assertTrue(check(ogD, CHOICE_RULES.replace("unique ", ""), "circle a r 5 circle b r 5", model, delete = false).holds)
        // three circles that need x and y cannot all have a partner of their own: no choice holds
        val none = check(ogD, CHOICE_RULES, "circle a r 5 circle b r 5 circle c r 5", model, delete = false)
        assertFalse(none.holds, none.asString())
        // David 31 Dec 2026: the limit is a parameter; with one choice only, the first choice fails and the WARNING says others were not tried
        val limited = check(ogD, CHOICE_RULES, "circle a r 5 circle b r 5", model, delete = false, maxChoices = 1)
        assertFalse(limited.holds, limited.asString())
        assertTrue(limited.issues.all.any { it.code?.value == "M2M-136" }, limited.issues.toString())
    }

    // C2a: a 'where' call whose source the called rule does not match is skipped (M2M-109); the caller's own target template still finds or builds
    // its object (before, the skip gave the target variable \$nothing, and circle a had no Disc)
    @Test
    fun skipped_where_call_leaves_the_binding_its_own_target() {
        val ogD = targetGraph(null)
        val res = run(ogD, CHOICE_RULES.replace("unique ", ""), "circle a r 5")
        assertTrue(codes(res).contains("M2M-109"), res.issues.toString())
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("5"), res.targets.map { o -> props(o.untyped, "size").toString() })
    }

    // enforce's choice of P (i) (recheck3 E1, recheck4 A1): a choice that check accepts on the target before the run is taken. Circle a fits the
    // discs x and y, circle b only x, and the circle side is 'unique' for both rules (they extend one rule and keep its marker, Q23); call by call, a would take x first and
    // b would then be the 'unique' ERROR; the choice that check accepts gives a y and b x
    private val CHOICE_BY_RULES = """
        abstract top rule CircleToDisc {
          unique domain s c: Circle
          domain d t: Disc
        }
        relation AToDisc : CircleToDisc {
          unique domain s c: Circle { name == 'a'  radius == Radius { number == r } }
          domain d t: Disc { size == r }
        }
        relation BToX : CircleToDisc {
          unique domain s c: Circle { name == 'b' }
          domain d t: Disc { label == 'x' }
        }
    """

    @Test
    fun enforce_takes_the_choice_of_partners_that_check_accepts() {
        val ogD = targetGraph(discByLabel)
        val model = run(ogD, CIRCLE_TO_DISC, "circle x r 5 circle y r 5").targets
        assertTrue(check(ogD, CHOICE_BY_RULES, "circle a r 5 circle b r 5", model, delete = false).holds)
        val res = run(ogD, CHOICE_BY_RULES, "circle a r 5 circle b r 5", model)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(codes(res).contains("M2M-119").not(), res.issues.toString())
        assertEquals(listOf("x/5", "y/5"), res.targets.map { o -> props(o.untyped, "label").toString() + "/" + props(o.untyped, "size").toString() })
    }

    // recheck3 E3, recheck6 H1: deleting can make a new extra, so deletion is repeated: the two Tables (inputs, also contained in the Schema) have no
    // source; once they are deleted the Schema matches the empty pattern of a top rule and has no source, so it is deleted in the next round
    @Test
    fun deletion_is_repeated_until_no_new_extra() {
        val ogD = targetGraph(null)
        val build = """
            top relation SquareToSchema {
              domain s sq: Square { name == n  point == ps }
              domain d sc: Schema { name == n  table == ts }
              where { relate all PointToTableByName { s := ps  d := ts } }
            }
            relation PointToTableByName {
              domain s p: Point { number == x }
              domain d t: Table { name == 'p' + x }
            }
        """
        val first = run(ogD, build, "square z { 1 2, 3 4 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val schema = first.targets.single()
        val tables = mutableListOf<TypedObject>().also { l -> ogD.forEachIndexed(ogD.getProperty(schema, "table")) { _, el -> l.add(el) } }
        assertEquals(2, tables.size)
        val rules = """
            top relation CircleToTable {
              domain s c: Circle { name == n }
              domain d t: Table { name == n }
            }
            top relation SquareToEmptySchema {
              domain s sq: Square { name == n }
              domain d sc: Schema { name == n  table == [ ] }
            }
        """
        val res = run(ogD, rules, "circle q r 1", listOf(schema) + tables, delete = true)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("q"), res.targets.map { props(it.untyped, "name").toString() }, res.targets.toString())
    }

    // enforce's choice of P (i) for a collection call (David 31 Dec 2026, 16:56 CET): the pairs of a 'relate all' come from the choice that check
    // accepts on the target before the run. Point 1 fits the discs 7 and 8, point 3 only 7, and the point side is 'unique' (both rules extend one and keep its marker, Q23);
    // element by element, point 1 would take 7 and point 3 would then be the 'unique' ERROR; the choice that check accepts gives 1 -> 8, 3 -> 7
    private val COLLECTION_CHOICE_RULES = """
        top relation SquareToBoard {
          domain s sq: Square { name == n  point == ps }
          domain d b: Board { name == n  disc == ds }
          where { relate all PointToDisc { s := ps  d := ds } }
        }
        abstract rule PointToDisc {
          unique domain s p: Point
          domain d t: Disc
        }
        relation OneToDisc : PointToDisc {
          unique domain s p: Point { number == '1'  number2 == y }
          domain d t: Disc { size == y }
        }
        relation ThreeToSeven : PointToDisc {
          unique domain s p: Point { number == '3' }
          domain d t: Disc { label == '7' }
        }
    """

    private val BUILD_BOARD = """
        top relation SquareToBoard {
          domain s sq: Square { name == n  point == ps }
          domain d b: Board { name == n  disc == ds }
          where { relate all PointToNamedDisc { s := ps  d := ds } }
        }
        relation PointToNamedDisc {
          domain s p: Point { number == x  number2 == y }
          domain d t: Disc { label == x  size == y }
        }
    """

    @Test
    fun enforce_takes_the_pairs_of_a_collection_call_that_check_accepts() {
        val ogD = targetGraph(null)
        val model = run(ogD, BUILD_BOARD, "square z { 7 2, 8 2 }")
        assertTrue(model.issues.errors.isEmpty(), model.issues.toString())
        assertEquals(1, model.targets.size)
        // the discs are held as a Set, the property's kind (not the List of the 'relate all' variable)
        assertTrue(props(model.targets[0].untyped, "disc") is Set<*>, props(model.targets[0].untyped, "disc").toString())
        val chk = check(ogD, COLLECTION_CHOICE_RULES, "square z { 1 2, 3 4 }", model.targets, delete = false)
        assertTrue(chk.holds, chk.asString())
        val res = run(ogD, COLLECTION_CHOICE_RULES, "square z { 1 2, 3 4 }", model.targets)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(1, res.targets.size, res.targets.toString())
        val discs = (props(res.targets[0].untyped, "disc") as Collection<*>).map { props(it, "label").toString() + "/" + props(it, "size").toString() }.sorted()
        assertEquals(listOf("7/2", "8/2"), discs)
    }
}
