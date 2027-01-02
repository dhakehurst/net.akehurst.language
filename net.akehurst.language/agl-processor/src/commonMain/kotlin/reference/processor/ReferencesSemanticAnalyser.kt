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

package net.akehurst.language.reference.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.agl.semanticAnalyser.laterDuplicateList
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.grammarTypemodel.api.GrammarTypesNamespace
import net.akehurst.language.grammarTypemodel.api.META_INFO_DERIVED_FROM_GRAMMAR
import net.akehurst.language.grammarTypemodel.api.ruleWithoutOwnTypeNoteOrNull
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.types.processor.TypesDefiningExpressions
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.PropertyCallDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.reference.api.ScopeImportKind
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.ReferenceExpression
import net.akehurst.language.reference.api.withWhenOptions
import net.akehurst.language.reference.api.Identifiable
import net.akehurst.language.reference.api.GlobalIdentifiable
import net.akehurst.language.reference.asm.*
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesNamespaceSimple
import net.akehurst.language.types.asm.UnionTypeSimple
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.key
import net.akehurst.language.reference.api.*
import net.akehurst.kotlinx.utils.ResolvableReference

class ReferencesSemanticAnalyser(
) : SemanticAnalyser<CrossReferenceDomain, SentenceContext> {

    companion object {
        /** semantic analysis option: the name of the target references definition (q29b.8), a [PossiblyQualifiedName] */
        const val OPTION_TARGET_CROSS_REFERENCE_NAME = "targetCrossReferenceName"

        /** special values of expressions in references, given by the resolver; their types are not known here */
        private val SPECIAL_VALUES = setOf("\$owner", "\$container", "\$root", "\$previous")

        /** the static types of the special values outside of a 'forall' (EP24): Any, an explicit 'as' is needed to use a property */
        private val SPECIAL_VALUE_TYPES: Map<String, TypeInstance> = SPECIAL_VALUES.associateWith { StdLibDefault.AnyType }
    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _resolvedReferences = mutableListOf<ResolvedReference>()
    // cached
    private var _locationMap: LocationMap? = null
    private var _grammarNamespace: TypesNamespace? = null

    /** the namespace block being checked */
    private var _declarations: DeclarationsForNamespace? = null
    /** type of the element of the 'in' block being checked ('from' and 'else' are evaluated on it, also inside a 'forall') */
    private var _inType: TypeDefinition? = null

    /** DP44a: the element type of a 'forall' over tuples, whose fields its 'property' lines name (a TypeDefinition loses the tuple's fields) */
    private var _forallTupleType: TupleTypeInstance? = null
    /** inside a 'forall', the static type of '\$previous' (the elements the 'forall' selects), EP24 */
    private var _previousType: TypeDefinition? = null
    private var _typeResolver: ExpressionTypeResolver? = null
    private var _typesDomain: TypesDomain? = null
    /** the lookup of the definition being checked over its types domain (identity definitions, rule 9) */
    private var _lookup: CrossReferenceLookup? = null

    override fun clear() {
        _sharedTypesNamespaces.clear()
        _grammarNamespace = null
        _typesDomain = null
        _lookup = null
        _containerTypes.clear()
        _containerTypesNamespace = null
        _locationMap = null
        _issues.clear()
        _resolvedReferences.clear()
    }

    override fun analyse(
        sentenceIdentity:Any?,
        asm: CrossReferenceDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        this._locationMap = locationMap ?: LocationMapDefault()
        val typesDomainItem = options.sentenceContext?.findOwnedItemList { it.value == TypesDomain::class.simpleName } //TODO: use qualified names when supported by kotlin

        if (typesDomainItem!=null && typesDomainItem.isNotEmpty() && typesDomainItem.first().item is TypesDomain) {
            val typesDomain = typesDomainItem.first().item as TypesDomain //TODO: maybe not the first ?
            _typesDomain = typesDomain
            // q29b: the extended references definitions (same text or registered languages), their types, and the flat form of the target
            _sharedTypesNamespaces.clear()
            resolveExtensions(asm, options.sentenceContext)
            shareExtendedTypes(asm, typesDomain)
            flatten(asm, typesDomain, options.other[OPTION_TARGET_CROSS_REFERENCE_NAME] as? PossiblyQualifiedName)
            // the issues of the extensions and the flattening are kept: the first pass of checkAll below is repeated, they are not
            val extensionIssues = _issues.all.toList()
            // EP36/EP37: a property derived from the grammar that refers to something becomes a 'ref' property of the referred to type(s);
            // the referring properties are collected by a first pass, then the definition is checked against the changed types
            _collectReferringProperties = mutableMapOf()
            _collectIdentityValProperties = mutableSetOf()
            checkAll(asm, typesDomain)
            val referring = _collectReferringProperties!!
            val identityVals = _collectIdentityValProperties!!
            _collectReferringProperties = null
            _collectIdentityValProperties = null
            _issues.clear()
            _issues.addAll(extensionIssues)
            _resolvedReferences.clear()
            _containerTypes.clear()
            _containerTypesNamespace = null
            changeToReferenceProperties(referring)
            checkAll(asm, typesDomain)
            changeToValProperties(identityVals)
        } else {
            _issues.raise(
                LanguageIssueKind.WARNING,
                LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                null, ReferencesIssues.REF_026_NO_CONTEXT,
                "No sentence context provided, cannot perform semantic analysis. If you do not want to do semantic analysis then switch it off."
            )
        }

        asm.reportDuplicateDefinitionName(_issues, locationMap, definition = ReferencesIssues.REF_001_NAMESPACE_DEFINED_TWICE)
        checkUniqueNames(asm)
        return SemanticAnalysisResultDefault(_resolvedReferences,_issues)
    }

    /**
     * q29b: each name after ':' is the references definition with that qualified name (a simple name qualified with the namespace, then its imports)
     * in the same text or among the registered languages' (items 'DeclarationsForNamespace' of the sentence context).
     * A registered definition with the qualified name of one of this text is the language's own earlier one, which this text replaces.
     * None is an ERROR, more than one too (the extension is ambiguous, LF4).
     */
    private fun resolveExtensions(asm: CrossReferenceDomain, context: SentenceContext?) {
        val own = asm.declarationsForNamespace
        for (d in own) for (ref in d.extends) {
            val pqn = ref.reference.asPossiblyQualifiedName
            val ns = ref.localNamespace
            val names = when (pqn) {
                is QualifiedName -> listOf(pqn)
                is SimpleName -> (listOf(ns.qualifiedName) + ns.import.map { it.asQualifiedName }).map { pqn.asQualifiedName(it) }
            }
            var found: List<DeclarationsForNamespace> = emptyList()
            for (qn in names) {
                val inText = own.filter { it.qualifiedName == qn }
                val registered = context?.findItemListByQualifiedName(qn.parts.map { it.value }) { itemTypeName ->
                    itemTypeName.value == DeclarationsForNamespace::class.simpleName!! //TODO: use qualified when kotlin.JS supports it
                }?.mapNotNull { it.item as? DeclarationsForNamespace } ?: emptyList()
                found = (inText + registered).fold(mutableListOf()) { acc, x -> if (acc.none { it === x }) acc.add(x); acc }
                if (found.isNotEmpty()) break
            }
            when (found.size) {
                0 -> raiseError(ref, ReferencesIssues.REF_080_EXTENDED_NOT_FOUND, "References '${d.qualifiedName.value}' extends '${pqn.value}', which is not found")
                1 -> (ref as? net.akehurst.language.base.asm.DefinitionReferenceDefault<DeclarationsForNamespace>)?.resolved = found.first()
                else -> raiseError(ref, ReferencesIssues.REF_081_EXTENDED_AMBIGUOUS, "References '${d.qualifiedName.value}' extends '${pqn.value}', which is found more than once: ${found.joinToString { it.qualifiedName.value }}")
            }
        }
    }

    /**
     * q29b.6: an extended definition of another language is shared read-only, with the types namespaces its lines use;
     * they become namespaces of this language's types domain (the same objects, not copies). A namespace of the same name that this language
     * defines itself is an ERROR (two definitions of it).
     */
    private fun shareExtendedTypes(asm: CrossReferenceDomain, typesDomain: TypesDomain) {
        val own = asm.declarationsForNamespace
        val shared = ReferencesExtension.withBases(own).filter { b -> own.none { it === b } }
        if (shared.isEmpty()) return
        val namespaces = ReferencesExtension.typesNamespacesUsedBy(shared)
        for (ns in namespaces) {
            when (val existing = typesDomain.findNamespaceOrNull(ns.qualifiedName)) {
                null -> typesDomain.addNamespace(ns)
                else -> if (existing !== ns) raiseError(
                    null, ReferencesIssues.REF_091_SHARED_TYPES_NAMESPACE_CLASH,
                    "The types namespace '${ns.qualifiedName.value}' of an extended references definition (of another language) is also defined by this language"
                )
            }
            if (typesDomain.findNamespaceOrNull(ns.qualifiedName) === ns) _sharedTypesNamespaces.add(ns)
        }
        typesDomain.resolveImports()
    }

    /** q29b: the flat form of every definition of the text (its problems reported), and of the target, which the lookups read */
    private fun flatten(asm: CrossReferenceDomain, typesDomain: TypesDomain, targetName: PossiblyQualifiedName?) {
        val own = asm.declarationsForNamespace
        // keys hold resolved types: the type references of the definitions of this text are resolved first
        own.forEach { d ->
            val imported = d.importedNamespaces.mapNotNull { typesDomain.findNamespaceOrNull(it.asQualifiedName) }
            d.resolveTypeReferences(typesDomain, ReferencesExtension.typesNamespaceFor(d, typesDomain), imported)
        }
        val flattening = ReferencesFlattening(
            reportFor = own.toSet(),
            isBaseType = { t -> isSharedType(t) },
            report = { at, code, msg, isWarning -> if (isWarning) raiseWarning(at, code, msg) else raiseError(at, code, msg) }
        )
        own.forEach { flattening.flat(it) }
        val crd = asm as? CrossReferenceDomainDefault ?: return
        crd.targetName = targetName
        if (null != targetName && crd.targetDefinitions().isEmpty()) {
            raiseError(
                null, ReferencesIssues.REF_089_TARGET_NOT_FOUND,
                "The target references definition '${targetName.value}' is not a definition of the references text (${own.joinToString { "'${it.qualifiedName.value}'" }})"
            )
        }
        crd.targetFlat(flattening)?.let { crd.setFlatDefinition(it.views) }
    }

    /** derived (from the grammar) referring property -> the referred to types, while collecting (first pass), else null */
    private var _collectReferringProperties: MutableMap<PropertyDeclaration, MutableSet<TypeDefinition>>? = null

    private fun isDerivedFromGrammar(pd: PropertyDeclaration) = "true" == pd.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR]

    /**
     * EP36/EP37 (David 2026-12-05): each derived referring property becomes a 'ref' property whose type is the referred to type
     * (a union of them if several, a List of it for a collection of names is not done: a List<String> value is a qualified name, one reference)
     */
    private fun changeToReferenceProperties(referring: Map<PropertyDeclaration, Set<TypeDefinition>>) {
        referring.forEach { (pd, targets) ->
            val stored = pd as? PropertyDeclarationStored ?: return@forEach
            val owner = pd.owner
            val targetType = when (targets.size) {
                1 -> targets.first().type(isNullable = pd.typeInstance.isNullable)
                else -> {
                    // a union of the referred to types, in the namespace of the owner of the property
                    val ns: TypesNamespace? = owner.namespace
                    val name = SimpleName("\$" + owner.name.value + "_" + pd.name.value)
                    val union = ns?.findOwnedUnionTypeOrCreate(name) { u ->
                        targets.sortedBy { it.qualifiedName.value }.forEach { u.addAlternative(it.type()) }
                    }
                    union?.type(emptyList(), pd.typeInstance.isNullable) ?: StdLibDefault.AnyType
                }
            }
            stored.changeToReference(targetType)
        }
        // a property of a choice supertype that all its alternatives have (EP22) is changed too, when the alternatives' are all changed to the same type
        var changed = true
        while (changed) {
            changed = false
            val supers = referring.keys.flatMap { pd -> (pd.owner as? StructuredType)?.supertypes?.mapNotNull { it.resolvedDefinitionOrNull as? StructuredType } ?: emptyList() }.distinct()
            for (st in supers) {
                for (spd in st.property.filterIsInstance<PropertyDeclarationStored>()) {
                    if (spd.isReference || !isDerivedFromGrammar(spd)) continue
                    val subProps = st.subtypes.mapNotNull { (it.resolvedDefinitionOrNull as? StructuredType)?.findAllPropertyOrNull(spd.name) }
                    val types = subProps.map { it.typeInstance.signature(null, 0).removeSuffix("?") }.distinct()
                    if (subProps.size == st.subtypes.size && subProps.all { it.isReference } && types.size == 1) {
                        val nullable = spd.typeInstance.isNullable || subProps.any { it.typeInstance.isNullable }
                        val t = subProps.first().typeInstance
                        spd.changeToReference(t.resolvedDefinition.type(t.typeArguments, nullable))
                        changed = true
                    }
                }
            }
        }
    }

    /**
     * one 'scope' block, one 'in' block and one 'globally-identify' per type, and one 'type-union' per name, in a references definition
     * (checked here, not by the syntax analyser: 2_architecture/keyed-collections.md KL7); the first is used
     */
    private fun checkUniqueNames(asm: CrossReferenceDomain) {
        asm.declarationsForNamespace.forEach { decl ->
            val nsName = decl.qualifiedName.value
            decl.scopeDefinition.laterDuplicateList { it.scopeForType.key }.forEach {
                _issues.error(_locationMap?.get(it.scopeForType.key.asPossiblyQualifiedName) ?: _locationMap?.get(it), ReferencesIssues.REF_002_DUPLICATE_SCOPE, "There is more than one 'scope ${it.scopeForType.key.asString(".")} { }' block in references '$nsName', only one is allowed for a type", data = null)
            }
            decl.references.laterDuplicateList { it.inType.key }.forEach {
                _issues.error(_locationMap?.get(it.inType.key.asPossiblyQualifiedName) ?: _locationMap?.get(it), ReferencesIssues.REF_003_DUPLICATE_IN, "There is more than one 'in ${it.inType.key.asString(".")} { }' block in references '$nsName', only one is allowed for a type", data = null)
            }
            decl.typeGroup.laterDuplicateList { it.name }.forEach {
                _issues.error(_locationMap?.get(it), ReferencesIssues.REF_004_DUPLICATE_TYPE_UNION, "There is more than one 'type-union ${it.name.value}' in namespace '$nsName'", data = null)
            }
            decl.globalIdentifiable.laterDuplicateList { it.typeDefinition.key }.forEach {
                _issues.error(_locationMap?.get(it), ReferencesIssues.REF_007_DUPLICATE_GLOBALLY_IDENTIFY, "There is more than one 'globally-identify ${it.typeDefinition.key.asString(".")}' in references '$nsName', only one is allowed for a type", data = null)
            }
        }
    }

    private fun checkAll(asm: CrossReferenceDomain, typesDomain: TypesDomain) {
            asm.declarationsForNamespace.forEach {
                val importedNamespaces = it.importedNamespaces.mapNotNull { impNs ->
                    val ns = typesDomain.findNamespaceOrNull(impNs.asQualifiedName)
                    when(ns) {
                       null -> raiseError(it, ReferencesIssues.REF_010_IMPORT_NOT_FOUND, "Namespace to import not found")
                    }
                    ns
                }
                // the qualified name of a references definition is the types namespace its lines read (q29b.3);
                // if there is none, the lines find their types only through the imports (David 2 January 2027)
                val ns = ReferencesExtension.typesNamespaceFor(it, typesDomain)
                _typeResolver = ExpressionTypeResolver(typesDomain, ns, _issues, refReadsBeforeResolution = true)
                if (null == _lookup) _lookup = CrossReferenceLookup(asm, typesDomain)
                _grammarNamespace = ns
                _declarations = it
                resolveTypeReferences(it, importedNamespaces)
                it.scopeDefinition.forEach {
                    checkScopeDefinition(it as ScopeDefinitionDefault, importedNamespaces)
                    checkScopeImports(it, importedNamespaces)
                }
                it.globalIdentifiable.forEach { gid -> checkGlobalIdentifiable(gid, importedNamespaces) }
                it.references.forEach { ref ->
                    checkReferenceDefinition(asm, ref as ReferenceDefinitionDefault, importedNamespaces)
                }
            }
            checkIdentityDefinitions(asm, typesDomain)
    }

    /** identity design v5.1 rule 1: the static problems of the identity definitions (Part C) */
    private fun checkIdentityDefinitions(asm: CrossReferenceDomain, typesDomain: TypesDomain) {
        val defs = CrossReferenceLookup(asm, typesDomain).identityDefinitions
        defs.checkAll(typesDomain.namespace.flatMap { it.ownedTypes })
        defs.problems.forEach { p ->
            val code = when (p.kind) {
                IdentityDefinitionProblem.Kind.ON_VALUE_OR_SINGLETON -> ReferencesIssues.REF_060_IDENTITY_ON_VALUE_TYPE
                IdentityDefinitionProblem.Kind.IDN_AND_LINE_DIFFER -> ReferencesIssues.REF_061_IDN_AND_LINE_DIFFER
                IdentityDefinitionProblem.Kind.TWO_SUPERTYPE_DEFINITIONS -> ReferencesIssues.REF_062_TWO_SUPERTYPE_IDENTITIES
                IdentityDefinitionProblem.Kind.DIFFERENT_EXPRESSIONS -> ReferencesIssues.REF_063_DIFFERENT_IDENTITY_EXPRESSIONS
            }
            raiseError(p.location, code, p.message)
        }
        checkIdentityValues(defs, typesDomain)
    }

    /** the parts of an identity value (rule 2): the elements of 'List(..)', the fields of a tuple, else the expression itself */
    private fun identityParts(expr: Expression): List<Expression> = when {
        expr is FunctionCall && "List" == expr.possiblyQualifiedName.simpleName.value -> expr.arguments
        expr is CreateTupleExpression -> expr.propertyAssignments.map { it.rhs }
        expr is GroupExpression -> identityParts(expr.expression)
        else -> listOf(expr)
    }

    /** the structured types of the objects a value of type [t] holds: the type itself, or the element types of a collection, at any depth */
    private fun heldStructuredTypes(t: TypeInstance, seen: MutableSet<TypeInstance> = mutableSetOf()): List<TypeDefinition> {
        if (!seen.add(t)) return emptyList()
        val td = t.resolvedDefinitionOrNull ?: return emptyList()
        return when {
            td is DataType || td is InterfaceType -> listOf(td)
            td is TupleType || td.conformsTo(StdLibDefault.Collection) || td.conformsTo(StdLibDefault.Map) -> t.typeArguments.flatMap { heldStructuredTypes(it.type, seen) }
            else -> emptyList()
        }
    }

    /** rule 3: [e], evaluated on an object of [selfType], reads only 'cmp' properties, so what it gives is contained by that object */
    private fun readsContainedObject(e: Expression, selfType: TypeDefinition): Boolean {
        fun cmpStep(owner: TypeDefinition?, name: String): TypeDefinition? {
            val st = owner as? StructuredType ?: return null
            val pd = st.findAllPropertyOrNull(PropertyName(name)) ?: return null
            return if (pd.isComposite && pd.isReference.not()) (pd.typeInstance.resolvedDefinitionOrNull ?: StdLibDefault.AnyType.resolvedDefinition) else null
        }
        return when (e) {
            is RootExpression -> !e.asReference && !e.name.startsWith("\$") && null != cmpStep(selfType, e.name)
            is NavigationExpression -> {
                val start = e.start as? RootExpression ?: return false
                if (start.asReference) return false
                var t: TypeDefinition? = when {
                    isSelf(start) -> selfType
                    start.name.startsWith("\$") -> return false
                    else -> cmpStep(selfType, start.name) ?: return false
                }
                for (p in e.parts) {
                    val pc = p as? PropertyCall ?: return false
                    if (pc.asReference) return false
                    // a collection: its elements are what the owner contains
                    val owner = t?.takeUnless { it.conformsTo(StdLibDefault.Collection) } ?: return false
                    t = cmpStep(owner, pc.propertyName) ?: return false
                }
                e.parts.isNotEmpty() || !isSelf(start)
            }

            is GroupExpression -> readsContainedObject(e.expression, selfType)
            else -> false
        }
    }

    /**
     * identity design v5.1, rules 2 and 3 (Part C): an identity holds no object that its object contains (ERROR); identities that hold each other's
     * objects in a circle (ERROR); a 'globally-identify' value that can be '$nothing' (ERROR); a part that holds an object with an identity or
     * can be '$nothing' (WARNINGs)
     */
    private fun checkIdentityValues(defs: IdentityDefinitions, typesDomain: TypesDomain) {
        val all = mutableListOf<IdentityDefinition>()
        typesDomain.namespace.flatMap { it.ownedTypes }.forEach { t -> defs.definitionFor(t)?.let { d -> if (all.none { it === d }) all.add(d) } }
        val holds = mutableListOf<Pair<IdentityDefinition, Set<TypeDefinition>>>()
        all.forEach { d ->
            val selfType = d.declaringType
            val ns = selfType.namespace as? TypesNamespace ?: return@forEach
            val location = d.declarations.firstOrNull()
            val exprLoc = location?.let { l ->
                listOf("expression", "identifiedBy").map { ReferencesSyntaxAnalyser.PropertyValue(l, it) }.firstOrNull { null != _locationMap?.get(it) }
            } ?: location
            val what = "The identity of '${selfType.name.value}'"
            val resolver = ExpressionTypeResolver(
                typesDomain, ns, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), strict = false,
                specialValueTypes = SPECIAL_VALUE_TYPES + ("\$container" to containerTypeOf(selfType))
            )
            val parts: List<Pair<Expression?, TypeInstance>> = when (val e = d.expression) {
                null -> d.idnProperties.map { Pair(null, it.typeInstance) }
                else -> identityParts(e).map { Pair(it, resolver.typeFor(it, selfType.type())) }
            }
            val held = mutableSetOf<TypeDefinition>()
            parts.forEach { (e, t) ->
                val partText = e?.asString() ?: d.idnProperties.joinToString { it.name.value }
                if (t.isNullable) when (d.kind) {
                    IdentityDefinitionKind.GLOBAL -> raiseError(exprLoc, ReferencesIssues.REF_069_GLOBAL_IDENTITY_NULLABLE, "$what, '$partText' can be '\$nothing', a global identity must always have a value")
                    IdentityDefinitionKind.SCOPED -> raiseWarning(exprLoc, ReferencesIssues.REF_071_IDENTITY_NULLABLE_PART, "$what, '$partText' can be '\$nothing', an object whose '$partText' is '\$nothing' has no identity")
                }
                val heldTypes = heldStructuredTypes(t)
                when {
                    heldTypes.isEmpty() -> Unit
                    null != e && readsContainedObject(e, selfType) ->
                        raiseError(exprLoc, ReferencesIssues.REF_068_IDENTITY_HOLDS_CONTAINED, "$what, '$partText' gives an object that the object itself contains")

                    else -> heldTypes.filter { null != defs.definitionFor(it) }.forEach { ht ->
                        held.add(ht)
                        raiseWarning(exprLoc, ReferencesIssues.REF_070_IDENTITY_HOLDS_IDENTIFIED, "$what, '$partText' holds a '${ht.name.value}', an object with an identity; it is compared by its qualified identity")
                    }
                }
            }
            if (held.isNotEmpty()) holds.add(Pair(d, held))
        }
        // circles: the identity of T holds an S whose identity holds ... a T (by type; subtypes count)
        fun heldBy(t: TypeDefinition): Set<TypeDefinition> = holds.filter { (d, _) -> t.conformsTo(d.declaringType) || d.declaringType.conformsTo(t) }.flatMap { it.second }.toSet()
        holds.forEach { (d, first) ->
            val start = d.declaringType
            val visited = mutableSetOf<TypeDefinition>()
            val todo = ArrayDeque(first.toList())
            var circle = false
            while (todo.isNotEmpty() && !circle) {
                val t = todo.removeFirst()
                if (t == start || t.conformsTo(start) || start.conformsTo(t)) circle = true
                else if (visited.add(t)) todo.addAll(heldBy(t))
            }
            if (circle) raiseError(
                d.declarations.firstOrNull(), ReferencesIssues.REF_048_IDENTITY_CYCLE,
                "The identity of '${start.qualifiedName.value}' holds objects whose identity holds a '${start.name.value}', in a circle; those objects have no identity"
            )
        }
    }

    /** rule types (Part IV, Q7): ': rule s has no type of its own; its values have type X' where [typeName] names such a rule's type, else "" */
    private fun noOwnTypeNote(typeName: String): String =
        _typesDomain?.ruleWithoutOwnTypeNoteOrNull(typeName)?.let { ": $it" } ?: ""

    private fun raiseError(obj: Any?, definition: LanguageIssueDefinition, message: String) {
        val loc = obj?.let { _locationMap?.get(obj) }
        _issues.error(loc, definition, message)
    }

    private fun raiseWarning(obj: Any?, definition: LanguageIssueDefinition, message: String) {
        val loc = obj?.let { _locationMap?.get(obj) }
        _issues.warn(loc, definition, message)
    }

    /** checks only the referred to type names ('refers-to'), e.g. when the type of the referring element is not known */
    private fun checkReferredToTypeNames(ref: ReferenceDefinitionDefault, list: List<ReferenceExpression>, importedNamespaces: List<TypesNamespace>) {
        for (re in list.withWhenOptions()) {
            when (re) {
                is ReferenceExpressionPropertyDefault -> checkReferredToTypeNames(ref, re, importedNamespaces)
                is ReferenceExpressionCollectionDefault -> {
                    writtenTypes(re.ofType).forEach { (name, type) ->
                        if (null == type) {
                            raiseError(name, ReferencesIssues.REF_011_TYPE_NOT_FOUND, "For references in '${ref.inType.key.asString(".")}', forall '${re.expression}', the of-type '$name' is not found")
                        }
                    }
                    checkReferredToTypeNames(ref, re.referenceExpressionList, importedNamespaces)
                }
            }
        }
    }

    private fun checkReferredToTypeNames(ref: ReferenceDefinitionDefault, refExpr: ReferenceExpressionPropertyDefault, importedNamespaces: List<TypesNamespace>) {
        writtenTypes(refExpr.refersTo).forEach { (n, referredTo) ->
            when {
                null == referredTo -> raiseError(n, ReferencesIssues.REF_011_TYPE_NOT_FOUND, "For references in '${ref.inType.key.asString(".")}', referred to type '$n' not found" + noOwnTypeNote("$n"))
                referredTo.isReferableType.not() -> raiseError(n, ReferencesIssues.REF_012_REFERRED_TYPE_NOT_REFERABLE, "For references in '${ref.inType.key.asString(".")}', referred to type '$n' is not a data type or interface")
                else -> Unit //OK
            }
        }
    }

    private fun checkScopeDefinition(scopeDef: ScopeDefinitionDefault, importedNamespaces: List<TypesNamespace>) {
        val msgStart = if (CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last == scopeDef.scopeForType.key.asPossiblyQualifiedName) {
            //do nothing
            "In root scope"
        } else {
            val scopedType = findReferredToType(scopeDef.scopeForType.key.asPossiblyQualifiedName, importedNamespaces)
            if (null == scopedType) {
                //if (context.rootScope.isMissing(scope.scopeFor, ContextFromTypeModel.TYPE_NAME_FOR_TYPES)) {
                raiseError(ReferencesSyntaxAnalyser.PropertyValue(scopeDef, "typeReference"), ReferencesIssues.REF_011_TYPE_NOT_FOUND, "Scope type '${scopeDef.scopeForType.key.asString(".")}' not found" + noOwnTypeNote(scopeDef.scopeForType.key.asString(".")))
            } else {
                //OK
            }
            "In scope for type '${scopeDef.scopeForType.key.asString(".")}'"
        }

        scopeDef.identifiables.forEach { identifiable ->
            val identifiedType = findReferredToType(identifiable.typeDefinition.key.asPossiblyQualifiedName, importedNamespaces)
            //val typeScope = context.rootScope.childScopes[identifiable.typeName]
            when {
                null == identifiedType -> {
                    raiseError(ReferencesSyntaxAnalyser.PropertyValue(identifiable, "simpleTypeName"), ReferencesIssues.REF_011_TYPE_NOT_FOUND, "Type to identify '${identifiable.typeDefinition.key.asString(".")}' not found" + noOwnTypeNote(identifiable.typeDefinition.key.asString(".")))
                }

                else -> {
                    checkNavigations(identifiable.visibility, identifiedType, "$msgStart, visibility of '${identifiable.typeDefinition.key.asString(".")}'", identifiable)
                    checkNavigations(identifiable.aliasFor, identifiedType, "$msgStart, alias-for of '${identifiable.typeDefinition.key.asString(".")}'", identifiable)
                    checkNavigations(identifiable.entry, identifiedType, "$msgStart, entry of '${identifiable.typeDefinition.key.asString(".")}'", identifiable)
                    checkInScope(identifiable, identifiedType, msgStart)
                }
            }
            when {
                null == identifiedType -> Unit
                else -> identifiable.identifiedByAlternatives.forEach { identifiedBy ->
                    checkTypeNames(identifiedBy, ReferencesSyntaxAnalyser.PropertyValue(identifiable, "expression"), msgStart, importedNamespaces)
                    when {
                        // a lookup name may read anything but the object's own '$identity' (R7b)
                        identifiable.referTo -> checkOwnIdentityNotUsed(identifiedBy, ReferencesSyntaxAnalyser.PropertyValue(identifiable, "expression"), "$msgStart, refer-to '${identifiable.typeDefinition.key.asString(".")}'")
                        else -> checkIdentityReads(identifiedType, identifiedBy, ReferencesSyntaxAnalyser.PropertyValue(identifiable, "expression"), "$msgStart, identify '${identifiable.typeDefinition.key.asString(".")}'")
                    }
                    // the properties navigated to must exist (a later one may be a property of a subtype, see missingProperties);
                    // the type resolver is used only to report why when one does not
                    when {
                        missingProperties(identifiedBy, identifiedType).isNotEmpty() -> {
                            _typeResolver!!.typeFor(identifiedBy, identifiedType.type(), _locationMap?.get(ReferencesSyntaxAnalyser.PropertyValue(identifiable, "expression")) ?: _locationMap?.get(identifiable))
                            raiseError(
                                ReferencesSyntaxAnalyser.PropertyValue(identifiable, "expression"), ReferencesIssues.REF_013_PROPERTY_NOT_FOUND,
                                "$msgStart, '${identifiedBy}' not found for identifying property of '${identifiable.typeDefinition.key.asString(".")}'"
                            )
                        }
                    }
                }
            }
        }
    }

    private fun checkScopeImports(scopeDef: ScopeDefinitionDefault, importedNamespaces: List<TypesNamespace>) {
        val isRoot = CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last == scopeDef.scopeForType.key.asPossiblyQualifiedName
        // the type of the element that owns the scope, null for the root scope (any root element)
        val ownerType = if (isRoot) null else findReferredToType(scopeDef.scopeForType.key.asPossiblyQualifiedName, importedNamespaces)
        scopeDef.scopeImports.forEach { si ->
            // the of-types that are found (each one not found is an error)
            val ofTypes = writtenTypes(si.ofType).mapNotNull { (name, t) ->
                if (null == t) {
                    when {
                        si.intoScope -> raiseError(si, ReferencesIssues.REF_011_TYPE_NOT_FOUND, "For 'import-into-scope', the type '$name' is not found")
                        else -> raiseError(si, ReferencesIssues.REF_011_TYPE_NOT_FOUND, "In scope for type '${scopeDef.scopeForType.key.asString(".")}', the of-type '$name' is not found")
                    }
                }
                t
            }
            val what = when {
                si.intoScope -> "For 'import-into-scope ${writtenTypes(si.ofType).joinToString(" | ") { it.first.value }}'"
                si.kind == ScopeImportKind.INHERIT -> "In scope for type '${scopeDef.scopeForType.key.asString(".")}', inherit"
                else -> "In scope for type '${scopeDef.scopeForType.key.asString(".")}', import"
            }
            if (si.byPosition) {
                // the condition is evaluated on items of any type (the parameters of different kinds of element), so it is not type-checked against one type
            } else if (null == si.named) {
                // the types of the selected elements: the of-types (each is checked), else the (element) type of 'elements' evaluated on the scope owner
                val elementTypes: List<TypeDefinition> = when {
                    si.intoScope -> ofTypes
                    si.ofType.isNotEmpty() -> {
                        if (null != ownerType) checkNavigations(si.elements, ownerType, "$what, forall", si)
                        ofTypes
                    }

                    null != ownerType -> {
                        checkNavigations(si.elements, ownerType, "$what, forall", si)
                        listOfNotNull(elementTypeOf(si.elements, ownerType))
                    }

                    else -> emptyList()
                }
                for (elementType in elementTypes) {
                    checkNavigations(si.target, elementType, what, si)
                    checkNavigations(si.recursive, elementType, "$what, recursive", si)
                    checkNavigations(si.visibility, elementType, "$what, visibility", si)
                    checkNavigations(si.condition, elementType, "$what, when", si)
                }
            } else {
                if (null != ownerType) checkNavigations(si.condition, ownerType, "$what named, when", si)
            }
        }
    }

    /** the type of the elements of 'expr' evaluated on 'selfType' (the element type of a collection), null if it cannot be determined */
    private fun elementTypeOf(expr: Expression, selfType: TypeDefinition): TypeDefinition? {
        if (usesSpecialValue(expr)) return null
        // its own issues: a property that is not found is already reported by checkNavigations
        val ti = ExpressionTypeResolver(_typesDomain!!, _grammarNamespace!!, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), refReadsBeforeResolution = true).typeFor(expr, selfType.type())
        val td = ti.resolvedDefinition
        return when {
            td is CollectionType -> ti.typeArguments.getOrNull(0)?.type?.resolvedDefinition
            td is SpecialType -> null
            else -> td
        }?.takeIf { it !is SpecialType }
    }

    private fun usesSpecialValue(expr: Expression): Boolean = when (expr) {
        is RootExpression -> expr.name in SPECIAL_VALUES
        is NavigationExpression -> usesSpecialValue(expr.start) || expr.parts.any { it is PropertyCall && it.propertyName.startsWith("\$") }
        else -> false
    }

    /**
     * checks that the properties navigated to in 'expr' (evaluated on an element of type 'selfType') exist, an error for each that does not.
     */
    /** 'globally-identify T by e': T must exist, and 'e' must be typed (strong typing) and give a List<String> (GI3) */
    private fun checkGlobalIdentifiable(gid: GlobalIdentifiable, importedNamespaces: List<TypesNamespace>) {
        val typeLoc = ReferencesSyntaxAnalyser.PropertyValue(gid, "typeDefinition").takeIf { null != _locationMap?.get(it) } ?: gid
        val exprLoc = ReferencesSyntaxAnalyser.PropertyValue(gid, "identifiedBy").takeIf { null != _locationMap?.get(it) } ?: gid
        val identifiedType = findReferredToType(gid.typeDefinition.key.asPossiblyQualifiedName, importedNamespaces)
        when (identifiedType) {
            null -> raiseError(typeLoc, ReferencesIssues.REF_011_TYPE_NOT_FOUND, "Type to globally-identify '${gid.typeDefinition.key.asString(".")}' not found")
            else -> {
                val what = "In 'globally-identify ${gid.typeDefinition.key.asString(".")}'"
                checkIdentityReads(identifiedType, gid.identifiedBy, exprLoc, what)
                val missing = missingProperties(gid.identifiedBy, identifiedType)
                when {
                    missing.isNotEmpty() -> missing.forEach { raiseError(exprLoc, ReferencesIssues.REF_013_PROPERTY_NOT_FOUND, "$what, $it") }
                    else -> {
                        // GI4: a global identity is evaluated after the references are resolved, unless it is used to look them up, and then reading a
                        // reference is an error of its own (I10, checkByGlobalIdentifier); so 'ref' reads keep their declared type (DP16a)
                        val t = ExpressionTypeResolver(_typesDomain!!, _grammarNamespace!!, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), strict = true, specialValueTypes = SPECIAL_VALUE_TYPES + ("\$container" to containerTypeOf(identifiedType)))
                            .typeFor(gid.identifiedBy, identifiedType.type())
                        // RQ10, RP6: a ReferenceKey (e.g. '&target.reference') is a list of name parts too
                        val isListOfString = t.resolvedDefinitionOrNull?.conformsTo(StdLibDefault.List) == true && t.typeArguments.singleOrNull()?.type?.conformsTo(StdLibDefault.String) == true
                                || t.resolvedDefinitionOrNull == StdLibDefault.ReferenceKey
                        if (!isListOfString) raiseError(exprLoc, ReferencesIssues.REF_014_IDENTITY_TYPE, "$what, '${gid.identifiedBy.asString()}' has type '${t.signature(null, 0)}', it must be a List<String> or a ReferenceKey")
                    }
                }
            }
        }
    }

    /** rule 3: grammar-made properties read by an identity, which become 'val' (collected by the first pass, changed between the passes) */
    private var _collectIdentityValProperties: MutableSet<PropertyDeclaration>? = null

    /**
     * identity design v5.1 rule 3 (Part C): an identity reads no '$owner', '$container', '$identity', '$qualifiedIdentity' and no reference itself
     * ('&p'); on its object no association-owned end; a property of a supplied type that it reads (also through derived properties) is a 'val';
     * a grammar-made property that it reads becomes a 'val'. Q33 (W9): an agl method it calls is checked the same way through its body, on the
     * object it is called on, and through every call that body makes; an ERROR names the bodies on the way. A method without an agl body (Kotlin) is
     * not looked into (Q34). Q32: it creates objects of 'value' types only (REF-079), also inside the bodies it calls.
     */
    private fun checkIdentityReads(identifiedType: TypeDefinition, expr: Expression, location: Any, what: String) {
        val forbidden = setOf("\$owner", "\$container", PropertyCallDefault.IDENTITY, PropertyCallDefault.QUALIFIED_IDENTITY, PropertyCallDefault.QUALIFIED_PATH)
        /** [via] names the agl method bodies through which the identity reaches [e] (Q33), empty for the identity's own expression */
        fun walkForbiddenIn(e: Expression, via: String, ns: TypesNamespace?) {
            val shown = if (via.isEmpty()) "'${expr.asString()}'" else "'${expr.asString()}' calls $via, which"
            when (e) {
                // Q32 (W9): an identity creates objects of 'value' types only, whose '==' is by content; a data object would be a new object each time
                is CreateObjectExpression -> {
                    val created = ns?.findVisibleTypeByPossiblyQualifiedNameOrNull(e.possiblyQualifiedTypeName)
                    if (null != created && created !is ValueType) raiseError(
                        location, ReferencesIssues.REF_079_IDENTITY_CREATES_DATA_OBJECT,
                        "$what, $shown creates an object of '${created.name.value}', which is not a 'value' type"
                    )
                }

                is RootExpression -> when {
                    e.name in forbidden -> raiseError(location, ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN, "$what, $shown reads '${e.name}'")
                    e.asReference -> raiseError(location, ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN, "$what, $shown reads the reference '&${e.name}' itself")
                }

                is NavigationExpression -> e.parts.forEach { p ->
                    when {
                        p is PropertyCall && p.propertyName in forbidden -> raiseError(location, ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN, "$what, $shown reads '${p.propertyName}'")
                        p is PropertyCall && p.asReference -> raiseError(location, ReferencesIssues.REF_064_IDENTITY_READS_FORBIDDEN, "$what, $shown reads the reference '&${p.propertyName}' itself")
                    }
                }

                else -> Unit
            }
            TypesDefiningExpressions.subExpressions(e).forEach { walkForbiddenIn(it, via, ns) }
        }
        walkForbiddenIn(expr, "", identifiedType.namespace as? TypesNamespace)
        val st = identifiedType as? StructuredType ?: return
        val visited = mutableSetOf<Pair<StructuredType, String>>()
        // Q33 (W9): an agl method called by the identity is checked through its body, on the object it is called on; 'via' names the bodies on the way
        val checkedBodies = mutableListOf<MethodDefinition>()
        fun checkReads(t: StructuredType, e: Expression, bound: Set<String>, via: String) {
            val shown = if (via.isEmpty()) "'${expr.asString()}'" else "'${expr.asString()}' calls $via, which"
            TypesDefiningExpressions.sameObjectReads(e, bound).forEach { n ->
                if (!visited.add(Pair(t, n))) return@forEach
                if (null != _typesDomain?.findAssociationOwnedEndOrNull(t.type(), PropertyName(n))) {
                    raiseError(location, ReferencesIssues.REF_065_IDENTITY_READS_ASSOCIATION_END, "$what, $shown reads '$n', an association-owned end")
                    return@forEach
                }
                val q = t.findAllPropertyOrNull(PropertyName(n)) ?: return@forEach // a missing property is reported by missingProperties; a method by checkCalls
                when {
                    q.isDerived -> TypesDefiningExpressions.derivationOf(q)?.let { TypesDefiningExpressions.parse(it) }?.let { checkReads(t, it, emptySet(), via) }
                    q.isReadWrite.not() -> Unit
                    isDerivedFromGrammar(q) -> _collectIdentityValProperties?.add(TypesDefiningExpressions.declarationOf(q))
                    else -> raiseError(location, ReferencesIssues.REF_066_IDENTITY_READS_VAR, "$what, $shown reads '$n', a 'var' property of '${q.owner.name.value}'")
                }
            }
        }

        /** the structured type a value of [ti] leads to when navigated: the element type of a collection, the type itself otherwise */
        fun structuredTypeOf(ti: TypeInstance?): StructuredType? = when (val d = ti?.resolvedDefinitionOrNull) {
            is CollectionType -> structuredTypeOf(ti.typeArguments.lastOrNull()?.type)
            is StructuredType -> d
            else -> null
        }

        /**
         * Q33: finds the calls of agl methods in [e], evaluated on an object of type [self] (null: not known) with the variables [bound] and their types,
         * and checks each body like the identity itself (forbidden reads, reads on the object it is called on, the calls it makes); gives the type of [e]
         */
        fun checkCalls(self: StructuredType?, e: Expression, bound: Map<String, StructuredType?>, via: String): StructuredType? {
            fun checkBody(recv: StructuredType, m: MethodDefinition, args: List<Expression>) {
                args.forEach { checkCalls(self, it, bound, via) }
                val decl = TypesDefiningExpressions.declarationOf(m)
                val body = TypesDefiningExpressions.bodyOf(decl)?.let { TypesDefiningExpressions.parse(it) } ?: return // a method without an agl body (Kotlin)
                if (checkedBodies.any { it === decl }) return
                checkedBodies.add(decl)
                val name = "method '${decl.owner.name.value}.${decl.name.value}'"
                val nextVia = if (via.isEmpty()) name else "$via, which calls $name"
                walkForbiddenIn(body, nextVia, decl.owner.namespace as? TypesNamespace)
                val params = decl.parameters.associate { it.name.value to structuredTypeOf(it.typeInstance) }
                checkReads(recv, body, params.keys, nextVia)
                checkCalls(recv, body, params, nextVia)
            }
            return when (e) {
                is RootExpression -> when {
                    e.isSelf -> self
                    e.isNothing || e.name.startsWith("$") -> null
                    bound.containsKey(e.name) -> bound[e.name]
                    else -> structuredTypeOf(self?.findAllPropertyOrNull(PropertyName(e.name))?.typeInstance)
                }

                is NavigationExpression -> {
                    var t = checkCalls(self, e.start, bound, via)
                    e.parts.forEach { p ->
                        t = when (p) {
                            is PropertyCall -> if (p.propertyName.startsWith("$")) null else structuredTypeOf(t?.findAllPropertyOrNull(PropertyName(p.propertyName))?.typeInstance)
                            is MethodCall -> {
                                val recv = t
                                val m = recv?.findAllMethodOrNull(MethodName(p.methodName))
                                if (null != recv && null != m) {
                                    checkBody(recv, m, p.arguments)
                                    structuredTypeOf(m.returnType)
                                } else {
                                    p.arguments.forEach { checkCalls(self, it, bound, via) }
                                    null
                                }
                            }

                            is IndexOperation -> {
                                p.indices.forEach { checkCalls(self, it, bound, via) }
                                t
                            }

                            else -> null
                        }
                    }
                    t
                }

                is LambdaExpression -> {
                    checkCalls(self, e.expression, bound + e.variables.ifEmpty { listOf("it") }.associateWith { null }, via)
                    null
                }

                is StatementBlockExpression -> {
                    var b = bound
                    e.assignment.forEach { a -> b = b + (a.variable.name to checkCalls(self, a.rhs, b, via)) }
                    checkCalls(self, e.expression, b, via)
                }

                is WithExpression -> checkCalls(checkCalls(self, e.withContext, bound, via), e.expression, bound, via)

                else -> {
                    TypesDefiningExpressions.subExpressions(e).forEach { checkCalls(self, it, bound, via) }
                    null
                }
            }
        }
        checkReads(st, expr, emptySet(), "")
        checkCalls(st, expr, emptyMap(), "")
    }

    /**
     * rule 3: the grammar-made properties read by identities become 'val', in every type that has them in the subtype family
     * (identity review A14); DP101a: a 'var' with the same name in a supertype that is not made 'val' too is an ERROR
     */
    private fun changeToValProperties(props: Set<PropertyDeclaration>) {
        val changed = mutableSetOf<PropertyDeclaration>()
        fun change(pd: PropertyDeclaration) {
            val stored = pd as? PropertyDeclarationStored ?: return
            if (!changed.add(stored)) return
            stored.changeToReadOnly()
        }
        props.forEach { pd ->
            change(pd)
            // the same grammar-made property in the subtypes (redefinitions), so that the family agrees
            val owner = pd.owner as? StructuredType ?: return@forEach
            allSubtypesOf(owner).forEach { sub -> (sub as? StructuredType)?.property?.firstOrNull { it.name == pd.name && isDerivedFromGrammar(it) }?.let { change(it) } }
        }
        // a supertype made from the same grammar (a choice) that has the property pulled up: it becomes 'val' too (A14), transitively
        var grew = true
        while (grew) {
            grew = false
            changed.toList().forEach { pd ->
                val owner = pd.owner as? StructuredType ?: return@forEach
                owner.supertypes.mapNotNull { it.resolvedDefinitionOrNull as? StructuredType }.forEach { sup ->
                    val inherited = sup.findAllPropertyOrNull(pd.name)?.let { TypesDefiningExpressions.declarationOf(it) }
                    if (null != inherited && inherited.isReadWrite && inherited !in changed && isDerivedFromGrammar(inherited) && inherited.owner.namespace == owner.namespace) {
                        change(inherited)
                        grew = true
                    }
                }
            }
        }
        changed.forEach { pd ->
            val owner = pd.owner as? StructuredType ?: return@forEach
            owner.supertypes.mapNotNull { it.resolvedDefinitionOrNull as? StructuredType }.forEach { sup ->
                val inherited = sup.findAllPropertyOrNull(pd.name)
                if (null != inherited && inherited.isReadWrite && TypesDefiningExpressions.declarationOf(inherited) !in changed) {
                    raiseError(
                        null, ReferencesIssues.REF_067_IDENTITY_VAL_OVER_INHERITED_VAR,
                        "An identity of '${owner.name.value}' reads '${pd.name.value}', which becomes a 'val', but '${sup.name.value}' (replaced or extended) has it as a 'var'"
                    )
                }
            }
        }
    }

    /** the navigations in 'expr' that read '$identity', each as the navigation before it ('$self' when it is read on the object itself) */
    private fun identityNavigations(expr: Expression?): List<Expression> {
        val found = mutableListOf<Expression>()
        fun walk(e: Expression?) {
            when (e) {
                null -> Unit
                is RootExpression -> if (PropertyCallDefault.IDENTITY == e.name) found.add(RootExpressionDefault("\$self"))
                is CastExpression -> walk(e.expression)
                is TypeTestExpression -> walk(e.expression)
                is InfixExpression -> e.expressions.forEach { walk(it) }
                is PrefixExpression -> walk(e.expression)
                is GroupExpression -> walk(e.expression)
                is NavigationExpression -> {
                    walk(e.start)
                    e.parts.forEachIndexed { i, p ->
                        when (p) {
                            is PropertyCall -> if (PropertyCallDefault.IDENTITY == p.propertyName) {
                                found.add(if (0 == i) e.start else NavigationExpressionDefault(e.start, e.parts.subList(0, i)))
                            }

                            is MethodCall -> p.arguments.forEach { walk(it) }
                            is IndexOperation -> p.indices.forEach { walk(it) }
                            else -> Unit
                        }
                    }
                }

                is FunctionCall -> e.arguments.forEach { walk(it) }
                is LambdaExpression -> walk(e.expression)
                is WhenExpression -> { e.options.forEach { walk(it.condition); walk(it.expression) }; walk(e.elseOption.expression) }
                is TernaryConditionExpression -> { walk(e.condition); walk(e.trueExpression); walk(e.falseExpression) }
                else -> Unit
            }
        }
        walk(expr)
        return found
    }

    private fun isSelf(e: Expression): Boolean = e is RootExpression && "\$self" == e.name

    /** R7b (David 28 Dec 2026): an identity expression may read the '$identity' of other objects, but not the object's own: ERROR */
    private fun checkOwnIdentityNotUsed(expr: Expression, location: Any, what: String) {
        if (identityNavigations(expr).any { isSelf(it) }) {
            raiseError(location, ReferencesIssues.REF_047_OWN_IDENTITY_USED, "$what, '${expr.asString()}' reads the object's own '\$identity', which it defines")
        }
    }

    /** 'identify T by e in-scope p': 'p' must be typed (strong typing) and give a name path, a String or a List of Strings */
    private fun checkInScope(identifiable: Identifiable, identifiedType: TypeDefinition, msgStart: String) {
        val expr = identifiable.inScope ?: return
        val what = "$msgStart, in-scope of '${identifiable.typeDefinition.key.asString(".")}'"
        val location = ReferencesSyntaxAnalyser.PropertyValue(identifiable, "inScope").takeIf { null != _locationMap?.get(it) } ?: identifiable
        val missing = missingProperties(expr, identifiedType)
        when {
            missing.isNotEmpty() -> missing.forEach { raiseError(location, ReferencesIssues.REF_013_PROPERTY_NOT_FOUND, "$what, $it") }
            else -> {
                val t = ExpressionTypeResolver(_typesDomain!!, _grammarNamespace!!, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), strict = true, specialValueTypes = SPECIAL_VALUE_TYPES + ("\$container" to containerTypeOf(identifiedType)), refReadsBeforeResolution = true)
                    .typeFor(expr, identifiedType.type())
                val isString = { ti: TypeInstance -> ti.conformsTo(StdLibDefault.String) }
                // RQ10, RP6: a ReferenceKey (e.g. '&owner.reference') is a name path too
                val isNamePath = isString(t) || (t.resolvedDefinitionOrNull?.conformsTo(StdLibDefault.List) == true && t.typeArguments.singleOrNull()?.type?.let(isString) == true)
                        || t.resolvedDefinitionOrNull == StdLibDefault.ReferenceKey
                if (!isNamePath) raiseError(location, ReferencesIssues.REF_014_IDENTITY_TYPE, "$what, '${expr.asString()}' has type '${t.signature(null, 0)}', it must be a String, a List<String> or a ReferenceKey (a name path)")
            }
        }
    }

    /**
     * the types named in [expr] ('as', 'as?', 'is') must be found; a name that is a later alternative of a union is reported with the hint
     * that '(e as A) | b' separates identifying expressions (UN5, union types design, David 26 Dec 2026)
     */
    private fun checkTypeNames(expr: Expression, location: Any, msgStart: String, importedNamespaces: List<TypesNamespace>) {
        fun found(name: PossiblyQualifiedName): Boolean =
            null != findReferredToType(name, importedNamespaces) || null != _grammarNamespace?.createTypeInstance(null, name, emptyList(), false)?.resolvedDefinitionOrNull

        fun typeRef(tr: TypeReference, isLaterUnionAlternative: Boolean) {
            when (tr) {
                is NamedTypeReference -> {
                    when {
                        found(tr.typeName) -> tr.typeArguments.forEach { typeRef(it, false) }
                        isLaterUnionAlternative -> raiseError(
                            location, ReferencesIssues.REF_046_UNION_ALTERNATIVE_NOT_A_TYPE,
                            "$msgStart, '${tr.typeName.value}' in '${expr.asString()}' is an alternative of a union type, but no type '${tr.typeName.value}' is found"
                        )

                        else -> raiseError(location, ReferencesIssues.REF_045_TYPE_IN_EXPRESSION_NOT_FOUND, "$msgStart, type '${tr.typeName.value}' in '${expr.asString()}' not found")
                    }
                }

                is UnionTypeReference -> tr.alternatives.forEachIndexed { i, alt -> typeRef(alt, i > 0) }
                is TupleTypeReference -> tr.field.forEach { typeRef(it.typeRef, false) }
            }
        }

        fun walk(e: Expression?) {
            when (e) {
                null -> Unit
                is CastExpression -> { walk(e.expression); typeRef(e.targetType, false) }
                is TypeTestExpression -> { walk(e.expression); typeRef(e.targetType, false) }
                is TypeReferenceExpression -> typeRef(e.targetType, false)
                is InfixExpression -> e.expressions.forEach { walk(it) }
                is PrefixExpression -> walk(e.expression)
                is GroupExpression -> walk(e.expression)
                is NavigationExpression -> {
                    walk(e.start)
                    e.parts.forEach { p ->
                        when (p) {
                            is MethodCall -> p.arguments.forEach { walk(it) }
                            is IndexOperation -> p.indices.forEach { walk(it) }
                            else -> Unit
                        }
                    }
                }

                is FunctionCall -> e.arguments.forEach { walk(it) }
                is LambdaExpression -> walk(e.expression)
                is WhenExpression -> { e.options.forEach { walk(it.condition); walk(it.expression) }; walk(e.elseOption.expression) }
                is TernaryConditionExpression -> { walk(e.condition); walk(e.trueExpression); walk(e.falseExpression) }
                else -> Unit
            }
        }
        walk(expr)
    }

    private fun checkNavigations(expr: Expression?, selfType: TypeDefinition, what: String, location: Any) {
        missingProperties(expr, selfType).forEach { raiseError(location, ReferencesIssues.REF_013_PROPERTY_NOT_FOUND, "$what, $it") }
    }

    /**
     * the type errors of 'expr' (evaluated on an element of type 'selfType'), as messages (strong typing, EP20):
     * the whole expression is typed by the expression type resolver, every property and method must be one of the static type
     * (a property only some subtypes have needs a cast, e.g. '(head as Named).id'); '\$previous' has the type of the elements its 'forall' selects,
     * '\$container' the union of the types that can contain an element of 'selfType' (EP29), the other special values have the type Any (EP24).
     */
    private fun missingProperties(expr: Expression?, selfType: TypeDefinition): List<String> = when (expr) {
        null -> emptyList()
        else -> {
            val ih = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
            val withContainer = SPECIAL_VALUE_TYPES + ("\$container" to containerTypeOf(selfType))
            val specialValueTypes = when (val pt = _previousType) {
                null -> withContainer
                else -> withContainer + ("\$previous" to pt.type())
            }
            ExpressionTypeResolver(_typesDomain!!, _grammarNamespace!!, ih, strict = true, specialValueTypes = specialValueTypes, refReadsBeforeResolution = true).typeFor(expr, selfType.type())
            ih.errors.map { "'${expr.asString()}': ${it.message.replaceFirstChar { c -> c.lowercaseChar() }}" }.distinct()
        }
    }

    private val _containerTypes = mutableMapOf<TypeDefinition, TypeInstance>()
    private var _containerTypesNamespace: TypesNamespace? = null

    /**
     * EP29 (David 2026-12-03): the static type of '\$container' for an element of type 'type': the types (not of std) that have a composite property
     * whose type (or element type, or a union alternative) 'type' or one of its subtypes conforms to; one type, or a union of them; Any if there are none.
     * A property of '\$container' is then allowed when all of them have it (EP20).
     */
    private fun containerTypeOf(type: TypeDefinition): TypeInstance = _containerTypes.getOrPut(type) {
        val selfTypes = listOf(type) + allSubtypesOf(type)
        // a union may contain itself through a collection (e.g. 'union E = V | List<E>'), so each union is expanded once
        fun expand(t: TypeInstance?, visited: MutableSet<TypeDefinition> = mutableSetOf()): List<TypeDefinition> {
            val d = t?.resolvedDefinitionOrNull ?: return emptyList()
            return when (d) {
                is CollectionType -> expand(t.typeArguments.firstOrNull()?.type, visited)
                is UnionType -> if (visited.add(d)) d.alternatives.flatMap { expand(it, visited) } else emptyList()
                else -> listOf(d)
            }
        }
        val containers = _typesDomain!!.namespace
            .filter { it.qualifiedName != StdLibDefault.qualifiedName }
            .flatMap { it.ownedTypes }
            .filterIsInstance<StructuredType>()
            .filter { c ->
                c.type().allResolvedProperty.any { p ->
                    p.isReference.not() && expand(p.typeInstance).any { pt -> selfTypes.any { st -> st.conformsTo(pt) } }
                }
            }
        when (containers.size) {
            0 -> StdLibDefault.AnyType
            1 -> containers.first().type()
            else -> {
                val ns = _containerTypesNamespace ?: TypesNamespaceSimple(QualifiedName("\$containerTypes"), import = listOf(Import(StdLibDefault.qualifiedName.value))).also { _containerTypesNamespace = it }
                UnionTypeSimple(ns, SimpleName("\$Container\$" + type.qualifiedName.value.replace('.', '_'))).also { u ->
                    containers.forEach { u.addAlternative(it.type()) }
                }.type()
            }
        }
    }

    /** the subtypes of 'type', transitively */
    private fun allSubtypesOf(type: TypeDefinition): List<TypeDefinition> {
        val result = mutableListOf<TypeDefinition>()
        val todo = ArrayDeque(listOf(type))
        while (todo.isNotEmpty()) {
            for (st in todo.removeFirst().subtypes.map { it.resolvedDefinition }) {
                if (result.none { it === st } && st !== type) {
                    result.add(st)
                    todo.addLast(st)
                }
            }
        }
        return result
    }

    private fun propertyTypeOrNull(type: TypeInstance, name: String): TypeInstance? = when (type.resolvedDefinition) {
        is StructuredType -> type.findAllResolvedPropertyOrNull(PropertyName(name))?.typeInstance
        else -> null
    }

    /**
     * a property has at most one 'property' line (or one 'property p when { ... }') in a block;
     * a choice between targets is written with 'property p when { c -> refers-to ... else -> refers-to ... }'
     */
    private fun checkPropertyOnce(ref: ReferenceDefinitionDefault, list: List<ReferenceExpression>, where: String) {
        list.withWhenOptions().filterIsInstance<ReferenceExpressionPropertyDefault>()
            .filter { it.whenOptionIndex <= 0 } // one per line or per 'when { }' block
            .groupBy { it.referringPropertyPath.asString() }
            .filter { it.value.size > 1 }
            .forEach { (prop, lines) ->
                raiseError(
                    lines[1], ReferencesIssues.REF_015_DUPLICATE_PROPERTY_LINE,
                    "For references in '${ref.inType.key.asString(".")}'$where, property '$prop' has more than one 'property' line"
                )
            }
    }

    private fun checkReferenceDefinition(crossReferenceDomain: CrossReferenceDomain, ref: ReferenceDefinitionDefault, importedNamespaces: List<TypesNamespace>) {
        checkPropertyOnce(ref, ref.referenceExpressionList, "")
        val contextType = findReferredToType(ref.inType.key.asPossiblyQualifiedName, importedNamespaces)
        when {
            (null == contextType) -> {
                raiseError(
                    ReferencesSyntaxAnalyser.PropertyValue(ref, "in"), ReferencesIssues.REF_011_TYPE_NOT_FOUND,
                    "Referring type '${ref.inType.key.asString(".")}' not found" + noOwnTypeNote(ref.inType.key.asString("."))
                )
            }

            else -> {
                _inType = contextType
                _previousType = null
                for (refExpr in ref.referenceExpressionList.withWhenOptions()) {
                    checkReferenceExpression(crossReferenceDomain, contextType, ref, refExpr, importedNamespaces)
                }
            }
        }
    }

    private fun checkReferenceExpression(
        crossReferenceDomain: CrossReferenceDomain,
        contextType: TypeDefinition,
        ref: ReferenceDefinitionDefault,
        refExpr: ReferenceExpression,
        importedNamespaces: List<TypesNamespace>
    ) =
        when (refExpr) {
            is ReferenceExpressionPropertyDefault -> checkPropertyReferenceExpression(crossReferenceDomain, contextType, ref, refExpr, importedNamespaces)
            is ReferenceExpressionCollectionDefault -> checkCollectionReferenceExpression(crossReferenceDomain, contextType, ref, refExpr, importedNamespaces)
            else -> error("subtype of 'ReferenceExpression' not handled: '${refExpr::class.simpleName}'")
        }

    private fun checkCollectionReferenceExpression(
        crossReferenceDomain: CrossReferenceDomain,
        contextType: TypeDefinition,
        ref: ReferenceDefinitionDefault,
        refExpr: ReferenceExpressionCollectionDefault,
        importedNamespaces: List<TypesNamespace>
    ) {
        checkPropertyOnce(ref, refExpr.referenceExpressionList, ", forall '${refExpr.expression}'")
        val ofTypes = writtenTypes(refExpr.ofType).map { (name, type) ->
            when (type) {
                null -> raiseError(name, ReferencesIssues.REF_011_TYPE_NOT_FOUND, "For references in '${ref.inType.key.asString(".")}', forall '${refExpr.expression}', the of-type '$name' is not found")
            }
            type
        }
        val collTypeInstance = _typeResolver!!.typeFor(refExpr.expression, contextType.type(), _locationMap?.get(refExpr) ?: _locationMap?.get(ref))
        val collType = collTypeInstance.resolvedDefinition
        when {
            // the type resolver has already reported why the expression has no type (e.g. a property not found)
            StdLibDefault.NothingType.resolvedDefinition == collType -> Unit

            // the type of the expression cannot be determined, the references are resolved on the actual objects;
            // only the referred to type names can be checked
            StdLibDefault.AnyType.resolvedDefinition == collType -> {
                raiseWarning(
                    refExpr, ReferencesIssues.REF_044_FORALL_TYPE_UNKNOWN,
                    "For references in '${ref.inType.key.asString(".")}', the type of forall expression '${refExpr.expression}' cannot be determined, its references are not type checked"
                )
                checkReferredToTypeNames(ref, refExpr.referenceExpressionList, importedNamespaces)
            }

            collType is SpecialType -> raiseError(
                refExpr, ReferencesIssues.REF_016_FORALL_TYPE,
                "For references in '${ref.inType.key.asString(".")}', forall expression '${refExpr.expression}' has type '${collType.name}', it must be a collection or a single value"
            )

            // of-type not found, error already reported
            ofTypes.any { null == it } -> Unit

            else -> {
                // 'forall' over a single value (not a collection) : the loop variable has the type of the value
                val loopVarType = when (collType) {
                    is CollectionType -> collTypeInstance.typeArguments[0].type.resolvedDefinition
                    else -> collType
                }
                // the inner lines are checked for each of-type (an element of any of them is selected)
                val filteredLoopVarTypes = ofTypes.filterNotNull().mapNotNull { ofType ->
                    when {
                        // the loop variable type may be a data type or an interface (e.g. a metamodel's abstract classes), allSuperTypes is the transitive closure
                        (loopVarType is DataType || loopVarType is InterfaceType) && ofType is StructuredType && (ofType == loopVarType || ofType.allSuperTypes.any { it.resolvedDefinition == loopVarType }) -> ofType //no error
                        loopVarType is UnionType && loopVarType.alternatives.any { it.resolvedDefinition == ofType } -> ofType
                        else -> {
                            raiseError(ref, ReferencesIssues.REF_017_OF_TYPE_NOT_SUBTYPE, "The of-type '${ofType.name}' is not a subtype of the loop variable type '${loopVarType.name}'")
                            null
                        }
                    }
                }.ifEmpty { listOf(loopVarType) }
                // '\$previous' is the element selected before this one: of the one of-type, else of the element type of the collection (EP24)
                val outerPreviousType = _previousType
                val outerTupleType = _forallTupleType
                _forallTupleType = when (collType) {
                    is CollectionType -> collTypeInstance.typeArguments[0].type
                    else -> collTypeInstance
                } as? TupleTypeInstance
                for (filteredLoopVarType in filteredLoopVarTypes) {
                    _previousType = outerPreviousType // the 'when' of the 'forall' is not inside it
                    checkNavigations(refExpr.condition, filteredLoopVarType, "For references in '${ref.inType.key.asString(".")}', forall '${refExpr.expression}', when", refExpr)
                    _previousType = filteredLoopVarTypes.singleOrNull() ?: loopVarType
                    for (re in refExpr.referenceExpressionList.withWhenOptions()) {
                        checkReferenceExpression(crossReferenceDomain, filteredLoopVarType, ref, re, importedNamespaces)
                    }
                }
                _previousType = outerPreviousType
                _forallTupleType = outerTupleType
            }
        }

    }

    private fun checkPropertyReferenceExpression(
        crossReferenceDomain: CrossReferenceDomain,
        contextType: TypeDefinition,
        ref: ReferenceDefinitionDefault,
        refExpr: ReferenceExpressionPropertyDefault,
        importedNamespaces: List<TypesNamespace>
    ) {
        checkReferredToTypeNames(ref, refExpr, importedNamespaces)
        val what = "For references in '${ref.inType.key.asString(".")}', property '${refExpr.referringPropertyNavigation}'"
        checkNavigations(refExpr.condition, contextType, "$what, when", refExpr)
        // 'from' and 'else' are evaluated on the element of the 'in' block
        val inType = _inType ?: contextType
        checkNavigations(refExpr.fromNavigation, inType, "$what, from", refExpr)
        checkLookup(refExpr, what)
        refExpr.fromElseNavigation?.let { elseNav ->
            val fromStart = refExpr.fromNavigation?.start
            when {
                fromStart is RootExpression && fromStart.name == "\$previous" -> checkNavigations(elseNav, inType, "$what, else", refExpr)
                else -> raiseError(refExpr, ReferencesIssues.REF_019_ELSE_WITHOUT_FROM_PREVIOUS, "$what: 'else' is only used with 'from \$previous...', it is ignored here")
            }
        }

        // the property of the type (EP20, strong typing: a property only a subtype has is not found);
        // a subtype may declare the property itself (e.g. the alternatives of a grammar choice, EP22), so it is recorded for those too
        val props = _typeResolver!!.lastPropertyDeclarationFor(refExpr.referringPropertyPath, contextType.type())?.let { pd ->
            (listOf(pd) + allSubtypesOf(contextType).mapNotNull { _typeResolver!!.lastPropertyDeclarationFor(refExpr.referringPropertyPath, it.type()) }).distinct()
        } ?: emptyList()
        // DP44a: a navigation that ends at a field of a tuple, 'property target.dest refers-to Item'; the field must be marked 'ref'
        val tupleField = when {
            props.isNotEmpty() -> null
            else -> _typeResolver!!.lastTupleFieldFor(refExpr.referringPropertyPath, _forallTupleType ?: contextType.type())
        }
        when {
            null != tupleField -> if (tupleField.isReference.not()) raiseError(
                ReferencesSyntaxAnalyser.PropertyValue(refExpr, "propertyReference"), ReferencesIssues.REF_050_TUPLE_FIELD_NOT_REF,
                "For references in '${ref.inType.key.asString(".")}' referring property '${refExpr.referringPropertyNavigation}' is a tuple field that is not marked 'ref'"
            )

            props.isEmpty() -> {
                raiseError(
                    ReferencesSyntaxAnalyser.PropertyValue(refExpr, "propertyReference"), ReferencesIssues.REF_020_REFERRING_PROPERTY_NOT_FOUND,
                    "For references in '${ref.inType.key.asString(".")}' referring property '${refExpr.referringPropertyNavigation}' not found"
                )
            }

            else -> {
                val referredToTypes = refExpr.refersToTypeDefinition
                val qualifiedTypeNames = referredToTypes.map { it.qualifiedName }
                val collect = _collectReferringProperties
                props.forEach { prop ->
                    val original = (prop as? PropertyDeclarationResolved)?.original ?: prop
                    when {
                        // V1 (Definition refdef, Use): a type of an extended language is shared read-only, its property keeps its type
                        isSharedType(original.owner) -> if (null == collect) checkSharedPropertyTarget(ref, refExpr, original, referredToTypes)
                        null != collect -> if (isDerivedFromGrammar(original)) collect.getOrPut(original) { mutableSetOf() }.addAll(referredToTypes)
                        // types given (not derived from the grammar) are taken as correct: a referring property must be declared 'ref' (EP36)
                        original.isReference.not() && isDerivedFromGrammar(original).not() -> raiseError(
                            ReferencesSyntaxAnalyser.PropertyValue(refExpr, "propertyReference"), ReferencesIssues.REF_021_REFERRING_PROPERTY_NOT_REF,
                            "For references in '${ref.inType.key.asString(".")}' referring property '${refExpr.referringPropertyNavigation}' of '${original.owner.qualifiedName.value}' is not declared 'ref'"
                        )
                    }
                }
                if (null == collect) props.forEach { prop ->
                    (crossReferenceDomain as CrossReferenceDomainDefault).addRecordReferenceForProperty(prop.owner.qualifiedName, prop.name.value, qualifiedTypeNames)
                }
            }
        }
    }

    /**
     * V1 (sentence check of Definition refdef): a line that is not the extended definition's own and gives a target to a property of a shared type
     * may refer only to types that conform to the property's declared type, and the property must already be a 'ref' property
     */
    private fun checkSharedPropertyTarget(ref: ReferenceDefinitionDefault, refExpr: ReferenceExpressionPropertyDefault, prop: PropertyDeclaration, targets: List<TypeDefinition>) {
        val where = "For references in '${ref.inType.key.asString(".")}' referring property '${refExpr.referringPropertyNavigation}' of '${prop.owner.qualifiedName.value}' (a type of an extended language)"
        val loc = ReferencesSyntaxAnalyser.PropertyValue(refExpr, "propertyReference")
        when {
            prop.isReference.not() -> raiseError(loc, ReferencesIssues.REF_088_SHARED_PROPERTY_TARGET, "$where: the property is not a 'ref' property in the base language, and its types cannot be changed here")
            else -> {
                val declared = prop.typeInstance
                val elementType = when {
                    declared.typeArguments.isNotEmpty() && (declared.resolvedDefinition is net.akehurst.language.types.api.CollectionType) -> declared.typeArguments.first().type.resolvedDefinition
                    else -> declared.resolvedDefinition
                }
                val wrong = targets.filterNot { it.conformsTo(elementType) }
                if (wrong.isNotEmpty()) raiseError(
                    loc, ReferencesIssues.REF_088_SHARED_PROPERTY_TARGET,
                    "$where: ${wrong.joinToString { "'${it.qualifiedName.value}'" }} do not conform to the property's type '${elementType.qualifiedName.value}'"
                )
            }
        }
    }

    /** the types namespaces shared from extended references definitions of other languages (q29b.6); their types are read-only here */
    private val _sharedTypesNamespaces = mutableListOf<TypesNamespace>()

    private fun isSharedType(t: TypeDefinition): Boolean = _sharedTypesNamespaces.any { it === t.namespace }

    /**
     * identity design v5.1 rule 9 (Part C): how the reference is looked up.
     * - 'refers-to T' where neither T nor a subtype has an identity or a 'refer-to' line: nothing can be found by it (ERROR REF-072)
     * - 'refers-to T by e': 'e', evaluated on a T, must give a String (ERROR REF-075)
     * - 'refers-to T' (no 'by', no 'refer-to' line for T): T is looked up by its identity, which must be exactly one String (a 'globally-identify':
     *   also a List of Strings) and read no reference (ERROR REF-073; a 'globally-identify' reading a reference REF-024);
     *   a subtype's own identity that is not exactly one String is a WARNING (REF-074), one that reads a reference an ERROR (REF-073)
     * - looked up through the identity index: 'from' and 'refers-to entry' do not apply (REF-022, REF-018)
     */
    private fun checkLookup(refExpr: ReferenceExpressionPropertyDefault, what: String) {
        val lookup = _lookup ?: return
        val typesDomain = _typesDomain ?: return
        val defs = lookup.identityDefinitions
        val written = writtenTypes(refExpr.refersTo).mapNotNull { (tn, t) -> t?.let { Pair(tn, it) } }.filter { it.second.isReferableType }
        val exprLoc = refExpr.identifiedBy?.let { e -> _locationMap?.get(e)?.let { e } } ?: refExpr
        written.forEach { (tn, t) ->
            val family = lookup.typesConformingTo(t).ifEmpty { listOf(t) }
            val hasName = family.any { null != defs.definitionFor(it) || lookup.hasReferToLine(it) }
            if (hasName.not() && refExpr.refersToEntry.not()) {
                raiseError(
                    refExpr, ReferencesIssues.REF_072_REFERS_TO_WITHOUT_NAME,
                    "$what: nothing can be found by 'refers-to ${tn.value}', neither '${t.name.value}' nor a subtype of it has an identity or a 'refer-to' line"
                )
                return@forEach
            }
            val by = refExpr.identifiedBy
            when {
                null != by -> {
                    val ti = ExpressionTypeResolver(typesDomain, _grammarNamespace!!, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), refReadsBeforeResolution = true).typeFor(by, t.type())
                    if (ti.resolvedDefinitionOrNull?.let { it == StdLibDefault.String.resolvedDefinition } != true) raiseError(
                        exprLoc, ReferencesIssues.REF_075_REFERS_TO_BY_NOT_STRING,
                        "$what: 'by ${by.asString()}' gives a '${ti.signature(null, 0)}' for a '${t.name.value}', a reference text is matched against a String"
                    )
                }

                lookup.hasReferToLine(t) -> Unit // found by the names of the 'refer-to' line

                else -> {
                    val own = defs.definitionFor(t)
                    if (null != own) checkLookupIdentity(own, refExpr, tn, what, isError = true)
                    family.filter { it !== t && lookup.hasReferToLine(it).not() }
                        .mapNotNull { defs.definitionFor(it) }
                        .filter { d -> d !== own }
                        .fold(mutableListOf<IdentityDefinition>()) { acc, d -> if (acc.none { it === d }) acc.add(d); acc }
                        .forEach { d -> checkLookupIdentity(d, refExpr, tn, what, isError = false) }
                }
            }
        }
        val byIndex = null == refExpr.identifiedBy && written.isNotEmpty() && written.all { (_, t) -> lookup.isLookedUpByIdentityIndex(t.qualifiedName) }
        if (byIndex && null != refExpr.fromNavigation) raiseError(
            refExpr, ReferencesIssues.REF_022_GLOBAL_IDENTIFIER_WITH_FROM,
            "$what: the referred type(s) are looked up through the identity index ('globally-identify'), not in scopes, 'from' can't be used"
        )
        if (byIndex && refExpr.refersToEntry) raiseError(
            refExpr, ReferencesIssues.REF_018_ENTRY_WITH_GLOBAL_IDENTIFIER,
            "$what: 'refers-to entry' finds the entry of a scope item, but the referred type(s) are looked up through the identity index ('globally-identify')"
        )
    }

    /** rule 9: the identity [d], used by 'refers-to T' (no 'by') to find a T, must be exactly one String (a 'globally-identify': or a List of Strings) that reads no reference */
    private fun checkLookupIdentity(d: IdentityDefinition, refExpr: ReferenceExpressionPropertyDefault, tn: PossiblyQualifiedName, what: String, isError: Boolean) {
        val typesDomain = _typesDomain ?: return
        val ns = d.declaringType.namespace as? TypesNamespace ?: _grammarNamespace ?: return
        val resolver = ExpressionTypeResolver(typesDomain, ns, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), refReadsBeforeResolution = true)
        val (valueType, text) = when (val e = d.expression) {
            null -> when (d.idnProperties.size) {
                1 -> Pair(d.idnProperties[0].typeInstance, "idn ${d.idnProperties[0].name.value}")
                else -> Pair(null, "idn ${d.idnProperties.joinToString { it.name.value }}")
            }
            else -> Pair(resolver.typeFor(e, d.declaringType.type()), e.asString())
        }
        val isString = { ti: TypeInstance? -> ti?.resolvedDefinitionOrNull == StdLibDefault.String.resolvedDefinition }
        val isListOfString = { ti: TypeInstance? ->
            ti?.resolvedDefinitionOrNull?.conformsTo(StdLibDefault.List) == true && isString(ti.typeArguments.firstOrNull()?.type)
        }
        val ok = isString(valueType) || (d.kind == IdentityDefinitionKind.GLOBAL && isListOfString(valueType))
        val identityText = "'${d.declaringType.name.value}' is identified by '$text'"
        if (ok.not()) {
            val msg = "$what: 'refers-to ${tn.value}' finds a '${d.declaringType.name.value}' by its identity, but $identityText, which is not exactly one String"
            if (isError) raiseError(refExpr, ReferencesIssues.REF_073_REFERS_TO_IDENTITY_NOT_A_NAME, msg)
            else raiseWarning(refExpr, ReferencesIssues.REF_074_REFERS_TO_SUBTYPE_IDENTITY_NOT_A_NAME, msg)
        }
        // Part C (1 January 2027): an identity that reads a reference is an ERROR also for a subtype searched with T
        val reads = d.expression?.let { referencesReadBy(it, d.declaringType) } ?: emptyList()
        reads.forEach { p ->
            when (d.kind) {
                IdentityDefinitionKind.GLOBAL -> raiseError(
                    refExpr, ReferencesIssues.REF_024_GLOBAL_IDENTITY_READS_REFERENCE,
                    "$what: 'refers-to ${tn.value}' looks up the global identity 'globally-identify ${d.declaringType.name.value} by $text', which reads the reference '$p'; an identity used to look up references is known only after they are resolved, so it may not read one"
                )
                IdentityDefinitionKind.SCOPED -> raiseError(
                    refExpr, ReferencesIssues.REF_073_REFERS_TO_IDENTITY_NOT_A_NAME,
                    "$what: 'refers-to ${tn.value}' finds a '${d.declaringType.name.value}' by its identity, but $identityText, which reads the reference '$p'; an identity used to look up references is known only after they are resolved"
                )
            }
        }
    }

    /** the 'ref' properties whose value (the referred element, not '&p') 'expr', evaluated on an element of type 'selfType', reads */
    private fun referencesReadBy(expr: Expression, selfType: TypeDefinition): List<String> {
        val reads = mutableListOf<String>()
        val resolver = ExpressionTypeResolver(
            _typesDomain!!, _grammarNamespace!!, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), strict = true,
            specialValueTypes = SPECIAL_VALUE_TYPES + ("\$container" to containerTypeOf(selfType)), refReadsBeforeResolution = true
        )
        resolver.onPropertyRead = { owner, name, asReference ->
            if (asReference.not() && true == owner.findAllResolvedPropertyOrNull(PropertyName(name))?.isReference) reads.add(name)
        }
        resolver.typeFor(expr, selfType.type())
        return reads.distinct()
    }

    /**
     * sets the target of each type reference written in [decl] (see DeclarationsForNamespace.resolveTypeReferences), before the checks above use them;
     * a name that is not found is marked as failed (the checks report it)
     */
    private fun resolveTypeReferences(decl: DeclarationsForNamespace, importedNamespaces: List<TypesNamespace>) {
        val typesDomain = _typesDomain ?: return
        decl.resolveTypeReferences(typesDomain, _grammarNamespace, importedNamespaces) { grp, path ->
            raiseError(grp, ReferencesIssues.REF_025_TYPE_UNION_CYCLE, "'type-union ${grp.name.value}' uses itself: ${path.joinToString(" -> ") { it.value }}")
        }
    }

    /**
     * the types written in [refs] ('refers-to', 'of-type'), each with the type it refers to (null if not found), the members of a
     * 'type-union' in place of its name, transitively: the name as written is needed for a message, so this follows the 'type-union' declarations
     * of the namespace block being checked (a member that is not found is not an alternative of the UnionType); distinct by name, in order
     */
    private fun writtenTypes(refs: List<ResolvableReference<ReferenceKey, TypeDefinition>>): List<Pair<PossiblyQualifiedName, TypeDefinition?>> {
        val result = mutableListOf<Pair<PossiblyQualifiedName, TypeDefinition?>>()
        val visited = mutableSetOf<SimpleName>()
        fun add(list: List<ResolvableReference<ReferenceKey, TypeDefinition>>) {
            list.forEach { ref ->
                val td = ref.resolved
                // the union of the definition, or of a definition it extends (q29b, sentence check T2)
                val grp = if (null != td && td.isTypeUnion) _declarations?.let { d ->
                    (listOf(d) + ReferencesFlattening.allBasesOf(d)).firstNotNullOfOrNull { x -> x.typeGroup.firstOrNull { (it as? TypeGroupDefault)?.unionType === td } }
                        ?: d.findOwnedTypeGroupOrNull(td.name)
                } else null
                when {
                    null != grp -> if (visited.add(grp.name)) add(grp.typeDefinition)
                    result.none { it.first == ref.key.asPossiblyQualifiedName } -> result.add(Pair(ref.key.asPossiblyQualifiedName, td))
                }
            }
        }
        add(refs)
        return result
    }

    /** a type name of the cross-reference definition, see findCrossReferenceTypeOrNull */
    private fun findReferredToType(name: PossiblyQualifiedName, importedNamespaces: List<TypesNamespace>): TypeDefinition? =
        _typesDomain?.findCrossReferenceTypeOrNull(_grammarNamespace, importedNamespaces, name)

}