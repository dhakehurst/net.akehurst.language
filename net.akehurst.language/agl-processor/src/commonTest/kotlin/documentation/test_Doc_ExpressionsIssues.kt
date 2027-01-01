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

import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/expressions.md: each raises its code, with its hint.
 * Typing examples (EXP-0nn) are typed with '$self' of type Circle; evaluation examples (EXP-1nn) are evaluated without '$self'.
 */
class test_Doc_ExpressionsIssues {

    private companion object {
        val TYPES = """
            namespace example
              import std
              enum Kind { ROUND, SQUARE }
              data Circle {
                name: String
                radius: Integer
                kind: Kind
                label: String?
                tags: List<String>
                sizes: Map<String, Integer>
                visible: Boolean?
                cmp var either: DefaultA | DefaultB
              }
              data Holder {
                p: TupleType<ref e: Circle>
                q: TupleType<ref e: Circle> | TupleType<e: Circle>
              }
              data Tagged {
                constructor(val idn id: String)
              }
              interface DefaultA { fun f(x: Integer = 1): Integer }
              interface DefaultB { fun f(x: Integer = 2): Integer }
        """.trimIndent()

        val types = TypesDomainSimple.fromString(SimpleName("Shapes"), SentenceContextAny(), TypesString(TYPES)).let {
            it.asm ?: fail("types have errors: ${it.allIssues}")
        }
        val circle = types.findFirstDefinitionByPossiblyQualifiedNameOrNull("example.Circle".asPossiblyQualifiedName)!!

        fun typingIssues(expression: String): List<LanguageIssue> {
            val issues = IssueHolder(LanguageProcessorPhase.ALL)
            ExpressionTypeResolver(types, types.findNamespaceOrNull(QualifiedName("example"))!!, issues, true).typeOfExpressionStr(expression, circle)
            return issues.all.toList()
        }

        fun evaluationIssues(expression: String): List<LanguageIssue> {
            val issues = IssueHolder(LanguageProcessorPhase.INTERPRET)
            ExpressionsInterpreterOverTypedObjectCombined(objectGraphSimpleAsm(types, null, issues, LocationMapDefault()))
                .evaluateStr(EvaluationContext.of(emptyMap()), expression)
            return issues.all.toList()
        }

        fun assertIn(definition: LanguageIssueDefinition, issues: List<LanguageIssue>, hint: String? = definition.hint) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(hint, it.hint, it.toString()) }
        }

        fun typing(definition: LanguageIssueDefinition, expression: String, hint: String? = definition.hint) = assertIn(definition, typingIssues(expression), hint)
        fun evaluation(definition: LanguageIssueDefinition, expression: String, hint: String? = definition.hint) = assertIn(definition, evaluationIssues(expression), hint)
    }

    @Test fun EXP_001() = typing(ExpressionsIssues.EXP_001_NO_PROPERTY, "diameter")
    @Test fun EXP_003() = typing(ExpressionsIssues.EXP_003_NO_ENUM_LITERAL, "Kind.OVAL")
    @Test fun EXP_004() = typing(ExpressionsIssues.EXP_004_TYPE_NOT_FOUND, "\$self as Square")
    @Test fun EXP_005() = typing(ExpressionsIssues.EXP_005_REF_OF_NOT_REF, "&name")
    @Test fun EXP_006() = typing(ExpressionsIssues.EXP_006_SELF_NOT_AFTER_TYPE, "name.\$self")
    @Test fun EXP_009() = typing(ExpressionsIssues.EXP_009_NO_METHOD, "name.reverse()")
    @Test fun EXP_010() = typing(ExpressionsIssues.EXP_010_METHOD_ARGUMENT_COUNT, "tags.getOrNothing()")
    @Test fun EXP_012() = typing(ExpressionsIssues.EXP_012_LAMBDA_ARGUMENT_COUNT, "tags.sortedBy(1)")
    @Test fun EXP_013() = typing(ExpressionsIssues.EXP_013_LAMBDA_RESULT_TYPE, "tags.count({ t -> 1 })")
    @Test fun EXP_014() = typing(ExpressionsIssues.EXP_014_TO_ENUM_TYPE_ARGUMENT, "name.toEnum()")
    @Test fun EXP_016() = typing(ExpressionsIssues.EXP_016_TO_ENUM_NOT_ENUM_TYPE, "name.toEnum<Circle>()")
    @Test fun EXP_017() = typing(ExpressionsIssues.EXP_017_MAP_KEY_TYPE, "sizes[1]")
    @Test fun EXP_019() = typing(ExpressionsIssues.EXP_019_CONDITION_NULLABLE_BOOLEAN, "tags.filter({ t -> visible })")
    @Test fun EXP_020() = typing(ExpressionsIssues.EXP_020_CONDITION_NOT_BOOLEAN, "tags.filter({ t -> t })")
    @Test fun EXP_021() = typing(ExpressionsIssues.EXP_021_PREFIX_OPERAND_TYPE, "-name")
    @Test fun EXP_022() = typing(
        ExpressionsIssues.EXP_022_INFIX_OPERAND_TYPES, "radius and true",
        "It needs two Boolean operands, compare a value to get a Boolean (e.g. 'x == 1') (see 'Operand types of infix operators' in the expressions documentation)."
    )
    @Test fun EXP_023() = typing(ExpressionsIssues.EXP_023_NO_CONSTRUCTOR_PARAMETER, "Circle(diameter := 2) { }")
    @Test fun EXP_026() = typing(ExpressionsIssues.EXP_026_VALUE_TYPE, "Circle() { name := label }")
    @Test fun EXP_027() = typing(ExpressionsIssues.EXP_027_SHADOWS_PROPERTY, "{ name := 'x' in name }")
    @Test fun EXP_028() = typing(ExpressionsIssues.EXP_028_TYPE_NAMED_ARGUMENT, "typeNamed(1)")
    @Test fun EXP_030() = typing(ExpressionsIssues.EXP_030_FUNCTION_NOT_FOUND, "area(radius)")
    @Test fun EXP_033() = typing(ExpressionsIssues.EXP_033_LIST_INDEX_TYPE, "tags['a']")
    @Test fun EXP_034() = typing(ExpressionsIssues.EXP_034_NOT_INDEXABLE, "tags.toSet()[0]")
    @Test fun EXP_037() = typing(ExpressionsIssues.EXP_037_UNION_CALL_DEFAULT, "either.f()")
    @Test fun EXP_035() = typing(ExpressionsIssues.EXP_035_COMPARE_WITH_NEW_OBJECT, "\$self == Circle() { }")

    @Test fun EXP_038() = typing(ExpressionsIssues.EXP_038_TUPLE_UNMARKED, "{ t := tuple { e := \$self } in Holder() { p := t } }")
    @Test fun EXP_039() = typing(ExpressionsIssues.EXP_039_TUPLE_FIELD_REFERENCE, "Holder() { p := tuple { e := 'c1' } }")
    @Test fun EXP_040() = typing(ExpressionsIssues.EXP_040_TUPLE_FITS_SEVERAL, "Holder() { q := tuple { e := \$self } }")
    @Test fun EXP_041() = assertIn(
        ExpressionsIssues.EXP_041_TYPE_ARGUMENT_NAMED,
        net.akehurst.language.agl.Agl.registry.agl.expressions.processor!!.process("tags as List<t: String>").allIssues.all.toList()
    )
    @Test fun EXP_042() = typing(ExpressionsIssues.EXP_042_TUPLE_FIELD_REF_TYPE, "\$self as TupleType<ref n: String>")
    @Test fun EXP_043() = typing(ExpressionsIssues.EXP_043_CONSTRUCTOR_ONLY_PROPERTY, "Tagged(id := 'a') { id := 'b' }")
    @Test fun EXP_101() = evaluation(ExpressionsIssues.EXP_101_CAST_FAILED, "'abc' as Integer")
    @Test fun EXP_102() = evaluation(ExpressionsIssues.EXP_102_DIVISION_BY_ZERO, "7 / 0")
    @Test fun EXP_103() = evaluation(ExpressionsIssues.EXP_103_INDEX_OUT_OF_RANGE, "List(1, 2)[2]")
    @Test fun EXP_104() = evaluation(
        ExpressionsIssues.EXP_104_EMPTY_COLLECTION, "List(1).filter({ x -> x == 2 }).first",
        "Check 'isEmpty' first, e.g. 'l.isEmpty ? \$nothing : l.first' for a nullable result (see 'Partial operations' in the expressions documentation)."
    )
    @Test fun EXP_111() = evaluation(ExpressionsIssues.EXP_111_NOT_A_SUFFIX, "'abc' - 'x'")
    @Test fun EXP_112() = evaluation(ExpressionsIssues.EXP_112_NO_SELF, "\$self")
    @Test fun EXP_116() = evaluation(ExpressionsIssues.EXP_116_INDEX_COUNT, "List(1, 2)[0, 1]")
    @Test fun EXP_118() = evaluation(ExpressionsIssues.EXP_118_INDEX_NOT_INTEGER, "List(1, 2)['a']")
    @Test fun EXP_121() = evaluation(ExpressionsIssues.EXP_121_TYPE_NAMED_NOT_FOUND, "typeNamed('example.Square')")
    @Test fun EXP_123() = evaluation(ExpressionsIssues.EXP_123_CONSTRUCTOR_NOT_FOUND, "Circle(colour := 'red') { }")
    @Test fun EXP_124() = evaluation(ExpressionsIssues.EXP_124_REAL_NOT_FINITE, "'1.0E308'.toReal() * 10")
    @Test fun EXP_125() = evaluation(ExpressionsIssues.EXP_125_INTEGER_OVERFLOW, "9223372036854775807 + 1")
    @Test fun EXP_126() = evaluation(ExpressionsIssues.EXP_126_MAP_KEY_MISSING, "Map(Pair('a', 1))['b']")
}
