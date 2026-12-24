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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * EP26 (David 2026-12-01): reading a reference property 'p' gives a value of the declared type of 'p',
 * whether or not the reference is resolved yet; '.&p' gives the reference itself.
 * EP36/EP37 (David 2026-12-05): a property derived from the grammar that the references definition refers to
 * (here 'path', List<String>) becomes a 'ref' property of the referred to type, so 'p' is the referred element.
 */
class test_ReferencePropertyValue {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = item* ;
                item = def | red ;
                def = 'def' ID ;
                red = 'redefines' qref ;
                qref = 'ref' path ;
                path = [ID / '.']+ ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test.Test
                identify Def by id
                identify Red by qref.&path.reference.part.last
                references {
                    in Qref { property path refers-to Def }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }
    }

    @Test
    fun derived_reference_property_gives_the_referred_element__written_name_from_the_reference() {
        val result = processor.process("def A redefines ref A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val red = ((result.asm!!.root[0] as AsmStructure).getProperty(PropertyValueName("item")) as List<*>)[1] as AsmStructure
        val qref = red.getProperty(PropertyValueName("qref")) as AsmStructure
        assertTrue(qref.getProperty(PropertyValueName("path")) is AsmReference, "the reference is resolved")

        val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(ObjectGraphAccessorMutatorByReflection(processor.typesDomain, issues, LocationMapDefault()))
        val redType = processor.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.Red"))!!.type()
        val evc = EvaluationContext.ofSelf(interpreter.objectGraph.toTypedObject(red, redType))

        // EP37 (David 2026-12-05): 'path', derived from the grammar, is changed by the references definition into 'ref path: Def',
        // so 'qref.path' is the Def and the written name is that of the reference
        val def = ((result.asm!!.root[0] as AsmStructure).getProperty(PropertyValueName("item")) as List<*>)[0] as AsmStructure
        assertTrue(interpreter.evaluateStr(evc, "qref.path").self === def)
        assertEquals("A", interpreter.evaluateStr(evc, "qref.&path.reference.part.last").untyped)
        assertTrue(interpreter.evaluateStr(evc, "qref.&path").self is AsmReference)
        assertEquals(emptyList(), issues.all.toList())
    }
}
