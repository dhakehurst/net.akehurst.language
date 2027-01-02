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

package net.akehurst.language.base.asm

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.ReferenceKeyExt.asReferenceKey
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.referenceEquals
import net.akehurst.kotlinx.utils.referenceHashCode

/**
 * [parent] is neither cmp nor ref, so it is not serialised; the namespace, domain or definition that holds this sets it.
 * The constructor parameter is named [ownOptions], the stored property it is read back from (e.g. when deserialised).
 */
class OptionHolderDefault(
    override var parent: OptionHolder? = null,
    ownOptions: Map<String, Any> = emptyMap()
) : OptionHolder {

    private val _options = LinkedHashMap(ownOptions)

    val options: Map<String, Any> get() = _options

    /**
     * Adds the options of another part of the same namespace or domain (e.g. a second `namespace X` block, or another file).
     * An option that is already set keeps its value; the names of the options given with a different value are returned.
     */
    fun addAll(other: Map<String, Any>): List<String> {
        val conflicts = mutableListOf<String>()
        other.forEach { (name, value) ->
            when {
                _options.containsKey(name).not() -> _options[name] = value
                _options[name] != value -> conflicts.add(name)
                else -> Unit
            }
        }
        return conflicts
    }

    override val ownOptions: Map<String, Any> get() = options

    override operator fun <T> get(name: String): T? {
        return (this.options[name] ?: this.parent?.get(name)) as? T
    }

    override fun clone(parent: OptionHolder?): OptionHolder = OptionHolderDefault(parent, this.options)

    override fun toString(): String {
        return options.entries.joinToString { (k,v) -> "${k}: ${v}" }
    }

    override fun hashCode(): Int  = options.hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is OptionHolderDefault -> false
        parent != other.parent -> false
        options != other.options -> false
        else -> true
    }
}

private val OPTION_IDENTIFIER_REGEX = Regex("[a-zA-Z_][a-zA-Z_0-9]*") // EP48: as Base IDENTIFIER

/**
 * The own options of [holder] in the syntax of the base language, `option = '#' OPTION_NAME (':' optionValue)? ;`,
 * one per line, each line starting with [indent] and ending with a newline (empty when there are no options).
 * The reverse of BaseSyntaxAnalyser.option:
 * a value `true` is written as the flag `#name`; a String is written as an IDENTIFIER when it is one
 * (and is not 'true' or 'false'), otherwise as a STRING in single quotes; any other value with toString().
 */
fun optionsAsString(holder: OptionHolder, indent: Indent): String = holder.ownOptions.entries.joinToString(separator = "") { (name, value) ->
    val valueStr = when (value) {
        true -> ""
        is String -> when {
            OPTION_IDENTIFIER_REGEX.matches(value) && value != "true" && value != "false" -> ": $value"
            else -> ": '$value'"
        }
        else -> ": $value"
    }
    "$indent#$name$valueStr\n"
}

