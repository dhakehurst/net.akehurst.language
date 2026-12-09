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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.LanguageProcessor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * With the Classic scanner and skip rules that are all leaves, the skip after a token is found once per position and its tree
 * is built from the scanned tokens. The trees and errors are the same as those of the skip parser (here: the OnDemand scanner,
 * which always runs the skip parser, gives the same trees for this grammar).
 */
class test_SkipLeavesOnly {

    private fun grammar(scanner: String) = """
        namespace test
        grammar Test {
            $scanner
            skip leaf WS = "\s+" ;
            skip leaf LINE_COMMENT = "//[^\n]*" ;
            skip leaf BLOCK_COMMENT = "/[*][^*]*[*]+([^*/][^*]*[*]+)*/" ;
            S = Stmt+ ;
            Stmt = 'var' ID '=' Expr ';' ;
            Expr = ID | Expr '/' ID ;
            leaf ID = "[a-z]+" ;
        }
    """.trimIndent()

    private fun proc(scanner: String): LanguageProcessor<Any, Any> = Agl.processorFromString<Any, Any>(grammar(scanner)).let {
        assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
        it.processor!!
    }

    private val classic = proc("#scanner: Classic")
    private val onDemand = proc("")

    private fun tree(p: LanguageProcessor<Any, Any>, sentence: String): String {
        val result = p.parse(sentence)
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        return result.sppt!!.toStringAll
    }

    @Test
    fun skip_tokens_between_tokens_and_at_the_end() {
        val sentence = "var a = b / c ; // one\n /* two */ var d=e/*three*/;\n// end"
        val actual = tree(classic, sentence)
        assertEquals(tree(onDemand, sentence), actual)
        assertTrue(actual.contains("LINE_COMMENT : '// one'"), actual)
        assertTrue(actual.contains("BLOCK_COMMENT : '/*three*/'"), actual)
    }

    @Test
    fun same_tree_whatever_was_parsed_before() {
        val fresh = tree(proc("#scanner: Classic"), "var a = b ;")
        tree(classic, "var x = y / z ; /* c */ var q = r ;")
        assertEquals(fresh, tree(classic, "var a = b ;"))
    }

    @Test
    fun error_after_skip() {
        val sentence = "var a = b ; /* c */ var = d ;"
        val classicErr = classic.parse(sentence).issues.errors.first()
        val onDemandErr = onDemand.parse(sentence).issues.errors.first()
        assertEquals("var a = b ; /* c */ var ".length, classicErr.location?.position)
        assertEquals(onDemandErr.location?.position, classicErr.location?.position)
        assertEquals(onDemandErr.message, classicErr.message)
    }
}
