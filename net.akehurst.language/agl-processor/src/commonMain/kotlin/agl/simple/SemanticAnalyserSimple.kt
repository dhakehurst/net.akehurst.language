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

import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.key
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.api.processor.ResolvedReferenceHandling
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.processor.SemanticTag
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.isStdString
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.*
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutatorCommon
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.objectgraph.api.withTypeCache
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.reference.api.GlobalIdentifiable
import net.akehurst.language.reference.api.Identifiable
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.reference.asm.CrossReferenceLookup
import net.akehurst.language.reference.asm.ObjectIdentities
import net.akehurst.language.reference.asm.ObjectIdentity
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault

class SemanticAnalyserSimple(
    val typesDomain: TypesDomain,
    val crossReferenceDomain: CrossReferenceDomain,
    /** how the objects are accessed; null for the default, AsmStructures only (D9) */
    val mappingPolicy: ObjectMappingPolicy? = null
) : SemanticAnalyser<Asm, SentenceContext> {

    companion object {

        /**
         * The identifying expression for an element of type 'typeQualifiedName' in the scope created by an element of type 'scopeForTypeQualifiedName',
         * found by type conformance (see CrossReferenceDomain.identifyingExpressionFor).
         * null if none, or if ambiguous (then onAmbiguous is called).
         */
        fun identifyingExpressionFor(
            typesDomain: TypesDomain,
            crossReferenceDomain: CrossReferenceDomain,
            scopeForTypeQualifiedName: QualifiedName,
            typeQualifiedName: QualifiedName,
            onAmbiguous: ((message: String) -> Unit)? = null
        ): Expression? {
            val match = crossReferenceDomain.identifyingExpressionFor(typesDomain, scopeForTypeQualifiedName, typeQualifiedName)
            return when {
                match.isAmbiguous -> {
                    val alts = match.candidates.joinToString(separator = ", ") { "'identify ${it.typeDefinition.key.asString(".")} by ${it.identifiedBy.asString()}'" }
                    onAmbiguous?.invoke("Ambiguous identification of type '${typeQualifiedName.value}' in scope for '${scopeForTypeQualifiedName.value}', candidates: $alts")
                    null
                }

                else -> match.singleOrNull?.identifiedBy
            }
        }

        /**
         * value of the identifying expression for 'self' in the scope created by an element of type 'inScopeForTypeQualifiedName',
         * declarations are found by type conformance
         */
        fun identifyingValueInFor(
            interpreter: ExpressionsInterpreterOverTypedObjectCombined,
            crossReferenceDomain: CrossReferenceDomain,
            inScopeForTypeQualifiedName: QualifiedName,
            self: Any,
            specialValuesFor: (Any) -> Map<String, Any?> = NO_SPECIAL_VALUES,
            onAmbiguous: ((message: String) -> Unit)? = null
        ): Any? {
            return identifyingValuesInFor(interpreter, crossReferenceDomain, inScopeForTypeQualifiedName, self, specialValuesFor, onAmbiguous).firstOrNull()
        }

        /** no special values ('\$owner', '\$container', '\$root') for an identifying expression */
        val NO_SPECIAL_VALUES: (Any) -> Map<String, Any?> = { emptyMap() }

        /** the type of element [self]: an AsmStructure's type is the one its qualifiedTypeName names, any other object's the one [objectGraph] gives (Any if none) */
        internal fun typeOfElement(typesDomain: TypesDomain, objectGraph: ObjectGraphAccessorMutatorCommon, self: Any): TypeInstance = when (self) {
            is AsmStructure -> typesDomain.findTypeByQualifiedNameOrNull(self.qualifiedTypeName)?.type() ?: StdLibDefault.AnyType
            else -> objectGraph.typeFor(self, StdLibDefault.AnyType)
        }

        /** the qualified name of the type of element [self] (see [typeOfElement]) */
        internal fun typeNameOfElement(typesDomain: TypesDomain, objectGraph: ObjectGraphAccessorMutatorCommon, self: Any): QualifiedName = when (self) {
            is AsmStructure -> self.qualifiedTypeName
            else -> typeOfElement(typesDomain, objectGraph, self).resolvedDefinition.qualifiedName
        }

        /**
         * the identifying expressions ('identify T by a | b') for an element of type 'typeQualifiedName' in the scope created by an element of type 'scopeForTypeQualifiedName',
         * empty if none or ambiguous
         */
        fun identifyingAlternativesFor(
            typesDomain: TypesDomain,
            crossReferenceDomain: CrossReferenceDomain,
            scopeForTypeQualifiedName: QualifiedName,
            typeQualifiedName: QualifiedName,
            onAmbiguous: ((message: String) -> Unit)? = null
        ): List<Expression> {
            val exp = identifyingExpressionFor(typesDomain, crossReferenceDomain, scopeForTypeQualifiedName, typeQualifiedName, onAmbiguous)
            return when (exp) {
                null -> emptyList()
                else -> crossReferenceDomain.identifyingExpressionFor(typesDomain, scopeForTypeQualifiedName, typeQualifiedName).singleOrNull?.identifiedByAlternatives ?: listOf(exp)
            }
        }

        /**
         * the values of all identifying expressions ('identify T by a | b') of 'self' that have one, in order, without repeats.
         * The first is the element's name, the others are further names for it.
         * 'specialValuesFor' gives the elements for the special values ('\$owner', '\$container', '\$root') of 'self'.
         */
        fun identifyingValuesInFor(
            interpreter: ExpressionsInterpreterOverTypedObjectCombined,
            crossReferenceDomain: CrossReferenceDomain,
            inScopeForTypeQualifiedName: QualifiedName,
            self: Any,
            specialValuesFor: (Any) -> Map<String, Any?> = NO_SPECIAL_VALUES,
            onAmbiguous: ((message: String) -> Unit)? = null
        ): List<Any> {
            val exps = identifyingAlternativesFor(interpreter.typesDomain, crossReferenceDomain, inScopeForTypeQualifiedName, typeNameOfElement(interpreter.typesDomain, interpreter.objectGraph, self), onAmbiguous)
            return when {
                exps.size > 1 -> exps.mapNotNull { exp ->
                    // an alternative is often absent (e.g. no short name): no warnings (e.g. navigating $nothing) for an alternative that has no value
                    interpreter.objectGraph.issues.dropIssuesRaisedIf(LanguageIssueKind.WARNING, { identifyingValueOf(interpreter, exp, self, specialValuesFor) }) { it == null }
                }.distinct()

                else -> exps.mapNotNull { identifyingValueOf(interpreter, it, self, specialValuesFor) }.distinct()
            }
        }

        /**
         * the value of the 'identify' declaration 'identifiable' for 'self': the value of its first alternative ('identify T by a | b') that has one,
         * a String or a List of String; null if none has a value.
         * Used for an element whose scope is not known yet (e.g. created by a transform), so there are no special values.
         */
        fun identifyingValueOfIdentifiable(interpreter: ExpressionsInterpreterOverTypedObjectCombined, identifiable: Identifiable, self: Any): Any? {
            val exps = identifiable.identifiedByAlternatives
            return when {
                exps.size > 1 -> exps.firstNotNullOfOrNull { exp ->
                    interpreter.objectGraph.issues.dropIssuesRaisedIf(LanguageIssueKind.WARNING, { identifyingValueOf(interpreter, exp, self, NO_SPECIAL_VALUES) }) { it == null }
                }

                else -> exps.firstNotNullOfOrNull { identifyingValueOf(interpreter, it, self, NO_SPECIAL_VALUES) }
            }
        }

        /**
         * 'globally-identify T by e' (GI3, GI5): the global identity that [gid] gives for [self], a non-empty List<String>;
         * null when it has no value (also when the evaluation fails, its message is the failure).
         */
        fun globalIdentityOf(interpreter: ExpressionsInterpreterOverTypedObjectCombined, gid: GlobalIdentifiable, self: AsmStructure): Result<List<String>?> =
            runCatching { identifyingValueOf(interpreter, gid.identifiedBy, self, NO_SPECIAL_VALUES) }
                .mapCatching { v -> (v as? List<*>)?.takeIf { it.isNotEmpty() }?.map { it as String } }

        /** as [globalIdentityOf], for any object (e.g. a Kotlin object, ID2) */
        fun globalIdentityOfObject(interpreter: ExpressionsInterpreterOverTypedObjectCombined, gid: GlobalIdentifiable, self: TypedObject): Result<List<String>?> =
            runCatching { identifyingValueFrom(interpreter.evaluateExpression(EvaluationContext.ofSelf(self), gid.identifiedBy).self) }
                .mapCatching { v -> (v as? List<*>)?.takeIf { it.isNotEmpty() }?.map { it as String } }

        /**
         * 'identify T by e in-scope p': the name path that 'p' gives for 'self' (a String is a path of one name),
         * null if the identify line for 'self' in a scope for type 'inScopeForTypeQualifiedName' has no 'in-scope' or 'p' gives no name path
         */
        fun inScopePathFor(
            interpreter: ExpressionsInterpreterOverTypedObjectCombined,
            crossReferenceDomain: CrossReferenceDomain,
            inScopeForTypeQualifiedName: QualifiedName,
            self: Any,
            specialValuesFor: (Any) -> Map<String, Any?> = NO_SPECIAL_VALUES
        ): List<String>? {
            val exp = crossReferenceDomain.identifyingExpressionFor(interpreter.typesDomain, inScopeForTypeQualifiedName, typeNameOfElement(interpreter.typesDomain, interpreter.objectGraph, self)).singleOrNull?.inScope ?: return null
            return when (val v = identifyingValueOf(interpreter, exp, self, specialValuesFor)) {
                is String -> listOf(v)
                is List<*> -> v.map { it as String }
                else -> null
            }
        }

        private fun identifyingValueOf(
            interpreter: ExpressionsInterpreterOverTypedObjectCombined,
            exp: Expression?,
            self: Any,
            specialValuesFor: (Any) -> Map<String, Any?>
        ): Any? = when (exp) {
            null -> null
            else -> {
                val elType = typeOfElement(interpreter.typesDomain, interpreter.objectGraph, self)
                val specials = specialValuesFor(self).mapValues { (_, el) ->
                    when (el) {
                        null -> interpreter.objectGraph.nothing()
                        else -> interpreter.objectGraph.typedAs(el, typeOfElement(interpreter.typesDomain, interpreter.objectGraph, el))
                    }
                }
                val value = interpreter.evaluateExpression(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, elType), specials), exp).self
                identifyingValueFrom(value)
            }
        }

        /** a String, a List of String or a ReferenceKey (e.g. the key of a reference, 'p.&r.reference') as an identifying value, else null */
        private fun identifyingValueFrom(value: Any?): Any? {
            fun str(v: Any?): String? = when {
                v is String -> v
                v is TypedObject -> str(v.self)
                v is AsmPrimitive && v.isStdString -> v.value as String
                v is AsmAny && v.value is String -> v.value as String
                else -> null
            }
            // RQ10, RP6: a ReferenceKey (e.g. 'p.&r.reference') is its name parts
            val key = (if (value is TypedObject) value.self else value) as? ReferenceKey
            val list = when {
                null != key -> key.part
                else -> when (value) {
                    is AsmCollection -> value.elements.toList()
                    is Collection<*> -> value.toList()
                    else -> null
                }
            }
            return when (list) {
                null -> str(value)
                else -> list.map { str(it) ?: return null }
            }
        }

         fun identifyingValueInFor(interpreter: ExpressionsInterpreterOverTypedObjectCombined, crossReferenceDomain: CrossReferenceDomain, inScopeForTypeName: SimpleName, self: Any): Any? {
            return when {
                //crossReferenceModel.isScopeDefinedForName(self.qualifiedTypeName).not() -> null
                else -> {
                    val exp = crossReferenceDomain.identifyingExpressionForName(inScopeForTypeName, typeNameOfElement(interpreter.typesDomain, interpreter.objectGraph, self))
                    when (exp) {
                        null -> null
                        else -> {
                            val elType = typeOfElement(interpreter.typesDomain, interpreter.objectGraph, self)
                            val value = interpreter.evaluateExpression(EvaluationContext.ofSelf(interpreter.objectGraph.typedAs(self, elType)), exp).self
                            identifyingValueFrom(value)
                        }
                    }
                }
            }
        }
    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private var _resolvedReferences = mutableListOf<ResolvedReference>()
    private lateinit var _locationMap: LocationMap
    /** element -> names it is declared with (added to a scope under) */
    private val _declared = mutableListOf<Pair<Any, String>>()
    /** type qualified name -> qualified names of the types it conforms to (itself first) */
    private val _conformingTypeNames = mutableMapOf<QualifiedName, List<String>>()

    private val _accessor by lazy {
        ObjectGraphAccessorMutatorByReflection(typesDomain, _issues, _locationMap, mappingPolicy ?: ObjectMappingPolicy.asmSimple(typesDomain, null, _locationMap))
    }
    private val _interpreter by lazy {
        object : ExpressionsInterpreterOverTypedObjectCombined(_accessor) {
            // Q4 (David 26 Dec 2026): references are being resolved, an unresolved reference reads as \$nothing with no issue
            // (one that is still unresolved at the end is reported by the resolution)
            override val unresolvedReferenceReadFails: Boolean get() = false
        }
    }

    /** true once the identities of this step were computed at its end (rule 10 (ii)) */
    private var _identitiesAtEndDone = false

    /**
     * identity design v5.1 rules 2, 3, 6 (Part I 'Keys', rule 10 (ii)): computes the identity of every structure of the sentence and keeps it with it.
     * At [ObjectIdentities.Moment.CONSTRUCTION] an identity that reads a reference or holds an object with an identity waits; at
     * [ObjectIdentities.Moment.END_OF_STEP] those (and any not computed) are computed, held objects and uniqueness parents first;
     * identities that hold each other in a circle give those objects no identity (ERROR REF-048).
     */
    private fun computeIdentities(asm: Asm, moment: ObjectIdentities.Moment) {
        val owner = IdentityMap<Any, Any>()
        val elements = mutableListOf<AsmStructureSimple>()
        val visited = IdentitySet<Any>()
        fun walk(v: Any?, o: Any?) {
            when (v) {
                is AsmReference -> Unit
                is AsmStructureSimple -> if (visited.add(v)) {
                    if (null != o) owner[v] = o
                    elements.add(v)
                    v.property.values.filterNot { it.isReference }.forEach { walk(it.value, v) }
                }
                is AsmCollection -> v.elements.forEach { walk(it, o) }
                is Collection<*> -> v.forEach { walk(it, o) }
                is Map<*, *> -> v.values.forEach { walk(it, o) }
                else -> Unit
            }
        }
        asm.root.forEach { walk(it, null) }
        if (elements.isEmpty()) return
        val lookup = CrossReferenceLookup(crossReferenceDomain, typesDomain)
        val identities = ObjectIdentities(
            lookup.identityDefinitions, _accessor.withIssues(IssueHolder(LanguageProcessorPhase.ALL)),
            ownerOf = { owner[it] },
            hasDeclaredScope = { lookup.isScopeDefinedFor(it.qualifiedName) },
            keep = true
        )
        when (moment) {
            ObjectIdentities.Moment.CONSTRUCTION -> {
                _identitiesAtEndDone = false
                elements.forEach { it.objectIdentity = null }
                elements.forEach { identities.identityOf(it, moment) }
            }

            ObjectIdentities.Moment.END_OF_STEP -> {
                _identitiesAtEndDone = true
                // all made pending first (value-lookup recheck L2), so no identity computed now reads an old value; identities known at construction
                // give the same value again (an implementation may skip those whose inputs did not change, TODO: timing on large models)
                elements.forEach { it.objectIdentity = null }
                elements.forEach { identities.identityOf(it, moment) }
                identities.objectsInCircles.forEach { o ->
                    _issues.error(
                        _locationMap[o], ReferencesIssues.REF_048_IDENTITY_CYCLE,
                        "The identity of this '${(o as? AsmStructure)?.qualifiedTypeName?.value ?: o::class.simpleName}' holds, through other identities, the object itself, so it has no identity"
                    )
                }
            }
        }
    }

    /** the elements for the special values ('\$owner', '\$container', '\$root') in identifying expressions, set by the phase that is running (scope creation or reference resolution) */
    private var _specialValuesFor: (Any) -> Map<String, Any?> = NO_SPECIAL_VALUES

    override fun clear() {
        _resolvedReferences.clear()
        _issues.clear()
        _declared.clear()
    }

    override  fun analyse(
        sentenceIdentity: Any?,
        asm: Asm,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        val context = options.sentenceContext
        this._locationMap = locationMap ?: LocationMapDefault()
        // identity design v5.1 (Part I 'Keys'): identities known when the objects are built, before the scopes and references
        computeIdentities(asm, ObjectIdentities.Moment.CONSTRUCTION)
        when {
            null == context -> _issues.info(null, ReferencesIssues.REF_026_NO_CONTEXT, "No context provided, references not built, checked or resolved, switch off semanticAnalysis or provide a context.")
            else -> {
                buildScope(options, sentenceIdentity, asm, context)
                checkAndResolveReferences(options, sentenceIdentity, asm, _locationMap, context)
            }
        }
        // rule 10 (ii) (so far without the index): identities that wait for resolution or for held objects (only if no resolution ran)
        if (_identitiesAtEndDone.not()) computeIdentities(asm, ObjectIdentities.Moment.END_OF_STEP)
        checkObjectsOutsideTheDomain(asm)
        return SemanticAnalysisResultDefault(_resolvedReferences, _issues, semanticTags(asm))
    }

    /**
     * End of the step (DP85a, DP87a; Part I, Def. Domains): an object that the sentence's objects hold by a reference made from the object itself
     * (no written name, e.g. set by a transform), or by a link, must be in the domain: contained, through owning properties, in a root.
     * Otherwise it is an ERROR naming both. (A name resolved by the references finds only objects in the domain.)
     */
    private fun checkObjectsOutsideTheDomain(asm: Asm) {
        val contained = IdentitySet<Any>()
        val order = mutableListOf<AsmStructure>()
        fun contain(v: Any?) {
            when (v) {
                is AsmReference -> Unit
                is AsmStructure -> if (contained.add(v)) {
                    order.add(v)
                    v.property.values.filterNot { it.isReference }.forEach { contain(it.value) }
                }
                is AsmList -> v.elements.forEach { contain(it) }
                is AsmCollection -> v.elements.forEach { contain(it) }
                is Collection<*> -> v.forEach { contain(it) }
                is Map<*, *> -> v.values.forEach { contain(it) }
                is AsmValue -> Unit
                else -> Unit
            }
        }
        asm.root.forEach { contain(it) }
        fun held(v: Any?, holder: AsmStructure, property: String) {
            when (v) {
                is AsmReference -> {
                    val t = v.value
                    if (null != t && v.reference.part.isEmpty() && contained.contains(t).not()) {
                        _issues.error(
                            _locationMap[holder], ReferencesIssues.REF_057_HELD_OUTSIDE_DOMAIN,
                            "'$property' of '${holder.typeName.value}' refers to a '${t.typeName.value}' that is not contained in the sentence's objects (it has no owner)"
                        )
                    }
                }
                is AsmStructure -> Unit
                is AsmList -> v.elements.forEach { held(it, holder, property) }
                is AsmCollection -> v.elements.forEach { held(it, holder, property) }
                is Collection<*> -> v.forEach { held(it, holder, property) }
                is Map<*, *> -> v.entries.forEach { held(it.key, holder, property); held(it.value, holder, property) }
                else -> Unit
            }
        }
        order.forEach { s -> s.property.values.forEach { p -> held(p.value, s, p.name.value) } }
    }

    /**
     * The semantic tags of the sentence (for styling):
     * 'type T' on every element (T = its type and each type it conforms to),
     * 'identify T' on the identifier that declares an element, 'refers-to T' on the identifier of each resolved reference (T from the target).
     * An identifier gets tags only where the syntax analyser recorded the location of the property that holds it.
     */
    private fun semanticTags(asm: Asm): List<SemanticTag> {
        val result = mutableListOf<SemanticTag>()
        val visited = mutableSetOf<AsmStructure>()
        fun walk(v: Any?) {
            when (v) {
                is AsmStructure -> if (visited.add(v)) {
                    _locationMap[v]?.let { loc -> result.add(SemanticTag(loc, conformingTypeNames(v.qualifiedTypeName).map { SemanticTag.tag(SemanticTag.KIND_TYPE, it) })) }
                    v.children.forEach { walk(it) }
                }

                is AsmCollection -> v.elements.forEach { walk(it) }
                is Collection<*> -> v.forEach { walk(it) }
                is Map<*, *> -> v.values.forEach { walk(it) }
                else -> Unit
            }
        }
        asm.root.forEach { walk(it) }
        _declared.distinct().forEach { (el, name) ->
            identifierLocation(el, name)?.let { loc ->
                result.add(SemanticTag(loc, conformingTypeNames(typeNameOfElement(typesDomain, _accessor, el)).map { SemanticTag.tag(SemanticTag.KIND_IDENTIFY, it) }))
            }
        }
        _resolvedReferences.forEach { ref ->
            val loc = ref.referringLocation
            val target = ref.target
            if (null != loc && null != target && (target is AsmStructure || target !is AsmValue)) {
                result.add(SemanticTag(loc, conformingTypeNames(typeNameOfElement(typesDomain, _accessor, target)).map { SemanticTag.tag(SemanticTag.KIND_REFERS_TO, it) }))
            }
        }
        return result
    }

    /** location of the property of 'el' whose value is 'name' (or a list whose last part is 'name') */
    private fun identifierLocation(el: Any, name: String): InputLocation? =
        (el as? AsmStructure)?.propertyOrdered?.firstNotNullOfOrNull { prop ->
            val pv = prop.value
            val holdsName = pv == name || (pv is List<*> && pv.lastOrNull() == name)
            if (holdsName) _locationMap.getPropertyLocation(el, prop.name.value) else null
        }

    private fun conformingTypeNames(typeName: QualifiedName): List<String> = _conformingTypeNames.getOrPut(typeName) {
        val def = typesDomain.findTypeByQualifiedNameOrNull(typeName)
        when (def) {
            null -> listOf(typeName.value)
            else -> listOf(typeName.value) + typesDomain.allDefinitions
                .filter { it != def && def.conformsTo(it) && it != StdLibDefault.AnyType.resolvedDefinition }
                .map { it.qualifiedName.value }
        }
    }

    private  fun checkAndResolveReferences(options: SemanticAnalysisOptions<SentenceContext>, sentenceIdentity: Any?, asm: Asm, locationMap: LocationMap, context: SentenceContext) {
        when {
            options.checkReferences.not() -> _issues.info(null, ReferencesIssues.REF_027_STEP_SWITCHED_OFF, "Semantic Analysis option 'checkReferences' is off, references not checked.")
            crossReferenceDomain.isEmpty -> _issues.info(null, ReferencesIssues.REF_028_NO_REFERENCES_DEFINITION, "The language has no references definition (CrossReferenceDomain is empty), so no references are checked or resolved.")
            else -> {
                val resolve = if (options.resolveReferences) {
                    true
                } else {
                    _issues.info(null, ReferencesIssues.REF_027_STEP_SWITCHED_OFF, "Semantic Analysis option 'resolveReferences' is off, references checked but not resolved.")
                    false
                }
                this.walkReferences(sentenceIdentity, asm, _locationMap, context, resolve, options.resolvedReferenceHandling)
            }
        }
    }

    private  fun walkReferences(
        sentenceId: Any?, asm: Asm, locationMap: LocationMap, context: SentenceContext, resolve: Boolean,
        resolvedReferenceHandling: ResolvedReferenceHandling = ResolvedReferenceHandling.RESOLVE_AGAIN
    ) {
        val resFunc: ((ref: Any) -> Any?)? = if (resolve) {
            { ref -> context.resolveScopedItem.invoke(ref) }
        } else {
            null
        }
        val sentenceScope = context.getScopeForSentenceOrNull(sentenceId)
        if(null!=sentenceScope) {
            val resolver = ReferenceResolverSimple(
                typesDomain,
                crossReferenceDomain,
                context,
                sentenceId,
                { scopeType: QualifiedName, el: Any -> identifyingValueInFor(scopeType, el) },
                resFunc,
                locationMap, _accessor,
                { el -> globalIdentityForLookup(el) },
                resolvedReferenceHandling
            )
            _specialValuesFor = resolver::specialValuesFor
            // the types do not change while the references are resolved, so lookups on types are cached (the identifying and import expressions are evaluated very often)
            _accessor.withTypeCache { resolver.walk(asm.root) }
            // DP75a: the opposite ends of the names resolved at association ends are linked together, after every lookup
            _accessor.withTypeCache { resolver.linkAssociationEnds() }
            // rule 10 (ii): identities that read references, or hold objects, are computed once the references are resolved and linked
            _accessor.withTypeCache { computeIdentities(asm, ObjectIdentities.Moment.END_OF_STEP) }
            resolver.reportUncoveredTupleFieldReferences(asm.root)
            _accessor.withTypeCache { resolver.reportKeysNotSet(asm.root) }
            _accessor.withTypeCache { resolver.rebuildCollections(asm.root) }
            // GI4: the declared global identities are evaluated after the references are resolved, so they may use them
            _accessor.withTypeCache { setGlobalIdentities(asm) }
            _specialValuesFor = NO_SPECIAL_VALUES
            _resolvedReferences = resolver.resolvedReferences
        } else {
            _issues.info(null, ReferencesIssues.REF_029_SENTENCE_SCOPE_NOT_FOUND, "Scope for sentence with Identity '${sentenceId}' not found, so cannot resolve references.")
            false
        }
    }

    /**
     * the declared global identity of 'el', for a lookup 'refers-to T by global-identifier' (I10: evaluated before the references are resolved,
     * its expression reads no reference, checked statically); null if it has none (no or an ambiguous 'globally-identify', or no value)
     */
    private fun globalIdentityForLookup(el: AsmStructure): List<String>? {
        val gid = crossReferenceDomain.globalIdentifyingExpressionFor(typesDomain, el.qualifiedTypeName).singleOrNull ?: return null
        val evaluated = runCatching { identifyingValueOf(_interpreter, gid.identifiedBy, el, _specialValuesFor) }
        return (evaluated.getOrNull() as? List<*>)?.takeIf { it.isNotEmpty() }?.map { it as String }
    }

    /**
     * 'globally-identify T by e' (GI1-GI6): the identity (semanticQualifiedPath) of each element whose type has one is the value of 'e' (a List<String>),
     * instead of the identity deduced from the scopes. No value: not an error by itself, the element keeps the deduced identity (I11, replaces GI5).
     * An element whose declared identity is the same as the identity of another element of the sentence is an error (GI6);
     * two deduced identities that are the same are duplicate definitions in a scope, already reported when the scope is built.
     */
    private fun setGlobalIdentities(asm: Asm) {
        if (crossReferenceDomain.declarationsForNamespace.all { it.globalIdentifiable.isEmpty() }) return
        val elements = mutableListOf<AsmStructure>()
        val visited = mutableSetOf<AsmStructure>()
        fun walk(v: Any?) {
            when (v) {
                is AsmStructure -> if (visited.add(v)) {
                    elements.add(v)
                    v.children.forEach { walk(it) }
                }
                is AsmCollection -> v.elements.forEach { walk(it) }
                is Collection<*> -> v.forEach { walk(it) }
                is Map<*, *> -> v.values.forEach { walk(it) }
                else -> Unit
            }
        }
        asm.root.forEach { walk(it) }
        val declared = mutableSetOf<AsmStructure>()
        for (el in elements) {
            val match = crossReferenceDomain.globalIdentifyingExpressionFor(typesDomain, el.qualifiedTypeName)
            when {
                match.candidates.isEmpty() -> Unit
                match.isAmbiguous -> _issues.error(
                    _locationMap[el], ReferencesIssues.REF_033_AMBIGUOUS_IDENTITY,
                    "The global identity of '${el.qualifiedTypeName.value}' is ambiguous, more than one 'globally-identify' applies: ${match.candidates.joinToString { "'${it.asString()}'" }}"
                )
                else -> {
                    val gid = match.candidates.first()
                    // I11 (David 15 Dec 2026): no value (no non-empty List<String>, or a failed evaluation) is not an error by itself,
                    // the element keeps the identity deduced from the scopes (or none); it is an error only where a global identity is needed
                    val evaluated = runCatching { identifyingValueOf(_interpreter, gid.identifiedBy, el, _specialValuesFor) }
                    val path = (evaluated.getOrNull() as? List<*>)?.takeIf { it.isNotEmpty() }?.map { it as String }
                    when (path) {
                        null -> Unit
                        else -> {
                            el.semanticQualifiedPath = path
                            declared.add(el)
                        }
                    }
                }
            }
        }
        // GI6: a declared identity must not be the identity of another element (declared or deduced)
        if (declared.isNotEmpty()) {
            val byPath = elements.filter { null != it.semanticQualifiedPath }.groupBy { it.semanticQualifiedPath!! }
            for ((path, els) in byPath) {
                if (els.size > 1 && els.any { it in declared }) {
                    els.forEach { el ->
                        _issues.error(_locationMap[el], ReferencesIssues.REF_034_DUPLICATE_GLOBAL_IDENTITY, "The global identity '${path.joinToString("/")}' of this '${el.qualifiedTypeName.value}' is also the identity of ${els.size - 1} other element(s)")
                    }
                }
            }
        }
    }

    private  fun buildScope(options: SemanticAnalysisOptions<SentenceContext>, sentenceIdentity: Any?, asm: Asm, context: SentenceContext) {
        when {
            options.buildScope.not() -> _issues.info(null, ReferencesIssues.REF_027_STEP_SWITCHED_OFF, "Semantic Analysis option 'buildScope' is off, scope is not built.")
            else -> {
                val scopeCreator = ScopeCreator(
                    typesDomain,
                    crossReferenceDomain as CrossReferenceDomainDefault,
                    context,
                    sentenceIdentity,
                    options.replaceIfItemAlreadyExistsInScope,
                    options.ifItemAlreadyExistsInScopeIssueKind,
                    { scopeType: QualifiedName, el: Any -> identifyingValueInFor(scopeType, el) },
                    _locationMap, _issues,
                    { scopeType: QualifiedName, el: Any -> identifyingValuesInFor(_interpreter, crossReferenceDomain, scopeType, el, _specialValuesFor).drop(1) },
                    { el: Any, name: String -> _declared.add(Pair(el, name)) },
                    { scopeType: QualifiedName, el: Any -> inScopePathFor(_interpreter, crossReferenceDomain, scopeType, el, _specialValuesFor) },
                    _accessor
                )
                _specialValuesFor = scopeCreator::specialValuesFor
                // the types do not change while the scopes are built, so lookups on types are cached (the identifying expressions are evaluated very often)
                _accessor.withTypeCache { scopeCreator.walk(asm.root) }
                _specialValuesFor = NO_SPECIAL_VALUES
            }
        }
    }

    private  fun identifyingValueInFor(inScopeNamed: SimpleName, self: Any): Any? {
        val id = identifyingValueInFor(_interpreter, crossReferenceDomain, inScopeNamed, self)
        return id
    }

    private fun identifyingValueInFor(inScopeForTypeQualifiedName: QualifiedName, self: Any): Any? =
        identifyingValueInFor(_interpreter, crossReferenceDomain, inScopeForTypeQualifiedName, self, _specialValuesFor) { msg ->
            _issues.error(_locationMap[self], ReferencesIssues.REF_035_IDENTITY_EVALUATION, msg)
        }

}