abstract class DomainAbstract<NT : Namespace<DT>, DT : Definition<DT>>(
    namespace: List<NT>,
    override val options: OptionHolder
) : Domain<NT, DT> {

    override val allDefinitions: List<DT> get() = namespace.flatMap { it.definition }

    override val isEmpty: Boolean get() = allDefinitions.isEmpty()

    override val namespace: List<NT> get() = _namespace.values.toList()

    private val _namespace: Map<QualifiedName, NT> = mutableMapOf<QualifiedName, NT>().also { map ->
        namespace.forEach { map[it.qualifiedName] = it }
    }

    init {
        connectionNamespaceOptionHolderParentsToThis()
    }

    override fun findNamespaceOrNull(qualifiedName: QualifiedName): Namespace<DT>? = _namespace[qualifiedName]

    override fun findFirstDefinitionByPossiblyQualifiedNameOrNull(pqn: PossiblyQualifiedName): DT? = when(pqn) {
        is QualifiedName -> findDefinitionByQualifiedNameOrNull(pqn)
        is SimpleName -> findFirstDefinitionOrNull(pqn)
    }

    override fun findDefinitionByQualifiedNameOrNull(qualifiedName: QualifiedName) =
        _namespace[qualifiedName.front]?.findOwnedDefinitionOrNull(qualifiedName.last)

    override fun findFirstDefinitionOrNull(simpleName: SimpleName): DT? {
        for (ns in namespace) {
            val t = ns.findVisibleDefinitionOrNull(simpleName)
            if (null != t) {
                return t
            }
        }
        return null
    }

    override fun resolveReference(reference: DefinitionReference<DT>): DT? {
        val res = when (reference.reference.asPossiblyQualifiedName) {
            is QualifiedName -> findDefinitionByQualifiedNameOrNull(reference.reference.asPossiblyQualifiedName as QualifiedName)
            is SimpleName -> findDefinitionByQualifiedNameOrNull(reference.reference.asPossiblyQualifiedName.asQualifiedName(reference.localNamespace.qualifiedName))
        }
        return if (null != res) {
            reference.resolved = res
            res
        } else {
            null
        }
    }

    fun connectionNamespaceOptionHolderParentsToThis() {
        this.namespace.forEach { it.options.parent = this.options }
    }

    override fun merge(other: Domain<NT, DT>): Domain<NT, DT> {
        other.namespace.forEach {
            mergeNamespace(it)
        }
        return this
    }

    override fun addNamespace(value: NT) {
        if (_namespace.containsKey(value.qualifiedName)) {
            if (_namespace[value.qualifiedName] === value) {
                //same object, no need to add it
            } else {
                error("TypesDomain '${this.name}' already contains a namespace '${value.qualifiedName}'")
            }
        } else {
            (_namespace as MutableMap)[value.qualifiedName] = value
            value.options.parent = this.options //FIXME: could case wrong parent if namespace in multiple Domains!
        }
    }

    override fun mergeNamespace(value: NT) {
        if (_namespace.containsKey(value.qualifiedName)) {
            _namespace[value.qualifiedName]!!.merge(value)
        } else {
            (_namespace as MutableMap)[value.qualifiedName] = value
            value.options.parent = this.options //FIXME: could cause wrong parent if namespace in multiple Domains!
        }
    }

    // --- Formatable ---
    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append(optionsAsString(options, indent))
        val ns = namespace.joinToString(separator = "\n") { "$indent${it.asString(indent)}" }
        sb.append(ns)
        return sb.toString()
    }

    // --- Any ---
    override fun hashCode(): Int = listOf(name, namespace.hashCode()).hashCode()
    override fun equals(other: Any?): Boolean = when {
        other !is Domain<*, *> -> false
        this.name != other.name -> false
        this.namespace != other.namespace -> false
        else -> true
    }

    override fun toString(): String = "Domain '$name'"
}

abstract class NamespaceAbstract<DT : Definition<DT>>(
    override val options: OptionHolder,
    argImport: List<Import>
) : Namespace<DT> {

    override val definition: List<DT> = mutableListOf() //order is important

    protected val _importedNamespaces = mutableMapOf<QualifiedName, Namespace<DT>?>()

    /** the namespaces the imports were resolved to by the last [resolveImports] (imports not found are left out) */
    val resolvedImportedNamespaces: List<Namespace<DT>> get() = _importedNamespaces.values.filterNotNull()

    /**
     * hidden index of [definition] by name (first wins), maintained by [addDefinition] (2_architecture/keyed-collections.md KL3).
     * Reads never change it, so lookups stay safe for parallel use.
     */
    private val _definitionIndex = mutableMapOf<SimpleName, DT>()
    private var _definitionIndexSize = 0

    override val import: List<Import> = argImport.toMutableList()

    init {
        connectionDefinitionOptionHolderParentsToThis()
    }

    /**
     * An import whose namespace is not (yet) in [domain] is left unresolved, it may be added later,
     * e.g. by '#create-missing-types' of an asm transform; the caller reports imports that stay unresolved.
     */
    override fun resolveImports(domain: Domain<Namespace<DT>, DT>) {
        // check explicit imports
        this.import.forEach {
            _importedNamespaces[it.asQualifiedName] = domain.findNamespaceOrNull(it.asQualifiedName)
        }
    }

    override fun findVisibleDefinitionOrNull(simpleName: SimpleName): DT? =
        findOwnedDefinitionOrNull(simpleName)
            ?: import.firstNotNullOfOrNull {
                val tns = _importedNamespaces[it.asQualifiedName]
                //    ?: error("namespace '$it' not resolved in namespace '$qualifiedName', have you called resolveImports() on the TypeModel and does it contain the required namespace?")
                tns?.findOwnedDefinitionOrNull(simpleName)
            }

    override fun findOwnedDefinitionOrNull(simpleName: SimpleName): DT? = when (_definitionIndexSize) {
        definition.size -> _definitionIndex[simpleName]
        else -> definition.firstOrNull { it.name == simpleName } // list changed other than by addDefinition (e.g. by reflection)
    }

    fun connectionDefinitionOptionHolderParentsToThis() {
        this.definition.forEach { it.options.parent = this.options }
    }

    override fun addImport(value: Import) {
        if (this.import.contains(value)) {
            // do not repeat imports
        } else {
            (this.import as MutableList).add(value)
        }
    }

    override fun addDefinition(value: DT) {
        // to move to the semantic analysers later (2_architecture/keyed-collections.md KL7)
        check(null == findOwnedDefinitionOrNull(value.name)) { "namespace '$qualifiedName' already contains a declaration named '${value.name}', cannot add another" }
        (definition as MutableList).add(value)
        if (_definitionIndexSize == definition.size - 1) {
            _definitionIndex.getOrPut(value.name) { value }
            _definitionIndexSize = definition.size
        }
        value.options.parent = this.options
    }

    override fun merge(value: Namespace<DT>) {
        value.import.forEach { addImport(it) }
        // a definition belongs to its namespace, moving it here would leave it pointing at the other namespace;
        // definitions are cloned where their kind supports it (e.g. types, see TypesDomainSimpleAbstract.mergeNamespace)
        check(value.definition.isEmpty()) {
            "Cannot merge namespace '${qualifiedName}': its definitions (${value.definition.joinToString { "'${it.name}'" }}) cannot be cloned into another namespace"
        }
    }

    // --- Formatable ---
    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("namespace $qualifiedName\n")
        val newIndent = indent.inc
        sb.append(optionsAsString(options, newIndent))
        if (import.isNotEmpty()) {
            val importStr = import.joinToString(separator = "\n") { "${newIndent}import ${it.value}" }
            sb.append(importStr)
            sb.append("\n")
        }
        val defs = definition
            .sortedBy { it.name.value }
            .joinToString(separator = "\n") { "$newIndent${it.asString(newIndent)}" }
        sb.append(defs)
        return sb.toString()
    }

    // -- Any ---
    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = when (other) {
        !is Namespace<*> -> false
        else -> qualifiedName == other.qualifiedName
    }

    override fun toString(): String = "namespace $qualifiedName"

    // --- Implementation ---

    fun addAllDefinition(value: Iterable<DT>) {
        value.forEach { addDefinition(it) }
    }
}

