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

package net.akehurst.language.agl.syntaxAnalyser

import net.akehurst.language.agl.processor.AglIssues
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.agl.processor.SyntaxAnalysisResultDefault
import net.akehurst.language.api.processor.SyntaxAnalysisResult
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.Definition
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.Namespace
import net.akehurst.language.base.api.OptionHolder
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.*
import net.akehurst.language.sppt.treedata.SPPTFromTreeData
import net.akehurst.language.sppt.treedata.locationForNode

class LocationMapDefault() : LocationMap {
    private val _map = mutableMapOf<Any, MutableMap<ParsePath, InputLocation>>()
    private val _propertyMap = mutableMapOf<Any, MutableMap<String, InputLocation>>()
    override fun clear() {
        _map.clear()
        _propertyMap.clear()
    }

    /** adds all the locations of [other], e.g. of another sentence whose ASM is added to the same domain */
    fun addAll(other: LocationMapDefault) {
        other._map.forEach { (obj, paths) -> _map.getOrPut(obj) { mutableMapOf() }.putAll(paths) }
        other._propertyMap.forEach { (obj, props) -> _propertyMap.getOrPut(obj) { mutableMapOf() }.putAll(props) }
    }

    override fun addPropertyLocation(obj: Any, propertyName: String, location: InputLocation) {
        _propertyMap.getOrPut(obj) { mutableMapOf() }[propertyName] = location
    }

    override fun getPropertyLocation(obj: Any?, propertyName: String): InputLocation? = obj?.let { _propertyMap[it]?.get(propertyName) }

    override fun get(obj: Any?): InputLocation? {
        var ppm = _map[obj]
       return when {
            null == ppm -> null
            ppm.isEmpty() -> null
            else -> ppm.values.firstOrNull()
        }
    }

    override fun getAll(obj: Any?): List<InputLocation> = _map[obj]?.values?.toList() ?: emptyList()

    override fun getByPath(obj: Any?, path: ParsePath): InputLocation? {
        var ppm = _map[obj]
        return when {
            null == ppm -> null
            ppm.isEmpty() -> null
            else -> ppm[path]
        }
    }

    override fun add(path: ParsePath, obj: Any, location: InputLocation) {
        var ppm = _map[obj]
        if (null == ppm) {
            ppm = mutableMapOf()
            _map[obj] = ppm
        }
        ppm[path] = location
    }
}

abstract class SyntaxAnalyserFromTreeDataAbstract<AsmType : Any> : SyntaxAnalyser<AsmType> {

    override val locationMap = LocationMapDefault()
    val issues = IssueHolder(LanguageProcessorPhase.SYNTAX_ANALYSIS)

    abstract val asm: AsmType

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = emptyMap()
    override val embeddedSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mutableMapOf()

    fun setLocationFor(obj: Any, nodeInfo: SpptDataNodeInfo, sentence: Sentence) {
        locationMap.add(nodeInfo.path, obj, sentence.locationForNode(nodeInfo.node))
    }

    fun setEmbeddedSyntaxAnalyser(qualifiedName: QualifiedName, sa: SyntaxAnalyser<AsmType>) {
        (embeddedSyntaxAnalyser as MutableMap).set(qualifiedName, sa)
    }

    /**
     * The domain that the syntax analysis of the next sentence adds to, or null for a new domain.
     * Used to build one domain from several sentences (files), see [namespaceFor] and [domainFor].
     * Set (by the processor) after [clear], which resets it.
     */
    var addToAsm: Any? = null

    // the namespaces of the sentence being analysed, by name, so that several blocks of the same namespace give one namespace
    private val _namespaceByName = mutableMapOf<QualifiedName, Namespace<*>>()

    override fun <T : Any> clear(done: Set<SyntaxAnalyser<T>>) {
        when {
            done.contains(this as SyntaxAnalyser<T>) -> Unit
            else -> {
                this.locationMap.clear()
                this.issues.clear()
                this.addToAsm = null
                this._namespaceByName.clear()
                val newDone = done + this
                extendsSyntaxAnalyser.values.forEach { it.clear(newDone) }
                embeddedSyntaxAnalyser.values.forEach { it.clear(newDone) }
            }
        }
    }

