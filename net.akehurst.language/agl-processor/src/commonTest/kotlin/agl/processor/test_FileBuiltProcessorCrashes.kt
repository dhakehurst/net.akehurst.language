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

package net.akehurst.language.agl.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Crashes found building processors from the agl DSL example files (language-repository/languages/agl):
 * they must give issues (or work), not throw.
 */
class test_FileBuiltProcessorCrashes {

    private companion object {
        val GRAMMAR = """
            namespace example
            grammar Shapes {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = circle | square ;
                circle = 'circle' ID ;
                square = 'square' ID ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
    }

    @Test
    fun asmTransform_extends_unresolved_rule_set__error_not_exception() {
        val transform = """
            namespace example
            asm-transform Shapes : Base {
                unit: Unit() { item := children }
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(GRAMMAR), transformStr = AsmTransformString(transform))
        val messages = res.issues.errors.map { it.message } + (res.processor?.let { p -> p.process("circle c").allIssues.errors.map { it.message } } ?: emptyList())
        assertTrue(messages.any { it.contains("Cannot resolve 'Base'") }, messages.toString())
    }

    @Test
    fun asmTransform_only_for_extended_grammar__completion_does_not_stop_processor_build() {
        val grammar = """
            namespace example
            grammar Base {
                skip leaf WS = "\s+" ;
                leaf ID = "[a-z]+" ;
            }
            grammar Shapes : Base {
                unit = item* ;
                item = 'circle' ID ;
            }
        """.trimIndent()
        val transform = """
            namespace example
            asm-transform Base {
                #override-default-transform
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammar), transformStr = AsmTransformString(transform))
        val proc = res.processor
        assertNotNull(proc, res.issues.toString())
        val cr = proc.expectedItemsAt("", 0, Agl.options { })
        assertTrue(cr.items.isNotEmpty(), cr.issues.toString())
    }

    @Test
    fun aglBase_default_goal__parses() {
        val proc = Agl.registry.agl.base.processor
        assertNotNull(proc)
        val res = proc.parse("namespace a.b")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertNotNull(res.sppt)
    }
}
