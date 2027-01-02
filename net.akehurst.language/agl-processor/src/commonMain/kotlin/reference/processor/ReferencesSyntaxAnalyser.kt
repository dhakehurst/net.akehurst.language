/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *         http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package net.akehurst.language.reference.processor

import net.akehurst.language.base.api.ReferenceKeyExt.asReferenceKey
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.key
import net.akehurst.language.base.processor.unquoteAglString
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.reference.api.ReferenceExpression
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.api.CastExpression
import net.akehurst.language.expressions.api.InfixExpression
import net.akehurst.language.expressions.api.PropertyCall
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.api.TypeReferenceExpression
import net.akehurst.language.expressions.api.TypeTestExpression
import net.akehurst.language.expressions.api.UnionTypeReference
import net.akehurst.language.expressions.asm.CastExpressionDefault
import net.akehurst.language.expressions.asm.InfixExpressionDefault
import net.akehurst.language.expressions.asm.NamedTypeReferenceDefault
import net.akehurst.language.expressions.asm.TypeReferenceExpressionDefault
import net.akehurst.language.expressions.asm.TypeTestExpressionDefault
import net.akehurst.language.expressions.asm.UnionTypeReferenceDefault
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.processor.ExpressionsSyntaxAnalyser
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.CrossReferenceNamespace
import net.akehurst.language.reference.api.DeclarationsForNamespace
import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.reference.api.ScopeImportKind
import net.akehurst.language.reference.asm.*
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.ParsePath
import net.akehurst.language.sppt.api.SpptDataNodeInfo

class ReferencesSyntaxAnalyser : SyntaxAnalyserByMethodRegistrationAbstract<CrossReferenceDomain>() {

    override fun registerHandlers() {
        super.register(this::unit)
        super.register(this::namespace)
        super.register(this::definition)
        super.register(this::extends)
        super.register(this::override)
        super.register(this::rootDeclaration)
        super.register(this::importIntoScope)
        super.register(this::scopeForall)
        super.register(this::typeGroup)
        super.register(this::globalPrefix)
        super.register(this::globalIdentifiable)
        super.register(this::scope)
        super.register(this::identifiable)
        super.register(this::referTo)
        super.register(this::shared)
        super.register(this::sharedDeclaration)
        super.register(this::scopeItem)
        super.register(this::identifyingExpressions)
        super.register(this::inScope)
        super.register(this::visibility)
        super.register(this::aliasFor)
        super.register(this::entry)
        super.register(this::scopeImport)
        super.register(this::importDefinition)
        super.register(this::importKind)
        super.register(this::recursive)
        super.register(this::inheritDefinition)
        super.register(this::inheritNamedDefinition)
        super.register(this::inheritByPositionDefinition)
        super.register(this::namedPath)
        super.register(this::namedSegment)
        super.register(this::fromInherited)
        super.register(this::referenceDefinition)
        super.register(this::referenceExpression)
        super.register(this::propertyReferenceExpression)
        super.register(this::propertyReferenceWhen)
        super.register(this::propertyWhenOption)
        super.register(this::propertyWhenElse)
        super.register(this::identifiedBy)
        super.register(this::refersToEntry)
        super.register(this::propertyWhenItem)
        super.register(this::from)
        super.register(this::fromElse)
        super.register(this::condition)
        super.register(this::collectionReferenceExpression)
        super.register(this::rootOrNavigation)
        super.register(this::ofType)
        super.register(this::typeReferences)
        super.register(this::possiblyQualifiedTypeReference)
        super.register(this::simpleTypeName)
    }

