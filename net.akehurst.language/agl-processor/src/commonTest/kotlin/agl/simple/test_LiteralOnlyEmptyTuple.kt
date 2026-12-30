/*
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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A concatenation (or group) of items that give no property, e.g. only literals, has the empty tuple 'TupleType<>' as its value:
 * as an alternative, in a list or an optional, the value is 'tuple { }'. In a sequence such an item gives no property,
 * also when it is in a list or an optional. As a whole rule a concatenation is a data type.
 */
class test_LiteralOnlyEmptyTuple {

    private fun check(rules: String, expectedTypes: String, expectedTransform: String, sentences: List<Pair<String, String>>) {
        val grammarStr = "namespace test\ngrammar Test {\n$rules\n}"
        val procRes = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(procRes.issues.errors.isEmpty(), procRes.issues.toString())
        val proc = procRes.processor!!
        val actualTypes = proc.typesDomain.asString().lines().dropWhile { !it.contains("namespace test.Test") }
        assertEquals(expectedTypes.trimIndent(), actualTypes.joinToString("\n") { it.trimEnd() }.trimEnd(), "Different types")
        assertEquals(expectedTransform.trimIndent(), proc.transformDomain.asString().lines().joinToString("\n") { it.trimEnd() }.trimEnd(), "Different transform")
        for ((sentence, expectedAsm) in sentences) {
            val asmRes = proc.process(sentence)
            assertTrue(asmRes.allIssues.errors.isEmpty(), asmRes.allIssues.toString())
            assertEquals(expectedAsm.trimIndent(), asmRes.asm!!.asString().trimEnd(), "Different ASM for '$sentence'")
        }
    }

    @Test
    fun alternative_of_literals_is_empty_tuple() {
        check(
            "S = R ; R = 'x' 'y' | B ; B = 'b' ;",
            """
                namespace test.Test
                  import std
                  data B {

                  }
                  data S {
                    cmp var str r: R
                  }
                  union R = TupleType<> | B
            """,
            """
                namespace test
                  asm-transform Test {
                    import-types test.Test
                    B: B() { }
                    R: when {
                      0 == ${'$'}alternative -> tuple { }
                      else -> with(child[0]) ${'$'}self
                    }
                    S: S() {
                      r := child[0]
                    }
                  }
            """,
            listOf("xy" to "test.Test.S() { r := tuple { } }", "b" to "test.Test.S() { r := test.Test.B() { } }")
        )
    }

    @Test
    fun list_rule_of_literal_groups_is_list_of_empty_tuples() {
        check(
            "S = L ; L = ('x' 'y')* ;",
            """
                namespace test.Test
                  import std
                  data S {
                    var str l: List<TupleType<>>
                  }
            """,
            """
                namespace test
                  asm-transform Test {
                    import-types test.Test
                    L: children.map({ it -> with(it) tuple { } })
                    S: S() {
                      l := child[0]
                    }
                  }
            """,
            listOf("xyxy" to """
                test.Test.S() { l := List(
                  tuple { },
                  tuple { }
                ) }
            """)
        )
    }

    @Test
    fun choice_of_literal_only_alternatives_is_empty_tuple() {
        check(
            "S = ('x' 'y' | 'z' 'w') ;",
            """
                namespace test.Test
                  import std
            """,
            """
                namespace test
                  asm-transform Test {
                    import-types test.Test
                    S: when {
                      0 == ${'$'}alternative -> tuple { }
                      else -> tuple { }
                    }
                  }
            """,
            listOf("zw" to "tuple { }")
        )
    }

    @Test
    fun literal_groups_in_a_sequence_give_no_property() {
        check(
            "S = 'a' ('x' 'y') ('[' ']')* ('(' ')')? N ; N = 'n' ;",
            """
                namespace test.Test
                  import std
                  data N {

                  }
                  data S {
                    cmp var str n: N
                  }
            """,
            """
                namespace test
                  asm-transform Test {
                    import-types test.Test
                    N: N() { }
                    S: S() {
                      n := child[4]
                    }
                  }
            """,
            listOf("axy[][]()n" to "test.Test.S() { n := test.Test.N() { } }")
        )
    }

    @Test
    fun literal_group_separator_gives_a_list() {
        check(
            "S = [N / (',' ';')]+ ; N = 'n' ;",
            """
                namespace test.Test
                  import std
                  data N {

                  }
            """,
            """
                namespace test
                  asm-transform Test {
                    import-types test.Test
                    N: N() { }
                    S: children.items
                  }
            """,
            listOf("n,;n" to """
                List(
                  test.Test.N() { },
                  test.Test.N() { }
                )
            """)
        )
    }

    @Test
    fun whole_rule_concatenation_of_literals_is_a_data_type() {
        check(
            "S = K ; K = 'x' 'y' ;",
            """
                namespace test.Test
                  import std
                  data K {

                  }
                  data S {
                    cmp var str k: K
                  }
            """,
            """
                namespace test
                  asm-transform Test {
                    import-types test.Test
                    K: K() { }
                    S: S() {
                      k := child[0]
                    }
                  }
            """,
            listOf("xy" to "test.Test.S() { k := test.Test.K() { } }")
        )
    }
}
