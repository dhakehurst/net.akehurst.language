/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.types.asm

import net.akehurst.language.base.asm.optionsAsString
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.base.api.*
import net.akehurst.language.base.asm.NamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.types.api.*
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.util.cached
import kotlin.reflect.KClass
import net.akehurst.kotlinx.reflect.reflect
import kotlin.reflect.KProperty1

/**
 * Find the type named 'name', as written in namespace 'context', by looking in this domain.
 * A qualified name is found without needing an import (its namespace must be in this domain).
 * A simple name is looked for in 'context', then in the namespaces 'context' imports, then in the other namespaces of this domain ('std' last).
 * Unlike TypesNamespace.findVisibleTypeByPossiblyQualifiedNameOrNull this does not need resolveImports to be called,
 * and namespaces do not need to know the domain, so they can be moved to, or shared between, domains.
 */
fun TypesDomain.findTypeDefinitionOrNull(context: TypesNamespace, name: PossiblyQualifiedName): TypeDefinition? = when (name) {
    is QualifiedName -> findNamespaceOrNull(name.front)?.findOwnedTypeOrNull(name.last)
    // the same order as TypesNamespace.findVisibleTypeByPossiblyQualifiedNameOrNull: own types, the imports ('std' last of them),
    // then the other namespaces of this domain ('std' last)
    is SimpleName -> context.findOwnedTypeOrNull(name)
        ?: context.import.partition { it.asQualifiedName == StdLibDefault.qualifiedName }.let { (std, other) -> other + std }
            .firstNotNullOfOrNull { findNamespaceOrNull(it.asQualifiedName)?.findOwnedTypeOrNull(name) }
        ?: findFirstDefinitionOrNull(name)
}

/**
 * The definition of 'typeInstance', resolved through this domain (see findTypeDefinitionOrNull above).
 * Use this instead of TypeInstance.resolvedDefinitionOrNull when a domain is available,
 * e.g. for a qualified name whose namespace is not imported.
 */
fun TypesDomain.resolveTypeDefinitionOrNull(typeInstance: TypeInstance): TypeDefinition? =
    typeInstance.resolvedDefinitionOrNull
        ?: when (typeInstance) {
            is TypeInstanceSimple -> findTypeDefinitionOrNull(typeInstance.namespace, typeInstance.qualifiedOrImportedTypeName)
            else -> null
        }

/**
 * the characteristics as written in the AglTypes language,
 * CONSTRUCTOR is not written (it is given by a constructor parameter), nor is PRIMITIVE (only used in std);
 * a derived property is always read only and says neither 'val' nor 'var' (David 26 Dec 2026)
 */
internal fun Set<PropertyCharacteristic>.asTypesString(): String = listOf(
    PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.REFERENCE,
    PropertyCharacteristic.READ_ONLY, PropertyCharacteristic.READ_WRITE,
    PropertyCharacteristic.STORED, PropertyCharacteristic.DERIVED, PropertyCharacteristic.IDENTITY
).filter { this.contains(it) }
    .filter { this.contains(PropertyCharacteristic.DERIVED).not() || (it != PropertyCharacteristic.READ_ONLY && it != PropertyCharacteristic.READ_WRITE) }.joinToString(separator = " ") { it.asString() }

/**
 * a name as written in the AglTypes language: as it is, there is no quoting (TD-Q2).
 * A generated name (e.g. '$value' or 'Rule$1') can only be parsed with AglTypes.OPTIONS_KEY_ALLOW_GENERATED_NAMES.
 * Keywords need no quotes, where a name is expected they are parsed as a name.
 */
internal fun String.asTypesName(): String = this

/** the methods of this type as written in the AglTypes language, e.g. 'fun startsWith(prefix: String): Boolean' (TD-Q1) */
internal fun TypeDefinition.methodsAsTypesString(context: TypesNamespace): List<String> = this.method.map { m ->
    val params = m.parameters.joinToString(separator = ", ") { "${it.name.value.asTypesName()}: ${it.typeInstance.signature(context, 0)}" + (it.defaultValue?.let { d -> " = $d" } ?: "") }
    "fun ${m.name.value.asTypesName()}($params): ${m.returnType.signature(context, 0)}" + ((m as? MethodDefinitionDerivedSimple)?.body?.let { " = $it" } ?: "")
}

/** issue #84: ' = e' for a derived property with a derivation or a stored property with an initialiser, as written in the AglTypes language, else '' */
internal fun PropertyDeclaration.definingExpressionAsTypesString(): String = when (this) {
    is PropertyDeclarationDerived -> this.expression.takeIf { it.isNotBlank() }?.let { " = $it" } ?: ""
    is PropertyDeclarationStored -> this.initialiser?.let { " = $it" } ?: ""
    else -> ""
}

/** each part as asTypesName */
internal fun QualifiedName.asTypesName(): String = this.parts.joinToString(separator = ".") { it.value.asTypesName() }

internal fun PossiblyQualifiedName.asTypesName(): String = when (this) {
    is QualifiedName -> this.asTypesName()
    is SimpleName -> this.value.asTypesName()
}

/** characteristics (if any) then 'name<sep>type' */
internal fun asTypesString(characteristics: Set<PropertyCharacteristic>, nameAndType: String): String {
    val chrs = characteristics.asTypesString()
    return if (chrs.isBlank()) nameAndType else "$chrs $nameAndType"
}

/** a constructor parameter, with the characteristics of the property it sets (if any) */
internal fun constructorParameterAsString(context: TypesNamespace, param: ParameterDeclaration, nameTypeSeparator: String): String =
    asTypesString(param.property?.characteristics ?: emptySet(), "${param.name.value.asTypesName()}$nameTypeSeparator${param.typeInstance.signature(context, 0)}") +
        (param.defaultValue?.let { " = $it" } ?: "")

/**
 * A constructor parameter with characteristics sets a property; several constructors may set the same property.
 * Returns null if there is no property of that name yet, or the existing property if it is a constructor property
 * with the same type and characteristics, else a message saying why it conflicts.
 */
internal fun StructuredType.existingConstructorPropertyOrConflict(name: PropertyName, typeInstance: TypeInstance, characteristics: Set<PropertyCharacteristic>): Pair<PropertyDeclaration?, String?> {
    val existing = this.findOwnedPropertyOrNull(name)
    val expectedChrs = characteristics + PropertyCharacteristic.CONSTRUCTOR + PropertyCharacteristic.STORED
    return when {
        null == existing -> Pair(null, null)
        existing.isConstructor.not() -> Pair(null, "Constructor parameter '${name.value}' of '${this.qualifiedName.value}': a property of that name exists that is not set by a constructor")
        existing.typeInstance != typeInstance -> Pair(null, "Constructor parameter '${name.value}' of '${this.qualifiedName.value}': type '${typeInstance}' differs from the type '${existing.typeInstance}' of the existing constructor property")
        existing.characteristics != expectedChrs -> Pair(null, "Constructor parameter '${name.value}' of '${this.qualifiedName.value}': characteristics ${expectedChrs.map { it.asString() }} differ from those of the existing constructor property ${existing.characteristics.map { it.asString() }}")
        else -> Pair(existing, null)
    }
}

class TypesDomainSimple(
    override val name: SimpleName,
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap()),
) : TypesDomainSimpleAbstract() {

    companion object {
        fun fromString(name: SimpleName, sentenceContext: SentenceContext, typesString: TypesString): ProcessResult<TypesDomain> {
            return when {
                typesString.value.isBlank() -> ProcessResultDefault(typesDomain(name.value, true) { })
                else -> {
                    val proc = Agl.registry.agl.types.processor ?: error("Types language not found!")
                    val res = proc.process(
                        sentence = typesString.value,
                        options = Agl.options { semanticAnalysis { sentenceContext(sentenceContext) } }
                    )
                    withName(name, res)
                }
            }
        }

        /**
         * The domain of [res] (a processed types definition) with the given name, and with the std namespace, as [fromString] gives it.
         */
        fun withName(name: SimpleName, res: ProcessResult<TypesDomain>): ProcessResult<TypesDomain> {
            // the parsed domain has a fixed name, the result gets the given name
            val named = res.asm?.let { td ->
                when (td.name) {
                    name -> td
                    else -> TypesDomainSimple(name, td.options).also { nd -> td.namespace.forEach { nd.addNamespace(it) } }
                }
            }
            // as for an empty types string, the std namespace is part of the domain, so that 'import std' can be resolved
            named?.let { td ->
                val noStd = null == td.findNamespaceOrNull(StdLibDefault.qualifiedName)
                if (noStd) td.addNamespace(StdLibDefault)
                if (noStd || td !== res.asm) td.resolveImports()
            }
            return ProcessResultDefault(named, res.parse, res.syntaxAnalysis, res.semanticAnalysis, res.processIssues)
        }
    }

}

// TODO: extend ModelAbstract !
abstract class TypesDomainSimpleAbstract() : TypesDomain {

    override val AnyType: TypeDefinition get() = StdLibDefault.AnyType.resolvedDefinition //TODO: stdLib not necessarily part of model !
    override val NothingType: TypeDefinition get() = StdLibDefault.NothingType.resolvedDefinition //TODO: stdLib not necessarily part of model !

    // stored in namespace so deserialisation works
    private val _namespace = cached {
        namespace.associateBy { it.qualifiedName }
    }

    //store this separately to keep order of namespaces - important for lookup of types
    override val namespace: List<TypesNamespace> = mutableListOf<TypesNamespace>()

    override fun resolveImports() {
        namespace.forEach { it.resolveImports(this as Domain<Namespace<TypeDefinition>, TypeDefinition>) } //TODO
    }

    override fun addNamespace(value: TypesNamespace) {
        if (_namespace.value.containsKey(value.qualifiedName)) {
            if (_namespace.value[value.qualifiedName] === value) {
                //same object, no need to add it
            } else {
                error("TypeDomain '${this.name}' already contains a namespace '${value.qualifiedName}'")
            }
        } else {
            (namespace as MutableList).add(value as TypesNamespace)
            _namespace.reset()
        }
    }

    override fun mergeNamespace(value: TypesNamespace) {
        val existing = _namespace.value[value.qualifiedName]
        if (null != existing) {
            // the definitions stay in 'value', clones of them are created in 'existing' (a type already in 'existing' is kept)
            value.import.forEach { existing.addImport(it) }
            value.definition.forEach { it.findInOrCloneTo(this) }
            check(value.association.isEmpty()) {
                "Cannot merge types namespace '${value.qualifiedName}': its associations cannot be cloned into another namespace"
            }
        } else {
            (namespace as MutableList).add( value)
            _namespace.reset()
            value.options.parent = this.options //FIXME: could cause wrong parent if namespace in multiple Domains!
        }
    }

    override fun findNamespaceOrCreate(qualifiedName: QualifiedName, imports: List<Import>): TypesNamespace {
        return if (_namespace.value.containsKey(qualifiedName)) {
            _namespace.value[qualifiedName]!!
        } else {
            val ns = TypesNamespaceSimple(qualifiedName = qualifiedName, import = imports)
            addNamespace(ns)
            ns
        }
    }

    override fun findFirstDefinitionByPossiblyQualifiedNameOrNull(typeName: PossiblyQualifiedName): TypeDefinition? {
        return when (typeName) {
            is QualifiedName -> findNamespaceOrNull(typeName.front)?.findOwnedTypeOrNull(typeName.last)
            is SimpleName -> findFirstDefinitionOrNull(typeName)
        }
    }

    /**
     * the first type with the given simple name, searching the namespaces in order, except that the
     * standard library namespace ('std') is searched last, so that a type of a language
     * (e.g. 'Type' of KerML) is found before a 'std' type with the same name.
     * A 'std' type that is hidden by a language type can always be found by its qualified name, e.g. 'std.Type'.
     */
    override fun findFirstDefinitionOrNull(typeName: SimpleName): TypeDefinition? {
        var stdNs: TypesNamespace? = null
        for (ns in namespace) {
            if (ns.qualifiedName == StdLibDefault.qualifiedName) {
                stdNs = ns
            } else {
                val t = ns.findOwnedTypeOrNull(typeName)
                if (null != t) {
                    return t
                }
            }
        }
        return stdNs?.findOwnedTypeOrNull(typeName)
    }

    override fun findTypeByQualifiedNameOrNull(qualifiedName: QualifiedName): TypeDefinition? {
        val nsn = qualifiedName.front
        val tn = qualifiedName.last
        return _namespace.value[nsn]?.findOwnedTypeOrNull(tn)
    }

    override fun findFirstTypeForKClassOrNull(kclass: KClass<out Any>): TypeDefinition? {
        return namespace.firstNotNullOfOrNull { ns ->
            ns.ownedTypes.firstOrNull { it.implementation == kclass } //TODO: maybe create a cache for performance
        }
    }

    override fun addAllNamespaceAndResolveImports(namespaces: Iterable<TypesNamespace>) {
        namespaces.forEach { this.addNamespace(it) }
        this.resolveImports()
    }

    override fun merge(other: Domain<TypesNamespace, TypeDefinition>): TypesDomain {
        other.namespace.forEach {
            mergeNamespace(it)
        }
        return this
    }

    override fun findAssociationOwnedPropertyOrNull(type: TypeInstance, propertyName: PropertyName): PropertyDeclarationResolved? =
        findAssociationOwnedEndOrNull(type, propertyName)?.property

    override fun findAssociationOwnedEndOrNull(type: TypeInstance, propertyName: PropertyName): AssociationOwnedEnd? {
        val def = type.resolvedDefinition
        val candidates = setOf(def) + def.allSuperTypes.map { it.resolvedDefinition }
        for (ns in namespace) {
            for (assoc in ns.association) {
                val p = assoc.ownedProperty.firstOrNull { it.name == propertyName && candidates.contains(it.owner) }
                if (null != p) {
                    // the property for an end is named after that end
                    val end = assoc.end.first { it.endName == propertyName }
                    return AssociationOwnedEnd(assoc, end, p.resolved(emptyMap()))
                }
            }
        }
        return null
    }

    // --- DefinitionBlock ---
    override val allDefinitions: List<TypeDefinition> get() = namespace.flatMap { it.definition }

    override val isEmpty: Boolean get() = namespace.isEmpty()

    override fun findNamespaceOrNull(qualifiedName: QualifiedName): TypesNamespace? = _namespace.value[qualifiedName]

    override fun findDefinitionByQualifiedNameOrNull(qualifiedName: QualifiedName): TypeDefinition? {
        TODO("not implemented")
    }

    override fun resolveReference(reference: DefinitionReference<TypeDefinition>): TypeDefinition? {
        TODO("not implemented")
    }

    // -- Formatable ---
    override fun asString(indent: Indent, imports: List<Import>): String {
        val ns = this.namespace
            .filterNot { it == StdLibDefault } // Don't show the stdlib details
            .sortedBy { it.qualifiedName.value }
            .joinToString(separator = "\n") { it.asString() }
        return "${optionsAsString(options, indent)}$ns"
    }

    // --- Any ---
    override fun hashCode(): Int = this.name.hashCode()

    override fun equals(other: Any?): Boolean = when {
        other !is TypesDomain -> false
        this.name != other.name -> false
        this.namespace != other.namespace -> false
        else -> true
    }
}

/**
 * the characteristics of a generated property (or tuple field) of type [typeInstance]:
 * composite if it can hold an object with identity, otherwise none (a value, TP4/TP5, David 18 Dec 2026);
 * none for a type that can hold anything (Any, a type parameter), which is treated as 'cmp' (TP20 d)
 */
fun compositeIfCanHoldObject(typeInstance: TypeInstance): Set<PropertyCharacteristic> = when {
    // Any or a type parameter: left unmarked, treated as 'cmp' (TP20 d, David 23 Dec 2026)
    typeInstance.canHoldAnything -> emptySet()
    typeInstance.canHoldObject -> setOf(PropertyCharacteristic.COMPOSITE)
    else -> emptySet()
}

/** only the 'cmp'/'ref' characteristics of [characteristics], for a tuple field made from a property */
fun compositeReferenceOf(characteristics: Set<PropertyCharacteristic>): Set<PropertyCharacteristic> =
    characteristics.filter { it == PropertyCharacteristic.COMPOSITE || it == PropertyCharacteristic.REFERENCE }.toSet()

