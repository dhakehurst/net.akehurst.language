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
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * DP114a, DP115a, DP116a (David 1 January 2027; Part III "Partner by identity", DP114 review A3-A9, sentence check S1-S6, T1): a replacement
 * (DP99a, deletion switch on) that is not followed by deletion is undone, in reverse order, in four steps: the old object takes its place again,
 * objects under the new one that the run did not build (or that were roots) stay, what leaves the result is released, and links the new object took
 * are given back. While an object is replaced, a write that gives it, or anything under it, another owned place is an ERROR (EXP-162).
 */
class test_m2mTransform_replacementUndo {

    private companion object {
        val TYPES = """
            namespace d
              import std
              data Base {
                constructor(val name: String)
              }
              data A : Base {
                constructor(val name: String)
                cmp var part: Tag?
              }
              data B : Base {
                constructor(val name: String)
                cmp var part: Tag?
              }
              data C : Base {
                constructor(val name: String)
              }
              data Tag {
                constructor(val name: String)
              }
              data Sys {
                constructor(val name: String)
                cmp var k: K?
                cmp var box: Box?
                cmp var old: Base?
                cmp var onlyA: A?
              }
              data K {
                constructor(val name: String)
                ref var r: Base?
                ref var tg: Tag?
              }
              data K2 {
                constructor(val name: String)
                ref var a: A?
              }
              data Box {
                constructor(val name: String)
                cmp var item: Base?
              }
              data Person {
                constructor(val name: String)
              }
              data Vehicle {
                constructor(val name: String)
              }
              data Car : Vehicle {
                constructor(val name: String)
              }
              data Truck : Vehicle {
                constructor(val name: String)
              }
              data Van : Vehicle {
                constructor(val name: String)
              }
              association { end ref var car: Vehicle?  end ref var owner: Person? }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val target by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Target"), SentenceContextAny(), TypesString(TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }
        val refs by lazy {
            crossReferenceDomain("Target") {
                declarationsFor("d") {
                    identify("Base", "name")
                    identify("Tag", "name")
                    identify("Sys", "name")
                    identify("K", "name")
                    identify("Box", "name")
                    identify("Person", "name")
                    identify("Vehicle", "name")
                    identify("K2", "name")
                    reference("K2") { property("a", listOf("A"), null) }
                }
            }
        }

        fun header(rules: String) = "namespace example\ntransform T(s:${shapes.name.value}, d:${target.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        fun targetGraph(): ObjectGraphAccessorMutator = objectGraphSimpleAsm(target, refs, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        fun ObjectGraphAccessorMutator.new(type: String, name: String): TypedObject =
            createStructureValue("d.$type".asPossiblyQualifiedName, mapOf("name" to toTypedObject(AsmPrimitiveSimple.stdString(name), StdLibDefault.AnyType)))

        fun run(ogD: ObjectGraphAccessorMutator, rules: String, existing: List<TypedObject>) = Agl.transform(
            M2mTransformString(header(rules)),
            typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to target),
            accessorMutators = mapOf(shapes.name to objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()), target.name to ogD),
            domains = mapOf(DomainReference("s") to input("circle c r 5"), DomainReference("d") to existing),
            ruleArguments = emptyMap(),
            targetDomainReference = DomainReference("d"),
            deleteUnmatched = true
        )

        fun codes(res: M2MTransformResult) = res.issues.errors.mapNotNull { it.code?.value }

        fun prop(o: Any?, name: String): Any? = (o as AsmStructure).getPropertyOrNull(PropertyValueName(name))?.let { v ->
            if (v is net.akehurst.language.asm.api.AsmReference) v.value else v
        }

        fun isNothing(v: Any?) = null == v || v is net.akehurst.language.asm.api.AsmNothing

        fun typeName(o: Any?) = (o as AsmStructure).qualifiedTypeName.last.value

        /** a rule that relates the old object, so that its replacement cannot be deleted (M2M-141): the replacement is undone */
        fun keep(type: String, name: String) = """
            top relation Keep$type {
              domain s c: Circle { name == n }
              domain d v: $type { name == '$name' }
            }
        """

        /** sys { k = K { r = &o1 }, old = o1: A } */
        class SysModel(val og: ObjectGraphAccessorMutator, val sys: TypedObject, val k: TypedObject, val o1: TypedObject)

        fun sysModel(o1IsRoot: Boolean = false): SysModel {
            val og = targetGraph()
            val sys = og.new("Sys", "sys")
            val k = og.new("K", "k")
            val o1 = og.new("A", "o1")
            og.setProperty(sys, "k", k)
            if (o1IsRoot.not()) og.setProperty(sys, "old", o1)
            og.setProperty(k, "r", o1)
            return SysModel(og, sys, k, o1)
        }

        const val REPLACE_O1 = """
            top relation Replace {
              domain s c: Circle { name == n }
              domain d t: Sys { name == 'sys'  old == B { name == 'o1' } }
            }
        """

        const val PUT_O1_IN_BOX = """
            top relation Fill {
              domain s c: Circle { name == n }
              domain d t: Sys { name == 'sys'  box == Box { name == 'bx'  item == t.k.r } }
            }
        """
    }

    // E1: writing the replaced o1 into box.item gives it a second owned place: an ERROR; the run has an ERROR, so the replacement is undone:
    // o1 stands at sys.old again, and box.item does not hold it
    @Test
    fun E1_replaced_object_written_to_another_owned_place_is_an_error_and_the_replacement_is_undone() {
        for (rules in listOf(REPLACE_O1 + PUT_O1_IN_BOX, PUT_O1_IN_BOX + REPLACE_O1)) {
            val m = sysModel()
            val res = run(m.og, rules, listOf(m.sys))
            val c = codes(res)
            assertTrue(c.contains("EXP-162") || c.contains("EXP-158"), "$rules: ${res.issues}")
            if (rules.startsWith(REPLACE_O1)) assertTrue(c.contains("EXP-162"), "$rules: ${res.issues}")
            val sys = m.og.untyped(m.sys)
            assertSame(m.og.untyped(m.o1), prop(sys, "old"), rules)
            val box = prop(sys, "box")
            if (isNothing(box).not()) assertTrue(prop(box, "item") !== m.og.untyped(m.o1), rules)
            assertEquals(listOf(sys), res.targets.map { it.untyped }, rules)
        }
    }

    // DP115a: also a replaced root is not given an owned place while it is replaced
    @Test
    fun E1_replaced_root_written_to_an_owned_place_is_an_error() {
        val replaceRoot = """
            top relation ReplaceRoot {
              domain s c: Circle { name == n }
              domain d b: B { name == 'o1' }
            }
        """
        val m = sysModel(o1IsRoot = true)
        val res = run(m.og, replaceRoot + PUT_O1_IN_BOX, listOf(m.sys, m.o1))
        assertTrue(codes(res).contains("EXP-162"), res.issues.toString())
        // undone: o1 is a root again, the new B is not in the result
        val targets = res.targets.map { it.untyped }
        assertTrue(targets.any { it === m.og.untyped(m.o1) }, targets.toString())
        assertTrue(targets.none { typeName(it) == "B" }, targets.toString())
    }

    // E1 variant: a part p of o1 (nothing refers to o1 itself) is written elsewhere while o1 is replaced: an ERROR
    @Test
    fun E1_part_of_replaced_object_written_to_another_owned_place_is_an_error() {
        val og = targetGraph()
        val sys = og.new("Sys", "sys")
        val k = og.new("K", "k")
        val o1 = og.new("A", "o1")
        val tag = og.new("Tag", "tg")
        og.setProperty(sys, "k", k)
        og.setProperty(sys, "old", o1)
        og.setProperty(o1, "part", tag)
        og.setProperty(k, "tg", tag)
        val rules = REPLACE_O1 + """
            top relation MoveTag {
              domain s c: Circle { name == n }
              domain d t: Sys { name == 'sys'  onlyA == A { name == 'a2'  part == t.k.tg } }
            }
        """
        val res = run(og, rules, listOf(sys))
        assertTrue(codes(res).contains("EXP-162") || codes(res).contains("EXP-158"), res.issues.toString())
        assertSame(og.untyped(o1), prop(og.untyped(sys), "old"))
        assertSame(og.untyped(tag), prop(og.untyped(o1), "part"))
    }

    // A3: the old object's place does not admit the new object's type: an ERROR at the search, before anything is built
    @Test
    fun A3_place_that_does_not_admit_the_new_type_is_an_error_at_the_search() {
        val og = targetGraph()
        val sys = og.new("Sys", "sys")
        val o1 = og.new("A", "o1")
        og.setProperty(sys, "onlyA", o1)
        val rules = """
            top relation ReplaceOnlyA {
              domain s c: Circle { name == n }
              domain d t: Sys { name == 'sys'  old == B { name == 'o1' } }
            }
        """
        val res = run(og, rules, listOf(sys))
        assertTrue(codes(res).contains("M2M-140"), res.issues.toString())
        assertSame(og.untyped(o1), prop(og.untyped(sys), "onlyA"))
    }

    /** p: Person, o: Car with o.owner = p */
    class CarModel(val og: ObjectGraphAccessorMutator, val p: TypedObject, val o: TypedObject)

    fun carModel(): CarModel {
        val og = targetGraph()
        val p = og.new("Person", "p")
        val o = og.new("Car", "o")
        og.setProperty(o, "owner", p)
        return CarModel(og, p, o)
    }

    val PERSON = """
        top relation PersonR {
          domain s c: Circle { name == n }
          domain d p: Person { name == 'p' }
        }
    """

    fun toVehicle(type: String, rule: String = "To$type") = """
        top relation $rule {
          domain s c: Circle { name == n }
          domain d v: $type { name == 'o'  owner == pp }
          when { related PersonR { s := c  d := pp } }
        }
    """

    // C1 (DP116a): the new Truck takes o's owner (p.car is single); the replacement is undone (another binding relates to o): o.owner = p, p.car = o again
    @Test
    fun C1_link_taken_by_the_new_object_is_given_back() {
        val m = carModel()
        val res = run(m.og, keep("Car", "o") + PERSON + toVehicle("Truck"), listOf(m.p, m.o))
        assertTrue(codes(res).contains("M2M-141"), res.issues.toString())
        val p = m.og.untyped(m.p)
        val o = m.og.untyped(m.o)
        assertSame(p, prop(o, "owner"), res.issues.toString())
        assertSame(o, prop(p, "car"), res.issues.toString())
        assertTrue(res.targets.none { typeName(it.untyped) == "Truck" }, res.targets.toString())
        assertTrue(codes(res).contains("M2M-143").not(), res.issues.toString())
    }

    // chain (A4, T1): o: Car is replaced by n1: Truck, then n1 by n2: Van; the link to p goes o -> n1 -> n2; undone in reverse: o back, linked to p
    @Test
    fun chain_of_replacements_is_undone_in_reverse_order() {
        val m = carModel()
        val res = run(m.og, keep("Car", "o") + PERSON + toVehicle("Truck") + toVehicle("Van"), listOf(m.p, m.o))
        assertTrue(codes(res).contains("M2M-141"), res.issues.toString())
        val p = m.og.untyped(m.p)
        val o = m.og.untyped(m.o)
        assertSame(p, prop(o, "owner"), res.issues.toString())
        assertSame(o, prop(p, "car"), res.issues.toString())
        assertTrue(res.targets.none { typeName(it.untyped) == "Truck" || typeName(it.untyped) == "Van" }, res.targets.toString())
    }

    // A5: a root put under the new object stays in the result after the undo, as a root
    @Test
    fun A5_root_placed_under_the_new_object_stays_after_the_undo() {
        val og = targetGraph()
        val o1 = og.new("A", "o1")
        val r = og.new("Tag", "r")
        val rules = keep("A", "o1") + """
            top relation TagR {
              domain s c: Circle { name == n }
              domain d g: Tag { name == 'r' }
            }
            top relation ReplaceWithPart {
              domain s c: Circle { name == n }
              domain d b: B { name == 'o1'  part == rr }
              when { related TagR { s := c  d := rr } }
            }
        """
        val res = run(og, rules, listOf(o1, r))
        assertTrue(codes(res).contains("M2M-141"), "${res.issues} ${res.targets.map { it.untyped }}")
        val targets = res.targets.map { it.untyped }
        assertTrue(targets.any { it === og.untyped(r) }, targets.toString())
        assertTrue(targets.any { it === og.untyped(o1) }, targets.toString())
        assertTrue(targets.none { typeName(it) == "B" }, targets.toString())
    }

    // DP94a with A8, A9: the name 'o1' that the run writes on k2 does not find the replaced o1 (A9), and the new B is not an A (k2.a admits only an
    // A), so the name is not resolved: an ERROR, and the replacement is undone; after the undo the name is resolved again and finds o1, and the
    // ERROR stays, as the reason for the undo
    @Test
    fun name_written_by_the_run_is_resolved_again_after_the_undo() {
        val og = targetGraph()
        val o1 = og.new("A", "o1")
        val rules = """
            top relation ReplaceRoot {
              domain s c: Circle { name == n }
              domain d b: B { name == 'o1' }
            }
            top relation NameO1 {
              domain s c: Circle { name == n }
              domain d k: K2 { name == 'k2'  &a == 'o1' }
            }
        """
        val res = run(og, rules, listOf(o1))
        assertEquals(listOf("REF-037"), codes(res), res.issues.toString())
        val targets = res.targets.map { it.untyped }
        assertTrue(targets.none { typeName(it) == "B" }, targets.toString())
        assertSame(og.untyped(o1), targets.first { typeName(it) == "A" })
        val k2 = res.targets.map { it.untyped }.first { typeName(it) == "K2" }
        assertSame(og.untyped(o1), prop(k2, "a"), res.issues.toString())
    }
}
