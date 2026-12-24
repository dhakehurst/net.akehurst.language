/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.base.api

import net.akehurst.kotlinx.utils.PublicValueType
import net.akehurst.kotlinx.utils.ReferenceKey

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ResolvableReference
import kotlin.jvm.JvmExposeBoxed
import kotlin.jvm.JvmInline

//FixME: wanted these in the companion object below, but is a kotlin bug
// [https://youtrack.jetbrains.com/issue/IDEA-359261/value-class-extension-methods-not-working-when-defined-in-companion-object]
val String.asPossiblyQualifiedName: PossiblyQualifiedName
    get() = when {
        this.isQualifiedName -> QualifiedName(this)
        else -> SimpleName(this)
    }
val String.isQualifiedName: Boolean get() = this.contains(".")
val String.asQualifiedName: QualifiedName get() = QualifiedName(this)

/** RQ10 (David 23 Dec 2026): the extensions converting between names and [ReferenceKey]s (an object, so that their JS export names do not clash) */
object ReferenceKeyExt {
    /**
     * RQ10 (David 23 Dec 2026, 2_architecture/references-and-keys.md): the key of a reference to a definition named by this name,
     * its parts split on '.' ('a.b.C' gives the parts 'a', 'b', 'C')
     */
    val PossiblyQualifiedName.asReferenceKey: ReferenceKey get() = ReferenceKey(value.split('.'))

    /**
     * RQ10: the name of a key: its parts joined with '.', a [QualifiedName] when that contains a '.', else a [SimpleName]
     * (a key made from a written String, e.g. '&typeDefinition := \'a.b.T\'', has one part 'a.b.T', which gives a [QualifiedName] too)
     */
    val ReferenceKey.asPossiblyQualifiedName: PossiblyQualifiedName
        get() = asString(".").asPossiblyQualifiedName
}

sealed interface PossiblyQualifiedName {
    companion object {
        //FIXME: from here - see above
    }

    val value: String
    val simpleName: SimpleName

    /**
     * if this is a SimpleName, append it to the given qualifiedName (or just the simple name if namespace is null),
     * if already a QualifiedName return it with no modification
     **/
    fun asQualifiedName(namespace: QualifiedName?): QualifiedName
}

/**
 * A qualified name, separator assumed to be '.'
 */
// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class QualifiedName @JvmExposeBoxed constructor(override val value: String) : PossiblyQualifiedName, PublicValueType {

    constructor(namespace: QualifiedName, name: SimpleName) : this("${namespace.value}.${name.value}")

    val isQualified: Boolean get() = value.isQualifiedName

    val parts: List<SimpleName> get() = value.split(".").map { it.asSimpleName }
    // same results as parts.last() and parts.dropLast(1).joinToString("."), without splitting the whole name
    val last: SimpleName get() = SimpleName(value.substringAfterLast('.'))
    val front: QualifiedName get() = QualifiedName(value.substringBeforeLast('.', ""))
    val asPossiblyQualified: PossiblyQualifiedName get() = this.value.asPossiblyQualifiedName

    fun append(lastPart: SimpleName) = QualifiedName(this, lastPart)

    override val simpleName: SimpleName get() = last
    val asImport: Import get() = Import(this.value)

    override fun asQualifiedName(namespace: QualifiedName?) = this

    override fun toString(): String = value
}

//FixME: wanted these in the companion object below, but is a kotlin bug
// [https://youtrack.jetbrains.com/issue/IDEA-359261/value-class-extension-methods-not-working-when-defined-in-companion-object]
val String.isSimpleName: Boolean get() = this.contains(".").not()
val String.asSimpleName: SimpleName get() = SimpleName(this)

/** compiled once, used by SimpleName.toString */
private val SIMPLE_NAME_WHITESPACE = Regex("\\s")

// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class SimpleName @JvmExposeBoxed constructor(override val value: String) : PossiblyQualifiedName, PublicValueType {
    companion object {
        //FIXME: from here - see above
    }

    override val simpleName: SimpleName get() = this
    override fun asQualifiedName(namespace: QualifiedName?) = when (namespace) {
        null -> QualifiedName(this.value)
        else -> namespace.append(this)
    }

    override fun toString(): String = when {
        value.contains(SIMPLE_NAME_WHITESPACE) -> "'$value'"
        else -> value
    }
}

/**
 * A qualified name of something to import.
 *
 * Separator assumed to be '.'
 */
