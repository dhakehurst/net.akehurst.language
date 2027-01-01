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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.base.processor.BaseSyntaxAnalyser
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.expressions.api.TupleTypeReference
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.api.UnionTypeReference
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.expressions.processor.ExpressionsSyntaxAnalyser
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.*

internal data class TypeRefInfo(
    val name: PossiblyQualifiedName,
    val args: List<TypeRefInfo>,
    val isNullable: Boolean,
    /** the name of this, when it is a named type argument (of a tuple type) */
    val argName: String? = null,
    /** 'cmp'/'ref' of a named type argument (a tuple field, TP5 b) */
    val argCharacteristics: Set<PropertyCharacteristic> = emptySet(),
    /** true if a type argument list is given, even if it is empty ('<>') */
    val hasTypeArgumentList: Boolean = args.isNotEmpty(),
    /** the alternatives of a union type ('A | B'), empty if this is not a union; [name] is then not used */
    val unionAlternatives: List<TypeRefInfo> = emptyList()
) {
    val isUnion: Boolean get() = unionAlternatives.isNotEmpty()

    /** a reference to std TupleType with a type argument list ('TupleType<>' or 'TupleType<a:A, ...>'), all of its type arguments are named */
    val isTupleType: Boolean
        get() = hasTypeArgumentList
            && name.simpleName == StdLibDefault.TupleType.name
            && (name is SimpleName || name == StdLibDefault.TupleType.qualifiedName)
            && args.all { null != it.argName }

    fun toTypeInstance(contextType: TypeDefinition): TypeInstance = when {
        isUnion -> UnionTypeInstance(contextType.namespace, unionAlternatives.map { it.toTypeInstance(contextType) }, isNullable)

        isTupleType -> {
            val targs = args.map { TypeArgumentNamedSimple(PropertyName(it.argName!!), it.toTypeInstance(contextType), it.argCharacteristics) }
            contextType.namespace.createTupleTypeInstance(targs, isNullable)
        }

        // a type parameter of the type it is used in (review item A3): a TypeParameterReference, as the types builder makes,
        // so that it is substituted ('bc.v' for 'bc: Box<Circle>' is a Circle) and counted for variance
        name is SimpleName && args.isEmpty() && hasTypeArgumentList.not() && contextType.typeParameters.any { it.name == name } ->
            TypeParameterReference(contextType, name, isNullable)

        else -> {
            val targs = args.map { it.toTypeInstance(contextType).asTypeArgument }
            contextType.namespace.createTypeInstance(contextType.qualifiedName, name, targs, isNullable)
        }
    }
}

/** DP43a: the type written with the rules of Expressions, as the types syntax analyser uses it */
internal fun TypeReference.toTypeRefInfo(): TypeRefInfo = when (this) {
    is UnionTypeReference -> alternatives.map { it.toTypeRefInfo() }.let { alts -> TypeRefInfo(alts.first().name, emptyList(), isNullable, unionAlternatives = alts) }
    is TupleTypeReference -> TypeRefInfo(
        typeName,
        field.map { f -> f.typeRef.toTypeRefInfo().copy(argName = f.name, argCharacteristics = f.characteristics) },
        isNullable,
        hasTypeArgumentList = true
    )

    is NamedTypeReference -> TypeRefInfo(typeName, typeArguments.map { it.toTypeRefInfo() }, isNullable)
    else -> error("Unsupported TypeReference ${this::class.simpleName}")
}

internal data class AssociationEndInfo(
    val ownedByAssociation: Boolean,
    val characteristics: Set<PropertyCharacteristic>,
    val name: String,
    val typeRef: TypeRefInfo
)

internal data class AssociationInfo(
    val ends: List<AssociationEndInfo>,
    val location: InputLocation?
)

internal class TypesSyntaxAnalyser : SyntaxAnalyserByMethodRegistrationAbstract<TypesDomain>() {

