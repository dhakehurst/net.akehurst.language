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

package net.akehurst.language.documentation

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asmTransform.processor.AsmTransformIssues
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_GRAMMAR
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageIssueDefinition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/asm-transform.md: each raises its code, with its hint.
 * They are asm-transforms for the Shapes language, unless they give their own grammar.
 */
class test_Doc_AsmTransformIssues {

    private companion object {
        fun issuesOf(transform: String, types: String? = null, grammar: String = SHAPES_GRAMMAR): List<LanguageIssue> {
            val pr = Agl.processorFromStringSimple(GrammarString(grammar.trimIndent()), typeStr = types?.let { TypesString(it.trimIndent()) }, transformStr = AsmTransformString(transform.trimIndent()))
            val proc = pr.processor
            return pr.issues.all.toList() + (proc?.let { p -> p.transformDomain; p.allIssues.all.toList() + p.process("circle c r 5 connect c to c").allIssues.all.toList() } ?: emptyList())
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }

        fun assertRaises(definition: LanguageIssueDefinition, transform: String, types: String? = null, grammar: String = SHAPES_GRAMMAR) =
            assertIn(definition, issuesOf(transform, types, grammar))
    }

    @Test
    fun ATR_001() = assertRaises(
        AsmTransformIssues.ATR_001_UNKNOWN_OPTION, """
        #override-default
        namespace example
        asm-transform Shapes { }
        """
    )

