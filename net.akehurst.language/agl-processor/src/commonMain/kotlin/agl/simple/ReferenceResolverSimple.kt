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

import net.akehurst.language.objectgraph.api.whileAsking
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.types.processor.TypesSemanticAnalyser
import net.akehurst.kotlinx.utils.ReferenceKey
import kotlin.coroutines.cancellation.CancellationException
import net.akehurst.language.expressions.processor.ReferenceToObject
import net.akehurst.language.expressions.processor.isEmptyReference
import net.akehurst.language.expressions.processor.ReferenceHolderAsReference

import net.akehurst.kotlinx.collections.mutableStackOf
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.ResolvedReferenceHandling
import net.akehurst.language.api.semanticAnalyser.ResolveScopedItem
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.AsmNothingSimple
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.asm.simple.AsmReferenceSimple
import net.akehurst.language.asm.simple.isStdString
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.PropertyCallDefault
import net.akehurst.language.expressions.asm.withLastStepAsReference
import net.akehurst.language.types.api.PropertyDeclarationResolved
import net.akehurst.language.types.asm.PropertyDeclarationStored
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.processor.*
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.api.ReferenceExpression
import net.akehurst.language.reference.api.ReferenceExpressionProperty
import net.akehurst.language.reference.api.withWhenOptions
import net.akehurst.language.reference.api.ScopeImport
import net.akehurst.language.reference.api.ScopeImportKind
import net.akehurst.language.reference.asm.IdentityIndex
import net.akehurst.language.reference.asm.UnresolvedNames
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.reference.asm.ReferenceExpressionCollectionDefault
import net.akehurst.language.reference.asm.ReferenceExpressionPropertyDefault
import net.akehurst.language.reference.asm.isReferableType
import net.akehurst.language.scope.api.ItemInScope
import net.akehurst.language.scope.api.Scope
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault


data class ReferenceExpressionContext(
    /** the element of the 'in' (an AsmStructure or any object with a structured type, see SemanticElements) */
    val element: Any,
    val scope: Scope,
    /** inside a 'forall', the element before 'element' in the collection ('\$previous'), null for the first element or outside a 'forall' */
    val previous: Any? = null
)

/**
 * will check and resolve (if resolveFunction is not null) references.
 * Properties in the asm that are references.
 * The elements are AsmStructures or any objects with a structured type, e.g. Kotlin objects (see [SemanticElements], RK1):
 * walk them with [walk]; as an AsmTreeWalker (AsmSimple.traverseDepthFirst) only AsmStructures are walked.
 * The reference in a referring property of an AsmStructure is an AsmReference (a name is converted to one);
 * in a referring property of any other object it is the kotlinx ResolvableReference the property holds, its target is set.
 */
