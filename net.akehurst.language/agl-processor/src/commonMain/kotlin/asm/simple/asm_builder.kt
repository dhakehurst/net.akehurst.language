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

package net.akehurst.language.asm.builder

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.agl.simple.*
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.*
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.scope.asm.ScopeSimple
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain

@DslMarker
annotation class AsmSimpleBuilderMarker

/**
 * To resolve references, there must be:
 * a) a crossReferenceDomain
 * b) a sentenceContext
 * c) the crossReferenceDomain must define the identity of anything that is referenced
 * d) the crossReferenceDomain must define any referencing property
 */
fun asmSimple(
    typesDomain: TypesDomain = typesDomain("StdLib", false) {},
    defaultNamespace: QualifiedName = StdLibDefault.qualifiedName,
    crossReferenceDomain: CrossReferenceDomain = CrossReferenceDomainDefault(SimpleName("CrossReference")),
    sentenceId: Any? = null,
    sentenceContext: SentenceContext? = null,
    /** need to pass in a context if you want to resolveReferences */
    resolveReferences: Boolean = true,
    failIfIssues: Boolean = true,
    resolvedReferences: MutableList<ResolvedReference> = mutableListOf(),
    init: AsmSimpleBuilder.() -> Unit
): Asm {
    val defNs = typesDomain.findNamespaceOrNull(defaultNamespace) ?: StdLibDefault
    val b = AsmSimpleBuilder(typesDomain, defNs, crossReferenceDomain, sentenceId, sentenceContext, resolveReferences, failIfIssues, resolvedReferences)
    b.init()
    return b.build()
}

@AsmSimpleBuilderMarker
class AsmSimpleBuilder(
    private val _typesDomain: TypesDomain,
    private val _defaultNamespace: TypesNamespace,
    private val _crossReferenceDomain: CrossReferenceDomain,
    private val _sentenceId: Any?,
    private val _context: SentenceContext?,
    private val resolveReferences: Boolean,
    private val failIfIssues: Boolean,
    private val resolvedReferences: MutableList<ResolvedReference>
) {
    private val _sentenceScope = _context?.getOrCreateScopeForSentence(_sentenceId) as ScopeSimple? //TODO
    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _locationMap = LocationMapDefault() //TODO: what to use here
    private val _objectGraph = objectGraphSimpleAsm(_typesDomain, null,_issues,_locationMap)
    private val _interpreter: ExpressionsInterpreterOverTypedObjectCombined = object : ExpressionsInterpreterOverTypedObjectCombined(_objectGraph) {
        // Q4 (David 26 Dec 2026): the asm is built before its references are resolved, an unresolved reference reads as \$nothing with no issue
        override val unresolvedReferenceReadFails: Boolean get() = false
    }
    private val _asm = AsmSimple(_objectGraph)
    private val _scopeMap = mutableMapOf<AsmPath, ScopeSimple>()
    private val _identifyingValueInFor: (QualifiedName, AsmStructure) -> Any? = { inTypeName: QualifiedName, item: AsmStructure ->
        SemanticAnalyserSimple.identifyingValueInFor(_interpreter, _crossReferenceDomain, inTypeName, item)
    }

    fun string(value: String) {
        _asm.addRoot(value)
    }

    /** a root that is $nothing, e.g. the value of an optional with no value */
    fun nothing() {
        _asm.addRoot(AsmNothingSimple)
    }

    fun element(typeName: String, init: AsmElementSimpleBuilder.() -> Unit): AsmStructure {
        val path = AsmPathSimple.ROOT + (_asm.root.size).toString()
        val b = AsmElementSimpleBuilder(_typesDomain, _defaultNamespace, _crossReferenceDomain, _context, _scopeMap, this._asm, _identifyingValueInFor, path, typeName, true, _sentenceScope)
        b.init()
        return b.build()
    }

    fun tuple(init: AsmElementSimpleBuilder.() -> Unit): AsmStructure =
        element(StdLibDefault.TupleType.qualifiedName.value, init)

    fun listOfString(vararg items: String): AsmList {
        val path = AsmPathSimple.ROOT + (_asm.root.size).toString()
        val l = items.asList().map { AsmPrimitiveSimple.stdString(it) }
        val list = AsmListSimple(l)
        _asm.addRoot(list)
        return list
    }

    fun list(init: ListAsmElementSimpleBuilder.() -> Unit): AsmList {
        val path = AsmPathSimple.ROOT + (_asm.root.size).toString()
        val b = ListAsmElementSimpleBuilder(_typesDomain, _defaultNamespace, _crossReferenceDomain, _context, _scopeMap, this._asm, path, _sentenceScope, _identifyingValueInFor)
        b.init()
        val list = b.build()
        _asm.addRoot(list)
        return list
    }

    fun build(): AsmSimple {
        if (resolveReferences && null != _context && null != _sentenceScope) {
            // Build Scope
            val scopeCreator = ScopeCreator(
                _typesDomain,
                _crossReferenceDomain as CrossReferenceDomainDefault,
                _context,
                _sentenceId,
                false, LanguageIssueKind.ERROR,
                { t: QualifiedName, el: Any -> _identifyingValueInFor(t, el as AsmStructure) },
                LocationMapDefault(),
                _issues
            )
            _asm.traverseDepthFirst(scopeCreator)

            // resolve refs
            val resolver = ReferenceResolverSimple(
                _typesDomain,
                _crossReferenceDomain,
                _context,
                _sentenceId,
                { t: QualifiedName, el: Any -> _identifyingValueInFor(t, el as AsmStructure) },
                _context.resolveScopedItem,
                LocationMapDefault(),
                _objectGraph
            )
            _asm.traverseDepthFirst(resolver)
            resolvedReferences.addAll(resolver.resolvedReferences)
        }
        if (failIfIssues && _issues.errors.isNotEmpty()) {
            error("Issues building asm:\n${_issues.all.joinToString(separator = "\n") { "$it" }}")
        } else {
            return _asm
        }
    }
}

