/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.types.builder

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** The two-way write of association ends on objects made by agl (DP69a, DP70, DP74a, DP77a; Part I, Def. Associations) */
class test_AssociationTwoWay {

    private companion object {
        val typesStr = """
            namespace test
              import std
              data Person {
                drv spareCar: Car? = Car() { owner := ${'$'}self }
                drv freshPerson: Person? = Person() { car := List(Car() { }) }
                drv firstCarOwned: Integer = car.count({ c -> (Car() { owner := ${'$'}self }) != c })
              }
              data Car { }
              data Passport { }
              data Whole { }
              data Tag { drv idn id: String = item.toString() }
              data Item { }
              data Part { }
              data Node { cmp var child: List<Node> }
              data Folder { }
              data Vehicle { }
              data Bin { cmp var content: Part? }
              data Engine { }
              association { end ref var car: List<Car>  end ref var owner: Person? }
              association { end ref var passport: Passport?  end ref var holder: Person? }
              association { end cmp var part: List<Part>  end ref var whole: Whole? }
              association { end ref var item: Item?  end ref var tag: Tag? }
              association { end cmp var sub: List<Folder>  end ref var parent: Folder? }
              association { end ref var engine: Engine  end ref var vehicle: Vehicle? }
              association { end owned ref var friend: List<Person>  end owned ref var friendOf: List<Car> }
        """.trimIndent()

        val types: TypesDomain by lazy {
            val r = Agl.registry.agl.types.processor!!.process(typesStr)
            check(r.allIssues.errors.isEmpty()) { r.allIssues.toString() }
            r.asm!!.also { it.addNamespace(net.akehurst.language.types.asm.StdLibDefault) }
        }

        fun am(): ObjectGraphAccessorMutator = ObjectGraphAccessorMutatorByReflection(types, IssueHolder(), LocationMapDefault())
        fun ObjectGraphAccessorMutator.new(type: String, args: Map<String, TypedObject> = emptyMap()): TypedObject =
            createStructureValue("test.$type".asPossiblyQualifiedName, args)

        fun ObjectGraphAccessorMutator.objects(o: TypedObject, p: String): List<Any> = when (val v = untyped(getProperty(o, p))) {
            is List<*> -> v.filterNotNull().filter { it != Unit }
            Unit -> emptyList()
            else -> listOf(v)
        }

        fun ObjectGraphAccessorMutator.list(vararg o: TypedObject): TypedObject =
            createCollection(net.akehurst.language.types.asm.StdLibDefault.List.type(listOf(net.akehurst.language.types.asm.StdLibDefault.AnyType.asTypeArgument)), o.toList())
    }

    @Test
    fun single_end_sets_the_many_opposite() {
        val am = am()
        val p = am.new("Person")
        val c = am.new("Car")
        am.setProperty(c, "owner", p)
        assertEquals(listOf(untypedOf(am, c)), am.objects(p, "car"))
    }

    @Test
    fun changing_a_single_end_moves_the_object() {
        val am = am()
        val p1 = am.new("Person")
        val p2 = am.new("Person")
        val c = am.new("Car")
        am.setProperty(c, "owner", p1)
        am.setProperty(c, "owner", p2)
        assertEquals(emptyList(), am.objects(p1, "car"))
        assertEquals(listOf(untypedOf(am, c)), am.objects(p2, "car"))
    }

    @Test
    fun many_end_sets_and_clears_the_opposites() {
        val am = am()
        val p = am.new("Person")
        val c1 = am.new("Car")
        val c2 = am.new("Car")
        am.setProperty(p, "car", am.list(c1, c2))
        assertEquals(listOf(untypedOf(am, p)), am.objects(c1, "owner"))
        assertEquals(listOf(untypedOf(am, p)), am.objects(c2, "owner"))
        am.setProperty(p, "car", am.list(c2))
        assertEquals(emptyList(), am.objects(c1, "owner"))
        assertEquals(listOf(untypedOf(am, p)), am.objects(c2, "owner"))
    }

