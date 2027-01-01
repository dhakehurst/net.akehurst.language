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

package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** A preference rule for a rule that is not found is reported as GRM-017 with its name, and the processor is not built (break-it B13). */
class test_PreferenceForUnknownRule {

    @Test
    fun unknown_rule_after_preference() {
        val grammar = "namespace test\ngrammar Test {\nE = v | add ;\nadd = E '+' E ;\nleaf v = \"[a-z]+\" ;\npreference Nope {\n    add on '+' left\n}\n}"
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        val errors = res.issues.errors.toList()
        assertEquals(1, errors.size, errors.joinToString("\n"))
        assertEquals(AglGrammarIssues.GRM_017_RULE_NOT_FOUND.code, errors[0].code)
        assertTrue(errors[0].message.contains("'Nope'"), errors[0].message)
    }
}