@AsmSimpleBuilderMarker
class AsmElementSimpleBuilder(
    private val _typesDomain: TypesDomain,
    private val _defaultNamespace: TypesNamespace,
    private val _crossReferenceDomain: CrossReferenceDomain,
    private val _context: SentenceContext?,
    private val _scopeMap: MutableMap<AsmPath, ScopeSimple>,
    private val _asm: AsmSimple,
    private val _identifyingValueInFor: (inTypeName: QualifiedName, item: AsmStructure) -> Any?,
    _asmPath: AsmPath,
    _typeName: String,
    _isRoot: Boolean,
    _parentScope: ScopeSimple?
) {
    private val _elementQualifiedTypeName: QualifiedName = _typeName.let {
        val qtn = it.asPossiblyQualifiedName
        when (qtn) {
            is QualifiedName -> {
                _typesDomain.findTypeByQualifiedNameOrNull(qtn)?.qualifiedName
                    ?: error("Type not found '${qtn.value}'")
            }

            is SimpleName -> {
                when (qtn) {
                    StdLibDefault.TupleType.name -> StdLibDefault.TupleType.qualifiedName
                    //UnionType.NAME -> UnionType.NAME
                    else -> _typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(qtn)?.qualifiedName
                        ?: _defaultNamespace.qualifiedName.append(SimpleName(_typeName))
                }
            }
        }
    }
    // each element needs its own parsePath: it is used for equality (and indexing) when there is no semantic path
    private val _element = _asm.createStructure(_asmPath.value, _elementQualifiedTypeName).also {
        it.syntaxAnalyserPath = _asmPath
        if (_isRoot) _asm.addRoot(it)
    }
    private val _elementScope by lazy {
        _parentScope?.let {
            if (null != _context && _crossReferenceDomain.isScopeDefinedFor(_typesDomain, _element.qualifiedTypeName)) {
                val refInParent = _identifyingValueInFor(_parentScope.forTypeName, _element) as String?
                    ?: _element.typeName.value
                val newScope = _parentScope.createOrGetChildScope(refInParent, _element.qualifiedTypeName)
                _scopeMap[_asmPath] = newScope
                newScope
            } else {
                _parentScope
            }
        }
    }

    /*
    private fun Expression.createReferenceLocalToScope(scope: Scope<AsmPath>, element: AsmStructure): String? = when (this) {
        is RootExpression -> this.createReferenceLocalToScope(scope, element)
        is NavigationExpression -> this.createReferenceLocalToScope(scope, element)
        else -> error("Subtype of Expression not handled in 'createReferenceLocalToScope'")
    }

    private fun RootExpression.createReferenceLocalToScope(scope: Scope<AsmPath>, element: AsmStructure): String? {
        val elType = _typeModel.findTypeByQualifiedNameOrNull(element.qualifiedTypeName)?.type() ?: StdLibDefault.AnyType
        val v = _interpreter.evaluateExpression(EvaluationContext.ofSelf(element.toTypedObject(elType)), this)
        return when (v.asmValue) {
            is AsmNothing -> null
            is AsmPrimitive -> (v.asmValue as AsmPrimitive).value as String
            else -> TODO()
        }
    }

    private fun NavigationExpression.createReferenceLocalToScope(scope: Scope<AsmPath>, element: AsmStructure): String? {
        val elType = _typeModel.findTypeByQualifiedNameOrNull(element.qualifiedTypeName)?.type() ?: StdLibDefault.AnyType
        val res = _interpreter.evaluateExpression(EvaluationContext.ofSelf(element.toTypedObject(elType)), this)
        return when (res.asmValue) {
            is AsmNothing -> null
            is AsmPrimitive -> (res.asmValue as AsmPrimitive).value as String
            else -> error("Evaluation of navigation '$this' on '$element' should result in a String, but it does not!")
        }
    }
    */

    private fun _property(name: String, value: Any) {
        _element.setProperty(PropertyValueName(name), value)
    }

    fun propertyUnnamedString(value: String?) = this.propertyString(Grammar2TransformRuleSet.UNNAMED_PRIMITIVE_PROPERTY_NAME.value, value)
    fun propertyBoolean(name: String, value: Boolean?) = this._property(name, value?.let { AsmPrimitiveSimple.stdBoolean(it) } ?: Unit)
    fun propertyInteger(name: String, value: Long?) = this._property(name, value?.let { AsmPrimitiveSimple.stdInteger(it) } ?: Unit)
    fun propertyReal(name: String, value: Double?) = this._property(name, value?.let { AsmPrimitiveSimple.stdReal(it) } ?: Unit)
    fun propertyString(name: String, value: String?) = this._property(name, value?.let { AsmPrimitiveSimple.stdString(it) } ?: Unit)
    fun propertyNothing(name: String) = this._property(name, Unit)
    fun propertyUnnamedElement(typeName: String, init: AsmElementSimpleBuilder.() -> Unit): AsmStructure =
        propertyElementExplicitType(Grammar2TransformRuleSet.UNNAMED_PRIMITIVE_PROPERTY_NAME.value, typeName, init)

    fun propertyTuple(name: String, tupleTypeId: Int? = null, init: AsmElementSimpleBuilder.() -> Unit): AsmStructure {
        val ns = _typesDomain.findNamespaceOrNull(_elementQualifiedTypeName.front) ?: error("No namespace '${_elementQualifiedTypeName.front.value}'")
        val tt = tupleTypeId?.let {
            ns.findOwnedTupleTypeByIdOrNull(tupleTypeId)
        } ?: ns.createTupleType()
        return propertyElementExplicitType(name, tt.qualifiedName.value, init)
    }

    fun propertyElement(name: String, init: AsmElementSimpleBuilder.() -> Unit): AsmStructure = propertyElementExplicitType(name, name, init)
    fun propertyElementExplicitType(name: String, typeName: String, init: AsmElementSimpleBuilder.() -> Unit): AsmStructure {
        val newPath = _element.syntaxAnalyserPath!!.plus(name)
        val ns = _typesDomain.findNamespaceOrNull(_elementQualifiedTypeName.front)
            ?: _defaultNamespace
        val b = AsmElementSimpleBuilder(_typesDomain, ns, _crossReferenceDomain, _context, _scopeMap, this._asm, _identifyingValueInFor, newPath, typeName, false, _elementScope)
        b.init()
        val el = b.build()
        this._element.setProperty(PropertyValueName(name), el)
        return el
    }

    fun propertyUnnamedListOfString(list: List<String>) = this.propertyListOfString(Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value, list)
    fun propertyListOfString(name: String, list: List<String>) = this._property(name, AsmListSimple(list.map { AsmPrimitiveSimple.stdString(it) }))
    fun propertyUnnamedListOfElement(init: ListAsmElementSimpleBuilder.() -> Unit) =
        this.propertyListOfElement(Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value, init)

    fun propertyListOfElement(name: String, init: ListAsmElementSimpleBuilder.() -> Unit): AsmList {
        val newPath = _element.syntaxAnalyserPath!! + name
        val ns = _typesDomain.findNamespaceOrNull(_elementQualifiedTypeName.front)
            ?: _defaultNamespace
        val b = ListAsmElementSimpleBuilder(_typesDomain, ns, _crossReferenceDomain, _context, _scopeMap, this._asm, newPath, _elementScope, _identifyingValueInFor)
        b.init()
        val list = b.build()
        this._element.setProperty(PropertyValueName(name), list)
        return list
    }

    /** a Set of elements, for a property whose type is a Set (the elements in the order given, each once) */
    fun propertySetOfElement(name: String, init: ListAsmElementSimpleBuilder.() -> Unit): Set<Any> {
        val list = this.propertyListOfElement(name, init)
        val set: Set<Any> = list.elements.toCollection(LinkedHashSet<Any>())
        this._element.setProperty(PropertyValueName(name), set)
        return set
    }

    /** a separated list: the values given in [init] are the items and separators alternating, item first, e.g. item, separator, item */
    fun propertyListSeparatedOfElement(name: String, init: ListAsmElementSimpleBuilder.() -> Unit): AsmListSeparated {
        val list = this.propertyListOfElement(name, init)
        val sl = AsmListSeparatedSimple(list.elements.toSeparatedList())
        this._element.setProperty(PropertyValueName(name), sl)
        return sl
    }

    /** a reference to the element with the given name, the whole String is one name (it is not split on '.') */
    fun reference(name: String, elementReference: String) {
        val ref = AsmReferenceSimple(elementReference, null)
        _element.setProperty(PropertyValueName(name), ref)
    }

    /** a reference to the element with the given qualified name, e.g. listOf("pkg1", "Cls1") */
    fun reference(name: String, elementQualifiedName: List<String>) {
        val ref = AsmReferenceSimple(ReferenceKey(elementQualifiedName), null)
        _element.setProperty(PropertyValueName(name), ref)
    }

    /** I12, N2: a reference with the given locator, e.g. 'scope:/pkg1/Cls1' for a reference generated by a transform (absolute) */
    fun referenceByLocator(name: String, locator: String) {
        val ref = AsmReferenceSimple.fromLocator(net.akehurst.language.asm.api.ReferenceLocator.parse(locator).getOrThrow())
        _element.setProperty(PropertyValueName(name), ref)
    }

    /** a list of references to objects of type [targetQualifiedTypeName] with the given locators, e.g. an opposite end set by an association's two-way write */
    fun listOfReferencesByLocator(name: String, targetQualifiedTypeName: String, vararg locators: String) {
        val refs = locators.map {
            AsmReferenceSimple.fromLocator(net.akehurst.language.asm.api.ReferenceLocator.parse(it).getOrThrow())
                .also { r -> r.targetTypeName = net.akehurst.language.base.api.QualifiedName(targetQualifiedTypeName) }
        }
        _element.setProperty(PropertyValueName(name), AsmListSimple(refs))
    }

    fun build(): AsmStructure {
        return _element
    }
}

