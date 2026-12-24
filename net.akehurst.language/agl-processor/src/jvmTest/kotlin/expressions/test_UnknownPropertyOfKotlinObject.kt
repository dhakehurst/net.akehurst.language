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

package net.akehurst.language.expressions.processor.unknownproperty

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterCombined
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.EvaluationResult
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Doc(val title: String) {
    val broken: String get() = error("broken for $title")
}

data class Item(val name: String, val props: Map<String, Any?>)

/**
 * Reading a property that a Kotlin object does not have is the EP14 type error, an ERROR without data;
 * reading a property whose getter throws is an ERROR with the exception as data (BT2) (app report, David 24 Dec 2026).
 * The type declares a property that the Kotlin class does not have: an ERROR without data (UP1).
 * Each for a type whose properties have accessor lambdas, and for one without (read by reflection).
 */
class test_UnknownPropertyOfKotlinObject {

    private companion object {
        /** the properties of Doc have accessor lambdas */
        val boundTypes: TypesDomain = typesDomain("Source", true) {
            namespace("mock.src") {
                data("Doc", Doc::class) {
                    propertyOfWithBinding<Doc, String>(setOf(VAL, STR), "title", "String", accessor = { d -> d.title })
                    propertyOfWithBinding<Doc, String>(setOf(VAL, DER), "broken", "String", accessor = { d -> d.broken })
                    propertyOf(setOf(VAL, STR), "missing", "String")
                }
            }
        }

        /** the properties of Doc are read by reflection */
        val reflectionTypes: TypesDomain = typesDomain("Source", true) {
            namespace("mock.src") {
                data("Doc", Doc::class) {
                    propertyOf(setOf(VAL, STR), "title", "String")
                    propertyOf(setOf(VAL, DER), "broken", "String")
                    propertyOf(setOf(VAL, STR), "missing", "String")
                }
            }
        }

        val tgtTypes = typesDomain("Target", true) {
            namespace("mock.tgt") {
                data("Item") {
                    constructor_ {
                        parameter(setOf(), "name", "String")
                        parameter(setOf(), "props", "Map") { typeArgument("String"); typeArgument("Any") }
                        @Suppress("UNCHECKED_CAST")
                        execution { args -> Item(args[0] as String, args[1] as Map<String, Any?>) }
                    }
                }
            }
        }
    }

    private fun typeOfDoc(types: TypesDomain) = types.findTypeByQualifiedNameOrNull(QualifiedName("mock.src.Doc"))!!.type()

