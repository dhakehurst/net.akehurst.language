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
package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.expressions.api.LiteralExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.m2mTransform.api.ObjectTemplate
import net.akehurst.language.m2mTransform.api.PropertyTemplateExpression
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault

/**
 * Speed only, no change of meaning: a 'related' question matches the called rule's target template against every target object of its type, so
 * n questions cost n^2 (timing 1 Jan 2027). Where the template asks a String constructor 'val' property of the object to equal a value already
 * known (a bound variable or a String literal), only the objects with that value can match; this index gives them, in the order of the candidates.
 * A constructor 'val' never changes after the object is made, so the index stays right while the candidates stay the same (the same list, for the
 * same [M2mTransformExecution.targetModelVersion]).
 * The full match is still made on each object the index gives.
 */
internal object M2mRelatedIndex {

    /**
     * the objects of [candidates] (the target objects of type [template].type, in order) that the index allows for at least one of [alternatives]
     * (the contexts in which the template is matched), in the order of [candidates]; null if the template asks no such property for every alternative
     */
    fun candidates(
        m2mExecution: M2mTransformExecution, og: ObjectGraphAccessorMutator, template: ObjectTemplate, alternatives: List<EvaluationContext>,
        candidates: List<TypedObject>, version: Int
    ): List<TypedObject>? {
        val type = template.type ?: return null
        val typeName = type.resolvedDefinitionOrNull?.qualifiedName?.value ?: return null
        for (pt in template.propertyTemplate) {
            if (pt.isReference) continue
            val expr = (pt.rhs as? PropertyTemplateExpression)?.expression ?: continue
            val prop = type.findAllResolvedPropertyOrNull(PropertyName(pt.propertyName.value)) ?: continue
            if (prop.isConstructor.not() || prop.isReadOnly.not() || prop.isStored.not()) continue
            if (prop.typeInstance.resolvedDefinitionOrNull != StdLibDefault.String.resolvedDefinition) continue
            val keys = alternatives.map { evc -> keyOf(og, expr, evc) ?: break }
            if (keys.size != alternatives.size) continue
            val index = indexOf(m2mExecution, og, typeName, pt.propertyName.value, candidates, version)
            val positions = keys.distinct().flatMap { index[it] ?: emptyList() }.distinct().sorted()
            return positions.map { candidates[it] }
        }
        return null
    }

    /** the String that [expression] gives in [evc], if it is a String literal or a variable bound to a String there, else null */
    private fun keyOf(og: ObjectGraphAccessorMutator, expression: Any, evc: EvaluationContext): String? = when (expression) {
        is LiteralExpression -> expression.value as? String
        is RootExpression -> when {
            expression.isNothing || expression.isSelf || expression.asReference -> null
            else -> (evc.getOrInParent(expression.name) as? TypedObject)?.takeIf { og.isNothing(it).not() }?.let { og.valueOf(it) as? String }
        }

        else -> null
    }

    private fun indexOf(m2mExecution: M2mTransformExecution, og: ObjectGraphAccessorMutator, typeName: String, property: String, candidates: List<TypedObject>, version: Int): Map<String, List<Int>> {
        val key = Pair(typeName, property)
        m2mExecution.relatedIndex[key]?.let { (v, cs, idx) -> if (v == version && cs === candidates) return idx }
        val idx = mutableMapOf<String, MutableList<Int>>()
        val values = m2mExecution.relatedIndexValue.getOrPut(property) { net.akehurst.language.agl.simple.IdentityMap() }
        candidates.forEachIndexed { i, c ->
            val u = og.untyped(c)
            val value = values[u] ?: run {
                val v = og.getProperty(c, property)
                val s: Any = (if (og.isNothing(v)) null else og.valueOf(v) as? String) ?: Unit
                values[u] = s
                s
            }
            (value as? String)?.let { idx.getOrPut(it) { mutableListOf() }.add(i) }
        }
        m2mExecution.relatedIndex[key] = Triple(version, candidates, idx)
        return idx
    }
}
