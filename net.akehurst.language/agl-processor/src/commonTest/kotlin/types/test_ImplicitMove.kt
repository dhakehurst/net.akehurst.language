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
import kotlin.test.assertTrue

/** Moving out of a temporary (Part I, DP90a as changed 1 January 2027; DP81a undo; DP112b m2m; DP113a part moved away from a kept object) */
class test_ImplicitMove {

    private companion object {
        val typesStr = """
            namespace test
              import std
              data Node { cmp var child: List<Node> }
              data Bin { cmp var content: Part? }
              data Part { }
              data Whole { }
              data Keyed { constructor(cmp val idn key: Part) }
              data Tag { constructor(cmp val label: Part?) }
              data Pack { var item: List<TupleType<cmp p: Part>>  var one: TupleType<cmp p: Part>?  var two: List<TupleType<cmp p: Part, cmp q: Part>> }
              data Labelled { constructor(cmp val tag: Tag)  drv idn k: Part? = tag.label }
              association { end cmp var part: List<Part>  end ref var whole: Whole? }
        """.trimIndent()

        val types: TypesDomain by lazy {
            val r = Agl.registry.agl.types.processor!!.process(typesStr)
            check(r.allIssues.errors.isEmpty()) { r.allIssues.toString() }
            r.asm!!.also { it.addNamespace(net.akehurst.language.types.asm.StdLibDefault) }
        }

        fun ObjectGraphAccessorMutator.new(type: String, args: Map<String, TypedObject> = emptyMap()): TypedObject =
            createStructureValue("test.$type".asPossiblyQualifiedName, args)

        fun ObjectGraphAccessorMutator.objects(o: TypedObject, p: String): List<Any> = when (val v = untyped(getProperty(o, p))) {
            is List<*> -> v.filterNotNull().filter { it != Unit }
            Unit -> emptyList()
            else -> listOf(v)
        }

        fun ObjectGraphAccessorMutator.list(vararg o: TypedObject): TypedObject =
            createCollection(net.akehurst.language.types.asm.StdLibDefault.List.type(listOf(net.akehurst.language.types.asm.StdLibDefault.AnyType.asTypeArgument)), o.toList())

        fun codes(issues: IssueHolder) = issues.errors.map { it.code?.value }
    }

    private fun ObjectGraphAccessorMutator.u(o: TypedObject): Any = untyped(o)