/** whether a type is Bottom (below every type, no values), Nothing (= Bottom?, the type of \$nothing) or neither (C7e, David 28 Dec 2026) */
internal enum class BottomKind { NONE, BOTTOM, NULLABLE }

internal val TypeInstance.bottomKind: BottomKind
    get() {
        // performance: only a type named 'Nothing' or 'Bottom' is looked up
        val simpleName = when (this) {
            is TypeInstanceSimple -> this.qualifiedOrImportedTypeName.simpleName.value
            is TypeParameterReference, is TupleTypeInstance, is UnionTypeInstance -> return BottomKind.NONE
            else -> this.typeName.value
        }
        if (simpleName != "Nothing" && simpleName != "Bottom") return BottomKind.NONE
        return when (this.resolvedDefinitionOrNull) {
            null -> BottomKind.NONE
            StdLibDefault.NothingType.resolvedDefinition -> BottomKind.NULLABLE
            StdLibDefault.BottomType.resolvedDefinition -> if (this.isNullable) BottomKind.NULLABLE else BottomKind.BOTTOM
            else -> BottomKind.NONE
        }
    }

abstract class TypeInstanceAbstract() : TypeInstance {

    override val canHoldObject: Boolean get() = canHoldObject(mutableSetOf())

    // 'visited' stops recursion through (possibly recursive) union types
    private fun canHoldObject(visited: MutableSet<TypeDefinition>): Boolean {
        val def = resolvedDefinitionOrNull ?: return true // a type parameter, or unresolved (reported elsewhere)
        return when (def) {
            is PrimitiveType, is EnumType, is ValueType, is SingletonType, is TupleType -> false
            // W17: a value interface types only values
            is InterfaceType -> def.isValue.not()
            is SpecialType -> isNothing.not() && this.bottomKind == BottomKind.NONE
            is CollectionType -> typeArguments.any { ta -> (ta.type as? TypeInstanceAbstract)?.canHoldObject(visited) ?: ta.type.canHoldObject }
            // a Pair (a data type in std) holds its parts: it can hold an object only if a part can (DP40a)
            StdLibDefault.Pair -> typeArguments.any { ta -> (ta.type as? TypeInstanceAbstract)?.canHoldObject(visited) ?: ta.type.canHoldObject }
            is UnionType -> when {
                visited.add(def).not() -> false
                // alternatives not added yet (e.g. while types are generated from a grammar): not known, so it may
                def.alternatives.isEmpty() -> true
                else -> def.alternatives.any { alt -> (alt as? TypeInstanceAbstract)?.canHoldObject(visited) ?: alt.canHoldObject }
            }
            else -> true // data and interface types
        }
    }

    override val canHoldAnything: Boolean get() = canHoldAnything(mutableSetOf())

    // 'visited' stops recursion through (possibly recursive) union types
    private fun canHoldAnything(visited: MutableSet<TypeDefinition>): Boolean {
        if (this is TypeParameterReference) return true
        // a type parameter written by name (e.g. 'T' in 'data A<T> { var t: T }'), otherwise unresolved (reported elsewhere)
        val def = resolvedDefinitionOrNull ?: return (this as? TypeInstanceSimple)?.namesTypeParameterOfContext ?: false
        fun TypeInstance.can() = (this as? TypeInstanceAbstract)?.canHoldAnything(visited) ?: this.canHoldAnything
        return when (def) {
            is SpecialType -> def == StdLibDefault.AnyType.resolvedDefinition
            is CollectionType -> typeArguments.any { it.type.can() }
            is UnionType -> visited.add(def) && def.alternatives.any { it.can() }
            else -> false
        }
    }

    override val allResolvedProperty: List<PropertyDeclarationResolved> get() = allResolvedPropertyByName().values.toList()

    override val allResolvedMethod: List<MethodDefinitionResolved> get() = allResolvedMethodByName().values.toList()

    override fun findAllResolvedPropertyOrNull(name: PropertyName): PropertyDeclarationResolved? = allResolvedPropertyByName()[name]

    override fun findAllResolvedMethodOrNull(name: MethodName): MethodDefinitionResolved? = allResolvedMethodByName()[name]

    /**
     * The properties of this instance: own properties hide inherited ones of the same name (W6); a name inherited from several supertypes
     * and not redefined gives the inherited property whose type conforms to all the others (W8, review decision C6a, David 27 Dec 2026),
     * whatever the order of the supertypes; if there is none (a static error W8, reported by the types semantic analyser) the first is kept.
     * [visiting]: a supertype cycle (a static error W1) is not followed round.
     */
    internal fun allResolvedPropertyByName(visiting: MutableSet<TypeDefinition> = mutableSetOf()): Map<PropertyName, PropertyDeclarationResolved> {
        // a type that does not resolve (e.g. a missing import) has no propertys, the user of them reports the issue
        val def = resolvedDefinitionOrNull ?: return emptyMap()
        if (visiting.add(def).not()) return emptyMap()
        val typeArgMap = createTypeArgMap()
        val superProps = def.supertypes.map {
            val resIt = it.resolved(typeArgMap)
            (resIt as? TypeInstanceAbstract)?.allResolvedPropertyByName(visiting) ?: resIt.allResolvedProperty.associateBy { p -> p.name }
        }.fold(mapOf<PropertyName, PropertyDeclarationResolved>()) { acc, it ->
            val merged = acc.toMutableMap()
            it.forEach { (n, p) ->
                val existing = merged[n]
                merged[n] = when {
                    null == existing -> p
                    // performance: the same property reached through several paths (a diamond of supertypes)
                    existing === p -> existing
                    // W8: the lowest of the inherited types; equal types never clash; DP4a: 'var' if any of the inherited declarations is
                    existing.typeInstance == p.typeInstance -> varIfEither(existing, p)
                    existing.typeInstance.conformsTo(p.typeInstance) -> if (p.typeInstance.conformsTo(existing.typeInstance)) varIfEither(existing, p) else varIfEither(existing, p, existing)
                    p.typeInstance.conformsTo(existing.typeInstance) -> varIfEither(p, existing, p)
                    else -> existing
                }
            }
            merged
        }
        val ownResolveProps = def.property.associate {
            val rp = it.resolved(typeArgMap)
            Pair(it.name, rp)
        }
        visiting.remove(def)
        return superProps + ownResolveProps
    }

    /**
     * DP4a (David 28 Dec 2026): [chosen] (the inherited property W8 gives the type), made 'var' if [other] is 'var' and it is not;
     * with [keepType] the type of [chosen] is kept whatever [other] says (other has a wider type, a W8 error if it is 'var', reported elsewhere)
     */
    private fun varIfEither(chosen: PropertyDeclarationResolved, other: PropertyDeclarationResolved, keepType: PropertyDeclarationResolved? = null): PropertyDeclarationResolved = when {
        chosen.isReadWrite || other.isReadWrite.not() -> chosen
        null != keepType -> chosen
        else -> PropertyDeclarationResolvedSimple(
            chosen.original, chosen.owner, chosen.name, chosen.typeInstance,
            chosen.characteristics - PropertyCharacteristic.READ_ONLY + PropertyCharacteristic.READ_WRITE, chosen.description
        )
    }

    /** the properties of each supertype of this instance (after substitution), in the order of the supertypes, for the W8 check */
    internal fun resolvedPropertiesBySupertype(): List<Pair<TypeInstance, Map<PropertyName, PropertyDeclarationResolved>>> {
        val def = resolvedDefinitionOrNull ?: return emptyList()
        val typeArgMap = createTypeArgMap()
        return def.supertypes.map {
            val resIt = it.resolved(typeArgMap)
            Pair(resIt, (resIt as? TypeInstanceAbstract)?.allResolvedPropertyByName(mutableSetOf(def)) ?: resIt.allResolvedProperty.associateBy { p -> p.name })
        }
    }

    internal fun allResolvedMethodByName(visiting: MutableSet<TypeDefinition> = mutableSetOf()): Map<MethodName, MethodDefinitionResolved> {
        // a type that does not resolve (e.g. a missing import) has no methods, the user of them reports the issue
        val def = resolvedDefinitionOrNull ?: return emptyMap()
        if (visiting.add(def).not()) return emptyMap()
        val typeArgMap = createTypeArgMap()
        val superProps = def.supertypes.map {
            val resIt = it.resolved(typeArgMap)
            (resIt as? TypeInstanceAbstract)?.allResolvedMethodByName(visiting) ?: resIt.allResolvedMethod.associateBy { m -> m.name }
        }.fold(mapOf<MethodName, MethodDefinitionResolved>()) { acc, it -> acc + it }
        visiting.remove(def)
        val ownResolveProps = def.method.associate {
            val rp = it.resolved(typeArgMap)
            Pair(it.name, rp)
        }
        return superProps + ownResolveProps
    }

    override val asTypeArgument: TypeArgument get() = TypeArgumentSimple(this)

    override fun notNullable() = this.resolvedDefinition.type(typeArguments, false)
    override fun nullable() = this.resolvedDefinition.type(typeArguments, true)

    override fun signature(context: TypesNamespace?, currentDepth: Int): String {
        return when {
            currentDepth >= TypeDefinitionSimpleAbstract.maxDepth -> "..."
            else -> {
                val args = when {
                    typeArguments.isEmpty() -> ""
                    else -> "<${typeArguments.joinToString { it.signature(context, currentDepth + 1) }}>"
                }
                val n = when (isNullable) {
                    true -> "?"
                    else -> ""
                }
                // printing must not fail if the definition can't be resolved (e.g. std not imported), use the name as given
                val nameAsGiven = (this as? TypeInstanceSimple)?.qualifiedOrImportedTypeName?.asTypesName() ?: this.typeName.value.asTypesName()
                val name = when {
                    typeArguments.isEmpty() -> resolvedDefinitionOrNull?.signature(context, currentDepth + 1) ?: nameAsGiven
                    // a type with type arguments follows the same rule as one without (TypeDefinition.isFoundBySimpleNameIn):
                    // e.g. 'std.List<std.String>' in a namespace that does not import std (David 31 Dec 2026)
                    else -> resolvedDefinitionOrNull?.let { d ->
                        when {
                            null == context || context == d.namespace || d.isFoundBySimpleNameIn(context) -> d.name.value.asTypesName()
                            else -> d.qualifiedName.asTypesName()
                        }
                    } ?: nameAsGiven
                }
                return "${name}$args$n"
            }
        }
    }

    /**
     * Subtyping (the formal types core, rules S-*): with strict nullability (Q4, David 25 Dec 2026) a nullable type conforms only to a nullable type;
     * Bottom conforms to every type and Nothing (the type of \$nothing, = Bottom?) to every nullable type (S-Bottom, C7e);
     * every type conforms to Any (Any? if nullable);
     * a type conforms to a union if it conforms to one alternative, a union to a type if all its alternatives do;
     * tuples compare field by field by name (order free, no extra fields); type arguments are compared covariantly, or both ways for an invariant parameter.
     */
    override fun conformsTo(other: TypeInstance): Boolean = conformsToNonGenericOrNull(other) ?: conformsTo(other, LinkedHashSet())

    /**
     * fast path (performance): two non-generic, non-union, non-tuple types compare by their definitions alone (S-Sup without type arguments),
     * without the set of assumed pairs; null if the full rules are needed
     */
    private fun conformsToNonGenericOrNull(other: TypeInstance): Boolean? {
        if (other === this) return true
        if (this.typeArguments.isNotEmpty() || other.typeArguments.isNotEmpty()) return null
        if (this is TypeParameterReference || other is TypeParameterReference || this is TupleTypeInstance || other is TupleTypeInstance) return null
        val thisDef = this.resolvedDefinitionOrNull ?: return null
        val otherDef = other.resolvedDefinitionOrNull ?: return null
        if (thisDef is UnionType || otherDef is UnionType || otherDef.typeParameters.isNotEmpty()) return null
        if (this.bottomKind != BottomKind.NONE || other.bottomKind != BottomKind.NONE) return null
        return when {
            this.isNullable && other.isNullable.not() -> false
            else -> thisDef.conformsTo(otherDef)
        }
    }

    /**
     * [assumed]: the pairs being compared further up; a recursive type (e.g. a union with a tuple alternative holding the union)
     * meets a pair again, which is then assumed to conform (subtyping of recursive types is the greatest fixed point, C5a).
     * The pairs assumed inside a comparison that fails are removed again (review item A2): otherwise a failed alternative of a union,
     * or a failed supertype path, would leave its pairs assumed for the next one, and a later comparison could wrongly answer true.
     */
    private fun conformsTo(other: TypeInstance, assumed: LinkedHashSet<Pair<TypeInstance, TypeInstance>>): Boolean {
        val thisBottom = this.bottomKind
        val otherBottom = other.bottomKind
        return when {
            other === this -> true // fast option
            // S-Bottom: Bottom below every type, Nothing (= Bottom?) below every nullable type
            thisBottom == BottomKind.BOTTOM -> true
            thisBottom == BottomKind.NULLABLE -> other.isNullable || otherBottom == BottomKind.NULLABLE
            // only Bottom (and Nothing, if nullable) conforms to Bottom / Nothing
            otherBottom != BottomKind.NONE -> false
            this.isNullable && other.isNullable.not() -> false
            else -> {
                val before = assumed.size
                when {
                    assumed.add(Pair(this, other)).not() -> true
                    conformsToIgnoringNullability(other, assumed) -> true
                    else -> {
                        // A2: drop every pair assumed since this comparison started (they are the last ones added)
                        if (assumed.size > before) {
                            val added = assumed.drop(before)
                            assumed.removeAll(added.toSet())
                        }
                        false
                    }
                }
            }
        }
    }

    private fun TypeInstance.conformsTo(other: TypeInstance, assumed: LinkedHashSet<Pair<TypeInstance, TypeInstance>>): Boolean =
        (this as? TypeInstanceAbstract)?.conformsTo(other, assumed) ?: this.conformsTo(other)

