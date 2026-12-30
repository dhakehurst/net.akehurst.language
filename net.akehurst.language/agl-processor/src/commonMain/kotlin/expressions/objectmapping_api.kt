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

package net.akehurst.language.objectgraph.api

import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.types.api.AssociationEnd
import net.akehurst.language.types.api.MethodDefinitionResolved
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesAssociation

/**
 * The answer of an [ObjectMapping] to a request: the request is handled, with this value,
 * or it is not this mapping's, and the next mapping of the [ObjectMappingPolicy] is asked.
 */
sealed interface Mapped<out T> {
    /**
     * handled, with [value]; [issues] are issues found while handling it (e.g. a warning, or an error about an identity),
     * which the accessor-mutator that asked reports to its own issues (A1)
     */
    data class Handled<out T>(val value: T, val issues: List<MappedIssue> = emptyList()) : Mapped<T>

    data object NotMine : Mapped<Nothing>

    /**
     * the request is this mapping's, but it failed: the accessor-mutator that asked reports [message] as an ERROR,
     * with [cause] (if any) as the issue's data, and uses the value \$nothing (A1, 22 Dec 2026)
     */
    data class Failed(val message: String, val cause: Throwable? = null) : Mapped<Nothing>
}

/**
 * The identity an object has, or would have at a place, from the references definition (#93, Part III "Finding the partner by a references identity"):
 * - [Known]: [anchor] is the nearest enclosing unnamed scope owner (compared by sameness), or null for the root scope, and [names] the names from there
 *   (scope names, the 'in-scope' path, the local id); [declared] for a 'globally-identify' identity, which has no anchor;
 * - [None]: the object has no such identity (its type has no 'identify' for the scope it is in);
 * - [NotKnown]: it has one, but its value cannot be computed (yet), e.g. it reads the container, or the owner of the object cannot be found.
 */
sealed interface TargetIdentity {
    data class Known(val declared: Boolean, val anchor: Any?, val names: List<String>) : TargetIdentity {
        /** the same identity: same kind, the same anchor object, equal names */
        fun sameAs(other: Known): Boolean = declared == other.declared && anchor === other.anchor && names == other.names
        override fun toString(): String = (if (declared) "" else (anchor?.let { "<anonymous>::" } ?: "")) + names.joinToString(prefix = "[", postfix = "]")
    }

    data object None : TargetIdentity
    data class NotKnown(val reason: String) : TargetIdentity
}

/** an issue found by an [ObjectMapping] while it handled a request, see [Mapped.Handled.issues] */
data class MappedIssue(
    val kind: LanguageIssueKind,
    val message: String,
    val data: Any? = null,
    /** the sort of issue (its code and hint), if it has one */
    val definition: LanguageIssueDefinition? = null
) {
    companion object {
        fun error(message: String, data: Any? = null) = MappedIssue(LanguageIssueKind.ERROR, message, data)
        fun warning(message: String, data: Any? = null) = MappedIssue(LanguageIssueKind.WARNING, message, data)
    }
}

/**
 * One step of an [ObjectMappingPolicy]: maps the types of a TypesDomain to objects, e.g. to Kotlin classes,
 * by reflection, or to AsmStructures (mapping redesign, D9).
 * Each operation answers [Mapped.Handled], [Mapped.Failed] or [Mapped.NotMine] (then the next mapping is asked); none throws.
 * A mapping holds no issues: it gives them in its answer, and the accessor-mutator that asked reports them (A1).
 * The default of each operation is [Mapped.NotMine], a mapping implements only the operations it handles.
 * The suspend variants default to the sync ones.
 *
 * Values are untyped (plain objects), as they are held by the objects; a handled value may already be a TypedObject.
 * Typed method executions (on TypedObjects) are called by the accessor-mutator before the mappings are asked.
 */
interface ObjectMapping {

    /** the type of the existing object [obj]; [ifNotFound] is given by a mapping that always answers (a fallback) */
    fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> = Mapped.NotMine

    /** a new object of type [typeDef]; [constructorArgs] by parameter name (R16) */
    fun create(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> = Mapped.NotMine
    suspend fun createSuspend(typeDef: TypeDefinition, constructorArgs: Map<String, Any>): Mapped<Any?> = create(typeDef, constructorArgs)

    /**
     * the value of property [propertyName] of [obj] of type [typeDef];
     * [property] is the property as resolved for the type of [obj], null if the type does not declare it.
     * A handled value may already be a TypedObject.
     */
    fun getProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> = Mapped.NotMine
    suspend fun getPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String): Mapped<Any?> =
        getProperty(obj, typeDef, property, propertyName)