class ReferenceResolverSimple(
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain,
    val sentenceContext: SentenceContext,
    val sentenceIdentity: Any?,
    val identifyingValueInFor: (inTypeName: QualifiedName, item: Any) -> Any?,
    val resolveFunction: ResolveScopedItem?,
    private val _locationMap: LocationMap,
    private val _accessor: ObjectGraphAccessorMutator,
    /**
     * identity design v5.1 rule 9, Part D: looks up, through the identity index of the domain, the objects whose 'globally-identify' identity
     * is the name (as a List of Strings) and whose type is one of the types (or a subtype): one object per identity definition searched;
     * [net.akehurst.language.reference.asm.IdentityIndex.FOUND_WRONG_TYPE] stands for an object found that is not of the types
     */
    private val lookupByIdentityIndex: (types: List<TypeDefinition>, name: List<String>) -> List<Any> = { _, _ -> emptyList() },
    /** what is done with a reference that is already resolved (CN8) */
    private val resolvedReferenceHandling: ResolvedReferenceHandling = ResolvedReferenceHandling.RESOLVE_AGAIN
) : AsmTreeWalker, ElementWalker {

    private val _elements = SemanticElements(typesDomain, _accessor, sentenceContext.elementScopePaths)

    /** walks the elements reached from [roots] (the roots of a sentence): AsmStructures and other objects with a structured type (see [SemanticElements]) */
    fun walk(roots: List<Any>) = _elements.traverseDepthFirst(roots, this)

    /**
     * DP44a: after the walk, an ERROR for each unresolved reference in a field marked 'ref' of a tuple (held in a property of an element,
     * directly, in a collection or in a nested tuple) that no references rule covers, so that it is never left unresolved silently
     */
    fun reportUncoveredTupleFieldReferences(roots: List<Any>) {
        val paths = mutableMapOf<TypeDefinition, List<Pair<String, List<String>>>>()
        val covered = mutableMapOf<TypeDefinition, Set<String>>()
        _elements.traverseDepthFirst(roots, object : ElementWalker {
            override fun beforeRoot(root: Any) {}
            override fun afterRoot(root: Any) {}
            override fun afterElement(element: Any) {}
            override fun beforeElement(element: Any) {
                if (element is AsmStructure && element.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName) return
                val type = _elements.typeOf(element)
                val td = type.resolvedDefinitionOrNull ?: return
                val own = paths.getOrPut(td) {
                    _accessor.allResolvedPropertyOf(type).filter { it.isReference.not() && it.isDerived.not() }
                        .flatMap { p -> TupleFieldCoverage.markedFieldPaths(p.typeInstance).map { fp -> Pair(p.name.value, fp) } }
                }
                if (own.isEmpty()) return
                val cov = covered.getOrPut(td) { TupleFieldCoverage.coveredPaths(crossReferenceDomain, td) }
                for ((pn, fp) in own) {
                    val path = TupleFieldCoverage.pathString(pn, fp)
                    if (path in cov) continue
                    val value = when (element) {
                        is AsmStructure -> element.property[PropertyValueName(pn)]?.value
                        else -> _accessor.getPropertyAsReference(_accessor.typedAs(element, type), pn).self
                    }
                    TupleFieldCoverage.unresolvedAt(value, fp).forEach { r ->
                        raiseError(
                            element, ReferencesIssues.REF_052_TUPLE_FIELD_REFERENCE_NO_RULE,
                            "Reference '${referenceNameOf(r)}' at '$path' of '${td.name.value}' is not resolved: no refers-to rule for '$path'"
                        )
                    }
                }
            }
        })
    }

    /**
     * DP45b, D7d (David 29 Dec 2026): after resolution, each object whose key is set at resolution gets it now; an ERROR naming the object
     * where it can't: a reference it holds is not resolved, or reading the key fails (e.g. a Kotlin getter throws). Such an object has no key
     * and equals only itself (see AglValueEquality).
     */
    fun reportKeysNotSet(roots: List<Any>) {
        val pending = mutableMapOf<TypeDefinition, Boolean>()
        _elements.traverseDepthFirst(roots, object : ElementWalker {
            override fun beforeRoot(root: Any) {}
            override fun afterRoot(root: Any) {}
            override fun afterElement(element: Any) {}
            override fun beforeElement(element: Any) {
                val type = _elements.typeOf(element)
                val td = type.resolvedDefinitionOrNull ?: return
                val isPending = pending.getOrPut(td) {
                    _accessor.allResolvedPropertyOf(type).any { it.isIdentity && it.isDerived } && TypesSemanticAnalyser.keyIsSetAtResolution(type, typesDomain)
                }
                if (isPending.not()) return
                val name = (_elements.scopePathOf(element)?.joinToString("::") ?: "").let { if (it.isEmpty()) "a '${td.name.value}'" else "'$it' (a '${td.name.value}')" }
                val tobj = _accessor.typedAs(element, type)
                val unresolved = TupleFieldCoverage.unresolvedReferencesOf(_accessor, tobj, type)
                when {
                    unresolved.isNotEmpty() -> raiseError(
                        element, ReferencesIssues.REF_053_KEY_NOT_SET,
                        "The key of $name is not set: its reference${if (unresolved.size > 1) "s" else ""} ${unresolved.joinToString { "'${referenceNameOf(it)}'" }} ${if (unresolved.size > 1) "are" else "is"} not resolved, so it equals only itself"
                    )

                    else -> {
                        // the accessor reports a getter that fails as an issue of its own (EXP-130), or it throws
                        val mark = _accessor.issues.mark()
                        val failure = runCatching {
                            _accessor.allResolvedPropertyOf(type).filter { it.isIdentity }.forEach { _accessor.getProperty(tobj, it.name.value) }
                        }.exceptionOrNull()
                        val why = when {
                            null != failure -> failure.message ?: failure::class.simpleName
                            _accessor.issues.hasIssuesRaisedSince(LanguageIssueKind.ERROR, mark) -> _accessor.issues.issuesRaisedSince(mark).first { it.kind == LanguageIssueKind.ERROR }.message
                            else -> null
                        }
                        if (null != why) raiseError(
                            element, ReferencesIssues.REF_053_KEY_NOT_SET,
                            "The key of $name is not set: reading it failed ($why), so it equals only itself"
                        )
                    }
                }
            }
        })
    }

    /**
     * Identity rule 10 (iv), DP98a, DP104a: a stored Set or OrderedSet is never merged or rebuilt at resolution or at the end of a step; it keeps
     * every element as built or written, and reading it merges (see the accessor). Here, at the end of the step, a stored Set held in an
     * AsmStructure (directly, or inside a List, a tuple or another Set) whose elements clash (two different '==' objects, e.g. once the
     * identities have been computed or the references resolved) is reported, naming the property, unless reading it in this step already
     * gave that ERROR ([alreadyReported]); nothing is changed.
     * Objects other than AsmStructures hold Kotlin collections, which agl checks when it reads them (K3, R1).
     */
    fun reportClashingSets(roots: List<Any>, alreadyReported: (element: Any, property: String) -> Boolean = { _, _ -> false }) {
        _elements.traverseDepthFirst(roots, object : ElementWalker {
            override fun beforeRoot(root: Any) {}
            override fun afterRoot(root: Any) {}
            override fun afterElement(element: Any) {}
            override fun beforeElement(element: Any) {
                if (element !is AsmStructure) return
                element.propertyOrdered.forEach { p ->
                    // reported once: not again if reading it in this step already gave the ERROR (EXP-161)
                    if (alreadyReported.invoke(element, p.name.value)) return@forEach
                    clashIn(p.value)?.let { msg ->
                        raiseError(element, ReferencesIssues.REF_076_STORED_SET_CLASH, "Property '${p.name.value}' of '${element.typeName.value}': $msg")
                    }
                }
            }
        })
    }

    /** the message of the first clash in a Set held in [v] (at any depth, not inside another AsmStructure than a tuple), or null */
    private fun clashIn(v: Any?): String? = when (v) {
        is Set<*> -> v.firstNotNullOfOrNull { clashIn(it) } ?: try {
            v.toList().aglDistinctIn(_accessor)
            null
        } catch (e: AglValueClashException) {
            e.message
        }

        is List<*> -> v.firstNotNullOfOrNull { clashIn(it) }
        is AsmStructure -> if (v.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName) v.propertyOrdered.firstNotNullOfOrNull { clashIn(it.value) } else null
        else -> null
    }

    private fun referenceNameOf(r: Any): String = when (r) {
        is AsmReference -> r.referenceString
        is Reference<*, *> -> r.reference.toString()
        else -> r.toString()
    }

    private val scopeStack = mutableStackOf(sentenceContext.getScopeForSentenceOrNull(sentenceIdentity) ?: sentenceContext.newScopeForSentence(sentenceIdentity))
    private val scopeForElement = IdentityMap<Any, Scope>()
    private val _issues = _accessor.issues
    /** the interpreter for expressions in references, with the special properties '.\$container' and '.\$owner' of every element */
    private val _interpreter: ExpressionsInterpreterOverTypedObjectCombined = object : ExpressionsInterpreterOverTypedObjectCombined(_accessor) {
        override val referenceOfOtherPropertyIsValue: Boolean get() = true
        override fun evaluateSpecialProperty(obj: TypedObject, name: String): TypedObject? = when (name) {
            CONTAINER -> typedOf(structuresIn(obj).singleOrNull()?.let { containerOf(it) })
            OWNER -> typedOf(structuresIn(obj).singleOrNull()?.let { ownerOf(it) })
            else -> null
        }

        override fun onPropertyRead(obj: TypedObject, name: String, value: TypedObject) {
            _propertyReads?.add(PropertyRead(obj.self, name, value.self))
        }
    }

    /** a read of property 'name' of 'obj' that gave 'value' (untyped) */
    private class PropertyRead(val obj: Any?, val name: String, val value: Any?)

    /** while not null, the property reads of the evaluation in progress are recorded here */
    private var _propertyReads: MutableList<PropertyRead>? = null

    val resolvedReferences = mutableListOf<ResolvedReference>()

    private fun raiseError(element: Any, definition: LanguageIssueDefinition, message: String) {
        // V4: a name tried again keeps the ERROR of its own step; nothing new is reported for it
        if (_retrying) return
        _issues.error(
            _locationMap.get(element), definition,//TODO: should be property location
            message
        )
    }

    override fun beforeRoot(root: Any) {
        when {
            _elements.isElement(root) -> {
                recordContainersOfSentence(root)
                //val ref = createReferableFunction.invoke()
                //val elScope = rootScope//.rootScope.scopeMap[ref] ?: rootScope
                // scopeStack.push(elScope)
                scopeForElement[root] = scopeStack.peek()
            }

            else -> Unit // do nothing
        }
    }

    override fun afterRoot(root: Any) {

    }

    override fun onNothing(owningProperty: AsmStructureProperty?, value: Unit) {}

    override fun onPrimitive(owningProperty: AsmStructureProperty?, value: Any) {}

    override fun beforeStructure(owningProperty: AsmStructureProperty?, value: AsmStructure) = beforeElement(value)

    override fun beforeElement(element: Any) {
        val value = element
        val elScope = scopeOfChildElement(scopeStack.peek(), value)
        scopeStack.push(elScope)
        scopeForElement[value] = elScope
        _stateChanges++ // the walk has moved on: a scope is now known that a lookup may use

        resolveReferencesOf(value, elScope)
    }

    /** the scope of element 'value', whose parent element (in the ASM) has scope 'parentScope' (as the tree walk gives it) */
    private fun scopeOfChildElement(parentScope: Scope, value: Any): Scope {
        val inTypeName = parentScope.forTypeName
        // an element identified when the scope was built has a scope path; its identifying value is not evaluated again,
        // because by now a referring property it uses may have become a reference (e.g. resolved on demand)
        val scopePath = _elements.scopePathOf(value)
        val refInParent = when {
            null != scopePath -> null
            else -> identifyingValueInFor.invoke(inTypeName, value)
        }
        val elScope = when {
            null != scopePath -> scopeOfElement(value) ?: parentScope
            else -> when (refInParent) {
                // an unnamed element: its anonymous scope, if it has one (see ScopeCreator)
                null -> anonymousScopeOf[value] ?: parentScope
                is String -> parentScope.getChildScopeOrNull(refInParent) ?: parentScope
                is List<*> -> when {
                    refInParent.all { it is String } -> {
                        var lastScope = parentScope
                        for (r in refInParent) {
                            lastScope = lastScope.getChildScopeOrNull(r as String) ?: parentScope
                        }
                        lastScope
                    }

                    // EC5: an issue, not TODO(); the enclosing scope is used
                    else -> parentScope.also { raiseError(value, ReferencesIssues.REF_030_IDENTIFYING_VALUE, "The identifying value '$refInParent' of '${inTypeName}' element is not a String or a list of Strings, the enclosing scope is used") }
                }

                else -> parentScope.also { raiseError(value, ReferencesIssues.REF_030_IDENTIFYING_VALUE, "The identifying value '$refInParent' of '${inTypeName}' element is not a String or a list of Strings, the enclosing scope is used") }
            }
        }
        return elScope
    }

    /**
     * the scope of 'el' as the tree walk gives it, also for an element the walk has not reached yet:
     * from the nearest containing element whose scope is known, down the containment to 'el'. 'fallback' if there is no such containing element
     */
    private fun scopeOfElementOrUnwalked(el: Any, fallback: Scope): Scope {
        scopeForElement[el]?.let { return it }
        val path = mutableListOf<Any>(el)
        var c = containerOf(el)
        while (null != c && null == scopeForElement[c]) {
            path.add(c)
            c = containerOf(c)
        }
        var s = c?.let { scopeForElement[it] } ?: return fallback
        for (e in path.asReversed()) s = scopeOfChildElement(s, e)
        return s
    }

    // elements whose references have been handled, or are being handled (to stop cycles)
    private val _referencesHandled = IdentitySet<Any>()

    /**
     * handle the reference expressions for 'value'.
     * Called by the tree walk, and on demand when a lookup needs a reference of an element (e.g. the target of an import) before the walk reaches it.
     *
     * As KerML 8.2.3.5.1 (and its reference implementation) resolves names: incrementally, skipping a name that is already pending resolution
     * (an element in '_resolving' is not handled again, so a lookup that needs it does not see what it would give).
     * So a reference resolved on demand may fail only because something it needs is pending (e.g. 'import P::A; import A::f': 'A' of 'A::f' while 'P::A' is being resolved).
     * Such a failure is not final: its errors are dropped and the element is handled again when next needed, or when the tree walk reaches it.
     * A reference that was resolved is kept (it is not resolved again, see _referenceDone); only a failure in the tree walk itself is reported.
     */
    private fun resolveReferencesOf(value: Any, elScope: Scope) {
        if (_referencesHandled.contains(value)) return
        val onDemand = _resolving.isNotEmpty()
        // its on-demand resolution failed, and nothing has changed since: it fails again (see _failedOnDemandAt)
        if (onDemand && _failedOnDemandAt[value] == _stateChanges) return
        _referencesHandled.add(value)
        // an element of another sentence (resolved on demand): its containers are needed for '\$container' and '\$owner'
        if (!_containerOf.containsKey(value)) sentenceRootsOf(elScope).forEach { recordContainersOfSentence(it) }
        val issuesBefore = _issues.mark()
        _resolving.addLast(value)
        try {
            handleReferencesOf(value, elScope)
        } finally {
            _resolving.removeLast()
        }
        if (onDemand) {
            when {
                _issues.hasIssuesRaisedSince(LanguageIssueKind.ERROR, issuesBefore) -> {
                    _issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, issuesBefore)
                    _referencesHandled.remove(value)
                    _failedOnDemandAt[value] = _stateChanges
                }

                else -> _stateChanges++ // handled: it is not handled again
            }
        }
    }

    /**
     * counts the changes of the resolver's state that a lookup can depend on:
     * a reference resolved (a target set), an element handled, a referring property set by a containing rule, a step of the tree walk.
     */
    private var _stateChanges = 0

    /**
     * per element whose on-demand resolution failed, the value of '_stateChanges' then.
     *
     * Without this an element whose resolution fails on demand (e.g. 'import ISQ::*' when the library is not loaded) is resolved again
     * every time a lookup passes through it (e.g. each lookup of each name in the scope it imports into),
     * and each of those attempts passes through the other failing elements in the same way, so the work grows exponentially with the nesting.
     *
     * Why the attempt can be skipped while '_stateChanges' is unchanged:
     * a lookup finds an item that is owned by a scope (the scopes are built before resolution), or one reached through references that are resolved,
     * resolving on demand those it needs (skipping those pending, see resolveReferencesOf).
     * With no reference resolved since the failure, the attempt sees the same resolved references; an element that was pending then
     * was on the stack, so its own attempt finished after this one, and failed (else '_stateChanges' would have changed); skipping an element
     * and an element that fails without resolving anything both add nothing to a lookup. So the attempt would fail again, with no change of state.
     * Its errors would be dropped (it is on demand), so nothing is lost. The tree walk (not on demand) always handles the element.
     */
    private val _failedOnDemandAt = IdentityMap<Any, Int>()

    /** a property reference expression of an element ('self') that has been handled for it: resolved, or its failure reported by the tree walk */
    private class ReferenceDone(val self: Any, val refExpr: ReferenceExpression) {
        override fun equals(other: Any?): Boolean = other is ReferenceDone && other.self === self && other.refExpr === refExpr
        override fun hashCode(): Int = identityHashCodeOf(self) * 31 + refExpr.hashCode()
    }

    // the property reference expressions handled per element, they are not handled again when the element is (see resolveReferencesOf)
    private val _referenceDone = mutableSetOf<ReferenceDone>()

    // elements whose references are being handled, innermost last
    private val _resolving = ArrayDeque<Any>()

    /**
     * per element, the referring properties set by a rule of a containing element: by a 'forall', or by a navigation to a property of the element
     * (e.g. 'in C { property end.last.to refers-to I }' sets 'to' of the element 'end.last').
     * The element's own reference definitions for them (e.g. 'in Ref { property to refers-to Referable }') are not used: the more specific rule wins.
     */
    private val _setByContainingRule = IdentityMap<Any, MutableSet<String>>()

    private fun isSetByContainingRule(value: Any, refExpr: ReferenceExpression): Boolean =
        refExpr is ReferenceExpressionPropertyDefault && _setByContainingRule[value]?.contains(refExpr.referringPropertyPath.asString()) == true

    /** a rule of 'self' whose referring navigation ends at a property of another element (e.g. 'end.last.to'): that property of that element is set by this rule */
    private fun markSetByContainingRule(self: Any, refExpr: ReferenceExpressionPropertyDefault) {
        val path = refExpr.referringPropertyPath
        if (path.parts.isEmpty()) return
        val last = path.parts.last() as? PropertyCall ?: return
        val selfStr = _elements.elementOrNull(self) ?: return
        val owner = structuresIn(evaluate(NavigationExpressionDefault(path.start, path.parts.dropLast(1)), selfStr)).singleOrNull() ?: return
        if (owner !== selfStr && _setByContainingRule.getOrPut(owner) { mutableSetOf() }.add(last.propertyName)) _stateChanges++
    }

    private fun handleReferencesOf(value: Any, elScope: Scope) {
        val valueTypeName = _elements.typeNameOf(value)
        val references = crossReferenceDomain.referencesFor(typesDomain, valueTypeName)
        val type = _elements.typeOf(value)
        for (match in references) {
            when {
                match.isAmbiguous && isConditionalChoice(match.candidates) -> {
                    match.candidates.firstOrNull { conditionHolds(it, value) }?.takeIf { !isSetByContainingRule(value, it) }?.let { refExpr ->
                        handleReferenceExpression(refExpr, ReferenceExpressionContext(value, elScope), value, type)
                    }
                }

                match.isAmbiguous -> raiseError(
                    value, ReferencesIssues.REF_033_AMBIGUOUS_IDENTITY,
                    "Ambiguous references for type '${valueTypeName.value}', candidates: ${match.candidates.joinToString(separator = ", ") { "'${it.asString().trim()}'" }}"
                )

                else -> match.singleOrNull?.takeIf { conditionHolds(it, value) && !isSetByContainingRule(value, it) }?.let { refExpr ->
                    handleReferenceExpression(refExpr, ReferenceExpressionContext(value, elScope), value, type)
                }
            }
        }
    }

    override fun onProperty(owner: AsmStructure, property: AsmStructureProperty) {}

    override fun afterStructure(owningProperty: AsmStructureProperty?, value: AsmStructure) = afterElement(value)

    override fun afterElement(element: Any) {
        scopeStack.pop()
    }

    override fun beforeList(owningProperty: AsmStructureProperty?, value: Collection<Any?>) {}

    override fun afterList(owningProperty: AsmStructureProperty?, value: Collection<Any?>) {}

    private fun handleReferenceExpression(refExpr: ReferenceExpression, sentenceContext: ReferenceExpressionContext, self: Any, type: TypeInstance) {
        when (refExpr) {
            is ReferenceExpressionPropertyDefault -> handlePropertyReferenceExpression(refExpr, sentenceContext, self, type)
            is ReferenceExpressionCollectionDefault -> handleCollectionReferenceExpression(refExpr, sentenceContext, self, type)
            else -> error("subtype of 'ReferenceExpression' not handled: '${refExpr::class.simpleName}'")
        }
    }

    private fun handlePropertyReferenceExpression(refExpr: ReferenceExpressionPropertyDefault, exprContext: ReferenceExpressionContext, self: Any, type: TypeInstance) {
        val done = ReferenceDone(self, refExpr)
        if (_referenceDone.contains(done)) return
        val issuesBefore = _issues.mark()
        val unresolvedBefore = _createdUnresolved.size
        handlePropertyReferenceExpressionOnce(refExpr, exprContext, self, type)
        val isFinal = _resolving.size <= 1
        val raisedError = _issues.hasIssuesRaisedSince(LanguageIssueKind.ERROR, issuesBefore)
        // a reference left unresolved by an error that is final has FAILED; an on-demand failure is not final (see resolveReferencesOf)
        if (isFinal) {
            for (i in unresolvedBefore until _createdUnresolved.size) {
                val (ref, dependsOnFailed) = _createdUnresolved[i]
                if (raisedError || dependsOnFailed) {
                    ref.resolutionFailed()
                    _failedInThisRun.add(identityOfReference(ref))
                    keyOfReference(ref)?.let { _failedKeysInThisRun.add(Pair(unwrapped(self), it)) }
                }
            }
        }
        while (_createdUnresolved.size > unresolvedBefore) _createdUnresolved.removeLast()
        // done when it gave no error, or when its error is final (not on demand, see resolveReferencesOf)
        if (isFinal || !raisedError) _referenceDone.add(done)
    }

    // references created unresolved while a property reference expression is handled, and whether that is because a reference they depend on is not resolved
    private val _createdUnresolved = mutableListOf<Pair<ResolvableReference<*, *>, Boolean>>()

    private fun handlePropertyReferenceExpressionOnce(refExpr: ReferenceExpressionPropertyDefault, exprContext: ReferenceExpressionContext, self: Any, type: TypeInstance) {
        // 'in' typeReference '{' referenceExpression* '}'
        // 'property' navigation 'refers-to' typeReferences from? ;
        //check referred to item exists
        // resolve reference & convert property value to reference
        // a referring property that is derived in the element's own type (e.g. Membership.memberElement in an OwningMembership,
        // where the metamodel redefines it with the derived ownedMemberElement) holds no name: nothing to resolve (omg 22 Dec 2026)
        if (isDerivedReferringProperty(self, refExpr)) return
        // an unset referring property (e.g. an optional reference that the sentence does not give) has nothing to resolve: no error
        when (isUnsetReferringProperty(self, refExpr)) {
            true -> return
            false -> Unit
            null -> {
                val valueOfReferringProperty = referringValueOf(self, _accessor.typeFor(self, StdLibDefault.AnyType), refExpr)
                if (null == valueOfReferringProperty || Unit == valueOfReferringProperty || valueOfReferringProperty is AsmNothing) {
                    // David 21 Dec 2026 (no silent skipping): a required reference of an object (e.g. an unset kotlinx ReferenceHolder) is an ERROR
                    requiredReferencePropertyOf(self, refExpr)?.let { propName ->
                        _issues.error(
                            _locationMap.getPropertyLocation(self, propName) ?: _locationMap[self], ReferencesIssues.REF_040_REQUIRED_REFERENCE_NOT_SET,
                            "The required reference in property '$propName' of '${self::class.simpleName}' is not set"
                        )
                    }
                    return
                }
            }
        }
        // a collection-valued reference property without names has nothing to resolve (RK2)
        val elTypeForCollection = _accessor.typeFor(self, StdLibDefault.AnyType)
        val isReferenceCollection = isReferenceCollectionProperty(elTypeForCollection, refExpr)
        if (isReferenceCollection) {
            val v = referringValueOf(self, elTypeForCollection, refExpr)
            val size = when (v) {
                is Collection<*> -> v.size
                is AsmCollection -> v.elements.size
                else -> -1
            }
            if (0 == size) return
        }
        markSetByContainingRule(self, refExpr)
        val fromNav = refExpr.fromNavigation
        val isFromPrevious = null != fromNav && fromNav.start is RootExpression && (fromNav.start as RootExpression).name == SCOPE_PREVIOUS
        // 'from \$previous...' : resolve in the scope of the target of the reference reached from the previous element of the 'forall'
        // for the first element (no previous) the normal lookup is used
        val chain = when {
            isFromPrevious && null != exprContext.previous -> ChainLookup(previousTargetOf(exprContext.previous, fromNav!!))
            // 'from \$previous... else <nav>' : the first element is looked up in the target of the reference reached by <nav>
            isFromPrevious && null != refExpr.fromElseNavigation -> elseChainOf(exprContext, refExpr.fromElseNavigation!!)
            else -> null
        }
        // 'from E' : the lookup starts in the scope of element E (or of the target of reference E)
        // 'from inherited E' : the lookup is in what E inherits, then outwards from E, never in E's own members
        val fromScope = when {
            null == fromNav || isFromPrevious -> null
            else -> fromScopeOf(exprContext, fromNav, self)
        }
        if (null != fromNav && !isFromPrevious && null == fromScope) return // issue already raised
        val fromScopes = when {
            null != fromScope && refExpr.fromInherited -> inheritedScopesInSentenceOrderOf(fromScope)
            else -> null
        }
        val scope = when {
            null != fromScope -> fromScope
            else -> exprContext.scope
        }
        if (null != scope) {
            val elType = _accessor.typeFor(self, StdLibDefault.AnyType)
            var referringValue = referringValueOf(self, elType, refExpr)
            // RK2: the 'property' line of a collection-valued reference property resolves each name in the collection
            val names = namesInCollection(referringValue)
            if (null != names) {
                val elementsOfValue = (referringValue as? Collection<*>)?.toList()
                names.forEachIndexed { index, qname ->
                    val element = elementsOfValue?.getOrNull(index).let { (it as? TypedObject)?.self ?: it }
                    when {
                        // CN4: already resolved to the object given to the property
                        isReferenceToObject(element) -> Unit
                        // CN8: already resolved, not looked up again
                        skipsResolved(self, element) -> keepResolved(self, elType, refExpr, element as Reference<*, *>, index)
                        // not found earlier in this run (by another rule reaching the same slot): not looked up again, already reported
                        failedInThisRun(element) -> Unit
                        failedKeyInThisRun(self, element) -> (element as? ResolvableReference<*, *>)?.resolutionFailed() ?: Unit
                        true == qname?.isEmpty() -> Unit
                        else -> when (qname) {
                        null -> raiseError(self, ReferencesIssues.REF_036_REFERRING_VALUE, "Referring value '${elType.typeName.value}.${refExpr.referringPropertyNavigation}' element $index on element $self is not a String or List<String>")
                        else -> handleCreateReference(scope, exprContext.scope, fromScopes, chain, self, elType, refExpr, qname, index)
                        }
                    }
                }
                return
            }
            // CN4: a reference made from an object given to the property is resolved to that object, there is nothing to look up
            // (also a reference an asm-transform made from an object assigned to a 'ref' property, EP58, CN9)
            if (isReferenceToObject(referringValue)) return
            // CN5: an empty reference object (no key, no target) is an unset property
            if (referringValue is Reference<*, *> && referringValue.isEmptyReference()) return
            // CN8: already resolved, not looked up again
            if (skipsResolved(self, referringValue)) return keepResolved(self, elType, refExpr, referringValue as Reference<*, *>, null)
            // not found earlier in this run (e.g. one slot of an object reached by two referring properties): not looked up again, already reported
            if (failedInThisRun(referringValue)) return
            // David 30 Dec 2026: another reference of the same element with the same name failed in this run, e.g. SysML ConjugatedPortTyping
            // conjugatedPortDefinition and general, made from one written name: it fails too and is not reported again
            if (failedKeyInThisRun(self, referringValue)) { (referringValue as? ResolvableReference<*, *>)?.resolutionFailed(); return }
            if (referringValue is Reference<*, *>) {
                // an AsmReference, or the kotlinx reference held by a property of a Kotlin object: the name it holds
                referringValue = referringValue.reference
            }
            // RQ10: a ReferenceKey is the name parts
            if (referringValue is ReferenceKey) referringValue = referringValue.part
            if (referringValue is List<*>) {
                // elements of a List<String> property arrive wrapped as TypedObject
                referringValue = referringValue.map { if (it is TypedObject) it.self else it }
            }
            when {
                referringValue is String -> {
                    val qname = listOf(referringValue)
                    handleCreateReference(scope, exprContext.scope, fromScopes, chain, self, elType, refExpr, qname)
                }

                referringValue is List<*> && referringValue.isNotEmpty() && referringValue.all { it is String } -> {
                    val qname = referringValue.map { it as String }
                    handleCreateReference(scope, exprContext.scope, fromScopes, chain, self, elType, refExpr, qname)
                }
                // Deprecated
                referringValue is AsmPrimitive -> {
                    val qname = listOf(referringValue.value as String)
                    handleCreateReference(scope, exprContext.scope, fromScopes, chain, self, elType, refExpr, qname)
                }
                // Deprecated
                referringValue is AsmList && referringValue.elements.isNotEmpty() && referringValue.elements.all { (it is AsmPrimitive) && it.isStdString } -> {
                    val qname = referringValue.elements.map { (it as AsmPrimitive).value as String }
                    handleCreateReference(scope, exprContext.scope, fromScopes, chain, self, elType, refExpr, qname)
                }

                else -> raiseError(self, ReferencesIssues.REF_036_REFERRING_VALUE, "Referring value '${elType.typeName.value}.${refExpr.referringPropertyNavigation}=$referringValue' on element $self is not a String or List<String>")
            }
        } else {
            //issue already raised ?
        }
    }

    /**
     * true if the referring navigation ends in a property whose declared type is a collection of structured (referable) elements
     * (e.g. 'ref var client: OrderedSet<Element>'): it holds a collection of names, each one is a reference (RK2)
     */
    private fun isReferenceCollectionProperty(elType: TypeInstance, refExpr: ReferenceExpressionPropertyDefault): Boolean {
        val path = refExpr.referringPropertyPath
        if (refExpr.referringPropertyNavigation.parts.size != path.parts.size) return false // method calls after the property
        if (path.parts.isNotEmpty()) return false // only a property of the element itself
        val start = path.start as? RootExpression ?: return false
        if (start.name.startsWith("$")) return false
        val declared = elType.resolvedDefinitionOrNull?.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(start.name)) ?: return false
        val ti = declared.typeInstance
        if (ti.resolvedDefinitionOrNull !is CollectionType) return false
        val et = ti.typeArguments.firstOrNull()?.type?.resolvedDefinitionOrNull
        return et is StructuredType && et !is CollectionType
    }

    /**
     * the names in [value] when it is a collection of names of a collection-valued reference property (RK2), each name as its parts
     * (null for an element that is not a name), else null. A name is a String, a List<String> or a reference (it holds its name).
     * A collection of Strings only is one qualified name (as before RK2), so at least one element must be a reference or a List<String>.
     */
    private fun namesInCollection(value: Any?): List<List<String>?>? {
        val unwrapped = { e: Any? ->
            // elements (and the parts of a List<String>) may arrive wrapped as TypedObject, or as (deprecated) AsmList of AsmPrimitive
            when (e) {
                is List<*> -> e.map { (it as? TypedObject)?.self ?: it }
                is AsmList -> e.elements.map { (it as? AsmPrimitive)?.value ?: it }
                else -> e
            }
        }
        val elements: List<Any?> = when (value) {
            is AsmCollection -> value.elements.toList()
            is Collection<*> -> value.toList()
            else -> return null
        }.map { unwrapped((it as? TypedObject)?.self ?: it) }
        if (elements.isEmpty()) return null
        val nameOf = { e: Any? ->
            when {
                // CN5: an empty reference object is not set, nothing to resolve (an empty name, skipped)
                e is Reference<*, *> && e.isEmptyReference() -> emptyList()
                e is Reference<*, *> && e.reference is ReferenceKey -> (e.reference as ReferenceKey).part
                e is Reference<*, *> -> (e.reference as? List<*>)?.takeIf { l -> l.all { it is String } }?.map { it as String }
                    ?: (e.reference as? String)?.let { listOf(it) }
                e is String -> listOf(e)
                e is AsmPrimitive && e.value is String -> listOf(e.value as String)
                e is List<*> && e.isNotEmpty() && e.all { it is String } -> e.map { it as String }
                else -> null
            }
        }
        val isQualifiedNamePart = { e: Any? -> e is Reference<*, *> || (e is List<*> && e.isNotEmpty() && e.all { it is String }) }
        val names = elements.map(nameOf)
        return when {
            elements.any(isQualifiedNamePart) && names.all { null != it } -> names
            else -> null
        }
    }

    /**
     * true if the referring navigation is a single property of 'self' that has no value, false if it has one,
     * null if that is not known without evaluating the navigation.
     * The property is read directly, so a property that is not set does not give an issue
     * (evaluating it would, when its declared type is not nullable).
     */
    private fun isUnsetReferringProperty(self: Any, refExpr: ReferenceExpressionPropertyDefault): Boolean? {
        val path = refExpr.referringPropertyPath
        val start = path.start
        return when {
            self is AsmStructure && path.parts.isEmpty() && start is RootExpression && start.name.startsWith("$").not() -> {
                val v = self.property[PropertyValueName(start.name)]?.value
                null == v || Unit == v || v is AsmNothing
            }
            else -> null
        }
    }

    /**
     * true if the referring navigation is a single property of [self] that the type of [self] declares derived ('drv'),
     * also when a supertype declares it stored (a type may redeclare an inherited property derived, DP2): its value is computed, not a name
     */
    private fun isDerivedReferringProperty(self: Any, refExpr: ReferenceExpressionPropertyDefault): Boolean {
        val path = refExpr.referringPropertyPath
        val start = path.start
        if (path.parts.isNotEmpty() || start !is RootExpression || start.name.startsWith("$")) return false
        val declared = _accessor.typeFor(self, StdLibDefault.AnyType).resolvedDefinitionOrNull
            ?.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(start.name)) ?: return false
        return declared.isDerived
    }

    /**
     * the name of the referring property if the referring navigation is a single property of [self], an object that is not an AsmStructure
     * (e.g. a Kotlin object), declared with a type that is neither nullable nor a collection: a reference that must be set. Otherwise null.
     * (An unset optional reference is a valid value, nothing to resolve; an AsmStructure's unset property is handled by [isUnsetReferringProperty].)
     */
    private fun requiredReferencePropertyOf(self: Any, refExpr: ReferenceExpressionPropertyDefault): String? {
        if (self is AsmStructure) return null
        val path = refExpr.referringPropertyPath
        val start = path.start
        if (path.parts.isNotEmpty() || start !is RootExpression || start.name.startsWith("$")) return null
        if (refExpr.referringPropertyNavigation.parts.size != path.parts.size) return null // method calls after the property
        val declared = _accessor.typeFor(self, StdLibDefault.AnyType).resolvedDefinitionOrNull
            ?.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(start.name)) ?: return null
        val ti = ((declared as? PropertyDeclarationResolved)?.original ?: declared).typeInstance
        return when {
            ti.isNullable -> null
            ti.resolvedDefinitionOrNull is CollectionType -> null
            else -> start.name
        }
    }

    /**
     * the value of the referring navigation on 'self'.
     * When the property is already converted to a reference (it was resolved before, e.g. on demand),
     * the method calls after the property ('name.removeSurrounding(..)') are applied to the property's original value,
     * rebuilt from the reference text (a List<String> was joined with '.').
     */
    private fun referringValueOf(self: Any, elType: TypeInstance, refExpr: ReferenceExpressionPropertyDefault): Any? {
        val selfTyped = _interpreter.objectGraph.typedAs(self, elType)
        val path = refExpr.referringPropertyPath
        val trailing = refExpr.referringPropertyNavigation.parts.drop(path.parts.size)
        if (trailing.isEmpty()) return evaluateReferring(EvaluationContext.ofSelf(selfTyped), refExpr.referringPropertyNavigation).self
        val pathValue = evaluateReferring(EvaluationContext.ofSelf(selfTyped), path)
        val pv = pathValue.self
        return when (pv) {
            is Reference<*, *> -> {
                // the declared type of the property says if the original value was a List<String> (pathValue.type is the referred type)
                val (owner, propName) = when {
                    path.parts.isEmpty() -> Pair(selfTyped, (path.start as RootExpression).name)
                    else -> Pair(
                        evaluateReferring(EvaluationContext.ofSelf(selfTyped), NavigationExpressionDefault(path.start, path.parts.dropLast(1))),
                        (path.parts.last() as PropertyCall).propertyName
                    )
                }
                // a property derived from the grammar and changed into a 'ref' property (EP36/EP37): the type of the name as written
                val declared = owner.type.resolvedDefinition.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName(propName))
                val declaredType = ((declared as? PropertyDeclarationResolved)?.original as? PropertyDeclarationStored ?: declared as? PropertyDeclarationStored)?.writtenNameType
                    ?: declared?.typeInstance
                val isList = declaredType?.resolvedDefinition?.conformsTo(StdLibDefault.List) ?: false
                val parts = referenceParts(pv)
                val raw: TypedObject = when {
                    isList -> _interpreter.objectGraph.createCollection(
                        StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)),
                        parts.map { _interpreter.objectGraph.typedAs(it, StdLibDefault.String) }
                    )
                    else -> _interpreter.objectGraph.typedAs(referenceText(pv), StdLibDefault.String)
                }
                evaluateReferring(EvaluationContext.ofSelf(raw), NavigationExpressionDefault(RootExpressionDefault.SELF, trailing)).self
            }
            else -> evaluateReferring(EvaluationContext.ofSelf(selfTyped), refExpr.referringPropertyNavigation).self
        }
    }

    private fun handleCreateReference(
        scope: Scope, contextScope: Scope, fromScopes: List<Scope>?, chain: ChainLookup?, self: Any, type: TypeInstance, refExpr: ReferenceExpressionPropertyDefault, qName: List<String>,
        index: Int? = null
    ) {
        // rule 9: without 'by', a reference to types whose identity is a 'globally-identify' (and that have no 'refer-to' line) is looked up through the identity index
        val referable = refExpr.refersToTypeDefinition.filter { it.isReferableType }
        if (null == refExpr.identifiedBy && referable.isNotEmpty() && referable.all { crossReferenceDomain.isLookedUpByIdentityIndex(typesDomain, it.qualifiedName) }) {
            handleCreateReferenceByGlobalIdentity(self, type, refExpr, qName, index)
            return
        }
        if (null != chain && null == chain.previousTarget) {
            // the previous element's reference is not resolved (its error is already reported), so this one cannot be resolved either; no further error
            val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index)
            createReference(self, referringProperty, null, qName, dependsOnFailed = true)
            return
        }
        val chainScope = chain?.previousTarget?.let { scopeOfElement(it) }
        val referredToTypes = refExpr.refersToTypeDefinition.filter { it.isReferableType }
        val conforms = { typeName: QualifiedName ->
            val itemType = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(typeName) ?: StdLibDefault.NothingType.resolvedDefinition
            referredToTypes.any { td -> itemType.conformsTo(td) }
        }
        // an element whose name is computed from this reference (e.g. 'perform a;' is named 'a') is not a target of it, that would be circular:
        // while looking up, such an element is not an item of its scope (so the lookup goes on as if it was not there)
        val selfStr = _elements.elementOrNull(self)
        val outerExcluding = _excluding
        _excluding = selfStr?.let { r -> { f: Found -> isNamedByReference(f, r, refExpr) } }
        // 'refers-to T by e' (rule 9): the last part of the name is matched against the value of 'e' on each item, not against the item's name
        val outerMatchBy = _matchBy
        val outerIsLastPart = _isLastPart
        _matchBy = refExpr.identifiedBy
        _isLastPart = false
        // 'global-prefix': a name whose first part is the prefix is looked up from the root scopes only, without that part
        val globalPrefix = crossReferenceDomain.globalPrefixFor(typesDomain, refExpr)
        val isGlobal = null != globalPrefix && qName.size > 1 && qName.first() == globalPrefix
        val found = try { when {
            // 'from \$previous...' : members of the previous target, visible from outside
            null != chain -> when (chainScope) {
                null -> emptyList()
                else -> resolveMembersOf(chainScope, qName)
            }
            isGlobal -> resolveQualifiedNameInAll(emptyList(), qName.drop(1), scope.rootScope)
            // Use context (not scope) because the reference could have been created from a different sentence
            null == fromScopes -> resolveQualifiedNameInAll(scope.scopePath, qName, scope.rootScope)
            // 'from inherited E' (E has the scope 'scope'): each inherited scope in turn (in the order the inheriting elements are in the sentence),
            // the lookup starts in that scope and goes outwards from it, the first that gives a result is used;
            // if none does, the normal lookup outwards from E, starting in the scope that E is in (so not in E's own members)
            else -> fromScopes.firstNotNullOfOrNull { st -> resolveQualifiedNameInAll(st.scopePath, qName, st.rootScope).ifEmpty { null } } ?: when {
                scope.scopePath.isEmpty() -> emptyList()
                else -> resolveQualifiedNameInAll(scope.scopePath.dropLast(1), qName, scope.rootScope)
            }
        } } finally {
            _excluding = outerExcluding
            _matchBy = outerMatchBy
            _isLastPart = outerIsLastPart
        }
        val targets = when {
            // 'refers-to entry T': the entries of the items found (an alias is its own entry), not what they stand for
            refExpr.refersToEntry -> found
                .mapNotNull { f -> entryOf(f)?.let { e -> ItemInScope(f.name, _elements.typeNameOf(e), null, e) } }
                .distinctBy { IdentityKey(it.item) }
                .filter { conforms.invoke(it.qualifiedTypeName) }

            else -> found
                .flatMap { aliasTargets(it, mutableListOf()) }
                .distinctBy { Pair(it.typeName, it.item) }
                .filter { conforms.invoke(it.typeName) }
                .map { ItemInScope(it.name, it.typeName, null, it.item!!) }
        }
        when {
            targets.isEmpty() -> {
                /*
                val selfId = when (self) {
                    is AsmStructure -> identifyingValueInFor.invoke(scope.forTypeName, self)
                    else -> self.toString()
                }
                 */
                raiseError(self, ReferencesIssues.REF_037_NOT_RESOLVED, "Reference '${qName.joinToString(".")}' not resolved, to type(s) ${refExpr.refersToTypeDefinition.map { it.name }} in scope '${(chainScope ?: contextScope).scopeIdentity}'")//of element '$selfId'")
                //raiseError(self, "No target of type(s) ${refExpr.refersToTypeDefinition.map { it.name }} found for referring value '${list}' in scope of element '$self'")
                val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index)
                createReference(self, referringProperty, null, qName)
                // V4: a plain lookup (no 'from', not global) that finds nothing is tried again at the end of later steps
                if (null == chain && null == fromScopes && isGlobal.not() && _retrying.not()) {
                    _unresolvedNames.add(UnresolvedNames.Entry(self, refExpr, index, qName, scope.scopePath, _lastCreatedReference))
                }
            }

            1 < targets.size -> {
                val msg = "Multiple target of type(s) ${refExpr.refersToTypeDefinition.map { it.name }} found for referring value '${qName.joinToString(".")}' in scope of element '$self': $targets"
                raiseError(self, ReferencesIssues.REF_038_AMBIGUOUS_REFERENCE, msg)
                val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index)
                createReference(self, referringProperty, null, qName)
            }

            else -> {
                val referred = targets.first().item // already checked for empty and > 1, so must be only one
                // the target of a single-valued referring property (used by 'from' navigations through it)
                if (null == index && _elements.isElement(self)) {
                    (if (refExpr.refersToEntry) referred else elementOf(referred))?.let { _targetOf.getOrPut(self) { mutableMapOf() }[refExpr.referringPropertyPath.asString()] = it }
                }
                when {
                    //  referred.isExternal -> {
                    //      // cannot resolve, intentionally external, refer to null
                    //      val referringProperty = refExpr.referringPropertyPath.propertyFor(self)
                    //      createReference(referringProperty, null)
                    //  }

                    null != resolveFunction -> {
                        // an entry is the object itself, not an item of a scope
                        val ref = if (refExpr.refersToEntry) referred else resolveFunction.invoke(referred)
                        when (ref) {
                            null -> this.raiseError(
                                self, ReferencesIssues.REF_039_TARGET_NOT_ELEMENT,
                                "Asm does not contain element '$referred' as reference for '${type.typeName.value}.${refExpr.referringPropertyPath}'"
                            )

                            else -> when {
                                _elements.isElement(ref) -> {
                                    val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index)
                                    createReference(self, referringProperty, ref, qName)
                                }

                                else -> this.raiseError(self, ReferencesIssues.REF_039_TARGET_NOT_ELEMENT, "Asm element '$referred' is not a reference to a structured element of the asm")
                            }
                        }
                    }

                    else -> {
                        // no resolve function so do not resolve, maybe intentional so do not warn or error
                        // create reference but do not resolve it
                        val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index)
                        createReference(self, referringProperty, null, qName)
                    }
                }
            }
        }
    }

    // ---- lookup by global identity ----

    /**
     * identity design v5.1 rule 9 (I5, I10): the referring value is the 'globally-identify' identity of the target (a List of Strings),
     * found through the identity index of the domain (Part D: by declaring type, then by instance), not in the scopes
     */
    private fun handleCreateReferenceByGlobalIdentity(self: Any, type: TypeInstance, refExpr: ReferenceExpressionPropertyDefault, qName: List<String>, index: Int? = null) {
        val referredToTypes = refExpr.refersToTypeDefinition
        val answers = lookupByIdentityIndex.invoke(referredToTypes, qName)
        val wrongType = answers.any { it === IdentityIndex.FOUND_WRONG_TYPE }
        val targets = answers.filterNot { it === IdentityIndex.FOUND_WRONG_TYPE }
        val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index)
        when {
            targets.isEmpty() -> {
                val why = if (wrongType) " (an object has that global identity, but it is not of those types)" else ""
                raiseError(self, ReferencesIssues.REF_037_NOT_RESOLVED, "Reference '${qName.joinToString("/")}' not resolved, no element of type(s) ${refExpr.refersToTypeDefinition.map { it.name }} has that global identity$why")
                createReference(self, referringProperty, null, qName)
            }

            1 < targets.size -> {
                raiseError(
                    self, ReferencesIssues.REF_038_AMBIGUOUS_REFERENCE,
                    "Reference '${qName.joinToString("/")}' is ambiguous, ${targets.size} elements of type(s) ${refExpr.refersToTypeDefinition.map { it.name }} have that global identity"
                )
                createReference(self, referringProperty, null, qName)
            }

            else -> {
                val target = targets.first()
                if (null == index && _elements.isElement(self)) _targetOf.getOrPut(self) { mutableMapOf() }[refExpr.referringPropertyPath.asString()] = target
                when (resolveFunction) {
                    null -> createReference(self, referringProperty, null, qName) // checked only, not resolved
                    else -> createReference(self, referringProperty, target, qName)
                }
            }
        }
    }

    // ---- names of other sentences tried again (identity review V4, rule 10 (i)) ----

    private var _retrying = false
    private var _lastCreatedReference: ResolvableReference<*, *>? = null
    private val _unresolvedNames = mutableListOf<UnresolvedNames.Entry>()

    /** V4: the names of this sentence that found nothing in this step and are still unresolved, to be tried again at the end of later steps */
    val unresolvedNames: List<UnresolvedNames.Entry>
        get() = _unresolvedNames.filter { e -> e.reference?.let { it.resolution != ResolutionState.RESOLVED } ?: true }
            .distinctBy { IdentityKey<Any>(it.reference ?: it) }

    /**
     * V4, rule 10 (i): tries again the names of other sentences of the domain that found nothing in their own step ([entries], by sentence),
     * looked up from the scope they were in, on the scopes as they are now; a name found is resolved (and, at an association end, linked with the
     * links of this step, DP75a). No ERROR is reported for a name that still finds nothing (it has the one of its own step).
     * Gives, by sentence, the entries that are still unresolved.
     */
    fun retryUnresolved(entries: List<Pair<Any, List<UnresolvedNames.Entry>>>): List<Pair<Any, List<UnresolvedNames.Entry>>> {
        val outer = _retrying
        _retrying = true
        try {
            return entries.map { (sentence, list) ->
                val root = sentenceContext.scopeForSentence[sentence]
                val still = list.filter { e ->
                    when {
                        null == root -> false // the sentence is gone
                        e.reference?.resolution == ResolutionState.RESOLVED -> false
                        else -> {
                            val scope = chainFrom(root, e.scopePath).last()
                            val type = _accessor.typeFor(e.holder, StdLibDefault.AnyType)
                            val before = resolvedReferences.size
                            handleCreateReference(scope, scope, null, null, e.holder, type, e.referenceExpression, e.name, e.index)
                            resolvedReferences.size == before
                        }
                    }
                }
                Pair(sentence, still)
            }
        } finally {
            _retrying = outer
        }
    }

    /**
     * DP84a: the objects of other sentences that the release of this sentence's old objects touched ([holders], by sentence, DP82a) have their
     * references resolved again, from their text, in this step (their names that held an old object were made unresolved by the release).
     * A name that finds nothing is reported (ERROR) and, by V4, tried again at the end of later steps. Resolved names at association ends are
     * linked with the links of this step (DP75a). Gives, by sentence, the entries of the names that are still unresolved.
     */
    fun resolveReleased(holders: List<Pair<Any, List<Any>>>): List<Pair<Any, List<UnresolvedNames.Entry>>> =
        holders.mapNotNull { (sentence, list) ->
            val root = sentenceContext.scopeForSentence[sentence] ?: return@mapNotNull null
            sentenceRootsOf(root).forEach { recordContainersOfSentence(it) }
            val before = _unresolvedNames.size
            list.forEach { h ->
                _referencesHandled.remove(h)
                resolveReferencesOf(h, scopeOfElementOrUnwalked(h, root))
            }
            // the names of another sentence belong to that sentence, not to this one
            val added = _unresolvedNames.subList(before, _unresolvedNames.size).toList()
            repeat(added.size) { _unresolvedNames.removeAt(_unresolvedNames.size - 1) }
            Pair(sentence, added.filter { e -> e.reference?.let { it.resolution != ResolutionState.RESOLVED } ?: true })
        }

    // ---- value lookups (Part I W14 "Lookup properties", identity rule 9) ----

    /**
     * rule 9 for a value lookup: the objects of one of [types] (or a subtype) that a reference with text [name], standing in [holder], would find:
     * through the identity index for types whose identity is a 'globally-identify' (as [handleCreateReference]), otherwise by name from the lookup scope
     * of [holder] outwards, with the written scopes, imports and aliases, as for a reference; [holder] null: from the root of the domain.
     * The search runs on the scopes as they were built before this step's links (as DP75a does for targets). Several objects: the caller's rule 9 ERROR.
     */
    fun findNamed(holder: Any?, types: List<TypeDefinition>, name: List<String>): List<Any> {
        if (name.isEmpty()) return emptyList()
        val referable = types.filter { it.isReferableType }
        if (referable.isEmpty()) return emptyList()
        if (referable.all { crossReferenceDomain.isLookedUpByIdentityIndex(typesDomain, it.qualifiedName) }) {
            return lookupByIdentityIndex.invoke(referable, name).filterNot { it === IdentityIndex.FOUND_WRONG_TYPE }
        }
        val conforms = { typeName: QualifiedName ->
            val itemType = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(typeName) ?: StdLibDefault.NothingType.resolvedDefinition
            referable.any { td -> itemType.conformsTo(td) }
        }
        val scope = holder?.let { h -> scopeForElement[h] ?: scopeOfElement(h) ?: scopeOfElementOrUnwalked(h, scopeStack.peek()) }
        val outerMatchBy = _matchBy
        val outerIsLastPart = _isLastPart
        val outerExcluding = _excluding
        _matchBy = null
        _isLastPart = false
        _excluding = null
        val found = try {
            when (scope) {
                null -> resolveQualifiedNameInAll(emptyList(), name, null)
                else -> resolveQualifiedNameInAll(scope.scopePath, name, scope.rootScope)
            }
        } finally {
            _matchBy = outerMatchBy
            _isLastPart = outerIsLastPart
            _excluding = outerExcluding
        }
        val result = mutableListOf<Any>()
        found.flatMap { aliasTargets(it, mutableListOf()) }
            .filter { conforms.invoke(it.typeName) }
            .forEach { f -> elementOf(f.item)?.let { el -> if (result.none { it === el }) result.add(el) } }
        return result
    }

    /**
     * W14: the objects that the context [name] of a value lookup names: by their identity or 'refer-to' lines, segment by segment, as the text of a
     * reference would, searched from the root of the domain; only objects of a type that has a lookup scope (a 'scope' block)
     */
    fun findContext(name: List<String>): List<Any> {
        if (name.isEmpty()) return emptyList()
        val outerMatchBy = _matchBy
        val outerIsLastPart = _isLastPart
        val outerExcluding = _excluding
        _matchBy = null
        _isLastPart = false
        _excluding = null
        val found = try {
            resolveQualifiedNameInAll(emptyList(), name, null)
        } finally {
            _matchBy = outerMatchBy
            _isLastPart = outerIsLastPart
            _excluding = outerExcluding
        }
        val result = mutableListOf<Any>()
        found.flatMap { aliasTargets(it, mutableListOf()) }.forEach { f ->
            val el = elementOf(f.item) ?: return@forEach
            val hasLookupScope = crossReferenceDomain.isScopeDefinedFor(typesDomain, _elements.typeNameOf(el))
            if (hasLookupScope && result.none { it === el }) result.add(el)
        }
        return result
    }

    /**
     * The [net.akehurst.language.objectgraph.api.ValueLookupSearch] of this resolution (W14, DP105a): the context names an object ([findContext]),
     * the name is then looked up standing in it ([findNamed]). A context or a name that is not a String or a List of Strings is a problem of the search.
     */
    fun searchValueLookup(context: Any, name: Any, type: TypeInstance, domainRoots: List<Any>): net.akehurst.language.objectgraph.api.ValueLookupResult {
        val c = namePartsOf(context)
        val n = namePartsOf(name)
        return when {
            null == c -> net.akehurst.language.objectgraph.api.ValueLookupResult(emptyList(), emptyList(), domainRoots, "the context '$context' is not a String or a List of Strings")
            null == n -> net.akehurst.language.objectgraph.api.ValueLookupResult(emptyList(), emptyList(), domainRoots, "the name '$name' is not a String or a List of Strings")
            else -> {
                val contextObjects = findContext(c)
                val td = type.resolvedDefinitionOrNull
                val found = when {
                    null == td || 1 != contextObjects.size -> emptyList()
                    else -> findNamed(contextObjects[0], listOf(td), n)
                }
                net.akehurst.language.objectgraph.api.ValueLookupResult(found, contextObjects, domainRoots)
            }
        }
    }

    /** the parts of a name given as a String, a List of Strings, a ReferenceKey, or their asm forms; null if it is none of these */
    private fun namePartsOf(v: Any?): List<String>? {
        val u = if (v is TypedObject) v.self else v
        return when (u) {
            is String -> listOf(u)
            is ReferenceKey -> u.part
            is AsmPrimitive -> (u.value as? String)?.let { listOf(it) }
            is AsmList -> u.elements.map { e -> ((if (e is TypedObject) e.self else e) as? AsmPrimitive)?.value as? String ?: return null }
            is List<*> -> u.map { e -> when (val x = if (e is TypedObject) e.self else e) {
                is String -> x
                is AsmPrimitive -> x.value as? String ?: return null
                else -> return null
            } }
            else -> null
        }
    }

    // ---- name lookup ----

    private companion object {
        const val ROOT = "\$root"
        const val SCOPE_PREVIOUS = "\$previous"
        const val CONTAINER = "\$container"
        const val OWNER = "\$owner"
        const val PUBLIC = "public"
        const val PROTECTED = "protected"
        const val PRIVATE = "private"
        const val MAX_ALIAS_DEPTH = 100
    }

    /** an item found by name; 'item' is null for a child scope that has no item of the same name */
    private data class Found(val name: String, val typeName: QualifiedName, val item: Any?, val owner: Scope)

    /** from where a scope is looked into, decides which visibilities are visible */
    private enum class Access { INSIDE, SUBTYPE, OUTSIDE }

    private fun isVisible(visibility: String, access: Access) = when (access) {
        Access.INSIDE -> true
        Access.SUBTYPE -> visibility != PRIVATE
        Access.OUTSIDE -> visibility == PUBLIC
    }

    /** the scopes from 'rootScope' along 'scopePath', as far as they exist, innermost last */
    private fun chainFrom(rootScope: Scope, scopePath: List<String>): List<Scope> {
        val chain = mutableListOf(rootScope)
        for (seg in scopePath) {
            chain.add(chain.last().getChildScopeOrNull(seg) ?: break)
        }
        return chain
    }

    /**
     * KerML style name resolution (8.2.3.5):
     * the first part of the name is looked up in the innermost scope of 'chain', then outwards. The nearest scope with that name is used.
     * Looking up a name in one scope finds owned items first, then inherited items, then imported items.
     * The remaining parts are looked up only inside the scope found for the previous part, and only items visible from outside are found.
     * The root scope of another sentence than 'homeRoot' gives only its owned items: its imports (at file level) are only for its own sentence.
     */
    private fun resolveQualifiedName(chain: List<Scope>, qName: List<String>, homeRoot: Scope?): List<Found> {
        if (qName.isEmpty()) return emptyList()
        val first = qName.first()
        var found = emptyList<Found>()
        for (s in chain.asReversed()) {
            found = lastPart(qName.size == 1) { when {
                s.scopePath.isEmpty() && s !== homeRoot -> ownedItems(s, first, Access.INSIDE)
                else -> localResolve(s, first, Access.INSIDE, mutableListOf())
            } }
            if (found.isEmpty() && qName.size > 1) {
                // a child scope with that name, without an item
                s.getChildScopeOrNull(first)?.let { found = listOf(Found(first, it.forTypeName, null, s)) }
            }
            if (found.isNotEmpty()) break
        }
        found = resolveRest(found, qName.drop(1))
        return found.filter { null != it.item }
    }

    /**
     * as resolveQualifiedName, for the scopes along 'scopePath' in every sentence of the context (scopes of the same path in different sentences are one namespace):
     * the first part of the name is looked up at the innermost depth first, in each sentence that has a scope there, then outwards;
     * the nearest depth with that name is used (e.g. 'x' inside 'a' is found as 'a.x', not as a top-level 'x' of another sentence).
     */
    private fun resolveQualifiedNameInAll(scopePath: List<String>, qName: List<String>, homeRoot: Scope?): List<Found> {
        if (qName.isEmpty()) return emptyList()
        val chains = sentenceContext.scopeForSentence.values.map { chainFrom(it, scopePath) }
        val maxDepth = chains.maxOfOrNull { it.size } ?: return emptyList()
        val first = qName.first()
        var found = emptyList<Found>()
        for (d in (maxDepth - 1) downTo 0) {
            found = lastPart(qName.size == 1) { chains.filter { it.size > d }.flatMap { ch -> firstPartIn(ch[d], first, qName.size > 1, homeRoot) }.distinct() }
            if (found.isNotEmpty()) break
        }
        return resolveRest(found, qName.drop(1)).filter { null != it.item }
    }

    /** the items for the first part of a name in scope 's' (see resolveQualifiedName); with 'hasRest' also a child scope without an item */
    private fun firstPartIn(s: Scope, first: String, hasRest: Boolean, homeRoot: Scope?): List<Found> {
        val found = when {
            s.scopePath.isEmpty() && s !== homeRoot -> ownedItems(s, first, Access.INSIDE)
            else -> localResolve(s, first, Access.INSIDE, mutableListOf())
        }
        return when {
            found.isEmpty() && hasRest -> s.getChildScopeOrNull(first)?.let { listOf(Found(first, it.forTypeName, null, s)) } ?: emptyList()
            else -> found
        }
    }

    /** the remaining parts of a qualified name, each looked up only inside the scope found for the part before, and only items visible from outside are found */
    private fun resolveRest(start: List<Found>, rest: List<String>): List<Found> {
        var found = start
        for ((i, seg) in rest.withIndex()) {
            found = lastPart(i == rest.size - 1) { found.flatMap { f ->
                // an item found by a further name ('identify T by a | b') has its scope under its first name
                val ns = f.owner.getChildScopeOrNull(f.name) ?: elementOf(f.item)?.let { scopeOfElement(it) }
                when (ns) {
                    null -> emptyList()
                    else -> localResolve(ns, seg, Access.OUTSIDE, mutableListOf()).ifEmpty {
                        // a child scope without an item; not when there is an item that is not visible
                        when {
                            sameScopes(ns).any { null != it.items[seg] } -> emptyList()
                            else -> childScopeInSame(ns, seg)?.let { (o, ch) -> listOf(Found(seg, ch.forTypeName, null, o)) } ?: emptyList()
                        }
                    }
                }
            } }
        }
        return found
    }

    /**
     * items named 'name' owned by scope 's', that are visible with 'access';
     * for the last part of a name looked up by 'refers-to T by e': the items (of any name) whose element gives 'name' as the value of 'e'
     */
    private fun ownedItems(s: Scope, name: String, access: Access): List<Found> {
        val by = _matchBy?.takeIf { _isLastPart }
        val items = when (by) {
            null -> s.items[name]?.map { (typeName, p) -> Found(name, typeName, p.second, s) } ?: emptyList()
            else -> s.items.flatMap { (n, byType) -> byType.map { (typeName, p) -> Found(n, typeName, p.second, s) } }
                .distinctBy { f -> IdentityKey(elementOf(f.item) ?: f) }
                .filter { f -> byValueOf(by, f) == name }
        }
        return items.filter { isVisible(visibilityOf(it), access) && _excluding?.invoke(it) != true }
    }

    /** true if the found item is found by 'name': its own name, or for the last part of a lookup 'by e' the value of 'e' on its element */
    private fun isFoundBy(f: Found, name: String): Boolean = when (val by = _matchBy?.takeIf { _isLastPart }) {
        null -> f.name == name
        else -> byValueOf(by, f) == name
    }

    /** the value of 'e' of 'refers-to T by e' on the element of the found item, as a name; cached per expression and element */
    private fun byValueOf(by: Expression, f: Found): String? {
        val el = elementOf(f.item) ?: return null
        val cache = _byValueCache.getOrPut(by) { IdentityMap() }
        return when {
            cache.containsKey(el) -> cache[el]
            else -> {
                val v = try { nameValue(evaluate(by, el)) } catch (e: Throwable) { null }
                cache[el] = v
                v
            }
        }
    }

    private val _byValueCache = mutableMapOf<Expression, IdentityMap<Any, String?>>()

    // while a reference 'refers-to T by e' is looked up: 'e'; and whether the part of the name being looked up is its last part
    private var _matchBy: Expression? = null
    private var _isLastPart: Boolean = false

    private inline fun <R> lastPart(isLast: Boolean, f: () -> R): R {
        val outer = _isLastPart
        _isLastPart = isLast
        try {
            return f()
        } finally {
            _isLastPart = outer
        }
    }

    // while a reference is looked up: the items that are not targets of it (see handleCreateReference)
    private var _excluding: ((Found) -> Boolean)? = null

    /** items named 'name' in scope 's': owned, else inherited, else imported */
    private fun localResolve(s: Scope, name: String, access: Access, visited: MutableList<Scope>): List<Found> {
        if (visited.any { it === s }) return emptyList()
        visited.add(s)
        // scopes of the same path in different sentences are one namespace (e.g. members put there with 'in-scope' from another sentence)
        val owned = sameScopes(s).flatMap { ownedItems(it, name, access) }
        if (owned.isNotEmpty()) return owned
        val ownerEl = ownerElementOf(s) ?: return importedIntoListRoot(s, name, access, visited)
        val scopeImports = crossReferenceDomain.scopeImportsFor(typesDomain, _elements.typeNameOf(ownerEl))
        val importsIntoScope = importsIntoScopeOf(ownerEl)
        return resolveImported(s, name, access, visited, ownerEl, scopeImports, importsIntoScope)
    }

    /**
     * the root scope of a sentence whose root is not an element (e.g. the List of a goal rule 'unit = decl*'):
     * it has no scope imports of its own, but the elements of the list (and the elements in them that have no scope of their own) can import into it
     */
    private fun importedIntoListRoot(s: Scope, name: String, access: Access, visited: MutableList<Scope>): List<Found> {
        if (s.scopePath.isNotEmpty()) return emptyList()
        val root = s.ownerItem?.let { sentenceContext.resolveScopedItem.invoke(it) } ?: return emptyList()
        val importsIntoScope = importsIntoScopeOf(root, _elements.elementsIn(root))
        return resolveImported(s, name, access, visited, root, emptyList(), importsIntoScope)
    }

    /** items named 'name' that scope 's' (whose owner is 'ownerEl') inherits or imports, by 'scopeImports' and 'importsIntoScope' */
    private fun resolveImported(
        s: Scope, name: String, access: Access, visited: MutableList<Scope>,
        ownerEl: Any, scopeImports: List<ScopeImport>, importsIntoScope: List<Pair<ScopeImport, Any>>
    ): List<Found> {
        if (scopeImports.isEmpty() && importsIntoScope.isEmpty()) return emptyList()
        val inheritAccess = if (access == Access.OUTSIDE) Access.OUTSIDE else Access.SUBTYPE
        // 'inherit forall ...' first, then 'inherit by-position', then 'inherit named ...'
        val inherits = scopeImports.filter { it.kind == ScopeImportKind.INHERIT }
        val inherited = inheritForallSources(inherits, ownerEl).flatMap { (si, srcs, resolveNow) ->
            srcs.flatMap { src -> targetsOf(si, src, s, resolveNow) }.flatMap { t -> scopeOfAnyElement(t)?.let { localResolve(it, name, inheritAccess, visited) } ?: emptyList() }
        }.distinct().let { hideOverridden(it) }
        if (inherited.isNotEmpty()) return inherited
        val inheritedByPosition = inherits.filter { it.byPosition }.flatMap { si ->
            byPositionScopesOf(si, s).flatMap { localResolve(it, name, inheritAccess, visited) }
        }.distinct()
        if (inheritedByPosition.isNotEmpty()) return inheritedByPosition
        val inheritedNamed = inherits.filter { null != it.named }.flatMap { si ->
            namedTargetsOf(si, ownerEl).flatMap { t -> scopeOfAnyElement(t)?.let { localResolve(it, name, inheritAccess, visited) } ?: emptyList() }
        }.distinct().let { hideOverridden(it) }
        if (inheritedNamed.isNotEmpty()) return inheritedNamed
        // the imports declared for the scope ('import forall ...'), then the elements in the scope that import into it ('import-into-scope ...')
        val imports = scopeImports.filter { it.kind != ScopeImportKind.INHERIT }.flatMap { si -> importElementsOf(si, ownerEl).map { Pair(si, it) } } + importsIntoScope
        val imported = imports.flatMap { (si, impEl) ->
            when {
                access == Access.OUTSIDE && normaliseVisibility(evaluate(si.visibility, impEl)) != PUBLIC -> emptyList()
                else -> {
                    val recursive = evaluate(si.recursive, impEl) == true
                    targetsOf(si, impEl, s).flatMap { t ->
                        val direct = when (si.kind) {
                            // the element is imported under the name it is imported by (e.g. an alias for it), or its own name
                            ScopeImportKind.IMPORT_ELEMENT -> foundForElement(t).filter { isFoundBy(it, name) || importedNameOf(si, impEl) == name }.map { Found(name, it.typeName, it.item, it.owner) }
                            // the items whose entry is the referred object, by their own names or the name they are imported by
                            ScopeImportKind.IMPORT_ENTRY -> itemsWithEntry(t).filter { isFoundBy(it, name) || importedNameOf(si, impEl) == name }.map { Found(name, it.typeName, it.item, it.owner) }
                            else -> scopeOfAnyElement(t)?.let { localResolve(it, name, Access.OUTSIDE, visited) } ?: emptyList()
                        }
                        // for an entry import, the nested scopes are those of the elements its items stand for
                        val nestedFrom = when (si.kind) {
                            ScopeImportKind.IMPORT_ENTRY -> itemsWithEntry(t).flatMap { aliasTargets(it, mutableListOf()) }.mapNotNull { elementOf(it.item) }
                            else -> listOf(t)
                        }
                        val nested = when {
                            recursive -> nestedFrom.flatMap { nt ->
                                scopeOfElement(nt)?.let { ts ->
                                    descendantScopes(ts).flatMap { localResolve(it, name, Access.OUTSIDE, visited) }
                                        .let { if (si.kind != ScopeImportKind.IMPORT_MEMBERS) localResolve(ts, name, Access.OUTSIDE, visited) + it else it }
                                } ?: emptyList()
                            }

                            else -> emptyList()
                        }
                        direct + nested
                    }
                }
            }
        }
        return imported.distinct()
    }

    /**
     * of items found in different inherited scopes, those that another of them inherits (e.g. a redefined feature, inherited by the feature that redefines it) are hidden by it
     */
    private fun hideOverridden(found: List<Found>): List<Found> = when {
        found.size < 2 -> found
        else -> {
            val scopes = found.map { f -> elementOf(f.item)?.let { scopeOfAnyElement(it) } }
            found.filterIndexed { i, _ ->
                val si = scopes[i]
                null == si || scopes.indices.none { j -> j != i && null != scopes[j] && si in allInheritedScopesOf(scopes[j]!!) }
            }
        }
    }

    /** the scopes that scope 's' inherits, directly or indirectly */
    private fun allInheritedScopesOf(s: Scope): List<Scope> {
        val result = mutableListOf<Scope>()
        val todo = ArrayDeque(listOf(s))
        while (todo.isNotEmpty()) {
            val next = todo.removeFirst()
            for (inh in inheritedScopesOf(next)) {
                if (inh !== s && result.none { it === inh }) {
                    result.add(inh)
                    todo.addLast(inh)
                }
            }
        }
        return result
    }

    /** the last part of the name an element import refers to its element by, null if it is not a reference */
    private fun importedNameOf(si: ScopeImport, impEl: Any): String? =
        (evaluate(si.target, impEl) as? Reference<*, *>)?.let { ref -> _lookedUpNameOf[ref]?.lastOrNull() ?: referenceParts(ref).lastOrNull() }

    private fun descendantScopes(s: Scope): List<Scope> = s.childScopes.values.flatMap { listOf(it) + descendantScopes(it) }

    /** lookup for 'from \$previous...': 'previousTarget' is what the previous element's reference resolved to, null if it is not resolved */
    private class ChainLookup(val previousTarget: Any?)

    /** the element each resolved reference refers to, per referring element and referring property (as written in the reference definition) */
    private val _targetOf = IdentityMap<Any, MutableMap<String, Any>>()

    /**
     * the target of the reference reached by 'nav' ('\$previous.a.b') from 'previous':
     * all but the last property are navigated from 'previous', the last must be a reference property resolved by this resolver
     */
    private fun previousTargetOf(previous: Any, nav: NavigationExpression): Any? {
        val props = nav.parts.map { (it as? PropertyCall)?.propertyName ?: return null }
        if (props.isEmpty()) return null
        var el: Any = previous
        for (pn in props.dropLast(1)) {
            el = structuresIn(evaluate(RootExpressionDefault(pn), el)).singleOrNull() ?: return null
        }
        val last = props.last()
        return _targetOf[el]?.get(last) ?: referredElements(evaluate(RootExpressionDefault(last), el)).singleOrNull()
    }

    /**
     * for 'from \$previous... else <nav>' and the first element of a 'forall': the target of the reference reached by 'nav' from the element of the 'in'.
     * The reference is resolved on demand. null (the normal lookup is used) when 'nav' does not reach a reference
     */
    private fun elseChainOf(exprContext: ReferenceExpressionContext, nav: NavigationExpression): ChainLookup? {
        var el: Any = structuresIn(exprContext.element).singleOrNull() ?: return null
        val st = nav.start
        val props = when {
            st is RootExpression -> listOf(st.name) + nav.parts.map { (it as? PropertyCall)?.propertyName ?: return null }
            // a cast to the type that has the property (EP20, strong typing), e.g. '(base as Ref).qualifiedName.name'
            st is GroupExpression && st.expression is CastExpression -> {
                el = structuresIn(evaluate(st.expression, el)).singleOrNull() ?: return null
                resolveReferencesOf(el, scopeForElement[el] ?: exprContext.scope)
                nav.parts.map { (it as? PropertyCall)?.propertyName ?: return null }
            }

            else -> return null
        }
        if (props.isEmpty()) return null
        for (pn in props.dropLast(1)) {
            el = structuresIn(evaluate(RootExpressionDefault(pn), el)).singleOrNull() ?: return null
            // the reference may be defined on any element along the navigation (e.g. 'in Ref { property qname.id ... }')
            resolveReferencesOf(el, scopeForElement[el] ?: exprContext.scope)
        }
        val last = props.last()
        val value = evaluate(RootExpressionDefault(last), el)
        return when {
            isReference(value) -> ChainLookup(_targetOf[el]?.get(last) ?: referredElements(value).singleOrNull())
            else -> null
        }
    }

    private fun isReference(v: Any?): Boolean = when (v) {
        is Reference<*, *> -> true
        is TypedObject -> isReference(v.self)
        else -> false
    }

    /** items for 'qName' among the members of scope 's' (owned, then inherited, then imported) as seen from outside of 's' */
    private fun resolveMembersOf(s: Scope, qName: List<String>): List<Found> {
        if (qName.isEmpty()) return emptyList()
        val first = qName.first()
        val found = lastPart(qName.size == 1) { localResolve(s, first, Access.OUTSIDE, mutableListOf()) }.ifEmpty {
            childScopeInSame(s, first)?.let { (o, ch) -> listOf(Found(first, ch.forTypeName, null, o)) } ?: emptyList()
        }
        return resolveRest(found, qName.drop(1)).filter { null != it.item }
    }

    /** items for 'qName' among the members of the inherited scope 's', as seen from a subtype (then the rest as seen from outside) */
    private fun resolveInheritedMembersOf(s: Scope, qName: List<String>): List<Found> {
        if (qName.isEmpty()) return emptyList()
        val found = lastPart(qName.size == 1) { localResolve(s, qName.first(), Access.SUBTYPE, mutableListOf()) }
        return resolveRest(found, qName.drop(1)).filter { null != it.item }
    }

    /**
     * the scope for 'from E': E (the navigation) is evaluated on the element of the 'in', it gives an element or a reference to an element,
     * the scope is the scope of that element. null (and an error is raised) if there is no such scope.
     */
    private fun fromScopeOf(exprContext: ReferenceExpressionContext, nav: NavigationExpression, self: Any): Scope? {
        val inEl = structuresIn(exprContext.element).singleOrNull()
        var v = inEl?.let { evaluate(nav, it) }
        if (null != inEl && v is Reference<*, *> && null == v.resolved) {
            // E may end at a reference of an element the tree walk has not reached yet (e.g. a child of the element of the 'in'):
            // handle the references along E, each in the scope of its own element, then evaluate E again
            resolveReferencesAlongInOwnScopes(nav, inEl, exprContext.scope)
            v = evaluate(nav, inEl)
        }
        val el = when (v) {
            is Reference<*, *> -> v.resolved ?: run {
                raiseError(self, ReferencesIssues.REF_037_NOT_RESOLVED, "Cannot resolve reference to ${referenceText(v)}")
                return null
            }

            else -> structuresIn(v).singleOrNull()
        }
        if (null == el) {
            raiseError(self, ReferencesIssues.REF_043_FROM_NAVIGATION, "In 'from ${nav.asString()}', the result is not an element")
            return null
        }
        return scopeOfAnyElement(el) ?: run {
            raiseError(self, ReferencesIssues.REF_043_FROM_NAVIGATION, "In 'from ${nav.asString()}', the element has no scope")
            null
        }
    }

    private fun ownerScopeOf(s: Scope): Scope? = when {
        s.scopePath.isEmpty() -> null
        else -> chainFrom(s.rootScope, s.scopePath.dropLast(1)).let { ch -> if (ch.size == s.scopePath.size) ch.last() else null }
    }

    /** the scopes that scope 's' inherits: from 'inherit forall ...', then from 'inherit named ...' */
    private fun inheritedScopesOf(s: Scope): List<Scope> {
        val ownerEl = ownerElementOf(s) ?: return emptyList()
        val inherits = crossReferenceDomain.scopeImportsFor(typesDomain, _elements.typeNameOf(ownerEl)).filter { it.kind == ScopeImportKind.INHERIT }
        return inheritForallSources(inherits, ownerEl).flatMap { (si, srcs, resolveNow) -> srcs.flatMap { src -> targetsOf(si, src, s, resolveNow) }.mapNotNull { scopeOfAnyElement(it) } } +
                inherits.filter { it.byPosition }.flatMap { si -> byPositionScopesOf(si, s) } +
                inherits.filter { null != it.named }.flatMap { si -> namedTargetsOf(si, ownerEl).mapNotNull { scopeOfAnyElement(it) } }
    }

    /**
     * the scopes that scope 's' inherits, as inheritedScopesOf, but those from 'inherit forall ...' ordered by the position in the sentence of the element
     * that gives them (e.g. 'f redefines a : B' : first the scope of 'a', then that of 'B', whatever the order of the inherit rules); then those from 'inherit named ...'
     */
    private fun inheritedScopesInSentenceOrderOf(s: Scope): List<Scope> {
        val ownerEl = ownerElementOf(s) ?: return emptyList()
        val inherits = crossReferenceDomain.scopeImportsFor(typesDomain, _elements.typeNameOf(ownerEl)).filter { it.kind == ScopeImportKind.INHERIT }
        val fromForall = inheritForallSources(inherits, ownerEl)
            .flatMap { (si, srcs, resolveNow) -> srcs.map { src -> Pair(src, targetsOf(si, src, s, resolveNow).mapNotNull { scopeOfAnyElement(it) }) } }
            .sortedBy { (src, _) -> _locationMap[src]?.position ?: Int.MAX_VALUE } // stable, so without a position the rule order is kept
            .flatMap { it.second }
        val fromByPosition = inherits.filter { it.byPosition }.flatMap { si -> byPositionScopesOf(si, s) }
        val fromNamed = inherits.filter { null != it.named }.flatMap { si -> namedTargetsOf(si, ownerEl).mapNotNull { scopeOfAnyElement(it) } }
        return (fromForall + fromByPosition + fromNamed).distinct()
    }

    /**
     * the elements selected by each 'inherit forall' of 'inherits' (the scope imports for the type of 'ownerEl'), and whether their references may be resolved now.
     * An element within which a reference is being resolved (e.g. the typing of 'ownerEl', which is looked up in the scope of 'ownerEl') is left out:
     * the inheritance would depend on itself. While that is so, the references of the other elements are not resolved now either,
     * as they could need what is not resolved yet (e.g. 'ref p : T :> p.q', 'q' needs the typing 'T'); the tree walk resolves them later.
     */
    private fun inheritForallSources(inherits: List<ScopeImport>, ownerEl: Any): List<Triple<ScopeImport, List<Any>, Boolean>> {
        val sources = inherits.filter { null == it.named && !it.byPosition }.map { si -> Pair(si, importElementsOf(si, ownerEl)) }
        // a source whose own reference is being resolved can not be used yet (cycle).
        // When the source is the scope owner itself ('forall $self', or no 'forall'), every reference in its body is within it, so only its own references count
        val beingResolved = { src: Any -> _resolving.any { r -> if (src === ownerEl) r === ownerEl else isWithin(r, src) } }
        val anyBeingResolved = sources.any { (_, srcs) -> srcs.any(beingResolved) }
        return sources.map { (si, srcs) -> Triple(si, srcs.filterNot(beingResolved), !anyBeingResolved) }
    }

    /** true if 'el' is 'ancestor' or contained in it (in the ASM) */
    private fun isWithin(el: Any, ancestor: Any): Boolean {
        var c: Any? = el
        while (null != c) {
            if (c === ancestor) return true
            c = _containerOf[c]
        }
        return false
    }

    /**
     * 'inherit by-position' for scope 's' (the scope of element X): X is the i-th of the items counted (those for which the condition holds) in the scope that X is in;
     * the result is the scope of the i-th item counted in each scope that the owner of that scope inherits, in the order of 'from inherited'
     */
    private fun byPositionScopesOf(si: ScopeImport, s: Scope): List<Scope> {
        val x = ownerElementOf(s) ?: return emptyList()
        if (!isCountedBy(si, x)) return emptyList()
        val scopeOfX = ownerScopeOf(s) ?: return emptyList()
        val i = countedItemsOf(si, scopeOfX).indexOfFirst { it === x }
        if (i < 0) return emptyList()
        return inheritedScopesInSentenceOrderOf(scopeOfX)
            .mapNotNull { g -> countedItemsOf(si, g).getOrNull(i)?.let { scopeOfAnyElement(it) } }
            .filter { it !== s }
            .distinct()
    }

    private fun isCountedBy(si: ScopeImport, el: Any): Boolean = null == si.condition || evaluate(si.condition, el) == true

    /** the elements owned by scope 'sc' that 'inherit by-position' counts, in sentence order */
    private fun countedItemsOf(si: ScopeImport, sc: Scope): List<Any> =
        sc.items.values.flatMap { byType -> byType.values.mapNotNull { elementOf(it.second) } }
            .distinct()
            .filter { isCountedBy(si, it) }
            .sortedBy { _locationMap[it]?.position ?: Int.MAX_VALUE }

    /** the elements found by the qualified name of an 'inherit named', if its condition holds for 'ownerEl', per rule */
    private val _namedTargets = mutableMapOf<ScopeImport, List<Any>>()

    /** 'inherit named' rules already warned about (their element is not found), one warning per rule */
    private val _namedNotFound = mutableSetOf<ScopeImport>()

    private fun namedTargetsOf(si: ScopeImport, ownerEl: Any): List<Any> {
        val named = si.named ?: return emptyList()
        if (null != si.condition && evaluate(si.condition, ownerEl) != true) return emptyList()
        return _namedTargets.getOrPut(si) {
            // the first name is looked up in (the owned items of) the root scopes of the context, the rest inside the scope found for the name before
            val start = sentenceContext.scopeForSentence.values.flatMap { root -> ownedItems(root, named.first(), Access.INSIDE) }
            val found = resolveRest(start, named.drop(1)).mapNotNull { elementOf(it.item) }.distinct()
            if (found.isEmpty() && _namedNotFound.add(si)) {
                _issues.warn(_locationMap[ownerEl], ReferencesIssues.REF_042_INHERIT_NAMED_NOT_FOUND, "Element '${named.joinToString(".")}' of 'inherit named' for type '${_elements.typeNameOf(ownerEl).value}' not found in the context, nothing is inherited from it")
            }
            found
        }
    }

    private fun elementOf(item: Any?): Any? = item?.let { _elements.elementOrNull(sentenceContext.resolveScopedItem.invoke(it)) }

    /** the element that created scope 's', i.e. the item in the owning scope with the scope's name and type */
    private fun ownerElementOf(s: Scope): Any? {
        // the root scope of a sentence (its root element) or the anonymous scope of an unnamed element
        if (s.scopePath.isEmpty() || null != s.ownerItem) return elementOf(s.ownerItem)
        val owner = ownerScopeOf(s) ?: return null
        val name = s.scopePath.last()
        val items = owner.items[name] ?: return null
        return (items[s.forTypeName]?.second?.let { elementOf(it) }) ?: items.values.firstNotNullOfOrNull { elementOf(it.second) }
    }

    /** the scope of element 'el': the scope it created, or the root scope of a sentence for its root element */
    private fun scopeOfAnyElement(el: Any): Scope? =
        scopeOfElement(el) ?: sentenceContext.scopeForSentence.values.firstOrNull { elementOf(it.ownerItem) === el } ?: anonymousScopeOf[el]

    /**
     * the scopes with the same (non-empty) path in the sentences of the context, they are one namespace
     * (e.g. the scope of an element, and the scope of the same path created in another sentence for items put there with 'in-scope').
     * The scopes do not change while references are resolved.
     */
    private val sameScopesByPath: Map<List<String>, List<Scope>> by lazy {
        val map = mutableMapOf<List<String>, MutableList<Scope>>()
        fun walk(sc: Scope) {
            sc.childScopes.values.forEach { ch ->
                map.getOrPut(ch.scopePath) { mutableListOf() }.add(ch)
                walk(ch)
            }
        }
        sentenceContext.scopeForSentence.values.forEach { walk(it) }
        // anonymous scopes are numbered per sentence, the same path in another sentence is another element
        map.filter { (path, l) -> l.size > 1 && path.none { it.startsWith(ScopeCreator.ANONYMOUS_SCOPE_PREFIX) } }
    }

    /** scope 's' and the scopes with the same path in the other sentences of the context */
    private fun sameScopes(s: Scope): List<Scope> = when {
        s.scopePath.isEmpty() -> listOf(s)
        else -> sameScopesByPath[s.scopePath]?.takeIf { l -> l.any { it === s } } ?: listOf(s)
    }

    /** the child scope 'name' of 's' or of a scope with the same path in another sentence, with the scope it is a child of */
    private fun childScopeInSame(s: Scope, name: String): Pair<Scope, Scope>? =
        sameScopes(s).firstNotNullOfOrNull { o -> o.getChildScopeOrNull(name)?.let { Pair(o, it) } }

    /** the anonymous scopes of unnamed elements (they have an ownerItem, and the element has no scope path) */
    private val anonymousScopeOf: IdentityMap<Any, Scope> by lazy {
        val map = IdentityMap<Any, Scope>()
        fun walk(sc: Scope) {
            sc.childScopes.values.forEach { ch ->
                ch.ownerItem?.let { elementOf(it) }?.let { map[it] = ch }
                walk(ch)
            }
        }
        sentenceContext.scopeForSentence.values.forEach { walk(it) }
        map
    }

    /** the scope created by element 'el', found via its scope path (not its identity, which a 'globally-identify' may give) */
    private fun scopeOfElement(el: Any): Scope? {
        val path = _elements.scopePathOf(el) ?: return null
        if (path.isEmpty()) return null
        return sentenceContext.scopeForSentence.values.firstNotNullOfOrNull { root ->
            val ch = chainFrom(root, path)
            when {
                ch.size != path.size + 1 -> null
                ownerElementOf(ch.last()) === el -> ch.last()
                else -> null
            }
        }
    }

    /** where element 'el' is an item in a scope */
    private fun foundForElement(el: Any): List<Found> {
        val path = _elements.scopePathOf(el) ?: return emptyList()
        if (path.isEmpty()) return emptyList()
        val name = path.last()
        return sentenceContext.scopeForSentence.values.flatMap { root ->
            val ch = chainFrom(root, path.dropLast(1))
            when {
                ch.size != path.size -> emptyList()
                else -> ch.last().items[name]?.filter { (_, p) -> elementOf(p.second) === el }?.map { (typeName, p) -> Found(name, typeName, p.second, ch.last()) } ?: emptyList()
            }
        }
    }

    private fun visibilityOf(f: Found): String {
        val el = elementOf(f.item) ?: return PUBLIC
        val id = crossReferenceDomain.identifyingExpressionFor(typesDomain, f.owner.forTypeName, _elements.typeNameOf(el)).singleOrNull ?: return PUBLIC
        return normaliseVisibility(evaluate(id.visibility, el))
    }

    /** the visibility given by a String or an enum literal (EP61: an enum value carries its type), anything else is public */
    private fun normaliseVisibility(v: Any?): String = when (val s = (v as? AsmEnumLiteral)?.literal ?: v) {
        PROTECTED, PRIVATE -> s as String
        else -> PUBLIC
    }

    /**
     * true if the name by which 'f' is found is computed from the reference being resolved:
     * the element of 'f' is or contains 'referring' (the element with the referring property), and evaluating an identifying expression
     * of the element that gives the name reads the referring property of 'referring'.
     * The property reads are those of the evaluation itself (the interpreter), so list access ('first', 'last', 'get(i)', '[i]'),
     * lambdas ('map', 'filter', ...) etc. are followed exactly as they are evaluated.
     */
    private fun isNamedByReference(f: Found, referring: Any, refExpr: ReferenceExpressionPropertyDefault): Boolean {
        val el = elementOf(f.item) ?: return false
        // only an element that is or contains 'referring' can be named by its reference
        recordContainersFor(referring)
        var c: Any? = referring
        while (null != c && c !== el) c = containerOf(c)
        if (null == c) return false
        val referringProps = refExpr.referringPropertyPath.let { nav ->
            val start = (nav.start as? RootExpression)?.name ?: return false
            listOf(start) + nav.parts.map { (it as? PropertyCall)?.propertyName ?: return false }
        }
        val id = crossReferenceDomain.identifyingExpressionFor(typesDomain, f.owner.forTypeName, _elements.typeNameOf(el)).singleOrNull ?: return false
        return id.identifiedByAlternatives.any { alt ->
            val (value, reads) = evaluateRecordingReads(alt, el)
            nameValue(value) == f.name && readsReferringProperty(reads, referring, referringProps)
        }
    }

    /** the value of 'expr' for 'self', and the property reads made while evaluating it */
    private fun evaluateRecordingReads(expr: Expression, self: Any): Pair<Any?, List<PropertyRead>> {
        val outer = _propertyReads
        val reads = mutableListOf<PropertyRead>()
        _propertyReads = reads
        try {
            return Pair(evaluate(expr, self), reads)
        } finally {
            _propertyReads = outer
        }
    }

    /** true if 'reads' read 'referringProps' from 'referring': its first property of 'referring', each next one of the value of the one before */
    private fun readsReferringProperty(reads: List<PropertyRead>, referring: Any, referringProps: List<String>): Boolean {
        var from: List<Any?> = listOf(referring)
        for (p in referringProps) {
            from = reads.filter { r -> r.name == p && from.any { it === r.obj } }.map { it.value }
            if (from.isEmpty()) return false
        }
        return true
    }

    /** the name given by an identifying value (a String, or the last of a List<String>) */
    private fun nameValue(v: Any?): String? = when (v) {
        is String -> v
        is TypedObject -> nameValue(v.self)
        is AsmPrimitive -> v.value as? String
        is List<*> -> nameValue(v.lastOrNull())
        else -> null
    }

    /**
     * the entry of the found item: the value of the 'entry' of its 'identify' (evaluated on its element; a reference gives what it refers to),
     * or its element when there is no 'entry'; null if the 'entry' gives no element
     */
    private fun entryOf(f: Found): Any? {
        val el = elementOf(f.item) ?: return null
        return entryOfElement(el, f.owner.forTypeName)
    }

    private fun entryOfElement(el: Any, scopeForTypeName: QualifiedName): Any? {
        val entry = crossReferenceDomain.identifyingExpressionFor(typesDomain, scopeForTypeName, _elements.typeNameOf(el)).singleOrNull?.entry ?: return el
        return referredElements(evaluate(entry, el)).singleOrNull()
    }

    /**
     * the items whose entry is 'entry' ('import ... entry'): 'entry' itself where it is an item and its own entry,
     * and the items whose 'identify' has an 'entry' that gives it
     */
    private fun itemsWithEntry(entry: Any): List<Found> =
        foundForElement(entry).filter { entryOf(it) === entry } + (_itemsByEntry[entry] ?: emptyList())

    /**
     * for each entry given by an 'entry' of an 'identify', the items that have it; built when first needed, from the scopes of the context
     * (the scopes are all created before references are resolved; an 'entry' must not depend on references, it is evaluated once)
     */
    private val _itemsByEntry: IdentityMap<Any, List<Found>> by lazy {
        val map = IdentityMap<Any, List<Found>>()
        val hasEntries = crossReferenceDomain.declarationsForNamespace.any { d -> d.scopeDefinition.any { sd -> sd.identifiables.any { null != it.entry } } }
        if (hasEntries) {
            fun visit(s: Scope) {
                for ((name, byType) in s.items) {
                    for ((typeName, p) in byType) {
                        val el = elementOf(p.second) ?: continue
                        val id = crossReferenceDomain.identifyingExpressionFor(typesDomain, s.forTypeName, _elements.typeNameOf(el)).singleOrNull
                        if (null == id?.entry) continue
                        val e = entryOfElement(el, s.forTypeName) ?: continue
                        map[e] = (map[e] ?: emptyList()) + Found(name, typeName, p.second, s)
                    }
                }
                s.childScopes.values.forEach { visit(it) }
            }
            sentenceContext.scopeForSentence.values.forEach { visit(it) }
        }
        map
    }

    /** if the found item is an alias, the items for what it is an alias for (transitively), else the item itself */
    private fun aliasTargets(f: Found, seen: MutableList<Any>): List<Found> {
        val el = elementOf(f.item) ?: return listOf(f)
        val aliasFor = crossReferenceDomain.identifyingExpressionFor(typesDomain, f.owner.forTypeName, _elements.typeNameOf(el)).singleOrNull?.aliasFor ?: return listOf(f)
        if (seen.any { it === el } || seen.size > MAX_ALIAS_DEPTH) return emptyList()
        seen.add(el)
        resolveReferencesOf(el, f.owner)
        return referredElements(evaluate(aliasFor, el)).flatMap { t -> foundForElement(t).flatMap { aliasTargets(it, seen) } }
    }

    /**
     * counts the changes of property values of the elements made by the resolver (a referring property set to a reference, resolved or not).
     * With '_stateChanges' it says when a value computed from the elements may have changed (see _importElements)
     */
    private var _propertiesChanged = 0

    /**
     * per scope owner and import/inherit declaration, the elements it selects ([importElementsOf]), with the values of '_stateChanges' and '_propertiesChanged' then.
     * A lookup passes through the same scopes many times; the selection evaluates expressions on the elements (navigation, 'of-type', condition),
     * whose values change only when the resolver changes the elements or its state, so it is kept while both counts are unchanged
     */
    private val _importElements = IdentityMap<Any, IdentityMap<ScopeImport, Triple<Int, Int, List<Any>>>>()

    /** the elements of the scope owner, selected by an import/inherit declaration */
    private fun importElementsOf(si: ScopeImport, ownerEl: Any): List<Any> {
        val bySi = _importElements.getOrPut(ownerEl) { IdentityMap() }
        val cached = bySi[si]
        if (null != cached && cached.first == _stateChanges && cached.second == _propertiesChanged) return cached.third
        val result = structuresIn(evaluate(si.elements, ownerEl)).filter { el -> isSelectedBy(si, el) }
        // evaluating may itself resolve on demand (not here, but keep it exact): store with the counts after
        bySi[si] = Triple(_stateChanges, _propertiesChanged, result)
        return result
    }

    /** per import/inherit declaration, per type name of an element, whether that type conforms to one of the declaration's 'of-type' types */
    private val _ofTypeConforms = IdentityMap<ScopeImport, MutableMap<QualifiedName, Boolean>>()

    /** 'el' conforms to one of the 'of-type' types of the import/inherit declaration (if it has any), and its condition (if any) holds for 'el' */
    private fun isSelectedBy(si: ScopeImport, el: Any): Boolean {
        val conforms = when {
            si.ofType.isEmpty() -> true
            else -> {
                val elTypeName = _elements.typeNameOf(el)
                // the types do not change while references are resolved, so whether a type conforms to the 'of-type' types is kept (see _ofTypeConforms)
                _ofTypeConforms.getOrPut(si) { mutableMapOf() }.getOrPut(elTypeName) {
                    val elType = typesDomain.findTypeByQualifiedNameOrNull(elTypeName)
                    null != elType && si.ofTypeDefinition.any { elType.conformsTo(it) }
                }
            }
        }
        return conforms && (null == si.condition || evaluate(si.condition, el) == true)
    }

    private val _importsIntoScopeOf = IdentityMap<Any, List<Pair<ScopeImport, Any>>>()

    /**
     * the elements in the scope of 'ownerEl' that import into it ('import-into-scope'), with the declaration that selects each:
     * the elements contained (in the ASM) in 'ownerEl', not looking inside elements that have a scope of their own (what they contain is in their scope)
     */
    private fun importsIntoScopeOf(ownerEl: Any, rootElements: List<Any>? = null): List<Pair<ScopeImport, Any>> {
        // (a declaration whose type is not found selects nothing; the semantic analysis of the references reports it)
        val intos = crossReferenceDomain.importsIntoScope(typesDomain).filter { si -> si.ofTypeDefinition.isNotEmpty() }
        if (intos.isEmpty()) return emptyList()
        return _importsIntoScopeOf.getOrPut(ownerEl) {
            val result = mutableListOf<Pair<ScopeImport, Any>>()
            val visited = IdentitySet<Any>()
            fun walk(el: Any) {
                // the elements of a root that is not an element (a List) are given as 'rootElements'
                val children = if (el === ownerEl && null != rootElements) rootElements else _elements.containedElementsOf(el)
                for (child in children) {
                    if (child === ownerEl || !visited.add(child)) continue
                    intos.filter { isSelectedBy(it, child) }.forEach { result.add(Pair(it, child)) }
                    if (null == scopeOfAnyElement(child)) walk(child)
                }
            }
            walk(ownerEl)
            result
        }
    }

    /** the elements referred to by the 'target' (a reference property) of an import/inherit declaration, evaluated on 'sourceEl', which is in scope 's'; with 'resolveNow' the references needed are first resolved, if not yet done */
    private fun targetsOf(si: ScopeImport, sourceEl: Any, s: Scope, resolveNow: Boolean = true): List<Any> {
        if (resolveNow) {
            resolveReferencesOf(sourceEl, s)
            resolveReferencesAlong(si.target, sourceEl, s)
        }
        return referredElements(evaluate(si.target, sourceEl))
    }

    /**
     * the reference may be defined on any element along navigation 'nav' from 'el' (e.g. 'members-of typedBy.featureTyping.name' with the reference on the element of 'featureTyping'),
     * so handle the references of each element along it, as the walk may not have reached them yet
     */
    private fun resolveReferencesAlong(nav: NavigationExpression, el: Any, s: Scope) {
        // handle the references along the navigation inside the start, if it is a group or cast (e.g. '(typing.typeRef as QualifiedName).name', EP20 strong typing),
        // then evaluate each prefix of the navigation and handle the references of the elements it gives.
        // Each prefix is evaluated as a whole (not property by property), so 'first', 'last' and method calls are those of the value they are on
        // (e.g. 'qualifiedName.last.name': 'last' of the list, not a property of each element)
        innerNavigationOf(nav.start)?.let { resolveReferencesAlong(it, el, s) }
        for (n in 0 until nav.parts.size) {
            val prefix = NavigationExpressionDefault(nav.start, nav.parts.take(n))
            structuresIn(evaluatePrefix(prefix, el)).forEach { resolveReferencesOf(it, scopeForElement[it] ?: s) }
        }
    }

    /** as [resolveReferencesAlong], but the references of each element are handled in the scope of that element ([scopeOfElementOrUnwalked]) */
    private fun resolveReferencesAlongInOwnScopes(nav: NavigationExpression, el: Any, s: Scope) {
        innerNavigationOf(nav.start)?.let { resolveReferencesAlongInOwnScopes(it, el, s) }
        for (n in 0 until nav.parts.size) {
            val prefix = NavigationExpressionDefault(nav.start, nav.parts.take(n))
            structuresIn(evaluatePrefix(prefix, el)).forEach { resolveReferencesOf(it, scopeOfElementOrUnwalked(it, s)) }
        }
    }

    /**
     * the value of a prefix of a navigation, evaluated only to find the elements along it: the whole navigation is evaluated after, and reports
     * the issues of the same failures (e.g. a failed 'as', Q4), so the issues of the prefix are dropped
     */
    private fun evaluatePrefix(prefix: Expression, el: Any): Any? {
        val before = _issues.mark()
        return evaluate(prefix, el).also {
            _issues.dropIssuesRaisedSince(LanguageIssueKind.ERROR, before)
            _issues.dropIssuesRaisedSince(LanguageIssueKind.WARNING, before)
        }
    }

    /** the navigation inside a group or cast (e.g. 'typing.typeRef' of '(typing.typeRef as QualifiedName)'), null if there is none */
    private fun innerNavigationOf(e: Expression): NavigationExpression? = when (e) {
        is NavigationExpression -> e
        is GroupExpression -> innerNavigationOf(e.expression)
        is CastExpression -> innerNavigationOf(e.expression)
        else -> null
    }

    /** the elements referred to by the references in 'v' (an AsmReference or a kotlinx reference), and the elements in it */
    private fun referredElements(v: Any?): List<Any> = when (v) {
        null -> emptyList()
        is Reference<*, *> -> listOfNotNull(v.resolved).filter { _elements.isElement(it) }
        is TypedObject -> referredElements(v.self)
        is Collection<*> -> v.flatMap { referredElements(it) }
        is Map<*, *> -> v.values.flatMap { referredElements(it) }
        is AsmCollection -> v.elements.flatMap { referredElements(it) }
        else -> if (_elements.isElement(v)) listOf(v) else emptyList()
    }

    /** the elements in 'v' (any collection, e.g. from 'toOrderedSet()', and the values of a Map, are contained) */
    private fun structuresIn(v: Any?): List<Any> = _elements.elementsIn(v)

    /** the name a reference holds (List<String>, or a String as a name of one part) */
    private fun referenceParts(ref: Reference<*, *>): List<String> = when (val r = ref.reference) {
        is ReferenceKey -> r.part
        is String -> listOf(r)
        is List<*> -> r.map { it.toString() }
        null -> emptyList()
        else -> listOf(r.toString())
    }

    /** the name a reference holds, as text (an AsmReference as its referenceString) */
    private fun referenceText(ref: Reference<*, *>): String = when (ref) {
        is AsmReference -> ref.referenceString
        else -> referenceParts(ref).joinToString(".")
    }

    // ---- containing elements, for '\$container' ----

    /** the element that contains each element of the sentence (in the ASM, not the scope owner) */
    private val _containerOf = IdentityMap<Any, Any>()

    // root elements of the sentences whose containers have been recorded
    private val _containersRecordedFor = IdentitySet<Any>()

    private fun recordContainersOfSentence(root: Any) {
        if (_containersRecordedFor.add(root)) recordContainers(root)
    }

    /** records the containers of the sentence of 'el' (an element of another sentence, found in a scope), if not yet done */
    private fun recordContainersFor(el: Any) {
        if (_containerOf.containsKey(el) || _containersRecordedFor.contains(el)) return
        foundForElement(el).firstOrNull()?.let { f -> sentenceRootsOf(f.owner) }?.forEach { recordContainersOfSentence(it) }
    }

    /**
     * the root elements of the sentence of scope 's': its root element, or the elements of a root that is not an element
     * (e.g. the List of a goal rule 'unit = decl*'), kept as the owner item of the root scope (see ScopeCreator)
     */
    private fun sentenceRootsOf(s: Scope): List<Any> =
        s.rootScope.ownerItem?.let { _elements.elementsIn(sentenceContext.resolveScopedItem.invoke(it)) } ?: emptyList()

    private fun recordContainers(owner: Any) {
        for (child in _elements.containedElementsOf(owner)) {
            if (child !== owner && !_containerOf.containsKey(child)) {
                _containerOf[child] = owner
                recordContainers(child)
            }
        }
    }

    /** the element that contains 'el' in the ASM, null for a root element */
    private fun containerOf(el: Any): Any? = _containerOf[el]

    private val _ownerOf = IdentityMap<Any, Any?>()

    /**
     * the element that owns the scope 'el' is in (the namespace owner): for an element that is an item of a scope, the element that created that scope;
     * otherwise the nearest containing element (in the ASM) that has a scope. null if there is none.
     */
    private fun ownerOf(el: Any): Any? = when {
        _ownerOf.containsKey(el) -> _ownerOf[el]
        else -> {
            val owner = foundForElement(el).firstOrNull()?.let { ownerElementOf(it.owner) }
                ?: run {
                    var c = _containerOf[el]
                    while (null != c && null == scopeOfAnyElement(c)) c = _containerOf[c]
                    c
                }
            _ownerOf[el] = owner
            owner
        }
    }

    /** the elements for the special values ('\$container', '\$owner', '\$root') of 'el', e.g. in an identifying expression */
    fun specialValuesFor(el: Any): Map<String, Any?> {
        recordContainersFor(el)
        return mapOf(CONTAINER to containerOf(el), OWNER to ownerOf(el), ROOT to rootOf(el))
    }

    /** the root element of the sentence of 'el' */
    private fun rootOf(el: Any): Any? {
        var c = el
        while (true) c = _containerOf[c] ?: break
        return when {
            sentenceContext.scopeForSentence.values.any { elementOf(it.ownerItem) === c } -> c
            else -> foundForElement(el).firstOrNull()?.let { elementOf(it.owner.rootScope.ownerItem) }
        }
    }

    private fun typedOf(el: Any?): TypedObject = when (el) {
        null -> _interpreter.objectGraph.nothing()
        else -> _interpreter.objectGraph.typedAs(el, _elements.typeOf(el))
    }

    /**
     * evaluates an expression of the references on 'self'. The special values are elements:
     * '\$container' is the element that contains 'self' in the ASM ('\$nothing' for the root),
     * '\$owner' is the element that owns the scope 'self' is in, '\$root' is the root element of the sentence of 'self'.
     * '.\$container' and '.\$owner' are also properties of every element.
     */
    /**
     * the resolver works on the referring side: the last property read of an expression gives a reference itself ('&'),
     * not the element it refers to (reading a reference property without '&' gives the element)
     */
    private fun evaluateReferring(evc: EvaluationContext, expr: Expression): TypedObject =
        _interpreter.objectGraph.whileAsking { _interpreter.evaluateExpression(evc, expr.withLastStepAsReference()) }

    /** inside a 'forall' ('forall' = true), '\$previous' is the element before 'self' ('\$nothing' for the first element), EP34 */
    private fun evaluate(expr: Expression?, self: Any, forall: Boolean = false, previous: Any? = null): Any? = when (expr) {
        null -> null
        else -> {
            recordContainersFor(self)
            val special = mapOf(
                CONTAINER to typedOf(containerOf(self)),
                OWNER to typedOf(ownerOf(self)),
                ROOT to typedOf(rootOf(self))
            )
            val evc = EvaluationContext.ofSelf(
                typedOf(self), if (forall) special + (SCOPE_PREVIOUS to typedOf(previous)) else special
            )
            val v = evaluateReferring(evc, expr).self
            when (v) {
                is AsmPrimitive -> v.value
                else -> v
            }
        }
    }

    /** several 'property' lines for the same property, where all but the last have a 'when' condition */
    private fun isConditionalChoice(candidates: List<ReferenceExpression>): Boolean =
        candidates.all { it is ReferenceExpressionProperty }
                && candidates.map { (it as ReferenceExpressionProperty).referringPropertyPath.asString() }.distinct().size == 1
                && candidates.dropLast(1).all { null != (it as ReferenceExpressionProperty).condition }

    private fun conditionHolds(refExpr: ReferenceExpression, self: Any, forall: Boolean = false, previous: Any? = null): Boolean {
        val cond = (refExpr as? ReferenceExpressionProperty)?.condition ?: return true
        return when {
            _elements.isElement(self) -> evaluate(cond, self, forall, previous) == true
            else -> false
        }
    }

    /** for each property, the first of its 'property' lines whose condition holds; other reference expressions unchanged */
    private fun applicable(list: List<ReferenceExpression>, self: Any, forall: Boolean = false, previous: Any? = null): List<ReferenceExpression> {
        val done = mutableSetOf<String>()
        return list.filter { re ->
            when (re) {
                is ReferenceExpressionProperty -> {
                    val key = re.referringPropertyPath.asString()
                    when {
                        done.contains(key) -> false
                        conditionHolds(re, self, forall, previous) -> {
                            done.add(key); true
                        }

                        else -> false
                    }
                }

                else -> true
            }
        }
    }

    private fun handleCollectionReferenceExpression(refExpr: ReferenceExpressionCollectionDefault, sentenceContext: ReferenceExpressionContext, self: Any, type: TypeInstance) {
         val coll = evaluateReferring(EvaluationContext.ofSelf(_interpreter.objectGraph.typedAs(self, type)), refExpr.expression)
        val obj = coll.untyped
        val isCollection = obj is Collection<*> || obj is AsmCollection
        // 'forall' over a single value (not a collection) : the value is the only element
        val elType = when {
            isCollection -> coll.type.typeArguments.getOrNull(0)?.type ?: StdLibDefault.AnyType
            else -> coll.type
        }
        val elements = when (obj) {
            is Unit -> emptyList()
            is Collection<*> -> obj.filter { null != it && it !is Unit && it !is AsmNothing }
            //Deprecated
            is AsmNothing -> emptyList()
            is AsmCollection -> obj.elements.filter { it !is AsmNothing }
            else -> listOf(obj)
        }
        // when 'from \$previous' is used, the elements are resolved only here, their own reference definitions are not used
        val usesPrevious = refExpr.referenceExpressionList.withWhenOptions().any { usesPrevious(it) }
        var previous: Any? = null
        for (el in elements) {
            el!!
            // the type of the element itself, the collection's element type may be a supertype or union of it
            val elActualType = el.actualType(elType)
            val selected = when {
                refExpr.ofType.isEmpty() -> true
                else -> refExpr.ofTypeDefinition.any { elActualType.conformsTo(it.type()) } // else el is filtered out by the 'of-type'
            }
            if (selected && forallConditionHolds(refExpr, el, elActualType)) {
                val elStr = _elements.elementOrNull(el)
                if (usesPrevious && null != elStr && _referencesHandled.add(elStr)) _stateChanges++
                val elContext = ReferenceExpressionContext(sentenceContext.element, sentenceContext.scope, previous)
                val applicableHere = applicable(refExpr.referenceExpressionList.withWhenOptions(), el, true, previous)
                if (null != elStr) {
                    applicableHere.filterIsInstance<ReferenceExpressionPropertyDefault>().forEach { re ->
                        if (_setByContainingRule.getOrPut(elStr) { mutableSetOf() }.add(re.referringPropertyPath.asString())) _stateChanges++
                    }
                }
                for (re in applicableHere) {
                    handleReferenceExpression(re, elContext, el, elActualType)
                }
                previous = elStr
            }
        }
    }

    /** 'forall ... when c { ... }': true if there is no condition or 'c' is true for the element 'el' */
    private fun forallConditionHolds(refExpr: ReferenceExpressionCollectionDefault, el: Any, elType: TypeInstance): Boolean {
        val cond = refExpr.condition ?: return true
        val elStr = _elements.elementOrNull(el)
        return when (elStr) {
            null -> {
                val v = evaluateReferring(EvaluationContext.ofSelf(_interpreter.objectGraph.typedAs(el, elType)), cond).self
                v == true || (v is AsmPrimitive && v.value == true)
            }
            else -> evaluate(cond, elStr) == true
        }
    }

    private fun usesPrevious(re: ReferenceExpression): Boolean = when (re) {
        is ReferenceExpressionProperty -> (re.fromNavigation?.start as? RootExpression)?.name == SCOPE_PREVIOUS
        else -> false
    }

    /** the name each reference was looked up by (the referring value, after any method calls on the property, e.g. 'removeSurrounding') */
    private val _lookedUpNameOf = mutableMapOf<Any, List<String>>()

    /**
     * the referring property of an element, which keeps the reference: a property of an AsmStructure ([asmProperty]),
     * or property [propertyName] of any other object (e.g. a Kotlin object, it holds a kotlinx reference);
     * [index] is the position of the reference in the collection the property holds (RK2), null for a single-valued property
     */
    private class ReferringProperty(val owner: Any, val propertyName: String, val asmProperty: AsmStructureProperty?, val index: Int? = null)

    // --- resolution with association ends (DP75a, DP91a; Part I, Def. Associations) ---

    private class PendingEndLink(val holder: Any, val end: EndOfAssociation, val target: Any, val ref: ResolvableReference<*, *>)

    /** the names resolved at association ends in this resolution, by reference, in the order of the model */
    private val _pendingEndLinks = LinkedHashMap<IdentityKey<Any>, PendingEndLink>()

    private val _hasAssociations: Boolean by lazy { typesDomain.namespace.any { it.association.isNotEmpty() } }
    private val _endCache = mutableMapOf<Pair<QualifiedName, String>, EndOfAssociation?>()

    /** the association end (not owned by the association) that property [propertyName] of [source] is for, or null */
    private fun endOfAssociationOrNull(source: Any, propertyName: String): EndOfAssociation? {
        if (_hasAssociations.not()) return null
        val td = _elements.typeOf(source).resolvedDefinitionOrNull as? StructuredType ?: return null
        val key = Pair(td.qualifiedName, propertyName)
        return if (_endCache.containsKey(key)) _endCache[key] else {
            val e = EndOfAssociation.findOrNull(typesDomain, td, propertyName)?.takeIf { it.isOwnedByAssociation.not() }
            _endCache[key] = e
            e
        }
    }

    /**
     * DP75a: links the opposite ends of the names resolved at association ends, all together, after every target was looked up on the model
     * as it was before (scopes and containment unchanged by these links). A name fails, with an ERROR and nothing linked for it, if its link,
     * counted with the links already there and those of all the names resolved now, would give a single-valued end two different objects
     * (an end holding a name that is not resolved counts as holding it), if it would change an end that the other object's key reads (W16 c;
     * a 'val' end may be linked, DP91a), or if an object would then have two owners or own itself (G1). Links demanded from both sides that agree,
     * or already there, are one link.
     */
    fun linkAssociationEnds() {
        if (_pendingEndLinks.isEmpty()) return
        val am = _accessor as? ObjectGraphAccessorMutatorByReflection ?: return
        val links = _pendingEndLinks.values.toList()
        val failed = LinkedHashMap<IdentityKey<Any>, Pair<LanguageIssueDefinition, String>>()
        fun fail(l: PendingEndLink, definition: LanguageIssueDefinition, message: String) {
            if (failed.containsKey(IdentityKey(l))) return
            failed[IdentityKey(l)] = Pair(definition, message)
        }
        fun nameOf(l: PendingEndLink) = "'${referenceNameOf(l.ref)}' at '${l.end.name}' of '${_elements.typeOf(l.holder).typeName.value}'"

        // single-valued ends: the objects each would hold
        val demanded = LinkedHashMap<Pair<IdentityKey<Any>, EndOfAssociation>, MutableList<Pair<Any, PendingEndLink>>>()
        links.forEach { l ->
            demanded.getOrPut(Pair(IdentityKey(l.holder), l.end)) { mutableListOf() }.add(Pair(l.target, l))
            demanded.getOrPut(Pair(IdentityKey(l.target), l.end.oppositeEnd)) { mutableListOf() }.add(Pair(l.holder, l))
        }
        demanded.forEach { (slot, ds) ->
            val end = slot.second
            if (end.isMany.not()) {
                val obj = slot.first.obj
                val existing = am.objectsAtEnd(obj, end).first
                // a name being resolved now at this end is not a name it holds besides (it is one of the demands)
                val beingResolved = ds.filter { (_, l) -> l.holder === obj && l.end == end }.map { it.second.ref }
                val holdsName = am.unresolvedNamesAtEnd(obj, end).any { n -> beingResolved.none { it === n } }
                val all = mutableListOf<Any>()
                (ds.map { it.first } + existing).forEach { o -> if (all.none { it === o }) all.add(o) }
                if (all.size > 1 || (holdsName && ds.any { d -> existing.none { it === d.first } })) {
                    val names = ds.map { nameOf(it.second) }.distinct()
                    ds.forEach { (_, l) ->
                        fail(
                            l, ReferencesIssues.REF_054_END_CONFLICT,
                            "Reference ${nameOf(l)} not linked: the single-valued end '${end.name}' of '${_elements.typeOf(obj).typeName.value}' would hold more than one object" +
                                    (if (names.size > 1) ", with ${names.filter { it != nameOf(l) }.joinToString()}" else "") +
                                    (if (existing.isNotEmpty() || holdsName) ", besides what it holds already" else "")
                        )
                    }
                }
            }
        }
        // W16 (c): an end read by a key is not changed by the other side (resolving an end's own reference is no change, R1)
        links.forEach { l ->
            val opp = l.end.oppositeEnd
            if (am.isReadByKey(l.target, opp.name) && am.objectsAtEnd(l.target, opp).first.none { it === l.holder }) {
                fail(l, ReferencesIssues.REF_055_END_READ_BY_KEY, "Reference ${nameOf(l)} not linked: it would change '${opp.name}' of '${_elements.typeOf(l.target).typeName.value}', which its key reads")
            }
        }
        // G1: no object gets a second owner or owns itself (computed on the links that pass the tests above)
        val newOwner = IdentityMap<Any, Any>()
        val owning = links.filter { failed.containsKey(IdentityKey(it)).not() && it.end.oppositeEnd.isComposite }
        owning.forEach { l -> newOwner[l.holder] = l.target }
        owning.forEach { l ->
            recordContainersFor(l.holder)
            val c = containerOf(l.holder)
            if (null != c && c !== l.target) {
                fail(l, ReferencesIssues.REF_056_END_OWNERSHIP, "Reference ${nameOf(l)} not linked: '${l.end.oppositeEnd.name}' would own the object, which already has an owner")
            } else {
                val visited = IdentityMap<Any, Unit>()
                var x: Any? = l.target
                while (null != x && null == visited[x]) {
                    if (x === l.holder) {
                        fail(l, ReferencesIssues.REF_056_END_OWNERSHIP, "Reference ${nameOf(l)} not linked: the object would own itself")
                        break
                    }
                    visited[x] = Unit
                    recordContainersFor(x)
                    x = newOwner[x] ?: containerOf(x)
                }
            }
        }
        links.forEach { l ->
            val f = failed[IdentityKey(l)]
            when (f) {
                null -> am.linkOppositeByResolution(l.holder, l.end, l.target)
                else -> {
                    raiseError(l.holder, f.first, f.second)
                    l.ref.resolutionFailed()
                    resolvedReferences.removeAll { it.source === l.holder && it.target === l.target }
                }
            }
        }
        _pendingEndLinks.clear()
    }

    /** [referringProperty] null: the referring property could not be found, the error is already reported, nothing is created (EC5) */
    private fun createReference(source: Any, referringProperty: ReferringProperty?, found: Any?, lookedUpName: List<String>, dependsOnFailed: Boolean = false) {
        if (null == referringProperty) return
        _propertiesChanged++ // a referring property now holds a reference
        val ap = referringProperty.asmProperty
        val index = referringProperty.index
        // the target found, unless the object's reference does not accept it (CN10: an ERROR, the reference is left unresolved)
        val inObject = if (null == ap) referenceInObject(referringProperty, found) else null
        val refersTo = when {
            inObject?.second == false -> null
            null != ap && notOfRecordedType(source, referringProperty, found) -> null
            else -> found
        }
        val ref: ResolvableReference<*, *>? = when {
            null == ap -> inObject?.first
            null == index -> {
                ap.convertToReferenceTo(refersTo as? AsmStructure)
                ap.value as? AsmReference
            }
            else -> {
                ap.convertElementToReferenceTo(index, refersTo as? AsmStructure)
                elementAt(ap.value, index) as? AsmReference
            }
        }
        _lastCreatedReference = ref
        ref?.let {
            _lookedUpNameOf[it] = lookedUpName
            if (null == refersTo) _createdUnresolved.add(Pair(it, dependsOnFailed))
        }
        if (null != refersTo) {
            // DP75a: a name at an association end; its opposite is linked when the resolution ends (linkAssociationEnds)
            if (null != ref) endOfAssociationOrNull(source, referringProperty.propertyName)?.let { end ->
                _pendingEndLinks[IdentityKey<Any>(ref)] = PendingEndLink(source, end, refersTo, ref)
            }
            ref?.let { _resolvedInThisRun.add(identityOfReference(it)) }
            _stateChanges++
            val srcLocation = _locationMap[source]
            val tgtLocation = _locationMap[refersTo]
            resolvedReferences.add(
                ResolvedReference(
                    source = source,
                    sourceLocation = srcLocation,
                    target = refersTo,
                    targetLocation = tgtLocation,
                    referringLocation = _locationMap.getPropertyLocation(source, referringProperty.propertyName)
                )
            )
        }
    }

    /**
     * the reference held by the referring property of an object that is not an AsmStructure (e.g. a Kotlin object): a kotlinx ResolvableReference,
     * its target is set to [refersTo] (if not null). null if the property holds no such reference (e.g. a property declared String holds the name itself)
     */
    private fun referenceInObject(rp: ReferringProperty, refersTo: Any?): Pair<ResolvableReference<*, *>, Boolean>? {
        val typed = _accessor.typedAs(rp.owner, _elements.typeOf(rp.owner))
        val ref = when (val index = rp.index) {
            null -> _accessor.getPropertyAsReference(typed, rp.propertyName).self
            else -> elementAt(_accessor.getPropertyAsReference(typed, rp.propertyName).self, index)
        } as? ResolvableReference<*, *> ?: return null
        if (null != refersTo) {
            // CN10 (as BT2): the object's reference does not take the target (kotlinx accepts() is false, e.g. its type is checked, or setting it throws):
            // an ERROR on this reference, it is marked FAILED (kotlinx: wrong type when resolving = FAILED) and resolution goes on
            val notSet: String? = when {
                ref is ReferenceHolderAsReference && ref.isMutable.not() -> "it is held by a ${ref.holder::class.simpleName}, which can't be changed"
                // kotlinx resolveWith: sets the target if accepted, else marks the reference FAILED (nothing thrown) and gives false
                else -> try {
                    if (ref.resolveWith(refersTo)) null else "the reference does not accept a '${refersTo::class.simpleName}'"
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    "${e::class.simpleName}: ${e.message}"
                }
            }
            if (null != notSet) {
                runCatching { ref.resolutionFailed() }
                _issues.error(
                    _locationMap.getPropertyLocation(rp.owner, rp.propertyName) ?: _locationMap[rp.owner], ReferencesIssues.REF_041_CANNOT_SET_TARGET,
                    "Cannot set the target of the reference in property '${rp.propertyName}' of '${rp.owner::class.simpleName}' to '${refersTo::class.simpleName}': $notSet"
                )
                return Pair(ref, false)
            }
        }
        return Pair(ref, true)
    }

    /**
     * CN4, EP58, CN9: [value] is a reference made from the object it refers to (a [ReferenceToObject] of a Kotlin object,
     * or an AsmReference that a transform made from a structure assigned to a 'ref' property): resolved from the start, nothing to look up
     */
    private fun isReferenceToObject(value: Any?): Boolean = when (value) {
        is ReferenceToObject -> true
        is AsmReferenceSimple -> value.pathFromValue && null != value.resolved
        else -> false
    }

    /** the references this resolver has resolved (by [identityOfReference]): they are not looked up again in the same run, whatever [resolvedReferenceHandling] says */
    private val _resolvedInThisRun = IdentitySet<Any>()

    /**
     * the references this resolver failed to resolve in this run (by [identityOfReference]; the failure is final, i.e. not an on-demand one):
     * they are not looked up again in the same run, so the failure is reported once (e.g. one slot of an object reached by two referring
     * properties, as a property and the property it redefines: SysML ConjugatedPortTyping conjugatedPortDefinition and general)
     */
    private val _failedInThisRun = IdentitySet<Any>()

    /** (element, name) of each reference whose lookup failed (finally) in this run; few, so a list compared by identity of the element */
    private val _failedKeysInThisRun = mutableListOf<Pair<Any, Any>>()

    /** the name a reference holds (a ReferenceKey, or the String or List of Strings it was made from), null if none */
    private fun keyOfReference(ref: Any): Any? = (ref as? Reference<*, *>)?.reference?.let { k -> (k as? ReferenceKey)?.part ?: k }

    /**
     * true if [ref] is an unresolved reference of [self] whose name is that of another reference of [self] that failed (finally) in this run:
     * an unresolved name is reported once per element and name (David 30 Dec 2026)
     */
    private fun failedKeyInThisRun(self: Any, ref: Any?): Boolean {
        if (ref !is Reference<*, *> || ResolutionState.RESOLVED == ref.resolution) return false
        val key = keyOfReference(ref) ?: return false
        val el = unwrapped(self)
        return _failedKeysInThisRun.any { (s, k) -> s === el && k == key }
    }

    private fun unwrapped(o: Any): Any = (o as? TypedObject)?.self ?: o

    /** true if [ref] is a reference whose lookup failed (finally) earlier in this run */
    private fun failedInThisRun(ref: Any?): Boolean = ref is Reference<*, *> && _failedInThisRun.contains(identityOfReference(ref))

    /** the object that is the reference: a [ReferenceHolderAsReference] is made each time its holder is read, so the holder is the reference */
    private fun identityOfReference(ref: Any): Any = (ref as? ReferenceHolderAsReference)?.holder ?: ref

    /**
     * CN8: true if [ref] (the reference held by a referring property of [self]) is resolved and, by [resolvedReferenceHandling], is not looked up again
     */
    private fun skipsResolved(self: Any, ref: Any?): Boolean {
        if (ref !is Reference<*, *> || ResolutionState.RESOLVED != ref.resolution) return false
        val target = ref.resolved ?: return false
        // resolved earlier in this run (e.g. one slot of an object reached by two referring properties): never looked up again,
        // its owner may have changed its key since (e.g. to the target's identity)
        if (_resolvedInThisRun.contains(identityOfReference(ref))) return true
        return when (resolvedReferenceHandling) {
            ResolvedReferenceHandling.RESOLVE_AGAIN -> false
            ResolvedReferenceHandling.SKIP_RESOLVED -> true
            ResolvedReferenceHandling.SKIP_RESOLVED_IN_OBJECTS -> self !is AsmStructure
            ResolvedReferenceHandling.SKIP_IF_TARGET_IN_CONTEXT -> isInContextUnderItsScopePath(target)
        }
    }

    /** the context holds [target] under its scope path */
    private fun isInContextUnderItsScopePath(target: Any): Boolean {
        val path = _elements.scopePathOf(target) ?: return false
        if (path.isEmpty()) return false
        return sentenceContext.findItemListByQualifiedName(path) { true }.any { item ->
            item.item === target || (null != resolveFunction && resolveFunction.invoke(item.item) === target)
        }
    }

    /** CN8: a resolved reference that is not looked up again keeps its target, and is listed in [resolvedReferences] */
    private fun keepResolved(self: Any, type: TypeInstance, refExpr: ReferenceExpressionPropertyDefault, ref: Reference<*, *>, index: Int?) {
        val target = ref.resolved ?: return
        if (null == index && _elements.isElement(self)) _targetOf.getOrPut(self) { mutableMapOf() }[refExpr.referringPropertyPath.asString()] = target
        _stateChanges++ // as for a resolved createReference: a 'from' navigation through this property may now find the target
        val referringProperty = refExpr.referringPropertyPath.propertyFor(self, type, index) ?: return // EC5: already reported
        resolvedReferences.add(
            ResolvedReference(
                source = self,
                sourceLocation = _locationMap[self],
                target = target,
                targetLocation = _locationMap[target],
                referringLocation = _locationMap.getPropertyLocation(self, referringProperty.propertyName)
            )
        )
    }

    /** the element at [index] of a collection value (in iteration order), null if there is none */
    /**
     * DP15 C5 (David 28 Dec 2026): a reference records the type it was made for ('&{ 'a' : T }' records T); resolution accepts only a target
     * below it. True (and an ERROR) if [found] is not; a reference that records no type accepts any target the lookup found.
     */
    private fun notOfRecordedType(source: Any, referringProperty: ReferringProperty, found: Any?): Boolean {
        val ap = referringProperty.asmProperty ?: return false
        val target = found as? AsmStructure ?: return false
        val existing = when (val index = referringProperty.index) {
            null -> ap.value
            else -> elementAt(ap.value, index)
        } as? AsmReferenceSimple ?: return false
        val recorded = existing.targetTypeName ?: return false
        val recordedDef = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(recorded) ?: return false
        val targetDef = typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(target.qualifiedTypeName) ?: return false
        if (targetDef.conformsTo(recordedDef)) return false
        _issues.error(
            _locationMap.getPropertyLocation(source, referringProperty.propertyName) ?: _locationMap[source], ReferencesIssues.REF_049_TARGET_NOT_OF_RECORDED_TYPE,
            "The reference in property '${referringProperty.propertyName}' was made for '${recorded.value}', the element found, '${target.qualifiedTypeName.value}', is not one; it is left unresolved"
        )
        return true
    }

    private fun elementAt(collection: Any?, index: Int): Any? = when (collection) {
        is AsmCollection -> collection.elements.elementAtOrNull(index)
        is Collection<*> -> collection.elementAtOrNull(index)
        else -> null
    }.let { (it as? TypedObject)?.self ?: it }

    /** the type of this element (an element has its own type), or [declaredType] when it can't be found */
    private fun Any.actualType(declaredType: TypeInstance): TypeInstance {
        val value = (this as? TypedObject)?.self ?: this
        return when {
            value is AsmStructure -> typesDomain.findTypeByQualifiedNameOrNull(value.qualifiedTypeName)?.type() ?: declaredType
            _elements.isElement(value) -> _elements.typeOf(value).takeIf { it.resolvedDefinitionOrNull != StdLibDefault.AnyType.resolvedDefinition } ?: declaredType
            else -> declaredType
        }
    }

    private fun TypesDomain.typeOf(self: AsmValue): TypeDefinition =
        typesDomain.findTypeByQualifiedNameOrNull(self.qualifiedTypeName)
            ?: error("Type '${self.qualifiedTypeName}' not found in types domain '${this.name}'")

    /**
     * the referring property at the end of this navigation from [root], or null with an error (EC5: an issue, not an exception)
     * when the navigation reaches no object that holds the property (e.g. a '$nothing' or unset value on the way)
     */
    private fun NavigationExpression.propertyFor(root: Any, type: TypeInstance, index: Int? = null): ReferringProperty? {
        val rootEl = (root as? TypedObject)?.self ?: root
        val notFound = { why: String -> null.also { raiseError(root, ReferencesIssues.REF_020_REFERRING_PROPERTY_NOT_FOUND, "Cannot find the referring property '$this' of '${type.typeName.value}': $why, the reference is not created") } }
        return when {
            rootEl is AsmNothing -> notFound("the element is '\$nothing'")
            this.parts.isEmpty() -> {
                val exp = this.start
                val pn = when (exp) {
                    is RootExpression -> exp.name
                    is PropertyCall -> exp.propertyName
                    else -> return notFound("a referring property path must be a property name or a navigation")
                }
                when {
                    rootEl is AsmStructure -> rootEl.property[PropertyValueName(pn)]?.let { ReferringProperty(rootEl, pn, it, index) } ?: notFound("the element has no property '$pn'")
                    _elements.isElement(rootEl) -> ReferringProperty(rootEl, pn, null, index)
                    else -> notFound("the value is not an element")
                }
            }

            else -> {
                val selfType = type
                val front = NavigationExpressionDefault(this.start, this.parts.dropLast(1))
                val evc = EvaluationContext(null, mapOf(RootExpressionDefault.SELF.name to _interpreter.objectGraph.typedAs(root, selfType)))
                val v = evaluateReferring(evc, front).self
                val lastProp = (this.parts.last() as PropertyCall).propertyName
                when {
                    v is AsmStructure -> v.property[PropertyValueName(lastProp)]?.let { ReferringProperty(v, lastProp, it, index) } ?: notFound("'$front' has no property '$lastProp'")
                    _elements.isElement(v) -> ReferringProperty(v!!, lastProp, null, index)
                    else -> notFound("'$front' is not an element")
                }
            }
        }
    }
}
