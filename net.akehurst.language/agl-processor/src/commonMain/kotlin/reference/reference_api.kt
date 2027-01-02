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

package net.akehurst.language.reference.api

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.kotlinx.utils.ResolvableReference


interface CrossReferenceDomain : Domain<CrossReferenceNamespace, DeclarationsForNamespace> {

    /** the references definitions of this domain (as written), in namespace order */
    val declarationsForNamespace: List<DeclarationsForNamespace>

    /**
     * The lines the language uses (Definition refdef, q29b): the flat form of its target references definition, as the definitions that contribute lines
     * (extended ones first, also of other languages), each without the lines an 'override' replaces. Every lookup below reads these.
     * Without extensions, and with one definition, it is [declarationsForNamespace].
     */
    val flatDefinition: List<DeclarationsForNamespace> get() = declarationsForNamespace

    fun findDeclarationsForNamespaceByQualifiedNameOrNull(namespaceQualifiedName: QualifiedName): DeclarationsForNamespace?

    fun isScopeDefinedForName(possiblyQualifiedTypeName: PossiblyQualifiedName): Boolean
    fun referencesForName(possiblyQualifiedTypeName: PossiblyQualifiedName): List<ReferenceExpression>
    fun referenceForProperty(typeQualifiedName: QualifiedName, propertyName: String): List<QualifiedName> //TODO: strProp: PropertyName
    fun identifyingExpressionForName(scopeForTypeName: SimpleName, possiblyQualifiedTypeName: PossiblyQualifiedName): Expression?

    /**
     * true if a scope is defined for the type, or for a type that it conforms to (supertype or union type).
     */
    fun isScopeDefinedFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): Boolean

    /**
     * Find how an element of type 'typeQualifiedName' is identified in the scope created by an element of type 'scopeForTypeQualifiedName'.
     * Declared type names match by type conformance (supertypes and union types).
     *  - an 'identify' inside a 'scope' block wins over a top-level 'identify'
     *  - the nearest scope type wins, then the nearest identified type
     *  - top-level 'identify' applies in every scope (including the root scope)
     *  - more than one candidate in the result means the lookup is ambiguous
     *
     * @param scopeForTypeQualifiedName type of the element that created the scope, CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME for the root scope
     */
    fun identifyingExpressionFor(typesDomain: TypesDomain, scopeForTypeQualifiedName: QualifiedName, typeQualifiedName: QualifiedName): CrossReferenceMatch<Identifiable>

    /**
     * Every 'identify' declaration that can identify an element of type 'typeQualifiedName' in some scope:
     * those of every 'scope' block and the top-level ones, whose declared type the type conforms to.
     * An element created outside semantic analysis (e.g. by a transform) evaluates each of them when it is constructed,
     * because the scope it will be in is not known until it is given a container.
     */
    fun allIdentifiablesFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): List<Identifiable>

    /**
     * The reference expressions that apply to the type, from every 'in' block whose type the given type conforms to.
     * When several blocks give a reference for the same property (or collection), the nearest type wins.
     * One item per property (or collection), with more than one candidate if ambiguous.
     */
    fun referencesFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): List<CrossReferenceMatch<ReferenceExpression>>

    /**
     * the 'import' and 'inherit' declarations of the scope created by an element of the type, found by type conformance
     */
    fun scopeImportsFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): List<ScopeImport>

    /**
     * the top-level 'import-into-scope' declarations: an element whose type conforms to the 'ofType' of one of them
     * imports into the scope that it is in (see ScopeImport.intoScope)
     */
    fun importsIntoScope(typesDomain: TypesDomain): List<ScopeImport>

    /** the 'global-prefix' of the namespace block that holds 'declaration' (a ReferenceExpression of the domain), null if it has none */
    fun globalPrefixFor(typesDomain: TypesDomain, declaration: Any): String? = null

    /**
     * the 'globally-identify' declaration for an element of the type, found by type conformance: the exact type first, then the nearest supertype.
     * Empty if there is none (the element's global identity is the one deduced from scopes), more than one candidate if ambiguous.
     */
    fun globalIdentifyingExpressionFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): CrossReferenceMatch<GlobalIdentifiable> = CrossReferenceMatch.none()

    /**
     * identity design v5.1 rule 9: true if a reference to the type written without 'by' is looked up through the identity index
     * (the type's identity is a 'globally-identify', and no 'refer-to' line names it or a subtype), false if by names in scopes
     */
    fun isLookedUpByIdentityIndex(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): Boolean = false
}

