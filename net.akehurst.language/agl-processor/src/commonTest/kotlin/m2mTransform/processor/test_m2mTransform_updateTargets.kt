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
              import std
              data Disc {
                constructor(val label: String)
                var size: String?
                val kind: String?
              }
              data Keyed {
                constructor(val idn label: String)
                var size: String?
              }
              data Drawing {
                constructor(val idn name: String)
                cmp var disc: List<Disc>
                cmp var main: Disc?
                cmp var keyed: Set<Keyed>
                cmp var plain: List<Plain>
                var tag: Set<String>
              }
              data Schema {
                constructor(val name: String)
                cmp var table: List<Table>
                cmp var archived: List<Table>
              }
              data Table {
                constructor(val name: String)
                var size: String?
              }
              data Plain {
                var label: String?
                var size: String?
              }
              data Owner {
                constructor(val name: String)
              }
              data Node {
                var label: String?
                cmp var child: Node?
              }
              data Part {
                constructor(val name: String)
                var size: String?
              }
              association {
                end owned cmp var part: List<Part>
                end owned ref var owner: Owner?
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

        val tableInSchema by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Schema", "name")
                    scope("Schema") {
                        identify("Table", "name")
                    }
                }
            }
        }

        val discInDrawing by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Drawing", "name")
                    scope("Drawing") {
                        identify("Disc", "label")
                    }
                }
            }
        }

        val partInOwner by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Owner", "name")
                    scope("Owner") {
                        identify("Part", "name")
                    }
                }
            }
        }

        const val PART_IN_OWNER = """
            top relation CircleToPart {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d p: Part { name == 'p'  size == r  owner == o }
              when { related CircleToOwner { s := c  d := o } }
            }
            top relation CircleToOwner {
              domain s c: Circle { name == n }
              domain d o: Owner { name == n }
            }
        """

        // CircleToDisc is a top rule, and CircleToDrawing places its target in 'main': the top binding of CircleToDisc waits for that
        fun placedDiscRules(drawingSource: String) = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
            top relation CircleToDrawing {
              domain s c: $drawingSource
              domain d dr: Drawing { name == n  main == m }
              where { relate CircleToDisc { s := c  d := m } }
            }
        """

        fun schemaRules(prop: String) = """
            top relation SquareToSchema {
              domain s sq: Square { name == n  point == ps }
              domain d sc: Schema { name == n  $prop == ts }
              where { relate all PointToTable { s := ps  d := ts } }
            }
            relation PointToTable {
              domain s p: Point { number == x  number2 == y }
              domain d t: Table { name == x  size == y }
            }
        """

        fun header(rules: String) =
            "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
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
    private fun props(o: Any?, name: String): Any? = (o as AsmStructure).getProperty(PropertyValueName(name))

    @Test
    fun membership_template_adds_to_the_existing_collection() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToDrawingDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d dr: Drawing { name == 'main'  disc == [ ... t: Disc { label == n  size == r } ... ] }
            }
        """
        val first = run(ogD, rules, "circle a r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, rules, "circle a r 5 circle b r 6", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        val discs = props(second.targets[0].untyped, "disc") as List<*>
        assertEquals(listOf("a", "b"), discs.map { props(it, "label").toString() })
        // enforcing again changes nothing
        val third = run(ogD, rules, "circle a r 5 circle b r 6", second.targets)
        assertTrue(third.issues.all.isEmpty(), third.issues.toString())
        val discs3 = props(third.targets[0].untyped, "disc") as List<*>
        assertEquals(2, discs3.size)
        discs.zip(discs3).forEach { (a, b) -> assertSame(a, b) }
    }

    @Test
    fun nested_object_in_single_property_is_updated() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d dr: Drawing { name == 'main'  main == Disc { label == n  size == r } }
            }
        """
        val first = run(ogD, rules, "circle a r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val disc = props(first.targets[0].untyped, "main")
        val second = run(ogD, rules, "circle a r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertSame(disc, props(second.targets[0].untyped, "main"))
        assertEquals("7", props(disc, "size").toString())
    }
    @Test
    fun two_templates_giving_the_same_idn_key_in_a_set_are_an_error() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n }
              domain d dr: Drawing { name == n  keyed == [ Keyed { label == 'x' }, Keyed { label == 'x' } ] }
            }
        """
        val res = run(ogD, rules, "circle a r 5")
        // the second template finds the object the first built (same 'idn' key, in the property being set): the Set would have one element,
        // which does not match the template of two (R9, DP52a)
        assertTrue(codes(res).contains("M2M-120"), res.issues.toString())
    }
    @Test
    fun object_placed_by_the_caller_is_found_in_its_scope() {
        val ogD = targetGraph(tableInSchema)
        val first = run(ogD, schemaRules("table"), "square s { 1 2, 3 4 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val tables = props(first.targets[0].untyped, "table") as List<*>
        val second = run(ogD, schemaRules("table"), "square s { 1 5, 3 4 }", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        val tables2 = props(second.targets[0].untyped, "table") as List<*>
        assertEquals(2, tables2.size)
        tables.zip(tables2).forEach { (a, b) -> assertSame(a, b) }
        assertEquals("5", props(tables2[0], "size").toString())
    }

    @Test
    fun object_with_the_identity_in_another_place_is_an_error() {
        val ogD = targetGraph(tableInSchema)
        val first = run(ogD, schemaRules("archived"), "square s { 1 2 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, schemaRules("table"), "square s { 1 2 }", first.targets)
        assertTrue(codes(second).contains("M2M-114"), second.issues.toString())
        assertEquals(1, (props(second.targets[0].untyped, "archived") as List<*>).size)
    }

    @Test
    fun top_binding_whose_template_an_input_object_matches_changes_nothing() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToPlain {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Plain { label == n  size == r }
            }
        """
        val plain = run(ogD, rules, "circle c r 5").targets[0]
        // DP58e Z1, Z2 (1) (David 30 Dec 2026): a top binding never waits for a place; an input object that already matches its target template is the partner
        val again = run(ogD, rules, "circle c r 5", listOf(plain))
        assertTrue(again.issues.all.isEmpty(), again.issues.toString())
        assertEquals(1, again.targets.size, text(again).toString())
        assertSame(plain.untyped, again.targets[0].untyped)
        assertSame(plain.untyped, again.record.values.first().alternatives[0][DomainReference("d")]!!.untyped)
    }

    @Test
    fun of_several_pivot_matches_the_one_that_already_matches_is_the_partner() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToPlain {
              pivot n: String
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Plain { label == n  size == r }
            }
        """
        val five = run(ogD, rules, "circle c r 5").targets[0]
        val nine = run(ogD, rules, "circle c r 9").targets[0]
        // DP53b (David 30 Dec 2026): the Plain with size 5 already matches the whole template, so it is the partner and nothing changes
        val same = run(ogD, rules, "circle c r 5", listOf(five, nine))
        assertTrue(same.issues.errors.isEmpty(), same.issues.toString())
        assertEquals(listOf("M2M-119"), codes(same))
        assertEquals("5", props(five.untyped, "size").toString())
        // neither matches the whole template: ambiguous
        val other = run(ogD, rules, "circle c r 7", listOf(five, nine))
        assertTrue(codes(other).contains("M2M-113"), other.issues.toString())
        assertEquals("5", props(five.untyped, "size").toString())
        assertEquals("9", props(nine.untyped, "size").toString())
    }

    @Test
    fun a_binding_whose_target_stops_matching_is_an_error_at_the_end() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToDrawing {
              domain s c: Circle { name == 'a' }
              domain d dr: Drawing { name == 'main'  disc == [ Disc { label == 'a' } ] }
            }
            top relation CircleToMore {
              domain s c: Circle { name == n }
              domain d dr: Drawing { name == 'main'  disc == [ ... Disc { label == n } ... ] }
            }
        """
        // DP52a (David 30 Dec 2026): CircleToMore adds 'b' to the list that CircleToDrawing describes exactly
        val res = run(ogD, rules, "circle a r 1 circle b r 2")
        assertTrue(codes(res).contains("M2M-121"), res.issues.toString())
    }

    @Test
    fun element_without_identity_is_used_only_if_it_matches_the_whole_template() {
        val ogD = targetGraph(null)
        val rules = """
            top relation CircleToPlain {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d dr: Drawing { name == 'main'  plain == [ ... Plain { label == n  size == r } ... ] }
            }
        """
        val first = run(ogD, rules, "circle a r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val a = (props(first.targets[0].untyped, "plain") as List<*>)[0]
        // David 30 Dec 2026: 'Plain' has no identity, so the existing element is used only for the binding whose template it matches; 'b' is added
        val second = run(ogD, rules, "circle a r 5 circle b r 6", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        val plains = props(second.targets[0].untyped, "plain") as List<*>
        assertEquals(listOf("a", "b"), plains.map { props(it, "label").toString() })
        assertSame(a, plains[0])
        assertEquals("5", props(a, "size").toString())
    }
    @Test
    fun owner_given_through_an_opposite_end_is_the_place() {
        val ogD = targetGraph(partInOwner)
        val first = run(ogD, PART_IN_OWNER, "circle a r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val owner = first.targets.first { it.type.typeName.value == "Owner" }
        fun parts(): List<Any?> = mutableListOf<Any?>().also { l -> ogD.forEachIndexed(ogD.getProperty(owner, "part")) { _, el -> l.add(el.untyped) } }
        val parts = parts()
        assertEquals(1, parts.size, text(first).toString())
        // the Part's identity is the one it has in its Owner, given by 'owner == o': without that it would be looked for as a top-level object (M2M-114)
        val second = run(ogD, PART_IN_OWNER, "circle a r 7", listOf(owner))
        assertTrue(second.issues.all.isEmpty(), second.issues.toString())
        val parts2 = parts()
        assertEquals(1, parts2.size, text(second).toString())
        assertSame(parts[0], parts2[0])
        assertEquals("7", props(parts[0], "size").toString())
    }


    @Test
    fun mapping_target_finds_and_updates_its_partner() {
        val ogD = targetGraph(discByLabel)
        val rules = """
            top mapping CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc := Disc(label := n) { size := r }
            }
        """
        val first = run(ogD, rules, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        // David 30 Dec 2026: a mapping target 'T(..) { .. }' finds its partner as a relation target does
        val second = run(ogD, rules, "circle c r 7", first.targets)
        assertTrue(second.issues.all.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        assertEquals("7", props(first.targets[0].untyped, "size").toString())
        val third = run(ogD, rules, "circle c r 7", second.targets)
        assertTrue(third.issues.all.isEmpty(), third.issues.toString())
        assertEquals(text(second), text(third))
    }

    // DP63a (David 30 Dec 2026): a top rule matches only input objects; if its source objects are only contained in the inputs, a WARNING
    @Test
    fun top_rule_whose_sources_are_only_contained_in_the_inputs_warns() {
        val rules = """
            top relation PointToTable {
              domain s p: Point { number == x  number2 == y }
              domain d t: Table { name == x  size == y }
            }
        """
        val res = run(targetGraph(null), rules, "square s { 1 2 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("M2M-122"), codes(res), res.issues.toString())
        assertEquals(emptyList(), text(res))
        // a rule whose source objects are nowhere: no WARNING
        val none = run(targetGraph(null), rules, "circle c r 5")
        assertEquals(emptyList(), codes(none), none.issues.toString())
    }

    // DP61 (David 30 Dec 2026): '$something' as the target of a 'relate all' asks only that partners exist and binds nothing;
    // the called rule says where each partner belongs (here nowhere: top level)
    @Test
    fun relate_all_with_something_target_builds_partners_without_binding() {
        val rules = """
            top relation SquareToSchema {
              domain s sq: Square { name == n  point == ps }
              domain d sc: Schema { name == n }
              where { relate all PointToTable { s := ps  d := ${'$'}something } }
            }
            relation PointToTable {
              domain s p: Point { number == x  number2 == y }
              domain d t: Table { name == x  size == y }
            }
        """
        val res = run(targetGraph(null), rules, "square s { 1 2, 3 4 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        // X6: the tables nobody owns are added at the top level, each with a WARNING
        assertEquals(listOf("M2M-123", "M2M-123"), codes(res), res.issues.toString())
        val t = text(res)
        assertEquals(3, t.size, t.toString())
        assertTrue(t[0].contains("Schema"), t.toString())
        assertTrue(t[1].contains("Table") && t[1].contains("'1'"), t.toString())
        assertTrue(t[2].contains("Table") && t[2].contains("'3'"), t.toString())
    }

    // DP59a (David 30 Dec 2026): two members of a ',' group that would be one element of a Set are an ERROR when built; '|' may merge
    @Test
    fun equal_members_into_a_set_are_an_error() {
        fun rules(sep: String) = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n }
              domain d dr: Drawing { name == n  tag == [ n $sep n ] }
            }
        """
        val res = run(targetGraph(null), rules(","), "circle c r 5")
        assertTrue(codes(res).contains("M2M-124"), res.issues.toString())
        val union = run(targetGraph(null), rules("|"), "circle c r 5")
        assertTrue(union.issues.errors.isEmpty(), union.issues.toString())
    }

    // DP59a narrowed by DP67a (David 30 Dec 2026): two equal elements that a 'relate all' puts into a Set are an ERROR only when the called rule's source side is 'unique'
    fun pointToKeyedRules(marker: String) = """
            top relation SquareToDrawing {
              domain s sq: Square { name == n  point == ps }
              domain d dr: Drawing { name == n  keyed == ks }
              where { relate all PointToKeyed { s := ps  d := ks } }
            }
            relation PointToKeyed {
              ${marker}domain s p: Point { number == x }
              domain d k: Keyed { label == 'k' }
            }
        """

    @Test
    fun relate_all_with_equal_elements_into_a_set_from_a_unique_source_side_is_an_error() {
        val rules = pointToKeyedRules("unique ")
        val res = run(targetGraph(null), rules, "square s { 1 2, 3 4 }")
        // the second point's binding finds the first point's Keyed (same idn) as its partner, so the 'unique' test of the chosen pair (M2M-132)
        // reports it before the Set would merge two elements (M2M-124); both are the one ERROR of DP67a (recheck6 F4)
        assertTrue(codes(res).contains("M2M-132") || codes(res).contains("M2M-124"), res.issues.toString())
        val one = run(targetGraph(null), rules, "square s { 1 2 }")
        assertTrue(one.issues.errors.isEmpty(), one.issues.toString())
    }

    @Test
    fun relate_all_with_equal_elements_into_a_set_share_the_element() {
        val res = run(targetGraph(null), pointToKeyedRules(""), "square s { 1 2, 3 4 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val t = text(res)
        assertEquals(1, t.size, t.toString())
        assertEquals(1, Regex("Keyed").findAll(t[0]).count(), t.toString())
    }

    // DP56a, DP62a (David 30 Dec 2026): the trace key includes the owned place; a top rule also called for a 'cmp' property builds two objects, with a WARNING
    @Test
    fun top_rule_also_called_for_an_owned_place_builds_two_objects() {
        val res = run(targetGraph(null), placedDiscRules("Circle { name == n }"), "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(codes(res).contains("M2M-125"), res.issues.toString())
        val t = text(res)
        assertEquals(2, t.size, t.toString())
        assertTrue(t.any { it.startsWith("drawing.Disc") || it.startsWith(":Disc") }, t.toString())
        assertTrue(t.any { it.contains("Drawing") && it.contains("main") && it.contains("Disc") }, t.toString())
    }

    // DP56a (David 30 Dec 2026): a 'where' call whose target is an element of a collection template ('disc == [ m ]') is placed in that 'cmp' property,
    // so its entry is an owned entry, as for a bare variable: a top rule also called for it builds two objects, with the DP62a WARNING
    @Test
    fun call_for_an_element_of_a_collection_template_gives_an_owned_place() {
        val rules = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
            top relation CircleToDrawing {
              domain s c: Circle { name == n }
              domain d dr: Drawing { name == n  disc == [ m ] }
              where { relate CircleToDisc { s := c  d := m } }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(codes(res).contains("M2M-125"), res.issues.toString())
        val t = text(res)
        assertEquals(2, t.size, t.toString())
        assertTrue(t.any { it.contains("Drawing") && it.contains("disc") && it.contains("Disc") }, t.toString())
    }

    // DP56a, DP62a (David 30 Dec 2026): a mapping's target construction that sets a 'cmp' property to a 'where' call's target ('main := m')
    // places the call's target there, as a relation's template does: a top rule also called for it builds two objects, with the WARNING
    @Test
    fun mapping_where_call_gives_the_place_its_construction_sets() {
        val rules = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
            top mapping CircleToDrawing {
              domain s c: Circle { name == n }
              domain d dr: Drawing := Drawing(name := n) { main := m }
              where { relate CircleToDisc { s := c  d := m } }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(codes(res).contains("M2M-125"), res.issues.toString())
        val t = text(res)
        assertEquals(2, t.size, t.toString())
        assertTrue(t.any { it.contains("Drawing") && it.contains("main") && it.contains("Disc") }, t.toString())
    }

    // J1 (a) with List order (c) (David 30 Dec 2026): source elements may share a partner (the Table's identity is its name in the Schema);
    // next to each other in source order they share its one place, with another partner between them an owned List cannot hold it twice (M2M-135)
    private val SHARED_TABLE_RULES = """
            top relation SquareToSchema {
              domain s sq: Square { name == n  point == ps }
              domain d sc: Schema { name == n  table == ts }
              where { relate all PointToNamedTable { s := ps  d := ts } }
            }
            relation PointToNamedTable {
              domain s p: Point { number == x }
              domain d t: Table { name == x }
            }
        """

    @Test
    fun shared_partner_next_in_source_order_has_one_place() {
        val ogD = targetGraph(tableInSchema)
        val res = run(ogD, SHARED_TABLE_RULES, "square s { 1 2, 1 3, 3 4 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val tables = props(res.targets[0].untyped, "table") as List<*>
        assertEquals(listOf("1", "3"), tables.map { props(it, "name").toString() }, text(res).toString())
    }

    @Test
    fun shared_partner_with_another_between_in_an_owned_list_is_an_error() {
        val res = run(targetGraph(tableInSchema), SHARED_TABLE_RULES, "square s { 1 2, 3 4, 1 5 }")
        assertTrue(codes(res).contains("M2M-135"), res.issues.toString())
    }

    // DP56a "Rule inside itself" (D7, recheck2 D8): a rule called again for the same source with a target object its running application built is an ERROR
    @Test
    fun rule_called_inside_itself_with_an_object_it_built_is_an_error() {
        val rules = """
            top relation CircleToNode {
              domain s c: Circle { name == n }
              domain d x: Node { label == n  child == y }
              where { relate Deeper { s := c  d := y } }
            }
            relation Deeper {
              domain s c: Circle { name == n }
              domain d x: Node { child == y }
              where { relate Deeper { s := c  d := y } }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(codes(res).contains("M2M-126"), res.issues.toString())
    }

    // DP58e Z2 (2) (David 30 Dec 2026): an input object contained in another is the partner of a top binding if the new object, put at that
    // object's own place, would have its identity (the Table's identity is given in its Schema)
    @Test
    fun contained_input_object_is_the_partner_by_its_identity_at_its_own_place() {
        val ogD = targetGraph(tableInSchema)
        val build = """
            top relation CircleToSchema {
              domain s c: Circle { name == n }
              domain d sc: Schema { name == 'S'  table == [ t ] }
              where { relate CircleToTable { s := c  d := t } }
            }
            relation CircleToTable {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Table { name == n  size == r }
            }
        """
        val first = run(ogD, build, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val schema = first.targets.single { it.type.typeName.value == "Schema" }
        val table = mutableListOf<TypedObject>().also { l -> ogD.forEachIndexed(ogD.getProperty(schema, "table")) { _, el -> l.add(el) } }.single()
        val topTable = """
            top relation CircleToTable {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Table { name == n  size == r }
            }
        """
        val second = run(ogD, topTable, "circle c r 7", listOf(schema, table))
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals("7", props(table.untyped, "size").toString())
        assertEquals(1, mutableListOf<Any>().also { l -> ogD.forEachIndexed(ogD.getProperty(schema, "table")) { _, el -> l.add(el) } }.size)
        assertEquals(2, second.targets.size, text(second).toString())
    }

    // DP58e Z3 with DP54a/DP64b: two top bindings whose target type has no identity, key or pivots each build their own object
    @Test
    fun top_bindings_without_identity_each_build_their_own_object() {
        val rules = """
            top relation CircleToPlainA {
              domain s c: Circle { name == n }
              domain d t: Plain { label == n }
            }
            top relation CircleToPlainB {
              domain s c: Circle { name == n }
              domain d t: Plain { label == n }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(2, res.targets.size, text(res).toString())
    }

    // DP58e X7: a rule that is not top but is chosen in place of a top rule has the top role: an input object that matches its template is its partner
    @Test
    fun extending_rule_chosen_for_a_top_rule_has_the_top_role() {
        val ogD = targetGraph(null)
        val rules = """
            abstract top rule CircleToThing {
              domain s c: Circle
              domain d t: Plain
            }
            relation CircleToPlain : CircleToThing {
              domain s c: Circle { name == n }
              domain d t: Plain { label == n }
            }
        """
        val first = run(ogD, rules, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        assertEquals(1, first.targets.size, text(first).toString())
        val second = run(ogD, rules, "circle c r 5", first.targets)
        assertTrue(second.issues.all.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, text(second).toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
    }

    // DP55a (David 30 Dec 2026): a 'when' call is true only when no unit that is not finished could still break the partner; here a later top rule
    // changes the Disc so that it no longer matches, so the asking binding waits, and is then false (before: true, and an ERROR at the end re-check)
    @Test
    fun when_waits_while_a_later_unit_could_break_the_partner() {
        val ogD = targetGraph(discByLabel)
        val existing = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        assertTrue(existing.issues.errors.isEmpty(), existing.issues.toString())
        val rules = """
            top relation AskFirst {
              domain s c: Circle { name == n }
              domain d p: Plain { label == n }
              when { related CircleDisc5 { s := c  d := ${'$'}something } }
            }
            relation CircleDisc5 {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == '5' }
            }
            top relation Later {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == '9' }
            }
        """
        val res = run(ogD, rules, "circle c r 5", existing.targets)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals("9", props(existing.targets[0].untyped, "size").toString())
        assertTrue(res.targets.none { it.type.typeName.value == "Plain" }, text(res).toString())
    }

    // DP65a (David 30 Dec 2026): a 'when' call that binds a partner gives one binding for each partner, also for partners that come after it was first asked
    @Test
    fun binding_when_call_gives_a_binding_for_each_partner() {
        val rules = """
            top relation Copy {
              domain s c: Circle { name == n }
              domain d p: Plain { label == n  size == x.size }
              when { related AnyDisc { s := c  d := x } }
            }
            relation AnyDisc {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
            top relation DiscA {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == 'a' }
            }
            top relation DiscB {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == 'b' }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val plains = res.targets.filter { it.type.typeName.value == "Plain" }.map { props(it.untyped, "size").toString() }.sorted()
        assertEquals(listOf("a", "b"), plains, text(res).toString())
    }

    // DP65a (David 31 Dec 2026, "as Part III"): every binding call in a 'when' gives bindings: with two binding calls, a binding for each combination
    // of partners (two Discs for each call: four Plains)
    @Test
    fun two_binding_when_calls_give_a_binding_for_each_combination() {
        val rules = """
            top relation Copy {
              domain s c: Circle { name == n }
              domain d p: Plain { label == n  size == x.size + y.size }
              when { related AnyDisc { s := c  d := x } and related AnyDisc2 { s := c  d := y } }
            }
            relation AnyDisc {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
            relation AnyDisc2 {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
            top relation DiscA {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == 'a' }
            }
            top relation DiscB {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == 'b' }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val plains = res.targets.filter { it.type.typeName.value == "Plain" }.map { props(it.untyped, "size").toString() }.sorted()
        assertEquals(listOf("aa", "ab", "ba", "bb"), plains, text(res).toString())
    }

    // DP65a (David 30 Dec 2026): a binding call whose partner a later top rule builds gives a further binding once the partner is there, in either
    // rule order; the first answer (no partner yet) is not a final 'false', so the end re-check (B5) reports nothing (before: M2M-112 when Ask came first)
    @Test
    fun binding_call_partner_built_by_a_later_rule_gives_a_further_binding_in_either_order() {
        val ask = """
            top relation Ask {
              domain s c: Circle { name == n }
              domain d p: Plain { label == n }
              when { related AnyDisc { s := c  d := x } and x.size == '9' }
            }
        """
        val rest = """
            relation AnyDisc {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
            top relation Later {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == '9' }
            }
        """
        for (rules in listOf(ask + rest, rest + ask)) {
            val res = run(targetGraph(discByLabel), rules, "circle c r 5")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            assertEquals(1, res.targets.count { it.type.typeName.value == "Plain" }, text(res).toString())
        }
    }

    // DP65a (David 31 Dec 2026): a partner that appears later gives a further binding for a called rule too. CopyTo is called by the Drawing's rule, before
    // the Disc b exists; when Disc b is there, CopyTo gets a further binding, which sets the tag of the same Drawing (the application it belongs to)
    @Test
    fun later_partner_gives_a_further_binding_of_a_called_rule() {
        val rules = """
            top relation CircleToDrawing {
              domain s c: Circle { name == n }
              domain d dr: Drawing { name == n }
              where { relate Tags { s := c  d := dr } }
            }
            relation Tags {
              domain s c: Circle { name == n }
              domain d dr: Drawing { tag == [ ... x.size ... ] }
              when { related AnyDisc { s := c  d := x } }
            }
            relation AnyDisc {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
            top relation DiscA {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == 'a' }
            }
            top relation DiscB {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == 'b' }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val dr = res.targets.single { it.type.typeName.value == "Drawing" }
        assertEquals(listOf("a", "b"), (props(dr.untyped, "tag") as Collection<*>).map { it.toString() }.sorted(), text(res).toString())
    }

    // DP66a (David 30 Dec 2026): an expression in a 'when' that reads a target object waits while a unit that is not finished can still set what it reads
    @Test
    fun when_expression_reading_the_target_waits_for_later_units() {
        val ogD = targetGraph(discByLabel)
        val existing = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        val rules = """
            top relation AskSize {
              domain s c: Circle { name == n }
              domain d p: Plain { label == n }
              when { related AnyDisc { s := c  d := x } and x.size == '5' }
            }
            relation AnyDisc {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
            top relation Later {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n  size == '9' }
            }
        """
        val res = run(ogD, rules, "circle c r 5", existing.targets)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.targets.none { it.type.typeName.value == "Plain" }, text(res).toString())
    }

    // DP55a/DP66a (David 31 Dec 2026): "could still set" is judged per binding unit, by values: only the asking unit is left out, so another binding of the
    // same rule counts. Here each binding asks whether the other Disc's size is '1' and sets its own Disc's size to '0' (both '1' before): the two
    // bindings wait for each other (a closed group), and as the present values would make both true, no answer is justified (D1 (4)): an ERROR for
    // both, in either order (before: the first to run won, without an ERROR)
    @Test
    fun bindings_of_one_rule_that_set_what_the_other_reads_are_an_error_in_any_order() {
        for (order in listOf("circle a circle b connect a to b connect b to a", "circle a circle b connect b to a connect a to b")) {
            val ogD = targetGraph(discByLabel)
            val existing = run(ogD, CIRCLE_TO_DISC, "circle a r 1 circle b r 1")
            assertTrue(existing.issues.errors.isEmpty(), existing.issues.toString())
            // Keep makes the existing Discs partners of bindings first ('related' asks the target model as the bindings made it)
            val rules = """
                top relation Keep {
                  domain s c: Circle { name == n }
                  domain d t: Disc { label == n }
                }
                top relation Swap {
                  domain s k: Connection { source == a  target == b }
                  domain d t: Disc { label == a  size == '0' }
                  when { related Other { s := k  d := x } and x.size == '1' }
                }
                relation Other {
                  domain s k: Connection { target == b }
                  domain d t: Disc { label == b }
                }
            """
            val res = run(ogD, rules, order, existing.targets)
            assertEquals(2, codes(res).count { it == "M2M-134" }, "$order: ${res.issues}")
            assertEquals(listOf("1", "1"), existing.targets.map { props(it.untyped, "size").toString() }, order)
        }
    }

    // DP55a, D1 (3), (4): the same circle through a call whose template reads the size: each binding's partner could be broken by the other binding,
    // and in a closed group a possible break counts like a 'not', so no answer is justified: an ERROR for both, in either order (before: false for
    // both, without an ERROR)
    @Test
    fun call_partners_that_the_other_binding_could_break_are_an_error_in_any_order() {
        for (order in listOf("circle a circle b connect a to b connect b to a", "circle a circle b connect b to a connect a to b")) {
            val ogD = targetGraph(discByLabel)
            val existing = run(ogD, CIRCLE_TO_DISC, "circle a r 1 circle b r 1")
            val rules = """
                top relation Keep {
                  domain s c: Circle { name == n }
                  domain d t: Disc { label == n }
                }
                top relation Swap {
                  domain s k: Connection { source == a  target == b }
                  domain d t: Disc { label == a  size == '0' }
                  when { related OtherOne { s := k  d := ${'$'}something } }
                }
                relation OtherOne {
                  domain s k: Connection { target == b }
                  domain d t: Disc { label == b  size == '1' }
                }
            """
            val res = run(ogD, rules, order, existing.targets)
            assertEquals(2, codes(res).count { it == "M2M-134" }, "$order: ${res.issues}")
            assertEquals(listOf("1", "1"), existing.targets.map { props(it.untyped, "size").toString() }, order)
        }
    }

    // DP55a/DP66a (David 31 Dec 2026): judged by values, a binding waits only for the bindings of the same rule that could set what it reads. Binding a->b
    // reads Disc b, which no other binding sets, so it does not wait; binding c->a reads Disc a, which a->b sets to '0', so it waits for a->b and is then
    // false. The same result in either order (before: with c->a first it read '1' and applied, and the end re-check reported an ERROR)
    @Test
    fun binding_waits_only_for_bindings_of_its_rule_that_could_set_what_it_reads() {
        for (order in listOf("circle a circle b circle c connect c to a connect a to b", "circle a circle b circle c connect a to b connect c to a")) {
            val ogD = targetGraph(discByLabel)
            val existing = run(ogD, CIRCLE_TO_DISC, "circle a r 1 circle b r 1 circle c r 1")
            assertTrue(existing.issues.errors.isEmpty(), existing.issues.toString())
            // Keep makes the existing Discs partners of bindings first ('related' asks the target model as the bindings made it)
            val rules = """
                top relation Keep {
                  domain s c: Circle { name == n }
                  domain d t: Disc { label == n }
                }
                top relation Swap {
                  domain s k: Connection { source == a  target == b }
                  domain d t: Disc { label == a  size == '0' }
                  when { related Other { s := k  d := x } and x.size == '1' }
                }
                relation Other {
                  domain s k: Connection { target == b }
                  domain d t: Disc { label == b }
                }
            """
            val res = run(ogD, rules, order, existing.targets)
            assertTrue(res.issues.errors.isEmpty(), "$order: ${res.issues}")
            assertEquals(listOf("0", "1", "1"), existing.targets.map { props(it.untyped, "size").toString() }, order)
        }
    }

    // DP58e Z7 (David 30 Dec 2026): the trace key of a binding applied as top includes the owned place its own template gives ('owner == o' through the
    // composite opposite end 'part'); a call that puts the same source at that same place has the same entry, so one Part is built, also for a type
    // without identity, whichever comes first
    private fun ownerCallsPartRules(callFirst: Boolean): String {
        val owner = """
            top relation CircleToOwner {
              domain s c: Circle { name == n }
              domain d o: Owner { name == n }
            }
        """
        val part = """
            top relation CircleToPart {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d p: Part { name == 'p'  size == r  owner == o }
              when { related CircleToOwner { s := c  d := o } }
            }
        """
        val call = """
            top relation CircleToOwnerParts {
              domain s c: Circle { name == n }
              domain d o: Owner { part == [ p ] }
              when { related CircleToOwner { s := c  d := o } }
              where { relate CircleToPart { s := c  d := p } }
            }
        """
        return if (callFirst) owner + call + part else owner + part + call
    }

    @Test
    fun top_binding_and_call_at_the_same_place_have_one_entry() {
        for (callFirst in listOf(true, false)) {
            val ogD = targetGraph(null)
            val res = run(ogD, ownerCallsPartRules(callFirst), "circle a r 5")
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            assertTrue(codes(res).contains("M2M-125").not(), res.issues.toString())
            val owner = res.targets.single { it.type.typeName.value == "Owner" }
            val parts = mutableListOf<Any?>().also { l -> ogD.forEachIndexed(ogD.getProperty(owner, "part")) { _, el -> l.add(el.untyped) } }
            assertEquals(1, parts.size, "callFirst=$callFirst " + text(res).toString())
        }
    }
}
