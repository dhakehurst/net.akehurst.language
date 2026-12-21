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

import kotlinx.coroutines.test.runTest
import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.bagOf
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * std Bag (unordered, non-unique): reading a Bag property of a Kotlin object (ObjectGraphAccessorMutatorByReflection),
 * and creating a value asked for as the abstract std Collection, which is made as a Bag.
 */
class test_ExpressionsInterpreter_bag {

    companion object {
        data class Item(val name: String)
        data class Owner(val items: Bag<Item>)

        val domain = typesDomain("test", true) {
            namespace("ns") {
                data("Item", Item::class) {
                    propertyOfWithBinding<Item, String>(setOf(VAL, CMP, STR), "name", "String", false, accessor = Item::name)
                }
                data("Owner", Owner::class) {
                    propertyOfWithBinding<Owner, Bag<Item>>(setOf(VAL, CMP, STR), "items", "Bag", false, accessor = Owner::items) { typeArgument("Item") }
                }
            }
        }

        val i1 = Item("i1")
        val i2 = Item("i2")
        val owner = Owner(bagOf(i2, i1, i2)) // duplicates kept

        fun accessor(issues: IssueHolder): ObjectGraphAccessorMutator = ObjectGraphAccessorMutatorByReflection(domain, issues, LocationMapDefault())

        fun selfOf(og: ObjectGraphAccessorMutator): TypedObject = og.typedAs(owner, og.typesDomain.findTypeByQualifiedNameOrNull("ns.Owner".asQualifiedName)!!.type())

        fun check(og: ObjectGraphAccessorMutator, interpreter: ExpressionsInterpreterOverTypedObjectCombined, expression: String, expected: Any, actual: TypedObject) {
            assertTrue(interpreter.issues.errors.isEmpty(), "for '$expression': ${interpreter.issues}")
            val value = og.untyped(actual)
            if (expected is Bag<*>) {
                assertTrue(value is Bag<*>, "for '$expression': expected a Bag, was ${value::class}")
            }
            assertEquals(expected, value, "for '$expression'")
        }

        fun test(expression: String, expected: Any) {
            val og = accessor(IssueHolder(LanguageProcessorPhase.INTERPRET))
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
            val actual = interpreter.evaluateStr(EvaluationContext.ofSelf(selfOf(og)), expression)
            check(og, interpreter, expression, expected, actual)
        }

        suspend fun testSuspend(expression: String, expected: Any) {
            val og = accessor(IssueHolder(LanguageProcessorPhase.INTERPRET))
            val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
            val actual = interpreter.evaluateStrSuspend(EvaluationContext.ofSelf(selfOf(og)), expression)
            check(og, interpreter, expression, expected, actual)
        }

        val cases = listOf(
            "items" to bagOf(i2, i1, i2),
            "items.size" to 3L,
            $$"items.$type.name" to "Bag",
            $$"$self.$type.findPropertyByName('items').getValue($self)" to bagOf(i2, i1, i2),
            "items.toSet()" to setOf(i2, i1),
            "items.toList().toBag()" to bagOf(i1, i2, i2),
            $$"items.toList().toBag().$type.name" to "Bag",
        )
    }

    @Test
    fun sync() {
        val failed = cases.mapNotNull { (expr, expected) -> runCatching { test(expr, expected) }.exceptionOrNull()?.let { "$expr: $it" } }
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
    }

    @Test
    fun suspend() = runTest {
        val failed = cases.mapNotNull { (expr, expected) ->
            try {
                testSuspend(expr, expected); null
            } catch (t: Throwable) {
                "$expr: $t"
            }
        }
        assertTrue(failed.isEmpty(), failed.joinToString("\n"))
    }

    @Test
    fun createCollection_of_abstract_Collection_gives_Bag() {
        val og = accessor(IssueHolder(LanguageProcessorPhase.INTERPRET))
        val itemType = og.typesDomain.findTypeByQualifiedNameOrNull("ns.Item".asQualifiedName)!!.type()
        val elements = listOf(i2, i1, i2).map { og.typedAs(it, itemType) }
        val actual = og.createCollection(StdLibDefault.Collection.type(listOf(itemType.asTypeArgument)), elements)
        assertEquals(StdLibDefault.Bag, actual.type.resolvedDefinition)
        assertEquals(itemType, actual.type.typeArguments[0].type)
        assertEquals(bagOf(i2, i1, i2), og.untyped(actual))
    }

    @Test
    fun createCollectionFromQualifiedName_of_abstract_Collection_gives_Bag() {
        val og = accessor(IssueHolder(LanguageProcessorPhase.INTERPRET))
        val itemType = og.typesDomain.findTypeByQualifiedNameOrNull("ns.Item".asQualifiedName)!!.type()
        val elements = listOf(i2, i1, i2).map { og.typedAs(it, itemType) }
        val actual = og.createCollectionFromQualifiedName(StdLibDefault.Collection.qualifiedName, elements)
        assertEquals(StdLibDefault.Bag, actual.type.resolvedDefinition)
        assertEquals(bagOf(i2, i1, i2), og.untyped(actual))
    }
}
