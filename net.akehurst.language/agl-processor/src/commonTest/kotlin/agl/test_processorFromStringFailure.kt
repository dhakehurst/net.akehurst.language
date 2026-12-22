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

package net.akehurst.language.agl

import net.akehurst.language.issues.api.IssueCollection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.parser.api.ParseStreamListener
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNode
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * EC4 (David 22 Dec 2026): when the processor cannot be built, processorFromString returns a result
 * with no processor and an error issue; it does not throw.
 */
class test_processorFromStringFailure {

    private val throwingListener = object : ParseStreamListener {
        override fun start(sentence: Sentence) = error("listener fails")
        override fun leaf(node: SpptDataNode) {}
        override fun skip(startPosition: Int, nextInputPosition: Int) {}
        override fun branch(node: SpptDataNode, numChildren: Int) {}
        override fun finished(issues: IssueCollection<LanguageIssue>) {}
        override fun failed(issues: IssueCollection<LanguageIssue>, committedUpTo: Int) {}
    }

    @Test
    fun grammar_processor_fails() {
        // a stream listener (code of the caller) that throws while the grammar definition is parsed
        val res = Agl.processorFromString<Any, Any>(
            """
            namespace test
            grammar G {
              S = 'a' ;
            }
            """.trimIndent(),
            aglOptions = Agl.options { parse { streamListener(throwingListener) } }
        )
        assertNull(res.processor, res.issues.toString())
        assertTrue(res.issues.errors.any { it.message.startsWith("Unable to create a processor from the grammar definition") }, res.issues.toString())
    }
}
