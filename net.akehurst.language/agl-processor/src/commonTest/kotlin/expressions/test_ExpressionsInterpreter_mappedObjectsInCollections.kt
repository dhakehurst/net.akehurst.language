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
package net.akehurst.language.expressions.processor

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.Mapped
import net.akehurst.language.objectgraph.api.ObjectMapping
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Objects whose type and properties only a mapping of the policy knows (reflection cannot read them)
 * (and the interpreter's own accessor-mutator does not know) keep their type when put into a collection by 'List(..)', 'Set(..)', 'OrderedSet(..)', 'Bag(..)' or '+' (David 18 Dec 2026),
 * and the properties of a collection that give its elements ('first', 'last', 'front', 'back', Map 'keys' and 'values') keep them typed (David 23 Dec 2026).
 */
class test_ExpressionsInterpreter_mappedObjectsInCollections {

    /** a host object: its type name and properties are in a map, reflection cannot read them */
    class Host(val typeName: String, val values: MutableMap<String, Any?> = mutableMapOf())

    private val types = typesDomain("Test", true) {
        namespace("test") {
            data("Item") {
                propertyOf(setOf(VAL), "name", "String")
                propertyOf(setOf(VAL), "next", "List") { typeArgument("Item") }
                propertyOf(setOf(VAL), "other", "List") { typeArgument("Item") }
            }
            data("P") {
                propertyOf(setOf(VAL), "item", "Item")
            }
        }
    }

    private val hostMapping = object : ObjectMapping {
        override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> = when (obj) {
            is Host -> Mapped.Handled(types.findTypeByQualifiedNameOrNull(QualifiedName("test.${obj.typeName}"))!!.type())
            else -> Mapped.NotMine
        }

        override fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = when (obj) {
            is Host -> Mapped.Handled(obj.values[propertyName])
            else -> Mapped.NotMine
        }
    }

    private fun item(name: String) = Host("Item", mutableMapOf("name" to name, "next" to mutableListOf<Host>(), "other" to mutableListOf<Host>()))

    @Suppress("UNCHECKED_CAST")
    private fun link(from: Host, prop: String, to: Host) = (from.values[prop] as MutableList<Host>).add(to)

    private fun evaluate(expression: String): Pair<Any?, IssueHolder> {
        val a = item("A")
        val b = item("B")
        val c = item("C")
        val d = item("D")
        link(a, "next", b)
        link(b, "next", c)
        link(a, "other", d)
        val p = Host("P", mutableMapOf("item" to a))
        val issues = IssueHolder()
        val policy = ObjectMappingPolicy(listOf(hostMapping) + ObjectMappingPolicy.reflection(types).mappings)
        val og = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), policy)
        // the interpreter's own accessor-mutator does not know the host objects, only the one 'self' was typed by does
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault()))
        val self = og.typedAs(p, types.findTypeByQualifiedNameOrNull(QualifiedName("test.P"))!!.type())
        val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(self), expression)
        return Pair(interpreter.objectGraph.untyped(actual), issues)
    }

    private fun check(expected: Any?, expression: String) {
        val (actual, issues) = evaluate(expression)
        assertTrue(issues.isEmpty(), issues.toString())
        assertEquals(expected, actual)
    }

    @Test
    fun navigation__map() = check("B", "p.item.next.map({ t -> t.name }).join".replace("p.", ""))

    @Test
    fun transitiveClosure__map() = check("BC", "item.next.transitiveClosure({ r -> r.next }).map({ r -> r.name }).join")

    @Test
    fun list_function__map() = check("A", "List(item).map({ r -> r.name }).join")

    @Test
    fun list_function__transitiveClosure() = check("ABC", "List(item).transitiveClosure({ r -> r.next }).map({ r -> r.name }).join")

    @Test
    fun set_function__map() = check("A", "Set(item).map({ r -> r.name }).join")

    @Test
    fun orderedSet_function__map() = check("A", "OrderedSet(item).map({ r -> r.name }).join")

    @Test
    fun bag_function__map() = check("A", "Bag(item).map({ r -> r.name }).join")

    @Test
    fun plus_of_lists__map() = check("BD", "(item.next + item.other).map({ r -> r.name }).join")

    @Test
    fun list_function_plus_list__map() = check("AB", "(List(item) + item.next).map({ r -> r.name }).join")
    // David 23 Dec 2026: the value lists of 'groupBy' (and 'first' etc.) of a List made by 'List(..)' hold the typed elements

    @Test
    fun navigation__groupBy_values() = check("B", "item.next.groupBy({ x -> x.name }).values.map({ g -> g.first.name }).join")

    @Test
    fun list_function__groupBy_keys() = check("A", "List(item).groupBy({ x -> x.name }).keys.toList().join")

    @Test
    fun list_function__groupBy_values() = check("A", "List(item, item).groupBy({ x -> x.name }).values.map({ g -> g.first.name }).join")

    @Test
    fun list_function__transitiveClosure_groupBy_values() =
        check("A1B1C1", "List(item).transitiveClosure({ x -> x.next }).groupBy({ x -> x.name }).values.map({ g -> g.first.name + g.size }).join")

    @Test
    fun list_function__first_last() = check("AB", "List(item, item.next.first).first.name + List(item, item.next.first).last.name")

    @Test
    fun list_function__front_back() = check("AB", "List(item, item.next.first).front.map({ x -> x.name }).join + List(item, item.next.first).back.map({ x -> x.name }).join")

    @Test
    fun orderedSet_function__first() = check("A", "OrderedSet(item).first.name")

    @Test
    fun list_function__join_of_names() = check("A", "List(item.name).join")
}
