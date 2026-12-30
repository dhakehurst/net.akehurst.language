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

import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.StructuredType

/** compares untyped objects by sameness */
internal class M2mSame(val obj: Any) {
    override fun equals(other: Any?): Boolean = other is M2mSame && other.obj === obj
    override fun hashCode(): Int = identityHashCodeOf(obj)
}

/**
 * The objects of a model: the given (input) objects and, by composite properties and composite association ends, everything they contain.
 * Reading a property that has no value raises no issue here.
 */
internal class M2mContainment(val og: ObjectGraphAccessorMutator, roots: List<TypedObject>) {

    /** compares untyped objects by sameness */
    private class Same(val obj: Any) {
        override fun equals(other: Any?): Boolean = other is Same && other.obj === obj
        override fun hashCode(): Int = identityHashCodeOf(obj)
    }

    /** false if a composite property could not be read: then [contained] may miss objects */
    var isComplete: Boolean = true
        private set

    private val _seen = mutableSetOf<Same>()
    private val _contained = mutableListOf<TypedObject>()
    private val _containedKeys = mutableSetOf<Same>()

    init {
        roots.forEach { walk(it, true) }
    }

    /** the objects contained (directly or not) in the roots, in the order found; a root contained in another root is one of them */
    val contained: List<TypedObject> get() = _contained

    /** true if [obj] is one of the roots or contained in one */
    fun isInModel(obj: TypedObject): Boolean = Same(og.untyped(obj)) in _seen

    /** true if [obj] is contained in one of the roots */
    fun isContained(obj: TypedObject): Boolean = Same(og.untyped(obj)) in _containedKeys

    private fun walk(obj: TypedObject, root: Boolean) {
        if (og.isNothing(obj)) return
        val u = og.untyped(obj)
        val key = Same(u)
        if (root.not() && _containedKeys.add(key)) _contained.add(obj)
        if (_seen.add(key).not()) return
        val type = og.typeFor(u, obj.type)
        if (type.resolvedDefinitionOrNull !is StructuredType) return
        AssociationEnds.allProperty(type).filter { it.isComposite && it.isStored }.forEach { p ->
            val before = og.issues.all.toSet()
            // a property whose type the accessor cannot resolve (e.g. 'List' in a namespace that does not import 'std') cannot be read here
            val v = try {
                og.getProperty(obj, p.name.value)
            } catch (e: IllegalStateException) {
                isComplete = false
                return@forEach
            }
            if (og.isNothing(v)) og.issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
            when {
                og.isNothing(v) -> Unit
                v.type.isCollection -> og.forEachIndexed(v) { _, el -> walk(el, false) }
                else -> walk(v, false)
            }
        }
    }
}