    override fun transform(sppt: SharedPackedParseTree): SyntaxAnalysisResult<AsmType> { //TODO: return ObjectGraph
        val sentence = (sppt as SPPTFromTreeData).sentence
        val treeData = (sppt as SPPTFromTreeData).treeData
        this.walkTree(sentence, treeData, false)
        // the issues raised by the handlers of embedded and extended syntax analysers (e.g. Expressions' rules in a language that extends it, DP43a)
        val seen = mutableSetOf<SyntaxAnalyser<*>>(this)
        fun addIssuesOf(sa: SyntaxAnalyser<*>) {
            if (seen.add(sa).not()) return
            (sa as? SyntaxAnalyserFromTreeDataAbstract<*>)?.let { this.issues.addAllFrom(it.issues) }
            sa.embeddedSyntaxAnalyser.values.forEach { addIssuesOf(it) }
            sa.extendsSyntaxAnalyser.values.forEach { addIssuesOf(it) }
        }
        this.embeddedSyntaxAnalyser.values.forEach { addIssuesOf(it) }
        this.extendsSyntaxAnalyser.values.forEach { addIssuesOf(it) }
        return SyntaxAnalysisResultDefault(asm, issues, locationMap)
    }

    /**
     * The namespace named [qualifiedName] of the domain being built:
     * the one from an earlier block of this sentence, or from the domain given in [addToAsm] (an earlier sentence), or else a new one made by [create].
     * A namespace given in several blocks or files is one namespace (LF10 a): its imports and options are combined,
     * and the definitions of every block are added to it.
     * An option given again with a different value keeps its first value and is reported as an error at [location].
     */
    protected fun <NT : Namespace<*>> namespaceFor(
        qualifiedName: QualifiedName,
        options: Map<String, Any>,
        imports: List<Import>,
        location: InputLocation?,
        create: (options: OptionHolder, imports: List<Import>) -> NT
    ): NT {
        @Suppress("UNCHECKED_CAST")
        val existing = (_namespaceByName[qualifiedName] ?: (addToAsm as? Domain<*, *>)?.findNamespaceOrNull(qualifiedName)) as NT?
        return when (existing) {
            null -> create(OptionHolderDefault(null, options), imports).also { _namespaceByName[qualifiedName] = it }
            else -> {
                imports.forEach { existing.addImport(it) }
                addOptions(existing.options, options, "namespace '${qualifiedName.value}'", location)
                _namespaceByName[qualifiedName] = existing
                existing
            }
        }
    }

    /**
     * The domain that holds [namespaces]: the domain given in [addToAsm] (to which they and [options] are added), or else a new one made by [create].
     * A namespace given in several blocks is in [namespaces] once per block, it is added once.
     */
    protected fun <NT : Namespace<*>, D : Domain<NT, *>> domainFor(
        options: Map<String, Any>,
        namespaces: List<NT>,
        location: InputLocation?,
        create: (options: OptionHolder, namespaces: List<NT>) -> D
    ): D {
        val distinct = namespaces.distinctBy { it.qualifiedName }
        @Suppress("UNCHECKED_CAST")
        val existing = addToAsm as D?
        return when (existing) {
            null -> {
                val optHolder = OptionHolderDefault(null, options)
                distinct.forEach { it.options.parent = optHolder }
                create(optHolder, distinct)
            }

            else -> {
                addOptions(existing.options, options, "the definitions", location)
                distinct.forEach { ns ->
                    // a namespace taken from the domain is already in it
                    if (null == existing.findNamespaceOrNull(ns.qualifiedName)) existing.addNamespace(ns)
                }
                existing
            }
        }
    }

    /**
     * adds [definition] to [namespace], or reports an error at [location] when the namespace already has a definition with its name;
     * [issue] gives the code and hint of the DSL
     */
    protected fun <DT : Definition<DT>> addDefinitionOrReport(namespace: Namespace<DT>, definition: DT, location: InputLocation?, issue: LanguageIssueDefinition? = null) {
        when {
            null != namespace.findOwnedDefinitionOrNull(definition.name) -> issues.error(
                location, issue?.code,
                "Namespace '${namespace.qualifiedName.value}' already contains a definition named '${definition.name.value}', the later one is ignored",
                issue?.hint
            )

            else -> namespace.addDefinition(definition)
        }
    }

    private fun addOptions(holder: OptionHolder, options: Map<String, Any>, what: String, location: InputLocation?) {
        if (options.isNotEmpty()) {
            when (holder) {
                is OptionHolderDefault -> holder.addAll(options).forEach { name ->
                    issues.error(location, AglIssues.AGL_040_OPTION_CONFLICT, "The option '$name' of $what is given again with a different value, the first value '${holder.options[name]}' is used")
                }

                else -> issues.error(location, AglIssues.AGL_041_OPTIONS_NOT_COMBINED, "The options of $what cannot be combined")
            }
        }
    }

    /**
     * implement this to walk the tree and set the 'asm' property
     */
    abstract fun walkTree(sentence: Sentence, treeData: TreeData, skipDataAsTree: Boolean)

    /**
     * convenience function for use from typescript
     */
    fun locationForNode(sentence: Sentence, node: SpptDataNode): InputLocation {
        return sentence.locationForNode(node)
    }
}