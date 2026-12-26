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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * issue #20: a type named in a types definition of a language must be found,
 * once std, the grammar namespaces and the types created from the grammar are part of the types domain.
 */
class test_TypesDefinition_typeNotFound {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        fun typeErrors(typesStr: String): List<String> {
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
            val proc = pr.processor!!
            proc.typesDomain // builds the types (and transform) domain
            return proc.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun all_found__no_errors() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data Person { val name: String  ref val friend: List<Person>  cmp val s: S }
              data Box<T> { val content: T  val others: List<T> }
              union U { Person | Integer }
            """.trimIndent()
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun property_type_misspelled() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data Person { val name: Strin }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.joinToString("\n"))
        assertTrue(errs[0].contains("'Strin'") && errs[0].contains("property 'name' of 'Person'"), errs[0])
    }

    @Test
    fun type_argument_supertype_and_alternative_not_found() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data Person : Persn { ref val friend: List<Persn> }
              union U { Person | Intger }
            """.trimIndent()
        )
        assertEquals(3, errs.size, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("supertype of 'Person'") }, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("'Persn'") && it.contains("property 'friend'") }, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("'Intger'") && it.contains("union 'U'") }, errs.joinToString("\n"))
    }

    @Test
    fun error_has_location_and_reaches_process_result() {
        val pr = Agl.processorFromStringSimple(
            GrammarString(grammarStr), typeStr = TypesString(
                """
                namespace test.Test
                  import std
                  data Person { val name: Strin }
                """.trimIndent()
            )
        )
        val proc = pr.processor!!
        val res = proc.process("a bob")
        val err = res.allIssues.errors.firstOrNull { it.message.contains("'Strin'") }
        assertNotNull(err, res.allIssues.toString())
        val loc = proc.allIssues.errors.first { it.message.contains("'Strin'") }.location
        assertNotNull(loc)
        assertEquals(3, loc.line)
    }

    // EP76 (David 2026-12-22): collections (and every generic type) always have their type arguments
    @Test
    fun generic_type_without_type_arguments__error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data Person { val friend: List  val tags: Map<String> }
              data Box<T> { val content: T }
              data Holder { cmp val box: Box  cmp val boxes: List<Box> }
            """.trimIndent()
        )
        assertEquals(4, errs.size, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("'List'") && it.contains("property 'friend'") && it.contains("needs 1 type argument(s), 0 given") }, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("'Map'") && it.contains("property 'tags'") && it.contains("needs 2 type argument(s), 1 given") }, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("'Box'") && it.contains("property 'box'") }, errs.joinToString("\n"))
        assertTrue(errs.any { it.contains("'Box'") && it.contains("property 'boxes'") }, errs.joinToString("\n"))
    }

    @Test
    fun type_arguments_on_non_generic_type__error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data Person { val name: String<Integer> }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.joinToString("\n"))
        assertTrue(errs[0].contains("'String'") && errs[0].contains("needs 0 type argument(s), 1 given"), errs[0])
    }

}