    @Test
    fun linking_to_a_single_opposite_unlinks_the_previous_object() {
        val am = am()
        val p1 = am.new("Person")
        val p2 = am.new("Person")
        val pp = am.new("Passport")
        am.setProperty(p1, "passport", pp)
        am.setProperty(p2, "passport", pp)
        assertEquals(emptyList(), am.objects(p1, "passport"))
        assertEquals(listOf(untypedOf(am, p2)), am.objects(pp, "holder"))
    }

    @Test
    fun appended_at_the_end() {
        val am = am()
        val p = am.new("Person")
        val c1 = am.new("Car")
        val c2 = am.new("Car")
        am.setProperty(c2, "owner", p)
        am.setProperty(c1, "owner", p)
        assertEquals(listOf(untypedOf(am, c2), untypedOf(am, c1)), am.objects(p, "car"))
    }

    @Test
    fun cmp_end_sets_the_opposite() {
        val am = am()
        val w = am.new("Whole")
        val part = am.new("Part")
        am.setProperty(part, "whole", w)
        assertEquals(listOf(untypedOf(am, part)), am.objects(w, "part"))
    }

    @Test
    fun owned_ends_hold_each_object_once_and_no_nothing() {
        val am = am()
        val c = am.new("Car")
        val p = am.new("Person")
        am.setProperty(c, "friend", am.list(p, p, am.nothing()))
        assertEquals(listOf(untypedOf(am, p)), am.objects(c, "friend"))
        assertEquals(listOf(untypedOf(am, c)), am.objects(p, "friendOf"))
    }

    @Test
    fun both_owned_written_from_the_other_side() {
        val am = am()
        val p = am.new("Person")
        val c = am.new("Car")
        am.setProperty(p, "friendOf", am.list(c))
        assertTrue(am.objects(c, "friend").any { it === untypedOf(am, p) })
    }