    /** S-* rules once the nullability markers are known to agree */
    private fun conformsToIgnoringNullability(other: TypeInstance, assumed: LinkedHashSet<Pair<TypeInstance, TypeInstance>>): Boolean {
        val otherDef = other.resolvedDefinitionOrNull
        val anyDef = StdLibDefault.AnyType.resolvedDefinitionOrNull
        // an alternative of a union that can be compared: it resolves, or is a type parameter
        fun comparable(alt: TypeInstance) = alt is TypeParameterReference || null != alt.resolvedDefinitionOrNull
        return when {
            // S-Any: every type conforms to Any and Any?, except that a type parameter conforms only to Any? (DP2a: it may be instantiated with a
            // nullable type, as in Kotlin, whose default bound is Any?), and a union goes through S-UnionL, alternative by alternative (DP9)
            null != otherDef && otherDef == anyDef -> when {
                this is TypeParameterReference -> other.isNullable
                else -> when (val thisDef = this.resolvedDefinitionOrNull) {
                    is UnionType -> thisDef.alternatives.all { alt ->
                        val a = if (this.isNullable) alt.nullable() else alt
                        comparable(alt).not() || a.conformsTo(other, assumed)
                    }

                    else -> true
                }
            }
            // S-UnionR for a type parameter (A32): a type parameter conforms to a union that contains it
            this is TypeParameterReference && otherDef is UnionType -> otherDef.alternatives.any { alt ->
                val a = if (other.isNullable) alt.nullable() else alt
                comparable(alt) && this.conformsTo(a, assumed)
            }
            // a type parameter conforms only to itself (and Any, above)
            this is TypeParameterReference -> other is TypeParameterReference && this.context == other.context && this.typeParameterName == other.typeParameterName
            other is TypeParameterReference -> {
                // a union conforms to a type parameter if all its alternatives do (S-UnionL)
                val thisDef = this.resolvedDefinitionOrNull
                thisDef is UnionType && thisDef.alternatives.isNotEmpty() && thisDef.alternatives.all { alt ->
                    val a = if (this.isNullable) alt.nullable() else alt
                    comparable(alt) && a.conformsTo(other, assumed)
                }
            }

            else -> {
                val thisDef = this.resolvedDefinitionOrNull
                when {
                    // an unresolvable type (e.g. from an incomplete types definition) conforms to nothing (other than Any, above)
                    null == thisDef || null == otherDef -> false
                    // S-App on a union: the same union (reflexive, also when an alternative does not resolve)
                    thisDef is UnionType && thisDef == otherDef -> true
                    // S-UnionL: each alternative, with this nullability, conforms
                    thisDef is UnionType -> thisDef.alternatives.isNotEmpty() && thisDef.alternatives.all { alt ->
                        val a = if (this.isNullable) alt.nullable() else alt
                        comparable(alt) && a.conformsTo(other, assumed)
                    }
                    // S-UnionR: conforms to one alternative, with the union's nullability
                    otherDef is UnionType -> otherDef.alternatives.any { alt ->
                        val a = if (other.isNullable) alt.nullable() else alt
                        comparable(alt) && this.conformsTo(a, assumed)
                    }
                    // S-Tuple: the same field names and 'ref' marks (DP22a), each field type conforms; a 'cmp' mark is ownership only, not part of the type (DP40a)
                    this is TupleTypeInstance || other is TupleTypeInstance -> {
                        if (this !is TupleTypeInstance || other !is TupleTypeInstance) return false
                        val otherFields = other.typeArguments.associateBy { it.name }
                        fun marks(a: TypeArgumentNamed) = a.characteristics.filter { it == PropertyCharacteristic.REFERENCE }.toSet()
                        this.typeArguments.size == otherFields.size && this.typeArguments.all { f ->
                            otherFields[f.name]?.let { o -> marks(f) == marks(o) && f.type.conformsTo(o.type, assumed) } ?: false
                        }
                    }
                    // S-App/S-Sup: this seen as the definition of other, then the type arguments compared
                    else -> {
                        // performance: the definitions must conform before the supertype with its type arguments is computed
                        if (thisDef !== otherDef && thisDef.conformsTo(otherDef).not()) return false
                        // A32: every path to the supertype is tried, the type arguments may differ on each path
                        val views = this.asSupertypes(otherDef)
                        val invariant by lazy { otherDef.invariantTypeParameterNames() }
                        views.any { view ->
                            when {
                                view.typeArguments.size != other.typeArguments.size -> false
                                else -> {
                                    // variance (Def. Variance, A4): covariant, or both ways for an invariant type parameter
                                    view.typeArguments.indices.all { i ->
                                        val v = view.typeArguments[i].type
                                        val o = other.typeArguments[i].type
                                        v.conformsTo(o, assumed) && (otherDef.typeParameters.getOrNull(i)?.name !in invariant || o.conformsTo(v, assumed))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * this type seen as its (direct or indirect) supertype 'target', with the type arguments of this type applied, once for each distinct path (A32);
     * a supertype cycle (an error W1, reported by the types semantic analyser) is not followed round
     */
    internal fun asSupertypes(target: TypeDefinition): Set<TypeInstance> {
        val result = LinkedHashSet<TypeInstance>()
        // performance: each distinct (supertype) instance is searched once, so diamonds of supertypes are not followed once per path;
        // for a target without type parameters one view is enough
        val seen = mutableSetOf<TypeInstance>()
        fun search(ti: TypeInstanceAbstract): Boolean {
            val def = ti.resolvedDefinitionOrNull ?: return false
            if (def == target) {
                result.add(ti)
                return target.typeParameters.isEmpty()
            }
            if (seen.add(ti).not()) return false
            val typeArgMap = ti.createTypeArgMap()
            for (st in def.supertypes) {
                val resolved = st.resolved(typeArgMap) as? TypeInstanceAbstract ?: continue
                if (search(resolved)) return true
            }
            return false
        }
        search(this)
        return result
    }

    /** the join used by all agl DSLs: the normalised union, see [UnionTypes.join] */
    override fun join(other: TypeInstance): TypeInstance = UnionTypes.join(this.namespace, this, other)

    abstract override fun hashCode(): Int

    abstract override fun equals(other: Any?): Boolean

    override fun toString(): String {
        val args = when {
            typeArguments.isEmpty() -> ""
            else -> "<${typeArguments.joinToString { it.toString() }}>"
        }
        val n = when (isNullable) {
            true -> "?"
            else -> ""
        }
        return "${typeName}$args$n"
    }

    protected open fun createTypeArgMap(): Map<TypeParameter, TypeInstance> {
        val typeArgMap = mutableMapOf<TypeParameter, TypeInstance>()
        resolvedDefinitionOrNull?.typeParameters?.forEachIndexed { index, it ->
            val tp = it
            // maybe the type arg has not been explicitly provided, in which case provide AnyType
            val ta = this.typeArguments.getOrNull(index) ?: StdLibDefault.AnyType.asTypeArgument
            typeArgMap[tp] = when (ta) {
                is TypeArgument -> ta.type
                else -> error("Unsupported")
            }
        }
        return typeArgMap
    }
}

class TypeParameterReference(
    val context: TypeDefinition,
    val typeParameterName: SimpleName,
    override val isNullable: Boolean = false
) : TypeInstanceAbstract(), TypeInstance {

    override val namespace: TypesNamespace get() = context.namespace

    override val qualifiedTypeName: QualifiedName get() = context.qualifiedName.append(typeParameterName)

    override val typeName: SimpleName get() = typeParameterName

    override val typeArguments: List<TypeArgument> = mutableListOf() //mutableListOf for serialisation

    // a type parameter has no definition: it is none of these
    override val isNothing: Boolean get() = false
    override val isPrimitive: Boolean get() = false
    override val isCollection: Boolean get() = false

    override val resolvedDefinitionOrNull: TypeDefinition? = null

    override val resolvedDefinition: TypeDefinition get() = error("TypeParameterReference does not have a declaration")

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = if (isNullable) "${typeParameterName.value}?" else typeParameterName.value

    // 'E?' resolved with E = T gives T?
    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance =
        context.typeParameters.firstOrNull { it.name == typeParameterName }
            ?.let { resolvingTypeArguments[it] }
            ?.let { if (isNullable) it.nullable() else it }
            ?: error("Cannot resolve TypeArgument named '$typeParameterName' in context of '${context.qualifiedName}'")

    // there is no definition to create a type from
    override fun notNullable(): TypeInstance = if (isNullable) TypeParameterReference(context, typeParameterName, false) else this
    override fun nullable(): TypeInstance = if (isNullable) this else TypeParameterReference(context, typeParameterName, true)

    override fun possiblyQualifiedNameInContext(context: TypesNamespace): PossiblyQualifiedName = typeParameterName

    override fun findInOrCloneTo(other: TypesDomain): TypeInstance {
        return TypeParameterReference(
            this.context.findInOrCloneTo(other),
            this.typeParameterName,
            this.isNullable
        )
    }

    override fun hashCode(): Int = listOf(context, typeParameterName, isNullable).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is TypeParameterReference -> false
        this.context != other.context -> false
        this.typeParameterName != other.typeParameterName -> false
        this.isNullable != other.isNullable -> false
        else -> true
    }

    override fun toString(): String = signature(null, 0)
}

data class TypeArgumentSimple(
    override val type: TypeInstance
) : TypeArgument {
    override fun conformsTo(other: TypeArgument): Boolean {
        return this.type.conformsTo(other.type)
    }

    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance {
        return type.resolved(resolvingTypeArguments)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String {
        return type.signature(context, currentDepth)
    }

    override fun findInOrCloneTo(other: TypesDomain): TypeArgument {
        val clonedType = type.findInOrCloneTo(other)
        // val clonedTargs = this.type.typeArguments.map { it.cloneTo(other) }
        //val clonedTi = clonedDecl.type(clonedTargs, this.type.isNullable)
        return TypeArgumentSimple(clonedType)
    }

    override fun toString(): String = signature(null, 0)
}

/**
 * TP20/21: a type is written with its simple name in [context] only if that name finds it there: qualified when an owned type,
 * or a type of another import, hides it (e.g. std String vs an imported 'String' type).
 * Compared by qualified name, not identity, and an import that is not resolved (e.g. a deserialised domain) hides nothing,
 * so a type made again with the same name (e.g. a deserialised copy of std) is still written with its simple name.
 */
internal fun TypeDefinition.isFoundBySimpleNameIn(context: TypesNamespace): Boolean =
    context.isImported(this.namespace.qualifiedName)
            && (context.findVisibleTypeByPossiblyQualifiedNameOrNull(this.name)?.let { it.qualifiedName == this.qualifiedName } ?: true)

class TypeInstanceSimple(
    val contextQualifiedTypeName: QualifiedName?, //TODO: not really needed i think
    override val namespace: TypesNamespace,
    val qualifiedOrImportedTypeName: PossiblyQualifiedName,
    override val typeArguments: List<TypeArgument>,
    override val isNullable: Boolean
) : TypeInstanceAbstract() {

    companion object {
        fun combineTypeArgMap(first: Map<TypeParameter, TypeInstance>, second: Map<TypeParameter, TypeInstance>): Map<TypeParameter, TypeInstance> {
            val result = second.toMutableMap() //clone it
            first.forEach { (k, v) ->
                when {
                    result.containsKey(k) -> Unit // overriden by second
                    v is TypeParameterReference -> when {
                        result.any { it.key.name == v.typeParameterName } -> result[k] = result[TypeParameterSimple(v.typeParameterName)]!!
                    }

                    else -> result[k] = v
                }
            }
            return result
        }
    }

    val context: TypeDefinition? get() = contextQualifiedTypeName?.let { namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(it) }

    /** true if this names (by simple name) a type parameter of the type it is used in, e.g. 'T' in 'data A<T> { var t: T }' */
    val namesTypeParameterOfContext: Boolean
        get() = (qualifiedOrImportedTypeName as? SimpleName)?.let { n -> context?.typeParameters?.any { it.name == n } } ?: false

    val qualifiedNameOrNull
        get() = resolvedDefinitionOrNull?.qualifiedName
            ?: when (qualifiedOrImportedTypeName) {
                is QualifiedName -> qualifiedOrImportedTypeName
                is SimpleName -> context?.namespace?.qualifiedName?.append(qualifiedOrImportedTypeName)
                    ?: namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(qualifiedOrImportedTypeName)?.qualifiedName
            }

    val qualifiedNameOrSimpleName get() = qualifiedNameOrNull ?: qualifiedOrImportedTypeName

    override val typeName: SimpleName
        get() = resolvedDefinitionOrNull?.name
            ?: qualifiedOrImportedTypeName.simpleName

    override val qualifiedTypeName: QualifiedName
        get() = qualifiedNameOrNull
            ?: error("Cannot construct a Qualified name for '$qualifiedOrImportedTypeName' in context of '$contextQualifiedTypeName'")

    override val isNothing: Boolean get() = StdLibDefault.NothingType.resolvedDefinition == resolvedDefinition
    override val isPrimitive: Boolean get() = resolvedDefinition is PrimitiveType
    override val isCollection: Boolean get() = resolvedDefinition is CollectionType

    override val resolvedDefinitionOrNull: TypeDefinition? get() = namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(qualifiedOrImportedTypeName)

    override val resolvedDefinition: TypeDefinition
        get() = resolvedDefinitionOrNull
            ?: error("Cannot resolve TypeDefinition '$qualifiedOrImportedTypeName', not found in namespace '${namespace.qualifiedName}'. Is an import needed?")

    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance {
        //val selfAsTypeParameter = TypeParameterSimple(this.qualifiedOrImportedTypeName)
        //val selfResolved = resolvingTypeArguments[selfAsTypeParameter]
        return when {
            // selfResolved != null -> selfResolved
            else -> {
                val thisTypeArgMap = combineTypeArgMap(createTypeArgMap(), resolvingTypeArguments)
                val resolvedTypeArgs = this.typeArguments.map {
                    val ti = it.resolved(thisTypeArgMap)// + resolvingTypeArguments)
                    TypeArgumentSimple(ti)
                }
                TypeInstanceSimple(contextQualifiedTypeName, this.namespace, this.qualifiedOrImportedTypeName, resolvedTypeArgs, this.isNullable)
            }
        }
    }

    override fun possiblyQualifiedNameInContext(context: TypesNamespace): PossiblyQualifiedName = when {
        this.resolvedDefinition.namespace == context -> this.typeName
        else -> this.qualifiedTypeName
    }

    override fun findInOrCloneTo(other: TypesDomain): TypeInstance {
        return TypeInstanceSimple(
            this.contextQualifiedTypeName,
            this.namespace.findInOrCloneTo(other),
            this.qualifiedOrImportedTypeName,
            this.typeArguments.map { it.findInOrCloneTo(other) },
            this.isNullable
        )
    }

    override fun hashCode(): Int = listOf(qualifiedOrImportedTypeName, typeArguments, isNullable).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is TypeInstanceSimple -> false
        this.isNullable != other.isNullable -> false
        this.typeArguments != other.typeArguments -> false
        else -> when {
            null == this.contextQualifiedTypeName || null == other.contextQualifiedTypeName -> this.qualifiedOrImportedTypeName == other.qualifiedOrImportedTypeName
            this.contextQualifiedTypeName == other.contextQualifiedTypeName && this.qualifiedOrImportedTypeName == other.qualifiedOrImportedTypeName -> true
            else -> this.qualifiedNameOrSimpleName == other.qualifiedNameOrSimpleName
        }
    }
}

class TupleTypeInstanceSimple(
    override val namespace: TypesNamespace,
    override val typeArguments: List<TypeArgumentNamed>,
    override val isNullable: Boolean
) : TypeInstanceAbstract(), TupleTypeInstance {

    override val typeName: SimpleName get() = resolvedDefinition.name
    override val qualifiedTypeName: QualifiedName get() = resolvedDefinition.qualifiedName
    override val isNothing: Boolean get() = false
    override val isPrimitive: Boolean get() = false
    override val isCollection: Boolean get() = false
    override val resolvedDefinitionOrNull: TypeDefinition get() = resolvedDefinition
    override val resolvedDefinition: TypeDefinition = StdLibDefault.TupleType

    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance {
        val thisTypeArgMap = createTypeArgMap()
        val resolvedTypeArgs = this.typeArguments.map {
            val ti = it.resolved(thisTypeArgMap + resolvingTypeArguments)
            TypeArgumentNamedSimple(it.name, ti, it.characteristics)
        }
        return TupleTypeInstanceSimple(this.namespace, resolvedTypeArgs, this.isNullable)
    }

    override fun createTypeArgMap(): Map<TypeParameter, TypeInstance> = emptyMap()

    override fun possiblyQualifiedNameInContext(context: TypesNamespace): PossiblyQualifiedName = when {
        this.resolvedDefinition.namespace == context -> this.typeName
        else -> this.qualifiedTypeName
    }

    override fun findInOrCloneTo(other: TypesDomain): TypeInstance {
        return TupleTypeInstanceSimple(
            this.namespace.findInOrCloneTo(other),
            this.typeArguments.map { it.findInOrCloneTo(other) },
            this.isNullable
        )
    }

    // a tuple type equals another if they have the same (name, type) type arguments, in any order
    private val typeArgumentSet get() = typeArguments.map { Triple(it.name, it.type, it.characteristics) }.toSet()
    override fun hashCode(): Int = listOf(resolvedDefinition, typeArgumentSet, isNullable).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is TupleTypeInstanceSimple -> false
        this.isNullable != other.isNullable -> false
        this.typeArgumentSet != other.typeArgumentSet -> false
        else -> true
    }

    override fun toString(): String {
        val args = typeArguments.joinToString(separator = ", ") { "${it.name}: ${it.type.signature(null, 0)}" }
        return "${typeName}<$args>"
    }
}

/**
 * Union types are structural (design 'union types across agl DSLs', David 26 Dec 2026):
 * a union type is identified by its alternatives, in any order, as tuple types are; a named union ('union N = A | B') is only a name for its union type.
 * Every union is normalised (UN3), until nothing changes:
 *  1. nested and named unions are flattened: A | (B | C) = A | B | C
 *  2. every '?' and every Nothing alternative becomes one '?' on the whole union: A | B? = (A | B)?, A | Nothing = A?
 *  3. an alternative that conforms to another is dropped (also duplicates; Any absorbs everything)
 *  4. collections of the same kind are not merged: List<A> | List<B> stays as it is
 *  5. a single alternative is that type: A | A? = A?
 *  6. the order does not matter for equality; asString prints the alternatives in a fixed order (by their signature)
 * There is no choice-supertype rule (UN2): A | B | C does not become X because A, B and C are exactly the subtypes of X.
 */
/**
 * The marks of tuple fields (DP15 C2, DP22a, David 28 Dec 2026): a field may be marked 'ref' ('(ref a: Item, n: Integer)', a field that holds references).
 * A mark belongs to a declared property type and is used up when the property is read: [erase] removes the marks exactly where a read dereferences
 * (tuple fields, under collections, in union alternatives); marks inside the arguments of other named types stay.
 */
object TupleMarks {

    private val MARKS = setOf(PropertyCharacteristic.REFERENCE, PropertyCharacteristic.COMPOSITE)

    /** true if the field is marked 'ref' */
    fun isReferenceField(f: TypeArgumentNamed): Boolean = f.characteristics.contains(PropertyCharacteristic.REFERENCE)

    /** [t] with the marks of tuple fields erased where a read dereferences, after [atReferredField] is applied to the type of each field marked 'ref' */
    fun erase(t: TypeInstance, atReferredField: (TypeInstance) -> TypeInstance = { it }): TypeInstance =
        if (hasMarks(t)) erase(t, atReferredField, mutableSetOf()) else t

    // a named union is entered once (it may be recursive through a tuple field or a type argument), a second time it is left as it is
    private fun erase(t: TypeInstance, atReferredField: (TypeInstance) -> TypeInstance, visited: MutableSet<TypeDefinition>): TypeInstance {
        val def = t.resolvedDefinitionOrNull ?: return t
        if (def is UnionType && def !is UnionTypeAnonymous && visited.add(def).not()) return t
        return when {
            t is TupleTypeInstance -> TupleTypeInstanceSimple(
                t.namespace,
                t.typeArguments.map { f ->
                    val ft = if (isReferenceField(f)) atReferredField(f.type) else f.type
                    TypeArgumentNamedSimple(f.name, erase(ft, atReferredField, visited), f.characteristics - MARKS)
                },
                t.isNullable
            )

            def is UnionType -> {
                val (alts, nullable) = UnionTypes.normalise(listOf(t))
                val erased = alts.map { erase(it, atReferredField, visited) }
                if (erased == alts) t else UnionTypes.unionOf(t.namespace, erased).let { UnionTypes.withNullability(it, nullable || it.isNullable) }
            }

            def is CollectionType && t.typeArguments.isNotEmpty() -> {
                val args = t.typeArguments.map { erase(it.type, atReferredField, visited) }
                if (args == t.typeArguments.map { it.type }) t else def.type(args.map { it.asTypeArgument }, t.isNullable)
            }

            else -> t
        }
    }

    /** true if [t] has a marked tuple field where a read dereferences */
    fun hasMarks(t: TypeInstance): Boolean = hasMarks(t, mutableSetOf())

    private fun hasMarks(t: TypeInstance, visited: MutableSet<TypeDefinition>): Boolean {
        val def = t.resolvedDefinitionOrNull ?: return false
        return when {
            t is TupleTypeInstance -> t.typeArguments.any { f -> f.characteristics.any { it in MARKS } || hasMarks(f.type, visited) }
            def is UnionType -> when {
                def !is UnionTypeAnonymous && visited.add(def).not() -> false
                t is UnionTypeInstance -> t.writtenAlternatives.any { hasMarks(it, visited) }
                else -> def.alternatives.any { hasMarks(it, visited) }
            }
            def is CollectionType -> t.typeArguments.any { hasMarks(it.type, visited) }
            else -> false
        }
    }
}

object UnionTypes {

    /** the union of [types] (normalised): one type if one alternative remains; if none, Bottom, or Nothing (= Bottom?) if any type is nullable (C7e) */
    fun unionOf(namespace: TypesNamespace, types: List<TypeInstance>): TypeInstance {
        val (alts, nullable) = normalise(types)
        return when (alts.size) {
            0 -> if (nullable) StdLibDefault.NothingType.nullable() else StdLibDefault.BottomType
            1 -> withNullability(alts[0], nullable)
            else -> UnionTypeInstance(namespace, alts, nullable)
        }
    }

    /** the normalised alternatives of the union of [types] (none nullable, in the fixed order), and whether the union is nullable */
    fun normalise(types: List<TypeInstance>): Pair<List<TypeInstance>, Boolean> {
        var nullable = false
        val flat = mutableListOf<TypeInstance>()
        val visited = mutableSetOf<TypeDefinition>()
        fun flatten(t: TypeInstance) {
            if (t.isNullable) nullable = true
            when {
                t is UnionTypeInstance -> t.writtenAlternatives.forEach { flatten(it) }
                // Bottom is removed (the identity of the join), Nothing (= Bottom?) leaves only its '?'
                t.bottomKind != BottomKind.NONE -> if (t.bottomKind == BottomKind.NULLABLE) nullable = true
                else -> {
                    val def = t.resolvedDefinitionOrNull
                    when {
                        // a named union (without type arguments, type parameters on unions are issue #71) counts as its alternatives
                        def is UnionType && t.typeArguments.isEmpty() -> if (visited.add(def)) def.alternatives.forEach { flatten(it) }
                        else -> withNullability(t, false).let { nn -> if (flat.none { it == nn }) flat.add(nn) }
                    }
                }
            }
        }
        types.forEach { flatten(it) }
        // drop an alternative that conforms to another; of two that conform to each other the first is kept;
        // the alternatives are compared at the nullability of the whole union (DP9, A10): (T | Any)? is Any?, while T | Any stays as it is (DP2a)
        val cmp = flat.map { withNullability(it, nullable) }
        val kept = flat.filterIndexed { i, _ ->
            flat.indices.none { j ->
                j != i && conforms(cmp[i], cmp[j]) && (conforms(cmp[j], cmp[i]).not() || j < i)
            }
        }
        return Pair(kept.sortedBy { sortKey(it) }, nullable)
    }

    /**
     * the fixed order of alternatives: by type name, then by signature (e.g. tuple types, type arguments);
     * it does not depend on whether a type resolves (a types definition processed on its own may not see std)
     */
    private fun sortKey(t: TypeInstance): String = "${t.typeName.value} ${t.signature(null, 0)}"

    private fun conforms(a: TypeInstance, b: TypeInstance): Boolean =
        // an alternative that does not resolve (e.g. while types are still being built) is kept
        (a is TypeParameterReference || null != a.resolvedDefinitionOrNull) && (b is TypeParameterReference || null != b.resolvedDefinitionOrNull) && a.conformsTo(b)

    /** [t] with the given nullability, also when its definition does not resolve (yet) */
    fun withNullability(t: TypeInstance, nullable: Boolean): TypeInstance = when {
        t.isNullable == nullable -> t
        t is TypeInstanceSimple -> TypeInstanceSimple(t.contextQualifiedTypeName, t.namespace, t.qualifiedOrImportedTypeName, t.typeArguments, nullable)
        t is TupleTypeInstanceSimple -> TupleTypeInstanceSimple(t.namespace, t.typeArguments, nullable)
        nullable -> t.nullable()
        else -> t.notNullable()
    }

    /** the join of two types, the n-ary join [joinOf] of the set {a, b} */
    fun join(namespace: TypesNamespace, a: TypeInstance, b: TypeInstance): TypeInstance = joinOf(namespace, listOf(a, b))

    /**
     * The join used by all agl DSLs (Def. Join, n-ary and order free; UN3/UN4, C4a as changed by DP1a, David 28 Dec 2026):
     * the normalised union ([unionOf]) of the set [types]. Collections are NOT merged (DP1a): List<A> and List<B> give List<A> | List<B>;
     * merging did not terminate for recursive unions (union P = List<P> | Integer, union Q = List<Q> | String) and was not associative.
     * Index, operators and method calls on a union receiver are typed alternative by alternative instead (see the expression type resolver).
     * The join of no types is Bottom, its identity (C7e).
     */
    fun joinOf(namespace: TypesNamespace, types: List<TypeInstance>): TypeInstance {
        if (types.size == 1) return types[0]
        if (types.size == 2 && types[0] == types[1]) return types[0] // performance
        return unionOf(namespace, types)
    }
}

/**
 * A union type written or computed without a name, e.g. 'A | B' in a type position or the join of two types (see [UnionTypes]).
 * [writtenAlternatives] are as given; the alternatives are normalised when used, since a written alternative may not resolve until all types exist.
 */
class UnionTypeInstance(
    override val namespace: TypesNamespace,
    val writtenAlternatives: List<TypeInstance>,
    val writtenNullable: Boolean
) : TypeInstanceAbstract() {

    /** nullable if written so, or if an alternative is nullable or Nothing (normalisation step 2) */
    override val isNullable: Boolean get() = writtenNullable || UnionTypes.normalise(writtenAlternatives).second

    /** the normalised alternatives (none nullable), in the fixed order */
    val alternatives: List<TypeInstance> get() = UnionTypes.normalise(writtenAlternatives).first

    override val typeArguments: List<TypeArgument> get() = emptyList()
    override val typeName: SimpleName get() = UnionTypeAnonymous.NAME
    override val qualifiedTypeName: QualifiedName get() = namespace.qualifiedName.append(UnionTypeAnonymous.NAME)
    override val isNothing: Boolean get() = false
    override val isPrimitive: Boolean get() = false
    override val isCollection: Boolean get() = false

    override val resolvedDefinitionOrNull: TypeDefinition get() = UnionTypeAnonymous(namespace, alternatives)
    override val resolvedDefinition: TypeDefinition get() = resolvedDefinitionOrNull

    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance =
        UnionTypes.unionOf(namespace, writtenAlternatives.map { it.resolved(resolvingTypeArguments) }).let { UnionTypes.withNullability(it, it.isNullable || writtenNullable) }

    override fun notNullable(): TypeInstance = UnionTypeInstance(namespace, alternatives, false)
    override fun nullable(): TypeInstance = UnionTypeInstance(namespace, writtenAlternatives, true)

    /** 'A | B', or '(A | B)?' when nullable (UN agreed: asString prints the group) */
    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        currentDepth >= TypeDefinitionSimpleAbstract.maxDepth -> "..."
        else -> {
            val alts = alternatives.joinToString(separator = " | ") { it.signature(context, currentDepth + 1) }
            if (isNullable) "($alts)?" else alts
        }
    }

    override fun possiblyQualifiedNameInContext(context: TypesNamespace): Any = signature(context, 0)

    override fun findInOrCloneTo(other: TypesDomain): TypeInstance =
        UnionTypeInstance(namespace.findInOrCloneTo(other), writtenAlternatives.map { it.findInOrCloneTo(other) }, writtenNullable)

    // structural: the same (normalised) alternatives, in any order
    override fun hashCode(): Int = UnionTypeAnonymous.NAME.hashCode() // the alternatives may resolve (and normalise) later
    override fun equals(other: Any?): Boolean = when {
        other !is UnionTypeInstance -> false
        this.isNullable != other.isNullable -> false
        else -> this.alternatives.toSet() == other.alternatives.toSet()
    }

    override fun toString(): String = signature(null, 0)
}

/**
 * The definition of a [UnionTypeInstance]: not owned by (added to) its namespace, compared by its alternatives.
 */
class UnionTypeAnonymous(
    override val namespace: TypesNamespace,
    override val alternatives: List<TypeInstance>
) : TypeDefinitionSimpleAbstract(), UnionType {

    companion object {
        val NAME = SimpleName("\$Union")
    }

    override val name: SimpleName get() = NAME

    override fun addAlternative(value: TypeInstance) = error("The alternatives of an unnamed union type cannot be changed")
    override fun replaceAlternative(index: Int, value: TypeInstance) = error("The alternatives of an unnamed union type cannot be changed")
    override fun setAlternatives(value: List<TypeInstance>) = error("The alternatives of an unnamed union type cannot be changed")

    override fun type(typeArguments: List<TypeArgument>, isNullable: Boolean): TypeInstance = UnionTypeInstance(namespace, alternatives, isNullable)

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = alternatives.joinToString(separator = " | ") { it.signature(context, currentDepth + 1) }

    override fun conformsTo(other: TypeDefinition): Boolean = when {
        this === other -> true
        other == StdLibDefault.NothingType.resolvedDefinition -> false
        other == StdLibDefault.AnyType.resolvedDefinition -> true
        alternatives.isEmpty() -> false
        else -> alternatives.all { alt -> alt.resolvedDefinitionOrNull?.conformsTo(other) ?: false }
    }

    override fun findInOrCloneTo(other: TypesDomain): UnionType = UnionTypeAnonymous(namespace.findInOrCloneTo(other), alternatives.map { it.findInOrCloneTo(other) })

    override fun asStringInContext(context: TypesNamespace): String = signature(context, 0)

    override fun hashCode(): Int = NAME.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is UnionTypeAnonymous -> false
        else -> this.alternatives.toSet() == other.alternatives.toSet()
    }

    override fun toString(): String = signature(null, 0)
}

/*
class UnnamedSupertypeTypeInstance(
    override val namespace: TypeNamespace,
    override val declaration: UnionType,
    override val typeArguments: List<TypeArgument>,
    override val isNullable: Boolean
) : TypeInstanceAbstract() {

    override val typeName: SimpleName get() = UnionType.NAME.last
    override val qualifiedTypeName: QualifiedName get() = UnionType.NAME

    override val declarationOrNull: TypeDefinition get() = declaration

    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance {
        val thisTypeArgMap = createTypeArgMap()
        val resolvedTypeArgs = this.typeArguments.map {
            val ti = it.resolved(thisTypeArgMap + resolvingTypeArguments)
            TypeArgumentSimple(ti)
        }
        return UnnamedSupertypeTypeInstance(this.namespace, this.declaration, resolvedTypeArgs, this.isNullable)
    }

    override fun possiblyQualifiedNameInContext(context: TypeNamespace): PossiblyQualifiedName = when {
        this.declaration.namespace == context -> this.typeName
        else -> this.qualifiedTypeName
    }

    override fun cloneTo(other: TypeModel): TypeInstance {
        return UnnamedSupertypeTypeInstance(
            this.namespace.cloneTo(other),
            this.declaration.cloneTo(other),
            typeArguments.map { it.cloneTo(other) },
            this.isNullable
        )
    }

    override fun hashCode(): Int = listOf(declaration, typeArguments, isNullable).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is TypeInstanceSimple -> false
        this.declaration != other.declaration -> false
        this.isNullable != other.isNullable -> false
        this.typeArguments != other.typeArguments -> false
        else -> true
    }
}*/

class TypesAssociationSimple(
    override val namespace: TypesNamespace,
    override val end: List<AssociationEnd>,
    override val property: List<PropertyDeclaration>,
    override val ownedProperty: List<PropertyDeclaration>
) : TypesAssociation

class TypesNamespaceSimple(
    override val qualifiedName: QualifiedName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    import: List<Import> = emptyList()
) : TypesNamespaceAbstract(options, import) {

    override fun findInOrCloneTo(other: TypesDomain): TypesNamespace {
        return other.findNamespaceOrNull(this.qualifiedName)
            ?: run {
                TypesNamespaceSimple(
                    this.qualifiedName,
                    this.options.clone(other.options),
                    this.import
                ).also { other.addNamespace(it) }
            }
    }

}

abstract class TypesNamespaceAbstract(
    options: OptionHolder,
    import: List<Import>
) : TypesNamespace, NamespaceAbstract<TypeDefinition>(options, import) {

    private var _nextUnnamedSuperTypeTypeId = 0
    private val _unnamedSuperTypes = hashMapOf<List<TypeInstance>, UnionType>()

    private var _nextTupleTypeTypeId = 0

    // qualified namespace name -> TypeNamespace
    //private val _requiredNamespaces = mutableMapOf<QualifiedName, TypeNamespace?>()

    override val import: List<Import> = import.toMutableList()

    override val ownedTypes: Collection<TypeDefinition> get() = definition

    val ownedUnnamedSupertypeType = mutableListOf<UnionType>()

    val ownedTupleTypes = mutableListOf<TupleType>()

    override val singletonType: Set<SingletonType> get() = definition.filterIsInstance<SingletonType>().toSet()
    override val primitiveType: Set<PrimitiveType> get() = definition.filterIsInstance<PrimitiveType>().toSet()
    override val valueType: Set<ValueType> get() = definition.filterIsInstance<ValueType>().toSet()
    override val enumType: Set<EnumType> get() = definition.filterIsInstance<EnumType>().toSet()
    override val collectionType: Set<CollectionType> get() = definition.filterIsInstance<CollectionType>().toSet()
    override val interfaceType: Set<InterfaceType> get() = definition.filterIsInstance<InterfaceType>().toSet()
    override val dataType: Set<DataType> get() = definition.filterIsInstance<DataType>().toSet()

    override fun isImported(qualifiedNamespaceName: QualifiedName): Boolean = import.contains(Import(qualifiedNamespaceName.value))

    /**
     * the domain this namespace was last resolved in (by resolveImports), used to find a type by its simple name
     * in the other namespaces of the domain (see findVisibleTypeByPossiblyQualifiedNameOrNull).
     * Not kept for 'std', which is shared by all domains and names only its own types.
     */
    private var _resolvedInDomain: Domain<Namespace<TypeDefinition>, TypeDefinition>? = null

    override fun resolveImports(domain: Domain<Namespace<TypeDefinition>, TypeDefinition>) {
        super.resolveImports(domain)
        if (this.qualifiedName != StdLibDefault.qualifiedName) _resolvedInDomain = domain
    }

    /*
        override fun addDefinition(decl: TypeDefinition) {
            if (ownedTypesByName.containsKey(decl.name)) {
                error("namespace '$qualifiedName' already contains a declaration named '${decl.name}', cannot add another")
            } else {
                when (decl) {
                    is TupleType -> addDefinition(decl)
                    is PrimitiveType -> addDefinition(decl)
                    is EnumType -> addDefinition(decl)
                    is UnnamedSupertypeType -> Unit
                    is StructuredType -> when (decl) {
                        is DataType -> addDefinition(decl)
                        is CollectionType -> addDefinition(decl)
                    }

                    else -> error("Cannot add declaration '$decl'")
                }
            }
        }
    */
    override fun findOwnedTypeOrNull(typeName: SimpleName): TypeDefinition? =
        findOwnedDefinitionOrNull(typeName)
    /*?: when {
        typeName.value.startsWith(TupleType.NAME.value + "-") -> {
            typeName.let {
                val idStr = typeName.value.substringAfter(TupleType.NAME.value + "-")
                val id = idStr.toInt()
                ownedTupleTypes[id]
                //?: error("Cannot find TupleType '$typeName' in namespace '$qualifiedName'")
            }
        }

        else -> null
    }
*/

    override fun findVisibleTypeByPossiblyQualifiedNameOrNull(qualifiedOrImportedTypeName: PossiblyQualifiedName): TypeDefinition? {
        return when (qualifiedOrImportedTypeName) {
            is QualifiedName -> {
                val qn = qualifiedOrImportedTypeName
                val ns = qn.front
                val tn = qn.last
                when (ns) {
                    this.qualifiedName -> findOwnedTypeOrNull(tn)
                    else -> {
                        val tns = _importedNamespaces[ns]
                        //?: error("namespace '$ns' not resolved in namespace '$qualifiedName', have you called resolveImports() on the TypeModel and does it contain the required namespace?")
                        (tns as TypesNamespace?)?.findOwnedTypeOrNull(tn)
                    }
                }
            }

            is SimpleName -> {
                // own types, then the imported namespaces in order, except that 'std' is searched last
                // (as in TypesDomain.findFirstDefinitionOrNull), so an imported language type (e.g. KerML 'Type')
                // is found before a 'std' type with the same name
                // then, as the types DSL defines it (5_Documentation/dsl/types.md), the other namespaces of the domain
                // this namespace was resolved in, with 'std' last (TypesDomain.findFirstDefinitionOrNull),
                // so that e.g. 'List' is found without 'import std', as the types semantic analyser finds it
                val tn = qualifiedOrImportedTypeName
                val (stdImports, otherImports) = import.partition { it.asQualifiedName == StdLibDefault.qualifiedName }
                findOwnedTypeOrNull(tn)
                    ?: (otherImports + stdImports).firstNotNullOfOrNull {
                        val tns = _importedNamespaces[it.asQualifiedName]
                        //    ?: error("namespace '$it' not resolved in namespace '$qualifiedName', have you called resolveImports() on the TypeModel and does it contain the required namespace?")
                        (tns as TypesNamespace?)?.findOwnedTypeOrNull(tn)
                    }
                    ?: _resolvedInDomain?.findFirstDefinitionOrNull(tn)
            }
        }
    }

    override fun findOwnedUnnamedSupertypeTypeForSubtypeOrNull(subtypes: List<TypeInstance>): UnionType? = _unnamedSuperTypes[subtypes]

    @Deprecated("No longer needed")
    override fun findOwnedTupleTypeByIdOrNull(id: Int): TupleType? = ownedTupleTypes.getOrNull(id)

    fun findOwnedSpecialTypeOrNull(typeName: SimpleName): SpecialTypeSimple? = findOwnedTypeOrNull(typeName) as SpecialTypeSimple?
    override fun findOwnedSingletonTypeOrNull(typeName: SimpleName): SingletonType? = findOwnedTypeOrNull(typeName) as SingletonType?
    override fun findOwnedPrimitiveTypeOrNull(typeName: SimpleName): PrimitiveType? = findOwnedTypeOrNull(typeName) as PrimitiveType?
    override fun findOwnedEnumTypeOrNull(typeName: SimpleName): EnumType? = findOwnedTypeOrNull(typeName) as EnumType?
    override fun findOwnedCollectionTypeOrNull(typeName: SimpleName): CollectionType? = findOwnedTypeOrNull(typeName) as CollectionType?
    override fun findOwnedValueTypeOrNull(typeName: SimpleName): ValueType? = findOwnedTypeOrNull(typeName) as ValueType?
    override fun findOwnedInterfaceTypeOrNull(typeName: SimpleName): InterfaceType? = findOwnedTypeOrNull(typeName) as InterfaceType?
    override fun findOwnedDataTypeOrNull(typeName: SimpleName): DataType? = findOwnedTypeOrNull(typeName) as DataType?
    override fun findOwnedUnionTypeOrNull(typeName: SimpleName): UnionType? = findOwnedTypeOrNull(typeName) as UnionType?

    override fun createOwnedDataTypeNamed(typeName: SimpleName): DataType = DataTypeSimple(this, typeName)

    fun findOwnedSpecialTypeOrCreate(typeName: SimpleName): SpecialTypeSimple {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            SpecialTypeSimple(this, typeName)
        } else {
            existing as SpecialTypeSimple
        }
    }

    override fun findOwnedSingletonTypeOrCreate(typeName: SimpleName): SingletonType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            SingletonTypeSimple(this, typeName)
        } else {
            existing as SingletonType
        }
    }

    override fun findOwnedPrimitiveTypeOrCreate(typeName: SimpleName): PrimitiveType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            PrimitiveTypeSimple(this, typeName)
        } else {
            existing as PrimitiveType
        }
    }

