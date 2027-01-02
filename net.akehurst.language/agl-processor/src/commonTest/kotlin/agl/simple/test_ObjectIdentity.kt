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
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * identity design v5.1 rules 2, 3, 4 and 6 (Part I 'Identity value', 'Keys', 'Uniqueness parent', 'Equality'): the identity of each object is computed
 * when it is built (grammar-made objects: at the start of semantic analysis), kept with it, and computed again at the end of the step when it waits
 * for resolution or holds objects; '==' compares runtime type, definition and identity; '\$identity', '\$qualifiedIdentity', '\$qualifiedPath'.
 */
class test_ObjectIdentity {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = pkg* ;
                pkg = 'pkg' ID '{' member* '}' ;
                member = cls | link | note ;
                cls = 'class' ID ;
                link = 'link' ID '->' ID ;
                note = 'note' ID ;
                leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )

        fun referenceStr(body: String) = CrossReferenceString("namespace test\nreferences Test {\n$body\nin Link { property id2 refers-to Cls }\n}")

        fun processor(body: String): LanguageProcessor<Asm, net.akehurst.language.api.semanticAnalyser.SentenceContext> =
            Agl.processorFromStringSimple(grammarDefinitionStr = grammarStr, referenceStr = referenceStr(body)).let {
                assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
                it.processor!!
            }

        /**
         * duplicates are allowed here: these tests make equal objects on purpose; rule 7 reports them (REF-077, which replaces REF-032 for types
         * with an identity; REF-032 stays for lookup names); two classes of one name under two packages with an identity are no duplicates
         */
        fun process(sentence: String, body: String, errorsAllowed: Boolean = false): Pair<LanguageProcessor<Asm, *>, ProcessResult<Asm>> {
            val p = processor(body)
            val result = p.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            if (errorsAllowed.not()) assertTrue(result.allIssues.errors.none { it.code?.value !in setOf("REF-032", "REF-077") }, result.allIssues.toString())
            return Pair(p, result)
        }

        fun all(result: ProcessResult<Asm>): List<AsmStructure> {
            val found = mutableListOf<AsmStructure>()
            fun walk(v: Any?) {
                when (v) {
                    is AsmStructure -> {
                        found.add(v)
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

        fun of(result: ProcessResult<Asm>, type: String, id: String): AsmStructure =
            all(result).filter { it.qualifiedTypeName.last.value == type && it.getPropertyOrNull(net.akehurst.language.asm.api.PropertyValueName("id")).let { v -> (v as? net.akehurst.language.asm.api.AsmPrimitive)?.value ?: v } == id }
                .let { assertEquals(1, it.size, "one $type $id in ${all(result).map { a -> a.asString() }}"); it[0] }

        fun identity(o: AsmStructure): ObjectIdentity? = (o as AsmStructureSimple).objectIdentity

        /** evaluates [expr] with the named objects, over an accessor-mutator of the processor's types */
        fun eval(p: LanguageProcessor<Asm, *>, expr: String, vararg named: Pair<String, AsmStructure>): Any? {
            val og = objectGraphSimpleAsm(p.typesDomain, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val interp = ExpressionsInterpreterOverTypedObjectCombined(og)
            val env = named.associate { (n, o) -> n to og.toTypedObject(o, StdLibDefault.AnyType) }
            val v = interp.evaluateStr(EvaluationContext.of(env), expr)
            return og.valueOf(v)
        }
    }

    @Test
    fun no_identity_definition__no_identity__equal_only_to_itself() {
        val (p, r) = process("pkg P { class A } pkg Q { class A }", "refer-to Cls by id")
        val a1 = all(r).filter { it.qualifiedTypeName.last.value == "Cls" }[0]
        val a2 = all(r).filter { it.qualifiedTypeName.last.value == "Cls" }[1]
        assertSame(ObjectIdentity.None, identity(a1))
        assertEquals(false, eval(p, "a == b", "a" to a1, "b" to a2))
        assertEquals(true, eval(p, "a == a", "a" to a1))
    }

    @Test
    fun identify_by_name__equal_across_parents__identity_is_a_List() {
        val (p, r) = process("pkg P { class A } pkg Q { class A class B }", "identify Cls by id")
        val cls = all(r).filter { it.qualifiedTypeName.last.value == "Cls" }
        val id = identity(cls[0])
        assertIs<ObjectIdentity.Known>(id)
        assertEquals(listOf<Any?>("A"), id.identity)
        assertEquals(true, eval(p, "a == b", "a" to cls[0], "b" to cls[1]))
        assertEquals(false, eval(p, "a == b", "a" to cls[0], "b" to cls[2]))
        assertEquals(true, eval(p, "a.\$identity == List('A')", "a" to cls[0]))
        assertEquals(false, eval(p, "a.\$identity == 'A'", "a" to cls[0]))
    }

    @Test
    fun uniqueness_parent_without_identity__stands_as_itself() {
        val (p, r) = process("pkg P { class A } pkg Q { class A }", "identify Cls by id")
        val cls = all(r).filter { it.qualifiedTypeName.last.value == "Cls" }
        // Pkg has no identity, so it is no uniqueness parent: the classes are unique in the whole domain, their qualified identities are equal
        assertEquals(true, eval(p, "a.\$qualifiedIdentity == b.\$qualifiedIdentity", "a" to cls[0], "b" to cls[1]))
        assertEquals(listOf<Any?>("A"), eval(p, "a.\$qualifiedPath", "a" to cls[0]).let { (it as List<*>).map { e -> e } })
    }

    @Test
    fun uniqueness_parent_with_identity__qualified_identity_and_path() {
        val (p, r) = process("pkg P { class A } pkg Q { class A }", "identify Pkg by id\nidentify Cls by id")
        val a1 = of(r, "Pkg", "P").let { all(r).first { c -> c.qualifiedTypeName.last.value == "Cls" } }
        val a2 = all(r).filter { it.qualifiedTypeName.last.value == "Cls" }[1]
        assertEquals(true, eval(p, "a == b", "a" to a1, "b" to a2))
        assertEquals(false, eval(p, "a.\$qualifiedIdentity == b.\$qualifiedIdentity", "a" to a1, "b" to a2))
        assertEquals(listOf<Any?>("P", "A"), eval(p, "a.\$qualifiedPath", "a" to a1))
        assertEquals(listOf<Any?>("Q", "A"), eval(p, "a.\$qualifiedPath", "a" to a2))
    }

    @Test
    fun scope_block__names_the_uniqueness_parent() {
        val (p, r) = process("pkg P { class A } pkg Q { class A }", "scope Pkg { identify Cls by id }")
        val cls = all(r).filter { it.qualifiedTypeName.last.value == "Cls" }
        // the Pkg is the uniqueness parent; it has no identity, so it stands as itself
        assertEquals(false, eval(p, "a.\$qualifiedIdentity == b.\$qualifiedIdentity", "a" to cls[0], "b" to cls[1]))
        assertEquals(listOf<Any?>("<Pkg>", "A"), eval(p, "a.\$qualifiedPath", "a" to cls[0]))
        assertEquals(true, eval(p, "a == b", "a" to cls[0], "b" to cls[1]))
    }

    @Test
    fun identity_reading_a_reference__known_after_resolution() {
        val (p, r) = process("pkg P { class A link l -> A link m -> A }", "identify Cls by id\nidentify Link by id2.id")
        val l = of(r, "Link", "l")
        val m = of(r, "Link", "m")
        val id = identity(l)
        assertIs<ObjectIdentity.Known>(id)
        assertEquals(listOf<Any?>("A"), id.identity)
        assertEquals(true, eval(p, "a == b", "a" to l, "b" to m))
    }

    @Test
    fun identity_holding_an_object__held_as_its_qualified_identity() {
        val (p, r) = process("pkg P { class A link l -> A link m -> A } pkg Q { class A link n -> A }", "identify Pkg by id\nidentify Link by id2\nscope Pkg { identify Cls by id }")
        val l = of(r, "Link", "l")
        val m = of(r, "Link", "m")
        val n = of(r, "Link", "n")
        assertIs<ObjectIdentity.Known>(identity(l))
        assertEquals(true, eval(p, "a == b", "a" to l, "b" to m))
        // P::A and Q::A are '==' but have different qualified identities, so the links that hold them differ
        assertEquals(false, eval(p, "a == b", "a" to l, "b" to n))
        assertEquals(listOf<Any?>("P", "P::A"), eval(p, "a.\$qualifiedPath", "a" to l))
    }

    @Test
    fun identity_with_nothing_part__no_identity() {
        val (p, r) = process("pkg P { class A link l -> X }", "identify Cls by id\nidentify Link by id2.id", errorsAllowed = true)
        val l = of(r, "Link", "l")
        // the reference stays unresolved (an ERROR of the resolution), so the identity waits
        assertIs<ObjectIdentity.Waiting>(identity(l))
        assertEquals(Unit, eval(p, "a.\$identity", "a" to l))
    }
}
