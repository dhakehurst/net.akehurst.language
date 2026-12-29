/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.asm.ExpressionExt.freeVariables
import net.akehurst.language.m2mTransform.api.CollectionTemplate
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2MTransformRelation
import net.akehurst.language.m2mTransform.api.ObjectTemplate
import net.akehurst.language.m2mTransform.api.PropertyTemplateExpression
import net.akehurst.language.m2mTransform.api.PropertyTemplateRhs
import net.akehurst.language.m2mTransform.api.RuleCall

/**
 * IV1 (David 24 Dec 2026): a relation is written for every direction, but it can be enforced (transformed) towards a domain
 * only if every variable that the target template needs, and every variable of a property expression in a source template,
 * gets its value from the source domains: from a rule parameter, a source domain's variable, or a source template that binds it
 * ('p == v', a named object template 'v:T { }', a named gap 'v:...'); for the target template, also from the arguments of a 'when' call,
 * or from a 'where' call whose argument for the target domain is that variable (the call makes it).
 * Otherwise the value could only come from inverting an expression, e.g. towards 'c' in
 * `domain c p: Product { mass == mt }  domain d u: Unit { MASS_KG == mt.removeSuffix(' kg').toReal() }`.
 * Such a relation is still fine for checking (check mode), so this is only a problem when a transform runs towards that domain:
 * the interpreter reports an ERROR and skips the relation; the semantic analyser can warn about it (see [M2mTransform.OPTIONS_KEY_ENFORCE_DIRECTIONS]).
 * A rule that goes one way only is written as a mapping.
 */
object M2mEnforceDirection {

    /** a variable that the direction does not get from the source domains; [sourceExpression] is the source expression that uses it, if any */
    data class Problem(val variable: String, val sourceDomain: DomainReference?, val sourceExpression: Expression?)

    /** the variables that [rule] can not get from its source domains when enforced towards [target]; empty if it can be enforced */
    fun problems(rule: M2MTransformRelation, target: DomainReference): List<Problem> {
        // only names that are variables of the rule: other names (e.g. 'E' of an enum literal 'E.A', or a name that is never bound,
        // which the semantic analyser reports) are not values that a domain could give
        val ruleVariables = mutableSetOf<String>()
        ruleVariables.addAll(rule.parameters.map { it.name.value })
        ruleVariables.addAll(rule.pivot.map { it.name.value })
        rule.domainSignature.forEach { ruleVariables.add(it.variable.name.value) }
        rule.domainTemplate.forEach { bindIn(it.rhs, ruleVariables) }
        val whenCallVariables = mutableSetOf<String>()
        // A2: only a 'when' call that stands alone or is joined only by 'and' binds
        M2mWhenCalls.sites(rule.when_).filter { it.binds }.forEach { site ->
            site.call.domainArgument.forEach { a -> (a.expression as? RootExpression)?.let { if (plainVariable(it)) whenCallVariables.add(it.name) } }
        }
        ruleVariables.addAll(whenCallVariables)

        val sourceBound = mutableSetOf<String>()
        sourceBound.addAll(rule.parameters.map { it.name.value })
        rule.domainSignature.filter { it.domainRef != target }.forEach { sourceBound.add(it.variable.name.value) }
        val sourceTemplates = rule.domainTemplate.filter { it.domainRef != target }
        sourceTemplates.forEach { bindIn(it.rhs, sourceBound) }

        val problems = mutableListOf<Problem>()
        // a property expression of a source template is compared once the source domains are matched: its variables must have values then
        sourceTemplates.forEach { dt ->
            expressionsIn(dt.rhs).forEach { e ->
                e.freeVariables.filter { it in ruleVariables && it !in sourceBound }.forEach { v -> problems.add(Problem(v, dt.domainRef, e)) }
            }
        }
        // the target template is made from the values of the source domains (and of a 'when' call),
        // and of the 'where' calls: a call's argument for the target domain, if only a variable, is the target object the call makes
        val whereTargets = rule.where.mapNotNull { w -> (w.findOwnedDomainArgumentOrNull(target)?.expression as? RootExpression)?.takeIf { plainVariable(it) }?.name }
        val targetBound = sourceBound + whenCallVariables + whereTargets + listOfNotNull(rule.findOwnedDomainSignatureOrNull(target)?.variable?.name?.value)
        rule.findOwnedDomainTemplateOrNull(target)?.rhs?.let { rhs ->
            val tgtBound = targetBound.toMutableSet()
            namedIn(rhs, tgtBound)
            usedIn(rhs).filter { it in ruleVariables && it !in tgtBound }.forEach { v ->
                if (problems.none { it.variable == v }) problems.add(Problem(v, null, null))
            }
        }
        return problems.distinctBy { it.variable }
    }

