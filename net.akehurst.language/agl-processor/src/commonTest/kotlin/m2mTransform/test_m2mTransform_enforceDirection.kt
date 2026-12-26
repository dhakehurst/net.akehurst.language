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
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageIssueKind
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
 * IV1 (David 24 Dec 2026): a relation is written for every direction; a transform towards a domain that the relation cannot be enforced towards
 * (a value would have to come from inverting an expression, or from no source domain) reports an ERROR and skips the relation.
 * The semantic analyser warns about it only with option [M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS]. Check mode checks such a relation in every direction.
 */
class test_m2mTransform_enforceDirection {

    private companion object {
        val CAD_TYPES = """
            namespace cad
              import std
              data Product { val partNumber: String  val mass: String? }
        """.trimIndent()
        val DB_TYPES = """
            namespace db
              import std
              enum Kind { PART, ASSEMBLY }
              data Unit { UNIT_ID: String  MASS_KG: Real?  NAME: String?  KIND: Kind? }
        """.trimIndent()

        val cad by lazy { TypesDomainSimple.fromString(SimpleName("Cad"), SentenceContextAny(), TypesString(CAD_TYPES)).asm!! }
        val db by lazy { TypesDomainSimple.fromString(SimpleName("Db"), SentenceContextAny(), TypesString(DB_TYPES)).asm!! }
        val typeDomains by lazy { mapOf(C to cad, D to db) }
        val C = DomainReference("c")
        val D = DomainReference("d")

        fun header(rules: String) = "namespace ex\ntransform CadDb(c:Cad, d:Db) {\n  import-types cad\n  import-types db\n$rules\n}"

        enum class Mode { SYNC, SUSPEND }

        class Setup(rules: String) {
            val ogC: ObjectGraphAccessorMutator = objectGraphSimpleAsm(cad, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val ogD: ObjectGraphAccessorMutator = objectGraphSimpleAsm(db, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val m2m = Agl.m2mTransformDomain(M2mTransformString(header(rules)), typeDomains).let {
                assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
                assertTrue(it.allIssues.warnings.isEmpty(), it.allIssues.toString())
                assertNotNull(it.asm)
            }
            val ruleSet = m2m.allTransformRuleSet.first()
            val interpreter = M2mTransformInterpreterCombined(m2m, mapOf(cad.name to ogC, db.name to ogD))

            fun product(partNumber: String, mass: String) =
                ExpressionsInterpreterOverTypedObjectCombined(ogC).evaluateStr(EvaluationContext.of(emptyMap()), "Product() { partNumber := '$partNumber'  mass := '$mass' }")

            fun unit(id: String, massKg: Double, name: String = "$id-u") =
                ExpressionsInterpreterOverTypedObjectCombined(ogD).evaluateStr(EvaluationContext.of(emptyMap()), "Unit() { UNIT_ID := '$id'  MASS_KG := $massKg  NAME := '$name'  KIND := Kind.PART }")

            suspend fun transform(mode: Mode, target: DomainReference, source: TypedObject): M2MTransformResult {
                val src = mapOf((if (target == C) D else C) to listOf(source))
                return when (mode) {
                    Mode.SYNC -> interpreter.transform(ruleSet, target, emptyMap(), src)
                    Mode.SUSPEND -> interpreter.transformSuspend(ruleSet, target, emptyMap(), src)
                }
            }

            fun allIssues(res: M2MTransformResult) = res.issues.all.toList() + ogC.issues.all.toList() + ogD.issues.all.toList()
        }

        // the downstream example: 'mt' of domain c can only come from inverting the expression of domain d
        const val MASS = """
            top relation M {
                pivot id: String
                domain c p: Product { partNumber == id  mass == mt }
                domain d u: Unit { UNIT_ID == id  MASS_KG == mt.removeSuffix(' kg').toReal() }
            }
        """
        const val MASS_MESSAGE =
            "Relation 'M' cannot be enforced towards domain 'c': 'mt' would have to be found by inverting the expression 'mt.removeSuffix(' kg').toReal()' of domain 'd'. A rule meant to go one way only is written as a mapping."
    }

    private fun towards_possible_direction__creates_target(mode: Mode) = runTest {
        val su = Setup(MASS)
        val res = su.transform(mode, D, su.product("A", "12.8 kg"))
        assertEquals(emptyList(), su.allIssues(res))
        val u = res.targets.single()
        assertEquals("A", su.ogD.valueOf(u.getProperty("UNIT_ID")))
        assertEquals(12.8, su.ogD.valueOf(u.getProperty("MASS_KG")))
    }

    @Test
    fun towards_possible_direction__creates_target_sync() = towards_possible_direction__creates_target(Mode.SYNC)

    @Test
    fun towards_possible_direction__creates_target_suspend() = towards_possible_direction__creates_target(Mode.SUSPEND)

    private fun inverted_expression__error_and_skipped(mode: Mode) = runTest {
        val su = Setup(MASS)
        val res = su.transform(mode, C, su.unit("A", 12.8))
        assertEquals(emptyList(), res.targets)
        // only the ERROR: no warning about the variable having no value, no other issue
        val issues = su.allIssues(res)
        assertEquals(listOf(LanguageIssueKind.ERROR), issues.map { it.kind }, issues.toString())
        assertEquals(MASS_MESSAGE, issues.single().message)
    }

    @Test
    fun inverted_expression__error_and_skipped_sync() = inverted_expression__error_and_skipped(Mode.SYNC)

    @Test
    fun inverted_expression__error_and_skipped_suspend() = inverted_expression__error_and_skipped(Mode.SUSPEND)

    @Test
    fun inverted_expression__reported_once_for_several_sources() = runTest {
        val su = Setup(MASS)
        val src = mapOf(D to listOf(su.unit("A", 12.8), su.unit("B", 1.0)))
        val res = su.interpreter.transform(su.ruleSet, C, emptyMap(), src)
        assertEquals(emptyList(), res.targets)
        assertEquals(listOf(MASS_MESSAGE), su.allIssues(res).map { it.message })
    }

    @Test
    fun inverted_expression_in_called_relation__error_no_where_warning() = runTest {
        val su = Setup(
            """
            top relation Top {
                pivot id: String
                domain c p: Product { partNumber == id }
                domain d u: Unit { UNIT_ID == id }
                where { relate M { c := p  d := u } }
            }
            relation M {
                domain c p: Product { partNumber == id  mass == mt }
                domain d u: Unit { UNIT_ID == id  MASS_KG == mt.removeSuffix(' kg').toReal() }
            }
            """
        )
        val res = su.transform(Mode.SYNC, C, su.unit("A", 12.8))
        val issues = su.allIssues(res)
        assertEquals(listOf(LanguageIssueKind.ERROR), issues.map { it.kind }, issues.toString())
        assertTrue(issues.single().message.startsWith("Relation 'M' cannot be enforced towards domain 'c': 'mt' would have to be found by inverting"), issues.toString())
    }

    @Test
    fun target_variable_from_no_source__error_not_crash() = runTest {
        // before IV1: IllegalStateException "mt not found"
        val su = Setup(
            """
            top relation M {
                domain c p: Product { partNumber == id  mass == mt }
                domain d u: Unit { UNIT_ID == id  MASS_KG == 12.8 }
            }
            """
        )
        val res = su.transform(Mode.SYNC, C, su.unit("A", 12.8))
        assertEquals(emptyList(), res.targets)
        assertEquals(
            listOf("Relation 'M' cannot be enforced towards domain 'c': 'mt' is not given by any source domain. A rule meant to go one way only is written as a mapping."),
            su.allIssues(res).map { it.message }
        )
        // towards d it is fine
        val resD = su.transform(Mode.SYNC, D, su.product("A", "x"))
        assertEquals(emptyList(), su.allIssues(resD))
        assertEquals(1, resD.targets.size)
    }

    @Test
    fun source_expression_over_variable_of_same_source__matches() = runTest {
        // the expression 'id + '-u'' uses 'id', which the same source template binds: compared once the source is matched
        val su = Setup(
            """
            top relation M {
                domain c p: Product { partNumber == id }
                domain d u: Unit { UNIT_ID == id  NAME == id + '-u'  KIND == Kind.PART }
            }
            """
        )
        val res = su.transform(Mode.SYNC, C, su.unit("A", 12.8))
        assertEquals(emptyList(), su.allIssues(res))
        assertEquals("A", su.ogC.valueOf(res.targets.single().getProperty("partNumber")))

        val resNo = su.transform(Mode.SYNC, C, su.unit("B", 1.0, "other"))
        assertEquals(emptyList(), su.allIssues(resNo))
        assertEquals(emptyList(), resNo.targets)
    }

    @Test
    fun check_mode__both_directions_no_error() {
        val su = Setup(MASS)
        val res = su.interpreter.check(su.ruleSet, mapOf(C to listOf(su.product("A", "12.8 kg")), D to listOf(su.unit("A", 12.8))))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertTrue(res.holds, res.asString())
    }

    private fun analyse(rules: String, option: Boolean?) = run {
        val ctx = SentenceContextAny()
        typeDomains.values.forEach { ctx.addToScope(null, listOf(it.name.value), QualifiedName("TypesDomain"), null, it) }
        Agl.registry.agl.m2mTransform.processor!!.process(header(rules), Agl.options {
            semanticAnalysis {
                sentenceContext(ctx)
                option?.let { option(M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS, it) }
            }
        })
    }

    @Test
    fun semantic_analysis__no_warning_by_default() {
        val res = analyse(MASS, null)
        assertTrue(res.allIssues.isEmpty(), res.allIssues.toString())
        val resOff = analyse(MASS, false)
        assertTrue(resOff.allIssues.isEmpty(), resOff.allIssues.toString())
    }

    @Test
    fun semantic_analysis__option_warns_for_impossible_direction_only() {
        val res = analyse(MASS, true)
        assertEquals(listOf(LanguageIssueKind.WARNING), res.allIssues.map { it.kind }, res.allIssues.toString())
        val w = res.allIssues.single()
        assertEquals(LanguageProcessorPhase.SEMANTIC_ANALYSIS, w.phase)
        assertEquals(MASS_MESSAGE, w.message)
        assertNotNull(w.location)
    }

    @Test
    fun semantic_analysis__option_enum_literal_and_same_source_variable__no_warning() {
        val res = analyse(
            """
            top relation M {
                domain c p: Product { partNumber == id }
                domain d u: Unit { UNIT_ID == id  NAME == id + '-u'  KIND == Kind.PART }
            }
            """, true
        )
        assertTrue(res.allIssues.isEmpty(), res.allIssues.toString())
    }
}
