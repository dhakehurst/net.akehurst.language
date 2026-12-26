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

package net.akehurst.language.m2mTransform.processor.failedread

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class Part(val name: String)

/** reading 'name' or 'items' throws when [fail] is true; 'items' is null when [nullItems] is true */
class Src(val title: String, private val fail: Boolean = false, private val nullItems: Boolean = false) {
    val name: String get() = if (fail) error("cannot read name of $title") else title
    val items: List<Part>? get() = if (fail) error("cannot read items of $title") else if (nullItems) null else listOf(Part("$title-1"), Part("$title-2"))
}

/**
 * An ERROR that only follows from a \$nothing given by a property that could not be read (app report, David 24 Dec 2026):
 * - FR1: 'map all' / 'relate all' over \$nothing (a failed read, or null) is no elements, without an issue;
 * - FR2 (a): no second ERROR for a constructor argument or a 'when' expression whose evaluation already raised an ERROR.
 * So the only ERROR of a transform over an object with a throwing getter is the one that has the exception as its data.
 */
class test_M2mTransform_failedReadFollowOn {

    private companion object {
        val srcTypes: TypesDomain = typesDomain("Source", true) {
            namespace("mock.src") {
                data("Src", Src::class) {
                    propertyOf(setOf(VAL, STR), "title", "String")
                    propertyOf(setOf(VAL, DER), "name", "String")
                    propertyOf(setOf(VAL, DER), "items", "List", isNullable = true) { typeArgument("Part") }
                }
                data("Part", Part::class) {
                    propertyOf(setOf(VAL, STR), "name", "String")
                }
            }
        }

        val tgtTypes: TypesDomain = TypesDomainSimple.fromString(
            SimpleName("Target"), SentenceContextAny(), TypesString(
                """
                namespace mock.tgt
                  import std
                  data Box { constructor(val title: String)  cmp val labels: List<Label> }
                  data Label { constructor(val text: String) }
                """.trimIndent()
            )
        ).asm!!

        fun header(rules: String) = "namespace test\ntransform T(src:Source, tgt:Target) {\n$rules\n}"

        val MAP_ALL = header(
            """
            top mapping S2B {
                domain src s:Src {}
                domain tgt b:Box := Box(title := s.title) { labels := ls }
                where { map all P2L { src := s.items  tgt := ls } }
            }
            mapping P2L {
                domain src p:Part {}
                domain tgt l:Label := Label(text := p.name) {}
            }
            """
        )

        val RELATE_ALL = header(
            """
            top relation S2B {
                domain src s:Src { title == t }
                domain tgt b:Box { title == t  labels == ls }
                where { relate all P2L { src := s.items  tgt := ls } }
            }
            relation P2L {
                domain src p:Part { name == n }
                domain tgt l:Label { text == n }
            }
            """
        )

        val CONSTRUCTOR = header(
            """
            top mapping S2L {
                domain src s:Src {}
                domain tgt l:Label := Label(text := s.name) {}
            }
            """
        )

        val WHEN = header(
            """
            top mapping S2L {
                domain src s:Src {}
                domain tgt l:Label := Label(text := s.title) {}
                when { s.name.hasPrefix('A') }
            }
            """
        )
    }

    private class Run(val targets: List<AsmStructure>, val issues: List<LanguageIssue>) {
        val errors get() = issues.filter { it.kind == LanguageIssueKind.ERROR }
        fun prop(t: AsmStructure, name: String) = t.getProperty(PropertyValueName(name))
    }

    private suspend fun transform(text: String, sources: List<Src>, suspend: Boolean): Run {
        val srcIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val tgtIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val srcOg = ObjectGraphAccessorMutatorByReflection(srcTypes, srcIssues, LocationMapDefault(), ObjectMappingPolicy.reflection(srcTypes))
        val tgtOg = objectGraphSimpleAsm(tgtTypes, null, tgtIssues, LocationMapDefault())
        val srcType = srcTypes.findTypeByQualifiedNameOrNull(QualifiedName("mock.src.Src"))!!.type()
        val typeDomains = mapOf(DomainReference("src") to srcTypes, DomainReference("tgt") to tgtTypes)
        val ogs = mapOf<SimpleName, ObjectGraphAccessorMutator>(srcTypes.name to srcOg, tgtTypes.name to tgtOg)
        val domains = mapOf(DomainReference("src") to sources.map { srcOg.toTypedObject(it, srcType) })
        val result = when (suspend) {
            false -> Agl.transform(M2mTransformString(text), typeDomains, ogs, domains, emptyMap(), DomainReference("tgt"))
            true -> Agl.transformSuspend(M2mTransformString(text), typeDomains, ogs, domains, emptyMap(), DomainReference("tgt"))
        }
        // an issue can be reported to an accessor-mutator's holder and to the result: each distinct issue once
        val issues = (srcIssues.all + tgtIssues.all + result.issues.all).distinctBy { Triple(it.kind, it.message, it.data?.let { d -> d::class }) }
        // FR3: a target that could not be made is not in 'targets'
        assertTrue(result.targets.none { it.isNothing }, result.targets.toString())
        return Run(result.targets.map { it.self as AsmStructure }, issues)
    }

