/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.asmTransform.test

import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.language.base.api.key
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.api.AsmTransformNamespace
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.asmTransform.api.AsmTransformationRule
import net.akehurst.language.expressions.test.ExpressionsTest
import net.akehurst.language.types.test.TypesDomainTest
import kotlin.test.assertEquals
import kotlin.test.fail

object AsmTransformDomainTest {

    fun trAssertEquals(expected: AsmTransformDomain?, actual: AsmTransformDomain?) {
        assertEquals(expected?.asString(), actual?.asString())
        assertEquals(expected?.name, actual?.name)
        assertEquals(expected?.namespace?.size, actual?.namespace?.size, "Different number of namespaces")
        if (expected?.namespace != null && actual?.namespace != null) {
            for (i in expected.namespace.indices) {
                val exp = expected.namespace[i]
                val act = actual.namespace[i]
                trAssertEquals(exp, act)
            }
        }
    }

    fun trAssertEquals(expected: AsmTransformNamespace?, actual: AsmTransformNamespace?) {
        assertEquals(expected?.qualifiedName, actual?.qualifiedName)
        assertEquals(expected?.definition?.size, actual?.definition?.size, "Different number of definitions")
        if (expected?.definition != null && actual?.definition != null) {
            for (i in expected.definition.indices) {
                val exp = expected.definition[i]
                val act = actual.definition[i]
                trAssertEquals(exp, act)
            }
        }
    }

    private fun trAssertEquals(expected: AsmTransformRuleSet?, actual: AsmTransformRuleSet?) {
        when {
            (expected == null && actual == null) -> Unit // pass
            expected == null -> fail()
            actual == null -> fail()
            else -> {
                assertEquals(expected.name, actual.name)
                assertEquals(expected.qualifiedName, actual.qualifiedName)
                assertEquals(expected.rule.size, actual.rule.size, "number of rules in AsmTransformModel is different")
                for (expEl in expected.rule) {
                    val actEl = actual.findOwnedRuleForGrammarRuleOrNull(expEl.grammarRule.key.asGrammarRuleName)!!
                    trAssertEquals(expEl, actEl, "AsmTransformModel")
                }
            }
        }
    }

    private fun trAssertEquals(expected: AsmTransformationRule, actual: AsmTransformationRule, message: String) {
        assertEquals(expected.grammarRule.key.asGrammarRuleName, actual.grammarRule.key.asGrammarRuleName)
        TypesDomainTest.tmAssertEquals(expected.resolvedType, actual.resolvedType, "TransformationRule")
        ExpressionsTest.exAssertEquals(expected.expression, actual.expression)
    }


}