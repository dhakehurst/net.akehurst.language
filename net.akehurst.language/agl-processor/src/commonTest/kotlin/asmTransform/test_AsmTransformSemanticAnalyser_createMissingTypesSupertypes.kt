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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.InterfaceType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A type created by '#create-missing-types' for an alternative of a choice rule is a subtype of the type of the choice rule,
 * as in the default transform (NC2 a), also when that type is an interface given in a types definition.
 * So 'child[0] as Definition' gives the object.
 */
class test_AsmTransformSemanticAnalyser_createMissingTypesSupertypes {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                statement = Definition ;
                Definition = A | B | C ;
                A = 'a' NAME ;
                B = 'b' NAME ;
                C = 'c' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        val TRANSFORM = """
            #create-missing-types
            #override-default-transform
            namespace test
            asm-transform Test {
                statement: child[0] as Definition
                A: A() { name := child[1] as String }
                B: B() { name := child[1] as String }
                C: C() { name := child[1] as String }
            }
        """.trimIndent()

        fun type(proc: LanguageProcessor<*, *>, qn: String) = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName(qn))

        fun check(proc: LanguageProcessor<Asm, *>, sentence: String, expectedType: String) {
            val res = proc.process(sentence)
            assertTrue(res.allIssues.errors.isEmpty() && res.allIssues.warnings.isEmpty(), res.allIssues.toString())
            assertEquals("test.Test.$expectedType()", res.asm!!.asString().trim().substringBefore(" "))
        }
    }

    @Test
    fun provided_interface__created_types_are_subtypes() {
        // only A is declared; B and C are created, Definition is an interface
        val types = """
            #override-default-types
            namespace test.Test
              import std
              interface Definition { val name: String }
              data A : Definition { }
        """.trimIndent()
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(TRANSFORM))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        check(proc, "a x", "A")
        check(proc, "b x", "B")
        check(proc, "c x", "C")

        val definition = type(proc, "test.Test.Definition")
        assertTrue(definition is InterfaceType, "Definition: $definition")
        // the created types are added as subtypes (A, declared ': Definition' in the types definition, is not listed by the types DSL)
        assertTrue(definition.subtypes.map { it.typeName.value }.containsAll(listOf("B", "C")), definition.subtypes.toString())
        assertEquals(listOf("Definition"), (type(proc, "test.Test.B") as DataType).supertypes.map { it.typeName.value })
        assertEquals(listOf("Definition"), (type(proc, "test.Test.C") as DataType).supertypes.map { it.typeName.value })
    }

    @Test
    fun no_types_definition__created_types_are_subtypes() {
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), transformStr = AsmTransformString(TRANSFORM))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        check(proc, "a x", "A")
        check(proc, "c x", "C")
        val definition = type(proc, "test.Test.Definition")
        assertTrue(definition is DataType, "Definition: $definition")
        assertEquals(listOf("A", "B", "C"), definition.subtypes.map { it.typeName.value }.sorted())
        assertEquals(listOf("Definition"), (type(proc, "test.Test.C") as DataType).supertypes.map { it.typeName.value })
    }

    @Test
    fun created_type_with_other_name__supertypes_matched_by_rule() {
        // rule C creates 'Cee' (not 'C'): it gets the supertypes of the default type of rule C (NC4)
        val types = """
            #override-default-types
            namespace test.Test
              import std
              interface Definition { val name: String }
              data A : Definition { }
        """.trimIndent()
        val transform = TRANSFORM.replace("C: C() {", "C: Cee() {")
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(transform))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        check(proc, "c x", "Cee")
        assertEquals(listOf("Definition"), (type(proc, "test.Test.Cee") as DataType).supertypes.map { it.typeName.value })
        val definition = type(proc, "test.Test.Definition") as InterfaceType
        assertTrue(definition.subtypes.map { it.typeName.value }.contains("Cee"), definition.subtypes.toString())
    }
}
