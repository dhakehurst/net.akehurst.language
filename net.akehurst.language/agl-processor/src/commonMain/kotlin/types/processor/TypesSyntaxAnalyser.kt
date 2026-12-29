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

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("Base") to BaseSyntaxAnalyser()
    )

    override val embeddedSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        AglExpressions.defaultTargetGrammar.qualifiedName to ExpressionsSyntaxAnalyser()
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
        super.register(this::dataDefinition)
        super.register(this::typeParameterList)
        super.register(this::supertypes)
        super.register(this::constructor)
        super.register(this::constructorParameter)
        super.register(this::defaultValue)
        super.register(this::expression)
        super.register(this::property)
        super.register(this::method)
        super.register(this::methodParameter)
        super.register(this::characteristics)
        super.register(this::cmp_ref)
        super.register(this::val_var)
        super.register(this::str_drv)
        super.register(this::typeReference)
        super.register(this::typeReferenceItem)
        super.register(this::namedTypeReference)
        super.register(this::groupedTypeReference)
        super.register(this::typeArgumentList)
        super.register(this::typeArgument)
        super.register(this::typeArgumentName)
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
        val cParam = children[4] as (TypeDefinition) -> ParameterDeclaration
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            ValueTypeSimple(namespace, name).also { vt ->
                setLocationFor(vt, nodeInfo, sentence)
                supertypes.forEach { st ->
                    val ti = createTypeInstance(namespace, vt, st)
                    vt.addSupertype(ti)
                }
                vt.addConstructor(listOf(cParam.invoke(vt)))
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
        val tr = children[3] as TypeRefInfo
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

    // interfaceDefinition = 'interface' IDENTIFIER typeParameterList? supertypes? interfaceBody? ;
    private fun interfaceDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (namespace: TypesNamespace) -> InterfaceType? {
        val name = SimpleName(children[1] as String)
        val tParams = children[2] as List<String>? ?: emptyList()
        val supertypes = children[3] as List<TypeRefInfo>? ?: emptyList()
        val body = children[4] as Pair<List<((InterfaceType) -> PropertyDeclaration)>, List<(StructuredType) -> MethodDefinition?>>?
        val property = body?.first ?: emptyList()
        val methods = body?.second ?: emptyList()
        return newType(name, nodeInfo, sentence) { namespace: TypesNamespace ->
            InterfaceTypeSimple(namespace, name).also { ift ->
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
        return (children[1] as List<Any>).toSeparatedList<Any, TypeRefInfo, String>().items
    }

    // constructor = 'constructor' '(' [constructorParameter / ',']* ')' ;
    private fun constructor(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<(TypeDefinition) -> ParameterDeclaration> =
        (children[2] as List<Any>).toSeparatedList<Any, (TypeDefinition) -> ParameterDeclaration, String>().items

    // constructorParameter = characteristics IDENTIFIER ':' typeReference defaultValue? ;
    private fun constructorParameter(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (TypeDefinition) -> ParameterDeclaration {
        val characteristics = children[0] as Set<PropertyCharacteristic>
        val name = TmParameterName(children[1] as String)
        val typeRef = children[3] as TypeRefInfo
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

    // expression = Expressions::expression ;
    private fun expression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[0] as Expression

    // property = characteristics IDENTIFIER ':' typeReference ; //TODO: grammarIndex !
    private fun property(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (StructuredType) -> PropertyDeclaration {
        val characteristics = children[0] as Set<PropertyCharacteristic>
        val name = PropertyName(children[1] as String)
        val typeRef = children[3] as TypeRefInfo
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
                // as the types builder does (derivedPropertyOf), the expression is not part of the text
                characteristics.contains(PropertyCharacteristic.DERIVED) -> owner.appendPropertyDerived(name, typeInstance, "", "")
                else -> owner.appendPropertyStored(name, typeInstance, characteristics)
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

    // method = 'fun' name '(' [methodParameter / ',']* ')' ':' typeReference ;
    private fun method(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (StructuredType) -> MethodDefinition? {
        val name = MethodName(children[1] as String)
        val params = (children[3] as List<Any>).toSeparatedList<Any, Triple<String, TypeRefInfo, String?>, String>().items
        val returnRef = children[6] as TypeRefInfo
        return { owner: StructuredType ->
            when {
                // as TD1: an issue, not an exception; the first declaration is kept
                null != owner.findOwnedMethodOrNull(name) -> {
                    issues.error(locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_012_DUPLICATE_METHOD, "Method '${name.value}' of '${owner.qualifiedName.value}' is already declared")
                    null
                }

                else -> {
                    val pds = params.map { (pn, pt, dv) -> ParameterDefinitionSimple(TmParameterName(pn), pt.toTypeInstance(owner), dv) }
                    owner.appendMethodPrimitive(name, pds, returnRef.toTypeInstance(owner), "")
                        .also { m ->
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
        Triple(children[0] as String, children[2] as TypeRefInfo, children[3] as String?)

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

    // cmp_ref = 'cmp' | 'ref' ;
    private fun cmp_ref(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PropertyCharacteristic =
        when (children[0] as String) {
            "cmp" -> PropertyCharacteristic.COMPOSITE
            "ref" -> PropertyCharacteristic.REFERENCE
            else -> error("Value not allowed '${children[0]}'")
        }

    // val_var = 'val' | 'var' ;
    private fun val_var(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PropertyCharacteristic =
        when (children[0] as String) {
            "val" -> PropertyCharacteristic.READ_ONLY
            "var" -> PropertyCharacteristic.READ_WRITE
            else -> error("Value not allowed '${children[0]}'")
        }

    // typeReference = [typeReferenceItem / '|']+ ;
    private fun typeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeRefInfo {
        val items = (children as List<Any>).toSeparatedList<Any, TypeRefInfo, String>().items
        return when (items.size) {
            1 -> items[0]
            else -> {
                // 'A | B?' is the union '(A | B)?', but does not read like it (David 26 Dec 2026)
                if (items.any { it.isNullable && it.isUnion.not() }) {
                    issues.warn(locationForNode(sentence, nodeInfo.node), TypesIssues.TYP_015_NULLABLE_UNION_ALTERNATIVE, "A '?' on one alternative makes the whole union nullable")
                }
                TypeRefInfo(items[0].name, emptyList(), false, unionAlternatives = items)
            }
        }
    }

    // typeReferenceItem = namedTypeReference | groupedTypeReference ;
    private fun typeReferenceItem(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeRefInfo =
        children[0] as TypeRefInfo

    // groupedTypeReference = '(' typeReference ')' '?'? ;
    private fun groupedTypeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeRefInfo {
        val tr = children[1] as TypeRefInfo
        val isNullable = (children[3] as String?) != null
        return if (isNullable) tr.copy(isNullable = true) else tr
    }

    // namedTypeReference = possiblyQualifiedName typeArgumentList? '?'? ;
    private fun namedTypeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeRefInfo {
        val pqn = children[0] as PossiblyQualifiedName
        val typeArgumentList = children[1] as List<TypeRefInfo>?
        val isNullable = (children[2] as String?) != null
        val tr = TypeRefInfo(pqn, typeArgumentList ?: emptyList(), isNullable, hasTypeArgumentList = null != typeArgumentList)//.also { locationMap[it] = nodeInfo.node.locationIn(sentence) }
        return tr
    }

    //typeArgumentList = '<' [ typeArgument / ',']* '>' ;
    private fun typeArgumentList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<TypeRefInfo> {
        val list = (children[1] as List<Any>).toSeparatedList<Any, TypeRefInfo, String>().items
        return list
    }

    // typeArgument = typeArgumentName? typeReference ;
    private fun typeArgument(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeRefInfo {
        val argName = children[0] as Pair<PropertyCharacteristic?, String>?
        val typeRef = children[1] as TypeRefInfo
        return typeRef.copy(argName = argName?.second, argCharacteristics = setOfNotNull(argName?.first))
    }

    // typeArgumentName = cmp_ref? name ':' ;
    private fun typeArgumentName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<PropertyCharacteristic?, String> =
        Pair(children[0] as PropertyCharacteristic?, children[1] as String)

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
        val typeRef = children[5] as TypeRefInfo
        checkValOrVar(characteristics, "Association end '$name'", nodeInfo, sentence)
        return AssociationEndInfo(owned, characteristics, name, typeRef)
    }

    /**
     * An end type 'List<A>' (one type argument) is a collection of A, as AssociationEnd.collectionTypeName,
     * any other end type must be a DataType.
     */
    private fun createAssociation(domain: TypesDomain, ns: TypesNamespace, info: AssociationInfo) {
        val ends = info.ends.map { e ->
            val (elementRef, collectionTypeName) = when (e.typeRef.args.size) {
                1 -> Pair(e.typeRef.args[0], e.typeRef.name)
                else -> Pair(e.typeRef, null)
            }
            val endType = domain.findTypeDefinitionOrNull(ns, elementRef.name) as? DataType
            if (null == endType) {
                issues.error(info.location, TypesIssues.TYP_013_ASSOCIATION_END_TYPE, "Association end '${e.name}': type '${elementRef.name.value}' is not found or is not a data type")
                return
            }
            AssociationEnd(PropertyName(e.name), endType, elementRef.isNullable, collectionTypeName, e.characteristics, true, e.ownedByAssociation)
        }
        ns.findOwnedAssociationForEndOrCreate(ends)
    }

}