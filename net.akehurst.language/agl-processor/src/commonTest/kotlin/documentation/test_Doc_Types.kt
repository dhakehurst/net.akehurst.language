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

package net.akehurst.language.documentation

import net.akehurst.language.agl.Agl
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The examples in 5_Documentation/dsl/types.md.
 */
class test_Doc_Types {

    @Test
    fun types() {
        // types.md: "Example"
        val types = """
            namespace shapes.model
              data Model { cmp val items: List<Item> }
              interface Item
              data Circle : Item { val name: String  val radius: Integer? }
              data Square : Item { val name: String }
              data Link : Item { ref val from: Item  ref val to: Item }
              enum Colour { RED, GREEN }
              value Size(val n: Integer)
              union Number = Integer | Real
              data Pair2<A,B> { val a: A  val b: B }
        """.trimIndent()
        val result = Agl.registry.agl.types.processor!!.process(types)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val typesDomain = result.asm!!
        val expected = """
            namespace shapes.model
              
              data Circle : Item {
                val str name: String
                val str radius: Integer?
              }
              data Link : Item {
                ref val str from: Item
                ref val str to: Item
              }
              data Model {
                cmp val str items: List<Item>
              }
              data Pair2<A,B> {
                val str a: A
                val str b: B
              }
              data Square : Item {
                val str name: String
              }
              enum Colour { RED, GREEN }
              interface Item {
                
              }
              union Number = Integer | Real
              value Size ( val str n:Integer )
        """.trimIndent()
        assertEquals(expected, typesDomain.asString().trim())
    }

    @Test
    fun generated_types() {
        // types.md: "Types generated from a grammar"
        val typesDomain = test_Doc_GettingStarted.shapesProcessor.typesDomain
        val circle = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(
            net.akehurst.language.base.api.QualifiedName("example.Shapes.Circle")
        )
        assertEquals("Circle", circle?.name?.value)
    }

    @Test
    fun own_types_for_processor() {
        // types.md: "Giving a processor your own types"
        val types = """
            namespace example.Shapes
              data Circle { val name: String  val radius: Radius?  val colour: String? }
        """.trimIndent()
        val result = Agl.processorFromStringSimple(
            net.akehurst.language.api.processor.GrammarString(test_Doc_GettingStarted.SHAPES_GRAMMAR),
            typeStr = net.akehurst.language.api.processor.TypesString(types)
        )
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val processor = result.processor!!
        val circle = processor.typesDomain.findTypeByQualifiedNameOrNull(net.akehurst.language.base.api.QualifiedName("example.Shapes.Circle"))!!
        assertTrue(processor.allIssues.errors.isEmpty(), processor.allIssues.toString())
        // used as written (M6): not changed
        assertEquals(listOf("name", "radius", "colour"), circle.property.map { it.name.value })

        // a property the generated rule sets that the type lacks is an error, it is not added
        val lacking = Agl.processorFromStringSimple(
            net.akehurst.language.api.processor.GrammarString(test_Doc_GettingStarted.SHAPES_GRAMMAR),
            typeStr = net.akehurst.language.api.processor.TypesString("namespace example.Shapes\n  data Circle { val name: String }")
        ).processor!!
        lacking.typesDomain
        assertTrue(lacking.allIssues.errors.any { it.code?.value == "ATR-013" && it.message.contains("'radius'") }, lacking.allIssues.toString())
    }
}
