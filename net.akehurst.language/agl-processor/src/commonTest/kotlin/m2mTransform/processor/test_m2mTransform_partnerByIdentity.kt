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
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmStructureSimple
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
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Identity design v5.1 rule 11 and Part D (Part III "Partner by identity", stage E of the identity code): the partner of a binding is the object with the
 * same identity definition and qualified identity as the object the template would build at its place (objects built earlier in the run included, Q17),
 * whatever its runtime type (DP96a: a subtype is updated; DP99a: another type is an ERROR); at the end of the run the target's identities are computed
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

    // rule 7 at the end of the run: a target that holds two objects with one qualified identity is a duplicate ERROR
    @Test
    fun duplicates_in_the_target_are_reported_at_the_end_of_the_run() {
        val ogD = targetGraph()
        val a = run(ogD, CIRCLE_TO_DISC, "circle c r 5")
        val b = run(ogD, CIRCLE_TO_DISC, "circle c r 6")
        val res = run(ogD, CIRCLE_TO_DISC, "circle d r 7", a.targets + b.targets)
        assertEquals(listOf("REF-077"), res.issues.errors.map { it.code?.value }, res.issues.toString())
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
