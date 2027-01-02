/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.asm

import net.akehurst.language.types.processor.ValueLookup
import net.akehurst.language.objectgraph.api.whileAsking
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.language.agl.simple.IdentityMap
import net.akehurst.language.agl.simple.identityHashCodeOf
import net.akehurst.language.asm.api.AsmList
import net.akehurst.language.asm.api.AsmNothing
import net.akehurst.language.asm.api.AsmPrimitive
import net.akehurst.language.asm.api.AsmSet
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.asm.simple.AsmValueAbstract
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.AglValueEquality
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.api.ValueType
import net.akehurst.language.types.asm.StdLibDefault

/**
 * Identity design v5.1 rule 6 (Part I, Definition qid): the qualified identity of an object, the qualified identity of its uniqueness parent
 * (or the parent object itself when it has no identity; none when there is no parent) followed by (definition, identity).
 * Two are equal (the exact comparison of rule 6) when the definitions are the same declaration (===), the identities are equal by agl '=='
 * and the parents are equal (a parent standing as itself by ===). It is also the key class of the identity index (Part D).
 */
class QualifiedIdentity(
    /** the uniqueness parent: its [QualifiedIdentity], or the parent object itself when it has no identity; null when there is none */
    val parent: Any?,
    val definition: IdentityDefinition,
    /** the identity (rule 2), objects in it held as their qualified identity (or as themselves when they have none) */
    val identity: List<Any?>
) {
    private val _hash: Int by lazy {
        val ph = when (parent) {
            null -> 0
            is QualifiedIdentity -> parent.hashCode()
            else -> identityHashCodeOf(parent)
        }
        (31 * ph + identityHashCodeOf(definition.declaringType)) * 31 + AglValueEquality.hash(identity)
    }

    override fun hashCode(): Int = _hash
    override fun equals(other: Any?): Boolean = when {
        this === other -> true
        other !is QualifiedIdentity -> false
        this.definition.sameAs(other.definition).not() -> false
        this._hash != other._hash -> false
        else -> sameParent(this.parent, other.parent) && AglValueEquality.equal(this.identity, other.identity)
    }

    private fun sameParent(a: Any?, b: Any?): Boolean = when {
        a is QualifiedIdentity && b is QualifiedIdentity -> a == b
        else -> a === b
    }

    /** '$qualifiedPath': the identities as names only, from the outermost parent; a parent standing as itself as '<TypeName>' (for display only) */
    fun path(typeNameOf: (Any) -> String): List<String> {
        val before = when (parent) {
            null -> emptyList()
            is QualifiedIdentity -> parent.path(typeNameOf)
            else -> listOf("<${typeNameOf(parent)}>")
        }
        return before + identity.map { identityPart(it, typeNameOf) }
    }

    override fun toString(): String = path { it::class.simpleName ?: "?" }.joinToString(separator = "::")

    companion object {
        /** a part of an identity as a name: a String as it is, other values in value notation */
        fun identityPart(v: Any?, typeNameOf: (Any) -> String): String = when (v) {
            is String -> v
            is QualifiedIdentity -> v.path(typeNameOf).joinToString(separator = "::")
            is IdentityValue -> v.fields.entries.joinToString(prefix = "${v.typeName.substringAfterLast('.')}(", postfix = ")") { "${it.key} := ${identityPart(it.value, typeNameOf)}" }
            is IdentityTuple -> v.fields.entries.joinToString(prefix = "tuple { ", postfix = " }") { "${it.key} := ${identityPart(it.value, typeNameOf)}" }
            is List<*> -> v.joinToString(prefix = "[", postfix = "]") { identityPart(it, typeNameOf) }
            null, Unit -> "\$nothing"
            is AsmValueAbstract -> v.asString()
            else -> v.toString()
        }
    }
}

/** a tuple inside an identity, its fields converted as the rest of the identity (objects as their qualified identities); compared field by field */
open class IdentityTuple(val fields: Map<String, Any?>) {
    private val _hash by lazy { fields.entries.sumOf { it.key.hashCode() xor AglValueEquality.hash(it.value) } }
    override fun hashCode(): Int = _hash
    override fun equals(other: Any?): Boolean = other is IdentityTuple && other::class == this::class && other.fields.keys == this.fields.keys &&
            fields.all { (k, v) -> AglValueEquality.equal(v, other.fields[k]) }

    override fun toString(): String = QualifiedIdentity.identityPart(this) { it::class.simpleName ?: "?" }
}

/**
 * a 'value' object inside an identity (Q32, Part I: a held value object counts by its content): its type and its stored properties, converted
 * as the rest of the identity; equal to another of the same type with equal fields, so a value object built again when the identity is computed
 * again gives an equal identity
 */
