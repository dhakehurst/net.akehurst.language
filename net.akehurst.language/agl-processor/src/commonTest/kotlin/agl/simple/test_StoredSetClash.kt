/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * identity design v5.1 rule 5 with DP98a and DP104a: a stored Set is never merged at resolution or at the end of a step. When the identities
 * computed at the end of the step make two different objects in it '==', it keeps both; reading it is the error (EXP-161), and the end of the
 * step reports it (REF-076).
 */
class test_StoredSetClash {

    private companion object {
        val processor = Agl.processorFromStringSimple(
            GrammarString(
                """
                namespace test
                grammar Test {
                    skip leaf WS = "\s+" ;
                    unit = cls* 'group' link* ;
                    cls = 'class' NAME ;
                    link = 'link' NAME '->' NAME ;
                    leaf NAME = "[A-Za-z]+" ;
                }
                """.trimIndent()
            ),
            typeStr = TypesString(
                """
                namespace test.model
                  import std
                  data Unit {
                    cmp var cls: List<Cls>
                    cmp var link: Set<Link>
                  }
                  data Cls {
                    constructor(val name: String)
                  }
                  data Link {
                    constructor(ref val target: Cls)
                    var name: String
                  }
                """.trimIndent()
            ),
            transformStr = AsmTransformString(
                """
                namespace test
                asm-transform Test {
                    import-types test.model
                    unit: Unit() {
                        cls := with(child[0]) children as List<Cls>
                        link := (with(child[2]) children as List<Link>).toSet()
                    }
                    cls: Cls(name := child[1]) {}
                    link: Link(&target := child[3]) { name := child[1] }
                }
                """.trimIndent()
            ),
            // a Link's identity is the name of the Cls it refers to: known only once the reference is resolved
            referenceStr = CrossReferenceString(
                """
                namespace test
                  references model {
                    identify Cls by name
                    identify Link by target.name
                    in Link { property target refers-to Cls }
                  }
                """.trimIndent()
            )
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!

        fun readSize(unit: AsmStructure): Pair<Any?, IssueHolder> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            val og = objectGraphSimpleAsm(processor.typesDomain, processor.crossReferenceDomain, issues, LocationMapDefault())
            val r = ExpressionsInterpreterOverTypedObjectCombined(og).evaluateStr(EvaluationContext.of(mapOf("u" to og.toTypedObject(unit, StdLibDefault.AnyType))), "u.link.size")
            return Pair(if (og.isNothing(r)) null else og.valueOf(r), issues)
        }
    }

    @Test
    fun different_targets__no_clash() {
        val res = processor.process("class A class B group link l -> A link m -> B", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val unit = res.asm!!.root.first() as AsmStructure
        val (size, issues) = readSize(unit)
        assertEquals(2L, size, issues.toString())
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    @Test
    fun same_target__set_keeps_both__reported_at_end_of_step__reading_is_the_error() {
        val res = processor.process("class A group link l -> A link m -> A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        // the two links are also duplicates (identity rule 7, REF-077, reported first, rule 10 (iii) before (iv))
        assertEquals(listOf("REF-077", "REF-076"), res.allIssues.errors.map { it.code?.value }, res.allIssues.toString())
        val unit = res.asm!!.root.first() as AsmStructure
        // the stored Set keeps both links
        assertEquals(2, (unit.getProperty(PropertyValueName("link")) as Collection<*>).size)
        val (size, issues) = readSize(unit)
        assertEquals(null, size, issues.toString())
        assertEquals(listOf("EXP-161"), issues.errors.map { it.code?.value }, issues.toString())
    }
}
