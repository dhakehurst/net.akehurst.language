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

package net.akehurst.language.agl.simple

import net.akehurst.kotlinx.collections.mutableStackOf
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.AsmPathSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.scope.api.Scope
import net.akehurst.language.scope.api.SCOPE_FOR_TYPE_UNKNOWN
import net.akehurst.language.types.api.TypesDomain

/**
 * Creates scopes and sets semantic Path on AsmStructures, based on scopes and identifying expressions from CrossReference definitions
 */
class ScopeCreator(
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain,
    val context: SentenceContext, //TODO: use interface or something more abstract
    val sentenceIdentity: Any?,
    var replaceIfItemAlreadyExistsInScope: Boolean,
    var ifItemAlreadyExistsInScopeIssueKind: LanguageIssueKind?,
    val identifyingValueInFor:  (inTypeName: QualifiedName, item: AsmStructure) -> Any?,
    val locationMap: LocationMap,
    val issues: IssueHolder,
    /** further names of an element ('identify T by a | b': the values of b ...), it is added to the scope under each of them too */
    val otherIdentifyingValuesInFor: (inTypeName: QualifiedName, item: AsmStructure) -> List<Any> = { _, _ -> emptyList() },
    /** called for each name an element is added to a scope under, i.e. the element is declared with that name */
    val onDeclared: (item: AsmStructure, referableName: String) -> Unit = { _, _ -> },
    /** 'identify T by e in-scope p': the name path (the value of 'p') of the scope an element is added to, relative to the scope it would otherwise be added to; null if none */
    val inScopePathFor: (inTypeName: QualifiedName, item: AsmStructure) -> List<String>? = { _, _ -> null }
) : AsmTreeWalker {

    companion object {
        /** the name of the anonymous scope of an unnamed element is this prefix and a number; it cannot be written as a name in a reference */
        const val ANONYMOUS_SCOPE_PREFIX = "\$anonymous"
    }

    val currentScope = mutableStackOf(context.newScopeForSentence(sentenceIdentity))

    /**
     * the items added to a scope by this ScopeCreator (i.e. in this processing of the sentence): scope -> name -> (element, its type).
     * A second element with the same name (and a conforming type) in the same scope is a duplicate definition.
     * Items of the same sentence from an earlier processing (reprocessing the sentence) are not in here, so they are replaced, not reported.
     */
    /** the root element of the sentence, it owns the root scope */
    private var rootElement: AsmStructure? = null

    /** number of anonymous scopes created in a scope (for unnamed elements) */
    private val anonymousScopeCount = mutableMapOf<Scope, Int>()

    private val addedInThisRun = mutableMapOf<Scope, MutableMap<String, MutableList<Pair<AsmStructure, QualifiedName>>>>()

    /** the elements being walked (the top is the container of the next element) */
    private val containerStack = mutableStackOf<AsmStructure>()

    /** the element that owns each scope created in this run (the root scope is owned by the root element) */
    private val ownerOfScope = mutableMapOf<Scope, AsmStructure>()

    /** for each element walked: its container and the owner of the scope it is in */
    private val containerOf = mutableMapOf<AsmStructure, AsmStructure?>()
    private val ownerOf = mutableMapOf<AsmStructure, AsmStructure?>()

    /**
     * the elements for the special values in an identifying expression of 'el':
     * '\$container' the element that contains 'el' in the ASM, '\$owner' the element that owns the scope 'el' is added to, '\$root' the root element.
     */
    fun specialValuesFor(el: AsmStructure): Map<String, AsmStructure?> = mapOf(
        "\$container" to containerOf[el],
        "\$owner" to ownerOf[el],
        "\$root" to rootElement
    )

    override  fun beforeRoot(root: Any) {
        // the root element owns the root scope of the sentence (it is not an item in any scope), so that a 'scope' block for its type applies (e.g. imports at file level)
        if (root is AsmStructure) {
            rootElement = root
            val rootScope = currentScope.peek()
            ownerOfScope[rootScope] = root
            rootScope.ownerItem = context.createScopedItem.invoke(rootScope.scopePath, root, this.locationMap[root])
        }
    }

    override  fun afterRoot(root: Any) {

    }

    override  fun onNothing(owningProperty: AsmStructureProperty?, value: Unit) {}

    override  fun onPrimitive(owningProperty: AsmStructureProperty?, value: Any) {}

    override  fun beforeStructure(owningProperty: AsmStructureProperty?, value: AsmStructure) {
        val scope = currentScope.peek()
        containerOf[value] = if (containerStack.isEmpty) null else containerStack.peek()
        ownerOf[value] = if (value === rootElement) null else ownerOfScope[scope]

        // the identifying expression is the one for the scope the element is in ('scope' blocks), also when 'in-scope' adds it to another scope
        val inTypeName = scope.forTypeName
        val addScope = inScopeOf(scope, inTypeName, value) // also for the root element (e.g. a sentence that is one statement)
        addToScope(addScope, value, inTypeName)
        val chScope = createScope(addScope, value, inTypeName)
        if (chScope !== scope && !ownerOfScope.containsKey(chScope)) ownerOfScope[chScope] = value
        currentScope.push(chScope)
        containerStack.push(value)

        value.syntaxAnalyserPath = chScope.scopePath.fold(AsmPathSimple.ROOT) { acc, it -> acc.plus(it) }
    }

    override  fun onProperty(owner: AsmStructure, property: AsmStructureProperty) {}

    override  fun afterStructure(owningProperty: AsmStructureProperty?, value: AsmStructure) {
        currentScope.pop()
        containerStack.pop()
    }

    override  fun beforeList(owningProperty: AsmStructureProperty?, value: Collection<Any?>) {}

    override  fun afterList(owningProperty: AsmStructureProperty?, value: Collection<Any?>) {}

    /**
     * 'identify T by e in-scope p': the scope reached from 'scope' by the name path that 'p' gives for 'el' (each part a child scope, created if it does not exist);
     * 'scope' if there is no 'in-scope' or it gives no path.
     * Scopes of the same path in different sentences are one namespace (see ReferenceResolverSimple), so the element that owns the scope may be in another sentence.
     */
    private fun inScopeOf(scope: Scope, inTypeName: QualifiedName, el: AsmStructure): Scope {
        val path = inScopePathFor.invoke(inTypeName, el)
        return when {
            null == path || path.isEmpty() -> scope
            else -> path.fold(scope) { s, n -> s.createOrGetChildScope(n, SCOPE_FOR_TYPE_UNKNOWN) }
        }
    }

    private  fun createScope(parentScope: Scope, el: AsmStructure, inTypeName: QualifiedName = parentScope.forTypeName): Scope {
        return if (crossReferenceDomain.isScopeDefinedFor(typesDomain, el.qualifiedTypeName)) {
            val refInParent = identifyingValueInFor.invoke(inTypeName, el)
            when {
                // Nothing
                // the root element owns the root scope (see beforeRoot)
                el === rootElement && null == refInParent -> parentScope

                null == refInParent -> {
                    // an unnamed element: its members are in an anonymous scope of their own (found from inside it, not by name from outside).
                    // The scope knows its element via ownerItem, as it is not an item of the parent scope.
                    val n = anonymousScopeCount.getOrElse(parentScope) { 0 }
                    anonymousScopeCount[parentScope] = n + 1
                    val anon = parentScope.createOrGetChildScope("$ANONYMOUS_SCOPE_PREFIX$n", el.qualifiedTypeName)
                    anon.ownerItem = context.createScopedItem.invoke(anon.scopePath, el, this.locationMap[el])
                    anon
                }
                // String
                refInParent is String -> {
                    parentScope.createOrGetChildScope(refInParent, el.qualifiedTypeName)
                }
                // List<String>
                refInParent is List<*> && refInParent.isNotEmpty() && refInParent.all { it is String } -> {
                    //TODO("Think this needs fixing!")
                    val exp = SemanticAnalyserSimple.identifyingExpressionFor(typesDomain, crossReferenceDomain, inTypeName, el.qualifiedTypeName)
                    val scopeDefined = crossReferenceDomain.isScopeDefinedFor(typesDomain, el.qualifiedTypeName)
                    val idExprDefinedInScope = SemanticAnalyserSimple.identifyingExpressionFor(typesDomain, crossReferenceDomain, el.qualifiedTypeName, el.qualifiedTypeName)
                    when {
                        // and scope defined with the same expression
                        scopeDefined && exp == idExprDefinedInScope -> {
                            // child scopes should have been created in addToScope
                            // return the deepest child created
                            val refList = refInParent.map { it as String }
                            var childScope = parentScope
                            for (ref in refList) {
                                childScope = childScope.getChildScopeOrNull(ref) ?: error("Internal error: should never be null as already created these scopes in addToScope")
                            }
                            childScope
                        }

                        else -> {
                            // issue already reported in addToScope
                            parentScope
                        }
                    }
                }

                else -> {
                    issues.error(this.locationMap[el], "Cannot create a child scope in '$parentScope' for '$el' because its identifying expression evaluates to $refInParent")
                    parentScope
                }
            }
        } else {
            parentScope
        }
    }

    private  fun addToScope(scope: Scope, el: AsmStructure, inTypeName: QualifiedName = scope.forTypeName) {
        val scopeLocalReference = identifyingValueInFor.invoke(inTypeName, el)
        when {
            null == scopeLocalReference -> {
                //TODO: do we actually need to do anything here ?
                //val ref =el.qualifiedTypeName.value
                //addToScopeAs(scope, el, ref)
            }

            scopeLocalReference is String -> {
                val ref = scopeLocalReference
                addToScopeAs(scope, el, ref)
                otherIdentifyingValuesInFor.invoke(inTypeName, el).filterIsInstance<String>().forEach { addToScopeAs(scope, el, it, isFurtherName = true) }
            }

            // List<String>
            scopeLocalReference is List<*> && scopeLocalReference.isNotEmpty() && scopeLocalReference.all { it is String } -> {
                //TODO("Think this needs fixing!")
                val exp = SemanticAnalyserSimple.identifyingExpressionFor(typesDomain, crossReferenceDomain, inTypeName, el.qualifiedTypeName)
                val scopeDefined = crossReferenceDomain.isScopeDefinedFor(typesDomain, el.qualifiedTypeName)
                val idExprDefinedInScope = SemanticAnalyserSimple.identifyingExpressionFor(typesDomain, crossReferenceDomain, el.qualifiedTypeName, el.qualifiedTypeName)
                when {
                    scopeDefined.not() -> {
                        issues.error(
                            this.locationMap[el],
                            "Cannot create a local reference in '$scope' for item with type '${el.qualifiedTypeName}' because there is no scope defined for the type, although its identifying expression evaluates to a List<String>"
                        )
                    }

                    scopeDefined && null == idExprDefinedInScope -> {
                        issues.error(
                            this.locationMap[el],
                            "Cannot create a local reference in '$scope' for item with type '${el.qualifiedTypeName}' because the type has no identifying expression in the scope (which should evaluate to a List<String>)"
                        )
                    }

                    scopeDefined && exp != idExprDefinedInScope -> {
                        issues.error(
                            this.locationMap[el],
                            "Cannot create a local reference in '$scope' for item with type '${el.qualifiedTypeName}' because the identifying expression is different in the scope and the parent scope"
                        )
                    }
                    //and scope defined
                    else -> {
                        val refList = scopeLocalReference.map { it as String }
                        var nextScope = scope
                        for (ref in refList) {
                            addToScopeAs(nextScope, el, ref)
                            nextScope = nextScope.createOrGetChildScope(ref, el.qualifiedTypeName)
                        }
                    }
                }
            }

            else -> {
                issues.error(
                    this.locationMap[el],
                    "Cannot create a local reference in '$scope' for '$el' because its identifying expression evaluates to a ${scopeLocalReference}"
                )
            }
        }
    }

    /** isFurtherName: 'referableName' is not the first name of 'el' ('identify T by a | b'), so it does not give the element's semantic path */
    private fun addToScopeAs(scope: Scope, el: AsmStructure, referableName: String, isFurtherName: Boolean = false) {
        onDeclared.invoke(el, referableName)
        val scopeItem = context.createScopedItem.invoke(scope.scopePath + referableName, el, this.locationMap[el])
        // items of other sentences with the same name: the context holds the root scope of each sentence, so only items of a root scope can clash;
        // an item of a nested scope (e.g. 'a.x') is not a duplicate of a top-level item of another sentence ('x')
        val existingItems = if (scope.scopePath.isNotEmpty()) emptyList() else context.findItemsNamedConformingTo(referableName) { itemTypeName ->
            val itemType = typesDomain.findByQualifiedNameOrNull(itemTypeName) ?: error("Type not found '${itemTypeName.value}'")
            val requireType = typesDomain.findByQualifiedNameOrNull(el.qualifiedTypeName) ?: error("Type not found '${el.qualifiedTypeName.value}'")
            itemType.conformsTo(requireType)
        }
        val notSameLocation = existingItems.filter { it.location != this.locationMap[el]?.sentenceIdentity }
        val addedInScope = addedInThisRun.getOrPut(scope) { mutableMapOf() }.getOrPut(referableName) { mutableListOf() }
        val duplicateInThisRun = addedInScope.any { (other, otherTypeName) ->
            other !== el && run {
                val itemType = typesDomain.findByQualifiedNameOrNull(otherTypeName) ?: error("Type not found '${otherTypeName.value}'")
                val requireType = typesDomain.findByQualifiedNameOrNull(el.qualifiedTypeName) ?: error("Type not found '${el.qualifiedTypeName.value}'")
                itemType.conformsTo(requireType)
            }
        }
        when {
            duplicateInThisRun -> {
                // defined twice in this sentence
                this.ifItemAlreadyExistsInScopeIssueKind?.let {
                    issues.raise(
                        it, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                        this.locationMap[el], "'$referableName' with type '${el.qualifiedTypeName}' already exists in scope $scope"
                    )
                }
            }

            notSameLocation.isEmpty() -> {
                addedInScope.add(Pair(el, el.qualifiedTypeName))
                scope.addToScope(referableName, el.qualifiedTypeName, this.locationMap[el]?.sentenceIdentity, scopeItem, replaceIfItemAlreadyExistsInScope)
                // can also set the semantic identity of the AsmStructure
                if (isFurtherName.not()) {
                    el.semanticScopePath = scope.scopePath + referableName
                    // the deduced identity; replaced after reference resolution if the type has a 'globally-identify'
                    el.semanticQualifiedPath = el.semanticScopePath
                }
            }
                //existingItems.all { it.item != scopeItem } -> scope.addToScope(referableName, el.qualifiedTypeName, scopeItem, replaceIfItemAlreadyExistsInScope)
            else -> {
                this.ifItemAlreadyExistsInScopeIssueKind?.let {
                    issues.raise(
                        it, LanguageProcessorPhase.SEMANTIC_ANALYSIS,
                        this.locationMap[el], "'$referableName' with type '${el.qualifiedTypeName}' already exists in scope $scope"
                    )
                }
            }
        }

    }

    /*
        private fun Expression.createReferenceLocalToScope(scope: Scope<ItemInScopeType>, element: AsmStructure): AsmValue = when (this) {
            is RootExpression -> this.createReferenceLocalToScope(scope, element)
            is NavigationExpression -> this.createReferenceLocalToScope(scope, element)
            else -> error("Subtype of Expression not handled in 'createReferenceLocalToScope'")
        }

        private fun RootExpression.createReferenceLocalToScope(scope: Scope<ItemInScopeType>, element: AsmStructure): AsmValue {
            val elType = typeModel.findByQualifiedNameOrNull(element.qualifiedTypeName)?.type() ?: StdLibDefault.AnyType
            return _interpreter.evaluateExpression(EvaluationContext.ofSelf(element.toTypedObject(elType)), this).asmValue
        }

        private fun NavigationExpression.createReferenceLocalToScope(scope: Scope<ItemInScopeType>, element: AsmStructure): AsmValue {
            val elType = typeModel.findByQualifiedNameOrNull(element.qualifiedTypeName)?.type() ?: StdLibDefault.AnyType
            return _interpreter.evaluateExpression(EvaluationContext.ofSelf(element.toTypedObject(elType)), this).asmValue
        }
    */

}