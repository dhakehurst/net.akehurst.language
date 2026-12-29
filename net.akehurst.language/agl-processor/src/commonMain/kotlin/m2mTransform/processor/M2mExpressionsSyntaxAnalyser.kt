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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.ExpressionsSyntaxAnalyser
import net.akehurst.language.m2mTransform.api.*
import net.akehurst.language.m2mTransform.asm.*
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNodeInfo

/**
 * Syntax analyser of the grammar M2mExpressions: the expressions of the m2m transform DSL,
 * which add the 'related'/'mapped' calls of a 'when' to the expressions (item 11, David 28 Dec 2026).
 */
class M2mExpressionsSyntaxAnalyser : SyntaxAnalyserByMethodRegistrationAbstract<Expression>() {

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("Expressions") to ExpressionsSyntaxAnalyser()
    )

    override val embeddedSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = emptyMap()

    override fun registerHandlers() {
        super.register(this::expression)
        super.register(this::whenCall)
        super.register(this::relationHolds)
        super.register(this::relationHoldsForAll)
        super.register(this::mappingHolds)
        super.register(this::mappingHoldsForAll)
        super.register(this::ruleCall)
        super.register(this::arguments)
        super.register(this::argAssignment)
    }

    // override expression +=| whenCall ;
    private fun expression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[0] as Expression

    // whenCall = relationHoldsForAll | relationHolds | mappingHoldsForAll | mappingHolds ;
    private fun whenCall(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): RuleWhen =
        children[0] as RuleWhen

    // relationHolds = 'related' ruleCall ;
    private fun relationHolds(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): RuleWhenRelationHolds {
        val (ruleName, ruleArguments, domainArguments) = callParts(children[1])
        return RuleWhenRelationHoldsDefault(ruleName, ruleArguments, domainArguments)
    }

    // relationHoldsForAll = 'related' 'all' ruleCall ;
    private fun relationHoldsForAll(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): RuleWhenRelationHoldsForAll {
        val (ruleName, ruleArguments, domainArguments) = callParts(children[2])
        return RuleWhenRelationHoldsForAllDefault(ruleName, ruleArguments, domainArguments)
    }

    // mappingHolds = 'mapped' ruleCall ;
    private fun mappingHolds(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): RuleWhenMappingHolds {
        val (ruleName, ruleArguments, domainArguments) = callParts(children[1])
        return RuleWhenMappingHoldsDefault(ruleName, ruleArguments, domainArguments)
    }

    // mappingHoldsForAll = 'mapped' 'all' ruleCall ;
    private fun mappingHoldsForAll(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): RuleWhenMappingHoldsForAll {
        val (ruleName, ruleArguments, domainArguments) = callParts(children[2])
        return RuleWhenMappingHoldsForAllDefault(ruleName, ruleArguments, domainArguments)
    }

    // ruleCall = ruleName arguments? '{' argAssignment+ '}' ;
    private fun ruleCall(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Triple<SimpleName, List<ArgumentAssignment>, List<DomainAssignment>> {
        val ruleName = SimpleName(children[0] as String)
        val ruleArguments = pairs(children[1]).map { ArgumentAssignmentDefault(SimpleName(it.first), it.second) }
        val domainArguments = pairs(children[3]).map { DomainAssignmentDefault(DomainReference(it.first), it.second) }
        return Triple(ruleName, ruleArguments, domainArguments)
    }

    // arguments = '(' [argAssignment / ',']+ ')' ;
    private fun arguments(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<Pair<String, Expression>> =
        pairs((children[1] as List<*>).toSeparatedList<Any?, Any?, Any?>().items)

    // argAssignment = variableName ':=' expression ;
    private fun argAssignment(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<String, Expression> =
        Pair(children[0] as String, children[2] as Expression)

    private fun pairs(list: Any?): List<Pair<String, Expression>> =
        (list as? List<*>)?.map { p -> (p as Pair<*, *>).let { Pair(it.first as String, it.second as Expression) } } ?: emptyList()

    private fun callParts(call: Any?): Triple<SimpleName, List<ArgumentAssignment>, List<DomainAssignment>> {
        val t = call as Triple<*, *, *>
        return Triple(t.first as SimpleName, (t.second as List<*>).map { it as ArgumentAssignment }, (t.third as List<*>).map { it as DomainAssignment })
    }
}