    override fun findOwnedEnumTypeOrCreate(typeName: SimpleName, literals: List<String>): EnumType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            EnumTypeSimple(this, typeName, literals)
        } else {
            existing as EnumType
        }
    }

    override fun findOwnedCollectionTypeOrCreate(typeName: SimpleName, typeParameters: List<TypeParameter>): CollectionType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            CollectionTypeSimple(this, typeName).also { collType ->
                typeParameters.forEach { collType.addTypeParameter(it) }
            }
        } else {
            existing as CollectionType
        }
    }

    override fun findOwnedValueTypeOrCreate(typeName: SimpleName): ValueType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            ValueTypeSimple(this, typeName)
        } else {
            existing as ValueType
        }
    }

    override fun findOwnedInterfaceTypeOrCreate(typeName: SimpleName): InterfaceType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            InterfaceTypeSimple(this, typeName)
        } else {
            existing as InterfaceType
        }
    }

    override fun findOwnedDataTypeOrCreate(typeName: SimpleName): DataType =
        findOwnedDataTypeOrNull(typeName) ?: createOwnedDataTypeNamed(typeName)

    override fun findOwnedUnionTypeOrCreate(typeName: SimpleName, ifCreate: (UnionType) -> Unit): UnionType {
        val existing = findOwnedTypeOrNull(typeName)
        return if (null == existing) {
            UnionTypeSimple(this, typeName).also(ifCreate)
        } else {
            existing as UnionType
        }
    }

    private val _association = mutableListOf<TypesAssociation>()
    override val association: List<TypesAssociation> get() = _association

    override fun findOwnedAssociationForEndOrCreate(ends: List<AssociationEnd>): List<PropertyDeclaration> {
        val props = mutableListOf<PropertyDeclaration>()
        val owned = mutableListOf<PropertyDeclaration>()
        for (i in ends.indices) {
            val thisEnd = ends[i]
            val thisEndType = if (null == thisEnd.collectionTypeName) {
                thisEnd.endType.type(emptyList(), thisEnd.isNullable)
            } else {
                val ti = thisEnd.endType.type(emptyList(), thisEnd.isNullable)
                val targs = listOf(ti.asTypeArgument)
                this.createTypeInstance(null, thisEnd.collectionTypeName, targs, false)
            }
            for (j in ends.indices) {
                if (i == j) {
                    continue
                } else {
                    val otherEnd = ends[j]
                    val otherEndDef = otherEnd.endType
                    if (thisEnd.ownedByAssociation) {
                        // navigation from an object is by a unique name (a subtype may redefine one)
                        val clash = otherEndDef.findOwnedPropertyOrNull(thisEnd.endName)
                            ?: (_association.flatMap { it.ownedProperty } + owned).firstOrNull { it.owner == otherEndDef && it.name == thisEnd.endName }
                        check(null == clash) {
                            "Association end '${thisEnd.endName.value}' clashes with an existing property or association end of the same name on '${otherEndDef.qualifiedName.value}'"
                        }
                    }
                    val pd = when {
                        thisEnd.ownedByAssociation -> PropertyDeclarationStored(otherEndDef, thisEnd.endName, thisEndType, thisEnd.characteristics + PropertyCharacteristic.STORED)
                            .also { owned.add(it) }
                        else -> otherEndDef.appendPropertyStored(thisEnd.endName, thisEndType, thisEnd.characteristics)
                    }
                    thisEnd.byEvaluation?.let { (pd as PropertyDeclarationAbstract).accessor = it.invoke(pd) }
                    thisEnd.byEvaluationSuspend?.let { (pd as PropertyDeclarationAbstract).accessorSuspend = it.invoke(pd) }
                    props.add(pd)
                }
            }
        }
        props.forEach { p -> (p as PropertyDeclarationAbstract).setOpposite(props - p) }
        _association.add(TypesAssociationSimple(this, ends, props, owned))
        return props
    }

    override fun createTupleType(): TupleType {
        return StdLibDefault.TupleType
        //val td = TupleTypeSimple(this, _nextTupleTypeTypeId++)
        //ownedTupleTypes.add(td) //FIXME: don't think this is needed
        //return td
    }

    override fun createTypeInstance(
        contextQualifiedTypeName: QualifiedName?,
        qualifiedOrImportedTypeName: PossiblyQualifiedName,
        typeArguments: List<TypeArgument>,
        isNullable: Boolean
    ): TypeInstance {
        return TypeInstanceSimple(contextQualifiedTypeName, this, qualifiedOrImportedTypeName, typeArguments, isNullable)
    }

    override fun createTupleTypeInstance(typeArguments: List<TypeArgumentNamed>, nullable: Boolean): TupleTypeInstance {
        return TupleTypeInstanceSimple(this, typeArguments, nullable)
    }

    // --- Formatable ---
    override fun asString(indent: Indent, imports: List<Import>): String {
        val types = this.definition
            .sortedWith(compareBy<TypeDefinition> { it::class.simpleName }.thenBy { it.name.value })
            .joinToString(prefix = "  ", separator = "\n  ") { it.asStringInContext(this) }
        val importstr = this.import.joinToString(prefix = "  ", separator = "\n  ") { "import ${it}" }
        // the property for an end is on the type of the other end; only binary associations can be written (TODO: n-ary associations)
        val assocstr = if (this.association.isEmpty()) "" else this.association.joinToString(prefix = "\n  ", separator = "\n  ") { a ->
            a.end.joinToString(prefix = "association {\n    ", separator = "\n    ", postfix = "\n  }") { e ->
                val owned = if (e.ownedByAssociation) "owned " else ""
                val elementType = e.endType.signature(this, 0) + if (e.isNullable) "?" else ""
                val endType = e.collectionTypeName?.let { "${it.value}<$elementType>" } ?: elementType
                "end $owned${asTypesString(e.characteristics, "${e.endName.value.asTypesName()}: $endType")}"
            }
        }
        val optionStr = optionsAsString(options, Indent("", "  ").inc)
        val s = """namespace $qualifiedName
$optionStr$importstr
$types$assocstr
""".trimIndent()
        return s
    }

    // --- Any ---
    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is TypesNamespace -> false
        else -> this.qualifiedName == other.qualifiedName
    }

    override fun toString(): String = qualifiedName.value
}

