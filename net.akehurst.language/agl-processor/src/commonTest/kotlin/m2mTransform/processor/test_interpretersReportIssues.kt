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
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.format.processor.FormatterOverTypedObject
import net.akehurst.language.format.asm.FormatDomainDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EC3 (David 22 Dec 2026): interpreters and the formatter report problems in user input as issues and carry on;
 * they do not throw.
 */
class test_interpretersReportIssues {

    private companion object {
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Drawing { cmp val discs: List<Disc> }
              data Disc { constructor(val label: String)  val size: String? }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy { TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(DRAWING_TYPES)).asm!! }

        val emptyTypes = typesDomain("test", true) { namespace("ns") { data("A") {} } }
    }

    // --- m2m interpreter ---

    @Test
    fun m2m_unresolved_template_type_is_an_issue() {
        // the transform text has an error (unknown type), so it is run with transformDomain, as a caller that ignores the errors would
        val text = """
            namespace example
            transform ShapesToDrawing(s:Shapes, d:Drawing) {
                top relation SqDisc { domain s sq:Square { } domain d disc:Unknown { } }
            }
        """.trimIndent()
        val res = Agl.m2mTransformDomain(M2mTransformString(text), mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing))
        assertTrue(res.allIssues.errors.isNotEmpty(), res.allIssues.toString())
        val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val ogD = objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        @Suppress("UNCHECKED_CAST")
        val items = ((shapesProcessor.process("square s { 1 2 }").asm!!.root.first() as AsmStructure).getProperty(PropertyValueName("itemList")) as List<Any>)
            .map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        val result = Agl.transformDomain(
            res.asm!!,
            accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),
            domains = mapOf(DomainReference("s") to items),
            ruleArguments = emptyMap(),
            targetDomainReference = DomainReference("d")
        )
        val messages = result.issues.errors.map { it.message }
        assertTrue(messages.any { it == "In relation 'SqDisc', the type 'Unknown' of domain 'd' is not resolved, the rule is not run." }, messages.toString())
    }

    // --- expressions interpreter ---

    private fun interpreter(issues: IssueHolder) = ExpressionsInterpreterOverTypedObjectCombined(ObjectGraphAccessorMutatorByReflection(emptyTypes, issues, LocationMapDefault()))

    @Test
    fun expressions_unknown_type_is_an_issue() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val i = interpreter(issues)
        i.evaluateStr(EvaluationContext.of(mapOf("x" to i.objectGraph.toTypedObject("a", StdLibDefault.AnyType))), "x as Unknown")
        assertTrue(issues.errors.any { it.message.startsWith("Type not found Unknown") }, issues.toString())
    }

    @Test
    fun expressions_no_self_is_an_issue() {
        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val i = interpreter(issues)
        val v = i.evaluateStr(EvaluationContext.of(emptyMap<String, net.akehurst.language.objectgraph.api.TypedObject>()), "\$self")
        assertTrue(i.objectGraph.isNothing(v), v.toString())
        assertTrue(issues.errors.any { it.message.startsWith("No '\$self' value is defined") }, issues.toString())
    }

    // --- formatter ---

    @Test
    fun format_unknown_format_set_is_an_issue() {
        val issues = IssueHolder(LanguageProcessorPhase.FORMAT)
        val og = ObjectGraphAccessorMutatorByReflection(emptyTypes, issues, LocationMapDefault())
        val formatter = FormatterOverTypedObject(FormatDomainDefault(SimpleName("F")), og)
        val res = formatter.formatSelf(QualifiedName("x.Unknown"), "a")
        assertEquals("", res.sentence)
        assertTrue(res.issues.errors.any { it.message == "Format set 'x.Unknown' cannot be found" }, res.issues.toString())
    }
}