    /** sets property [propertyName] of [obj] to [value]; [isReference] if the property is a reference (not composite) */
    fun setProperty(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> = Mapped.NotMine
    suspend fun setPropertySuspend(obj: Any, typeDef: TypeDefinition?, property: PropertyDeclarationResolved?, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> =
        setProperty(obj, typeDef, property, propertyName, isReference, value)

    /**
     * the result of calling method [methodName] of [obj] of type [typeDef] with [args];
     * [method] is the method as resolved for the type of [obj], null if the type does not declare it
     */
    fun callMethod(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> = Mapped.NotMine
    suspend fun callMethodSuspend(obj: Any, typeDef: TypeDefinition?, method: MethodDefinitionResolved?, methodName: String, args: List<Any?>): Mapped<Any?> =
        callMethod(obj, typeDef, method, methodName, args)

    /**
     * the value of the association-owned [end] of [obj]; not handled by default, then the accessor-mutator's own link store holds it (R7).
     * A mapping handles link ends only if the objects it maps hold their links elsewhere (e.g. an ExternalGetter with its own store).
     */
    fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Mapped<Any?> = Mapped.NotMine
    suspend fun getLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any): Mapped<Any?> = getLinkEnd(association, end, obj)

    /** sets the association-owned [end] of [obj] to [value], see [getLinkEnd] */
    fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?): Mapped<Unit> = Mapped.NotMine
    suspend fun setLinkEndSuspend(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?): Mapped<Unit> = setLinkEnd(association, end, obj, value)

    /**
     * the objects reached from [roots] (by their composite properties) are complete, e.g. at the end of a transform that created them:
     * a mapping may finish what it keeps about them (e.g. their identities). Every mapping is told, the answer is not used.
     */
    fun objectGraphComplete(roots: List<Any>): Mapped<Unit> = Mapped.NotMine

    /**
     * DP12, W12 (David 29 Dec 2026): the problems of the definition of [typeDef] as this mapping implements it (as the issues of the answer),
     * e.g. a method its Kotlin class has no function for; [Mapped.NotMine] if this mapping does not implement the type.
     * Asked once, by [checkImplementations], by the code that builds the mapping.
     */
    fun checkImplementation(typeDef: TypeDefinition): Mapped<Unit> = Mapped.NotMine

    /**
     * #93: the objects reached from [roots] are an existing graph given to a transform: a mapping may record their containment, so that
     * [identityOf] can find their owners. Nothing is reported or changed. Every mapping is told.
     */
    fun existingGraph(roots: List<Any>): Mapped<Unit> = Mapped.NotMine

    /**
     * #93 (David 30 Dec 2026): [obj] is held by [container] through a composite association end (a link held outside the objects, so not seen
     * by walking the objects' properties): a mapping may record it as [obj]'s owner for [identityOf], as [existingGraph] does. Every mapping is told.
     */
    fun containedIn(obj: Any, container: Any): Mapped<Unit> = Mapped.NotMine

    /** #93: the identity of the existing object [obj] (see [TargetIdentity]) */
    fun identityOf(obj: Any): Mapped<TargetIdentity> = Mapped.NotMine

    /**
     * #93: the identity an object of type [typeDef], made with [constructorArgs], would have if it were contained in [container] (null: the root scope),
     * computed without making the object or changing anything
     */
    fun identityAsIfAt(typeDef: TypeDefinition, constructorArgs: Map<String, Any>, container: Any?): Mapped<TargetIdentity> = Mapped.NotMine
}

/**
 * DP12, W12 (David 29 Dec 2026): the problems of the definitions of [types] as this policy implements them, each with its type:
 * each type is checked by the first mapping that implements it. Call it once, where the mapping is built, and report the issues
 * with the definition issues (a language processor does so for a written types definition and its default mapping).
 */
fun ObjectMappingPolicy.checkImplementations(types: List<TypeDefinition>): List<Pair<TypeDefinition, MappedIssue>> =
    types.flatMap { td ->
        when (val r = this.first { it.checkImplementation(td) }) {
            is Mapped.Handled -> r.issues.map { Pair(td, it) }
            is Mapped.Failed -> listOf(Pair(td, MappedIssue.error(r.message, r.cause)))
            Mapped.NotMine -> emptyList()
        }
    }

/**
 * The chain of [ObjectMapping]s an accessor-mutator uses: the mappings are asked in order, the first that handles a request wins (D2).
 * Given to an accessor-mutator, it holds the mappings after std values and the bindings given with the types builder,
 * which every accessor-mutator asks first (S6-Q1). It holds no state of its own, so it may be shared by several accessor-mutators;
 * each accessor-mutator holds its own association links (R7).
 * Ready-made policies are made by the functions on [Companion], e.g. `ObjectMappingPolicy.asmSimple(...)`, `ObjectMappingPolicy.reflection(...)`.
 */
class ObjectMappingPolicy(
    val mappings: List<ObjectMapping>
) {
    /** ready-made policies are extension functions of this object */
    companion object {}
}

// first/firstSuspend are extension functions (not members) so that ObjectMappingPolicy can be exported to JS:
// inline functions with generic lambda parameters are not exportable (JA2, David 2026-12-09)

/** the first answer of [request] asked of each mapping in order that is not [Mapped.NotMine] (handled or failed), or [Mapped.NotMine] if no mapping handles it */
inline fun <T> ObjectMappingPolicy.first(request: (mapping: ObjectMapping) -> Mapped<T>): Mapped<T> {
    for (m in mappings) {
        val r = request(m)
        if (r !is Mapped.NotMine) return r
    }
    return Mapped.NotMine
}

/** as [first], for a suspending [request] */
suspend inline fun <T> ObjectMappingPolicy.firstSuspend(request: suspend (mapping: ObjectMapping) -> Mapped<T>): Mapped<T> {
    for (m in mappings) {
        val r = request(m)
        if (r !is Mapped.NotMine) return r
    }
    return Mapped.NotMine
}
