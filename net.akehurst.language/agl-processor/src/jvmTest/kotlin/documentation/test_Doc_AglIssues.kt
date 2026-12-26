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
package net.akehurst.language.documentation

import kotlinx.coroutines.runBlocking
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.AglIssues
import net.akehurst.language.agl.processor.MemDir
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/agl.md: each raises its code, with its hint.
 * The folder examples are loaded with Agl.registerLanguage, from folders held in memory.
 */
class test_Doc_AglIssues {

    private companion object {
        const val GRAMMAR = """namespace example
  grammar Shapes {
    skip leaf WS = "\s+" ;
    unit = shape* ;
    shape = 'circle' NAME ;
    leaf NAME = "[a-z]+" ;
  }"""

        fun folder(name: String, vararg file: Pair<String, String>) = MemDir(name, null).also { d -> file.forEach { (n, t) -> d.add(n, t) } }

        fun register(vararg folder: MemDir): List<LanguageIssue> = runBlocking { Agl.registerLanguage(folder.toList()) }.issues.all.toList()

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }
    }

    @Test
    fun AGL_002() = assertIn(AglIssues.AGL_002_NO_GRAMMAR_FILE, register(folder("Shapes", "shapes.agl-typ" to "namespace example")))

    @Test
    fun AGL_003() = assertIn(AglIssues.AGL_003_UNKNOWN_OPTION, register(folder("Shapes", "shapes.agl-grm" to GRAMMAR, "language.agl-opt" to "colour: red")))

    @Test
    fun AGL_004() = assertIn(AglIssues.AGL_004_OPTION_NO_VALUE, register(folder("Shapes", "shapes.agl-grm" to GRAMMAR, "language.agl-opt" to "goal:")))

    @Test
    fun AGL_005() = assertIn(AglIssues.AGL_005_OPTION_REPEATED, register(folder("Shapes", "shapes.agl-grm" to GRAMMAR, "language.agl-opt" to "goal: unit\ngoal: shape")))

    @Test
    fun AGL_006() = assertIn(AglIssues.AGL_006_GRAMMAR_IN_REGISTRY, register(folder("Shapes", "shapes.agl-grm" to GRAMMAR.replace("namespace example", "namespace net.akehurst.language").replace("grammar Shapes", "grammar Base"))))

    @Test
    fun AGL_007() = assertIn(AglIssues.AGL_007_GRAMMAR_DEFINED_TWICE, register(folder("A", "shapes.agl-grm" to GRAMMAR), folder("B", "shapes.agl-grm" to GRAMMAR)))

    @Test
    fun AGL_010() = assertIn(AglIssues.AGL_010_GRAMMAR_OPTION_NOT_FOUND, register(folder("Shapes", "shapes.agl-grm" to GRAMMAR, "language.agl-opt" to "grammar: Drawing")))

    @Test
    fun AGL_012() = assertIn(
        AglIssues.AGL_012_FOLDER_CYCLE, register(
            folder("A", "a.agl-grm" to "namespace example\n  grammar A : B {\n    leaf X = 'x' ;\n  }"),
            folder("B", "b.agl-grm" to "namespace example\n  grammar B : A {\n    leaf Y = 'y' ;\n  }")
        )
    )

    @Test
    fun AGL_013() = assertIn(
        AglIssues.AGL_013_DEPENDENCY_FAILED, register(
            folder("Base", "base.agl-grm" to "namespace example\n  grammar Base {\n    leaf ID = \"[a-z]+\" ;\n    list = ID Item ;\n  }"),
            folder("Shapes", "shapes.agl-grm" to "namespace example\n  grammar Shapes : Base {\n    unit = ID ;\n  }")
        )
    )

    @Test
    fun AGL_036() {
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR)).processor!!
        val res = proc.process("circle c", Agl.options { semanticAnalysis { enabled(false) } })
        assertIn(AglIssues.AGL_036_SEMANTIC_ANALYSIS_OFF, res.allIssues.all.toList())
    }
}
