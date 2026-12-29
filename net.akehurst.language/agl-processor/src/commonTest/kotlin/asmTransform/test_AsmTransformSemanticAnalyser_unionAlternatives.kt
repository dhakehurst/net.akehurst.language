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
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The default type of a choice rule can be a union of the default types of its alternatives.
 * When the transform gives the rule of an alternative another type (created by '#create-missing-types',
 * or provided in a types definition), that type takes the place of the default type in the union (NC7),
 * so 'child[1] as Expression' gives the object.
 */
class test_AsmTransformSemanticAnalyser_unionAlternatives {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                statement = 'x' expression ;
                expression = root | literal | prefix | infix | call | group | instate ;
                root = qref ;
                qref = [NAME / '.']+ ;
                literal = NUM UNIT? ;
                prefix = 'NOT' expression ;
                infix = [expression / OP]2+ ;
                call = NAME '(' [expression / ',']* ')' ;
                group = '[' expression ']' ;
                instate = expression 'is' 'in' 'state' expression | expression 'is' 'in' 'observable' 'state' expression ;
                leaf OP = '+' | '-' ;
                leaf NAME = "[a-z]+" ;
                leaf NUM = "[0-9]+" ;
                leaf UNIT = "[A-Z]+" ;
            }
        """.trimIndent()

        val TRANSFORM = """
            #create-missing-types
            #override-default-transform
            namespace test
            asm-transform Test {
                statement: S() { e := child[1] as Expression }
                root: RootExpression() { root := child[0] as Qref }
                qref: Qref() { name := children.items as List<String> }
                literal: LiteralExpression() { value := child[0] as String }
                infix: InfixExpression() { list := children }
                group: GroupExpression() { expression := child[1] as Expression }
                instate: when {
                  0 == ${'$'}alternative -> ExpressionInState() { target := child[0] as RootExpression  observable := false }
                  else -> ExpressionInState() { target := child[0] as RootExpression  observable := true }
                } as ExpressionInState
            }
        """.trimIndent()

        // RootExpression, ExpressionInState and Qref are provided, the other types of the transform are created
        // ('qref' is a list rule, a List<String> by default (A33), so its rule makes the provided Qref)
        val TYPES = """
            #override-default-types
            namespace test.Test
              import std
              data Qref { val name: List<String> }
              data RootExpression { cmp val root: Qref }
              data ExpressionInState { cmp val target: RootExpression  val observable: Boolean }
        """.trimIndent()

        fun check(proc: LanguageProcessor<Asm, *>, sentence: String, expectedType: String) {
            val res = proc.process(sentence)
            assertTrue(res.allIssues.errors.isEmpty() && res.allIssues.warnings.isEmpty(), res.allIssues.toString())
            val asm = res.asm!!.asString()
            assertEquals("test.Test.$expectedType", asm.substringAfter("e := ").substringBefore("("), asm)
        }
    }

    @Test
    fun created_and_provided_types_replace_default_types_in_union() {
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!

        val expression = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Test.Expression"))
        assertTrue(expression is UnionType, "Expression: $expression")
        // same positions as the alternatives of the choice rule; 'prefix' and 'call' have no transform rule, so keep their default types
        assertEquals(
            listOf("RootExpression", "LiteralExpression", "Prefix", "InfixExpression", "Call", "GroupExpression", "ExpressionInState"),
            expression.alternatives.map { it.typeName.value }
        )

        check(proc, "x a", "RootExpression")
        check(proc, "x 1 A", "LiteralExpression")
        check(proc, "x NOT a", "Prefix")
        check(proc, "x a + b", "InfixExpression")
        check(proc, "x f(a)", "Call")
        check(proc, "x [a]", "GroupExpression")
        check(proc, "x a is in state b", "ExpressionInState")
    }
}
