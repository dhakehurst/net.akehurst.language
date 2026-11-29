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
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * A target object must not hold objects of a source domain (D13).
 * A value of a source type given to a target object is an error: found by semantic analysis where the type of the
 * value is known, otherwise when the transform runs. Runs both modes of the combined interpreter.
 */
class test_m2mTransformInterpreter_sourceObjectsInTarget {

    private companion object {
        // source domain
        data class Link(val role: String, val targetId: String)
        data class Page(val name: String, val labels: List<String>, val links: List<Link>)

        // target domain
        data class Relation(val type: String, val targetKey: String)
        data class Node(val label: String, val relationships: List<Any>)

        val srcTypes = typesDomain("Source", true) {
            namespace("mock.src") {
                data("Page", Page::class) {
                    propertyOf(setOf(VAL, CMP, STR), "name", "String")
                    propertyOf(setOf(VAL, CMP, STR), "labels", "List") { typeArgument("String") }
                    propertyOf(setOf(VAL, CMP, STR), "links", "List") { typeArgument("Link") }
                }
                data("Link", Link::class) {
                    propertyOf(setOf(VAL, CMP, STR), "role", "String")
                    propertyOf(setOf(VAL, CMP, STR), "targetId", "String")
                }
            }
        }

        val kgTypes = typesDomain("Graph", true) {
            namespace("mock.kg") {
                data("Node") {
                    constructor_ {
                        parameter(setOf(), "label", "String")
                        parameter(setOf(), "relationships", "List") // no type arguments, so any list is accepted
                        execution { args -> Node(args[0] as String, (args[1] as List<Any>).map { (it as? TypedObject)?.self ?: it }) }
                    }
                }
                data("Relation") {
                    constructor_ {
                        parameter(setOf(), "type", "String")
                        parameter(setOf(), "targetKey", "String")
                        execution { args -> Relation(args[0] as String, args[1] as String) }
                    }
                }
            }
        }

        val typeDomains = mapOf(DomainReference("src") to srcTypes, DomainReference("kg") to kgTypes)

        /** the transform and the issues of its semantic analysis */
        fun compile(transform: String) = run {
            val context = SentenceContextAny()
            typeDomains.forEach { (_, v) -> context.addToScope(null, listOf(v.name.value), QualifiedName("TypesDomain"), null, v) }
            val res = Agl.registry.agl.m2mTransform.processor!!.process(transform, options = Agl.options { semanticAnalysis { sentenceContext(context) } })
            Pair(res.asm!!, res.allIssues)
        }

        fun transformFor(nodeExpression: String) = $$"""
            namespace test
            transform T(src:Source, kg:Graph) {
                top mapping P2N {
                    domain src p:Page {}
                    domain kg n:Node := $$nodeExpression
                }
            }
        """

        val page = Page("p1", listOf("a", "b"), listOf(Link("parent", "x"), Link("child", "y")))

        const val SOURCE_OBJECT_MSG = "of type 'mock.src.Link' of source domain 'Source'"
    }

    private enum class Mode { SYNC, SUSPEND }

    private class Run(val result: M2MTransformResult, val issues: List<IssueHolder>) {
        val allIssues get() = issues.flatMap { it.all } + result.issues.all
    }

    private suspend fun run(mode: Mode, nodeExpression: String): Run {
        val (m2m, _) = compile(transformFor(nodeExpression))
        val srcIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val kgIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val srcOg = ObjectGraphAccessorMutatorByReflection(srcTypes, srcIssues, LocationMapDefault())
        val kgOg = ObjectGraphAccessorMutatorByReflection(kgTypes, kgIssues, LocationMapDefault())
        val ogs = mapOf<SimpleName, ObjectGraphAccessorMutator>(srcTypes.name to srcOg, kgTypes.name to kgOg)
        val interp = M2mTransformInterpreterCombined(m2m, ogs, IssueHolder(LanguageProcessorPhase.INTERPRET))
        val source = mapOf(DomainReference("src") to listOf(srcOg.toTypedObject(page, srcTypes.findByQualifiedNameOrNull(QualifiedName("mock.src.Page"))!!.type())))
        val tgt = m2m.allTransformRuleSet.first()
        val res = when (mode) {
            Mode.SYNC -> interp.transform(tgt, DomainReference("kg"), emptyMap(), source)
            Mode.SUSPEND -> interp.transformSuspend(tgt, DomainReference("kg"), emptyMap(), source)
        }
        return Run(res, listOf(srcIssues, kgIssues))
    }

    private fun assertSemanticError(nodeExpression: String, valueText: String) {
        val (_, issues) = compile(transformFor(nodeExpression))
        val errs = issues.errors.filter { it.message.contains(SOURCE_OBJECT_MSG) }
        assertEquals(1, errs.size, issues.toString())
        assertTrue(errs[0].message.contains("the value '$valueText' for property 'relationships' of 'Node'"), errs[0].message)
        assertNotNull(errs[0].location, "the error has the location of the rule")
    }