    data class PropertyValue(
        val asmObject: Any,
        val value: String
    )

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("Expressions") to ExpressionsSyntaxAnalyser()
    )

    //  Base::unit = options* namespace* ;
    private fun unit(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): CrossReferenceDomainDefault {
        val options = children[0] as List<Pair<String, String>>
        val namespace = children[1] as List<CrossReferenceNamespace>

        return domainFor(options.toMap(), namespace, locationForNode(sentence, nodeInfo.node)) { optHolder, nss ->
            CrossReferenceDomainDefault(SimpleName("Unit"), optHolder, nss)
        }
    }

    // namespace = 'namespace' possiblyQualifiedName option* import* definition* ; (from Base)
    private fun namespace(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): CrossReferenceNamespace {
        val qualifiedName = children[1] as PossiblyQualifiedName
        val options = (children[2] as List<Pair<String, Any>>?) ?: emptyList()
        val imports = (children[3] as List<Import>?) ?: emptyList()
        val definitions = (children[4] as List<(CrossReferenceNamespace) -> Unit>?) ?: emptyList()

        val nsLocation = locationForNode(sentence, nodeInfo.node)
        val ns = namespaceFor(qualifiedName.asQualifiedName(null), options.toMap(), imports, nsLocation) { optHolder, imps ->
            CrossReferenceNamespaceDefault(qualifiedName = qualifiedName.asQualifiedName(null), options = optHolder, import = imps)
        }
        locationMap[qualifiedName]?.let { locationMap.add(ParsePath(), PropertyValue(ns, "qualifiedName"), it) }
        definitions.forEach { it.invoke(ns) }
        return ns
    }

    // override definition = 'references' IDENTIFIER extends? '{' rootDeclaration* scope* referenceDefinition* '}' ;
    private fun definition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (CrossReferenceNamespace) -> Unit {
        val name = SimpleName(children[1] as String)
        val extendsLambda = children[2] as ((CrossReferenceNamespace) -> List<DefinitionReference<DeclarationsForNamespace>>)?
        val rootDeclarations = (children[4] as List<Any>?) ?: emptyList()
        val rootIdentifiables = rootDeclarations.filterIsInstance<IdentifiableDefault>()
        val importsIntoScope = rootDeclarations.filterIsInstance<ScopeImportDefault>()
        val typeGroups = rootDeclarations.filterIsInstance<TypeGroupDefault>()
        val globalPrefixes = rootDeclarations.filterIsInstance<GlobalPrefix>()
        val globalIdentifiables = rootDeclarations.filterIsInstance<GlobalIdentifiableDefault>()
        val sharedDeclarations = rootDeclarations.filterIsInstance<SharedDeclarationDefault>()
        val scopes = (children[5] as List<ScopeDefinitionDefault>?) ?: emptyList()
        val referenceDefinitions = (children[6] as List<ReferenceDefinitionDefault>?) ?: emptyList()
        val location = locationForNode(sentence, nodeInfo.node)
        // the location of the definition's name (issues about the definition as a whole point at it)
        val nameLocation = Regex("references\\s+(${Regex.escape(name.value)})").find(sentence.textAt(location.position, location.length))
            ?.let { m -> sentence.locationFor(location.position + m.groups[1]!!.range.first, name.value.length) } ?: location
        return { ns ->
            when {
                // a second definition with the same name is reported, not added (the first one is kept)
                null != ns.findOwnedDefinitionOrNull(name) -> issues.error(
                    nameLocation, ReferencesIssues.REF_001_NAMESPACE_DEFINED_TWICE,
                    "Namespace '${ns.qualifiedName.value}' already has a references definition named '${name.value}', this one is ignored"
                )

                else -> {
                    val decl = DeclarationsForNamespaceDefault(ns, name, extendsLambda?.invoke(ns) ?: emptyList())
                    locationMap.add(ParsePath(), decl, nameLocation)
                    val where = "references '${decl.qualifiedName.value}'"
                    (decl.findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.identifiables as MutableList?)?.addAll(rootIdentifiables)
                    // top-level 'import-into-scope' declarations are held by the root scope definition (like top-level 'identify')
                    (decl.findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.scopeImports as MutableList?)?.addAll(importsIntoScope)
                    scopes.forEach {
                        // one 'scope' block per type: a second block for the same type is an error (it would replace the first)
                        if (null != decl.findOwnedScopeDefinitionForTypeOrNull(it.scopeForType.key.asPossiblyQualifiedName)) {
                            issues.error(locationMap[it.scopeForType.key.asPossiblyQualifiedName], ReferencesIssues.REF_002_DUPLICATE_SCOPE, "There is more than one 'scope ${it.scopeForType.key.asString(".")} { }' block in $where, only one is allowed for a type", data = null)
                        }
                        decl.setScopeDefinition(it)
                    }
                    // one 'in' block per type: a second block for the same type is an error, the first is kept (DN4)
                    val seen = mutableSetOf<PossiblyQualifiedName>()
                    referenceDefinitions.forEach {
                        if (seen.add(it.inType.key.asPossiblyQualifiedName)) {
                            decl.references.add(it)
                        } else {
                            issues.error(locationMap[it.inType.key.asPossiblyQualifiedName], ReferencesIssues.REF_003_DUPLICATE_IN, "There is more than one 'in ${it.inType.key.asString(".")} { }' block in $where, only one is allowed for a type", data = null)
                        }
                    }
                    typeGroups.forEach {
                        if (it.isOverride.not() && null != decl.typeGroup.firstOrNull { tg -> tg.isOverride.not() && tg.name == it.name }) {
                            issues.error(locationMap[it], ReferencesIssues.REF_004_DUPLICATE_TYPE_UNION, "There is more than one 'type-union ${it.name.value}' in $where", data = null)
                        }
                        decl.setTypeGroup(it)
                    }
                    globalPrefixes.drop(1).forEach {
                        issues.error(locationMap[it], ReferencesIssues.REF_005_DUPLICATE_GLOBAL_PREFIX, "There is more than one 'global-prefix' in $where, only one is allowed", data = null)
                    }
                    globalPrefixes.firstOrNull()?.let { gp ->
                        when {
                            gp.prefix.isEmpty() -> issues.error(locationMap[gp], ReferencesIssues.REF_006_EMPTY_GLOBAL_PREFIX, "In $where, the 'global-prefix' must not be empty", data = null)
                            else -> decl.globalPrefix = gp.prefix
                        }
                    }
                    globalIdentifiables.forEach { gid ->
                        // one 'globally-identify' per type
                        if (decl.globalIdentifiable.any { it.typeDefinition.key == gid.typeDefinition.key }) {
                            issues.error(locationMap[gid], ReferencesIssues.REF_007_DUPLICATE_GLOBALLY_IDENTIFY, "There is more than one 'globally-identify ${gid.typeDefinition.key.asString(".")}' in $where, only one is allowed for a type", data = null)
                        } else {
                            decl.globalIdentifiable.add(gid)
                        }
                    }
                    decl.sharedDeclaration.addAll(sharedDeclarations)
                    setLocationFor(decl, nodeInfo, sentence)
                }
            }
        }
    }

    // extends = ':' [possiblyQualifiedName / ',']+ ;
    private fun extends(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (CrossReferenceNamespace) -> List<DefinitionReference<DeclarationsForNamespace>> {
        val names = (children[1] as List<Any>).toSeparatedList<Any, PossiblyQualifiedName, String>().items
        return { ns ->
            names.map { pqn ->
                DefinitionReferenceDefault<DeclarationsForNamespace>(ns, pqn).also { ref -> locationMap[pqn]?.let { loc -> locationMap.add(ParsePath(), ref, loc) } }
            }
        }
    }

    // override = 'override' ;
    private fun override(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Boolean = true

    /** C1 (Definition refdef): 'override' stands on single lines only, not on a whole 'scope', 'in' or 'forall' block */
    private fun overrideOnBlock(isOverride: Boolean, nodeInfo: SpptDataNodeInfo, sentence: Sentence, block: String) {
        if (isOverride) issues.error(
            locationForNode(sentence, nodeInfo.node), ReferencesIssues.REF_086_OVERRIDE_NOT_ON_A_LINE,
            "'override' is written on the block '$block', it stands on single lines only (each keyed line inside that replaces an inherited one)", data = null
        )
    }

    /** the value of a 'global-prefix' line (an object, so that its location can be recorded) */
    private class GlobalPrefix(val prefix: String)

    // globalPrefix = 'global-prefix' STRING ;
    private fun globalPrefix(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): GlobalPrefix =
        GlobalPrefix(unquote(children[1] as String)).also { setLocationFor(it, nodeInfo, sentence) }

    // globalIdentifiable = 'globally-identify' possiblyQualifiedTypeReference 'by' expression ;
    private fun globalIdentifiable(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): GlobalIdentifiableDefault {
        val isOverride = true == children[0]
        val typeName = children[2] as PossiblyQualifiedName
        val expression = children[4] as Expression
        val gid = GlobalIdentifiableDefault(typeName, expression, isOverride)
        setLocationFor(gid, nodeInfo, sentence)
        locationMap[typeName]?.let { locationMap.add(ParsePath(), PropertyValue(gid, "typeDefinition"), it) }
        locationMap[expression]?.let { locationMap.add(ParsePath(), PropertyValue(gid, "identifiedBy"), it) }
        return gid
    }

    private fun unquote(s: String): String = when {
        s.startsWith("'") -> unquoteAglString(s)
        else -> s
    }

    // typeGroup = override? 'type-union' possiblyQualifiedName '=' typeReferences ;
    // the name of a new union is a simple name; 'override type-union b.N' names the union of an extended definition it replaces (DP119)
    private fun typeGroup(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): TypeGroupDefault {
        val isOverride = true == children[0]
        val name = children[2] as PossiblyQualifiedName
        val members: List<ResolvableReference<ReferenceKey, net.akehurst.language.types.api.TypeDefinition>> = (children[4] as List<PossiblyQualifiedName>).map { ResolvableReferenceDefault<ReferenceKey, net.akehurst.language.types.api.TypeDefinition>(it.asReferenceKey) }
        if (isOverride.not() && name is QualifiedName) {
            issues.error(locationForNode(sentence, nodeInfo.node), ReferencesIssues.REF_004_DUPLICATE_TYPE_UNION, "The name of a new 'type-union' is a simple name, '${name.value}' is qualified (only 'override type-union' names the union of an extended definition)", data = null)
        }
        return TypeGroupDefault(name.simpleName, members, isOverride, name).also { setLocationFor(it, nodeInfo, sentence) }
    }

    // rootDeclaration = identifiable | importIntoScope ;
    private fun rootDeclaration(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Any =
        children[0] as Any

    // scope = override? 'scope' possiblyQualifiedTypeReference '{' identifiable* scopeImport* '}' ;
    private fun scope(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeDefinitionDefault {
        val simpleTypeName = children[2] as PossiblyQualifiedName
        overrideOnBlock(true == children[0], nodeInfo, sentence, "scope ${simpleTypeName.value}")
        val identifiables = (children[4] as List<IdentifiableDefault>?) ?: emptyList()
        val scopeImports = (children[5] as List<ScopeImportDefault>?) ?: emptyList()
        val scope = ScopeDefinitionDefault(simpleTypeName)
        scope.identifiables.addAll(identifiables)
        scope.scopeImports.addAll(scopeImports)
        locationMap.add(ParsePath(), PropertyValue(scope, "typeReference"), locationMap[simpleTypeName]!!)
        return scope
    }

    // identifyingExpressions = [expression / '|']+ ;
    private fun identifyingExpressions(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<Expression> =
        (children as List<Any?>).toSeparatedList<Any?, Expression, String>().items

    // scopeItem = identifiable | referTo ;
    private fun scopeItem(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Any =
        children[0] as Any

    // shared = 'shared' ;
    private fun shared(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Boolean = true

    // sharedDeclaration = 'shared' possiblyQualifiedTypeReference ;
    private fun sharedDeclaration(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): SharedDeclarationDefault {
        val typeName = children[1] as PossiblyQualifiedName
        val sd = SharedDeclarationDefault(typeName)
        setLocationFor(sd, nodeInfo, sentence)
        locationMap[typeName]?.let { locationMap.add(ParsePath(), PropertyValue(sd, "simpleTypeName"), it) }
        return sd
    }

    // identifiable = 'identify' shared? possiblyQualifiedTypeReference 'by' expression ;
    private fun identifiable(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): IdentifiableDefault {
        val isOverride = true == children[0]
        val shared = true == children[2]
        val simpleTypeName = children[3] as PossiblyQualifiedName
        val expression = children[5] as Expression
        val identifiable = IdentifiableDefault(simpleTypeName, listOf(expression), shared = shared, isOverride = isOverride)
        setLocationFor(identifiable, nodeInfo, sentence)
        locationMap.add(ParsePath(), PropertyValue(identifiable, "simpleTypeName"), locationMap[simpleTypeName]!!)
        locationMap[expression]?.let { locationMap.add(ParsePath(), PropertyValue(identifiable, "expression"), it) }
        return identifiable
    }

    // referTo = 'refer-to' possiblyQualifiedTypeReference 'by' identifyingExpressions inScope? visibility? aliasFor? entry? ;
    private fun referTo(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): IdentifiableDefault {
        val isOverride = true == children[0]
        val simpleTypeName = children[2] as PossiblyQualifiedName
        val alternatives = unionAfterTypeOperator(children[4] as List<Expression>)
        val expression = alternatives.first()
        val inScope = children[5] as Expression?
        val visibility = children[6] as Expression?
        val aliasFor = children[7] as NavigationExpression?
        val entry = children[8] as Expression?
        val identifiable = IdentifiableDefault(simpleTypeName, alternatives, visibility, aliasFor, inScope, entry, referTo = true, isOverride = isOverride)
        setLocationFor(identifiable, nodeInfo, sentence)
        inScope?.let { locationMap[it]?.let { loc -> locationMap.add(ParsePath(), PropertyValue(identifiable, "inScope"), loc) } }
        locationMap.add(ParsePath(), PropertyValue(identifiable, "simpleTypeName"), locationMap[simpleTypeName]!!)
        locationMap.add(ParsePath(), PropertyValue(identifiable, "expression"), locationMap[expression]!!)
//        locationMap[PropertyValue(identifiable, "simpleTypeName")] = locationMap[simpleTypeName]!!
//        locationMap[PropertyValue(identifiable, "expression")] = locationMap[expression]!!
        return identifiable
    }

    /**
     * UN5/UN7 (union types design, David 26 Dec 2026): in 'identify T by e1 | e2' a '|' after 'as', 'as?' or 'is' is part of a union type,
     * as everywhere else, so 'e as A | B' is one expression, a cast to 'A | B'; two expressions are written '(e as A) | b'.
     * The grammar is ambiguous there (an identifying expression can be a name), so the reading is decided here:
     * an expression that is a type name, after one that ends with an unbracketed type operand, is another alternative of that type.
     */
    private fun unionAfterTypeOperator(expressions: List<Expression>): List<Expression> {
        val result = mutableListOf<Expression>()
        for (e in expressions) {
            val last = result.lastOrNull()
            val tn = typeNameOrNull(e)
            val merged = if (null != last && null != tn) withUnionAlternative(last, NamedTypeReferenceDefault(tn, emptyList(), false)) else null
            when (merged) {
                null -> result.add(e)
                else -> {
                    locationMap[last]?.let { loc -> locationMap.add(ParsePath(), merged, loc) }
                    result[result.lastIndex] = merged
                }
            }
        }
        return result
    }

    /** the type name that [e] could also be read as: a name, or names separated by '.' (a navigation of plain property calls) */
    private fun typeNameOrNull(e: Expression): PossiblyQualifiedName? = when (e) {
        is RootExpression -> when {
            e.isNothing || e.isSelf || e.asReference || e.name.startsWith("$") -> null
            else -> SimpleName(e.name)
        }

        is NavigationExpression -> {
            val start = typeNameOrNull(e.start)
            val parts = e.parts.map { (it as? PropertyCall)?.takeIf { pc -> pc.asReference.not() }?.propertyName }
            when {
                null == start || start !is SimpleName || parts.any { it == null } -> null
                else -> (listOf(start.value) + parts.filterNotNull()).joinToString(".").asPossiblyQualifiedName
            }
        }

        else -> null
    }

    /** [e] with [alt] added to the union of its last, unbracketed, type operand; null if [e] does not end with one */
    private fun withUnionAlternative(e: Expression, alt: TypeReference): Expression? {
        fun union(tr: TypeReference): TypeReference = when (tr) {
            is UnionTypeReference -> UnionTypeReferenceDefault(tr.alternatives + alt, tr.isNullable)
            else -> UnionTypeReferenceDefault(listOf(tr, alt), false)
        }
        return when (e) {
            is CastExpression -> CastExpressionDefault(e.expression, union(e.targetType), e.isSafe)
            is TypeTestExpression -> TypeTestExpressionDefault(e.expression, union(e.targetType))
            // EP53: 'a or b is T' keeps the type operand as the last item of the chain
            is InfixExpression -> when (val lastOperand = e.expressions.last()) {
                is TypeReferenceExpression -> InfixExpressionDefault(e.expressions.dropLast(1) + TypeReferenceExpressionDefault(union(lastOperand.targetType)), e.operators)
                else -> null
            }

            else -> null
        }
    }

    // inScope = 'in-scope' expression ;
    private fun inScope(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[1] as Expression

    // visibility = 'visibility' expression ;
    private fun visibility(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[1] as Expression

    // aliasFor = 'alias-for' rootOrNavigation ;
    private fun aliasFor(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): NavigationExpression =
        asNavigation(children[1] as Expression)

    // entry = 'entry' expression ;
    private fun entry(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[1] as Expression

    // scopeImport = importDefinition | inheritDefinition ;
    private fun scopeImport(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportDefault =
        children[0] as ScopeImportDefault

    // importDefinition = 'import' scopeForall? importKind rootOrNavigation recursive? visibility? condition? ;
    private fun importDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportDefault {
        val forall = children[1] as Pair<Expression, List<PossiblyQualifiedName>>?
        val kind = children[2] as ScopeImportKind
        val target = asNavigation(children[3] as Expression)
        val recursive = children[4] as Expression?
        val visibility = children[5] as Expression?
        val condition = children[6] as Expression?
        return ScopeImportDefault(kind, forall?.first ?: RootExpressionDefault.SELF, (forall?.second ?: emptyList()).asTypeOrGroupReferences(), target, recursive, visibility, condition)
    }

    // scopeForall = 'forall' rootOrNavigation ofType? ;
    private fun scopeForall(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<Expression, List<PossiblyQualifiedName>> =
        Pair(children[1] as Expression, (children[2] as List<PossiblyQualifiedName>?) ?: emptyList())

    // importIntoScope = 'import-into-scope' possiblyQualifiedTypeReference importKind rootOrNavigation recursive? visibility? condition? ;
    private fun importIntoScope(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportDefault {
        val ofType = children[1] as PossiblyQualifiedName
        val kind = children[2] as ScopeImportKind
        val target = asNavigation(children[3] as Expression)
        val recursive = children[4] as Expression?
        val visibility = children[5] as Expression?
        val condition = children[6] as Expression?
        return ScopeImportDefault(kind, RootExpressionDefault.SELF, listOf(ofType).asTypeOrGroupReferences(), target, recursive, visibility, condition, intoScope = true)
    }

    // importKind = 'members-of' | 'element' | 'entry' ;
    private fun importKind(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportKind =
        when (children[0] as String) {
            "element" -> ScopeImportKind.IMPORT_ELEMENT
            "entry" -> ScopeImportKind.IMPORT_ENTRY
            else -> ScopeImportKind.IMPORT_MEMBERS
        }

    // recursive = 'recursive' expression ;
    private fun recursive(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[1] as Expression

    // inheritDefinition = 'inherit' scopeForall? 'members-of' rootOrNavigation condition? ;
    private fun inheritDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportDefault {
        val forall = children[1] as Pair<Expression, List<PossiblyQualifiedName>>?
        val target = asNavigation(children[3] as Expression)
        val condition = children[4] as Expression?
        return ScopeImportDefault(ScopeImportKind.INHERIT, forall?.first ?: RootExpressionDefault.SELF, (forall?.second ?: emptyList()).asTypeOrGroupReferences(), target, null, null, condition)
    }

    // inheritNamedDefinition = 'inherit' 'named' namedPath condition? ;
    private fun inheritNamedDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportDefault {
        val named = children[2] as List<String>
        val condition = children[3] as Expression?
        val nothing = NavigationExpressionDefault(RootExpressionDefault.NOTHING, emptyList())
        return ScopeImportDefault(ScopeImportKind.INHERIT, RootExpressionDefault.NOTHING, emptyList(), nothing, null, null, condition, named)
    }

    // inheritByPositionDefinition = 'inherit' 'by-position' condition? ;
    private fun inheritByPositionDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ScopeImportDefault {
        val condition = children[2] as Expression?
        val nothing = NavigationExpressionDefault(RootExpressionDefault.NOTHING, emptyList())
        return ScopeImportDefault(ScopeImportKind.INHERIT, RootExpressionDefault.NOTHING, emptyList(), nothing, null, null, condition, byPosition = true)
    }

    // namedPath = [namedSegment / '.']+ ;
    private fun namedPath(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<String> =
        (children as List<Any?>).toSeparatedList<Any?, String, String>().items

    // namedSegment = IDENTIFIER | STRING ;  a STRING is written in single quotes, with the agl escapes (EP65)
    private fun namedSegment(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        (children[0] as String).let { s ->
            when {
                s.startsWith("'") -> unquoteAglString(s)
                else -> s
            }
        }

    // fromInherited = 'inherited' ;
    private fun fromInherited(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Boolean = true

    private fun asNavigation(expr: Expression): NavigationExpression = when (expr) {
        is NavigationExpression -> expr
        is RootExpression -> NavigationExpressionDefault(RootExpressionDefault(expr.name), emptyList())
        else -> {
            issues.error(locationMap[expr], ReferencesIssues.REF_008_NOT_A_NAVIGATION, "Expected a navigation, got '${expr.asString()}'", data = null)
            NavigationExpressionDefault(RootExpressionDefault.ERROR, emptyList())
        }
    }

    // referenceDefinition = 'in' possiblyQualifiedTypeReference '{' referenceExpression* '}' ;
    private fun referenceDefinition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ReferenceDefinitionDefault {
        val inTypeName = children[2] as PossiblyQualifiedName
        overrideOnBlock(true == children[0], nodeInfo, sentence, "in ${inTypeName.value}")
        val referenceExpressionList = flatReferenceExpressions(children[4])
        val def = ReferenceDefinitionDefault(inTypeName, referenceExpressionList)
//        locationMap[PropertyValue(def, "in")] = locationMap[inTypeName]!!
        locationMap.add(ParsePath(), PropertyValue(def, "in"), locationMap[inTypeName]!!)
        // locationMap[PropertyValue(def, "propertyReference")] = locationMap[referringPropertyName]!!
        //typeReferences.forEachIndexed { i, n ->
        //    locationMap[PropertyValue(def, "typeReferences[$i]")] = n.second
        //}
        return def
    }

    // the value of 'referenceExpression*' (a 'property p when { ... }' is one reference expression, David 1 January 2027)
    private fun flatReferenceExpressions(child: Any?): List<ReferenceExpressionAbstract> =
        ((child as List<Any?>?) ?: emptyList()).map { it as ReferenceExpressionAbstract }

    //referenceExpression = propertyReferenceExpression | propertyReferenceWhen | collectionReferenceExpression ;
    private fun referenceExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Any =
        children[0]!!

    // propertyReferenceWhen = 'property' rootOrNavigation 'when' '{' propertyWhenItem+ '}' ;
    // one object that owns the navigation and the options, in order ('else' has no condition); the first option whose condition holds is used
    private fun propertyReferenceWhen(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ReferenceExpressionPropertyWhenDefault {
        val isOverride = true == children[0]
        val navigation = asNavigation(children[2] as Expression)
        val options = children[5] as List<WhenOption>
        options.dropLast(1).filter { null == it.condition }.forEach {
            issues.error(locationMap[navigation], ReferencesIssues.REF_009_ELSE_NOT_LAST, "In 'property ${navigation.asString()} when { }', 'else' must be the last option", data = null)
        }
        val whenExpr = ReferenceExpressionPropertyWhenDefault(navigation, options.map { opt ->
            ReferenceWhenOptionDefault(opt.condition, opt.typeReferences.asTypeOrGroupReferences(), opt.from?.first, opt.from?.second, opt.from?.third ?: false, opt.refersToEntry, opt.identifiedBy)
        }, isOverride)
        // the options seen as reference expressions for the property are where their issues are reported
        whenExpr.optionAsProperty.forEachIndexed { i, it ->
            locationMap[children[2]]?.let { loc -> locationMap.add(ParsePath(), PropertyValue(it, "propertyReference"), loc) }
            options[i].typeReferences.forEachIndexed { j, n ->
                locationMap.add(ParsePath(), PropertyValue(it, "typeReferences[$j]"), locationMap[n]!!)
            }
        }
        return whenExpr
    }

    // propertyWhenItem = propertyWhenOption | propertyWhenElse ;
    private fun propertyWhenItem(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WhenOption =
        children[0] as WhenOption

    private data class WhenOption(
        val condition: Expression?, val typeReferences: List<PossiblyQualifiedName>, val from: Triple<NavigationExpression, NavigationExpression?, Boolean>?, val identifiedBy: Expression?,
        val refersToEntry: Boolean
    )

    // propertyWhenOption = expression '->' 'refers-to' refersToEntry? typeReferences identifiedBy? from? ;
    private fun propertyWhenOption(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WhenOption =
        WhenOption(
            children[0] as Expression, children[4] as List<PossiblyQualifiedName>, children[6] as Triple<NavigationExpression, NavigationExpression?, Boolean>?, children[5] as Expression?,
            (children[3] as Boolean?) ?: false
        )

    // propertyWhenElse = 'else' '->' 'refers-to' refersToEntry? typeReferences identifiedBy? from? ;
    private fun propertyWhenElse(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): WhenOption =
        WhenOption(
            null, children[4] as List<PossiblyQualifiedName>, children[6] as Triple<NavigationExpression, NavigationExpression?, Boolean>?, children[5] as Expression?,
            (children[3] as Boolean?) ?: false
        )

    // identifiedBy = 'by' expression ;
    private fun identifiedBy(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression = children[1] as Expression

    // refersToEntry = 'entry' ;
    private fun refersToEntry(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Boolean = true

    //propertyReferenceExpression = 'property' rootOrNavigation 'refers-to' refersToEntry? typeReferences identifiedBy? from? condition? ;
    private fun propertyReferenceExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ReferenceExpressionPropertyDefault {
        val isOverride = true == children[0]
        val expr = children[2] as Expression
        val refersToEntry = (children[4] as Boolean?) ?: false
        val typeReferences = children[5] as List<PossiblyQualifiedName>
        val identifiedBy = children[6] as Expression?
        val from = children[7] as Triple<NavigationExpression, NavigationExpression?, Boolean>?
        val condition = children[8] as Expression?

        val navigation = when (expr) {
            is NavigationExpression -> expr
            is RootExpression -> NavigationExpressionDefault(RootExpressionDefault(expr.name), emptyList())
            else -> {
                issues.error(locationMap[expr], ReferencesIssues.REF_008_NOT_A_NAVIGATION, "After 'property' expected a property name or a navigation (e.g. 'a.b'), got '${expr.asString()}'", data = null)
                NavigationExpressionDefault(RootExpressionDefault.ERROR, emptyList())
            }
        }
        return ReferenceExpressionPropertyDefault(navigation, typeReferences.asTypeOrGroupReferences(), from?.first, condition, from?.second, from?.third ?: false, refersToEntry = refersToEntry, identifiedBy = identifiedBy, isOverride = isOverride).also {
            locationMap[expr]?.let { loc -> locationMap.add(ParsePath(), PropertyValue(it, "propertyReference"), loc) }
            typeReferences.forEachIndexed { i, n ->
//                locationMap[PropertyValue(it, "typeReferences[$i]")] = locationMap[n]!!
                locationMap.add(ParsePath(), PropertyValue(it, "typeReferences[$i]"), locationMap[n]!!)
            }
        }
    }

    // condition = 'when' expression ;
    private fun condition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[1] as Expression

    // from = 'from' fromInherited? rootOrNavigation fromElse? ;
    private fun from(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Triple<NavigationExpression, NavigationExpression?, Boolean> =
        Triple(asNavigation(children[2] as Expression), children[3] as NavigationExpression?, (children[1] as Boolean?) ?: false)

    // fromElse = 'else' rootOrNavigation ;
    private fun fromElse(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): NavigationExpression =
        asNavigation(children[1] as Expression)

    // collectionReferenceExpression = 'forall' rootOrNavigation ofType? condition? '{' referenceExpression* '}' ;
    private fun collectionReferenceExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): ReferenceExpressionCollectionDefault {
        val rootOrNavigation = children[2] as Expression
        overrideOnBlock(true == children[0], nodeInfo, sentence, "forall ${rootOrNavigation.asString()}")
        val ofType = (children[3] as List<PossiblyQualifiedName>?) ?: emptyList()
        val condition = children[4] as Expression?
        val referenceExpression = flatReferenceExpressions(children[6])
        return ReferenceExpressionCollectionDefault(rootOrNavigation, ofType.asTypeOrGroupReferences(), referenceExpression, condition)
    }

    // ofType = 'of-type' typeReferences ;
    private fun ofType(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<PossiblyQualifiedName> =
        children[1] as List<PossiblyQualifiedName>

    //rootOrNavigation = root | navigation ;
    private fun rootOrNavigation(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression =
        children[0] as Expression

    // typeReferences = [possiblyQualifiedTypeReference / '|']+
    private fun typeReferences(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<PossiblyQualifiedName> { //List<Pair<String, InputLocation>> {
        return (children as List<Any>).toSeparatedList<Any, PossiblyQualifiedName, String>().items
    }

    // possiblyQualifiedTypeReference = possiblyQualifiedName
    private fun possiblyQualifiedTypeReference(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PossiblyQualifiedName =
        children[0] as PossiblyQualifiedName

    // simpleTypeName = IDENTIFIER ;
    private fun simpleTypeName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): SimpleName =
        SimpleName((children[0] as String))

}