    @Test
    fun a_part_of_a_temporary_moves_to_its_new_owner() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(tmp, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(tmp, "child"))
        assertEquals(listOf(am.u(x)), am.objects(b, "child"))
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(b)) // tmp is not in the result
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    @Test
    fun several_parts_move_in_one_write() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        val y = am.new("Node")
        am.setProperty(tmp, "child", am.list(x, y))
        am.setProperty(b, "child", am.getProperty(tmp, "child"))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(tmp, "child"))
        assertEquals(listOf(am.u(x), am.u(y)), am.objects(b, "child"))
    }

    @Test
    fun a_single_place_is_left_unset() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val bin1 = am.new("Bin")
        val bin2 = am.new("Bin")
        val p = am.new("Part")
        am.setProperty(bin1, "content", p)
        am.setProperty(bin2, "content", p)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(bin1, "content"))
        assertEquals(listOf(am.u(p)), am.objects(bin2, "content"))
    }

    @Test
    fun a_part_of_a_cmp_end_is_unlinked_at_both_ends() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val w = am.new("Whole")
        val bin = am.new("Bin")
        val part = am.new("Part")
        am.setProperty(part, "whole", w)
        am.setProperty(bin, "content", part)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(w, "part"))
        assertEquals(emptyList(), am.objects(part, "whole"))
        assertEquals(listOf(am.u(part)), am.objects(bin, "content"))
    }

    @Test
    fun an_owner_of_an_earlier_step_keeps_its_part__EXP_158() {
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
        assertEquals(listOf("EXP-158"), codes(issues))
        assertTrue(issues.errors.first().message.contains("not a temporary built in this step"), issues.toString())
        assertEquals(listOf(am.u(x)), am.objects(a, "child"))
        assertEquals(emptyList(), am.objects(b, "child"))
    }

    @Test
    fun a_place_read_by_an_identity_keeps_its_part__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val p = am.new("Part")
        val k = am.new("Keyed", mapOf("key" to p))
        val bin = am.new("Bin")
        am.setProperty(bin, "content", p)
        assertEquals(listOf("EXP-158"), codes(issues))
        assertTrue(issues.errors.first().message.contains("identity"), issues.toString())
        assertEquals(listOf(am.u(p)), am.objects(k, "key"))
        assertEquals(emptyList(), am.objects(bin, "content"))
    }

    @Test
    fun outside_a_step_nothing_moves() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        val a = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        // places of owners built outside any step do not count, so this is neither a move nor an error
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(listOf(am.u(x)), am.objects(a, "child"))
    }

    @Test
    fun moving_below_itself_is_still_refused__EXP_156() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Node")
        val x = am.new("Node")
        am.setProperty(tmp, "child", am.list(x))
        am.setProperty(x, "child", am.list(x))
        assertEquals(listOf("EXP-156"), codes(issues))
        assertEquals(listOf(am.u(x)), am.objects(tmp, "child"))
    }

    @Test
    fun placing_one_part_twice_is_still_refused_and_the_temporary_keeps_it__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(tmp, "child", am.list(x))
        am.setProperty(b, "child", am.list(x, x))
        assertEquals(listOf("EXP-158"), codes(issues))
        assertEquals(listOf(am.u(x)), am.objects(tmp, "child"))
        assertEquals(emptyList(), am.objects(b, "child"))
    }

    @Test
    fun a_part_moved_away_from_a_kept_object__EXP_159() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        val root = am.new("Node")
        am.setProperty(root, "child", am.list(a, b))
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(root))
        assertEquals(listOf("EXP-159"), codes(stepIssues), stepIssues.toString())
        assertEquals(net.akehurst.language.expressions.processor.ExpressionsIssues.EXP_159_PART_MOVED_AWAY.hint, stepIssues.errors.first().hint)
        // the report undoes nothing
        assertEquals(listOf(am.u(x)), am.objects(b, "child"))
    }

    @Test
    fun no_report_when_the_single_place_is_assigned_again__DP113a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val bin1 = am.new("Bin")
        val bin2 = am.new("Bin")
        val p1 = am.new("Part")
        val p2 = am.new("Part")
        am.setProperty(bin1, "content", p1)
        am.setProperty(bin2, "content", p1)
        am.setProperty(bin1, "content", p2)
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(bin1, bin2))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    @Test
    fun no_report_when_the_collection_holds_the_part_again__DP113a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        am.setProperty(a, "child", am.list(x)) // moves back, b is now the one that lost it
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(a))
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    @Test
    fun an_undo_puts_the_part_back_and_drops_the_record__DP81a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        val mark = am.beginEndWriteJournal()
        val b = am.new("Node") // built in the caught part
        am.setProperty(b, "child", am.list(x))
        am.endEndWriteJournal(mark, true)
        assertEquals(listOf(am.u(x)), am.objects(a, "child"))
        assertEquals(emptyList(), am.objects(b, "child"))
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(a))
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    @Test
    fun in_an_m2m_run_nothing_moves_outside_an_expression_evaluation__DP112b() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep(emptyList(), movesOnlyWithinEvaluation = true)
        val a = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(a, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        assertEquals(listOf("EXP-158"), codes(issues))
        assertTrue(issues.errors.first().message.contains("m2m"), issues.toString())
    }

    @Test
    fun in_an_m2m_run_a_part_moves_inside_the_evaluation_that_built_both__DP112b() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep(emptyList(), movesOnlyWithinEvaluation = true)
        val mark = am.beginEndWriteJournal()
        val tmp = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(tmp, "child", am.list(x))
        am.setProperty(b, "child", am.list(x))
        am.endEndWriteJournal(mark, false)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(listOf(am.u(x)), am.objects(b, "child"))
    }

    @Test
    fun in_an_m2m_run_a_part_reached_from_an_older_object_does_not_move__DP112b() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep(emptyList(), movesOnlyWithinEvaluation = true)
        val target = am.new("Node") // built by no evaluation, as a target template's object
        val mark = am.beginEndWriteJournal()
        val tmp = am.new("Node")
        val b = am.new("Node")
        val x = am.new("Node")
        am.setProperty(tmp, "child", am.list(x))
        am.setProperty(target, "child", am.list(tmp)) // the target now reaches tmp and x
        am.setProperty(b, "child", am.list(x))
        am.endEndWriteJournal(mark, false)
        assertEquals(listOf("EXP-158"), codes(issues))
    }

    // the definition thread (1 Jan 2027): any identity definition that reads the place counts, through any path, not only the owner's own
    @Test
    fun a_place_read_through_a_path_by_another_types_identity_keeps_its_part__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val p = am.new("Part")
        val tag = am.new("Tag", mapOf("label" to p)) // a temporary: no Labelled holds it, the declaration decides
        val bin = am.new("Bin")
        am.setProperty(bin, "content", p)
        assertEquals(listOf("EXP-158"), codes(issues))
        assertTrue(issues.errors.first().message.contains("identity"), issues.toString())
        assertEquals(listOf(am.u(p)), am.objects(tag, "label"))
    }

    // DP81a (the definition thread, 1 Jan 2027): the write that made a take-out is undone with it, also in an object built before the caught part
    @Test
    fun an_undo_also_undoes_the_write_into_an_older_object__DP81a() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Node")
        val older = am.new("Node") // built before the caught part
        val y = am.new("Node")
        val x = am.new("Node")
        am.setProperty(older, "child", am.list(y))
        am.setProperty(tmp, "child", am.list(x))
        val mark = am.beginEndWriteJournal()
        am.setProperty(older, "child", am.list(x)) // takes x out of tmp
        assertEquals(emptyList(), am.objects(tmp, "child"))
        am.endEndWriteJournal(mark, true)
        assertEquals(listOf(am.u(x)), am.objects(tmp, "child"))
        assertEquals(listOf(am.u(y)), am.objects(older, "child"))
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(older, tmp))
        assertTrue(stepIssues.errors.isEmpty(), stepIssues.toString())
    }

    // the definition thread (1 Jan 2027, limit 4): a 'cmp' tuple field is an owned place (Part I, moving out of a temporary)
    @Test
    fun a_part_in_a_cmp_tuple_field_moves_and_the_tuple_goes() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Pack")
        val p = am.new("Part")
        am.setProperty(tmp, "item", am.list(am.createTupleValue(mapOf("p" to p))))
        val bin = am.new("Bin")
        am.setProperty(bin, "content", p)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(tmp, "item"))
        assertEquals(listOf(am.u(p)), am.objects(bin, "content"))
    }

    @Test
    fun a_single_tuple_place_is_unset() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val tmp = am.new("Pack")
        val p = am.new("Part")
        am.setProperty(tmp, "one", am.createTupleValue(mapOf("p" to p)))
        val bin = am.new("Bin")
        am.setProperty(bin, "content", p)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        assertEquals(emptyList(), am.objects(tmp, "one"))
    }

    @Test
    fun a_part_in_a_cmp_tuple_field_of_an_earlier_step_is_owned__EXP_158() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val a = am.new("Pack")
        val p = am.new("Part")
        am.setProperty(a, "item", am.list(am.createTupleValue(mapOf("p" to p))))
        am.endOfStep(IssueHolder(), listOf(a))
        am.beginStep()
        val bin = am.new("Bin")
        am.setProperty(bin, "content", p)
        assertEquals(listOf("EXP-158"), codes(issues))
        assertEquals(emptyList(), am.objects(bin, "content"))
    }

    @Test
    fun parts_lost_with_a_tuple_are_reported__EXP_159() {
        val issues = IssueHolder()
        val am = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault())
        am.beginStep()
        val kept = am.new("Pack")
        val p = am.new("Part")
        val q = am.new("Part")
        am.setProperty(kept, "two", am.list(am.createTupleValue(mapOf("p" to p, "q" to q))))
        val bin = am.new("Bin")
        am.setProperty(bin, "content", p)
        assertTrue(issues.errors.isEmpty(), issues.toString())
        val stepIssues = IssueHolder()
        am.endOfStep(stepIssues, listOf(kept, bin))
        assertEquals(listOf("EXP-159", "EXP-159"), codes(stepIssues))
        assertTrue(stepIssues.errors.any { it.message.contains("lost") }, stepIssues.toString())
    }
}
