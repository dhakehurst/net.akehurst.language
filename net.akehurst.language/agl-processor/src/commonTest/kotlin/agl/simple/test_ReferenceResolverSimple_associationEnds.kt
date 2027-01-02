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
package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.issues.api.LanguageIssue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Resolution with association ends (DP75a, Part I, Def. Associations): a name resolved at an end also links the opposite end;
 * the links of one resolution are made together, and a name whose link would give a single-valued end two objects fails.
 */
class test_ReferenceResolverSimple_associationEnds {

    private companion object {
        val processor = Agl.processorFromStringSimple(
            GrammarString(
                """
                namespace test
                grammar Test {
                    skip leaf WS = "\s+" ;
                    model = person* carDecl* ;
                    person = 'person' NAME NAME* ;
                    carDecl = car | owned ;
                    car = 'car' NAME ;
                    owned = 'car' NAME 'owner' NAME ;
                    leaf NAME = "[a-z0-9]+" ;
                }
                """.trimIndent()
            ),
            typeStr = TypesString(
                """
                namespace test.model
                  import std
                  data Model {
                    cmp var person: List<Person>
                    cmp var car: List<Car>
                  }
                  data Person { var name: String }
                  data Car { var name: String }
                  association { end ref var car: List<Car>  end ref var owner: Person? }
                """.trimIndent()
            ),
            transformStr = AsmTransformString(
                """
                namespace test
                asm-transform Test {
                    import-types test.model
                    model: Model() { person := with(child[0]) children as List<Person>  car := with(child[1]) children as List<Car> }
                    person: Person() { name := child[1]  &car := with(child[2]) children.map({ n -> List(n as String) }) }
                    carDecl: child[0] as Car
                    car: Car() { name := child[1] }
                    owned: Car() { name := child[1]  &owner := child[3] }
                }
                """.trimIndent()
            ),
            referenceStr = CrossReferenceString(
                """
                namespace test
                  references model {
                    refer-to Person by name
                    refer-to Car by name
                    in Person { property car refers-to Car }
                    in Car { property owner refers-to Person }
                  }
                """.trimIndent()
            )
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!

        class Result(val model: AsmStructure, val errors: List<LanguageIssue>) {
            fun named(list: String, name: String) = (model.getProperty(PropertyValueName(list)) as Collection<*>).map { it as AsmStructure }
                .first { it.getProperty(PropertyValueName("name")) == name }

            fun person(name: String) = named("person", name)
            fun car(name: String) = named("car", name)
        }

        fun process(sentence: String): Result {
            val res = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(res.allIssues.errors.all { it.code?.value?.startsWith("REF-05") == true }, res.allIssues.toString())
            return Result(res.asm!!.root.first() as AsmStructure, res.allIssues.errors.toList())
        }

        /** the objects held at [name] of [obj] (resolved references followed) */
        fun objects(obj: AsmStructure, name: String): List<AsmStructure> = when (val v = obj.getPropertyOrNull(PropertyValueName(name))) {
            null -> emptyList()
            is Collection<*> -> v.mapNotNull { target(it) }
            is net.akehurst.language.asm.api.AsmList -> v.elements.mapNotNull { target(it) }
            else -> listOfNotNull(target(v))
        }

        fun target(v: Any?): AsmStructure? = when (v) {
            is AsmReference -> v.value
            is AsmStructure -> v
            else -> null
        }
    }

    @Test
    fun owner_named_by_the_car_gets_the_car() {
        val r = process("person p car c owner p")
        assertEquals(emptyList(), r.errors)
        assertEquals(listOf(r.person("p")), objects(r.car("c"), "owner"))
        assertEquals(listOf(r.car("c")), objects(r.person("p"), "car"))
    }

    @Test
    fun car_named_by_the_person_gets_its_owner() {
        val r = process("person p c d car c car d")
        assertEquals(emptyList(), r.errors)
        assertEquals(listOf(r.car("c"), r.car("d")), objects(r.person("p"), "car"))
        assertEquals(listOf(r.person("p")), objects(r.car("c"), "owner"))
        assertEquals(listOf(r.person("p")), objects(r.car("d"), "owner"))
    }

    @Test
    fun both_sides_naming_the_same_link_agree() {
        val r = process("person p c car c owner p")
        assertEquals(emptyList(), r.errors)
        assertEquals(listOf(r.car("c")), objects(r.person("p"), "car"))
        assertEquals(listOf(r.person("p")), objects(r.car("c"), "owner"))
    }

    @Test
    fun two_owners_for_one_car__REF_054() {
        val r = process("person a c person b c car c")
        assertEquals(listOf("REF-054", "REF-054"), r.errors.map { it.code?.value })
        assertEquals(emptyList(), objects(r.car("c"), "owner"))
        assertEquals(emptyList(), objects(r.person("a"), "car"))
        assertEquals(emptyList(), objects(r.person("b"), "car"))
    }

    @Test
    fun car_names_another_owner__REF_054() {
        val r = process("person a c person b car c owner b")
        assertEquals(listOf("REF-054", "REF-054"), r.errors.map { it.code?.value })
        assertEquals(emptyList(), objects(r.car("c"), "owner"))
        assertEquals(emptyList(), objects(r.person("a"), "car"))
        assertEquals(emptyList(), objects(r.person("b"), "car"))
    }
}