class TypeParameterSimple(
    override val name: SimpleName
) : TypeParameter {

    override fun clone(): TypeParameter = TypeParameterSimple(name)

    override fun hashCode(): Int = name.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is TypeParameter -> false
        other.name != this.name -> false
        else -> true
    }

    override fun toString(): String = name.value
}

object TypeParameterMultiple : TypeParameter {
    override val name = SimpleName("...")

    override fun clone(): TypeParameter = this
}

abstract class TypeDefinitionSimpleAbstract(
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap())
) : TypeDefinition {
    companion object {
        const val maxDepth = 10
    }

    override val qualifiedName: QualifiedName get() = namespace.qualifiedName.append(name)

    override val supertypes: List<TypeInstance> = mutableListOf() //make implementation mutable for serialisation
    override val subtypes: List<TypeInstance> = mutableListOf() //make implementation mutable for serialisation

    override val typeParameters: List<TypeParameter> = mutableListOf() //make implementation mutable for serialisation

    // in the order they were added
    override val property: List<PropertyDeclaration> = mutableListOf() //make implementation mutable for serialisation
    //protected val properties = mutableListOf<PropertyDeclaration>()

    override val method = mutableListOf<MethodDefinition>()

    override val allSuperTypes: List<TypeInstance> get() = supertypes + supertypes.flatMap { it.resolvedDefinition.allSuperTypes }

    override val allProperty: List<PropertyDeclaration> get() = allPropertyByName().values.toList()

    override val allMethod: List<MethodDefinition> get() = allMethodByName().values.toList()

    // [visiting]: a supertype cycle (a static error W1, reported by the types semantic analyser) is not followed round
    internal fun allPropertyByName(visiting: MutableSet<TypeDefinition> = mutableSetOf()): Map<PropertyName, PropertyDeclaration> {
        if (visiting.add(this).not()) return emptyMap()
        val r = supertypes.fold(mapOf<PropertyName, PropertyDeclaration>()) { acc, it ->
            acc + ((it.resolvedDefinition as? TypeDefinitionSimpleAbstract)?.allPropertyByName(visiting) ?: it.resolvedDefinition.allProperty.associateBy { p -> p.name })
        } + this.property.associateBy { it.name }
        visiting.remove(this)
        return r
    }

    internal fun allMethodByName(visiting: MutableSet<TypeDefinition> = mutableSetOf()): Map<MethodName, MethodDefinition> {
        if (visiting.add(this).not()) return emptyMap()
        val r = supertypes.fold(mapOf<MethodName, MethodDefinition>()) { acc, it ->
            acc + ((it.resolvedDefinition as? TypeDefinitionSimpleAbstract)?.allMethodByName(visiting) ?: it.resolvedDefinition.allMethod.associateBy { m -> m.name })
        } + this.method.associateBy { it.name }
        visiting.remove(this)
        return r
    }

    /**
     * information about this type
     */
    override var metaInfo = mutableMapOf<String, String>()

    override var implementation: KClass<*>? = null

    override fun type(typeArguments: List<TypeArgument>, isNullable: Boolean): TypeInstance =
        namespace.createTypeInstance(this.qualifiedName, this.name, typeArguments, isNullable)

    override fun conformsTo(other: TypeDefinition): Boolean = conformsTo(other, mutableSetOf(), mutableSetOf())

    // [visiting]: the definitions searched for [other]; a supertype cycle (a static error W1) is not followed round
    // [unionsSeen]: the unions whose alternatives are being tried; an unguarded union cycle (a static error W3) is not followed round
    private fun conformsTo(other: TypeDefinition, visiting: MutableSet<TypeDefinition>, unionsSeen: MutableSet<TypeDefinition>): Boolean = when {
        other === this -> true // fast option
        // Bottom is below every type (S-Bottom, C7e); nullability is compared on the type instances
        this == StdLibDefault.BottomType.resolvedDefinition -> true
        this == StdLibDefault.NothingType.resolvedDefinition -> false
        other == StdLibDefault.NothingType.resolvedDefinition -> false
        other == StdLibDefault.AnyType.resolvedDefinition -> true
        other == this -> true
        // unresolvable alternatives/supertypes (e.g. from an incomplete types definition) are ignored
        other is UnionType -> when {
            unionsSeen.add(other).not() -> false
            else -> other.alternatives.any { alt -> alt.resolvedDefinitionOrNull?.let { this.conformsTo(it, mutableSetOf(), unionsSeen) } ?: false }
                .also { unionsSeen.remove(other) }
        }
        // a definition already searched (without success) is not searched again
        visiting.add(this).not() -> false
        else -> this.supertypes.any { st ->
            when (val sd = st.resolvedDefinitionOrNull) {
                null -> false
                is TypeDefinitionSimpleAbstract -> sd.conformsTo(other, visiting, unionsSeen)
                else -> sd.conformsTo(other)
            }
        }
    }

    override fun findOwnedPropertyOrNull(name: PropertyName): PropertyDeclaration? =
        this.property.firstOrNull { it.name == name }

    override fun findAllPropertyOrNull(name: PropertyName): PropertyDeclaration? =
        allPropertyByName()[name]

    override fun findOwnedMethodOrNull(name: MethodName): MethodDefinition? =
        this.method.firstOrNull { it.name == name }

    override fun findAllMethodOrNull(name: MethodName): MethodDefinition? =
        allMethodByName()[name]

    // --- mutable ---
    override fun addTypeParameter(name: TypeParameter) {
        check(this.typeParameters.none { it.name == name.name }) { "TypeDefinition '${this.qualifiedName}' already has a type parameter named '${name.name}'" }
        (this.typeParameters as MutableList).add(name)
    }

    override fun addSupertype_dep(qualifiedTypeName: PossiblyQualifiedName, typeArgNames: List<PossiblyQualifiedName>) {
        val targs = typeArgNames.map { namespace.createTypeInstance(this.qualifiedName, it).asTypeArgument }
        val ti = namespace.createTypeInstance(this.qualifiedName, qualifiedTypeName, targs, false)
        addSupertype(ti)
    }

    override fun addSupertype(typeInstance: TypeInstance) {
        // cannot add the reverse (typeInstance.declaration.addSubtype(this)
        // because this is a TypeDeclaration and we do not know the TypeArgs
        if (this.supertypes.contains(typeInstance)) {
            //do not add it again
        } else {
            //TODO: check if create loop of supertypes - pre namespace resolving!
            (this.supertypes as MutableList).add(typeInstance)
        }
    }

    /**
     * append a derived property, with the expression that derived it
     */
    override fun appendPropertyDerived(name: PropertyName, typeInstance: TypeInstance, description: String, expression: String, isIdentity: Boolean): PropertyDeclarationDerived {
        val prop = PropertyDeclarationDerived(this, name, typeInstance, description, expression, isIdentity)
        this.addProperty(prop)
        return prop
    }

    override fun appendPropertyPrimitive(name: PropertyName, typeInstance: TypeInstance, description: String): PropertyDeclarationPrimitive {
        val prop = PropertyDeclarationPrimitive(this, name, typeInstance, description)
        this.addProperty(prop)
        return prop
    }

    override fun appendMethodPrimitive(
        name: MethodName,
        parameters: List<ParameterDeclaration>,
        returnType: TypeInstance,
        description: String
    ): MethodDefinitionPrimitive {
        return MethodDefinitionPrimitiveSimple(this, name, parameters, returnType, description)
    }

    /**
     * append a method/function with the expression that should execute
     */
    override fun appendMethodDerived(name: MethodName, parameters: List<ParameterDeclaration>, typeInstance: TypeInstance, description: String, body: String): MethodDefinitionDerived {
        return MethodDefinitionDerivedSimple(this, name, parameters, typeInstance, description, body)
    }

    override fun asStringInContext(context: TypesNamespace): String = signature(context, 0)

    // --- Formatable ---
    override fun asString(indent: Indent, imports: List<Import>): String {
        TODO("not implemented")
    }

    // --- Any ---
    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is TypeDefinition -> false
        else -> this.qualifiedName == other.qualifiedName
    }

    override fun toString(): String = qualifiedName.value

    // --- Implementation

    protected fun findInOrCloneTo(other: TypesDomain, clone: TypeDefinitionSimpleAbstract) {
        this.supertypes.forEach { clone.addSupertype(it.findInOrCloneTo(other)) }
        this.typeParameters.forEach { clone.addTypeParameter(it.clone()) }
        this.property.forEach { it.findInOrCloneTo(other) }
        this.method.forEach { it.findInOrCloneTo(other) }
        clone.metaInfo.putAll(this.metaInfo)
    }

    fun addProperty(propertyDeclaration: PropertyDeclaration) {
        check(this.findOwnedPropertyOrNull(propertyDeclaration.name) == null) { "TypeDefinition '${this.qualifiedName}' already owns a property named '${propertyDeclaration.name}'" }
        (this.property as MutableList).add(propertyDeclaration)
        //this.property[propertyDeclaration.name] = propertyDeclaration
    }

    fun addMethod(methodDefinition: MethodDefinition) {
        check(this.findOwnedMethodOrNull(methodDefinition.name) == null) { "TypeDefinition '${this.qualifiedName}' already owns a method named '${methodDefinition.name}'" }
        this.method.add(methodDefinition)
        //this.method[methodDeclaration.name] = methodDeclaration
    }
}

class SpecialTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : TypeDefinitionSimpleAbstract(), SpecialType {

    init {
        namespace.addDefinition(this)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): SpecialTypeSimple =
        (namespace.findInOrCloneTo(other) as TypesNamespaceAbstract).findOwnedSpecialTypeOrNull(this.name)
            ?: run {
                (namespace.findInOrCloneTo(other) as TypesNamespaceAbstract).findOwnedSpecialTypeOrCreate(this.name) //FIXME: createOwnedSpecialType
                    .also { clone -> super.findInOrCloneTo(other, clone) }
            }

    override fun asStringInContext(context: TypesNamespace): String = "special ${signature(context)}"

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is SpecialTypeSimple -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class SingletonTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : TypeDefinitionSimpleAbstract(), SingletonType {

    init {
        namespace.addDefinition(this)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): SingletonType =
        namespace.findInOrCloneTo(other).findOwnedSingletonTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).findOwnedSingletonTypeOrCreate(this.name) //FIXME: createOwnedSingletonType
                    .also { clone -> super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract) }
            }

    override fun asStringInContext(context: TypesNamespace): String = "singleton ${signature(context)}"

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is SingletonType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class PrimitiveTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : TypeDefinitionSimpleAbstract(), PrimitiveType {

    init {
        namespace.addDefinition(this)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): PrimitiveType =
        namespace.findInOrCloneTo(other).findOwnedPrimitiveTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).findOwnedPrimitiveTypeOrCreate(this.name) //FIXME: create
                    .also { clone -> super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract) }
            }

    override fun asStringInContext(context: TypesNamespace): String = "primitive ${signature(context)}"

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is PrimitiveType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class EnumTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName,
    override val literals: List<String>
) : TypeDefinitionSimpleAbstract(), EnumType {

    init {
        namespace.addDefinition(this)
    }

    override val literalImplementation: Map<String, String> = mutableMapOf()

    /**
     * BT1: bind this enum type to the Kotlin enum class [implementation].
     * [literalImplementation] gives the Kotlin constant of each literal whose constant has another name (e.g. 'in' -> 'in_'),
     * every other literal is the constant of the same name.
     * An ERROR (IllegalStateException) if a key is not a literal, or, when the class is known to kotlinx reflection, a literal has no constant.
     */
    fun setImplementation(implementation: KClass<*>, literalImplementation: Map<String, String> = emptyMap()) {
        val notLiterals = literalImplementation.keys - this.literals.toSet()
        check(notLiterals.isEmpty()) { "Enum type '${qualifiedName.value}': ${notLiterals.joinToString { "'$it'" }} in the literal implementation map are not literals of it" }
        val constants = (implementation.reflect().enumValues<Nothing>() as List<*>).map { (it as Enum<*>).name }.toSet()
        if (constants.isNotEmpty()) {
            val missing = this.literals.filter { (literalImplementation[it] ?: it) !in constants }
            check(missing.isEmpty()) {
                "Enum type '${qualifiedName.value}': the Kotlin enum '${implementation.simpleName}' has no constant for ${missing.joinToString { "'$it' (${literalImplementation[it] ?: it})" }}, give it in the literal implementation map"
            }
        }
        this.implementation = implementation
        (this.literalImplementation as MutableMap).clear()
        this.literalImplementation.putAll(literalImplementation)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): EnumType =
        namespace.findInOrCloneTo(other).findOwnedEnumTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).findOwnedEnumTypeOrCreate(this.name, this.literals)
                    .also { clone ->
                        super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract)
                        (clone.literalImplementation as MutableMap).putAll(this.literalImplementation)
                    }
            }

    override fun asStringInContext(context: TypesNamespace): String = when {
        literals.isEmpty() -> "enum ${signature(context)}"
        else -> "enum ${signature(context)} { ${literals.joinToString(separator = ", ")} }"
    }

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is EnumType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class UnionTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : TypeDefinitionSimpleAbstract(), UnionType {

    override val alternatives = mutableListOf<TypeInstance>()

    init {
        namespace.addDefinition(this)
    }

    override fun addAlternative(value: TypeInstance) {
        alternatives.add(value)
    }

    override fun replaceAlternative(index: Int, value: TypeInstance) {
        alternatives[index] = value
    }

    override fun setAlternatives(value: List<TypeInstance>) {
        alternatives.clear()
        alternatives.addAll(value)
    }
    /*
    override fun type(typeArguments: List<TypeArgument>, nullable: Boolean): TypeInstance {
        return namespace.createUnnamedSupertypeTypeInstance(this, typeArguments, nullable)
    }*/

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun conformsTo(other: TypeDefinition): Boolean = when {
        this === other -> true
        other == StdLibDefault.NothingType.resolvedDefinition -> false
        other == StdLibDefault.AnyType.resolvedDefinition -> true
        // union types are structural: the same (normalised) alternatives, in any order
        other is UnionType && UnionTypes.normalise(this.alternatives) == UnionTypes.normalise(other.alternatives) -> true
        // a union conforms to a type when each of its alternatives does
        this.alternatives.isEmpty() -> false
        else -> alternativesConformTo(other, mutableSetOf())
    }

    // [seen]: an unguarded cycle of unions (a static error W3) is not followed round; an unresolvable alternative conforms to nothing
    private fun alternativesConformTo(other: TypeDefinition, seen: MutableSet<TypeDefinition>): Boolean = when {
        seen.add(this).not() -> true // greatest fixed point: the cycle adds no alternative
        else -> this.alternatives.all { alt ->
            when (val ad = alt.resolvedDefinitionOrNull) {
                null -> false
                other -> true
                is UnionTypeSimple -> ad.alternativesConformTo(other, seen)
                else -> ad.conformsTo(other)
            }
        }
    }

    override fun findInOrCloneTo(other: TypesDomain): UnionType =
        namespace.findInOrCloneTo(other).findOwnedUnionTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).findOwnedUnionTypeOrCreate(this.name) { ut ->
                    this.alternatives.forEach { ut.addAlternative(it.findInOrCloneTo(other)) }
                }.also { clone ->
                    super.findInOrCloneTo(other, clone as UnionTypeSimple)
                }
            }

    override fun asStringInContext(context: TypesNamespace): String {
        val alts = alternatives.joinToString(separator = " | ") { it.signature(context, 0) }
        return when {
            alts.length < 80 -> "union ${signature(context)} = $alts"
            else -> {
                val altsnl = alternatives.joinToString(separator = "\n    | ") { it.signature(context, 0) }
                "union ${signature(context)} =\n    ${altsnl}"
            }
        }

    }

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is UnionType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }
}

abstract class StructuredTypeSimpleAbstract : TypeDefinitionSimpleAbstract(), StructuredType {

    override fun propertiesWithCharacteristic(chr: PropertyCharacteristic): List<PropertyDeclaration> =
        property.filter { it.characteristics.contains(chr) }

    /**
     * append a stored property, after the existing ones
     */
    override fun appendPropertyStored(
        name: PropertyName, typeInstance: TypeInstance,
        characteristics: Set<PropertyCharacteristic>,
        accessor: ((self: Any) -> Any?)?,
        mutator: ((self: Any, value: Any?) -> Unit)?
    ): PropertyDeclaration {
        // a property given as DERIVED (e.g. from the builder, with an accessor) is not also STORED, 'str drv' is not valid in the types language
        val chrs = if (characteristics.contains(PropertyCharacteristic.DERIVED)) characteristics else characteristics + PropertyCharacteristic.STORED
        val pd = PropertyDeclarationStored(this, name, typeInstance, chrs)
        pd.accessor = accessor
        pd.mutator = mutator
        this.addProperty(pd)
        return pd
    }

}

class TypeArgumentNamedSimple(
    override val name: PropertyName,
    override val type: TypeInstance,
    override val characteristics: Set<PropertyCharacteristic> = emptySet()
) : TypeArgumentNamed {
    override fun conformsTo(other: TypeArgument): Boolean = when {
        // S-Tuple needs equal 'ref' marks (DP22a, David 28 Dec 2026); a 'cmp' mark is ownership only, not part of the type (DP40a, David 29 Dec 2026)
        other is TypeArgumentNamed -> this.name == other.name && this.marks == other.marks() && this.type.conformsTo(other.type)
        else -> this.type.conformsTo(other.type)
    }

    private val marks get() = this.marks()
    private fun TypeArgumentNamed.marks() = characteristics.filter { it == PropertyCharacteristic.REFERENCE }.toSet()

    override fun resolved(resolvingTypeArguments: Map<TypeParameter, TypeInstance>): TypeInstance {
        return type.resolved(resolvingTypeArguments)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String {
        val chrs = characteristics.joinToString(separator = "") { "${it.asString()} " }
        return "$chrs${name.value.asTypesName()}:${type.signature(context, currentDepth)}"
    }

    override fun findInOrCloneTo(other: TypesDomain): TypeArgumentNamed {
        return TypeArgumentNamedSimple(
            this.name,
            this.type.findInOrCloneTo(other),
            this.characteristics
        )
    }

    override fun toString(): String = "$name: ${type.signature(null, 0)}"
}

class TupleTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
    //val id: Int // must be public for serialisation
) : TypeDefinitionSimpleAbstract(), TupleType {

    override val typeParameters = listOf(TypeParameterMultiple)

    init {
        namespace.addDefinition(this)
    }

    override fun type(typeArguments: List<TypeArgument>, isNullable: Boolean): TupleTypeInstance {
        return typeTuple(typeArguments.map { it as TypeArgumentNamed }, isNullable)
    }

    override fun typeTuple(typeArguments: List<TypeArgumentNamed>, nullable: Boolean): TupleTypeInstance {
        return namespace.createTupleTypeInstance(typeArguments, nullable)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        currentDepth >= maxDepth -> "..."
        else -> "${name}<${this.property.joinToString { it.name.value + ":" + it.typeInstance.signature(context, currentDepth + 1) }}>"
    }

    override fun findInOrCloneTo(other: TypesDomain): TupleType = StdLibDefault.TupleType

    override fun conformsTo(other: TypeDefinition): Boolean = when {
        this === other -> true
        other == StdLibDefault.NothingType.resolvedDefinition -> false
        other == StdLibDefault.AnyType.resolvedDefinition -> true
        other is TupleType -> other.typeParameters.containsAll(this.typeParameters) //TODO: this should check conformance of property types! - could cause recursive loop!
        else -> false
    }

    override fun equalTo(other: TupleType): Boolean =
        this.typeParameters == other.typeParameters

    override fun asStringInContext(context: TypesNamespace): String = "tuple ${signature(context)}"

    //override fun hashCode(): Int = this.id
    //override fun equals(other: Any?): Boolean = when {
    //    other !is TupleTypeSimple -> false
    //    this.id != other.id -> false
    //    this.namespace != other.namespace -> false
    //    else -> true
    //}

    //override fun toString(): String = "${TupleType.NAME.value}-$id<${this.property.joinToString { it.name.value + ":" + it.typeInstance }}>"
}

class ValueTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : StructuredTypeSimpleAbstract(), ValueType {

    init {
        namespace.addDefinition(this)
    }

    override val constructors: List<ConstructorDefinition> = mutableListOf()

    override val valueProperty: PropertyDeclaration
        get() = when (constructors.size) {
            0 -> error("ValueType must have a constructor before its valuePropertyName can be read.")
            else -> when (constructors[0].parameters.size) {
                0 -> error("ValueType primary (first) constructor must have at least one parameter")
                1 -> this.findAllPropertyOrNull(PropertyName(constructors[0].parameters[0].name.value))
                    ?: error("There is no property with name '${constructors[0].parameters[0].name.value}' corresponding the the primary constructor argument")

                else -> error("ValueType primary (first) constructor must have only one parameter")
            }
        }

    override fun addConstructor(parameters: List<ParameterDeclaration>): ConstructorDefinition {
        val cons = ConstructorDefinitionSimple(this, parameters)
        (constructors as MutableList).add(cons)
        return cons
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): ValueType =
        this.namespace.findInOrCloneTo(other).findOwnedValueTypeOrNull(this.name)
            ?: run {
                this.namespace.findInOrCloneTo(other).findOwnedValueTypeOrCreate(this.name)
                    .also { clone ->
                        super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract)
                        this.constructors.forEach { clone.addConstructor(it.parameters.map { it.findInOrCloneTo(other) }) }
                    }
            }

    override fun asStringInContext(context: TypesNamespace): String {
        val sups = if (this.supertypes.isEmpty()) "" else " : " + this.supertypes.sortedBy { it.signature(context, 0) }.joinToString { it.signature(context, 0) }
        // a value type has one constructor, with one or more parameters (W10)
        val cargs = this.constructors.firstOrNull()?.parameters?.joinToString(separator = ", ") { constructorParameterAsString(context, it, ":") }
            ?: this.property.joinToString(separator = ", ") { asTypesString(it.characteristics, "${it.name.value.asTypesName()}:${it.typeInstance.signature(context, 0)}") }

        val props = this.property
            .joinToString(separator = "\n    ") {
                val psig = it.typeInstance.signature(context, 0)
                val cmp_ref = it.characteristics
                    .filter { setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.REFERENCE).contains(it) }
                    .joinToString(separator = " ") { ch -> ch.asString() }
                val val_var = it.characteristics
                    .filter { setOf(PropertyCharacteristic.READ_WRITE, PropertyCharacteristic.READ_ONLY).contains(it) }
                    .joinToString(separator = " ") { ch -> ch.asString() }
                val chrs = when {
                    cmp_ref.isBlank() -> val_var
                    else -> "$cmp_ref $val_var"
                }
                "$chrs ${it.name}:$psig"
            }
        // the lookup properties (W14), the only properties a value type declares besides its constructor parameters
        val cparamNames = this.constructors.firstOrNull()?.parameters?.map { it.name.value }?.toSet() ?: emptySet()
        val lookups = this.property.filter { it.isDerived && it.name.value !in cparamNames }
            .map { asTypesString(it.characteristics, "${it.name.value.asTypesName()}:${it.typeInstance.signature(context, 0)}") + it.definingExpressionAsTypesString() }
        val body = if (lookups.isEmpty()) "" else " {\n    ${lookups.joinToString(separator = "\n    ")}\n  }"
        return "value ${name.value.asTypesName()}${sups} ( $cargs )$body"
    }

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is ValueType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class InterfaceTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : StructuredTypeSimpleAbstract(), InterfaceType {

    // List rather than Set or OrderedSet because same type can appear more than once, and the 'option' index in the SPPT indicates which
    override val subtypes: MutableList<TypeInstance> = mutableListOf()

    override var isValue: Boolean = false

    init {
        namespace.addDefinition(this)
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): InterfaceType =
        namespace.findInOrCloneTo(other).findOwnedInterfaceTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).findOwnedInterfaceTypeOrCreate(this.name)
                    .also { clone ->
                        super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract)
                        clone.isValue = this.isValue
                        this.subtypes.forEach { clone.addSubtype(it.findInOrCloneTo(other)) }
                    }
            }

    override fun addSubtype(typeInstance: TypeInstance) {
        this.subtypes.add(typeInstance)
    }

    override fun asStringInContext(context: TypesNamespace): String {
        val targs = if (this.typeParameters.isEmpty()) {
            ""
        } else {
            "<" + this.typeParameters.joinToString(",") { it.name.value } + ">"
        }
        val sups = if (this.supertypes.isEmpty()) "" else " : " + this.supertypes.sortedBy { it.signature(context, 0) }.joinToString { it.signature(context, 0) }
        // properties for association ends are written in the association
        val props = this.property
            .filter { it.opposite.isEmpty() }
            .map { asTypesString(it.characteristics, "${it.name.value.asTypesName()}:${it.typeInstance.signature(context, 0)}") + it.definingExpressionAsTypesString() }
        val body = (props + methodsAsTypesString(context)).joinToString(separator = "\n    ")
        val kw = if (isValue) "value interface" else "interface"
        return "$kw ${name.value.asTypesName()}${targs}${sups} {\n    $body\n  }"
    }

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is InterfaceType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class DataTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : StructuredTypeSimpleAbstract(), DataType {

    override val constructors: List<ConstructorDefinition> = mutableListOf()
    //override var typeParameters = mutableListOf<SimpleName>()

    // List rather than Set or OrderedSet because same type can appear more than once, and the 'option' index in the SPPT indicates which
    override val subtypes: MutableList<TypeInstance> = mutableListOf()

    init {
        namespace.addDefinition(this)
    }

    override fun addConstructor(parameters: List<ParameterDeclaration>): ConstructorDefinition {
        val cons = ConstructorDefinitionSimple(this, parameters)
        (constructors as MutableList).add(cons)
        return cons
    }

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): DataType =
        namespace.findInOrCloneTo(other).findOwnedDataTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).createOwnedDataTypeNamed(this.name)
                    .also { clone ->
                        super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract)
                        this.constructors.forEach { clone.addConstructor(it.parameters.map { it.findInOrCloneTo(other) }) }
                        // must not clone the resolves subtype, as this could cause recursion
                        this.subtypes.forEach { clone.addSubtype(it.findInOrCloneTo(other)) }
                    }
            }

    @Deprecated("Create a TypeInstance and use addSubtype(TypeInstance)")
    override fun addSubtype_dep(qualifiedTypeName: PossiblyQualifiedName) {
        val ti = namespace.createTypeInstance(this.qualifiedName, qualifiedTypeName, emptyList(), false)
        this.addSubtype(ti)
    }

    override fun addSubtype(typeInstance: TypeInstance) {
        if (this.subtypes.contains(typeInstance)) {
            //do not add it twice
        } else {
            this.subtypes.add(typeInstance)
        }
    }

    override fun asStringInContext(context: TypesNamespace): String {
        val targs = if (this.typeParameters.isEmpty()) {
            ""
        } else {
            "<" + this.typeParameters.joinToString(",") { it.name.value } + ">"
        }
        val sups = if (this.supertypes.isEmpty()) "" else " : " + this.supertypes.sortedBy { it.signature(context, 0) }.joinToString { it.signature(context, 0) }
        // a parameter that sets a property is written with the property's characteristics
        val cons = this.constructors.map { c ->
            c.parameters.joinToString(prefix = "constructor(", separator = ", ", postfix = ")") { constructorParameterAsString(context, it, ": ") }
        }
        // properties set by constructor parameters are written with the parameters, properties for association ends in the association
        val setByConstructor = this.constructors.flatMap { it.parameters }.mapNotNull { it.property }.toSet()
        val props = this.property
            .filter { setByConstructor.contains(it).not() && it.opposite.isEmpty() }
            .map { asTypesString(it.characteristics, "${it.name.value.asTypesName()}: ${it.typeInstance.signature(context, 0)}") + it.definingExpressionAsTypesString() }
        val body = (cons + props + methodsAsTypesString(context)).joinToString(separator = "\n    ")
        return "data ${name.value.asTypesName()}${targs}${sups} {\n    $body\n  }"
    }

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is DataType -> false
        this.qualifiedName != other.qualifiedName -> false
        else -> true
    }

    override fun toString(): String = qualifiedName.value
}

class CollectionTypeSimple(
    override val namespace: TypesNamespace,
    override val name: SimpleName
) : StructuredTypeSimpleAbstract(), CollectionType {

    init {
        namespace.addDefinition(this)
    }

    override val isStdList: Boolean get() = this == StdLibDefault.List
    override val isStdSet: Boolean get() = this == StdLibDefault.Set
    override val isStdMap: Boolean get() = this == StdLibDefault.Map

    override fun signature(context: TypesNamespace?, currentDepth: Int): String = when {
        null == context -> qualifiedName.asTypesName()
        context == this.namespace -> name.value.asTypesName()
        // the simple name only if it finds this type: qualify when an owned type, or a type of another import, hides it (e.g. std String vs an imported 'String' type)
        isFoundBySimpleNameIn(context) -> name.value.asTypesName()
        else -> qualifiedName.asTypesName()
    }

    override fun findInOrCloneTo(other: TypesDomain): CollectionType =
        namespace.findInOrCloneTo(other).findOwnedCollectionTypeOrNull(this.name)
            ?: run {
                namespace.findInOrCloneTo(other).findOwnedCollectionTypeOrCreate(this.name, this.typeParameters.map { it.clone() })
                    .also { clone -> super.findInOrCloneTo(other, clone as TypeDefinitionSimpleAbstract) }
            }

    override fun asStringInContext(context: TypesNamespace): String {
        val targs = if (this.typeParameters.isEmpty()) {
            ""
        } else {
            "<" + this.typeParameters.joinToString(",") { it.name.value } + ">"
        }
        val sups = if (this.supertypes.isEmpty()) "" else " : " + this.supertypes.sortedBy { it.signature(context, 0) }.joinToString { it.signature(context, 0) }
        val members = this.property.filter { it.opposite.isEmpty() }.map { asTypesString(it.characteristics, "${it.name.value.asTypesName()}: ${it.typeInstance.signature(context, 0)}") + it.definingExpressionAsTypesString() } +
                methodsAsTypesString(context)
        val body = if (members.isEmpty()) "" else members.joinToString(prefix = " {\n    ", separator = "\n    ", postfix = "\n  }")
        return "collection ${signature(context)}$targs$sups$body"
    }
}

class ConstructorDefinitionSimple(
    override val owner: TypeDefinition,
    override val parameters: List<ParameterDeclaration>
) : ConstructorDefinition {

    override var execution: ((args: List<*>) -> Any?)? = null
    override var executionSuspend: (suspend (args: List<*>) -> Any?)? = null

    override fun findInOrCloneTo(other: TypesDomain): ConstructorDefinition =
        ConstructorDefinitionSimple(
            this.owner.findInOrCloneTo(other),
            this.parameters.map { it.findInOrCloneTo(other) }
        )
}

abstract class PropertyDeclarationAbstract() : PropertyDeclaration {

    /**
     * information about this property
     */
    override var metaInfo = mutableMapOf<String, String>()

    override val isConstructor: Boolean get() = characteristics.contains(PropertyCharacteristic.CONSTRUCTOR)
    override val isIdentity: Boolean get() = characteristics.contains(PropertyCharacteristic.IDENTITY)

    // TP20 d / TP21 a (David 23 Dec 2026): an unmarked stored property whose type can hold anything (Any, a type parameter) is treated as 'cmp'
    override val isComposite: Boolean
        get() = characteristics.contains(PropertyCharacteristic.COMPOSITE) || (
                characteristics.contains(PropertyCharacteristic.REFERENCE).not()
                        && characteristics.contains(PropertyCharacteristic.STORED)
                        && typeInstance.canHoldAnything)
    override val isReference: Boolean get() = characteristics.contains(PropertyCharacteristic.REFERENCE)

    override val isReadOnly: Boolean get() = characteristics.contains(PropertyCharacteristic.READ_ONLY)
    override val isReadWrite: Boolean get() = characteristics.contains(PropertyCharacteristic.READ_WRITE)

    override val isDerived: Boolean get() = characteristics.contains(PropertyCharacteristic.DERIVED)
    override val isStored: Boolean get() = characteristics.contains(PropertyCharacteristic.STORED)
    override val isPrimitive: Boolean get() = characteristics.contains(PropertyCharacteristic.PRIMITIVE)

    override var opposite: List<PropertyDeclaration> = emptyList()

    override var accessor: ((self: Any) -> Any?)? = null
    override var accessorSuspend: (suspend (self: Any) -> Any?)? = null

    override var mutator: ((self: Any, value: Any?) -> Any?)? = null
    override var mutatorSuspend: (suspend (self: Any, value: Any?) -> Any?)? = null

    override fun resolved(typeArguments: Map<TypeParameter, TypeInstance>): PropertyDeclarationResolved = PropertyDeclarationResolvedSimple(
        this,
        this.owner,
        this.name,
        this.typeInstance.resolved(typeArguments),
        this.characteristics,
        this.description
    )

    override fun hashCode(): Int = listOf(owner, name).hashCode()

    override fun equals(other: Any?): Boolean = when {
        other !is PropertyDeclaration -> false
        this.name != other.name -> false
        this.owner != other.owner -> false
        else -> true
    }

    override fun toString(): String {
        val nullable = if (typeInstance.isNullable) "?" else ""
        val chrsStr = when {
            this.characteristics.isEmpty() -> ""
            else -> this.characteristics.joinToString(prefix = " {", postfix = "}")
        }
        return "${owner.name}.$name: ${typeInstance.signature(this.owner.namespace, 0)}$nullable$chrsStr"
    }

    internal fun setOpposite(value: List<PropertyDeclaration>) {
        this.opposite = value
    }
}