@AsmSimpleBuilderMarker
class ListAsmElementSimpleBuilder(
    private val _typesDomain: TypesDomain,
    private val _defaultNamespace: TypesNamespace,
    private val _crossReferenceDomain: CrossReferenceDomain,
    private val _context: SentenceContext?,
    private val _scopeMap: MutableMap<AsmPath, ScopeSimple>,
    private val _asm: AsmSimple,
    private val _asmPath: AsmPath,
    private val _parentScope: ScopeSimple?,
    private val _identifyingValueInFor: (inTypeName: QualifiedName, item: AsmStructure) -> Any?,
) {

    private val _list = mutableListOf<AsmValue>()

    fun string(value: String) {
        _list.add(AsmPrimitiveSimple.stdString(value))
    }

    /** the item $nothing, e.g. a separator of a separated list that is an optional with no value */
    fun nothing() {
        _list.add(AsmNothingSimple)
    }

    fun list(init: ListAsmElementSimpleBuilder.() -> Unit) {
        val newPath = _asmPath + (_list.size).toString()
        val b = ListAsmElementSimpleBuilder(_typesDomain, _defaultNamespace, _crossReferenceDomain, _context, _scopeMap, _asm, newPath, _parentScope, _identifyingValueInFor)
        b.init()
        val list = b.build()
        _list.add(list)
    }

    fun element(typeName: String, init: AsmElementSimpleBuilder.() -> Unit): AsmStructure {
        val newPath = _asmPath + (_list.size).toString()
        val b = AsmElementSimpleBuilder(_typesDomain, _defaultNamespace, _crossReferenceDomain, _context, _scopeMap, this._asm, _identifyingValueInFor, newPath, typeName, false, _parentScope)
        b.init()
        val el = b.build()
        _list.add(el)
        return el
    }

    fun tuple(init: AsmElementSimpleBuilder.() -> Unit): AsmStructure {
        val tt = StdLibDefault.TupleType
        return element(tt.qualifiedName.value, init)
    }

    fun build(): AsmList {
        return AsmListSimple(this._list)
    }
}