    private fun assertNoSemanticError(nodeExpression: String) {
        val (_, issues) = compile(transformFor(nodeExpression))
        assertTrue(issues.errors.isEmpty(), issues.toString())
    }

    private suspend fun assertRunError(mode: Mode, nodeExpression: String) {
        val r = run(mode, nodeExpression)
        val errs = r.allIssues.filter { it.kind == LanguageIssueKind.ERROR && it.message.contains(SOURCE_OBJECT_MSG) }
        assertEquals(1, errs.size, r.allIssues.joinToString("\n"))
        assertTrue(errs[0].message.contains("for property 'relationships' of 'Node'"), errs[0].message)
    }

    private suspend fun assertRunNoIssues(mode: Mode, nodeExpression: String) {
        val r = run(mode, nodeExpression)
        assertTrue(r.allIssues.isEmpty(), r.allIssues.joinToString("\n"))
    }

    // --- semantic analysis: where the type of the value is known ---

    @Test
    fun semantic_sourceList() = assertSemanticError("Node(label := p.name, relationships := p.links) {}", "p.links")

    @Test
    fun semantic_filteredSourceList() = assertSemanticError("Node(label := p.name, relationships := p.links.filter({ l -> l.role == 'child' })) {}", "p.links.filter({ l -> l.role == 'child' })")

    @Test
    fun semantic_sourceListInPropertyAssignment() {
        val (_, issues) = compile(transformFor("Node(label := p.name, relationships := List()) { relationships := p.links }"))
        assertEquals(1, issues.errors.count { it.message.contains(SOURCE_OBJECT_MSG) }, issues.toString())
    }

    @Test
    fun semantic_mappedToTargetObjects() = assertNoSemanticError("Node(label := p.name, relationships := p.links.map({ l -> Relation(type := l.role, targetKey := l.targetId) {} })) {}")

    @Test
    fun semantic_sourceStrings() = assertNoSemanticError("Node(label := p.name, relationships := p.labels) {}")

    // --- when the transform runs ---

    private suspend fun sourceList(mode: Mode) = assertRunError(mode, "Node(label := p.name, relationships := p.links) {}")
    private suspend fun filteredSourceList(mode: Mode) = assertRunError(mode, "Node(label := p.name, relationships := p.links.filter({ l -> l.role == 'child' })) {}")
    private suspend fun identityMap(mode: Mode) = assertRunError(mode, "Node(label := p.name, relationships := p.links.map({ l -> l })) {}")
    private suspend fun listOfSourceObject(mode: Mode) {
        val r = run(mode, "Node(label := p.name, relationships := List(p)) {}")
        // TODO(D13): 'List(p)' is made by the target accessor-mutator, which cannot type the source object 'p' (it becomes 'Any'),
        //  so it is not found to be a source object; only the warning below is given
        assertTrue(r.allIssues.any { it.kind == LanguageIssueKind.WARNING && it.message.contains("cannot get type for Page") }, r.allIssues.joinToString("\n"))
    }
    private suspend fun mappedToTargetObjects(mode: Mode) = assertRunNoIssues(mode, "Node(label := p.name, relationships := p.links.map({ l -> Relation(type := l.role, targetKey := l.targetId) {} })) {}")
    private suspend fun sourceStrings(mode: Mode) = assertRunNoIssues(mode, "Node(label := p.name, relationships := p.labels) {}")

    @Test fun sourceList_combined() = runTest { sourceList(Mode.SYNC) }
    @Test fun sourceList_combinedSuspend() = runTest { sourceList(Mode.SUSPEND) }
    @Test fun filteredSourceList_combined() = runTest { filteredSourceList(Mode.SYNC) }
    @Test fun filteredSourceList_combinedSuspend() = runTest { filteredSourceList(Mode.SUSPEND) }
    @Test fun identityMap_combined() = runTest { identityMap(Mode.SYNC) }
    @Test fun identityMap_combinedSuspend() = runTest { identityMap(Mode.SUSPEND) }
    @Test fun listOfSourceObject_combined() = runTest { listOfSourceObject(Mode.SYNC) }
    @Test fun listOfSourceObject_combinedSuspend() = runTest { listOfSourceObject(Mode.SUSPEND) }
    @Test fun mappedToTargetObjects_combined() = runTest { mappedToTargetObjects(Mode.SYNC) }
    @Test fun mappedToTargetObjects_combinedSuspend() = runTest { mappedToTargetObjects(Mode.SUSPEND) }
    @Test fun sourceStrings_combined() = runTest { sourceStrings(Mode.SYNC) }
    @Test fun sourceStrings_combinedSuspend() = runTest { sourceStrings(Mode.SUSPEND) }
}
