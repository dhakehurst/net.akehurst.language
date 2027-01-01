/**
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.FormatResult
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class test_FormatterOverTypedObject {

    data class TestData(val name: String, val template: FormatString, val types: TypesDomain, val self: Any, val expected: String)

    data class TestObject(
        val intValue: Int = 3,
        val strValue: String = "Hello World!",
        val listValue: List<String> = listOf("a", "b", "c")
    )

    private companion object {
        val testData = listOf<TestData>(
            TestData(
                name = "Output a String from Raw Text",
                template = FormatString(
                    """
                    namespace test
                    format Test {
                      Any -> "Hello World!"
                    }
                    """
                ),
                types = typesDomain("Test", true) { },
                self = 1,
                expected = "Hello World!"
            ),
            TestData(
                name = "Output a String from self Object, implicit template",
                template = FormatString(
                    """
                    namespace test
                    format Test {
                    }
                    """
                ),
                types = typesDomain("Test", true) { },
                self = "Hello World!",
                expected = "Hello World!"
            ),
            TestData(
                name = "Output a String from self Object, explicit template",
                template = FormatString(
                    """
                    namespace test
                    format Test {
                      TestObject -> "Hello World!"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "Hello World!"
            ),
            TestData(
                name = "Output an Integer value from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "$intValue"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "3"
            ),
            TestData(
                name = "Output a String value from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "$strValue"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "Hello World!"
            ),
            TestData(
                name = $$"using function",
                template = FormatString(
                    $$"""
                    namespace test
                    fun func(str:String) = '** ' + str + ' **'
                    format Test {
                      TestObject -> "${func(strValue)}"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "** Hello World! **"
            ),
            TestData(
                name = "Output a List value from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "$listValue"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "abc"
            ),
            TestData(
                name = $$"Output a String with $EOL from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "Hello${$EOL} World!"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = """
                    Hello
                     World!
                """.trimIndent()
            ),
            TestData(
                name = $$"Output a String with ${$EOL} from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "Hello${$EOL}World!"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = """
                    Hello
                    World!
                """.trimIndent()
            ),
            TestData(
                name = $$"Output a List value separated with ', ' from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "list: $[listValue sep ', ']"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "list: a, b, c"
            ),
            TestData(
                name = $$"Output a list separated with $EOL from self Object, explicit template",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "list:${$EOL}$[listValue sep $EOL]"
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(1, ""),
                expected = """
                   list:
                   a
                   b
                   c
                """.trimIndent()
            ),
            TestData(
                name = "Multiline tempate with 2 props",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "
                        props {
                          $intValue
                          $strValue
                        }
                      "
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(1, "xxx"),
                expected = """
                   props {
                     1
                     xxx
                   }
                """.trimIndent()
            ),
            TestData(
                name = $$"Multiline template with list elements",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test {
                      TestObject -> "
                      list:
                        $[listValue sep $EOL]
                      "
                    }
                    """
                ),
                types = typesDomain("Test", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(1, "xxx"),
                expected = """
                   list:
                     a
                     b
                     c
                """.trimIndent()
            ),
            TestData(
                name = $$"via other FormatSet",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test1 {
                      TestObject -> "Test1: ${strValue}"
                    }
                    format Test2 {
                      TestObject -> "Test2: ${intValue}  ${$self via Test1}"
                    }
                    """
                ),
                types = typesDomain("Test2", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "Test2: 3  Test1: Hello World!"
            ),
            TestData(
                name = $$"list via other FormatSet",
                template = FormatString(
                    $$"""
                    namespace test
                    format Test1 {
                      String -> "'${$self}'"
                    }
                    format Test2 {
                      TestObject -> "Test2: $[listValue sep ',' via Test1]"
                    }
                    """
                ),
                types = typesDomain("Test2", true) {
                    namespace("test") {
                        data("TestObject") {
                            propertyOf(setOf(VAL, STR), "intValue", "Integer")
                            propertyOf(setOf(VAL, STR), "strValue", "String")
                            propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                        }
                    }
                },
                self = TestObject(),
                expected = "Test2: 'a','b','c'"
            ),
        )

        fun test(data: TestData): FormatResult {
            val res = Agl.formatByReflection(data.template, data.types, data.self)
            println(res.issues)
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            val actual = res.sentence
            assertEquals(data.expected, actual)
            return res
        }
    }

    @Test
    fun all() {
        testData.forEachIndexed { idx, td ->
            println("--- $idx: ${td.name} ---")
            test(td)
        }
    }

    @Test
    fun function_with_nullable_result_catches_failure() {
        // E1a: a function whose declared result type is nullable is a catch point
        val types = typesDomain("Test", true) {
            namespace("test") {
                data("TestObject") {
                    propertyOf(setOf(VAL, STR), "intValue", "Integer")
                    propertyOf(setOf(VAL, STR), "strValue", "String")
                    propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                }
            }
        }
        val template = FormatString(
            $$"""
                namespace test
                fun big(i:Integer): Integer? = i * 9223372036854775807
                format Test {
                  TestObject -> "[${List(big(intValue), 1).size}]"
                }
            """
        )
        val res = Agl.formatByReflection(template, types, TestObject())
        println(res.issues)
        println("sentence: '${res.sentence}'")
        assertTrue(res.issues.errors.any { it.code == ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code }, res.issues.toString())
        // the call gives $nothing, so the List is still made
        assertEquals("[2]", res.sentence)
    }

    @Test
    fun function_with_non_nullable_result_does_not_catch_failure() {
        val types = typesDomain("Test", true) {
            namespace("test") {
                data("TestObject") {
                    propertyOf(setOf(VAL, STR), "intValue", "Integer")
                    propertyOf(setOf(VAL, STR), "strValue", "String")
                    propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                }
            }
        }
        val template = FormatString(
            $$"""
                namespace test
                fun big(i:Integer): Integer = i * 9223372036854775807
                format Test {
                  TestObject -> "[${List(big(intValue), 1).size}]"
                }
            """
        )
        val res = Agl.formatByReflection(template, types, TestObject())
        println(res.issues)
        println("sentence: '${res.sentence}'")
        assertTrue(res.issues.errors.any { it.code == ExpressionsIssues.EXP_125_INTEGER_OVERFLOW.code }, res.issues.toString())
        // the failure goes past the call, so the whole template expression fails
        assertEquals("[]", res.sentence)
    }

    @Test
    fun test1() {
        test(testData[1])
    }

    @Test
    fun extraOutput() {
        val td = TestData(
            name = "Create extra output",
            template = FormatString(
                $$"""
                    namespace test
                    format Test {
                      #output: 'TestObject -> "extra output"'
                      TestObject -> "$intValue"
                    }
                    """
            ),
            types = typesDomain("Test", true) {
                namespace("test") {
                    data("TestObject") {
                        propertyOf(setOf(VAL, STR), "intValue", "Integer")
                        propertyOf(setOf(VAL, STR), "strValue", "String")
                        propertyOf(setOf(VAL, STR), "listValue", "List") { typeArgument("String") }
                    }
                }
            },
            self = TestObject(),
            // the text of an object an '#output' applies to goes only to that output, the main sentence gets "" (David FD4)
            expected = ""
        )
        val actual = test(td)

        assertEquals(2, actual.output.size)
        assertEquals(setOf("sentence", "extra output"), actual.output.keys.toSet())
        assertEquals("3", actual.output["extra output"])
    }

}