/**
 * Result of a lookup by type conformance.
 * Empty: nothing found. One candidate: found. More than one candidate: ambiguous.
 */
data class CrossReferenceMatch<T>(
    val candidates: List<T>
) {
    companion object {
        fun <T> none() = CrossReferenceMatch<T>(emptyList())
    }

    val isAmbiguous: Boolean get() = candidates.size > 1
    val singleOrNull: T? get() = candidates.singleOrNull()
}

/** a namespace of references definitions ('references Name { ... }', q29b.3) */
interface CrossReferenceNamespace : Namespace<DeclarationsForNamespace>

/** 'type-union name = A | B | ...': the declaration a UnionType is made from (TP22) */
interface TypeGroup {
    val name: SimpleName
    val typeDefinition: List<ResolvableReference<ReferenceKey, TypeDefinition>>

    /** 'override type-union b.N = ...' (q29b.5): replaces the union 'N' of an extended references definition, whose qualified name [overriddenName] gives */
    val isOverride: Boolean get() = false

    /** the name as written after 'override type-union' (may be qualified); [name] is its last part */
    val overriddenName: PossiblyQualifiedName get() = name
}

/**
 * A references definition, 'references Name : A, B { ... }' in a namespace (q29b.3, q29b.4, David 1 January 2027).
 * Its qualified name (namespace and name) is the types namespace its lines read, as namespace N with grammar G gives the types namespace N.G.
 */
interface DeclarationsForNamespace : Definition<DeclarationsForNamespace> {

    /** the references definitions this one extends (': A, B'), found in the same text or among those of the registered languages */
    val extends: List<DefinitionReference<DeclarationsForNamespace>> get() = emptyList()

    val importedNamespaces: List<Import>

    /**
     * one per type (the root scope first), see [findOwnedScopeDefinitionForTypeOrNull]
     */
    val scopeDefinition: List<ScopeDefinition>

    fun findOwnedScopeDefinitionForTypeOrNull(scopeForTypeName: PossiblyQualifiedName): ScopeDefinition? =
        scopeDefinition.firstOrNull { it.scopeForType.key.asPossiblyQualifiedName == scopeForTypeName }
    val references: List<ReferenceDefinition>

    /**
     * 'type-union N = A | B | ...', used in 'refers-to' and 'of-type'.
     * The references semantic analyser makes a UnionType of its types (in a types namespace private to the
     * references definition), and a name written in 'refers-to' or 'of-type' refers to that UnionType (TP22).
     */
    val typeGroup: List<TypeGroup> get() = emptyList()

    fun findOwnedTypeGroupOrNull(name: SimpleName): TypeGroup? = typeGroup.firstOrNull { it.name == name }

    /**
     * 'global-prefix '$'': a referring name (a qualified name, as a list of parts) whose first part is this prefix
     * is looked up from the root scopes only, without the prefix part (e.g. KerML/SysML '$::A::B', C# 'global::System').
     * null if there is none. It applies to every reference of this namespace block.
     */
    val globalPrefix: String? get() = null

    /**
     * 'globally-identify T by e': the declared global identities of this namespace block (top-level lines only)
     */
    val globalIdentifiable: List<GlobalIdentifiable> get() = emptyList()

    /** 'shared T' lines of this namespace block (identity design rule 8) */
    val sharedDeclaration: List<SharedDeclaration> get() = emptyList()

    val isEmpty: Boolean

    fun isScopeDefinedFor(typeName: SimpleName): Boolean

    /**
     * Is the property inTypeName.propertyName a reference ?
     *
     * @param inTypeName name of the asm type in which contains the property
     * @param propertyName name of the property that might be a reference
     */
    //fun isReference(inTypeName: String, propertyName: String): Boolean

    /**
     * The list of reference-expressions defined for the given type
     */
    fun referencesFor(typeName: SimpleName): List<ReferenceExpression>

    fun referenceForPropertyOrNull(typeName: SimpleName, propertyName: String): ReferenceExpression?

    /**
     *
     * Find the expression that identifies the given type in the given scope
     *
     * @param scopeForTypeName name of the type whoes scope to look in
     * @param typeName name of the type to get an expression for
     */
    fun identifyingExpressionFor(scopeForTypeName: SimpleName, typeName: SimpleName): Expression?

}

