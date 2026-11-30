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
import net.akehurst.language.expressions.asm.TypeReferenceDefault
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.*
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.*
import kotlin.collections.component1
import kotlin.collections.component2
import kotlin.time.Instant

object StdFunctionLibForAsmSimple : FunctionLib {
    override val declaration: Map<String, FunctionDefinitionFloating> = mutableMapOf()

    init {
        (declaration as MutableMap)["Pair"] = FunctionDefinitionPrimitive(
            SimpleName("Pair"),
            listOf(), //TODO
            TypeReferenceDefault(StdLibDefault.Pair.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> Pair(args[0], args[1]) }
        }
        (declaration as MutableMap)["Set"] = FunctionDefinitionPrimitive(
            SimpleName("Set"),
            listOf(), //TODO
            TypeReferenceDefault(StdLibDefault.Set.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args.toSet() }
        }
        (declaration as MutableMap)["List"] = FunctionDefinitionPrimitive(
            SimpleName("List"),
            listOf(), //TODO
            TypeReferenceDefault(StdLibDefault.List.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args }
        }
        (declaration as MutableMap)["Map"] = FunctionDefinitionPrimitive(
            SimpleName("Map"),
            listOf(), //TODO
            TypeReferenceDefault(StdLibDefault.Map.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args.associate { a -> a as Pair<*, *> } }
        }
    }

    override fun findFirstFunctionNamed(functionName: String): FunctionDefinitionFloating? {
        return declaration[functionName]
    }
}

/**
 * An ExternalGetter over AsmStructures: an adapter over an [AsmSimpleMapping] (mapping redesign S7).
 * A non-Asm object is typed by its simple class name. Association link ends are held in a link store.
 */
class ExternalGetterAsmSimple(
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain?,
    val issues: IssueHolder,
    val locationMap: LocationMap,
) : ExternalGetter {

    val asmSimpleMapping = AsmSimpleMapping(typesDomain, crossReferenceDomain, issues, locationMap)

    override fun typeFor(obj: Any, ifNotFound: TypeInstance): TypeInstance =
        when (val r = asmSimpleMapping.typeOf(obj, ifNotFound)) {
            is Mapped.Handled -> r.value
            Mapped.NotMine -> when {
                obj is AsmStructure || obj is AsmReference -> null
                else -> typesDomain.findFirstDefinitionByNameOrNull(SimpleName(obj::class.simpleName!!))?.type() //TODO: use qualified name when kotlin-common supports it
            } ?: run {
                issues.warn(null, "ExternalGetterAsmSimple cannot get type for ${obj::class.simpleName}, using '${ifNotFound.typeName.value}'")
                ifNotFound
            }
        }

    override fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any>): Any? {
        val typeDef = typesDomain.findByQualifiedNameOrNull(qualifiedName)
        return when (typeDef) {
            // no type: a structure with the arguments as they are
            null -> AsmStructureSimple(qualifiedName).also { obj -> constructorArgs.forEach { (k, v) -> obj.setProperty(PropertyValueName(k), v) } }
            else -> (asmSimpleMapping.create(typeDef, constructorArgs) as Mapped.Handled).value
        }
    }

    // not an ASM object (e.g. Unit): null, the caller gives a warning and uses $nothing
    override fun getProperty(obj: Any, propertyName: String): Any? =
        (asmSimpleMapping.getProperty(obj, null, null, propertyName) as? Mapped.Handled)?.value

    override fun setProperty(obj: Any, propertyName: String, isReference: Boolean, value: Any?) {
        when (asmSimpleMapping.setProperty(obj, null, null, propertyName, isReference, value)) {
            is Mapped.Handled -> Unit
            Mapped.NotMine -> TODO()
        }
    }

    override suspend fun createStructureSuspend(qualifiedName: QualifiedName, constructorArgs: Map<String, Any>): Any? = createStructure(qualifiedName, constructorArgs)

    override suspend fun getPropertySuspend(obj: Any, propertyName: String): Any? = getProperty(obj, propertyName) //TODO:

    override suspend fun setPropertySuspend(obj: Any, propertyName: String, isReference: Boolean, value: Any?) = setProperty(obj, propertyName, isReference, value) //TODO:

    private val _links = AssociationLinkStore()

    override fun getLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any): Any? = _links.get(association, end, obj)
    override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) = _links.set(association, end, obj, value)
}

class ObjectGraphAsmSimple(
    val identity: String,
    override val nodes: Set<TypedObject>,
    override val edges: Set<ObjectGraphEdge>
) : ObjectGraph {

    override fun hashCode(): Int = identity.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is ObjectGraphAsmSimple -> false
        else -> identity == other.identity
    }

    override fun toString(): String = "ObjectGraphAsmSimple(identity='$identity')"
}

data class ObjectGraphEdgeSimple(
    override val source: TypedObject,
    override val target: TypedObject,
    override val property: PropertyDeclaration
) : ObjectGraphEdge

/**
 * reading a reference property as a value gives the referred element when the reference is resolved,
 * an unresolved reference gives Unit, which becomes \$nothing (the reference itself is read with '&')
 */
internal fun Any.resolvedOrSelf(): Any = when (this) {
    is AsmReference -> this.value ?: Unit
    else -> this
}

/**
 * reading a list that holds references gives the referred elements, an unresolved reference is left out
 * (the list of references itself is read with '&')
 */
internal fun AsmList.referredOrRaw(): Any = when {
    this is AsmListSeparated -> this.raw
    this.elements.any { it is AsmReference } -> this.elements.mapNotNull { el -> if (el is AsmReference) el.value else el.raw }
    else -> this.raw
}
