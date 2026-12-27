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
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestIssues
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/m2m-transform-test.md: each raises its code, with its hint.
 * They test the transform below.
 */
class test_Doc_M2mTransformTestIssues {

    private companion object {
        val TRANSFORM = """
            namespace example
            transform ShapesToDrawing(s:Shapes, d:Drawing) {
              top relation CircleDisc {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
              }
              relation NameLabel {
                domain s c:Circle { name == n }
                domain d disc:Disc { label == n }
              }
              mapping Kind {
                domain s o:Any {}
                domain d k:String := 'shape'
              }
            }
        """.trimIndent()

        val m2m by lazy {
            val shapes = TypesDomainSimple.fromString(SimpleName("Shapes"), SentenceContextAny(), TypesString("namespace example\n  data Circle { name: String }")).asm!!
            val drawing = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString("namespace example\n  data Disc { label: String }")).asm!!
            val res = Agl.m2mTransformDomain(M2mTransformString(TRANSFORM), mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }

        fun issuesOf(testCases: String, forTransform: String = "ShapesToDrawing"): List<LanguageIssue> {
            val text = "namespace example\ntransform-test ShapesToDrawingTest for $forTransform {\n${testCases.trimIndent()}\n}"
            val res = Agl.registry.agl.m2mTransformTest.processor!!.process(text, Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } })
            return res.allIssues.all.toList()
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }

        fun assertRaises(definition: LanguageIssueDefinition, testCases: String, forTransform: String = "ShapesToDrawing") =
            assertIn(definition, issuesOf(testCases, forTransform))
    }

    @Test
    fun MTT_001() {
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process("namespace example\ntransform-test T for ShapesToDrawing { }")
        assertIn(M2mTransformTestIssues.MTT_001_NO_CONTEXT, res.allIssues.all.toList())
    }

    @Test
    fun MTT_016() {
        // 'Drawing' with a second namespace that also has a type 'Disc'
        val shapes = TypesDomainSimple.fromString(SimpleName("Shapes"), SentenceContextAny(), TypesString("namespace example\n  data Circle { name: String }")).asm!!
        val drawing = TypesDomainSimple.fromString(
            SimpleName("Drawing"), SentenceContextAny(),
            TypesString("namespace example\n  data Disc { label: String }\nnamespace sketch\n  data Disc { label: String }")
        ).asm!!
        val transform = TRANSFORM.replace("disc:Disc", "disc:example.Disc")
        val m2m2 = Agl.m2mTransformDomain(M2mTransformString(transform), mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing)).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val text = "namespace example\ntransform-test ShapesToDrawingTest for ShapesToDrawing {\n" +
                "test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' } }\n}"
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(text, Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m2)) } })
        assertIn(M2mTransformTestIssues.MTT_016_AMBIGUOUS_TYPE_NAME, res.allIssues.all.toList())
    }

    @Test
    fun MTT_002() = assertRaises(M2mTransformTestIssues.MTT_002_TRANSFORM_NOT_FOUND, "", forTransform = "ShapeToDrawing")

    @Test
    fun MTT_003() = assertRaises(
        M2mTransformTestIssues.MTT_003_DUPLICATE_TEST_CASE, """
        test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' } }
        test-case OneCircle { domain s := Circle() { name := 'd' }  domain d := Disc() { label := 'd' } }
        """
    )

    @Test
    fun MTT_004() = assertRaises(
        M2mTransformTestIssues.MTT_004_DUPLICATE_DOMAIN, """
        test-case TwoCircles { domain s := Circle() { name := 'c' }  domain s := Circle() { name := 'd' } }
        """
    )

    @Test
    fun MTT_005() = assertRaises(
        M2mTransformTestIssues.MTT_005_NOT_A_DOMAIN, """
        test-case OneCircle { domain s := Circle() { name := 'c' }  domain x := Disc() { label := 'c' } }
        """
    )

    @Test
    fun MTT_006() = assertRaises(
        M2mTransformTestIssues.MTT_006_RELATION_NOT_FOUND, """
        test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds CircleDisk }
        """
    )

    @Test
    fun MTT_007() = assertRaises(
        M2mTransformTestIssues.MTT_007_NOT_A_RELATION, """
        test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds Kind }
        """
    )

    @Test
    fun MTT_008() = assertRaises(
        M2mTransformTestIssues.MTT_008_NOT_A_TOP_RELATION, """
        test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds NameLabel }
        """
    )

    @Test
    fun MTT_009() = assertRaises(
        M2mTransformTestIssues.MTT_009_DIRECTION_NOT_A_DOMAIN, """
        test-case OneCircle { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect holds direction x }
        """
    )

    @Test
    fun MTT_010() = assertRaises(
        M2mTransformTestIssues.MTT_010_TARGET_NOT_A_DOMAIN, """
        test-case ToDisc { domain s := Circle() { name := 'c' }  expect target x := Disc() { label := 'c' } }
        """
    )

    @Test
    fun MTT_011() = assertRaises(
        M2mTransformTestIssues.MTT_011_GIVEN_AND_TARGET, """
        test-case ToDisc { domain s := Circle() { name := 'c' }  domain d := Disc() { label := 'c' }  expect target d := Disc() { label := 'c' } }
        """
    )

    @Test
    fun MTT_012() = assertRaises(
        M2mTransformTestIssues.MTT_012_DUPLICATE_TARGET, """
        test-case ToDisc { domain s := Circle() { name := 'c' }  expect target d := Disc() { label := 'c' }  expect target d := Disc() { label := 'c' } }
        """
    )

    @Test
    fun MTT_013() = assertRaises(
        M2mTransformTestIssues.MTT_013_TARGET_WITH_HOLDS, """
        test-case ToDisc { domain s := Circle() { name := 'c' }  expect target d := Disc() { label := 'c' }  expect holds }
        """
    )

    @Test
    fun MTT_014() = assertRaises(
        M2mTransformTestIssues.MTT_014_TOO_FEW_DOMAINS, """
        test-case OneCircle { domain s := Circle() { name := 'c' } }
        """
    )

    @Test
    fun MTT_015() {
        val text = "namespace example\ntransform-test T for ShapesToDrawing { }\ntransform-test T for ShapesToDrawing { }"
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(text, Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } })
        assertIn(M2mTransformTestIssues.MTT_015_DUPLICATE_TRANSFORM_TEST, res.allIssues.all.toList())
    }
}