abstract class DefinitionAbstract<DT : Definition<DT>> : Definition<DT> {
    override val qualifiedName: QualifiedName get() = namespace.qualifiedName.append(this.name)

    override fun asString(indent: Indent, imports: List<Import>): String {
        TODO("not implemented")
    }
}

class BaseDomainDefault(
    override val name: SimpleName,
    options: OptionHolder,
    namespace: List<BaseNamespace> = emptyList()
) : DomainAbstract<BaseNamespace, BaseDefinition>(namespace, options), BaseDomain {

}

class BaseNamespaceDefault(
    override val qualifiedName: QualifiedName,
    options: OptionHolder,
    import: List<Import>
) : NamespaceAbstract<BaseDefinition>(options, import), BaseNamespace {

}

class BaseDefinitionDefault(
    override val namespace: Namespace<BaseDefinition>,
    override val name: SimpleName,
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap()),
) : DefinitionAbstract<BaseDefinition>(), BaseDefinition {

    // --- Formatable ---
    // as in the Base grammar: definition = 'definition' IDENTIFIER ;
    override fun asString(indent: Indent, imports: List<Import>): String = "definition ${name.value}"

}
/**
 * The one implementation of [DefinitionReference] (TP18): a name as written in [localNamespace], resolved later.
 * Equal by key ([reference]) like every kotlinx Reference.
 */
class DefinitionReferenceDefault<DT : Definition<*>>(
    override val localNamespace: Namespace<*>,
    override val reference: ReferenceKey
) : DefinitionReference<DT> {
    /** RQ10: a reference by the name [name] as written */
    constructor(localNamespace: Namespace<*>, name: PossiblyQualifiedName) : this(localNamespace, name.asReferenceKey)


    override var resolved: DT? = null
        set(value) {
            field = value
            resolution = if (null != value) ResolutionState.RESOLVED else ResolutionState.NOT_ATTEMPTED
        }

    override var resolution: ResolutionState = ResolutionState.NOT_ATTEMPTED
        private set

    override fun resolutionFailed() {
        resolved = null
        resolution = ResolutionState.FAILED
    }

    override fun resetResolution() {
        resolved = null
    }

    override fun cloneTo(ns: Namespace<*>): DefinitionReference<DT> =
        DefinitionReferenceDefault<DT>(ns, reference).also { clone -> this.resolved?.let { clone.resolved = it } }

    override fun equals(other: Any?): Boolean = referenceEquals(other)
    override fun hashCode(): Int = referenceHashCode()
    override fun toString(): String = "DefinitionReference(${reference.asString(".")})"
}