interface ReferenceDefinition  : Formatable {
    /** 'in T': the type in which the properties are references */
    val inType: ResolvableReference<ReferenceKey, TypeDefinition>
    val referenceExpressionList: List<ReferenceExpression>
}

interface ScopeDefinition : Formatable {
    /** 'scope T': the type whose elements own the scope; the root scope has the key CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last, which refers to no type */
    val scopeForType: ResolvableReference<ReferenceKey, TypeDefinition>
    val identifiables: List<Identifiable>

    /**
     * other scopes whose items are also visible in this scope ('import' and 'inherit')
     */
    val scopeImports: List<ScopeImport> get() = emptyList()
}

/**
 * 'globally-identify T by e': the global identity (semantic path) of an element of type T is the value of 'e', a List<String>,
 * instead of the identity deduced from scopes (the names of the scope-owning elements it is in, then its own name).
 * It is the element's identity only: where the element is found by name (its scopes) does not change.
 * It is evaluated after the references are resolved, so 'e' may use them.
 */
/** 'shared T' (identity design rule 8): T and its subtypes are shared, without a new identity definition */
interface SharedDeclaration : Formatable {
    val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>
}

interface GlobalIdentifiable : Formatable {
    val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>
    val identifiedBy: Expression

    /** marked 'override' (q29b.5): replaces the line with the same key of an extended references definition */
    val isOverride: Boolean get() = false
}

interface Identifiable  : Formatable {
    val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>

    /** the first of [identifiedByAlternatives], derived: only the list holds it (David 1 January 2027) */
    val identifiedBy: Expression get() = identifiedByAlternatives.first()

    /**
     * identity design v5.1 (decided 31 December 2026; Q1, David 1 January 2027): true for a 'refer-to T by e1 | e2 ...' line, which gives
     * names to find an object by (lookup only, rule 9) and no identity; false for an 'identify T by e' line, which declares the identity (rule 1)
     * and, where the identity is exactly one String, is also a name to find the object by. Only 'refer-to' lines have alternatives, 'in-scope',
     * 'visibility', 'alias-for' and 'entry'.
     */
    val referTo: Boolean get() = false

    /** 'identify shared T by e' (rule 8): objects of the same runtime type with equal qualified identities are parts of one */
    val shared: Boolean get() = false

    /** marked 'override' (q29b.5): replaces the line with the same key of an extended references definition */
    val isOverride: Boolean get() = false

    /**
     * 'identify T by a | b': the identifying expressions, in order (identifiedBy is the first).
     * The first that has a value for an element is its name (for its scope and path),
     * the values of the others are further names by which the element is found in the same scope.
     */
    val identifiedByAlternatives: List<Expression>

    /**
     * evaluated on the identified element, gives 'public', 'protected' or 'private', anything else is 'public'
     */
    val visibility: Expression? get() = null

    /**
     * if not null, the identified element is an alias,
     * a reference to it resolves to the element that this navigation (a reference property of the alias) refers to
     */
    val aliasFor: NavigationExpression? get() = null

    /**
     * 'identify T by e entry x': if not null, evaluated on the identified element it gives the entry of the element's scope items:
     * the object that stands for the name in the scope (e.g. a declaration that wraps the named element).
     * Without it, the entry is the identified element itself (for an alias, the alias).
     * 'refers-to entry T' and 'import ... entry' use the entry instead of the element a reference resolves to.
     */
    val entry: Expression? get() = null

    /**
     * 'identify T by e in-scope p': if not null, evaluated on the identified element it gives a name path (a String or a List of Strings),
     * the element is added to the scope reached by that path from the scope it would otherwise be added to (each part a child scope, created if needed),
     * instead of to that scope. For a language whose elements name their owner rather than being contained in it.
     * Scopes with the same path in different sentences are one namespace, so the owner may be in another sentence.
     */
    val inScope: Expression? get() = null
}

enum class ScopeImportKind {
    /** 'import ... members-of' : the items in the scope of the referred element are visible */
    IMPORT_MEMBERS,

    /** 'import ... element' : the referred element itself is visible, by its own name */
    IMPORT_ELEMENT,

    /** 'import ... entry' : the scope items whose entry ('identify ... entry x', else the element itself) is the referred object are visible, by their names */
    IMPORT_ENTRY,