    // DP43a (David 29 Dec 2026): Types extends Expressions, types are written with its rules (typeReference), its handlers give the TypeReferences
    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        AglExpressions.defaultTargetGrammar.qualifiedName to ExpressionsSyntaxAnalyser(nullableUnionAlternativeIssue = TypesIssues.TYP_015_NULLABLE_UNION_ALTERNATIVE)
    )

    override fun registerHandlers() {

        super.register(this::unit)
        super.register(this::namespace)
        super.register(this::definition)
        super.register(this::singletonDefinition)
        super.register(this::primitiveDefinition)
        super.register(this::enumDefinition)
        super.register(this::enumLiterals)
        super.register(this::valueDefinition)
        super.register(this::collectionDefinition)
        super.register(this::unionDefinition)
        super.register(this::interfaceDefinition)
        super.register(this::interfaceBody)
        super.register(this::valueBody)
        super.register(this::dataDefinition)
        super.register(this::typeParameterList)
        super.register(this::supertypes)
        super.register(this::constructor)
        super.register(this::constructorParameter)
        super.register(this::defaultValue)
        super.register(this::definingExpression)
        super.register(this::property)
        super.register(this::method)
        super.register(this::methodParameter)
        super.register(this::characteristics)
        super.register(this::val_var)
        super.register(this::str_drv)
        super.register(this::typeArgumentFieldName)
        super.register(this::name)
        super.register(this::possiblyQualifiedName)
        super.register(this::association)
        super.register(this::associationEnd)
    }

    // --- Typemodel ---

    // override unit = option* namespace* ;
    private fun unit(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypesDomain {
        val options = children[0] as List<Pair<String, String>>
        val namespacesAndAssocs = children[1] as List<Pair<TypesNamespace, List<AssociationInfo>>>
        val namespaces = namespacesAndAssocs.map { it.first }
        val name = SimpleName("ParsedTypesUnit") //TODO: how to specify name, does it matter?

        return domainFor(options.toMap(), namespaces, locationForNode(sentence, nodeInfo.node)) { optHolder, nss ->
            TypesDomainSimple(name = name, optHolder).also { domain -> nss.forEach { ns -> domain.addNamespace(ns) } }
        }.also { domain ->
            // associations are created once all namespaces are known, their ends may be types from other namespaces
            namespacesAndAssocs.forEach { (ns, assocs) ->
                assocs.forEach { createAssociation(domain, ns, it) }
            }
        }
    }

    // override namespace = 'namespace' possiblyQualifiedName option* import* definition* association* ;
    private fun namespace(target: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<TypesNamespace, List<AssociationInfo>> {
        val pqn = children[1] as PossiblyQualifiedName
        val options = children[2] as List<Pair<String, String>>
        val imports = children[3] as List<Import>
        val defs = children[4] as List<(namespace: TypesNamespace) -> TypeDefinition?>
        val assocs = children[5] as List<AssociationInfo>
        val nsName = pqn.asQualifiedName(null)
        val namespace = namespaceFor(nsName, options.toMap(), imports, locationForNode(sentence, target.node)) { optHolder, imps ->
            TypesNamespaceSimple(nsName, optHolder, imps)
        }
        setLocationFor(namespace, target, sentence) // e.g. for an import that is not found
        defs.forEach { def -> def.invoke(namespace) }
        return Pair(namespace, assocs)
    }

    /*     override definition
              = singletonDefinition
              | primitiveDefinition
              | enumDefinition
              | valueDefinition
              | collectionDefinition
              | dataDefinition
              | interfaceDefinition
              | unionDefinition
              ;*/
    private fun definition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> TypeDefinition? =
        children[0] as (namespace: TypesNamespace) -> TypeDefinition?

    /**
     * the namespace's add function throws on a duplicate name, so it is checked here and reported (2_architecture/keyed-collections.md KL7);
     * the first type of that name is kept
     */
    private fun <T : TypeDefinition> newType(name: SimpleName, nodeInfo: SpptDataNodeInfo, sentence: Sentence, create: (TypesNamespace) -> T): (TypesNamespace) -> T? = { ns ->
        when {
            null != ns.findOwnedDefinitionOrNull(name) -> {
                issues.error(
                    locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_014_DUPLICATE_TYPE,
                    "Namespace '${ns.qualifiedName.value}' already contains a type named '${name.value}'"
                )
                null
            }

            else -> create(ns)
        }
    }

    // singletonDefinition = 'singleton' IDENTIFIER ;
    private fun singletonDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> SingletonType? {
        val name = SimpleName(children[1] as String)
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            SingletonTypeSimple(namespace, name).also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // primitiveDefinition = 'primitive' IDENTIFIER ;
    private fun primitiveDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> PrimitiveType? {
        val name = SimpleName(children[1] as String)
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            PrimitiveTypeSimple(namespace, name).also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // enum = 'enum' NAME literals?;
    private fun enumDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> EnumType? {
        val name = SimpleName(children[1] as String)
        val literals = children[2] as List<String>? ?: emptyList()
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            EnumTypeSimple(namespace, name, literals).also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // enumLiterals = '{' [IDENTIFIER / ',']+ '}' ;
    private fun enumLiterals(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<String> {
        val list = children[1] as List<String>
        return list.toSeparatedList().items
    }

    // 'value' IDENTIFIER supertypes? '(' constructorParameter ')' ;
    private fun valueDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> ValueType? {
        val name = SimpleName(children[1] as String)
        val supertypes = children[2] as List<TypeRefInfo>? ?: emptyList()
        // Part I W10 (value lookups, 1 January 2027): a value type may have any number (one or more) of constructor parameters
        val cParams = (children[4] as List<Any>).toSeparatedList<Any, (TypeDefinition) -> ParameterDeclaration, String>().items
        val body = children[6] as List<(StructuredType) -> PropertyDeclaration>? ?: emptyList()
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            ValueTypeSimple(namespace, name).also { vt ->
                setLocationFor(vt, nodeInfo, sentence)
                supertypes.forEach { st ->
                    val ti = createTypeInstance(namespace, vt, st)
                    vt.addSupertype(ti)
                }
                vt.addConstructor(cParams.map { it.invoke(vt) })
                body.forEach { it.invoke(vt).also { p -> setResolvers(p.typeInstance, vt) } }
            }
        }
    }

    // collectionDefinition = 'collection' name typeParameterList supertypes? interfaceBody? ;
    private fun collectionDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> CollectionType? {
        val name = SimpleName(children[1] as String)
        val tParams = (children[2] as List<String>).map { TypeParameterSimple(SimpleName((it))) }
        val supertypes = children[3] as List<TypeRefInfo>? ?: emptyList()
        // TD11 (a): a collection has properties and methods, as an interface
        val body = children[4] as Pair<List<((StructuredType) -> PropertyDeclaration)>, List<(StructuredType) -> MethodDefinition?>>?
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            CollectionTypeSimple(namespace, name).also { td ->
                tParams.forEach { addTypeParameterOrReport(td, it, nodeInfo, sentence) }
                supertypes.forEach { td.addSupertype(createTypeInstance(namespace, td, it)) }
                body?.first?.forEach { it.invoke(td).also { p -> setResolvers(p.typeInstance, td) } }
                body?.second?.forEach { it.invoke(td) }
                setLocationFor(td, nodeInfo, sentence)
            }
        }
    }

    // unionDefinition = 'union' name '=' typeReference ;
    private fun unionDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> UnionType? {
        val name = SimpleName(children[1] as String)
        val tr = (children[3] as TypeReference).toTypeRefInfo()
        // the alternatives as written (in order); the '?' of a group applies to each of its alternatives
        fun alternativesOf(t: TypeRefInfo, nullable: Boolean): List<TypeRefInfo> = when {
            t.isUnion -> t.unionAlternatives.flatMap { alternativesOf(it, nullable || t.isNullable) }
            else -> listOf(if (nullable) t.copy(isNullable = true) else t)
        }
        val alternatives = alternativesOf(tr, false)
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            UnionTypeSimple(namespace, name).also { ut ->
                alternatives.forEach { tr ->
                    val ti = tr.toTypeInstance(ut)
                    ut.addAlternative(ti)
                }
            }.also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // interfaceDefinition = 'value'? 'interface' IDENTIFIER typeParameterList? supertypes? interfaceBody? ;
    private fun interfaceDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> InterfaceType? {
        val isValue = null != children[0]
        val name = SimpleName(children[2] as String)
        val tParams = children[3] as List<String>? ?: emptyList()
        val supertypes = children[4] as List<TypeRefInfo>? ?: emptyList()
        val body = children[5] as Pair<List<((InterfaceType) -> PropertyDeclaration)>, List<(StructuredType) -> MethodDefinition?>>?
        val property = body?.first ?: emptyList()
        val methods = body?.second ?: emptyList()
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            InterfaceTypeSimple(namespace, name).also { ift ->
                ift.isValue = isValue
                tParams.forEach { tp -> addTypeParameterOrReport(ift, TypeParameterSimple(SimpleName(tp)), nodeInfo, sentence) }
                supertypes.forEach { st ->
                    val ti = createTypeInstance(namespace, ift, st)
                    ift.addSupertype(ti)
                }
                property.forEach {
                    it.invoke(ift).also { p -> setResolvers(p.typeInstance, ift) }
                }
                methods.forEach { it.invoke(ift) }
            }.also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // valueBody = '{' property* '}' ;
    private fun valueBody(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<(StructuredType) -> PropertyDeclaration> =
        children[1] as List<(StructuredType) -> PropertyDeclaration>

    // interfaceBody = '{' property* method* '}' ;
    private fun interfaceBody(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<List<((InterfaceType) -> PropertyDeclaration)>, List<(StructuredType) -> MethodDefinition?>> =
        Pair(children[1] as List<((InterfaceType) -> PropertyDeclaration)>, children[2] as List<(StructuredType) -> MethodDefinition?>)

    /*
     dataDefinition =
       'data' IDENTIFIER typeParameterList? supertypes? '{'
          constructor*
          property*
          method*
       '}'
    ;*/
    private fun dataDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> DataType? {
        val name = SimpleName(children[1] as String)
        val tParams = children[2] as List<String>? ?: emptyList()
        val supertypes = children[3] as List<TypeRefInfo>? ?: emptyList()
        val constructors = children[5] as List<List<(TypeDefinition) -> ParameterDeclaration>>
        val property = children[6] as List<((DataType) -> PropertyDeclaration)>
        val methods = children[7] as List<(StructuredType) -> MethodDefinition?>

        return newType(name, nodeInfo, sentence) { ns: TypesNamespace ->
            val dt = DataTypeSimple(ns, name)
            tParams.forEach { tp -> addTypeParameterOrReport(dt, TypeParameterSimple(SimpleName(tp)), nodeInfo, sentence) }
            supertypes.forEach {
                val ti = createTypeInstance(ns,dt,it)
                dt.addSupertype(ti)
            }
            constructors.forEach { cons ->
                val consParams = cons.map { it.invoke(dt) }
                dt.addConstructor(consParams)
            }
            property.forEach {
                val p = it.invoke(dt)
                setResolvers(p.typeInstance, dt)
            }
            methods.forEach { it.invoke(dt) }
            dt.also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // typeParameterList = '<' [IDENTIFIER / ',']+ '>' ;
    private fun typeParameterList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence) =
        (children[1] as List<String>).toSeparatedList<String,String,String>().items

    private fun setResolvers(ti: TypeInstance, dt: TypeDefinition) {
        //ti.namespace = dt.namespace
        ti.typeArguments.forEach { setResolvers(it.type, dt) }
    }

    // supertypes = ':' [ namedTypeReference / ',']+ ;
    private fun supertypes(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<TypeRefInfo> {
        return (children[1] as List<Any>).toSeparatedList<Any, TypeReference, String>().items.map { it.toTypeRefInfo() }
    }

    // constructor = 'constructor' '(' [constructorParameter / ',']* ')' ;
    private fun constructor(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<(TypeDefinition) -> ParameterDeclaration> =
        (children[2] as List<Any>).toSeparatedList<Any, (TypeDefinition) -> ParameterDeclaration, String>().items

    // constructorParameter = characteristics IDENTIFIER ':' typeReference defaultValue? ;
    private fun constructorParameter(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (TypeDefinition) -> ParameterDeclaration {
        val characteristics = children[0] as Set<PropertyCharacteristic>
        val name = TmParameterName(children[1] as String)
        val typeRef = (children[3] as TypeReference).toTypeRefInfo()
        val defaultValue = children[4] as String?

        // a parameter with characteristics defines a stored property, which must say 'val' or 'var'
        if (characteristics.isNotEmpty()) checkValOrVar(characteristics, "Constructor parameter '${name.value}'", nodeInfo, sentence)
        return { owner: TypeDefinition ->
            val tp = typeRef.toTypeInstance(owner)
            // as the types builder does: a parameter with characteristics sets a property, several constructors may set the same property
            val prop = when {
                characteristics.isNotEmpty() && owner is StructuredType -> {
                    val pn = PropertyName(name.value)
                    val (existing, conflict) = owner.existingConstructorPropertyOrConflict(pn, tp, characteristics)
                    when {
                        null != conflict -> {
                            issues.error(locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_009_CONSTRUCTOR_PROPERTY_CONFLICT, conflict)
                            null
                        }
                        else -> existing ?: owner.appendPropertyStored(pn, tp, characteristics + PropertyCharacteristic.CONSTRUCTOR)
                    }
                }
                else -> null
            }
            ParameterDefinitionSimple(name, tp, defaultValue, prop)
                .also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // defaultValue = '=' expression ; the expression is kept as its text (in agl expression notation)
    private fun defaultValue(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        (children[1] as Expression).asString()

    // definingExpression = '=' expression ; issue #84: kept as its text (in agl expression notation), as a default value is
    private fun definingExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        (children[1] as Expression).asString()

    // property = characteristics name ':' typeReference definingExpression? ;
    private fun property(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (StructuredType) -> PropertyDeclaration {
        val characteristics = children[0] as Set<PropertyCharacteristic>
        val name = PropertyName(children[1] as String)
        val typeRef = (children[3] as TypeReference).toTypeRefInfo()
        // issue #84: the derivation of a 'drv' property (TE1), or the initialiser of a stored property (TE2)
        val definingExpression = children[4] as String?
        checkValOrVar(characteristics, "Property '${name.value}'", nodeInfo, sentence)

       return { owner: StructuredType ->
            val typeInstance = typeRef.toTypeInstance(owner)
            val existing = owner.findOwnedPropertyOrNull(name)
            when {
                // TD1/TD2: an issue, not an exception; the first declaration is kept
                null != existing -> {
                    val what = if (existing.isConstructor) "a constructor parameter" else "a property"
                    issues.error(locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_010_DUPLICATE_PROPERTY, "Property '${name.value}' of '${owner.qualifiedName.value}' is already declared by $what")
                    existing
                }
                // no expression: implemented by a Kotlin mapping, or a run-time ERROR when read on an agl object (TE8)
                characteristics.contains(PropertyCharacteristic.DERIVED) ->
                    owner.appendPropertyDerived(name, typeInstance, "", definingExpression ?: "", characteristics.contains(PropertyCharacteristic.IDENTITY))
                else -> owner.appendPropertyStored(name, typeInstance, characteristics).also { pd ->
                    (pd as? PropertyDeclarationStored)?.initialiser = definingExpression
                }
            }.also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    /**
     * David 26 Dec 2026: a stored property says whether it is read only ('val') or read and write ('var'), there is no default;
     * a derived property ('drv') is always read only and says neither.
     */
    private fun checkValOrVar(characteristics: Set<PropertyCharacteristic>, what: String, nodeInfo: SpptDataNodeInfo, sentence: Sentence) {
        val valVar = characteristics.firstOrNull { it == PropertyCharacteristic.READ_ONLY || it == PropertyCharacteristic.READ_WRITE }
        when {
            characteristics.contains(PropertyCharacteristic.DERIVED) -> if (null != valVar) {
                val kw = if (valVar == PropertyCharacteristic.READ_ONLY) "val" else "var"
                issues.error(
                    locationForNode(sentence, nodeInfo.node), null,
                    "$what is derived, so it is always read only and takes neither 'val' nor 'var'",
                    "Remove '$kw' (see 'Read-only and writable properties' in the types documentation)."
                )
            }

            null == valVar -> issues.error(
                locationForNode(sentence, nodeInfo.node), null,
                "$what must say whether it is read only or can be changed",
                "Write 'val' (read only) or 'var' (read and write) before its name (see 'Read-only and writable properties' in the types documentation)."
            )

            else -> Unit
        }
    }

    /** adds [tp] to [owner], or reports an error when [owner] already has a type parameter with its name (the first is kept) */
    private fun addTypeParameterOrReport(owner: TypeDefinition, tp: TypeParameter, nodeInfo: SpptDataNodeInfo, sentence: Sentence) {
        when {
            owner.typeParameters.any { it.name == tp.name } -> issues.error(
                locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_011_DUPLICATE_TYPE_PARAMETER,
                "Type parameter '${tp.name.value}' of '${owner.qualifiedName.value}' is already declared"
            )

            else -> owner.addTypeParameter(tp)
        }
    }

    // method = 'fun' name '(' [methodParameter / ',']* ')' ':' typeReference definingExpression? ;
    private fun method(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (StructuredType) -> MethodDefinition? {
        val name = MethodName(children[1] as String)
        val params = (children[3] as List<Any>).toSeparatedList<Any, Triple<String, TypeRefInfo, String?>, String>().items
        val returnRef = (children[6] as TypeReference).toTypeRefInfo()
        // issue #84 (TE9): an agl expression body; without one the method is implemented by a Kotlin mapping
        val body = children[7] as String?
        return { owner: StructuredType ->
            when {
                // as TD1: an issue, not an exception; the first declaration is kept
                null != owner.findOwnedMethodOrNull(name) -> {
                    issues.error(locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_012_DUPLICATE_METHOD, "Method '${name.value}' of '${owner.qualifiedName.value}' is already declared")
                    null
                }

                else -> {
                    val pds = params.map { (pn, pt, dv) -> ParameterDefinitionSimple(TmParameterName(pn), pt.toTypeInstance(owner), dv) }
                    when (body) {
                        null -> owner.appendMethodPrimitive(name, pds, returnRef.toTypeInstance(owner), "")
                        else -> owner.appendMethodDerived(name, pds, returnRef.toTypeInstance(owner), "", body)
                    }.also { m ->
                            pds.forEach { setResolvers(it.typeInstance, owner) }
                            setResolvers(m.returnType, owner)
                            setLocationFor(m, nodeInfo, sentence)
                        }
                }
            }
        }
    }

    // methodParameter = name ':' typeReference defaultValue? ; (DP32.10a: a default, only in a first declaration)
    private fun methodParameter(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Triple<String, TypeRefInfo, String?> =
        Triple(children[0] as String, (children[2] as TypeReference).toTypeRefInfo(), children[3] as String?)

    // characteristics = cmp_ref? val_var? str_drv? 'idn'? ;  (a fixed order, so e.g. stored and derived can't both be given)
    private fun characteristics(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Set<PropertyCharacteristic> {
        val cmpRef = children[0] as PropertyCharacteristic?
        val valVar = children[1] as PropertyCharacteristic?
        val strDrv = children[2] as PropertyCharacteristic?
        val idn = (children[3] as String?)?.let { PropertyCharacteristic.IDENTITY }
        return listOfNotNull(cmpRef, valVar, strDrv, idn).toSet()
    }

    // str_drv = 'str' | 'drv' ;
    private fun str_drv(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PropertyCharacteristic =
        when (children[0] as String) {
            "str" -> PropertyCharacteristic.STORED
            "drv" -> PropertyCharacteristic.DERIVED
            else -> error("Value not allowed '${children[0]}'")
        }

    // val_var = 'val' | 'var' ;
    private fun val_var(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PropertyCharacteristic =
        when (children[0] as String) {
            "val" -> PropertyCharacteristic.READ_ONLY
            "var" -> PropertyCharacteristic.READ_WRITE
            else -> error("Value not allowed '${children[0]}'")
        }

    // override typeArgumentFieldName = name ;
    private fun typeArgumentFieldName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        children[0] as String

    // override possiblyQualifiedName = [name / '.']+ ;
    private fun possiblyQualifiedName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PossiblyQualifiedName =
        (children as List<String>).joinToString(separator = "").asPossiblyQualifiedName

    // name = IDENTIFIER | GENERATED_NAME ;
    private fun name(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        children[0] as String

    // a supertype: its type arguments may be type parameters of [contextType] (A3), nullable, tuple or union types
    private fun createTypeInstance(ns: TypesNamespace, contextType: TypeDefinition, tInfo: TypeRefInfo): TypeInstance =
        tInfo.copy(isNullable = false).toTypeInstance(contextType)

    // association = 'association' '{' associationEnd associationEnd '}' ;
    private fun association(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AssociationInfo {
        val ends = listOf(children[2] as AssociationEndInfo, children[3] as AssociationEndInfo)
        return AssociationInfo(ends, locationForNode(sentence, nodeInfo.node))
    }

    // associationEnd = 'end' 'owned'? characteristics IDENTIFIER ':' typeReference ;
    private fun associationEnd(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AssociationEndInfo {
        val owned = null != children[1]
        val characteristics = children[2] as Set<PropertyCharacteristic>
        val name = children[3] as String
        val typeRef = (children[5] as TypeReference).toTypeRefInfo()
        checkValOrVar(characteristics, "Association end '$name'", nodeInfo, sentence)
        return AssociationEndInfo(owned, characteristics, name, typeRef)
    }

    /**
     * An end type is a data type without type parameters, possibly nullable, or a List, Set, OrderedSet, Bag or Collection of one (TYP-013);
     * at most one end is 'cmp' (TYP-052) and the opposite of a 'cmp' end is single-valued (TYP-053, DP79a); an end's name does not clash with
     * a property or association-owned end of the type that gets it, its supertypes or its subtypes (TYP-054, W16 a). A subtype's property with
     * the name of a class-owned end redefines that end (checked by TYP-055). If any of these fails the association is not created.
     */
    private fun createAssociation(domain: TypesDomain, ns: TypesNamespace, info: AssociationInfo) {
        val ends = info.ends.map { e ->
            val (elementRef, collectionTypeName) = when (e.typeRef.args.size) {
                0 -> Pair(e.typeRef, null)
                1 -> Pair(e.typeRef.args[0], e.typeRef.name)
                else -> {
                    issues.error(info.location, TypesIssues.TYP_013_ASSOCIATION_END_TYPE, "Association end '${e.name}': type '${e.typeRef.name.value}' is not a data type or a collection of one")
                    return
                }
            }
            if (null != collectionTypeName && collectionTypeName.simpleName.value !in ASSOCIATION_END_COLLECTIONS) {
                issues.error(info.location, TypesIssues.TYP_013_ASSOCIATION_END_TYPE, "Association end '${e.name}': '${collectionTypeName.value}' is not one of ${ASSOCIATION_END_COLLECTIONS.joinToString { "'$it'" }}")
                return
            }
            val endType = domain.findTypeDefinitionOrNull(ns, elementRef.name) as? DataType
            if (null == endType || elementRef.args.isNotEmpty() || elementRef.unionAlternatives.isNotEmpty()) {
                issues.error(info.location, TypesIssues.TYP_013_ASSOCIATION_END_TYPE, "Association end '${e.name}': type '${elementRef.name.value}' is not found or is not a data type")
                return
            }
            if (endType.typeParameters.isNotEmpty()) {
                issues.error(info.location, TypesIssues.TYP_013_ASSOCIATION_END_TYPE, "Association end '${e.name}': type '${elementRef.name.value}' has type parameters, an end type may not have any")
                return
            }
            AssociationEnd(PropertyName(e.name), endType, elementRef.isNullable, collectionTypeName, e.characteristics, true, e.ownedByAssociation)
        }
        val cmpEnds = ends.filter { PropertyCharacteristic.COMPOSITE in it.characteristics }
        if (cmpEnds.size > 1) {
            issues.error(info.location, TypesIssues.TYP_052_TWO_CMP_ENDS, "Association ends '${ends[0].endName.value}' and '${ends[1].endName.value}' are both 'cmp': each object would own the other")
            return
        }
        cmpEnds.firstOrNull()?.let { c ->
            val opposite = ends.first { it !== c }
            if (null != opposite.collectionTypeName) {
                issues.error(
                    info.location, TypesIssues.TYP_053_CMP_OPPOSITE_NOT_SINGLE,
                    "Association end '${opposite.endName.value}' is the opposite of the 'cmp' end '${c.endName.value}' and must hold one object, it is a '${opposite.collectionTypeName.value}': a '${c.endType.name.value}' would have several owners"
                )
                return
            }
        }
        val clashes = endNameClashes(domain, ends)
        if (clashes.isNotEmpty()) {
            clashes.forEach { issues.error(info.location, TypesIssues.TYP_054_END_NAME_CLASH, it) }
            return
        }
        ns.findOwnedAssociationForEndOrCreate(ends)
    }

    /** W16 (a): the name of each end against the type at the other end, its supertypes and subtypes, and against the other end */
    private fun endNameClashes(domain: TypesDomain, ends: List<AssociationEnd>): List<String> {
        val result = mutableListOf<String>()
        val allTypes = domain.namespace.flatMap { it.ownedTypes }.filterIsInstance<StructuredType>()
        fun related(a: TypeDefinition, b: TypeDefinition) = a == b || a.conformsTo(b) || b.conformsTo(a)
        ends.forEachIndexed { i, end ->
            val gets = ends[1 - i].endType
            val name = end.endName
            val what = "Association end '${name.value}'"
            val inherited = gets.findAllPropertyOrNull(name)
            when {
                null != inherited -> result.add("$what clashes with property '${name.value}' of '${inherited.owner.qualifiedName.value}', which '${gets.qualifiedName.value}' has")
                else -> {
                    val sub = allTypes.firstOrNull { it != gets && it.conformsTo(gets) && null != it.findOwnedPropertyOrNull(name) }
                    // a subtype's property of that name redefines a class-owned end (TYP-055); an association-owned end cannot be redefined
                    if (null != sub && end.ownedByAssociation) result.add("$what clashes with property '${name.value}' of '${sub.qualifiedName.value}', a subtype of '${gets.qualifiedName.value}'")
                    val ownedClash = domain.namespace.flatMap { it.association }.flatMap { it.ownedProperty }
                        .firstOrNull { it.name == name && related(it.owner, gets) }
                    if (null != ownedClash) result.add("$what clashes with the association-owned end '${name.value}' of '${ownedClash.owner.qualifiedName.value}'")
                }
            }
        }
        if (ends[0].endName == ends[1].endName && related(ends[0].endType, ends[1].endType)) {
            result.add("The two ends of the association are both named '${ends[0].endName.value}', on related types '${ends[1].endType.qualifiedName.value}' and '${ends[0].endType.qualifiedName.value}'")
        }
        return result
    }

    private companion object {
        val ASSOCIATION_END_COLLECTIONS = listOf("List", "Set", "OrderedSet", "Bag", "Collection")
    }

}