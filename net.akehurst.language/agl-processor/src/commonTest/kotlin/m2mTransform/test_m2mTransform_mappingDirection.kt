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

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.expressions.processor.CustomFunctionBuilder
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A mapping goes one way, towards its ':=' domain; in the other direction it is skipped (MA4, David 2026-12-21).
 * So a fallback that works in both directions is an abstract rule extended by one mapping per direction,
 * and the specific relations extend both mappings, so that they are more specific in both directions.
 * The mappings use functions registered by the user of the interpreter, one of them is given a target object (rule argument).
 */
class test_m2mTransform_mappingDirection {

    private companion object {
        val L = TypesDomainSimple.fromString(
            SimpleName("L"), SentenceContextAny(), TypesString(
                """
                namespace l
                  import std
                  data LDoc { constructor(val prefix: String) cmp val block: List<LBlock> }
                  data LBlock { constructor(val text: String) }
                  data LSection : LBlock { constructor(val text: String) }
                """.trimIndent()
            )
        ).asm!!
        val R = TypesDomainSimple.fromString(
            SimpleName("R"), SentenceContextAny(), TypesString(
                """
                namespace r
                  import std
                  data RDoc { constructor(val prefix: String) cmp val rule: List<RRule> }
                  data RRule { constructor(val name: String) }
                  data RSection : RRule { constructor(val name: String) }
                """.trimIndent()
            )
        ).asm!!

        fun AsmStructure.str(name: String) = getProperty(PropertyValueName(name)).asString().trim('\'')

        /** std functions plus 'ruleText' and 'parseRule' (which reads a property of the target object it is given) */
        class Lib : FunctionLib {
            val own = mutableMapOf<String, FunctionDefinitionFloating>()
            override val declaration: List<FunctionDefinitionFloating> get() = StdFunctionLib.declaration + own.values
            override fun findOwnedDeclarationOrNull(functionName: String) = own[functionName] ?: StdFunctionLib.findOwnedDeclarationOrNull(functionName)

            init {
                own["ruleText"] = CustomFunctionBuilder("ruleText").apply {
                    parameter("r", "RRule")
                    returnType("String")
                    execution { a -> "raw:" + (a[0] as AsmStructure).str("name") }
                }.build()
                own["parseRule"] = CustomFunctionBuilder("parseRule").apply {
                    parameter("t", "String"); parameter("tr", "RDoc")
                    returnType("String")
                    execution { a -> (a[1] as AsmStructure).str("prefix") + ":" + a[0] }
                }.build()
            }
        }

        const val RULES = """
            namespace example
            transform T(l:L, r:R) {
              top relation Doc {
                domain l d: LDoc { prefix == p  block == bs }
                domain r d2: RDoc { prefix == p  rule == rs }
                where { relate all RuleToRaw(tr := d2) { l := bs  r := rs } }
              }
              abstract rule RuleToRaw(tr: RDoc) {
                domain l b: LBlock
                domain r x: RRule
              }
              mapping RawToRule(tr: RDoc) : RuleToRaw {
                domain l b: LBlock { text == t }
                domain r x: RRule := RRule(name := parseRule(t, tr)) {}
              }
              mapping RuleToRawText(tr: RDoc) : RuleToRaw {
                domain r x: RRule { }
                domain l b: LBlock := LBlock(text := ruleText(x)) {}
              }
              relation SectionRule(tr: RDoc) : RawToRule, RuleToRawText {
                domain l b: LSection { text == n }
                domain r x: RSection { name == n }
              }
            }
        """

        data class Setup(val ogL: ObjectGraphAccessorMutator, val ogR: ObjectGraphAccessorMutator, val src: TypedObject, val srcDomain: String)

        fun setup(towards: String): Setup {
            val lib = Lib()
            val ogL = objectGraphSimpleAsm(L, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), null, lib)
            val ogR = objectGraphSimpleAsm(R, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), null, lib)
            fun str(og: ObjectGraphAccessorMutator, s: String) = og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, s)
            return when (towards) {
                "r" -> {
                    val d = ogL.createStructureValue("LDoc".asPossiblyQualifiedName, mapOf("prefix" to str(ogL, "P")))
                    val bl = listOf(
                        ogL.createStructureValue("LBlock".asPossiblyQualifiedName, mapOf("text" to str(ogL, "aRaw"))),
                        ogL.createStructureValue("LSection".asPossiblyQualifiedName, mapOf("text" to str(ogL, "sec")))
                    )
                    ogL.setProperty(d, "block", ogL.createCollectionFromQualifiedName(StdLibDefault.List.qualifiedName, bl))
                    Setup(ogL, ogR, d, "l")
                }

                else -> {
                    val d = ogR.createStructureValue("RDoc".asPossiblyQualifiedName, mapOf("prefix" to str(ogR, "P")))
                    val rl = listOf(
                        ogR.createStructureValue("RRule".asPossiblyQualifiedName, mapOf("name" to str(ogR, "aRule"))),
                        ogR.createStructureValue("RSection".asPossiblyQualifiedName, mapOf("name" to str(ogR, "sec")))
                    )
                    ogR.setProperty(d, "rule", ogR.createCollectionFromQualifiedName(StdLibDefault.List.qualifiedName, rl))
                    Setup(ogL, ogR, d, "r")
                }
            }
        }

        fun transform(towards: String) = setup(towards).let { s ->
            Agl.transform(
                M2mTransformString(RULES),
                typeDomains = mapOf(DomainReference("l") to L, DomainReference("r") to R),
                accessorMutators = mapOf(L.name to s.ogL, R.name to s.ogR),
                domains = mapOf(DomainReference(s.srcDomain) to listOf(s.src)),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference(towards)
            )
        }

        suspend fun transformSuspend(towards: String) = setup(towards).let { s ->
            Agl.transformSuspend(
                M2mTransformString(RULES),
                typeDomains = mapOf(DomainReference("l") to L, DomainReference("r") to R),
                accessorMutators = mapOf(L.name to s.ogL, R.name to s.ogR),
                domains = mapOf(DomainReference(s.srcDomain) to listOf(s.src)),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference(towards)
            )
        }

        /** type name and text/name of each element of the target's collection */
        fun elements(target: TypedObject, collection: String, prop: String): List<String> {
            @Suppress("UNCHECKED_CAST")
            val els = (target.self as AsmStructure).getProperty(PropertyValueName(collection)) as List<Any>
            return els.map { val s = it as AsmStructure; "${s.typeName.value} ${s.str(prop)}" }
        }
    }

    @Test
    fun towards_r_fallback_and_specific() = runTest {
        val expected = listOf("RRule P:aRaw", "RSection sec")
        val res = transform("r")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(expected, elements(res.targets.single(), "rule", "name"))
        val resS = transformSuspend("r")
        assertTrue(resS.issues.errors.isEmpty(), resS.issues.toString())
        assertEquals(expected, elements(resS.targets.single(), "rule", "name"))
    }

    @Test
    fun towards_l_fallback_and_specific() = runTest {
        val expected = listOf("LBlock raw:aRule", "LSection sec")
        val res = transform("l")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(expected, elements(res.targets.single(), "block", "text"))
        val resS = transformSuspend("l")
        assertTrue(resS.issues.errors.isEmpty(), resS.issues.toString())
        assertEquals(expected, elements(resS.targets.single(), "block", "text"))
    }
}