    /** 'inherit ... members-of' : the items in the scope of the referred element are visible, also from outside (via qualified names) */
    INHERIT
}

/**
 * 'import' 'forall' elements ofType? ('members-of' | 'element') target recursive? visibility? ('when' condition)?
 * 'import-into-scope' ofType ('members-of' | 'element') target recursive? visibility? ('when' condition)?   (top-level)
 * 'inherit' 'forall' elements ofType? 'members-of' target ('when' condition)?
 * 'inherit' 'named' a.b.c ('when' condition)?
 * 'inherit' 'by-position' ('when' condition)?
 *
 * 'elements' is evaluated on the element that owns the scope, 'target' (a reference property) and the other expressions on each of the resulting elements.
 * For 'inherit named', 'named' is the qualified name of the inherited element (looked up from the root scopes of the context)
 * and the condition is evaluated on the element that owns the scope.
 */
interface ScopeImport : Formatable {
    val kind: ScopeImportKind
    val elements: Expression

    /** 'of-type A | B' as written: each refers to a TypeDefinition; the name of a type union refers to the UnionType made from it (TP22) */
    val ofType: List<ResolvableReference<ReferenceKey, TypeDefinition>>

    /**
     * the types of 'ofType' that are resolved, each type union (its UnionType) replaced by its types, transitively:
     * only the elements that conform to one of these are selected (when 'ofType' is empty, all elements are)
     */
    val ofTypeDefinition: List<TypeDefinition>
    val target: NavigationExpression

    /** if it evaluates to true, the items of nested scopes are also visible */
    val recursive: Expression?

    /** gives 'public' or 'private' (anything else is 'public'); a 'public' import is also visible from outside */
    val visibility: Expression?

    /** if not null, the import/inherit applies only when the condition is true */
    val condition: Expression? get() = null

    /** 'inherit named a.b.c': the names of the qualified name of the inherited element ('elements' and 'target' are not used); null for the 'forall' forms */
    val named: List<String>? get() = null

    /**
     * 'import-into-scope': declared at the top level, on the side of the importing element rather than of the scope.
     * Each element whose type conforms to 'ofType' is an import of the scope that it is in (the scope of the element that owns it, as for 'identify');
     * 'target' and the other expressions are evaluated on that element ('elements' is '\$self').
     */
    val intoScope: Boolean get() = false

    /**
     * 'inherit by-position': the element that owns the scope (X) inherits the members of the element at the same position as X in each scope
     * that the owner of X (the element whose scope X is in) inherits.
     * The items counted are those for which the condition holds (all items if there is none), in sentence order;
     * X takes part only if the condition holds for X ('elements' and 'target' are not used).
     * E.g. (SysML/KerML) a parameter redefines the parameter at the same position of each general of its owning type.
     */
    val byPosition: Boolean get() = false
}

interface ReferenceExpression  : Formatable {

}

interface ReferenceExpressionProperty : ReferenceExpression {
    /**
     * navigation to the property that is a reference
     */
    val referringPropertyNavigation: NavigationExpression

    /**
     * the navigation to the property that becomes the reference: referringPropertyNavigation without its trailing method calls.
     * The value looked up is that of the whole referringPropertyNavigation
     * (e.g. 'property name.removeSurrounding("'") refers-to T': the value of name, without surrounding quotes, is looked up, and 'name' becomes the reference)
     */
    val referringPropertyPath: NavigationExpression

    /** 'refers-to A | B' as written: each refers to a TypeDefinition; the name of a type union refers to the UnionType made from it (TP22) */
    val refersTo: List<ResolvableReference<ReferenceKey, TypeDefinition>>

    /**
     * the types of the asm element referred to: those of 'refersTo' that are resolved, each type union (its UnionType) replaced by its types, transitively
     */
    val refersToTypeDefinition: List<TypeDefinition>

    val fromNavigation: NavigationExpression?

    /**
     * 'from \$previous.p else <navigation>': for the first element of a 'forall' (it has no previous element),
     * the reference is looked up in the members of the target of the reference reached by <navigation> from the element of the 'in'
     * (e.g. the base of an expression chain 'f.h'). When <navigation> does not reach a reference, the normal lookup is used.
     */
    val fromElseNavigation: NavigationExpression? get() = null