    @Test
    fun ATR_002() = assertRaises(
        AsmTransformIssues.ATR_002_DUPLICATE_RULE, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            radius: child[1] as String
            radius: child[0] as String
        }
        """
    )

    @Test
    fun ATR_003() {
        val res = Agl.registry.agl.asmTransform.processor!!.process("namespace example\nasm-transform Shapes { radius: child[1] as String }")
        assertIn(AsmTransformIssues.ATR_003_NO_CONTEXT, res.allIssues.all.toList())
    }

    @Test
    fun ATR_004() = assertRaises(
        AsmTransformIssues.ATR_004_EXTENDS_NOT_FOUND, """
        #override-default-transform
        namespace example
        asm-transform Shapes : Bse { }
        """
    )

    @Test
    fun ATR_005() = assertRaises(
        AsmTransformIssues.ATR_005_TYPE_NAME_OF_OTHER_RULE, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            circle: Square
        }
        """
    )

    @Test
    fun ATR_006() = assertRaises(
        AsmTransformIssues.ATR_006_NO_GRAMMAR, """
        #override-default-transform
        namespace example
        asm-transform Shape { }
        """
    )

    @Test
    fun ATR_007() = assertRaises(
        AsmTransformIssues.ATR_007_RULE_NOT_IN_GRAMMAR, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            radios: child[1] as String
        }
        """
    )

    @Test
    fun ATR_008() = assertRaises(
        AsmTransformIssues.ATR_008_MISSING_RULE, """
        namespace example
        asm-transform Shapes {
            radius: child[1] as String
        }
        """
    )

    @Test
    fun ATR_009() = assertRaises(
        AsmTransformIssues.ATR_009_RETYPE_NOT_OWN_TYPE, """
        #override-default-transform
        namespace example
        asm-transform Kinds {
            kind: Kind
        }
        """,
        grammar = """
        namespace example
        grammar Kinds {
            skip leaf WS = "\s+" ;
            S = kind* ;
            kind = 'a' | 'b' ;
        }
        """
    )

    @Test
    fun ATR_010() = assertRaises(
        AsmTransformIssues.ATR_010_OVERRIDE_DEFAULT_MISSING, """
        namespace example
        asm-transform Shapes {
            circle: Disc
        }
        """
    )

    @Test
    fun ATR_011() = assertRaises(
        AsmTransformIssues.ATR_011_RETYPE_PROPERTIES_DIFFER, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            import-types example.model
            circle: Disc
        }
        """,
        types = """
        namespace example.model
          import std
          data Disc { label: String }
        """
    )

    @Test
    fun ATR_012() = assertRaises(
        AsmTransformIssues.ATR_012_TYPE_NOT_FOUND, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            connection: Link() { from := child[1] }
        }
        """
    )

    @Test
    fun ATR_013() = assertRaises(
        AsmTransformIssues.ATR_013_PROPERTY_NOT_FOUND, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            connection: Connection() { from := child[1] }
        }
        """
    )

    @Test
    fun ATR_014() = assertRaises(
        AsmTransformIssues.ATR_014_VALUE_TYPE, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            circle: Circle() { name := 5 }
        }
        """
    )

    @Test
    fun ATR_015() = assertRaises(
        AsmTransformIssues.ATR_015_REFERENCE_ASSIGNMENT, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            import-types example.model
            connection: Link() { &from := child[1] }
        }
        """,
        types = """
        namespace example.model
          import std
          data Link { var str from: String }
        """
    )

    @Test
    fun ATR_016() = assertRaises(
        AsmTransformIssues.ATR_016_MODIFY_TYPE_NOT_FOUND, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            unit: Unit() { itemList := child[0] } modify (${'$'}result.itemList) { c: Circl -> name := 'x' }
        }
        """
    )

    @Test
    fun ATR_017() = assertRaises(
        AsmTransformIssues.ATR_017_MODIFY_PROPERTY_NOT_FOUND, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            unit: Unit() { itemList := child[0] } modify (${'$'}result.itemList) { c: Circle -> label := 'x' }
        }
        """
    )

    @Test
    fun ATR_018() = assertRaises(
        AsmTransformIssues.ATR_018_MODIFY_TARGET_TYPE, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            circle: Circle() { name := child[1] } modify (${'$'}result.name) { c: Circle -> name := 'x' }
        }
        """
    )

    @Test
    fun ATR_019() = assertRaises(
        AsmTransformIssues.ATR_019_DERIVED_PROPERTY_SET, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            import-types example.model
            circle: Disc() { name := child[1]  hasRadius := true }
        }
        """,
        types = """
        namespace example.model
          import std
          data Disc {
            var str name: String
            drv hasRadius: Boolean
          }
        """
    )

    @Test
    fun ATR_020() = assertRaises(
        AsmTransformIssues.ATR_020_RULE_TYPE_UNKNOWN, """
        #override-default-transform
        #create-missing-types
        namespace example
        asm-transform Shapes {
            radius: child[1]
        }
        """
    )

    @Test
    fun ATR_021() = assertRaises(
        AsmTransformIssues.ATR_021_NOT_UNION_MEMBER, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            import-types example.model
            item: child[0] as Figure
        }
        """,
        types = """
        namespace example.model
          import std
          union Figure = String | Integer
        """
    )

    @Test
    fun ATR_022() = assertRaises(
        AsmTransformIssues.ATR_022_NO_DEFAULT_NAMESPACE, """
        #override-default-transform
        namespace other
        asm-transform Shapes { }
        """
    )

    @Test
    fun ATR_024() = assertRaises(
        AsmTransformIssues.ATR_024_CANNOT_CREATE, """
        #override-default-transform
        #create-missing-types
        namespace example
        asm-transform Shapes {
            circle: Shape() { name := child[1] }
        }
        """,
        types = """
        namespace example.Shapes
          interface Shape { name: String }
        """
    )

    @Test
    fun ATR_025() = assertRaises(
        AsmTransformIssues.ATR_025_INCOMPATIBLE_CREATED_PROPERTY, """
        #override-default-transform
        #create-missing-types
        namespace example
        asm-transform Shapes {
            radius: Size() { value := child[1] as String }
            point: Size() { value := child[0].toInteger() }
        }
        """
    )

    @Test
    fun ATR_026() = assertRaises(
        AsmTransformIssues.ATR_026_DUPLICATE_TRANSFORM, """
        #override-default-transform
        namespace example
        asm-transform Shapes { radius: child[1] as String }
        asm-transform Shapes { circle: Circle() { name := child[1] } }
        """
    )

    @Test
    fun ATR_027() = assertRaises(
        AsmTransformIssues.ATR_027_NOTHING_TO_NON_NULLABLE, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            circle: Circle() { name := ${'$'}nothing }
        }
        """
    )

    private val AMBIGUOUS_GRAMMAR = """namespace example
grammar Calls {
  skip leaf WS = "\\s+" ;
  unit = expr ;
  expr = call || access ;
  call = NAME args ;
  access = NAME args ;
  args = '(' ')' ;
  leaf NAME = "[a-z]+" ;
}"""

    private fun ambiguousIssues(transform: String): List<LanguageIssue> {
        val pr = Agl.processorFromStringSimple(GrammarString(AMBIGUOUS_GRAMMAR), transformStr = AsmTransformString(transform.trimIndent()))
        val proc = pr.processor
        return pr.issues.all.toList() + (proc?.let { p -> p.transformDomain; p.allIssues.all.toList() } ?: emptyList())
    }

    @Test
    fun ATR_029() {
        val issues = ambiguousIssues(
            """
            #override-default-transform
            namespace example
            asm-transform Calls {
                expr: child[0] as Call
            }
            """
        ).filter { it.code == AsmTransformIssues.ATR_029_NO_SINGLE_ALTERNATIVE.code }
        assertEquals(1, issues.size, issues.toString())
        assertEquals(AsmTransformIssues.ATR_029_NO_SINGLE_ALTERNATIVE.hint, issues[0].hint)
        assertEquals(LanguageIssueKind.ERROR, issues[0].kind)
    }

    @Test
    fun ATR_030() {
        for (rule in listOf("expr: ${'$'}ambiguity[2] as Call", "expr: ${'$'}ambiguity.size as Integer", "unit: ${'$'}ambiguity[0] as Expr")) {
            val issues = ambiguousIssues(
                """
                #override-default-transform
                namespace example
                asm-transform Calls {
                    $rule
                }
                """
            ).filter { it.code == AsmTransformIssues.ATR_030_AMBIGUITY_PLACE.code }
            assertEquals(1, issues.size, "for '$rule': $issues")
            assertEquals(AsmTransformIssues.ATR_030_AMBIGUITY_PLACE.hint, issues[0].hint)
        }
        val ok = ambiguousIssues(
            """
            #override-default-transform
            namespace example
            asm-transform Calls {
                expr: tuple { isCall := ${'$'}ambiguity[0] != ${'$'}nothing  name := ${'$'}ambiguity[1][0] }
            }
            """
        )
        assertTrue(ok.none { it.code == AsmTransformIssues.ATR_029_NO_SINGLE_ALTERNATIVE.code || it.code == AsmTransformIssues.ATR_030_AMBIGUITY_PLACE.code }, ok.toString())
    }

    @Test
    fun ATR_031() = assertRaises(
        AsmTransformIssues.ATR_031_CONSTRUCTOR_ONLY_PROPERTY, """
        #override-default-transform
        namespace example
        asm-transform Shapes {
            import-types example.model
            circle: Disc(name := child[1]) { }
                modify (${'$'}result) { d: Disc -> name := 'other' }
        }
        """,
        types = """
        namespace example.model
          import std
          data Disc {
            constructor(val idn name: String)
          }
        """
    )

    @Test
    fun ATR_101() = assertRaises(
        AsmTransformIssues.ATR_101_NO_RULE_SET_FOR_GRAMMAR, """
        namespace drawing
        asm-transform Shapes { }
        """
    )

    private val ATR_024_GRAMMAR = """namespace test
grammar Test {
  skip leaf WS = "\\s+" ;
  S = 'a' NAME ;
  leaf NAME = "[a-z]+" ;
}"""

    private fun allIssuesOf(types: String, transform: String? = null): List<LanguageIssue> {
        val pr = Agl.processorFromStringSimple(GrammarString(ATR_024_GRAMMAR), typeStr = TypesString(types.trimIndent()), transformStr = transform?.let { AsmTransformString(it.trimIndent()) })
        val proc = pr.processor
        return pr.issues.all.toList() + (proc?.let { p -> p.typesDomain; p.transformDomain; p.allIssues.all.toList() } ?: emptyList())
    }

    @Test
    fun ATR_024_generated_rule() {
        // Part IV section F: a supplied type with the name of a rule's generated type that is not a data type is not an error of the type
        // nor of the grammar rule; the generated rule 'S: S() { .. }' creates an object of a type that is not a data type
        for (decl in listOf("interface S { }", "union S = String | Integer", "value S(val v: String)", "singleton S")) {
            val issues = allIssuesOf("namespace test.Test\nimport std\n$decl").filter { it.code == AsmTransformIssues.ATR_024_CANNOT_CREATE.code }
            assertEquals(1, issues.size, "for '$decl': $issues")
            assertEquals("Write a transform rule for 'S', or make 'S' a data type.", issues[0].hint)
            // located at grammar rule S (line 4 of the grammar)
            assertEquals(4, issues[0].location?.line, issues.toString())
        }
        val ok = allIssuesOf("namespace test.Test\nimport std\ndata S { }")
        assertTrue(ok.none { it.code == AsmTransformIssues.ATR_024_CANNOT_CREATE.code }, ok.toString())
    }

    @Test
    fun ATR_024_generated_rule_written_transform() {
        // a written transform with '#override-default-transform' and no rule for S: located at that transform
        val issues = allIssuesOf(
            "namespace test.Test\nimport std\ninterface S { }",
            "#override-default-transform\nnamespace test\nasm-transform Test { }"
        ).filter { it.code == AsmTransformIssues.ATR_024_CANNOT_CREATE.code }
        assertEquals(1, issues.size, issues.toString())
        assertEquals("Write a transform rule for 'S', or make 'S' a data type.", issues[0].hint)
        assertNotNull(issues[0].location, issues.toString())

        // a transform rule of its own: the rule's type is the one the transform rule gives, no error
        val own = allIssuesOf(
            "namespace test.Test\nimport std\ninterface S { }\ndata SImpl : S { }",
            "namespace test\nasm-transform Test { S: SImpl() { } }"
        )
        assertTrue(own.none { it.code == AsmTransformIssues.ATR_024_CANNOT_CREATE.code }, own.toString())
    }

    private fun issuesWithCode(code: String, types: String, transform: String? = null) =
        allIssuesOf(types, transform).filter { it.code?.value == code && it.kind.name == "ERROR" }

    @Test
    fun supplied_data_type_is_not_altered_by_the_generated_rule() {
        // M6: a supplied data type with a generated rule's name is used as written; what the generated rule needs and it lacks is an error of that rule
        val hint = "Add the property to the type, or write a transform rule for 'S'."
        val missing = issuesWithCode("ATR-013", "namespace test.Test\nimport std\ndata S { }")
        assertEquals(1, missing.size, missing.toString())
        assertEquals(hint, missing[0].hint)
        assertEquals(4, missing[0].location?.line, missing.toString())

        val wrongType = issuesWithCode("ATR-014", "namespace test.Test\nimport std\ndata S { var name: Integer }")
        assertEquals(1, wrongType.size, wrongType.toString())
        assertEquals(hint, wrongType[0].hint)

        val ctor = issuesWithCode("ATR-024", "namespace test.Test\nimport std\ndata S { constructor(val other: Integer) var name: String }")
        assertEquals(1, ctor.size, ctor.toString())
        assertEquals(hint, ctor[0].hint)

        // as written: no error, and the type is not changed
        val pr = Agl.processorFromStringSimple(GrammarString(ATR_024_GRAMMAR), typeStr = TypesString("namespace test.Test\nimport std\ndata S { var name: String }"))
        val proc = pr.processor!!
        assertTrue(proc.allIssues.errors.isEmpty() && pr.issues.errors.isEmpty(), proc.allIssues.toString() + pr.issues.toString())
        val s = proc.typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(net.akehurst.language.base.api.QualifiedName("test.Test.S")) as net.akehurst.language.types.api.DataType
        assertEquals(listOf("name"), s.allProperty.map { it.name.value })
    }

    @Test
    fun supplied_data_type_is_not_altered_by_a_copied_default_rule() {
        // M6 with a written transform: the default rule copied by '#override-default-transform' is checked the same way, located at the transform
        val issues = issuesWithCode("ATR-013", "namespace test.Test\nimport std\ndata S { }", "#override-default-transform\nnamespace test\nasm-transform Test { }")
        assertEquals(1, issues.size, issues.toString())
        assertEquals("Add the property to the type, or write a transform rule for 'S'.", issues[0].hint)
        assertNotNull(issues[0].location, issues.toString())
    }

    @Test
    fun create_missing_types_does_not_add_properties_to_a_supplied_type() {
        // M6: '#create-missing-types' only creates new types
        val issues = issuesWithCode(
            "ATR-013", "namespace test.Test\nimport std\ndata S { var name: String }",
            "#create-missing-types\nnamespace test\nasm-transform Test { S: S() { name := child[1]  extra := child[1] } }"
        )
        assertEquals(1, issues.size, issues.toString())
        assertTrue(issues[0].message.contains("'extra'"), issues.toString())
    }
}

