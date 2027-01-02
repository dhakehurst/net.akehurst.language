/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.builder

import net.akehurst.language.base.api.key
import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.reference.api.*
import net.akehurst.language.reference.asm.*

@DslMarker
annotation class CrossReferenceModelBuilderMarker

fun crossReferenceDomain(name:String, init: CrossReferenceDomainBuilder.() -> Unit): CrossReferenceDomain {
    val b = CrossReferenceDomainBuilder(name)
    b.init()
    return b.build()
}

@CrossReferenceModelBuilderMarker
class CrossReferenceDomainBuilder(
    private val _name:String,
) {

    private var _namespaces = mutableListOf<CrossReferenceNamespaceDefault>()

    /**
     * the references definition whose qualified name is [qualifiedName] (q29b.3): the types namespace its lines read, as namespace N with grammar G gives N.G;
     * it is 'references G' in namespace N (a name of one part is the definition 'references' of that namespace)
     */
    fun declarationsFor(qualifiedName: String, init: DeclarationsForNamespaceBuilder.() -> Unit) {
        val qn = QualifiedName(qualifiedName)
        val (nsName, defName) = when {
            qn.parts.size > 1 -> Pair(qn.front, qn.last)
            else -> Pair(qn, SimpleName("references"))
        }
        val ns = _namespaces.firstOrNull { it.qualifiedName == nsName } ?: CrossReferenceNamespaceDefault(nsName).also { _namespaces.add(it) }
        // a one-part name is a types namespace with a one-part name: the definition 'qn.references' reads its types through an import of it
        // (David 2 January 2027, the lines find their types only through the imports)
        if (qn.parts.size == 1 && ns.import.none { it.asQualifiedName == qn }) ns.addImport(Import(qn.value))
        val b = DeclarationsForNamespaceBuilder(ns, defName)
        b.init()
        val (_, imps) = b.build()
        imps.forEach { if (ns.import.none { i -> i == it }) ns.addImport(it) }
    }

    fun build(): CrossReferenceDomain {
        val result = CrossReferenceDomainDefault(SimpleName(_name), namespace =  _namespaces)
        return result
    }
}

@CrossReferenceModelBuilderMarker
class DeclarationsForNamespaceBuilder(
    private val namespace: CrossReferenceNamespace,
    private val name: SimpleName
) {
    private val _importedNamespaces = mutableListOf<Import>()
    private val _rootIdentifiables = mutableListOf<Identifiable>()
    private val _references = mutableListOf<ReferenceDefinition>()
    private val _scopes = mutableListOf<ScopeDefinition>()
    private val _globalIdentifiables = mutableListOf<GlobalIdentifiable>()
    private var _globalPrefix: String? = null

    /** 'global-prefix p' */
    fun globalPrefix(prefix: String) {
        _globalPrefix = prefix
    }

    fun import(namespaceQualifiedName: String) {
        _importedNamespaces.add(Import(namespaceQualifiedName))
    }

    fun identify(typeName: String, expressionStr: String) {
        val exprResult = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(exprResult.allIssues.errors.isEmpty()) { exprResult.allIssues.toString() }
        val expression = exprResult.asm ?: error("No expression created from given expressionStr")
        val i = IdentifiableDefault(typeName.asPossiblyQualifiedName, listOf(expression))
        _rootIdentifiables.add(i)
    }

    /** 'refer-to T by e' (identity design rule 9): a name to find objects of T by, no identity */
    fun referTo(typeName: String, expressionStr: String) {
        val exprResult = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(exprResult.allIssues.errors.isEmpty()) { exprResult.allIssues.toString() }
        val expression = exprResult.asm ?: error("No expression created from given expressionStr")
        _rootIdentifiables.add(IdentifiableDefault(typeName.asPossiblyQualifiedName, listOf(expression), referTo = true))
    }

    /** 'globally-identify T by e' */
    fun globallyIdentify(typeName: String, expressionStr: String) {
        val exprResult = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(exprResult.allIssues.errors.isEmpty()) { exprResult.allIssues.toString() }
        val expression = exprResult.asm ?: error("No expression created from given expressionStr")
        _globalIdentifiables.add(GlobalIdentifiableDefault(typeName.asPossiblyQualifiedName, expression))
    }

    fun scope(forTypeName: String, init: ScopeDefinitionBuilder.() -> Unit) {
        val b = ScopeDefinitionBuilder(forTypeName.asPossiblyQualifiedName)
        b.init()
        val sd = b.build()
        check(_scopes.none { it.scopeForType.key == sd.scopeForType.key }) { "References for namespace '${namespace.qualifiedName.value}' already contain a scope for type '${sd.scopeForType.key.asString(".")}'" }
        _scopes.add(sd)
    }

    fun reference(inType: String, init: ReferenceDefinitionBuilder.() -> Unit) {
        val b = ReferenceDefinitionBuilder(inType.asPossiblyQualifiedName)
        b.init()
        _references.add(b.build())
    }

    fun build(): Pair<DeclarationsForNamespace, List<Import>> {
        val result = DeclarationsForNamespaceDefault(namespace, name)
        (result.findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.identifiables as MutableList?)?.addAll(_rootIdentifiables)
        _scopes.forEach { result.setScopeDefinition(it) }
        result.references.addAll(_references)
        result.globalIdentifiable.addAll(_globalIdentifiables)
        result.globalPrefix = _globalPrefix
        return Pair(result,_importedNamespaces)
    }
}

