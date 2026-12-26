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

package net.akehurst.language.issues.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class test_LanguageIssue {

    private fun issue(data: Any?) = LanguageIssue(LanguageIssueKind.ERROR, LanguageProcessorPhase.SEMANTIC_ANALYSIS, null, null, "m", data = data)

    @Test
    fun exceptions_with_same_class_and_message_are_equal_data() {
        val a = issue(IndexOutOfBoundsException("i 0"))
        val b = issue(IndexOutOfBoundsException("i 0"))
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
    }

    @Test
    fun exceptions_with_other_message_or_class_differ() {
        assertNotEquals(issue(IndexOutOfBoundsException("i 0")), issue(IndexOutOfBoundsException("i 1")))
        assertNotEquals(issue(IndexOutOfBoundsException("i 0")), issue(IllegalStateException("i 0")))
    }

    @Test
    fun other_data_by_equals() {
        assertEquals(issue(setOf("a")), issue(setOf("a")))
        assertNotEquals(issue(setOf("a")), issue(setOf("b")))
        assertNotEquals(issue(null), issue(setOf("a")))
    }
}