    /** the only ERROR is the failed read, with the exception as its data */
    private fun assertOnlyFailedRead(r: Run, property: String) {
        assertEquals(1, r.errors.size, r.issues.joinToString("\n"))
        val e = r.errors.single()
        assertTrue(e.message.startsWith("Reading property '$property' of 'Src' failed: IllegalStateException: cannot read $property of B"), e.message)
        assertIs<IllegalStateException>(e.data)
    }

    private fun labelsOf(r: Run, title: String): List<String> {
        val box = r.targets.single { r.prop(it, "title").toString().contains(title) }
        @Suppress("UNCHECKED_CAST")
        return (r.prop(box, "labels") as List<AsmStructure>).map { r.prop(it, "text").toString() }
    }

    // --- FR1: map all / relate all ---

    private suspend fun mapAllFailedRead(text: String, suspend: Boolean) {
        val r = transform(text, listOf(Src("A"), Src("B", fail = true)), suspend)
        assertOnlyFailedRead(r, "items")
        assertEquals(2, r.targets.size, r.targets.toString())
        assertEquals(2, labelsOf(r, "A").size)
        assertEquals(0, labelsOf(r, "B").size)
    }

    private suspend fun mapAllNull(text: String, suspend: Boolean) {
        val r = transform(text, listOf(Src("A"), Src("C", nullItems = true)), suspend)
        assertTrue(r.errors.isEmpty(), r.issues.joinToString("\n"))
        assertEquals(2, r.targets.size, r.targets.toString())
        assertEquals(2, labelsOf(r, "A").size)
        assertEquals(0, labelsOf(r, "C").size)
    }

    @Test fun mapAll_failedRead() = runTest { mapAllFailedRead(MAP_ALL, false) }
    @Test fun mapAll_failedRead_suspend() = runTest { mapAllFailedRead(MAP_ALL, true) }
    @Test fun mapAll_null() = runTest { mapAllNull(MAP_ALL, false) }
    @Test fun mapAll_null_suspend() = runTest { mapAllNull(MAP_ALL, true) }
    @Test fun relateAll_failedRead() = runTest { mapAllFailedRead(RELATE_ALL, false) }
    @Test fun relateAll_failedRead_suspend() = runTest { mapAllFailedRead(RELATE_ALL, true) }
    @Test fun relateAll_null() = runTest { mapAllNull(RELATE_ALL, false) }
    @Test fun relateAll_null_suspend() = runTest { mapAllNull(RELATE_ALL, true) }

    // --- FR2: constructor argument ---

    private suspend fun constructorFailedRead(suspend: Boolean) {
        val r = transform(CONSTRUCTOR, listOf(Src("A"), Src("B", fail = true)), suspend)
        assertOnlyFailedRead(r, "name")
        assertEquals(listOf("A"), r.targets.map { r.prop(it, "text").toString() })
    }

    @Test fun constructor_failedRead() = runTest { constructorFailedRead(false) }
    @Test fun constructor_failedRead_suspend() = runTest { constructorFailedRead(true) }

    // --- FR2: when ---

    private suspend fun whenFailedRead(suspend: Boolean) {
        val r = transform(WHEN, listOf(Src("A"), Src("B", fail = true)), suspend)
        assertOnlyFailedRead(r, "name")
        assertEquals(listOf("A"), r.targets.map { r.prop(it, "text").toString() })
    }

    @Test fun when_failedRead() = runTest { whenFailedRead(false) }
    @Test fun when_failedRead_suspend() = runTest { whenFailedRead(true) }
}
