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
package net.akehurst.language.agl.syntaxAnalyser

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The values made by the syntax analyser have the types generated for them (thread "Make generated values match generated types", 30 Dec 2026):
 * - a union of tuple types of a recursive rule keeps every alternative (the tuples are compared only once their fields are known),
 * - a tuple value read back from a list has the type of its fields (Part I, V-Tuple), not the bare 'TupleType',
 * - a grammar rule whose right-hand side is one embedded item, or an optional, has the type of the value it hands on (no data type of its own),
 *   and a written transform rule for a rule of one embedded item runs.
 */
class test_SyntaxAnalyser_valuesMatchTypes {

    @Test
    fun union_of_tuples_of_a_recursive_rule__keeps_every_alternative() {
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                s = d ;
                d = ID | f ;
                f = d '(' ID ')' | d '[' ID? ']' ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        val f = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.F"))
        assertTrue(f is UnionType, "F: $f")
        assertEquals(2, f.alternatives.size, f.alternatives.toString())
        for (sentence in listOf("a(b)", "a[]", "a[b](c)")) {
            val r = proc.process(sentence)
            assertTrue(r.allIssues.errors.isEmpty(), "$sentence: ${r.allIssues}")
        }
    }

    private fun okOf(grammar: String, okExpression: String, sentence: String): String {
        val transform = """
            #override-default-transform
            #create-missing-types
            namespace test
            asm-transform Test {
                u: U() { ok := $okExpression }
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammar), transformStr = AsmTransformString(transform))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process(sentence)
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        return r.asm!!.asString()
    }

    @Test
    fun tuple_value_read_back_from_a_list__has_the_type_of_its_fields() {
        // 's' is a List of tuples (default rule); its elements, read back, were typed 'TupleType<>'
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                u = s ;
                s = [ (ID ':' ID) / ',' ]+ ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val asm = okOf(grammar, "child[0][0] is TupleType<id: String, id2: String>", "a : b, c : d")
        assertTrue(asm.contains("ok := true"), asm)
    }

    @Test
    fun tuple_value_is_typed_by_its_fields_values() {
        // V-Tuple: field 'id' holds a list recorded as List<Any> whose elements are Strings
        val grammar = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                u = s ;
                s = ID* ':' ID | '#' ;
                leaf ID = "[a-z]+" ;
            }
        """.trimIndent()
        val asm = okOf(grammar, "child[0] is TupleType<id: List<String>, id2: String>", "a b : c")
        assertTrue(asm.contains("ok := true"), asm)
    }

    private val embeddingGrammar = """
        namespace test
        grammar Struct {
            skip leaf WS = "\s+" ;
            stmt = ent | use ;
            ent = 'entity' NAME ';' ;
            use = 'use' NAME ';' ;
            leaf NAME = "[A-Za-z]+" ;
        }
        grammar All {
            skip leaf WS = "\s+" ;
            unit = s* ;
            s = Struct::stmt ;
        }
    """.trimIndent()