    /**
     * 'property p refers-to T by e' (identity design v5.1 rule 9): the reference text is matched against the value of 'e' on each candidate target
     * (the objects of T that the reference can see in its scopes), instead of against their names; null: rule 9 default lookup
     * ('refer-to' line, else the identity of T when it is exactly one String, else for 'globally-identify' through the identity index)
     */
    val identifiedBy: Expression? get() = null

    /**
     * 'refers-to entry T': the name is looked up as for 'refers-to', and the reference is set to the entry of the scope item found
     * ('identify ... entry x', else the element itself) instead of the element it stands for; the entry must conform to T
     */
    val refersToEntry: Boolean get() = false

    /** 'from inherited <navigation>': the reference is looked up starting in each scope that the element E reached by <navigation> inherits, in sentence order, outwards from it (first result wins); else outwards from E (never in E's own members) */
    val fromInherited: Boolean get() = false

    /**
     * if not null, this reference expression applies only when the condition (evaluated on the referring element) is true.
     * The options of a 'property p when { c -> ... else -> ... }' are seen as reference expressions for the same property
     * ([ReferenceExpressionPropertyWhen.optionAsProperty]), the first that applies is used.
     */
    val condition: Expression? get() = null

    /** the position of this reference expression in the options of a 'property p when { ... }' (one of [ReferenceExpressionPropertyWhen.optionAsProperty]), -1 if it is not an option of one */
    val whenOptionIndex: Int get() = -1

    /** marked 'override' (q29b.5): replaces the line for the same property of an extended references definition */
    val isOverride: Boolean get() = false
}

/**
 * 'property p when { c1 -> refers-to A  else -> refers-to B }': the navigation 'p' is written once and owned once, by this object,
 * which holds the options in order (David 1 January 2027: one object per 'when', so that the navigation has one owner)
 */
interface ReferenceExpressionPropertyWhen : ReferenceExpression {
    val referringPropertyNavigation: NavigationExpression

    /** the options, in order; 'else' (no condition) may only be the last */
    val option: List<ReferenceWhenOption>

    /**
     * each option seen as a reference expression for the property, in order, with its condition and its position (derived: these views share
     * the navigation of this object and the parts of the options, they are not part of the model)
     */
    val optionAsProperty: List<ReferenceExpressionProperty>

    /** marked 'override' (q29b.5): replaces the line for the same property of an extended references definition */
    val isOverride: Boolean get() = false
}

/** one option of a 'property p when { ... }': 'c -> refers-to ...', or 'else -> refers-to ...' (no condition) */
interface ReferenceWhenOption : Formatable {
    /** the condition, evaluated on the referring element; null for 'else' */
    val condition: Expression?

    /** as [ReferenceExpressionProperty.refersTo] */
    val refersTo: List<ResolvableReference<ReferenceKey, TypeDefinition>>

    /** as [ReferenceExpressionProperty.refersToTypeDefinition] */
    val refersToTypeDefinition: List<TypeDefinition>
    val fromNavigation: NavigationExpression?
    val fromElseNavigation: NavigationExpression?
    val fromInherited: Boolean
    val refersToEntry: Boolean
    val identifiedBy: Expression?
}

/** [this] with each 'property p when { ... }' replaced by its options seen as reference expressions for the property ([ReferenceExpressionPropertyWhen.optionAsProperty]) */
fun List<ReferenceExpression>.withWhenOptions(): List<ReferenceExpression> =
    this.flatMap { if (it is ReferenceExpressionPropertyWhen) it.optionAsProperty else listOf(it) }

interface ReferenceExpressionCollection : ReferenceExpression {
    val expression: Expression

    /** 'of-type A | B' as written: each refers to a TypeDefinition; the name of a type union refers to the UnionType made from it (TP22) */
    val ofType: List<ResolvableReference<ReferenceKey, TypeDefinition>>

    /**
     * the types of 'ofType' that are resolved, each type union (its UnionType) replaced by its types, transitively:
     * only the elements that conform to one of these are selected (when 'ofType' is empty, all elements are)
     */
    val ofTypeDefinition: List<TypeDefinition>
    val referenceExpressionList: List<ReferenceExpression>

    /**
     * 'forall ... when c { ... }': the reference expressions are used only for the elements for which 'c' is true ('c' is evaluated on each element, after 'of-type').
     * null if there is no condition
     */
    val condition: Expression? get() = null
}

