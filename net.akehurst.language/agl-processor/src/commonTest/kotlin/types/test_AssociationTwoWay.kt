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
              data Person { }
              data Car { }
              data Passport { }
              data Whole { }
              data Tag { drv idn id: String = item.toString() }
              data Item { }
              data Part { }
              association { end ref var car: List<Car>  end ref var owner: Person? }
              association { end ref var passport: Passport?  end ref var holder: Person? }
              association { end cmp var part: List<Part>  end ref var whole: Whole? }
              association { end ref var item: Item?  end ref var tag: Tag? }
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

    private fun untypedOf(am: ObjectGraphAccessorMutator, o: TypedObject): Any = am.untyped(o)
}