    @Test
    fun rule_of_one_embedded_item__has_the_type_of_the_embedded_rule() {
        // rule types (David 30 December 2026): 's = Struct::stmt' has no data type of its own, its values are the embedded values
        val proc = Agl.processorFromStringSimple(GrammarString(embeddingGrammar)).processor!!
        assertEquals(null, proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.All.S")), "no type S")
        for (streaming in listOf(false, true)) {
            val r = proc.process("entity E ; use E ;", proc.optionsDefault().also { it.syntaxAnalysis.streaming = streaming })
            assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
            val expected = """
                List(
                  test.Struct.Ent() { name := 'E' },
                  test.Struct.Use() { name := 'E' }
                )
            """.trimIndent()
            assertEquals(expected, r.asm!!.asString().trim(), "streaming=$streaming")
        }
    }

    private val optionalRuleGrammar = """
        namespace test
        grammar Test {
            skip leaf WS = "\s+" ;
            u = 'u' s ';' g ;
            s = x? ;
            x = 'x' NAME ;
            g = ('(' NAME ')')? ;
            leaf NAME = "[A-Za-z]+" ;
        }
    """.trimIndent()

    @Test
    fun optional_rule__has_the_type_of_its_item_made_nullable() {
        // rule types (David 30 December 2026): 's = x?' is 'X?' and 'g = (..)?' a nullable tuple, no data types S and G
        val proc = Agl.processorFromStringSimple(GrammarString(optionalRuleGrammar)).processor!!
        assertEquals(null, proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.S")), "no type S")
        assertEquals(null, proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.G")), "no type G")
        val u = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.U")) as DataType
        assertEquals("X?", u.findAllPropertyOrNull(PropertyName("s"))?.typeInstance?.signature(u.namespace, 0))
        for (streaming in listOf(false, true)) {
            val opts = proc.optionsDefault().also { it.syntaxAnalysis.streaming = streaming }
            val r1 = proc.process("u x A ; (B)", opts)
            assertTrue(r1.allIssues.errors.isEmpty(), r1.allIssues.toString())
            assertEquals("test.Test.U() { s := test.Test.X() { name := 'A' } g := tuple { name := 'B' } }", r1.asm!!.asString().trim().replace(Regex("\\s+"), " "), "streaming=$streaming")
            val r2 = proc.process("u ;", opts)
            assertTrue(r2.allIssues.errors.isEmpty(), r2.allIssues.toString())
            assertEquals("test.Test.U() { s := \$nothing g := \$nothing }", r2.asm!!.asString().trim().replace(Regex("\\s+"), " "), "streaming=$streaming")
        }
    }

    @Test
    fun rule_of_one_embedded_item__runs_its_written_transform_rule() {
        val transform = """
            #override-default-transform
            #create-missing-types
            namespace test
            asm-transform Struct { }
            asm-transform All {
                s: Wrap() { inner := child[0] }
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(embeddingGrammar), transformStr = AsmTransformString(transform))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val r = res.processor!!.process("entity E ;")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertEquals("List(test.All.Wrap() { inner := test.Struct.Ent() { name := 'E' } })", r.asm!!.asString().trim())
    }

    private val refGrammar = """
        namespace test
        grammar Test {
            skip leaf WS = "\s+" ;
            unit = element* ;
            element = def | ref ;
            ref = 'ref' typeRef ;
            def = 'def' ID ;
            typeRef = ID ;
            leaf ID = "[A-Za-z]+" ;
        }
    """.trimIndent()

    private val refReferences = """
        namespace test
            references Test {
                identify Def by id
                in TypeRef { property id refers-to Def }
            }
    """.trimIndent()

    @Test
    fun generated_rule__sets_the_reference_of_a_property_made_ref_by_the_references() {
        // DP32.7 (David 30 Dec 2026): the generated rule for 'typeRef' gives a name to 'id', a 'ref' property: '&id := child[0]'
        val res = Agl.processorFromStringSimple(GrammarString(refGrammar), referenceStr = CrossReferenceString(refReferences))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        proc.typesDomain // the references definition is analysed
        val tr = proc.transformDomain.asString()
        assertTrue(tr.contains("&id := child[0]"), tr)
        val r = proc.process("def A ref A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
    }

    private fun writtenRefRuleIssues(assignment: String) = Agl.processorFromStringSimple(
        GrammarString(refGrammar),
        transformStr = AsmTransformString("""
            #override-default-transform
            #create-missing-types
            namespace test
            asm-transform Test {
                typeRef: TypeRef() { $assignment }
            }
        """.trimIndent()),
        referenceStr = CrossReferenceString(refReferences)
    ).let { res -> (res.issues.errors + (res.processor?.let { p -> p.typesDomain; p.process("def A ref A").allIssues.errors } ?: emptyList())) }

    @Test
    fun written_rule__giving_a_name_to_a_property_made_ref__is_an_error() {
        // DP32.7: 'p := name' on a 'ref' property is a static ERROR, hint '&p := ...'
        val errors = writtenRefRuleIssues("id := child[0]")
        assertTrue(errors.any { it.code?.value == "ATR-015" && it.message.contains("&id := ...") }, errors.toString())
    }

    @Test
    fun written_rule__setting_the_reference_of_a_property_made_ref__is_fine() {
        val errors = writtenRefRuleIssues("&id := child[0]")
        assertTrue(errors.none { it.code?.value == "ATR-015" }, errors.toString())
    }

    @Test
    fun append_to_a_rule_of_one_embedded_item__gives_a_union() {
        // rule types review Q5: 'r = Struct::stmt' has the type Stmt of another grammar; an appended alternative does not become its subtype
        val grammar = """
            namespace test
            grammar Struct {
                skip leaf WS = "\s+" ;
                stmt = ent | use ;
                ent = 'entity' NAME ;
                use = 'use' NAME ;
                leaf NAME = "[A-Za-z]+" ;
            }
            grammar Base {
                skip leaf WS = "\s+" ;
                unit = r* ;
                r = Struct::stmt ;
            }
            grammar Ext : Base {
                override r +=| ent ;
                ent = 'entity' NAME ;
                leaf NAME = "[A-Za-z]+" ;
            }
        """.trimIndent()
        val res = Agl.processorFromStringSimple(GrammarString(grammar))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        val ent = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Ext.Ent")) as DataType
        assertTrue(ent.allSuperTypes.none { it.resolvedDefinitionOrNull?.qualifiedName == QualifiedName("test.Struct.Stmt") }, ent.allSuperTypes.toString())
        assertEquals(null, proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Ext.RBase")), "no RBase")
        val r = proc.process("entity A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
    }

    @Test
    fun naming_the_type_of_a_rule_without_its_own_type__says_so() {
        // rule types review Q7: 's = x?' has no type S; a references definition naming S is an ERROR that says why
        val res = Agl.processorFromStringSimple(
            GrammarString(optionalRuleGrammar),
            referenceStr = CrossReferenceString("namespace test\n  references Test {\n    identify S by name\n  }")
        )
        val errors = res.issues.errors + (res.processor?.process("u ;")?.allIssues?.errors ?: emptyList())
        val issue = errors.firstOrNull { it.code?.value == "REF-011" }
        assertTrue(null != issue && issue.message.contains("rule 's' has no type of its own; its values have type 'test.Test.X?'"), errors.toString())
    }

    // Part IV N1, R4 (David 31 December 2026): a generated rule that uses a rule with a written rule uses the written rule's type
    private fun processWritten(grammar: String, rules: String, sentence: String, vararg options: String): Triple<net.akehurst.language.types.api.TypesDomain, String, String> {
        val transform = (listOf("#override-default-transform") + options).joinToString("\n") + "\nnamespace test\nasm-transform Test {\n" + rules + "\n}"
        val res = Agl.processorFromStringSimple(GrammarString(grammar), transformStr = AsmTransformString(transform))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        val proc = res.processor!!
        assertTrue(proc.allIssues.errors.isEmpty(), proc.allIssues.toString())
        val r = proc.process(sentence)
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val s = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.S")) as DataType
        val props = s.property.joinToString(" ") { "${it.name.value}: ${it.typeInstance.signature(s.namespace, 0)}" }
        return Triple(proc.typesDomain, props, r.asm!!.asString().trim().replace(Regex("\\s+"), " "))
    }

    @Test
    fun property_of_a_rule_with_a_written_rule__has_the_written_rule_type__choice() {
        val (_, props, asm) = processWritten(
            """
            namespace test
            grammar Test { skip leaf WS = "\s+" ; S = E ; E = X | Y ; X = 'x' ; Y = 'y' ; }
            """.trimIndent(), "E: tuple { x := 1 }", "x"
        )
        assertEquals("e: TupleType<x:Integer>", props)
        assertEquals("test.Test.S() { e := tuple { x := 1 } }", asm)
    }

    @Test
    fun property_of_a_rule_with_a_written_rule__has_the_written_rule_type__no_generated_type() {
        val (types, props, _) = processWritten(
            """
            namespace test
            grammar Test { skip leaf WS = "\s+" ; S = E ; E = X Y? ; X = 'x' ; Y = 'y' ; }
            """.trimIndent(), "E: tuple { x := 1 }", "x"
        )
        assertEquals("e: TupleType<x:Integer>", props)
        assertEquals(null, types.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.E")), "no type E")
    }

    @Test
    fun property_of_a_rule_with_a_written_rule__has_the_written_rule_type__created_type() {
        val (_, props, asm) = processWritten(
            """
            namespace test
            grammar Test { skip leaf WS = "\s+" ; S = E 'z' ; E = X Y? ; X = 'x' ; Y = 'y' ; }
            """.trimIndent(), "E: E2() { x := child[0] }", "x z", "#create-missing-types"
        )
        assertEquals("e: E2", props)
        assertEquals("test.Test.S() { e := test.Test.E2() { x := test.Test.X() { } } }", asm)
    }

    @Test
    fun list_optional_and_tuple_of_a_rule_with_a_written_rule__have_the_written_rule_type() {
        val (_, props, asm) = processWritten(
            """
            namespace test
            grammar Test { skip leaf WS = "\s+" ; S = E* ';' E? (E 'z')? ; E = X Y? ; X = 'x' ; Y = 'y' ; }
            """.trimIndent(), "E: tuple { x := 1 }", "x x ; x"
        )
        assertEquals("e: List<TupleType<x:Integer>> e2: TupleType<x:Integer>? \$group: TupleType<e:TupleType<x:Integer>>?", props)
        assertEquals("test.Test.S() { e := List( tuple { x := 1 }, tuple { x := 1 } ) e2 := tuple { x := 1 } \$group := \$nothing }", asm)
    }

    @Test
    fun rule_that_gives_no_property__gives_one_with_a_written_rule() {
        // R4: 'As = 'a'*' gives no property, but with a written rule it does
        val (_, props, asm) = processWritten(
            """
            namespace test
            grammar Test { skip leaf WS = "\s+" ; S = As ';' ; As = 'a'* ; }
            """.trimIndent(), "As: tuple { n := children.size }", "a a ;"
        )
        assertEquals("as: TupleType<n:Integer>", props)
        assertEquals("test.Test.S() { as := tuple { n := 2 } }", asm)
    }
}
