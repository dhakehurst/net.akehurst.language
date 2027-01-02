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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.reference.asm.ObjectIdentity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Value lookups in real use (Part I W14 "Lookup properties", identity rule 9, DP105a): semantic analysis installs the search of its resolution,
 * so a lookup property 'drv cls: Cls? = lookup(context, name)' finds the object that a reference with text 'name', standing in the object that
 * 'context' names, would find. An identity that reads a lookup waits until the end of the step (rule 10 (ii)); a lookup that finds nothing is
 * reported at the end of the step (REF-058).
 */
class test_ValueLookupSearch {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = pkg* ;
                pkg = 'pkg' ID '{' member* '}' ;
                member = cls | use ;
                cls = 'class' ID ;
                use = 'use' ID '.' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace test.model
              import std
              data Unit {
                cmp var pkg: List<Pkg>
              }
              data Pkg {
                val id: String
                cmp var member: List<Member>
              }
              interface Member
              data Cls : Member {
                val id: String
              }
              value Key(val context: String, val name: String) {
                drv cls: Cls? = lookup(context, name)
              }
              data Use : Member {
                val key: Key
              }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            namespace test
              asm-transform Test {
                import-types test.model
                unit: Unit() { pkg := children }
                pkg: Pkg() { id := child[1]  member := with(child[3]) children as List<Member> }
                member: child[0] as Member
                cls: Cls() { id := child[1] }
                use: Use() { key := Key(context := child[1], name := child[3]) { } }
              }
            """.trimIndent()
        )

        fun referenceStr(identity: String) = CrossReferenceString(
            """
            namespace test
              references model {
                $identity
                refer-to Pkg by id
                scope Pkg { refer-to Cls by id }
              }
            """.trimIndent()
        )

        fun process(sentence: String, identity: String = ""): ProcessResult<Asm> {
            val res = Agl.processorFromStringSimple(grammarStr, typeStr = typesStr, transformStr = transformStr, referenceStr = referenceStr(identity))
            assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
            return res.processor!!.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        }

        fun uses(result: ProcessResult<Asm>): List<AsmStructure> {
            val found = mutableListOf<AsmStructure>()
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        if (v.qualifiedTypeName.last.value == "Use") found.add(v)
                        v.property.values.filterNot { it.isReference }.forEach { walk(it.value) }
                    }

                    is net.akehurst.language.asm.api.AsmCollection -> v.elements.forEach { walk(it) }
                    is Collection<*> -> v.forEach { walk(it) }
                    else -> Unit
                }
            }
            result.asm!!.root.forEach { walk(it) }
            return found
        }

        fun codes(result: ProcessResult<Asm>) = result.allIssues.errors.map { it.code?.value }
    }

    @Test
    fun lookup_finds_the_object__no_error() {
        val r = process("pkg P { class A } pkg Q { use P.A }")
        assertEquals(emptyList(), codes(r), r.allIssues.toString())
    }

    @Test
    fun lookup_finds_nothing__REF_058_at_the_end_of_the_step() {
        val r = process("pkg P { class A } pkg Q { use P.X }")
        assertEquals(listOf<String?>("REF-058"), codes(r), r.allIssues.toString())
    }

    @Test
    fun context_names_nothing__REF_058() {
        val r = process("pkg P { class A } pkg Q { use R.A }")
        assertEquals(listOf<String?>("REF-058"), codes(r), r.allIssues.toString())
    }

    @Test
    fun name_is_looked_up_in_the_context__not_where_the_value_is() {
        // 'A' is in Q, where the value stands, but the context is P, where there is no 'A'
        val r = process("pkg P { class B } pkg Q { class A use P.A }")
        assertEquals(listOf<String?>("REF-058"), codes(r), r.allIssues.toString())
    }

    @Test
    fun identity_reading_a_lookup__known_after_resolution() {
        val r = process("pkg P { class A } pkg Q { use P.A }", "identify Use by key.cls.id")
        assertEquals(emptyList(), codes(r), r.allIssues.toString())
        val id = (uses(r).single() as AsmStructureSimple).objectIdentity
        assertIs<ObjectIdentity.Known>(id, "$id")
        assertEquals(listOf<Any?>("A"), id.identity)
    }

    @Test
    fun identity_reading_a_lookup_that_finds_nothing__no_identity_after_rule_10_ii() {
        // Def. idv: after rule 10 (ii) the lookup is known and gives \$nothing, so the object has no identity (it does not wait)
        val r = process("pkg P { class A } pkg Q { use P.X use P.Y }", "identify Use by key.cls.id")
        assertEquals(listOf<String?>("REF-058", "REF-058"), codes(r), r.allIssues.toString())
        uses(r).forEach { assertSame(ObjectIdentity.None, (it as AsmStructureSimple).objectIdentity) }
    }

    @Test
    fun identities_reading_lookups_to_one_object__duplicates_REF_077() {
        val r = process("pkg P { class A } pkg Q { use P.A use P.A }", "identify Use by key.cls.id")
        assertEquals(listOf<String?>("REF-077"), codes(r), r.allIssues.toString())
    }

    @Test
    fun identity_holding_its_own_contained_object_through_a_lookup__REF_068_at_the_end_of_the_step__no_identity() {
        // W9: 'identify Pkg by key.cls' holds the class that the package itself contains, found through the lookup; no static test sees it
        val grammar = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = pkg* ;
                pkg = 'pkg' ID 'by' ID '.' ID '{' cls* '}' ;
                cls = 'class' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val types = TypesString(
            """
            namespace test.model
              import std
              data Unit { cmp var pkg: List<Pkg> }
              data Pkg {
                val id: String
                val key: Key
                cmp var cls: List<Cls>
              }
              data Cls { val id: String }
              value Key(val context: String, val name: String) {
                drv cls: Cls? = lookup(context, name)
              }
            """.trimIndent()
        )
        val transform = AsmTransformString(
            """
            namespace test
              asm-transform Test {
                import-types test.model
                unit: Unit() { pkg := children }
                pkg: Pkg() { id := child[1]  key := Key(context := child[3], name := child[5]) { }  cls := with(child[7]) children as List<Cls> }
                cls: Cls() { id := child[1] }
              }
            """.trimIndent()
        )
        val refs = CrossReferenceString(
            """
            namespace test
              references model {
                identify Pkg by key.cls
                refer-to Pkg by id
                scope Pkg { refer-to Cls by id }
              }
            """.trimIndent()
        )
        val res = Agl.processorFromStringSimple(grammar, typeStr = types, transformStr = transform, referenceStr = refs)
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("pkg P by P.A { class A }", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertEquals(listOf<String?>("REF-068"), codes(r), r.allIssues.toString())
        val pkg = r.asm!!.root.first().let { (it as AsmStructure).getProperty(net.akehurst.language.asm.api.PropertyValueName("pkg")) as List<*> }.single() as AsmStructureSimple
        assertSame(ObjectIdentity.None, pkg.objectIdentity)
    }
}