    private fun accessorMutator(types: TypesDomain, issues: IssueHolder) =
        ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(types))

    private suspend fun evaluate(types: TypesDomain, expression: String, suspend: Boolean): EvaluationResult {
        val og = accessorMutator(types, IssueHolder(LanguageProcessorPhase.INTERPRET))
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
        val self = og.toTypedObject(Doc("D1"), typeOfDoc(types))
        val evc = EvaluationContext.ofSelf(self)
        return when (suspend) {
            false -> interpreter.evaluateStrWithIssues(evc, expression)
            true -> interpreter.evaluateStrWithIssuesSuspend(evc, expression)
        }
    }

    private fun assertOneError(issues: List<LanguageIssue>, messagePrefix: String): LanguageIssue {
        assertEquals(1, issues.size, issues.joinToString("\n"))
        val issue = issues.first()
        assertTrue(issue.message.startsWith(messagePrefix), issue.message)
        return issue
    }

    // --- expressions ---

    private suspend fun unknown(types: TypesDomain, suspend: Boolean) {
        val r = evaluate(types, "x", suspend)
        assertTrue(r.value.isNothing)
        val issue = assertOneError(r.issues.errors.toList(), "Property 'x' not found on 'Doc'")
        assertNull(issue.data)
        assertEquals(1, r.issues.all.size, r.issues.toString())
    }

    private suspend fun unknownAsReference(types: TypesDomain, suspend: Boolean) {
        val r = evaluate(types, "&x", suspend)
        assertTrue(r.value.isNothing)
        val issue = assertOneError(r.issues.errors.toList(), "Property 'x' not found on 'Doc'")
        assertNull(issue.data)
    }

    private suspend fun getterThrows(types: TypesDomain, suspend: Boolean) {
        val r = evaluate(types, "broken", suspend)
        assertTrue(r.value.isNothing)
        val issue = assertOneError(r.issues.errors.toList(), "Reading property 'broken' of 'Doc' failed: IllegalStateException: broken for D1")
        assertIs<IllegalStateException>(issue.data)
        assertEquals(1, r.issues.all.size, r.issues.toString())
    }

    private suspend fun declaredNotOnClass(types: TypesDomain, suspend: Boolean) {
        val r = evaluate(types, "missing", suspend)
        assertTrue(r.value.isNothing)
        val issue = assertOneError(r.issues.errors.toList(), "Property 'missing' of 'Doc' is not on class 'Doc'")
        assertNull(issue.data)
    }

    private suspend fun known(types: TypesDomain, suspend: Boolean) {
        val r = evaluate(types, "title", suspend)
        assertEquals("D1", r.value.self)
        assertTrue(r.issues.isEmpty(), r.issues.toString())
    }

    @Test fun bound_known() = runTest { known(boundTypes, false) }
    @Test fun bound_known_suspend() = runTest { known(boundTypes, true) }
    @Test fun reflection_known() = runTest { known(reflectionTypes, false) }
    @Test fun reflection_known_suspend() = runTest { known(reflectionTypes, true) }

    @Test fun bound_unknown() = runTest { unknown(boundTypes, false) }
    @Test fun bound_unknown_suspend() = runTest { unknown(boundTypes, true) }
    @Test fun reflection_unknown() = runTest { unknown(reflectionTypes, false) }
    @Test fun reflection_unknown_suspend() = runTest { unknown(reflectionTypes, true) }

    @Test fun bound_unknownAsReference() = runTest { unknownAsReference(boundTypes, false) }
    @Test fun reflection_unknownAsReference() = runTest { unknownAsReference(reflectionTypes, false) }

    @Test fun bound_getterThrows() = runTest { getterThrows(boundTypes, false) }
    @Test fun bound_getterThrows_suspend() = runTest { getterThrows(boundTypes, true) }
    @Test fun reflection_getterThrows() = runTest { getterThrows(reflectionTypes, false) }
    @Test fun reflection_getterThrows_suspend() = runTest { getterThrows(reflectionTypes, true) }

    @Test fun bound_declaredNotOnClass() = runTest { declaredNotOnClass(boundTypes, false) }
    @Test fun bound_declaredNotOnClass_suspend() = runTest { declaredNotOnClass(boundTypes, true) }
    @Test fun reflection_declaredNotOnClass() = runTest { declaredNotOnClass(reflectionTypes, false) }
    @Test fun reflection_declaredNotOnClass_suspend() = runTest { declaredNotOnClass(reflectionTypes, true) }

    // --- m2m transform: 'd.x' in a Pair(...) of a constructor argument ---

    private class Run(val items: List<Item>, val issues: List<LanguageIssue>)

    /** the transform text checked (semantic analysis on) */
    private fun checkTransform(types: TypesDomain, property: String) = run {
        val context = SentenceContextAny()
        listOf(types, tgtTypes).forEach { v -> context.addToScope(null, listOf(v.name.value), QualifiedName("TypesDomain"), null, v) }
        val text = $$"""
            namespace test
            transform T(src:Source, tgt:Target) {
                top mapping D2I {
                    domain src d:Doc {}
                    domain tgt i:Item := Item(name := 'n', props := Map(Pair('p', d.$$property))) {}
                }
            }
        """
        Agl.registry.agl.m2mTransform.processor!!.process(text, options = Agl.options { semanticAnalysis { sentenceContext(context) } })
    }

    private suspend fun transform(types: TypesDomain, property: String, suspend: Boolean): Run {
        val res = checkTransform(types, property)
        check(res.allIssues.errors.isEmpty()) { res.allIssues.toString() }
        val m2m = res.asm!!
        val srcIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val tgtIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val srcOg = accessorMutator(types, srcIssues)
        val tgtOg = ObjectGraphAccessorMutatorByReflection(tgtTypes, tgtIssues, LocationMapDefault())
        val ogs = mapOf<SimpleName, ObjectGraphAccessorMutator>(types.name to srcOg, tgtTypes.name to tgtOg)
        val interp = M2mTransformInterpreterCombined(m2m, ogs, IssueHolder(LanguageProcessorPhase.INTERPRET))
        val source = mapOf(DomainReference("src") to listOf(srcOg.toTypedObject(Doc("D1"), typeOfDoc(types))))
        val rs = m2m.allTransformRuleSet.first()
        val result = when (suspend) {
            false -> interp.transform(rs, DomainReference("tgt"), emptyMap(), source)
            true -> interp.transformSuspend(rs, DomainReference("tgt"), emptyMap(), source)
        }
        // an issue can be reported to an accessor-mutator's holder and to the result: each distinct issue once
        val issues = (srcIssues.all + tgtIssues.all + result.issues.all).distinctBy { Triple(it.kind, it.message, it.data?.let { d -> d::class }) }
        return Run(result.targets.map { tgtOg.untyped(it) as Item }, issues)
    }

    // EP78 (David 24 Dec 2026): m2m strict typing is an ERROR, so 'd.x' is found when the transform is checked and the transform is not run;
    // the run-time error (EP14) is covered by the expression tests above
    private fun transformUnknown(types: TypesDomain) {
        val res = checkTransform(types, "x")
        val errs = res.allIssues.errors.toList()
        assertEquals(1, errs.size, errs.toString())
        assertTrue(errs[0].message.endsWith("Type 'Doc' has no property 'x'"), errs[0].message)
    }

    private suspend fun transformGetterThrows(types: TypesDomain, suspend: Boolean) {
        val r = transform(types, "broken", suspend)
        val issue = assertOneError(r.issues.filter { it.kind == net.akehurst.language.issues.api.LanguageIssueKind.ERROR }, "Reading property 'broken' of 'Doc' failed: IllegalStateException: broken for D1")
        assertIs<IllegalStateException>(issue.data)
    }

    @Test fun transform_bound_unknown() = transformUnknown(boundTypes)
    @Test fun transform_bound_unknown_suspend() = transformUnknown(boundTypes)
    @Test fun transform_reflection_unknown() = transformUnknown(reflectionTypes)
    @Test fun transform_reflection_unknown_suspend() = transformUnknown(reflectionTypes)

    @Test fun transform_bound_getterThrows() = runTest { transformGetterThrows(boundTypes, false) }
    @Test fun transform_bound_getterThrows_suspend() = runTest { transformGetterThrows(boundTypes, true) }
    @Test fun transform_reflection_getterThrows() = runTest { transformGetterThrows(reflectionTypes, false) }
    @Test fun transform_reflection_getterThrows_suspend() = runTest { transformGetterThrows(reflectionTypes, true) }
}