@CrossReferenceModelBuilderMarker
class ScopeDefinitionBuilder(
    private val _forTypeName: PossiblyQualifiedName
) {
    private val _identifiables = mutableListOf<Identifiable>()

    fun identify(typeName: String, expressionStr: String) {
        val exprResult = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(exprResult.allIssues.errors.isEmpty()) { exprResult.allIssues.toString() }
        val expression = exprResult.asm ?: error("No expression created from given expressionStr")
        val i = IdentifiableDefault(typeName.asPossiblyQualifiedName, listOf(expression))
        _identifiables.add(i)
    }

    /** 'refer-to T by e' (identity design rule 9): a name to find objects of T by, no identity */
    fun referTo(typeName: String, expressionStr: String) {
        val exprResult = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(exprResult.allIssues.errors.isEmpty()) { exprResult.allIssues.toString() }
        val expression = exprResult.asm ?: error("No expression created from given expressionStr")
        _identifiables.add(IdentifiableDefault(typeName.asPossiblyQualifiedName, listOf(expression), referTo = true))
    }

    fun build(): ScopeDefinition {
        val result = ScopeDefinitionDefault(_forTypeName)
        result.identifiables.addAll(_identifiables)
        return result
    }
}

@CrossReferenceModelBuilderMarker
class ReferenceDefinitionBuilder(
    private val _inType: PossiblyQualifiedName
) {
    val _refExpressionList = mutableListOf<ReferenceExpression>()

    /** 'property p refers-to T from e', with 'by x' when [identifiedByStr] is given (identity design rule 9) */
    fun property(referringPropertyStr: String, refersToTypes: List<String>, fromExpressionStr: String?, identifiedByStr: String? = null) {
        val exprResult = Agl.registry.agl.expressions.processor!!.process(referringPropertyStr)
        check(exprResult.allIssues.errors.isEmpty()) { exprResult.allIssues.toString() }
        val refPropNav = exprResult.asm?.let {
            when (it) {
                is NavigationExpression -> it
                is RootExpression -> NavigationExpressionDefault(RootExpressionDefault(it.name), emptyList())
                else -> error("Navigation cannot be created from given referringPropertyStr '$it'")
            }
        } ?: error("Navigation cannot be created from given expression '$fromExpressionStr'")

        val fromNav = fromExpressionStr?.let {
            val fromResult = Agl.registry.agl.expressions.processor!!.process(it)
            check(fromResult.allIssues.errors.isEmpty()) { fromResult.allIssues.toString() }
            fromResult.asm?.let { if (it is NavigationExpression) it else null } ?: error("Navigation not created from given fromExpressionStr")
        }

        val identifiedBy = identifiedByStr?.let {
            val byResult = Agl.registry.agl.expressions.processor!!.process(it)
            check(byResult.allIssues.errors.isEmpty()) { byResult.allIssues.toString() }
            byResult.asm ?: error("Expression not created from given identifiedByStr")
        }
        _refExpressionList.add(ReferenceExpressionPropertyDefault(refPropNav, refersToTypes.map { it.asPossiblyQualifiedName }.asTypeOrGroupReferences(), fromNav, identifiedBy = identifiedBy))
    }

    fun collection() {

    }

    fun build(): ReferenceDefinition {
        return ReferenceDefinitionDefault(_inType, _refExpressionList)
    }
}