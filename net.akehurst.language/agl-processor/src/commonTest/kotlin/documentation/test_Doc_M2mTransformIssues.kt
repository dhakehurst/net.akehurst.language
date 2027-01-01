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
              data Square { name: String }
              data Picture { circle: List<Circle>  square: List<Square> }
            """
        )
        val drawing = types(
            "Drawing", """
            namespace drawing
              import std
              data Disc { label: String  size: Integer }
              data Label { text: String }
              data Sheet { disc: List<Disc>  mark: Set<Disc> }
              data Key { constructor(val idn code: String) var text: String? }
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

        /** a picture's circles and squares related to a sheet's discs; the examples of M2M-041..047 change one thing in it */
        fun pictureRules(discs: String = "disc == [ cd:... & sd:... ]", squareCall: String = "relate all SquareDisc { s := sq  d := sd }", squareSize: String = "2") = """
            top relation PictureSheet {
              domain s p:Picture { circle == cs  square == sq }
              domain d sh:Sheet { $discs }
              where {
                relate all CircleDisc { s := cs  d := cd }
                $squareCall
              }
            }
            relation CircleDisc {
              domain s c:Circle { name == n }
              domain d disc:Disc { label == n  size == 1 }
            }
            relation SquareDisc {
              domain s q:Square { name == n }
              domain d disc:Disc { label == n  size == $squareSize }
            }
            relation SquareLabel {
              domain s q:Square { name == n }
              domain d l:Label { text == n }
            }
        """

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

    @Test
    fun M2M_041_to_047_none_for_the_correct_rules() {
        val issues = issuesOf(transform(pictureRules()))
        assertEquals(emptyList(), issues.filter { (it.code?.value ?: "") in ((41..47) + 49).map { n -> "M2M-0$n" } }, issues.joinToString("\n"))
    }

    @Test
    fun M2M_041() = assertRaises(M2mTransformIssues.M2M_041_SEGMENT_SEVERAL_CALLS, pictureRules(squareCall = "relate all SquareDisc { s := sq  d := cd }"))

    @Test
    fun M2M_042() = assertRaises(M2mTransformIssues.M2M_042_CONCATENATION_UNORDERED, pictureRules(discs = "mark == [ cd:..., sd:... ]"))

    @Test
    fun M2M_043() = assertRaises(M2mTransformIssues.M2M_043_UNDETERMINED_SPLIT, pictureRules(discs = "disc == [ (cd:... & sd:...) | (x:..., y:...) ]"))

    @Test
    fun M2M_044() = assertRaises(M2mTransformIssues.M2M_044_SEVERAL_REMAINDERS, pictureRules(discs = "disc == [ cd:... & sd:... & x:... & ... ]"))

    @Test
    fun M2M_045() = assertRaises(
        M2mTransformIssues.M2M_045_PARTS_MAY_OVERLAP,
        pictureRules().replace("domain d disc:Disc { label == n  size == 2 }", "domain d disc:Disc { label == 'sq_' + n }")
    )

    @Test
    fun M2M_046() = assertRaises(M2mTransformIssues.M2M_046_SEGMENT_ELEMENT_TYPE, pictureRules(squareCall = "relate all SquareLabel { s := sq  d := sd }"))

    @Test
    fun M2M_047() = assertRaises(M2mTransformIssues.M2M_047_SEGMENT_CALL_NOT_ALL, pictureRules(squareCall = "relate SquareDisc { s := sq  d := sd }"))

    @Test
    fun M2M_050() = assertRaises(
        M2mTransformIssues.M2M_050_CALL_BOUNDS, """
        top relation PictureSheet {
          domain s p:Picture { circle == cs }
          domain d sh:Sheet { disc == ds }
          where { relate all[2..1] CircleDisc { s := cs  d := ds } }
        }
        relation CircleDisc { domain s c:Circle { name == n }  domain d disc:Disc { label == n  size == 1 } }
    """
    )

    @Test
    fun M2M_051() = assertRaises(
        M2mTransformIssues.M2M_051_TABLE_ROW_NEVER_USED, """
        table SizeName {
          domain s :String   domain d :String
          values '5'  to  'small'
          values '5'  to  'tiny'
        }
    """
    )

    @Test
    fun M2M_052() = assertRaises(
        M2mTransformIssues.M2M_052_SUBRULE_OMITS_BASE_TEMPLATE, """
        relation CircleDisc { domain s c:Circle { name == n }  domain d disc:Disc { label == n  size == 1 } }
        relation BigCircleDisc : CircleDisc { domain s c:Circle { name == n  radius == 10 }  domain d disc:Disc { label == n } }
    """
    )

    @Test
    fun M2M_053() = assertRaises(
        M2mTransformIssues.M2M_053_MEMBERS_MAY_OVERLAP, """
        top relation PictureSheet {
          domain s p:Picture { circle == cs }
          domain d sh:Sheet { disc == [ x:Disc { } & y:Disc { } & ... ] }
        }
    """
    )

    @Test
    fun M2M_054() = assertRaises(
        M2mTransformIssues.M2M_054_CALL_POSITION, """
        top relation CircleDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc { label == n }
        }
        top relation CircleDiscSize {
          domain s c:Circle { radius == z }
          domain d disc:Disc { size == z }
          when { (related CircleDisc { s := c  d := disc }) == true }
        }
    """
    )

    @Test
    fun M2M_055() = assertRaises(
        M2mTransformIssues.M2M_055_WHEN_CYCLE_THROUGH_NOT, """
        top relation Big {
          domain s c:Circle { name == n }
          domain d disc:Disc { label == n  size == 1 }
          when { not related Small { s := c  d := x } }
        }
        top relation Small {
          domain s c:Circle { name == n }
          domain d disc:Disc { label == n  size == 0 }
          when { not related Big { s := c  d := y } }
        }
    """
    )

    @Test
    fun M2M_056() = assertRaises(
        M2mTransformIssues.M2M_056_WHEN_CALL_INSIDE_OWN_UNIT, """
        top mapping PictureToSheet {
          domain s p:Picture { circle == cs }
          domain d sh:Sheet := Sheet() { disc := ds  mark := ms }
          where {
            map all CircleToDisc { s := cs  d := ds }
            map all CircleToMark { s := cs  d := ms }
          }
        }
        mapping CircleToDisc { domain s c:Circle { name == n }  domain d disc:Disc := Disc() { label := n  size := 1 } }
        mapping CircleToMark {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := n  size := 0 }
          when { mapped CircleToDisc { s := c } }
        }
    """
    )

    @Test
    fun M2M_058() = assertRaises(
        M2mTransformIssues.M2M_058_CALL_DOMAIN_MISSING, OK_RULE + """
        top mapping CircleToCopy {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := 'copy'  size := 0 }
          when { mapped CircleToDisc { s := c } }
        }
        """
    )

    @Test
    fun M2M_059() = assertRaises(
        M2mTransformIssues.M2M_059_CALL_VARIABLE_NOT_USED, OK_RULE + """
        top mapping CircleToCopy {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := 'copy'  size := 0 }
          when { mapped CircleToDisc { s := c  d := x } }
        }
        """
    )

    @Test
    fun M2M_060() = assertRaises(
        M2mTransformIssues.M2M_060_SOMETHING_NOT_A_DOMAIN_ARGUMENT, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := ${'$'}something  size := 0 }
        }
        """
    )

    @Test
    fun M2M_061() = assertRaises(
        M2mTransformIssues.M2M_061_CALL_FINDS_SOURCE, OK_RULE + """
        top mapping CircleToCopy {
          domain s c:Circle { name == n }
          domain d disc:Disc := Disc() { label := 'copy'  size := 0 }
          when { mapped CircleToDisc { s := ${'$'}something  d := disc } }
        }
        """
    )

    @Test
    fun M2M_057() = assertRaises(
        M2mTransformIssues.M2M_057_UPDATE_IDENTITY_NOT_SET, """
        top relation CircleToKey {
          domain s c:Circle { name == n }
          domain d k:Key { text == n }
        }
    """
    )

    @Test
    fun M2M_127() = assertRaises(M2mTransformIssues.M2M_127_SEGMENTS_NOT_SPLITTABLE, pictureRules(squareSize = "1"))

    @Test
    fun M2M_137() = assertRaises(
        M2mTransformIssues.M2M_137_UNIQUE_MAPPING_TARGET, """
        top mapping CircleToDisc {
          domain s c:Circle { name == n }
          unique domain d disc:Disc := Disc() { label := n  size := 0 }
        }
    """
    )

    @Test
    fun M2M_138() = assertRaises(
        M2mTransformIssues.M2M_138_UNIQUE_DROPPED, """
        relation CircleDisc { unique domain s c:Circle { name == n }  domain d disc:Disc { label == n } }
        relation BigCircleDisc : CircleDisc { domain s c:Circle { name == n  radius == 10 }  domain d disc:Disc { label == n } }
    """
    )
}