    @Test
    fun end_read_by_a_key_is_not_changed__EXP_155() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val t = am.new("Tag")
        val i = am.new("Item")
        am.setProperty(i, "tag", t) // would change t.item, which t's key reads
        assertEquals(listOf("EXP-155"), issues.errors.map { it.code?.value })
        assertEquals(emptyList(), am.objects(i, "tag"))
        assertEquals(emptyList(), am.objects(t, "item"))
    }

    @Test
    fun cmp_property_holding_its_owner__EXP_156() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val n = am.new("Node")
        am.setProperty(n, "child", am.list(n))
        assertEquals(listOf("EXP-156"), issues.errors.map { it.code?.value })
        assertEquals(emptyList(), am.objects(n, "child"))
    }

    @Test
    fun cmp_property_closing_a_cycle__EXP_156() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val a = am.new("Node")
        val b = am.new("Node")
        am.setProperty(a, "child", am.list(b))
        assertEquals(emptyList(), issues.errors.map { it.code?.value })
        am.setProperty(b, "child", am.list(a))
        assertEquals(listOf("EXP-156"), issues.errors.map { it.code?.value })
        assertEquals(emptyList(), am.objects(b, "child"))
    }

    @Test
    fun cmp_end_set_as_the_opposite__EXP_156() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val f = am.new("Folder")
        am.setProperty(f, "parent", f) // would put f into its own 'sub'
        assertEquals(listOf("EXP-156"), issues.errors.map { it.code?.value })
        assertEquals(emptyList(), am.objects(f, "sub"))
        assertEquals(emptyList(), am.objects(f, "parent"))
    }

    @Test
    fun cmp_end_in_a_tree_is_fine() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val r = am.new("Folder")
        val s = am.new("Folder")
        val t = am.new("Folder")
        am.setProperty(s, "parent", r)
        am.setProperty(t, "parent", s)
        assertEquals(emptyList(), issues.errors.map { it.code?.value })
        am.setProperty(r, "parent", t) // r would own itself through s and t
        assertEquals(listOf("EXP-156"), issues.errors.map { it.code?.value })
        assertEquals(listOf(untypedOf(am, t)), am.objects(s, "sub"))
    }

    @Test
    fun created_object_links_its_owner() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val p = am.new("Person")
        val evc = net.akehurst.language.objectgraph.api.EvaluationContext.of(mapOf("p" to p))
        net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined(am).evaluateStr(evc, "Car() { owner := p }")
        assertEquals(emptyList(), issues.errors.map { it.code?.value })
        assertEquals(1, am.objects(p, "car").size)
    }

    @Test
    fun an_error_undoes_the_end_writes__DP81a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val p = am.new("Person")
        val evc = net.akehurst.language.objectgraph.api.EvaluationContext.of(mapOf("p" to p))
        // the failed 'as' fails the evaluation, which has no catch point: the link from the new car to p is undone
        net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined(am).evaluateStr(evc, "Car() { owner := p } as Person")
        assertTrue(issues.errors.isNotEmpty())
        assertEquals(emptyList(), am.objects(p, "car"))
    }

    @Test
    fun an_error_undoes_a_relink__DP81a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val p1 = am.new("Person")
        val c = am.new("Car")
        am.setProperty(c, "owner", p1)
        val evc = net.akehurst.language.objectgraph.api.EvaluationContext.of(mapOf("c" to c))
        // relinks c to a new person, then fails: c stays with p1
        net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined(am).evaluateStr(evc, "Person() { car := List(c) } as Car")
        assertTrue(issues.errors.isNotEmpty())
        assertEquals(listOf(untypedOf(am, p1)), am.objects(c, "owner"))
        assertEquals(listOf(untypedOf(am, c)), am.objects(p1, "car"))
    }

    // DP80a, Q27 (David 31 December 2026, 2 January 2027): an expression that only asks does not change the model
    @Test
    fun a_derivation_may_not_link_to_an_older_object__DP80a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val p = am.new("Person")
        val c = am.new("Car")
        am.setProperty(c, "owner", p)
        assertTrue(am.isNothing(am.getProperty(p, "spareCar")))
        assertEquals(listOf("EXP-163"), issues.errors.map { it.code?.value }, issues.toString())
        assertEquals(listOf(untypedOf(am, c)), am.objects(p, "car"), "nothing is changed")
    }

    @Test
    fun a_derivation_may_link_new_objects_to_each_other__DP80a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val p = am.new("Person")
        val fresh = am.getProperty(p, "freshPerson")
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(1, am.objects(fresh, "car").size)
    }

    @Test
    fun a_predicate_may_not_link_to_an_older_object__DP80a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val p = am.new("Person")
        val c = am.new("Car")
        am.setProperty(c, "owner", p)
        am.getProperty(p, "firstCarOwned")
        assertTrue(issues.errors.any { it.code?.value == "EXP-163" }, issues.toString())
        assertEquals(listOf(untypedOf(am, c)), am.objects(p, "car"), "nothing is changed")
    }

    // Q28 (David 2 January 2027): the undo removes only links that reach an object that existed before; links between two new objects stay
    @Test
    fun an_undo_keeps_the_links_between_new_objects__Q28() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val c = am.new("Car") // built before the caught part
        val mark = am.beginEndWriteJournal()
        val x = am.new("Person")
        val q = am.new("Car")
        am.setProperty(x, "car", am.list(c, q))
        assertEquals(listOf(untypedOf(am, x)), am.objects(c, "owner"))
        am.endEndWriteJournal(mark, true)
        assertEquals(emptyList(), am.objects(c, "owner"), "the old car leaves the new person")
        assertEquals(listOf(untypedOf(am, q)), am.objects(x, "car"), "the link between the two new objects stays")
        assertEquals(listOf(untypedOf(am, x)), am.objects(q, "owner"))
    }

    @Test
    fun an_emptied_required_end_is_reported_at_the_end_of_the_step__DP78a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val v1 = am.new("Vehicle")
        val v2 = am.new("Vehicle")
        val e = am.new("Engine")
        am.setProperty(v1, "engine", e)
        am.setProperty(v2, "engine", e) // moves e: v1.engine is emptied
        assertEquals(emptyList(), am.objects(v1, "engine"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues)
        assertEquals(listOf("EXP-157"), stepIssues.errors.map { it.code?.value }, stepIssues.toString())
    }

    @Test
    fun a_built_object_with_an_empty_required_end_is_reported__DP78a() {
        val am = am()
        am.new("Vehicle")
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues)
        assertEquals(listOf("EXP-157"), stepIssues.errors.map { it.code?.value }, stepIssues.toString())
    }

    @Test
    fun a_required_end_filled_before_the_end_of_the_step_is_fine__DP78a() {
        val am = am()
        val v1 = am.new("Vehicle")
        val v2 = am.new("Vehicle")
        val e1 = am.new("Engine")
        val e2 = am.new("Engine")
        am.setProperty(v1, "engine", e1)
        am.setProperty(v2, "engine", e1) // empties v1.engine
        am.setProperty(v1, "engine", e2) // fills it again
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues)
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    @Test
    fun the_end_of_a_step_tests_only_that_step__DP78a() {
        val am = am()
        am.new("Vehicle")
        am.endOfStep(IssueHolder())
        // the next step neither built nor emptied anything
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues)
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    @Test
    fun a_second_owner_is_refused__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        // a is in the domain of an earlier step, not a temporary of this one (a temporary gives up its part: test_ImplicitMove)
        am.endOfStep(IssueHolder(), listOf(a))
        am.beginStep()
        val b = am.new("Node")
        am.setProperty(b, "child", am.list(x))
        assertEquals(listOf("EXP-158"), issues.errors.map { it.code?.value })
        assertEquals(listOf(untypedOf(am, x)), am.objects(a, "child"))
        assertEquals(emptyList(), am.objects(b, "child"))
    }

    @Test
    fun owned_twice_in_one_list_is_refused__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x, x))
        assertEquals(listOf("EXP-158"), issues.errors.map { it.code?.value })
        assertEquals(emptyList(), am.objects(a, "child"))
    }

    @Test
    fun taken_out_first_then_placed_again() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.setProperty(a, "child", am.list())
        am.setProperty(b, "child", am.list(x))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(listOf(untypedOf(am, x)), am.objects(b, "child"))
    }

    @Test
    fun a_cmp_end_and_a_cmp_property_are_two_owners__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val w = am.new("Whole")
        val part = am.new("Part")
        am.setProperty(part, "whole", w)
        // w is in the domain of an earlier step, not a temporary of this one
        am.endOfStep(IssueHolder(), listOf(w))
        am.beginStep()
        val bin = am.new("Bin")
        am.setProperty(bin, "content", part)
        assertEquals(listOf("EXP-158"), issues.errors.map { it.code?.value })
        assertEquals(emptyList(), am.objects(bin, "content"))
    }

    @Test
    fun moving_along_a_cmp_end_is_fine() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val w1 = am.new("Whole")
        val w2 = am.new("Whole")
        val part = am.new("Part")
        am.setProperty(part, "whole", w1)
        am.setProperty(part, "whole", w2)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(w1, "part"))
        assertEquals(listOf(untypedOf(am, part)), am.objects(w2, "part"))
    }

    @Test
    fun outside_a_step_places_of_new_owners_do_not_count() {
        // Part I, places that count: an owner built outside any step counts only once it joins a domain
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val a = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun an_owner_in_a_domain_counts_in_a_later_step__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.endOfStep(IssueHolder(), listOf(a))
        am.beginStep()
        val b = am.new("Node")
        am.setProperty(b, "child", am.list(x))
        assertEquals(listOf("EXP-158"), issues.errors.map { it.code?.value })
    }

    @Test
    fun a_temporary_of_an_earlier_step_does_not_count() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Node")
        val x = am.new("Node")
        am.setProperty(tmp, "child", am.list(x))
        am.endOfStep(IssueHolder(), listOf(x)) // tmp is in no domain
        am.beginStep()
        val b = am.new("Node")
        am.setProperty(b, "child", am.list(x))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    private fun untypedOf(am: ObjectGraphAccessorMutator, o: TypedObject): Any = am.untyped(o)
}