class IdentityValue(val typeName: String, fields: Map<String, Any?>) : IdentityTuple(fields) {
    override fun hashCode(): Int = 31 * typeName.hashCode() + super.hashCode()
    override fun equals(other: Any?): Boolean = other is IdentityValue && other.typeName == this.typeName && super.equals(other)
}

/** the identity of one object (rules 2 and 3), as it is kept with the object */
sealed class ObjectIdentity {
    /** the type has no identity definition, or the value (or a part of it) is \$nothing, or it failed: the object has no identity */
    object None : ObjectIdentity() {
        override fun toString(): String = "none"
    }

    /** the identity waits: it reads a reference that is not resolved yet, or holds an object whose identity is not known yet (D7d, DP93a) */
    object Waiting : ObjectIdentity() {
        override fun toString(): String = "waiting"
    }

    class Known(
        val definition: IdentityDefinition,
        /** rule 2: always a List */
        val identity: List<Any?>,
        /** rule 6 */
        val qualified: QualifiedIdentity
    ) : ObjectIdentity() {
        override fun toString(): String = qualified.toString()
    }
}

/**
 * Computes the identities of objects (identity design v5.1, rules 2, 3 and 6) from the definitions table of a domain.
 * The identity of an AsmStructure is kept with it ([AsmStructureSimple.objectIdentity]); other objects (Kotlin-bound classes, whose identity properties
 * are a contract, rule 4) have it computed whenever needed.
 */
