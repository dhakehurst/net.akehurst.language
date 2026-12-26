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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * EP73 (David 21 Dec 2026): for a 'ref' property p (as Reference<K,V>), the m2m template 'p == e' is about the referred object (e: V),
 * '&p == e' about the reference (e: K, a name String/List<String> or a reference), as for 'p := e' / '&p := e'.
 */
class test_m2mTransform_referenceTemplate {

    private companion object {
        val SHAPES_TYPES = """
            namespace shapes
              import std
              data Circle { constructor(val name: String)  ref val other: Circle? }
        """.trimIndent()
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc { constructor(val label: String)  ref val other: Disc?  val note: String? }
        """.trimIndent()

        val shapes by lazy { TypesDomainSimple.fromString(SimpleName("Shapes"), SentenceContextAny(), TypesString(SHAPES_TYPES)).asm!! }
        val drawing by lazy { TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES)).asm!! }
        val typeDomains by lazy { mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing) }
        val S = DomainReference("s")
        val D = DomainReference("d")

        fun header(rules: String) = "namespace example\ntransform ShapesToDrawing(s:Shapes, d:Drawing) {\n  import-types shapes\n  import-types drawing\n$rules\n}"

        fun errors(rules: String): List<String> =
            Agl.m2mTransformDomain(M2mTransformString(header(rules)), typeDomains).allIssues.errors.map { it.message }

        class Setup(rules: String) {
            val ogS: ObjectGraphAccessorMutator = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val ogD: ObjectGraphAccessorMutator = objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val m2m = Agl.m2mTransformDomain(M2mTransformString(header(rules)), typeDomains).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                assertNotNull(it.asm)
            }
            val ruleSet = m2m.allTransformRuleSet.first()
            val interpreter = M2mTransformInterpreterCombined(m2m, mapOf(shapes.name to ogS, drawing.name to ogD))

            fun objS(expression: String): TypedObject = ExpressionsInterpreterOverTypedObjectCombined(ogS).evaluateStr(EvaluationContext.of(emptyMap()), expression)
        }
    }

    @Test
    fun asString_keeps_ampersand() {
        val rules = """
            top relation CircleDisc {
                domain s c:Circle { name == n  &other == 'x' }
                domain d disc:Disc { label == n  &other == n + '2' }
            }
        """
        val asm = Agl.m2mTransformDomain(M2mTransformString(header(rules)), typeDomains).asm!!
        val text = asm.asString()
        assertTrue(text.contains("&other == 'x'"), text)
        assertTrue(text.contains("label == n"), text)
    }

    @Test
    fun reference_from_name_no_error() {
        assertEquals(emptyList(), errors("top relation CircleDisc { domain s c:Circle { name == n } domain d disc:Disc { label == n  &other == n + '2' } }"))
    }

    @Test
    fun value_from_name_is_error() {
        val e = errors("top relation CircleDisc { domain s c:Circle { name == n } domain d disc:Disc { label == n  other == n + '2' } }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'other == ...' needs a value of that type") && e[0].contains("'&other == ...'"), e[0])
    }

    @Test
    fun reference_from_integer_is_error() {
        val e = errors("top relation CircleDisc { domain s c:Circle { name == n } domain d disc:Disc { label == n  &other == 1 + 2 } }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'&other == ...' sets the reference") && e[0].contains("Integer"), e[0])
    }

    @Test
    fun ampersand_on_non_ref_property_is_error() {
        val e = errors("top relation CircleDisc { domain s c:Circle { name == n } domain d disc:Disc { label == n  &note == n + '2' } }")
        assertEquals(1, e.size, e.joinToString("\n"))
        assertTrue(e[0].contains("'&note == ...'") && e[0].contains("not declared 'ref'"), e[0])
    }

    @Test
    fun ampersand_with_object_template_is_error() {
        val e = errors("top relation CircleDisc { domain s c:Circle { name == n } domain d disc:Disc { label == n  &other == o:Disc { } } }")
        assertTrue(e.any { it.contains("cannot be an object template") }, e.joinToString("\n"))
    }

    @Test
    fun target_reference_set_from_name() {
        val su = Setup("top relation CircleDisc { domain s c:Circle { name == n } domain d disc:Disc { label == n  &other == n + '2' } }")
        val res = su.interpreter.transform(su.ruleSet, D, emptyMap(), mapOf(S to listOf(su.objS("Circle(name := 'c') {}"))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val disc = res.targets.single().untyped as AsmStructure
        val other = disc.getProperty(PropertyValueName("other"))
        assertTrue(other is AsmReference, "${other?.let { it::class.simpleName }}: ${other?.asString()}")
        assertEquals(listOf("c2"), other.reference.part)
    }

    @Test
    fun source_matched_by_reference_name() {
        val su = Setup("top mapping CircleName { domain s c:Circle { name == n  &other == 'x' } domain d l:String := n }")
        val circles = listOf(su.objS("Circle(name := 'c1') { &other := 'x' }"), su.objS("Circle(name := 'c2') { &other := 'y' }"))
        val res = su.interpreter.transform(su.ruleSet, D, emptyMap(), mapOf(S to circles))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("'c1'"), res.targets.map { it.untyped.asString().trim() })
    }
}