class PropertyDeclarationStored(
    override val owner: StructuredType,
    override val name: PropertyName,
    typeInstance: TypeInstance,
    characteristics: Set<PropertyCharacteristic>
) : PropertyDeclarationAbstract() {
    override val description: String = "Stored property value."

    /** part of the Kotlin binding (see [PropertyDeclaration.kotlinHoldsReference]), set by the types builder */
    override var kotlinHoldsReference: Boolean = false

    /**
     * issue #84 (TE2-TE5, David 29 Dec 2026): an agl expression (as text) evaluated once when an object of an agl-implemented type is created;
     * it sees the constructor parameters and the properties initialised before it, no '$self' (W15)
     */
    var initialiser: String? = null

    override var typeInstance: TypeInstance = typeInstance
        private set
    override var characteristics: Set<PropertyCharacteristic> = characteristics
        private set

    /** removes 'cmp' and 'ref', for a property whose type cannot hold an object with identity (TP4), or can hold anything (TP20 d) */
    fun removeCompositeReference() {
        this.characteristics = this.characteristics - PropertyCharacteristic.COMPOSITE - PropertyCharacteristic.REFERENCE
    }

    /** adds 'cmp', for a generated property whose type can hold an object with identity, known only once all types are built (TP21 a) */
    fun makeComposite() {
        this.characteristics = this.characteristics - PropertyCharacteristic.REFERENCE + PropertyCharacteristic.COMPOSITE
    }

    /** replaces the type with an equivalent one, e.g. a tuple type whose fields say 'cmp' (see finaliseBuilderComposite) */
    fun replaceTypeInstance(value: TypeInstance) {
        this.typeInstance = value
    }

    /** DP40a: 'ref' on a property of tuple type is a shorthand: the property gets [markedType] (its type with 'ref' on the fields) and is not itself 'ref' */
    fun expandReferenceShorthand(markedType: TypeInstance) {
        this.typeInstance = markedType
        this.characteristics = this.characteristics - PropertyCharacteristic.REFERENCE
    }

    /** for a property changed into a 'ref' property by [changeToReference], its type before (the type of the name as written, String or List<String>), else null */
    var writtenNameType: TypeInstance? = null
        private set

    /**
     * changes this property into a 'ref' property of type [referredToType] (in place, so every user of the declaration sees it);
     * used by the references definition for a property derived from a grammar that refers to something (EP36/EP37)
     */
    fun changeToReference(referredToType: TypeInstance) {
        if (null == writtenNameType) writtenNameType = this.typeInstance
        this.typeInstance = referredToType
        this.characteristics = this.characteristics - PropertyCharacteristic.COMPOSITE + PropertyCharacteristic.REFERENCE
    }

    /**
     * identity design v5.1 rule 3 (31 December 2026): changes this property into a 'val' (in place), for a property made from a grammar
     * that an identity reads; it is then set only when the object is built (the creation block counts as construction)
     */
    fun changeToReadOnly() {
        this.characteristics = this.characteristics - PropertyCharacteristic.READ_WRITE + PropertyCharacteristic.READ_ONLY
    }

    override fun findInOrCloneTo(other: TypesDomain): PropertyDeclaration =
        owner.findInOrCloneTo(other).findOwnedPropertyOrNull(this.name)
            ?: run {
                owner.findInOrCloneTo(other).appendPropertyStored(
                    this.name,
                    this.typeInstance.findInOrCloneTo(other),
                    this.characteristics
                ).also {
                    (it as? PropertyDeclarationAbstract)?.metaInfo?.putAll(this.metaInfo)
                    (it as? PropertyDeclarationStored)?.initialiser = this.initialiser
                }
            }
}

/**
 * A Property whose value is computed using built-in computation,
 * it is 'Primitive' in the same sense that 'Primitive' types are based on built-in constructs.
 */
class PropertyDeclarationPrimitive(
    override val owner: TypeDefinition,
    override val name: PropertyName,
    override val typeInstance: TypeInstance,
    override val description: String
) : PropertyDeclarationAbstract() {

    // only an accessor (computed by Kotlin), it can not be set: read only (Q5, so it does not make a type parameter invariant)
    override val characteristics: Set<PropertyCharacteristic> get() = setOf(PropertyCharacteristic.READ_ONLY, PropertyCharacteristic.PRIMITIVE)

    override fun findInOrCloneTo(other: TypesDomain): PropertyDeclaration =
        owner.findInOrCloneTo(other).findOwnedPropertyOrNull(this.name)
            ?: run {
                owner.findInOrCloneTo(other).appendPropertyPrimitive(
                    this.name,
                    this.typeInstance.findInOrCloneTo(other),
                    this.description
                )
            }
}

class PropertyDeclarationDerived(
    override val owner: TypeDefinition,
    override val name: PropertyName,
    override val typeInstance: TypeInstance,
    override val description: String,
    val expression: String,
    /** an 'idn' derived property ('drv idn id: String'), allowed where Kotlin implements it (W9 c) */
    val isIdentityProperty: Boolean = false
) : PropertyDeclarationAbstract() {

    /** D7d (#84): whether the derivation reads through a reference (so a key it gives is set at resolution); worked out once, see TypesSemanticAnalyser.keyIsSetAtResolution */
    internal var derivationReadsReference: Boolean? = null

    override val characteristics: Set<PropertyCharacteristic>
        get() = if (isIdentityProperty) setOf(PropertyCharacteristic.READ_ONLY, PropertyCharacteristic.DERIVED, PropertyCharacteristic.IDENTITY)
        else setOf(PropertyCharacteristic.READ_ONLY, PropertyCharacteristic.DERIVED)

    override fun findInOrCloneTo(other: TypesDomain): PropertyDeclaration =
        owner.findInOrCloneTo(other).findOwnedPropertyOrNull(this.name)
            ?: run {
                owner.findInOrCloneTo(other).appendPropertyDerived(
                    this.name,
                    this.typeInstance.findInOrCloneTo(other),
                    this.description,
                    this.expression, //no need to clone this !
                    this.isIdentityProperty
                )
            }
}

class PropertyDeclarationResolvedSimple(
    override val original: PropertyDeclaration,
    override val owner: TypeDefinition,
    override val name: PropertyName,
    override val typeInstance: TypeInstance,
    override val characteristics: Set<PropertyCharacteristic>,
    override val description: String
) : PropertyDeclarationAbstract(), PropertyDeclarationResolved {
    override val kotlinHoldsReference: Boolean get() = original.kotlinHoldsReference

    // an unmarked property of type parameter T stays 'cmp' when T is given a type argument (TP20 d)
    override val isComposite: Boolean get() = super.isComposite || original.isComposite

    override fun findInOrCloneTo(other: TypesDomain): PropertyDeclaration =
        owner.findInOrCloneTo(other).findOwnedPropertyOrNull(this.name)
            ?: run {
                PropertyDeclarationResolvedSimple(
                    this.original.findInOrCloneTo(other),
                    this.owner.findInOrCloneTo(other),
                    this.name,
                    this.typeInstance.findInOrCloneTo(other),
                    this.characteristics,
                    this.description
                )
            }
}

abstract class MethodDefinitionAbstract() : MethodDefinition {

    override var execution: ((self: Any, args: List<*>) -> Any?)? = null
    override var executionSuspend: (suspend (self: Any, args: List<*>) -> Any?)? = null
    override var executionTyped: ((self: TypedObject, args: List<TypedObject>) -> TypedObject)? = null
    override var executionTypedSuspend: (suspend (self: TypedObject, args: List<TypedObject>) -> TypedObject)? = null

    override fun resolved(typeArguments: Map<TypeParameter, TypeInstance>): MethodDefinitionResolved = MethodDefinitionResolvedSimple(
        this,
        this.owner,
        this.name,
        this.parameters.map {
            ParameterDefinitionSimple(it.name, it.typeInstance.resolved(typeArguments), it.defaultValue)
        },
        this.returnType.resolved(typeArguments),
        this.description
    )
}

class MethodDefinitionPrimitiveSimple(
    override val owner: TypeDefinition,
    override val name: MethodName,
    override val parameters: List<ParameterDeclaration>,
    override val returnType: TypeInstance,
    override val description: String
) : MethodDefinitionAbstract(), MethodDefinitionPrimitive {
    init {
        (owner as TypeDefinitionSimpleAbstract).addMethod(this)
    }

    override fun findInOrCloneTo(other: TypesDomain): MethodDefinitionPrimitive =
        owner.findInOrCloneTo(other).findOwnedMethodOrNull(this.name) as MethodDefinitionPrimitive?
            ?: run {
                owner.findInOrCloneTo(other).appendMethodPrimitive(
                    this.name,
                    this.parameters.map { it.findInOrCloneTo(other) },
                    this.returnType.findInOrCloneTo(other),
                    this.description
                )
            }
}

class MethodDefinitionDerivedSimple(
    override val owner: TypeDefinition,
    override val name: MethodName,
    override val parameters: List<ParameterDeclaration>,
    override val returnType: TypeInstance,
    override val description: String,
    val body: String
) : MethodDefinitionAbstract(), MethodDefinitionDerived {
    init {
        (owner as TypeDefinitionSimpleAbstract).addMethod(this)
    }

    override fun findInOrCloneTo(other: TypesDomain): MethodDefinitionDerived =
        owner.findInOrCloneTo(other).findOwnedMethodOrNull(this.name) as MethodDefinitionDerived?
            ?: run {
                owner.findInOrCloneTo(other).appendMethodDerived(
                    this.name,
                    this.parameters.map { it.findInOrCloneTo(other) },
                    this.returnType.findInOrCloneTo(other),
                    this.description,
                    this.body
                )
            }
}

class MethodDefinitionResolvedSimple(
    override val original: MethodDefinition,
    override val owner: TypeDefinition,
    override val name: MethodName,
    override val parameters: List<ParameterDeclaration>,
    override val returnType: TypeInstance,
    override val description: String
) : MethodDefinitionAbstract(), MethodDefinitionResolved {
    //init {
    //    (owner as TypeDefinitionSimpleAbstract).addMethod(this)
    //}

    override fun findInOrCloneTo(other: TypesDomain): MethodDefinition =
        this.owner.findInOrCloneTo(other).findOwnedMethodOrNull(this.name)
            ?: run {
                MethodDefinitionResolvedSimple(
                    this.original.findInOrCloneTo(other),
                    owner.findInOrCloneTo(other),
                    this.name,
                    this.parameters.map { it.findInOrCloneTo(other) },
                    this.returnType.findInOrCloneTo(other),
                    this.description
                )
            }

}

class ParameterDefinitionSimple(
    override val name: TmParameterName,
    override val typeInstance: TypeInstance,
    override val defaultValue: String?,
    override val property: PropertyDeclaration? = null
) : ParameterDeclaration {

    override fun findInOrCloneTo(other: TypesDomain): ParameterDeclaration =
        ParameterDefinitionSimple(
            this.name,
            this.typeInstance.findInOrCloneTo(other),
            this.defaultValue,
            this.property?.findInOrCloneTo(other)
        )

    override fun hashCode(): Int = listOf(name).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is ParameterDeclaration -> false
        this.name != other.name -> false
        else -> true
    }

    override fun toString(): String = "${name}: ${typeInstance}${if (null != defaultValue) " = $defaultValue" else ""}"
}

/**
 * The type parameters of this definition that are invariant, the others are covariant (Def. Variance; Q5 as corrected by review item A4, David 27 Dec 2026).
 * A type parameter α is invariant if
 *  - occ(α, τ) = inv for the type τ of any own property ('val' and derived included), or occ(α, τ) ≠ none for a 'var' property, or
 *  - occ(α, S) = inv for a declared supertype S (this covers the inherited properties, after substitution);
 * where occ(α, τ) ∈ {none < co < inv} is: co for α itself; for D<τ1..τn> the maximum over i of inv if parameter i of D is invariant
 * and α occurs in τi, else occ(α, τi); the maximum over the fields of a tuple and the alternatives of a union.
 * Because types may be recursive, the variances are the least solution: every parameter starts covariant and is marked invariant until nothing changes.
 * A method result type counts like a 'val' property type (DP15 C1, David 28 Dec 2026); hidden (redefined) declarations of a supertype count through
 * that supertype. A type parameter that occurs in a parameter type of any method is invariant (DP42d, David 29 Dec 2026, replacing the
 * rule of 26 Dec 2026 that method parameters do not count): with run-time dispatch, an argument of a wider view would otherwise reach the run-time
 * type's method; a supertype's methods count through that supertype.
 * Collections, tuples and Pair are values, all their type parameters are covariant.
 */
internal fun TypeDefinition.invariantTypeParameterNames(): Set<SimpleName> {
    if (this.typeParameters.isEmpty() || this.hasOnlyCovariantTypeParameters) return emptySet()
    // the generic definitions whose variance this one depends on
    val defs = LinkedHashSet<TypeDefinition>()
    fun collect(def: TypeDefinition) {
        if (def.typeParameters.isEmpty() || def.hasOnlyCovariantTypeParameters || defs.add(def).not()) return
        fun collectIn(t: TypeInstance) {
            when (t) {
                is TypeParameterReference -> Unit
                is UnionTypeInstance -> t.writtenAlternatives.forEach { collectIn(it) }
                is TupleTypeInstance -> t.typeArguments.forEach { collectIn(it.type) }
                else -> {
                    t.resolvedDefinitionOrNull?.let { d -> if (d.typeParameters.isNotEmpty()) collect(d) }
                    t.typeArguments.forEach { collectIn(it.type) }
                }
            }
        }
        def.property.forEach { collectIn(it.typeInstance) }
        def.method.forEach { m -> collectIn(m.returnType); m.parameters.forEach { collectIn(it.typeInstance) } }
        def.supertypes.forEach { collectIn(it) }
    }
    collect(this)
    val inv = defs.associateWith { mutableSetOf<SimpleName>() }
    var changed = true
    while (changed) {
        changed = false
        defs.forEach { def ->
            val result = inv[def]!!
            def.typeParameters.forEach { tp ->
                if (tp.name !in result) {
                    val isInvariant = def.property.any { p ->
                        val o = occurrence(tp.name, def, p.typeInstance, inv)
                        o == Occurrence.INV || (p.isReadWrite && o != Occurrence.NONE)
                    } || def.supertypes.any { st -> occurrence(tp.name, def, st, inv) == Occurrence.INV }
                            // DP15 C1 (David 28 Dec 2026): a method result counts like a 'val' property type
                            || def.method.any { m -> occurrence(tp.name, def, m.returnType, inv) == Occurrence.INV }
                            // DP42d (David 29 Dec 2026): a method parameter type makes it invariant wherever the type parameter occurs in it
                            || def.method.any { m -> m.parameters.any { mp -> occurrence(tp.name, def, mp.typeInstance, inv) != Occurrence.NONE } }
                    if (isInvariant) {
                        result.add(tp.name)
                        changed = true
                    }
                }
            }
        }
    }
    return inv[this] ?: emptySet()
}

/** collections, Pair (and tuples) are values: all their type parameters are covariant */
private val TypeDefinition.hasOnlyCovariantTypeParameters: Boolean
    get() = this is CollectionType || this is TupleType || this == StdLibDefault.Pair

private enum class Occurrence { NONE, CO, INV }

/** occ(α, τ) of Def. Variance, for the type parameter [name] of [context], with the invariant parameters found so far in [inv] */
private fun occurrence(name: SimpleName, context: TypeDefinition, type: TypeInstance, inv: Map<TypeDefinition, Set<SimpleName>>): Occurrence {
    fun max(os: List<Occurrence>) = os.maxByOrNull { it.ordinal } ?: Occurrence.NONE
    return when (type) {
        is TypeParameterReference -> if (type.context == context && type.typeParameterName == name) Occurrence.CO else Occurrence.NONE
        is UnionTypeInstance -> max(type.writtenAlternatives.map { occurrence(name, context, it, inv) })
        is TupleTypeInstance -> max(type.typeArguments.map { occurrence(name, context, it.type, inv) })
        else -> {
            val def = type.resolvedDefinitionOrNull
            when {
                // a type parameter written by name (not made a TypeParameterReference)
                null == def -> when {
                    type is TypeInstanceSimple && type.typeArguments.isEmpty() && type.qualifiedOrImportedTypeName == name && type.namesTypeParameterOfContext -> Occurrence.CO
                    else -> max(type.typeArguments.map { occurrence(name, context, it.type, inv) })
                }

                else -> {
                    val invariantOfDef = when {
                        def.hasOnlyCovariantTypeParameters -> emptySet()
                        else -> inv[def] ?: emptySet()
                    }
                    max(type.typeArguments.mapIndexed { i, ta ->
                        val o = occurrence(name, context, ta.type, inv)
                        val tpName = def.typeParameters.getOrNull(i)?.name
                        if (o != Occurrence.NONE && null != tpName && tpName in invariantOfDef) Occurrence.INV else o
                    })
                }
            }
        }
    }
}
