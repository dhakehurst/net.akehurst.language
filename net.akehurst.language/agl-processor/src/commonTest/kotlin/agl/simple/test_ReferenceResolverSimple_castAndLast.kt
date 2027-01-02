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
 * With strong typing (EP20) a property of one alternative of a choice is reached with an explicit cast.
 * - An element named by a reference reached through a cast (e.g. 'identify Perform by (typeRef as Qref).&path.reference.part.last')
 *   must not resolve its own reference to itself.
 * - In an 'inherit members-of' target, 'last' (and 'first') is that of the list, not a property of each element
 *   (e.g. 'members-of qref.last.path').
 */
class test_ReferenceResolverSimple_castAndLast {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = def | part | sub ;
                member = item | perform | use ;
                def = 'def' ID body? ;
                part = 'part' ID body? ;
                sub = 'sub' ID 'of' qref+ body? ;
                perform = 'perform' typeRef ;
                typeRef = qref | anyRef ;
                qref = 'ref' path ;
                anyRef = '*' ;
                path = [ID / '.']+ ;
                body = '{' member* '}' ;
                use = 'use' path ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references Test {
                    refer-to Def by id
                    refer-to Part by id
                    refer-to Sub by id
                    refer-to Perform by (typeRef as Qref).&path.reference.part.last
                    scope Def { refer-to Def by id }
                    scope Part { refer-to Def by id refer-to Perform by (typeRef as Qref).&path.reference.part.last }
                    scope Sub { refer-to Def by id inherit members-of qref.last.path }
                    scope Perform { inherit members-of (typeRef as Qref).path }
                    in Qref { property path refers-to Def }
                    in Use { property path refers-to Def | Perform }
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
    fun named_by_reference_through_cast__not_resolved_to_itself() {
        // inside 'v', 'A' is the 'perform' named 'A'; its own reference 'A' must refer to 'def A', not to itself
        assertEquals(emptyList(), errors("def A { def g } part v { perform ref A use A.g }"))
    }

    @Test
    fun named_by_reference_through_cast__member_not_found() {
        val e = errors("def A { def g } part v { perform ref A use A.h }")
        assertEquals(1, e.size, e.toString())
    }

    @Test
    fun inherit_members_of_last() {
        assertEquals(emptyList(), errors("def A { def M } def B { def N } sub S of ref A ref B { use N }"))
    }

    @Test
    fun inherit_members_of_last__not_first() {
        val e = errors("def A { def M } def B { def N } sub S of ref A ref B { use M }")
        assertEquals(1, e.size, e.toString())
    }
}
