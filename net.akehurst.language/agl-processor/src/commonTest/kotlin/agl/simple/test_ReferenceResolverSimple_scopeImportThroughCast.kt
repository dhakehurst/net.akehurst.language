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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * With strong typing (EP20) a property of one alternative of a choice is reached with an explicit cast,
 * e.g. 'inherit members-of (typeRef as Qref).id'. The references along the navigation inside the cast
 * must be resolved before the target of the 'inherit' is evaluated.
 */
class test_ReferenceResolverSimple_scopeImportThroughCast {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = def | sub ;
                member = item | use ;
                def = 'def' ID body? ;
                sub = 'sub' ID body? 'of' typeRef ;
                typeRef = qref | anyRef ;
                qref = 'ref' ID ;
                anyRef = '*' ;
                body = '{' member* '}' ;
                use = 'use' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    identify Def by id
                    identify Sub by id
                    scope Def { identify Def by id }
                    scope Sub { identify Def by id inherit members-of (typeRef as Qref).id }
                    in Qref { property id refers-to Def }
                    in Use { property id refers-to Def }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun errors(sentence: String) =
            processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } }).allIssues.errors.map { it.message }
    }

    @Test
    fun inherit_through_cast() {
        assertEquals(emptyList(), errors("def A { def M } sub B { use M } of ref A"))
    }

    @Test
    fun inherit_through_cast__supertype_defined_later() {
        assertEquals(emptyList(), errors("sub B { use M } of ref A def A { def M }"))
    }

    @Test
    fun inherit_through_cast__nested_use_before_sub() {
        // the sub is nested in another element
        assertEquals(emptyList(), errors("def A { def M } def C { sub B { use M } of ref A }"))
    }

    @Test
    fun cast_fails__error_and_nothing_inherited() {
        // Q4 (David 25 Dec 2026): the failed 'as' is an ERROR, and 'M' is then not found
        val e = errors("def A { def M } sub B { use M } of *")
        assertEquals(2, e.size, e.toString())
        assertTrue(e.any { it.startsWith("Cannot cast a value of type 'test.Test.AnyRef' to 'test.Test.Qref'") }, e.toString())
    }

    @Test
    fun safe_cast_fails__no_cast_warning() {
        val p = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = CrossReferenceString(referenceStr.value.replace("(typeRef as Qref)", "(typeRef as? Qref)"))).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
        val r = p.process("def A { def M } sub B { use M } of *", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertEquals(1, r.allIssues.errors.size, r.allIssues.toString())
        assertTrue(r.allIssues.warnings.none { it.message.contains("Cannot cast") }, r.allIssues.toString())
    }

    @Test
    fun not_found() {
        val e = errors("def A { def M } sub B { use N } of ref A")
        assertEquals(1, e.size, e.toString())
    }
}
