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
 * Emptied ends (DP78a, Part I, Def. Associations): a non-nullable single-valued end on an object built in the step,
 * still empty when the step ends (after the resolution), is reported at the end of the step.
 */
class test_EmptiedEnds_endOfStep {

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
                  association { end ref var car: List<Car>  end ref var owner: Person }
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

        fun errorCodes(sentence: String): List<String?> {
            val res = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(null != res.asm, res.allIssues.toString())
            return res.allIssues.errors.map { it.code?.value }
        }
    }

    @Test
    fun owner_given_by_the_car() {
        assertEquals(emptyList(), errorCodes("person p car c owner p"))
    }

    @Test
    fun owner_given_by_the_resolution_of_the_person() {
        // the car is built without an owner; the resolution links it before the step ends
        assertEquals(emptyList(), errorCodes("person p c car c"))
    }

    @Test
    fun no_owner_at_the_end_of_the_step__EXP_157() {
        assertEquals(listOf("EXP-157"), errorCodes("person p car c"))
    }

    @Test
    fun an_unresolved_owner_is_reported_only_by_the_resolution() {
        assertEquals(1, errorCodes("car c owner q").size)
        assertTrue(errorCodes("car c owner q").none { it == "EXP-157" })
    }
}
