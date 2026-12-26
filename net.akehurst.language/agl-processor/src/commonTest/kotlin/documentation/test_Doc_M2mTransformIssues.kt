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

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.m2mTransform.processor.M2mTransformIssues
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/m2m-transform.md: each raises its code, with its hint.
 * They are rules of a transform between the types domains Shapes and Drawing.
 */
class test_Doc_M2mTransformIssues {

    private companion object {
        fun types(name: String, text: String) = TypesDomainSimple.fromString(SimpleName(name), SentenceContextAny(), TypesString(text.trimIndent())).let {
            it.asm ?: fail("types have errors: ${it.allIssues}")
        }

        val shapes = types(
            "Shapes", """
            namespace shapes
              import std
              data Circle { name: String  radius: Integer  tags: List<String> }
            """
        )
        val drawing = types(
            "Drawing", """
            namespace drawing
              import std
              data Disc { label: String  size: Integer }
            """
        )

        fun transform(rules: String, params: String = "s:Shapes, d:Drawing") = """
            namespace example
            transform ShapesToDrawing($params) {
              import-types shapes
              import-types drawing
            ${rules.trimIndent()}
            }
        """.trimIndent()

        fun issuesOf(text: String, withContext: Boolean = true): List<LanguageIssue> {
            val context = SentenceContextAny()
            listOf(shapes, drawing).forEach { context.addToScope(null, listOf(it.name.value), QualifiedName("TypesDomain"), null, it) }
            val res = Agl.registry.agl.m2mTransform.processor!!.process(text, options = Agl.options {
                semanticAnalysis { if (withContext) sentenceContext(context) }
            })
            return res.allIssues.all.toList()
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint, it.toString()) }
        }

        fun assertRaises(definition: LanguageIssueDefinition, rules: String, params: String = "s:Shapes, d:Drawing") = assertIn(definition, issuesOf(transform(rules, params)))

        const val OK_RULE = """
            top mapping CircleToDisc {
              domain s c:Circle { name == n }
              domain d disc:Disc := Disc() { label := n  size := 1 }
            }
        """
    }

    @Test
    fun M2M_001() = assertIn(M2mTransformIssues.M2M_001_NO_CONTEXT, issuesOf(transform(OK_RULE), withContext = false))

    @Test
    fun M2M_002() = assertRaises(M2mTransformIssues.M2M_002_DOMAIN_NOT_FOUND, OK_RULE, "s:Shape, d:Drawing")

    @Test
    fun M2M_005() = assertRaises(
        M2mTransformIssues.M2M_005_DOMAIN_NOT_PARAMETER, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain x disc:Disc := Disc() { label := n  size := 1 }
        }
        """
    )

    @Test
    fun M2M_006() = assertIn(M2mTransformIssues.M2M_006_DUPLICATE_TRANSFORM, issuesOf(transform(OK_RULE) + "\n" + transform(OK_RULE).substringAfter("namespace example\n")))

    @Test
    fun M2M_007() = assertRaises(
        M2mTransformIssues.M2M_007_TEMPLATE_NO_PROPERTY, """
        top mapping CircleToDisc {
          domain s c:Circle { title == n }
          domain d disc:Disc := Disc() { label := n  size := 1 }
        }
        """
    )

    @Test
    fun M2M_008() = assertRaises(
        M2mTransformIssues.M2M_008_REF_TEMPLATE_NOT_REF, """
        top mapping CircleToDisc {
          domain s c:Circle { &name == n }
          domain d disc:Disc := Disc() { label := n  size := 1 }
        }
        """
    )

    @Test
    fun M2M_048() {
        // 'Drawing' with a second namespace that also has a type 'Disc', both imported
        val drawingSketch = types(
            "Drawing", """
            namespace drawing
              import std
              data Disc { label: String  size: Integer }
            namespace sketch
              import std
              data Disc { label: String  size: Integer }
            """
        )
        val text = transform(OK_RULE).replace("import-types drawing", "import-types drawing\n  import-types sketch")
        val context = SentenceContextAny()
        listOf(shapes, drawingSketch).forEach { context.addToScope(null, listOf(it.name.value), QualifiedName("TypesDomain"), null, it) }
        val res = Agl.registry.agl.m2mTransform.processor!!.process(text, options = Agl.options { semanticAnalysis { sentenceContext(context) } })
        assertIn(M2mTransformIssues.M2M_048_AMBIGUOUS_TYPE_NAME, res.allIssues.all.toList())
    }

    @Test
    fun M2M_010() = assertRaises(
        M2mTransformIssues.M2M_010_CREATE_TYPE_NOT_FOUND, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc := Dot() { label := n }
        }
        """
    )

    @Test
    fun M2M_011() = assertRaises(
        M2mTransformIssues.M2M_011_ASSIGN_NO_PROPERTY, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := n  size := 1  colour := 'red' }
        }
        """
    )

    @Test
    fun M2M_012() = assertRaises(
        M2mTransformIssues.M2M_012_UNBOUND_VARIABLE, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := nn  size := 1 }
        }
        """
    )

    @Test
    fun M2M_014() = assertRaises(
        M2mTransformIssues.M2M_014_VALUE_TYPE, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := n  size := n }
        }
        """
    )

    @Test
    fun M2M_023() = assertRaises(
        M2mTransformIssues.M2M_023_DUPLICATE_PROPERTY_TEMPLATE, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n  name == m }
          domain d disc:Disc := Disc() { label := n  size := 1 }
        }
        """
    )

    @Test
    fun M2M_027() = assertRaises(M2mTransformIssues.M2M_027_DUPLICATE_RULE, OK_RULE + OK_RULE)

    @Test
    fun M2M_036() = assertRaises(
        M2mTransformIssues.M2M_036_OVERRIDE_NOTHING, """
        override top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := n  size := 1 }
        }
        """
    )
}
