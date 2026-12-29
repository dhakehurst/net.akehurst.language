/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.expressions.processor

import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.kotlinx.collections.transitiveClosure
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.asm.NamedTypeReferenceDefault
import net.akehurst.language.objectgraph.api.*
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.*
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.time.Instant

/**
 * An ExternalGetter over AsmStructures: an adapter over an [AsmSimpleMapping] (mapping redesign S7).
 * A non-Asm object is typed by its simple class name. Association link ends are held in a link store.
 * It holds no issues (A1): an accessor-mutator asks it through the 'mapped' functions (see [ExternalGetterMapping]),
 * and reports their issues to its own holder (that of the front, see ObjectGraphAccessorMutator.withIssues).
 * Used directly, the issues of an answer are dropped and a failed answer is thrown (as an IllegalStateException).
 */
class ExternalGetterAsmSimple(
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain?,
    val locationMap: LocationMap,
) : ExternalGetter {

    val asmSimpleMapping = AsmSimpleMapping(typesDomain, crossReferenceDomain, locationMap)

    fun typeForMapped(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> =
        when (val r = asmSimpleMapping.typeOf(obj, ifNotFound)) {
            Mapped.NotMine -> when {
                obj is AsmStructure || obj is AsmReference -> null
                else -> typesDomain.findFirstDefinitionOrNull(SimpleName(obj::class.simpleName!!))?.type() //TODO: use qualified name when kotlin-common supports it
            }?.let { Mapped.Handled(it) }
                ?: Mapped.Handled(ifNotFound, listOf(MappedIssue.warning("ExternalGetterAsmSimple cannot get type for ${obj::class.simpleName}, using '${ifNotFound.typeName.value}'")))

            else -> r
        }

    fun createStructureMapped(qualifiedName: QualifiedName, constructorArgs: Map<String, Any>): Mapped<Any?> {
        val typeDef = typesDomain.findTypeByQualifiedNameOrNull(qualifiedName)
        return when (typeDef) {
            // no type: a structure with the arguments as they are
            null -> Mapped.Handled(AsmStructureSimple(qualifiedName).also { obj -> constructorArgs.forEach { (k, v) -> obj.setProperty(PropertyValueName(k), v) } })
            else -> asmSimpleMapping.create(typeDef, constructorArgs)
        }
    }

    /** not an ASM object (e.g. Unit): NotMine */
    fun getPropertyMapped(obj: Any, propertyName: String): Mapped<Any?> = asmSimpleMapping.getProperty(obj, null, null, propertyName)

    /** not an ASM object: NotMine */
    fun setPropertyMapped(obj: Any, propertyName: String, isReference: Boolean, value: Any?): Mapped<Unit> =
        asmSimpleMapping.setProperty(obj, null, null, propertyName, isReference, value)

    fun objectGraphCompleteMapped(roots: List<Any>): Mapped<Unit> = asmSimpleMapping.objectGraphComplete(roots)

    override fun typeFor(obj: Any, ifNotFound: TypeInstance): TypeInstance = valueOf(typeForMapped(obj, ifNotFound))

    override fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? = valueOf(createStructureMapped(qualifiedName, nullAsNothing(constructorArgs)))

    // not an ASM object (e.g. Unit): null, the caller gives a warning and uses $nothing
    override fun getProperty(obj: Any, propertyName: String): Any? =
        when (val r = getPropertyMapped(obj, propertyName)) {
            Mapped.NotMine -> null
            else -> valueOf(r)
        }

    override fun setProperty(obj: Any, propertyName: String, isReference: Boolean, value: Any?) {
        when (val r = setPropertyMapped(obj, propertyName, isReference, value)) {
            Mapped.NotMine -> TODO()
            else -> valueOf(r)
        }
    }

    /** the value of a handled answer (its issues dropped, see the class comment); a failed answer is thrown, an accessor-mutator reports it as an ERROR (BT2) */
    private fun <T> valueOf(r: Mapped<T>): T = when (r) {
        is Mapped.Handled -> r.value
        is Mapped.Failed -> throw IllegalStateException(r.message, r.cause)
        Mapped.NotMine -> error("not handled")
    }

    override suspend fun createStructureSuspend(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? = createStructure(qualifiedName, constructorArgs)

    override suspend fun getPropertySuspend(obj: Any, propertyName: String): Any? = getProperty(obj, propertyName) //TODO:

    override suspend fun setPropertySuspend(obj: Any, propertyName: String, isReference: Boolean, value: Any?) = setProperty(obj, propertyName, isReference, value) //TODO:

    private val _links = AssociationLinkStore()

    override fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? = _links.get(association, end, obj)
    override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) = _links.set(association, end, obj, value)

    override fun objectGraphComplete(roots: List<Any>) {
        valueOf(objectGraphCompleteMapped(roots))
    }
}

/**
 * reading a reference property as a value gives the referred element when the reference is resolved,
 * an unresolved reference gives Unit, which becomes \$nothing (the reference itself is read with '&')
 */
internal fun Any.resolvedOrSelf(): Any = when (this) {
    is AsmReference -> this.value ?: Unit
    else -> this
}

/**
 * reading a list that holds references gives the referred elements, an unresolved reference reads as \$nothing (DP7a, DP16a)
 * (the list of references itself is read with '&')
 */
internal fun AsmList.referredOrRaw(): Any = when {
    this is AsmListSeparated -> this.raw
    this.elements.any { it is AsmReference } -> this.elements.map { el -> if (el is AsmReference) (el.value ?: Unit) else el.raw }
    else -> this.raw
}
