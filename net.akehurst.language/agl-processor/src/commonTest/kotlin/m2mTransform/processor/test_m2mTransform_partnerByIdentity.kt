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
import net.akehurst.language.agl.m2mTransform.processor.interpreter.PartnerAnswer
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Identity design v5.1 rule 11 and Part D (Part III "Partner by identity", stage E of the identity code): the partner of a binding is the object with the
 * same identity definition and qualified identity as the object the template would build at its place (objects built earlier in the run included, Q17),
 * whatever its runtime type (DP96a: a subtype is updated; DP99a: another type is an ERROR with the deletion switch off, and is replaced with it on); at the end of the run the target's identities are computed
 * with the owners the objects have, kept, and duplicates are reported (rule 7).
 */
class test_m2mTransform_partnerByIdentity {

    private companion object {
        val TYPES = """
            namespace drawing
              import std
              data Disc {
                constructor(val label: String)
                var size: String?
              }
              data BigDisc : Disc {
                constructor(val label: String)
              }
              data Schema {
                constructor(val name: String)
                cmp var table: List<Table>
              }
              data Table {
                constructor(val name: String)
                var size: String?
              }
              data BigTable : Table {
                constructor(val name: String)
              }
              data Holder {
                constructor(val name: String)
                cmp var disc: Disc
              }
              data Box {
                constructor(val name: String)
              }
              data Shelf {
                constructor(val name: String, cmp val box: Box)
              }
              data Crate {
                constructor(val name: String, cmp val box: Box)
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }

        // a Table is unique in its Schema: its uniqueness parent is the Schema (rule 6, by the scope block)
        val refs by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Disc", "label")
                    identify("Schema", "name")
                    identify("Holder", "name")
                    identify("Shelf", "name")
                    identify("Crate", "name")
                    scope("Shelf") {
                        identify("Box", "name")
                    }
                    scope("Schema") {
                        identify("Table", "name")
                    }
                }
            }
        }

        fun header(rules: String) = "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        fun targetGraph(r: CrossReferenceDomain? = refs): ObjectGraphAccessorMutator =
            objectGraphSimpleAsm(drawing, r, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        fun run(ogD: ObjectGraphAccessorMutator, rules: String, source: String, existing: List<TypedObject> = emptyList(), deleteUnmatched: Boolean = false) = Agl.transform(
            M2mTransformString(header(rules)),
            typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
            accessorMutators = mapOf(shapes.name to objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()), drawing.name to ogD),
            domains = mapOf(DomainReference("s") to input(source), DomainReference("d") to existing),
            ruleArguments = emptyMap(),
            targetDomainReference = DomainReference("d"),
            deleteUnmatched = deleteUnmatched
        )

        fun codes(res: M2MTransformResult) = res.issues.all.mapNotNull { it.code?.value }

        fun prop(o: Any?, name: String): Any? = (o as AsmStructure).getProperty(PropertyValueName(name))

        const val CIRCLE_TO_DISC = """
            top relation CircleToDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: Disc { label == n  size == r }
            }
        """

        const val CIRCLE_TO_BIG_DISC = """
            top relation CircleToBigDisc {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d t: BigDisc { label == n  size == r }
            }
        """

        /** PointToTable, with a BigTable for the point numbered 3 */
        const val POINT_3_TO_BIG_TABLE = """
            relation PointToBigTable : PointToTable {
              domain s p: Point { number == '3'  number2 == y }
              domain d t: BigTable { name == '3'  size == y }
            }
        """

        const val CIRCLE_TO_HOLDER = """
            top relation CircleToHolder {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d h: Holder { name == n  disc == Disc { label == n  size == r } }
            }
        """

        const val CIRCLE_TO_HOLDER_BIG = """
            top relation CircleToHolder {
              domain s c: Circle { name == n  radius == Radius { number == r } }
              domain d h: Holder { name == n  disc == BigDisc { label == n  size == r } }
            }
        """

        const val SQUARE_TO_SCHEMA = """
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
    }

    // Q17: two bindings that give the same identity share one target object, also when it was built in this run
    @Test
    fun two_rules_giving_the_same_identity_share_the_object_built_in_the_run() {
        val rules = CIRCLE_TO_DISC + """
            top relation CircleToDiscAgain {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
        """
        val res = run(targetGraph(), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(1, res.targets.size, res.targets.toString())
    }

    // an object template in a constructor argument is built before its owner; once the owner is built the object stands in it, and its identity is the
    // one at that place (rule 6: the Shelf is its uniqueness parent): a later search for the identity it had before (no parent) does not find it
    @Test
    fun object_built_for_a_constructor_argument_has_the_identity_of_its_place_once_its_owner_is_built() {
        val rules = """
            top relation CircleToShelf {
              domain s c: Circle { name == n }
              domain d h: Shelf { name == n  box == Box { name == n } }
            }
            top relation CircleToCrate {
              domain s c: Circle { name == n }
              domain d k: Crate { name == n  box == Box { name == n } }
            }
        """
        val res = run(targetGraph(), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val shelf = res.targets.map { it.untyped }.single { (it as AsmStructure).typeName.value == "Shelf" }
        val crate = res.targets.map { it.untyped }.single { (it as AsmStructure).typeName.value == "Crate" }
        assertNotSame(prop(shelf, "box"), prop(crate, "box"))
    }

    // the search by identity (rule 11) judges each object at its place now: an object built without a container has the identity without a parent there;
    // once its owner is built it stands in it, and its identity (the Shelf is its uniqueness parent) is moved in the index
    @Test
    fun identity_of_an_object_is_moved_in_the_index_when_the_object_is_placed() {
        val og = targetGraph()
        val partners = M2mTargetPartners(og, emptyList())
        fun str(v: String) = og.toTypedObject(AsmPrimitiveSimple.stdString(v), StdLibDefault.AnyType)
        val box = AsmStructureSimple(QualifiedName("drawing.Box")).also { it.setProperty(PropertyValueName("name"), og.untyped(str("c"))) }
        val boxType = og.typeFor(box, StdLibDefault.AnyType)
        val args = mapOf("name" to str("c"))
        partners.built(og.toTypedObject(box, StdLibDefault.AnyType), null)
        val beforePlaced = partners.find(boxType, args, null, null, emptyMap(), null)
        assertIs<PartnerAnswer.Found>(beforePlaced)
        assertSame(box, og.untyped(beforePlaced.partner))
        val shelf = AsmStructureSimple(QualifiedName("drawing.Shelf")).also {
            it.setProperty(PropertyValueName("name"), og.untyped(str("c")))
            it.setProperty(PropertyValueName("box"), box)
        }
        val shelfT = og.toTypedObject(shelf, StdLibDefault.AnyType)
        partners.built(shelfT, null)
        val atShelf = partners.find(boxType, args, shelfT, "box", emptyMap(), null)
        assertIs<PartnerAnswer.Found>(atShelf)
        assertSame(box, og.untyped(atShelf.partner))
        assertEquals(PartnerAnswer.None(true), partners.find(boxType, args, null, null, emptyMap(), null))
        assertEquals(listOf(shelf), partners.builtTop().map { og.untyped(it) })
    }

    // rule 6: a Table's uniqueness parent is its Schema, so tables with one name in two schemas are not the same and not duplicates
    @Test
    fun equal_names_under_two_parents_are_two_objects_and_no_duplicates() {
        val ogD = targetGraph()
        val res = run(ogD, SQUARE_TO_SCHEMA, "square a { 1 2 } square b { 1 3 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(2, res.targets.size)
        val ta = (prop(res.targets[0].untyped, "table") as List<*>).single()
        val tb = (prop(res.targets[1].untyped, "table") as List<*>).single()
        // Part D: the identities kept at the end of the run have the Schema as the uniqueness parent
        val ia = (ta as AsmStructureSimple).objectIdentity as ObjectIdentity.Known
        val ib = (tb as AsmStructureSimple).objectIdentity as ObjectIdentity.Known
        assertNotEquals(ia.qualified, ib.qualified)
        assertEquals(listOf("a", "1"), ia.qualified.path { it::class.simpleName ?: "?" })
    }

    // rule 11: enforcing again finds each table in its schema's partner and updates it
    @Test
    fun tables_are_found_in_their_schema() {
        val ogD = targetGraph()
        val first = run(ogD, SQUARE_TO_SCHEMA, "square a { 1 2 } square b { 1 3 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, SQUARE_TO_SCHEMA, "square a { 1 7 } square b { 1 8 }", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(2, second.targets.size)
        val ta = (prop(second.targets[0].untyped, "table") as List<*>).single()
        assertSame((prop(first.targets[0].untyped, "table") as List<*>).single(), ta)
        assertEquals("7", prop(ta, "size").toString())
        assertEquals("8", prop((prop(second.targets[1].untyped, "table") as List<*>).single(), "size").toString())
    }

    // DP96a: a partner of a subtype of the template's type is kept and updated
    @Test
    fun partner_of_a_subtype_is_updated() {
        val ogD = targetGraph()
        val first = run(ogD, CIRCLE_TO_BIG_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, CIRCLE_TO_DISC, "circle c r 7", first.targets)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size)
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
        assertEquals("7", prop(second.targets[0].untyped, "size").toString())
    }

    // DP99a, switch off: a partner whose runtime type is not the template's type or a subtype is an ERROR, nothing changes
    @Test
    fun partner_of_another_type_is_an_error_with_the_switch_off() {
        val ogD = targetGraph()
        val first = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, CIRCLE_TO_BIG_DISC, "circle c r 7", first.targets)
        assertTrue(codes(second).contains("M2M-116"), second.issues.toString())
        assertEquals("5", prop(first.targets[0].untyped, "size").toString())
    }

    // DP99a, switch on: a top-level partner of another type is replaced by the new object, at its position in the result, and deleted
    @Test
    fun partner_of_another_type_is_replaced_with_the_switch_on() {
        val ogD = targetGraph()
        val first = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, CIRCLE_TO_BIG_DISC, "circle c r 7", first.targets, deleteUnmatched = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, second.targets.toString())
        val t = second.targets[0].untyped as AsmStructure
        assertNotSame(first.targets[0].untyped, t)
        assertEquals("BigDisc", t.qualifiedTypeName.last.value)
        assertEquals("7", prop(t, "size").toString())
    }

    // DP99a, switch on: an element of an owned List is replaced at its position; the other elements stay
    @Test
    fun element_of_another_type_is_replaced_at_its_position() {
        val ogD = targetGraph()
        val first = run(ogD, SQUARE_TO_SCHEMA, "square a { 1 2, 3 4, 5 6 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val before = prop(first.targets[0].untyped, "table") as List<*>
        val second = run(ogD, SQUARE_TO_SCHEMA + POINT_3_TO_BIG_TABLE, "square a { 1 2, 3 8, 5 6 }", first.targets, deleteUnmatched = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        assertEquals(1, second.targets.size, second.targets.toString())
        val after = prop(second.targets[0].untyped, "table") as List<*>
        assertEquals(3, after.size, after.toString())
        assertSame(before[0], after[0])
        assertSame(before[2], after[2])
        assertNotSame(before[1], after[1])
        assertEquals("BigTable", (after[1] as AsmStructure).qualifiedTypeName.last.value)
        assertEquals("8", prop(after[1], "size").toString())
        // Part D: no duplicate of the replaced object
        assertEquals(emptyList(), codes(second).filter { it == "REF-077" })
    }

    // DP99a, switch on: another binding relates to the old object, so it cannot be deleted: an ERROR, it stays at its place, the new one is not in the result
    @Test
    fun replaced_partner_that_another_binding_relates_to_is_an_error() {
        val ogD = targetGraph()
        val first = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, CIRCLE_TO_DISC + CIRCLE_TO_BIG_DISC, "circle c r 5", first.targets, deleteUnmatched = true)
        assertEquals(listOf("M2M-141"), second.issues.errors.map { it.code?.value }, second.issues.toString())
        assertEquals(1, second.targets.size, second.targets.toString())
        assertSame(first.targets[0].untyped, second.targets[0].untyped)
    }

    // DP99a, switch on: the old object is held in a non-nullable single-valued property, so it cannot be replaced: an ERROR at the search, nothing changed
    @Test
    fun partner_of_another_type_held_by_a_non_nullable_single_property_is_an_error_at_the_search() {
        val ogD = targetGraph()
        val first = run(ogD, CIRCLE_TO_HOLDER, "circle c r 5")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val disc = prop(first.targets[0].untyped, "disc")
        val second = run(ogD, CIRCLE_TO_HOLDER_BIG, "circle c r 7", first.targets, deleteUnmatched = true)
        assertTrue(codes(second).contains("M2M-140"), second.issues.toString())
        assertSame(disc, prop(first.targets[0].untyped, "disc"))
        assertEquals("5", prop(disc, "size").toString())
    }

    // rule 7 at the end of the run: a target that holds two objects with one qualified identity is a duplicate ERROR
    @Test
    fun duplicates_in_the_target_are_reported_at_the_end_of_the_run() {
        val ogD = targetGraph()
        val a = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        val b = run(ogD, CIRCLE_TO_DISC, "circle c r 6")
        val res = run(ogD, CIRCLE_TO_DISC, "circle d r 7", a.targets + b.targets)
        assertEquals(listOf("REF-077"), res.issues.errors.map { it.code?.value }, res.issues.toString())
    }

    // Part III: check makes the same duplicate check (rule 7) as enforce: a checked direction whose model holds two objects with one identity is an ERROR
    @Test
    fun check_reports_duplicates_in_the_direction_checked() {
        val ogD = targetGraph()
        val a = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        val b = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        val m2m = Agl.m2mTransformDomain(M2mTransformString(header(CIRCLE_TO_DISC)), mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing)).asm!!
        fun check(targets: List<TypedObject>) = Agl.checkDomain(
            m2m,
            accessorMutators = mapOf(shapes.name to objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()), drawing.name to ogD),
            domains = mapOf(DomainReference("s") to input("circle c r 5"), DomainReference("d") to targets),
            directions = setOf(DomainReference("d"))
        )
        val one = check(a.targets)
        assertTrue(one.holds, one.asString())
        val two = check(a.targets + b.targets)
        assertEquals(listOf("REF-077"), two.issues.errors.map { it.code?.value }, two.issues.toString())
        assertTrue(two.holds.not())
    }

    // without a references definition only 'idn' gives an identity, so nothing is compared by identity
    @Test
    fun without_identity_each_top_binding_builds_its_own_object() {
        val rules = CIRCLE_TO_DISC + """
            top relation CircleToDiscAgain {
              domain s c: Circle { name == n }
              domain d t: Disc { label == n }
            }
        """
        val res = run(targetGraph(null), rules, "circle c r 5")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(2, res.targets.size, res.targets.toString())
    }
}