class ObjectIdentities(
    val definitions: IdentityDefinitions,
    private val accessor: ObjectGraphAccessorMutator,
    /** the owner of an object (its 'cmp' owner), null if it has none or it is not known */
    private val ownerOf: (Any) -> Any? = { null },
    /** true if [type] has a declared 'scope' (a uniqueness parent by rule 6 even without an identity) */
    private val hasDeclaredScope: (TypeDefinition) -> Boolean = { false },
    /**
     * true: an identity computed on the way (a held object, a uniqueness parent) is kept with its AsmStructure; only for the one that owns the step
     * (semantic analysis), which knows the owners and the references definition
     */
    private val keep: Boolean = false,
    /**
     * false: the identity kept with an AsmStructure is not used, every identity is computed (m2m stage E: the partner search compares identities on the
     * target as it is when the search runs, with the owners the run knows, DP102a; a kept identity may have been computed before the object had its owner)
     */
    private val useKept: Boolean = true
) {

    enum class Moment {
        /** when the constructor ends (or the creation block, for grammar-made types): an identity that holds an object with an identity waits */
        CONSTRUCTION,

        /** at the end of a step (rule 10 (ii)): held objects' identities are computed first */
        END_OF_STEP
    }

    private val _staticTypeIsList = mutableMapOf<IdentityDefinition, Boolean>()
    private val _computing = IdentityMap<Any, Boolean>()
    private val _stack = mutableListOf<Any>()
    private val _inCircle = IdentityMap<Any, Boolean>()

    /** the objects found in a circle of identities that hold each other (rule 3: they have no identity), since the last [clearCircles] */
    val objectsInCircles: List<Any> get() = _inCircle.keys

    fun clearCircles() {
        _inCircle.clear()
        _holdsContained.clear()
    }

    private val _holdsContained = mutableListOf<Pair<Any, Any>>()

    /**
     * W9: the (object, contained object) pairs found since the last [clearCircles] where the identity of the object holds, at the end of a step,
     * an object that the object itself contains (possible only through a lookup property, which no static test sees): the object has no identity
     */
    val objectsHoldingContained: List<Pair<Any, Any>> get() = _holdsContained

    /** the objects, held in an identity, whose identity is not known yet, found by the last evaluation */
    private var _sawWaiting = false

    /** the moment of the identity being computed */
    private var _moment = Moment.END_OF_STEP

    private val _interpreter by lazy {
        object : ExpressionsInterpreterOverTypedObjectCombined(accessor) {
            // a reference that is not resolved reads as \$nothing, and the identity waits (D7d)
            override val unresolvedReferenceReadFails: Boolean get() = false
            override fun onPropertyRead(obj: TypedObject, name: String, value: TypedObject) {
                if (objectGraph.isNothing(value)) {
                    val prop = objectGraph.findAllResolvedPropertyOrNull(obj.type, net.akehurst.language.types.api.PropertyName(name))
                    // W9, value lookups: before rule 10 (ii) a lookup is not known yet, so the identity waits; at (ii) a lookup that finds nothing
                    // reads \$nothing like any other value, and the object has no identity (Def. idv), computed again at the end of every later step
                    if (_moment == Moment.CONSTRUCTION && null != prop && prop.isDerived && ValueLookup.isLookupProperty(prop.original)) _sawWaiting = true
                    if (true == prop?.isReference) {
                        val ref = runCatching { accessor.getPropertyAsReference(obj, name).self }.getOrNull()
                        if (ref is Reference<*, *> && ref.resolution != ResolutionState.RESOLVED) _sawWaiting = true
                    }
                }
            }
        }
    }

    /** the definition for the runtime type of [obj], null if it has none (also for values of 'value' types) */
    fun definitionOf(obj: Any): IdentityDefinition? {
        val type = accessor.typeFor(obj, StdLibDefault.AnyType).resolvedDefinitionOrNull ?: return null
        return when (type) {
            is DataType, is InterfaceType -> definitions.definitionFor(type)
            else -> null
        }
    }

    /** the identity of [obj]: the one kept with it, else computed now (at the end of a step: held objects first) */
    fun identityOf(obj: Any, moment: Moment = Moment.END_OF_STEP): ObjectIdentity {
        val kept = if (useKept) (obj as? AsmStructureSimple)?.objectIdentity else null
        return when {
            null != kept -> kept
            keep -> computeAndKeep(obj, moment)
            else -> compute(obj, moment)
        }
    }

    /** computes the identity of [obj] and keeps it with it if it is an AsmStructure */
    fun computeAndKeep(obj: Any, moment: Moment): ObjectIdentity {
        val id = compute(obj, moment)
        (obj as? AsmStructureSimple)?.objectIdentity = id
        return id
    }

    /** computes the identity of [obj] (rules 2, 3 and 6), not kept */
    fun compute(obj: Any, moment: Moment): ObjectIdentity {
        val def = definitionOf(obj) ?: return ObjectIdentity.None
        return computeWith(obj, def, moment)
    }

    /**
     * computes the identity of [obj] by the definition [def] (rules 2, 3 and 6), not kept; for an object whose runtime type has [def], or one made
     * only to compute the identity an object would have (m2m rule 11: the object a template would build, at its place)
     */
    fun computeWith(obj: Any, def: IdentityDefinition, moment: Moment): ObjectIdentity {
        if (_computing.containsKey(obj)) {
            // a circle: every object on it has no identity (rule 3), the caller reports them (objectsInCircles)
            val i = _stack.indexOfFirst { it === obj }
            if (i >= 0) _stack.subList(i, _stack.size).forEach { _inCircle[it] = true }
            return ObjectIdentity.None
        }
        _computing[obj] = true
        _stack.add(obj)
        try {
            val id = computeInner(obj, def, moment)
            return if (_inCircle.containsKey(obj)) ObjectIdentity.None else id
        } finally {
            _computing.remove(obj)
            _stack.removeAt(_stack.size - 1)
        }
    }

    private fun computeInner(obj: Any, def: IdentityDefinition, moment: Moment): ObjectIdentity {
        run {
            val type = accessor.typeFor(obj, StdLibDefault.AnyType)
            val tobj = accessor.toTypedObject(obj, type)
            val saved = _sawWaiting
            val savedMoment = _moment
            _sawWaiting = false
            _moment = moment
            val result = runCatching {
                when (val e = def.expression) {
                    null -> def.idnProperties.map { accessor.getProperty(tobj, it.name.value) }
                    else -> {
                        val v = _interpreter.objectGraph.whileAsking { _interpreter.evaluateExpression(EvaluationContext.ofSelf(tobj), e) }
                        when {
                            staticTypeIsList(def, e) -> v
                            else -> listOf(v)
                        }
                    }
                }
            }
            val sawWaiting = _sawWaiting
            _sawWaiting = saved
            _moment = savedMoment
            if (sawWaiting) return ObjectIdentity.Waiting
            val raw: Any? = result.getOrElse { return ObjectIdentity.None }
            val converted = convert(raw, moment) ?: return ObjectIdentity.None
            if (converted === WAITING) return ObjectIdentity.Waiting
            @Suppress("UNCHECKED_CAST")
            val identity = when (converted) {
                is List<*> -> converted as List<Any?>
                else -> listOf(converted)
            }
            val parent = when (def.kind) {
                IdentityDefinitionKind.GLOBAL -> null
                IdentityDefinitionKind.SCOPED -> when (val p = uniquenessParentOf(obj, def)) {
                    null -> null
                    else -> when (val pid = identityOf(p, moment)) {
                        is ObjectIdentity.Known -> pid.qualified
                        ObjectIdentity.Waiting -> return ObjectIdentity.Waiting
                        ObjectIdentity.None -> p
                    }
                }
            }
            return ObjectIdentity.Known(def, identity, QualifiedIdentity(parent, def, identity))
        }
    }

    /**
     * rule 6: the nearest enclosing object named for [def] by a 'scope S { identify T by e }' block; otherwise the nearest owner that has
     * an identity, or whose type has an identity definition or a declared scope; null if none
     */
    fun uniquenessParentOf(obj: Any, def: IdentityDefinition): Any? {
        var o = ownerOf(obj)
        if (def.scopeFor.isNotEmpty()) {
            while (null != o) {
                val ot = accessor.typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull
                if (null != ot && def.scopeFor.any { s -> ot === s || ot.conformsTo(s) }) return o
                o = ownerOf(o)
            }
            return null
        }
        while (null != o) {
            val ot = accessor.typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull
            if (null != ot && (null != definitionOf(o) || hasDeclaredScope(ot))) return o
            o = ownerOf(o)
        }
        return null
    }

    private fun staticTypeIsList(def: IdentityDefinition, e: Expression): Boolean = _staticTypeIsList.getOrPut(def) {
        val ns = def.declaringType.namespace as? TypesNamespace
        val ti: TypeInstance? = ns?.let {
            runCatching { ExpressionTypeResolver(accessor.typesDomain, it, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), refReadsBeforeResolution = true).typeFor(e, def.declaringType.type()) }.getOrNull()
        }
        true == ti?.resolvedDefinitionOrNull?.conformsTo(StdLibDefault.List)
    }

    private object WaitingMarker

    private val WAITING: Any = WaitingMarker

    /**
     * the identity value with objects as their qualified identities (rule 6); null if it or a part at any depth is \$nothing (no identity);
     * [WAITING] if it reads an unresolved reference or holds an object whose identity is not known yet
     */
    private fun convert(v: Any?, moment: Moment): Any? {
        val x = when (v) {
            is TypedObject -> if (accessor.isNothing(v)) return null else v.self
            else -> v
        }
        return when (x) {
            null, Unit, is AsmNothing -> null
            is AsmPrimitive -> convert(x.value, moment)
            is Reference<*, *> -> when (x.resolution) {
                ResolutionState.RESOLVED -> convert(x.resolved, moment)
                // not resolved (yet, or the name found nothing and is tried again at the end of later steps, V4): the identity waits
                else -> WAITING
            }

            is AsmList -> convertList(x.elements, moment)
            is AsmSet -> convertList(x.elements.toList(), moment)
            is List<*> -> convertList(x, moment)
            is String, is Boolean, is Char, is Number -> x
            is AsmStructure -> when {
                x.qualifiedTypeName == StdLibDefault.TupleType.qualifiedName -> {
                    val fields = LinkedHashMap<String, Any?>()
                    for ((n, p) in x.property) {
                        val c = convert(p.value, moment) ?: return null
                        if (c === WAITING) return WAITING
                        fields[n.value] = c
                    }
                    IdentityTuple(fields)
                }

                else -> heldObject(x, moment)
            }

            else -> heldObject(x, moment)
        }
    }

    private fun convertList(l: Collection<*>, moment: Moment): Any? {
        val result = ArrayList<Any?>(l.size)
        for (e in l) {
            val c = convert(e, moment) ?: return null
            if (c === WAITING) return WAITING
            result.add(c)
        }
        return result
    }

    /** an object held in an identity: its qualified identity; itself if it has none; [WAITING] if that is not known yet (DP93a) */
    private fun heldObject(o: Any, moment: Moment): Any? {
        val t = accessor.typeFor(o, StdLibDefault.AnyType).resolvedDefinitionOrNull
        // Q32 (Part I): a held value object counts by its content, also one that the identity expression built (a new object each time it is computed)
        if (t is ValueType) {
            val type = accessor.typeFor(o, StdLibDefault.AnyType)
            val tobj = accessor.toTypedObject(o, type)
            val fields = LinkedHashMap<String, Any?>()
            for (p in accessor.allResolvedPropertyOf(type).filter { it.isStored }.sortedBy { it.name.value }) {
                val c = convert(accessor.getProperty(tobj, p.name.value), moment)
                if (c === WAITING) return WAITING
                fields[p.name.value] = c
            }
            return IdentityValue(t.qualifiedName.value, fields)
        }
        // W9: an identity may not hold an object that its own object contains (seen here only at the end of a step, where the owners are known)
        if (moment == Moment.END_OF_STEP) _stack.lastOrNull()?.let { self ->
            var c = ownerOf(o)
            while (null != c) {
                if (c === self) {
                    if (_holdsContained.none { it.first === self && it.second === o }) _holdsContained.add(Pair(self, o))
                    return null
                }
                c = ownerOf(c)
            }
        }
        if (null == definitionOf(o)) return o
        return when (moment) {
            Moment.CONSTRUCTION -> WAITING
            Moment.END_OF_STEP -> {
                val id = identityOf(o, moment)
                when {
                    _inCircle.containsKey(o) -> null
                    id is ObjectIdentity.Known -> id.qualified
                    id === ObjectIdentity.Waiting -> WAITING
                    else -> o
                }
            }
        }
    }
}