    /** the text of the ERROR (run time) or WARNING (semantic analysis) for [problems] of [rule] towards [target] */
    fun message(rule: M2MTransformRelation, target: DomainReference, problems: List<Problem>): String {
        val reasons = problems.joinToString("; ") { p ->
            when (p.sourceExpression) {
                null -> "'${p.variable}' is not given by any source domain"
                else -> "'${p.variable}' would have to be found by inverting the expression '${p.sourceExpression.asString().trim()}' of domain '${p.sourceDomain?.value}'"
            }
        }
        return "Relation '${rule.name.value}' cannot be enforced towards domain '${target.value}': $reasons. A rule meant to go one way only is written as a mapping."
    }

    internal fun plainVariable(e: RootExpression) = !e.isSelf && !e.isNothing && !e.name.startsWith("$")

    /** the variables a (source) template binds when it is matched */
    internal fun bindIn(rhs: PropertyTemplateRhs, bound: MutableSet<String>) {
        rhs.identifier?.let { bound.add(it.value) }
        when (rhs) {
            is ObjectTemplate -> rhs.propertyTemplate.forEach { bindIn(it.rhs, bound) }
            is CollectionTemplate -> {
                rhs.gaps.forEach { g -> g?.name?.let { bound.add(it.value) } }
                rhs.elements.forEach { bindIn(it, bound) }
            }

            is PropertyTemplateExpression -> (rhs.expression as? RootExpression)?.let { if (plainVariable(it)) bound.add(it.name) }
            else -> Unit
        }
    }

    /** the variables a target template binds itself (the objects it makes, named gaps) */
    private fun namedIn(rhs: PropertyTemplateRhs, bound: MutableSet<String>) {
        rhs.identifier?.let { bound.add(it.value) }
        when (rhs) {
            is ObjectTemplate -> rhs.propertyTemplate.forEach { namedIn(it.rhs, bound) }
            is CollectionTemplate -> {
                rhs.gaps.forEach { g -> g?.name?.let { bound.add(it.value) } }
                rhs.elements.forEach { namedIn(it, bound) }
            }

            else -> Unit
        }
    }

    /** the property expressions of a template that are not only a variable */
    private fun expressionsIn(rhs: PropertyTemplateRhs): List<Expression> = when (rhs) {
        is ObjectTemplate -> rhs.propertyTemplate.flatMap { expressionsIn(it.rhs) }
        is CollectionTemplate -> rhs.elements.flatMap { expressionsIn(it) }
        is PropertyTemplateExpression -> when (val e = rhs.expression) {
            is RootExpression -> emptyList()
            else -> listOf(e)
        }

        else -> emptyList()
    }

    /** the variables whose values a (target) template needs */
    private fun usedIn(rhs: PropertyTemplateRhs): List<String> = when (rhs) {
        is ObjectTemplate -> rhs.propertyTemplate.flatMap { usedIn(it.rhs) }
        is CollectionTemplate -> rhs.elements.flatMap { usedIn(it) }
        is PropertyTemplateExpression -> rhs.expression.freeVariables.filterNot { it.startsWith("$") }
        else -> emptyList()
    }
}
