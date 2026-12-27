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
import kotlin.test.assertTrue

/**
 * F11: a property with the name of an inherited property redefines it, its type must conform to the inherited type,
 * and be the same if either property is 'var'.
 */
class test_TypesDefinition_redefinedProperty {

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
    fun subtype__no_error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data C { }
              data D : C { }
              data A { cmp val x: C?  val n: Integer }
              data B : A { cmp val x: D  val n: Integer }
            """.trimIndent()
        )
        assertEquals(emptyList(), errs)
    }

    @Test
    fun unrelated_type__error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data A { val p: Integer }
              data B : A { val p: String }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.joinToString("\n"))
        assertTrue(errs[0].contains("Property 'p' of 'B' redefines property 'p' of 'A'"), errs[0])
    }

    @Test
    fun nullable_for_not_nullable__error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data A { val p: Integer }
              data B : A { val p: Integer? }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.joinToString("\n"))
    }

    @Test
    fun var_needs_same_type__error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data C { }
              data D : C { }
              data A { cmp var x: C }
              data B : A { cmp var x: D }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.joinToString("\n"))
        assertTrue(errs[0].contains("the same type as 'C'"), errs[0])
    }

    @Test
    fun var_redefining_val_with_subtype__no_error() {
        // only a var in the supertype can be written through the supertype
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data C { }
              data D : C { }
              data A { cmp val x: C? }
              data B : A { cmp var x: D }
            """.trimIndent()
        )
        assertTrue(errs.isEmpty(), errs.joinToString("\n"))
    }

    @Test
    fun val_redefining_var_with_subtype__error() {
        val errs = typeErrors(
            """
            namespace test.Test
              import std
              data C { }
              data D : C { }
              data A { cmp var x: C }
              data B : A { cmp val x: D }
            """.trimIndent()
        )
        assertEquals(1, errs.size, errs.joinToString("\n"))
        assertTrue(errs[0].contains("the same type as 'C'"), errs[0])
    }
}
