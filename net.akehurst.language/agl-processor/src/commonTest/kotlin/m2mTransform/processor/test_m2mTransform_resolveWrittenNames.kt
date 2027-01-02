/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.shapesProcessor
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * DP94a (David 31 December 2026): an m2m run resolves the names it wrote (with the retries of older unresolved names, Part I rule 10 (i), V4)
 * before it works out the extras and makes its end re-check, so a name on a kept object that finds an object keeps it.
 */
class test_m2mTransform_resolveWrittenNames {

    private companion object {
        val TYPES = """
            namespace drawing
              import std
              data Schema {
                constructor(val name: String)
                cmp var table: List<Table>
                cmp var key: List<Key>
              }
              data Table {
                constructor(val name: String)
                var size: String?
              }
              data Key {
                constructor(val name: String)
                ref var table: Table?
              }
        """.trimIndent()

        val shapes by lazy { shapesProcessor.typesDomain }
        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }
        val tableInSchema by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Schema", "name")
                    scope("Schema") {
                        identify("Table", "name")
                        identify("Key", "name")
                    }
                    reference("Key") { property("table", listOf("Table"), null) }
                }
            }
        }

        // each point 'x y' gives a table 'x' and a key 'x' that names table 'y'
        const val RULES = """
            top relation SquareToSchema {
              domain s sq: Square { name == n  point == ps }
              domain d sc: Schema { name == n  table == ts  key == ks }
              where {
                relate all PointToTable { s := ps  d := ts }
                relate all PointToKey { s := ps  d := ks }
              }
            }
            relation PointToTable {
              domain s p: Point { number == x }
              domain d t: Table { name == x }
            }
            relation PointToKey {
              domain s p: Point { number == x  number2 == y }
              domain d k: Key { name == x  &table == y }
            }
        """

        fun header(rules: String) = "namespace example\ntransform ShapesToDrawing(s:${shapes.name.value}, d:${drawing.name.value}) {\n$rules\n}"

        fun input(sentence: String): List<TypedObject> {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val u = shapesProcessor.process(sentence).asm!!.root.first() as AsmStructure
            @Suppress("UNCHECKED_CAST")
            return (u.getProperty(PropertyValueName("itemList")) as List<Any>).map { ogS.toTypedObject(it, StdLibDefault.AnyType) }
        }

        fun targetGraph(): ObjectGraphAccessorMutator =
            objectGraphSimpleAsm(drawing, tableInSchema, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        fun run(ogD: ObjectGraphAccessorMutator, source: String, existing: List<TypedObject> = emptyList(), delete: Boolean = false): M2MTransformResult {
            val ogS = objectGraphSimpleAsm(shapes, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            return Agl.transform(
                M2mTransformString(header(RULES)),
                typeDomains = mapOf(DomainReference("s") to shapes, DomainReference("d") to drawing),
                accessorMutators = mapOf(shapes.name to ogS, drawing.name to ogD),
                domains = mapOf(DomainReference("s") to input(source), DomainReference("d") to existing),
                ruleArguments = emptyMap(),
                targetDomainReference = DomainReference("d"),
                deleteUnmatched = delete
            )
        }

        fun codes(res: M2MTransformResult) = res.issues.all.mapNotNull { it.code?.value }
        fun props(obj: Any?, name: String): Any? = (obj as AsmStructure).getProperty(PropertyValueName(name))
        fun names(objs: Any?): List<String> = (objs as List<*>).map { props(it, "name").toString() }
        fun key(schema: Any?, name: String): AsmStructure = (props(schema, "key") as List<*>).first { props(it, "name").toString() == name } as AsmStructure
        fun referredName(key: AsmStructure): String? = ((key.getProperty(PropertyValueName("table")) as? AsmReference)?.value as? AsmStructure)?.let { props(it, "name").toString() }
    }

    @Test
    fun names_the_run_wrote_are_resolved_at_the_end_of_the_run() {
        val ogD = targetGraph()
        val res = run(ogD, "square s { 1 5, 5 1 }")
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val s = res.targets[0].untyped
        assertEquals("5", referredName(key(s, "1")))
        assertEquals("1", referredName(key(s, "5")))
    }

    @Test
    fun an_extra_found_by_a_name_the_run_wrote_is_kept() {
        val ogD = targetGraph()
        val first = run(ogD, "square s { 1 5, 5 1 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        // table 5 and key 5 have no source now; key 1 (related) names table 5, so table 5 stays (M2M-129); key 5 is deleted
        val second = run(ogD, "square s { 1 5 }", first.targets, delete = true)
        assertTrue(second.issues.errors.isEmpty(), second.issues.toString())
        val s = second.targets[0].untyped
        assertEquals(listOf("1", "5"), names(props(s, "table")))
        assertEquals(listOf("1"), names(props(s, "key")))
        assertTrue(codes(second).contains("M2M-129"), second.issues.toString())
        assertEquals("5", referredName(key(s, "1")))
    }

    @Test
    fun a_name_the_run_wrote_that_finds_nothing_is_an_error_and_nothing_is_deleted() {
        val ogD = targetGraph()
        val first = run(ogD, "square s { 1 5, 5 1 }")
        assertTrue(first.issues.errors.isEmpty(), first.issues.toString())
        val second = run(ogD, "square s { 1 9 }", first.targets, delete = true)
        assertTrue(second.issues.errors.isNotEmpty(), second.issues.toString())
        // a run with an ERROR deletes nothing
        assertEquals(listOf("1", "5"), names(props(second.targets[0].untyped, "table")))
    }
}
