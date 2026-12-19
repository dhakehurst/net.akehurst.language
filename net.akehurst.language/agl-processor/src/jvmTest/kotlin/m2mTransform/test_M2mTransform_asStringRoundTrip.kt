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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * asString of the M2M ASM gives text of the M2mTransform language:
 * for each valid sentence of the language repository, the printed text parses again and prints the same.
 */
class test_M2mTransform_asStringRoundTrip {

    private val sentenceDir = File("../language-repository/languages/agl/M2mTransform/valid")

    private fun print(text: String, goal: String? = null): Pair<String?, String> {
        val res = Agl.registry.agl.m2mTransform.processor!!.process(text, Agl.options {
            parse { goal?.let { goalRuleName(it) } }
            semanticAnalysis { enabled(false) }
        })
        return when {
            res.allIssues.errors.isNotEmpty() || null == res.asm -> Pair(null, res.allIssues.errors.joinToString(separator = "\n"))
            else -> Pair(res.asm!!.asString(), "")
        }
    }

    @Test
    fun valid_sentences_round_trip() {
        assertTrue(sentenceDir.isDirectory, "missing ${sentenceDir.absolutePath}")
        val files = sentenceDir.listFiles()!!.filter { it.isFile }.sortedBy { it.name }
        assertTrue(files.isNotEmpty())
        val problems = mutableListOf<String>()
        files.forEach { f ->
            val (t1, e1) = print(f.readText())
            when (t1) {
                null -> problems.add("${f.name}: sentence does not parse: $e1")
                else -> {
                    val (t2, e2) = print(t1)
                    when {
                        null == t2 -> problems.add("${f.name}: printed text does not parse: $e2\n--- printed:\n$t1")
                        t1 != t2 -> problems.add("${f.name}: printed text prints differently\n--- first:\n$t1\n--- second:\n$t2")
                    }
                }
            }
        }
        assertTrue(problems.isEmpty(), "${problems.size} of ${files.size} sentences fail:\n" + problems.joinToString(separator = "\n\n"))
    }

    @Test
    fun transform_test_round_trip() {
        val text = """
            namespace test
            transform-test Test(d1:D1, d2:D2) {
              test-case TC {
                domain d1 := X() {}
                domain d2 := Y() { a := 'b' }
              }
            }
        """.trimIndent()
        val (t1, e1) = print(text, "testUnit")
        assertTrue(null != t1, e1)
        val expected = """
            namespace test
              transform-test Test(d1: D1, d2: D2) {
                test-case TC {
                  domain d1 := X() { }
                  domain d2 := Y() {
                    a := 'b'
                  }
                }
              }
        """.trimIndent()
        kotlin.test.assertEquals(expected, t1)
        val (t2, e2) = print(t1!!, "testUnit")
        kotlin.test.assertEquals(t1, t2, e2)
    }
}