// JvmExposeBoxed on the constructor only, so Java can create it (on the class it breaks interface dispatch in Kotlin 2.4.10)
@OptIn(ExperimentalStdlibApi::class)
@JvmInline
value class Import @JvmExposeBoxed constructor(override val value: String) : PublicValueType {
    val asQualifiedName: QualifiedName get() = QualifiedName(value)
    override fun toString() = value
}

interface Formatable {
    fun asString(indent: Indent = Indent("", "  "), imports: List<Import> = emptyList<Import>()): String
}

interface OptionHolder {
    var parent: OptionHolder?

    /** gets the value of the option */
    operator  fun <T> get(name: String): T?

    /** the options held by this holder itself, not those of its parent, in the order they were given */
    val ownOptions: Map<String, Any>

    fun clone(parent:OptionHolder?): OptionHolder
}

/**
 * A group of related namespaces in which the definitions may reference each other
 */
//TODO: consider using alternative words for this interface - Domain, System, Unit, Module !
interface Domain<NT : Namespace<DT>, DT : Definition<DT>> : Formatable {
    val name: SimpleName

    val options: OptionHolder

    val namespace: List<NT>

    val allDefinitions: List<DT>

    val isEmpty: Boolean

    fun findNamespaceOrNull(qualifiedName: QualifiedName): Namespace<DT>?

    fun findDefinitionByQualifiedNameOrNull(qualifiedName: QualifiedName): DT?

    fun findFirstDefinitionOrNull(simpleName: SimpleName): DT?

    fun findFirstDefinitionByPossiblyQualifiedNameOrNull(pqn: PossiblyQualifiedName): DT?

    fun resolveReference(reference:DefinitionReference<DT>): DT?

    /** merges each namespace of [other] into this domain (see [mergeNamespace]); returns this domain */
    fun merge(other: Domain<NT, DT>): Domain<NT, DT>

    fun addNamespace(value: NT)

    /**
     * adds [value] if this domain has no namespace with its qualified name, otherwise merges it into that namespace (see [Namespace.merge]).
     * A merged namespace stays an object of the other domain, its definitions are not moved.
     */
    fun mergeNamespace(value: NT)
}

interface Namespace<DT : Definition<DT>> : Formatable {
    val qualifiedName: QualifiedName

    val options: OptionHolder

    /**
     * Things in these namespaces can be referenced non-qualified
     * ordered so that 'first' imported name takes priority
     */
    val import: List<Import>

    /** ordered, names unique (checked by the semantic analyser), see 2_architecture/keyed-collections.md */
    val definition: List<DT>

    fun resolveImports(domain: Domain<Namespace<DT>, DT>)

    /** find owned or imported definition **/
    fun findVisibleDefinitionOrNull(simpleName: SimpleName): DT?

    /** find owned definition (not imported) **/
    fun findOwnedDefinitionOrNull(simpleName: SimpleName): DT?

    fun addImport(value: Import)
    fun addDefinition(value: DT)
    /**
     * merges the namespace [value] (with the same qualified name, from another domain) into this one: its imports are added.
     * Its definitions would have to be cloned into this namespace (they must not be moved, they belong to [value]);
     * a kind of definition that cannot be cloned is an error.
     */
    fun merge(value: Namespace<DT>)
}

/**
 * A reference to a definition (a grammar, style set, format set, rule set, ...) by its name as written (TP18, David 21 Dec 2026):
 * a kotlinx [ResolvableReference] whose key ([reference]) is the name as written, resolved in [localNamespace]
 * (a simple name in that namespace or through its imports, a qualified name as is).
 */
interface DefinitionReference<DT : Definition<*>> : ResolvableReference<ReferenceKey, DT> {
    /** the namespace the name is written in, and resolved in (a format set is held in a namespace of format definitions, so its type is not tied to [DT]) */
    val localNamespace: Namespace<*>

    /** RQ10: the key, the parts of the name as written ([asPossiblyQualifiedName] gives the name) */
    override val reference: ReferenceKey

    /** the same reference (same name, same resolved definition if any) written in [ns] */
    fun cloneTo(ns: Namespace<*>): DefinitionReference<DT>
}

interface Definition<DT : Definition<DT>> : Formatable {
    val namespace: Namespace<DT>
    val name: SimpleName
    val qualifiedName: QualifiedName

    val options: OptionHolder
}

/** The domain of the Base language itself (namespaces holding plain definitions), as the Base processor produces it */
interface BaseDomain : Domain<BaseNamespace, BaseDefinition>

/** A namespace of the Base language itself */
interface BaseNamespace : Namespace<BaseDefinition>

/** A plain definition of the Base language itself: `definition Name` */
interface BaseDefinition : Definition<BaseDefinition>
