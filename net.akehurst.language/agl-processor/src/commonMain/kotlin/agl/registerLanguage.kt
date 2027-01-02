/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl

import net.akehurst.language.agl.processor.AglIssues
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.kotlinx.filesystem.api.DirectoryHandle
import net.akehurst.kotlinx.filesystem.api.walkFiles
import net.akehurst.language.agl.processor.LanguageDefinitionFromAsm
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.agl.processor.contextForCrossReferences
import net.akehurst.language.agl.processor.extendedCrossReferencesFromRegistry
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.asm.ReferencesExtension
import net.akehurst.language.reference.processor.ReferencesSemanticAnalyser
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.*
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.sppt.api.SharedPackedParseTree
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.TypesDomainSimple

/**
 * The result of [Agl.registerLanguage].
 */
class RegisterLanguageResult(
    /** the registry the languages were added to */
    val registry: LanguageRegistry,
    /** the languages that were built without errors and registered, in dependency order (a language after the languages it uses) */
    val language: List<LanguageDefinition<Asm, SentenceContext>>,
    /** the issues of all the folders, located in their files (the sentence identity of a location is the path of its file) */
    val issues: IssueHolder
)

/** the kinds of definition file of a language folder, by file extension */
internal enum class DefinitionKind(val extension: String) {
    GRAMMAR("agl-grm"),
    TYPES("agl-typ"),
    TRANSFORM("agl-trf"),
    REFERENCES("agl-ref"),
    STYLE("agl-sty"),
    FORMAT("agl-fmt"),
    COMPLETION("agl-cpl");

    companion object {
        fun forExtension(extension: String): DefinitionKind? = entries.firstOrNull { it.extension == extension }
    }
}

/**
 * Builds a language from the definition files of each folder and registers it, see [Agl.registerLanguage].
 *
 * Decisions (thread "Load languages from several folders", 13 December 2026):
 * - each folder is one language (LF2); the definition files are found in the folder and its subfolders (LF6), by extension;
 * - a language uses the languages of the other folders it depends on (grammar extends/embedding, namespace imports);
 *   it is built from the definition files of those folders and its own, kind by kind (several files of one kind give one domain, LF10 a);
 *   the folders are ordered by these dependencies, a cycle is an error (LF5);
 * - a grammar with the qualified name of a grammar already in the registry, or defined in more than one file, is an error;
 *   so is any other definition defined in more than one of the files a language is built from (LF4);
 * - the optional file 'language.agl-opt' in a folder gives 'identity', 'grammar' (the target grammar) and 'goal' (the default goal rule) (LF8);
 * - the identity of a language is, by default, the qualified name of its target grammar (LF7).
 * - a references definition that extends a definition of another folder's language uses that language as it is registered, shared and
 *   read-only (q29b.6): the other folder is built first, but none of its files are part of this language; 'crossReference' in
 *   'language.agl-opt' names the target references definition (q29b.8).
 */
internal class LanguageFolderLoader(
    private val registry: LanguageRegistry
) {

    companion object {
        const val OPTIONS_FILE_NAME = "language.agl-opt"
        const val OPTION_IDENTITY = "identity"
        const val OPTION_GRAMMAR = "grammar"
        const val OPTION_GOAL = "goal"
        const val OPTION_CROSS_REFERENCE = "crossReference"
        private val OPTION_KEYS = setOf(OPTION_IDENTITY, OPTION_GRAMMAR, OPTION_GOAL, OPTION_CROSS_REFERENCE)
    }

    private class DefinitionFile(val identity: String, val kind: DefinitionKind, val text: String) {
        var sppt: SharedPackedParseTree? = null

        /** the domain of this file on its own (syntax analysis only), used to find its definitions and dependencies */
        var ownDomain: Domain<*, *>? = null
        override fun toString(): String = identity
    }

    private class Folder(val index: Int, val path: String) {
        val file = mutableListOf<DefinitionFile>()
        val options = mutableMapOf<String, String>()
        val dependency = mutableSetOf<Folder>()

        /** the folders whose registered language this one uses without their files (a references definition extends one of theirs, q29b.6) */
        val usesRegistered = mutableSetOf<Folder>()
        val allUsed: Set<Folder> get() = dependency + usesRegistered
        var failed = false
        fun fileOf(kind: DefinitionKind) = file.filter { it.kind == kind }
        override fun toString(): String = path
    }

    private val issues = IssueHolder(LanguageProcessorPhase.ALL)

    suspend fun load(folders: Iterable<DirectoryHandle>): RegisterLanguageResult {
        registry.initialise()
        // the grammars of the registry before any folder language is added; folder grammars are found in the language's own grammar domain
        val registryGrammarNames = registry.grammars.map { it.qualifiedName }.toSet()
        val registryGrammarContext = contextFromRegistryGrammars(registry)

        val all = folders.mapIndexed { i, d -> readFolder(i, d) }
        all.forEach { f -> f.file.forEach { parse(f, it) } }
        all.forEach { f -> f.file.forEach { analyseOnItsOwn(f, it) } }
        checkGrammarNames(all, registryGrammarNames)
        findDependencies(all)
        val ordered = order(all)

        val built = mutableListOf<LanguageDefinition<Asm, SentenceContext>>()
        for (folder in ordered) {
            when {
                folder.failed -> Unit
                folder.allUsed.any { it.failed } -> {
                    folder.failed = true
                    issues.error(null, AglIssues.AGL_013_DEPENDENCY_FAILED, "The language of folder '${folder.path}' is not built, because a language it uses has errors: ${folder.allUsed.filter { it.failed }.sortedBy { it.index }.joinToString { "'${it.path}'" }}")
                }

                else -> build(folder, registryGrammarContext)?.let { built.add(it) }
            }
        }
        return RegisterLanguageResult(registry, built, issues)
    }

    // --- reading ---

    private suspend fun readFolder(index: Int, dir: DirectoryHandle): Folder {
        val folder = Folder(index, dir.path)
        val files = dir.walkFiles().sortedBy { it.relativePath }
        for (rf in files) {
            val identity = "${dir.path.trimEnd('/')}/${rf.relativePath}"
            when {
                OPTIONS_FILE_NAME == rf.relativePath -> {
                    val text = rf.file.readContent()
                    when (text) {
                        null -> fail(folder, null, AglIssues.AGL_001_FILE_NOT_READ, "The file '$identity' could not be read")
                        else -> readOptions(folder, identity, text)
                    }
                }

                else -> DefinitionKind.forExtension(rf.file.extension)?.let { kind ->
                    val text = rf.file.readContent()
                    when (text) {
                        null -> fail(folder, null, AglIssues.AGL_001_FILE_NOT_READ, "The file '$identity' could not be read")
                        else -> folder.file.add(DefinitionFile(identity, kind, text))
                    }
                }
            }
        }
        if (folder.fileOf(DefinitionKind.GRAMMAR).isEmpty()) {
            fail(folder, null, AglIssues.AGL_002_NO_GRAMMAR_FILE, "The folder '${folder.path}' has no grammar file ('.${DefinitionKind.GRAMMAR.extension}')")
        }
        return folder
    }

    // one option per line, 'key: value', '//' starts a comment
    private fun readOptions(folder: Folder, identity: String, text: String) {
        text.lines().forEachIndexed { i, line ->
            val content = line.substringBefore("//").trim()
            if (content.isNotEmpty()) {
                val location = InputLocation(0, 1, i + 1, line.length, identity)
                val key = content.substringBefore(":").trim()
                val value = content.substringAfter(":", "").trim()
                when {
                    key !in OPTION_KEYS -> fail(folder, location, AglIssues.AGL_003_UNKNOWN_OPTION, "Unknown option '$key', the options are ${OPTION_KEYS.joinToString { "'$it'" }}")
                    value.isEmpty() -> fail(folder, location, AglIssues.AGL_004_OPTION_NO_VALUE, "The option '$key' has no value")
                    folder.options.containsKey(key) -> fail(folder, location, AglIssues.AGL_005_OPTION_REPEATED, "The option '$key' is given more than once")
                    else -> folder.options[key] = value
                }
            }
        }
    }

    private fun fail(folder: Folder, location: InputLocation?, definition: LanguageIssueDefinition, message: String) {
        folder.failed = true
        issues.error(location, definition, message)
    }

    // --- per file ---

    private fun processorFor(kind: DefinitionKind): LanguageProcessor<out Domain<*, *>, SentenceContext> = when (kind) {
        DefinitionKind.GRAMMAR -> registry.agl.grammar.processor
        DefinitionKind.TYPES -> registry.agl.types.processor
        DefinitionKind.TRANSFORM -> registry.agl.asmTransform.processor
        DefinitionKind.REFERENCES -> registry.agl.crossReference.processor
        DefinitionKind.STYLE -> registry.agl.style.processor
        DefinitionKind.FORMAT -> registry.agl.format.processor
        DefinitionKind.COMPLETION -> registry.agl.completion.processor
    } ?: error("The agl language for '.${kind.extension}' files is not in the registry")

    private fun parse(folder: Folder, file: DefinitionFile) {
        val proc = processorFor(file.kind)
        val res = proc.parse(file.text, Agl.parseOptions { sentenceIdentity { file.identity } })
        issues.addAllFrom(res.issues)
        when {
            null == res.sppt || res.issues.errors.isNotEmpty() -> folder.failed = true
            else -> file.sppt = res.sppt
        }
    }

    private fun analyseOnItsOwn(folder: Folder, file: DefinitionFile) {
        val sppt = file.sppt ?: return
        @Suppress("UNCHECKED_CAST")
        val proc = processorFor(file.kind) as LanguageProcessor<Domain<*, *>, SentenceContext>
        val res = proc.syntaxAnalysis(sppt, Agl.options { })
        issues.addAllFrom(res.issues)
        when {
            null == res.asm || res.issues.errors.isNotEmpty() -> folder.failed = true
            else -> file.ownDomain = res.asm
        }
    }

    // --- checks and dependencies ---

    private fun grammarsOf(file: DefinitionFile): List<Grammar> = (file.ownDomain as GrammarDomain?)?.allDefinitions ?: emptyList()

    private fun checkGrammarNames(all: List<Folder>, registryGrammarNames: Set<QualifiedName>) {
        val definers = mutableMapOf<QualifiedName, MutableList<Pair<Folder, DefinitionFile>>>()
        all.forEach { f -> f.fileOf(DefinitionKind.GRAMMAR).forEach { file -> grammarsOf(file).forEach { definers.getOrPut(it.qualifiedName) { mutableListOf() }.add(Pair(f, file)) } } }
        definers.forEach { (qn, files) ->
            if (qn in registryGrammarNames) {
                files.forEach { (f, file) -> fail(f, null, AglIssues.AGL_006_GRAMMAR_IN_REGISTRY, "The grammar '${qn.value}' in '${file.identity}' has the qualified name of a grammar already in the registry, give it another name or namespace") }
            }
            if (files.size > 1) {
                files.forEach { (f, file) -> fail(f, null, AglIssues.AGL_007_GRAMMAR_DEFINED_TWICE, "The grammar '${qn.value}' in '${file.identity}' is also defined in ${files.filter { it.second !== file }.joinToString { "'${it.second.identity}'" }}") }
            }
        }
    }

    private fun findDependencies(all: List<Folder>) {
        // definitions and namespaces of each kind, by folder
        val grammarDefiner = mutableMapOf<QualifiedName, Folder>()
        all.forEach { f -> f.fileOf(DefinitionKind.GRAMMAR).forEach { file -> grammarsOf(file).forEach { grammarDefiner[it.qualifiedName] = f } } }
        val referencesDefiner = mutableMapOf<QualifiedName, Folder>()
        all.forEach { f -> f.fileOf(DefinitionKind.REFERENCES).forEach { file -> file.ownDomain?.allDefinitions?.forEach { referencesDefiner[it.qualifiedName] = f } } }
        val namespaceDefiners = mutableMapOf<Pair<DefinitionKind, QualifiedName>, MutableSet<Folder>>()
        all.forEach { f ->
            f.file.forEach { file ->
                file.ownDomain?.namespace?.forEach { ns -> if (ns.definition.isNotEmpty()) namespaceDefiners.getOrPut(Pair(file.kind, ns.qualifiedName)) { mutableSetOf() }.add(f) }
            }
        }
        all.forEach { f ->
            // the grammars that a grammar extends or uses in its rules (e.g. embedded)
            f.fileOf(DefinitionKind.GRAMMAR).forEach { file ->
                grammarsOf(file).forEach { g ->
                    (g.extends + g.allGrammarReferencesInRules).forEach { ref ->
                        candidateNames(ref).firstNotNullOfOrNull { grammarDefiner[it] }?.let { if (it !== f) f.dependency.add(it) }
                    }
                }
            }
            // a references definition extended by one of this folder's: that folder's language is used as registered (q29b.6)
            f.fileOf(DefinitionKind.REFERENCES).forEach { file ->
                (file.ownDomain as? CrossReferenceDomain)?.let { domain ->
                    ReferencesExtension.extendedNamesNotInText(domain).forEach { names ->
                        names.firstNotNullOfOrNull { n -> referencesDefiner[n] }?.let { if (it !== f && it !in f.dependency) f.usesRegistered.add(it) }
                    }
                }
            }
            // a namespace imported in a definition file, defined (for the same kind of file) by other folders
            f.file.forEach { file ->
                file.ownDomain?.namespace?.forEach { ns ->
                    ns.import.forEach { imp ->
                        namespaceDefiners[Pair(file.kind, imp.asQualifiedName)]?.forEach { if (it !== f) f.dependency.add(it) }
                    }
                }
            }
        }
    }

    private fun candidateNames(ref: DefinitionReference<Grammar>): List<QualifiedName> = when (val n = ref.reference.asPossiblyQualifiedName) {
        is QualifiedName -> listOf(n)
        is SimpleName -> listOf(ref.localNamespace.qualifiedName.append(n)) + ref.localNamespace.import.map { it.asQualifiedName.append(n) }
    }

    // the folders in dependency order, the order of the given folders where there is no dependency
    private fun order(all: List<Folder>): List<Folder> {
        val result = mutableListOf<Folder>()
        val done = mutableSetOf<Folder>()
        val onPath = mutableListOf<Folder>()
        fun visit(f: Folder) {
            when {
                f in done -> Unit
                f in onPath -> {
                    val cycle = onPath.subList(onPath.indexOf(f), onPath.size) + f
                    cycle.toSet().forEach { it.failed = true }
                    issues.error(null, AglIssues.AGL_012_FOLDER_CYCLE, "The languages of these folders use each other: ${cycle.joinToString(" -> ") { "'${it.path}'" }}")
                }

                else -> {
                    onPath.add(f)
                    f.allUsed.sortedBy { it.index }.forEach { visit(it) }
                    onPath.removeAt(onPath.size - 1)
                    done.add(f)
                    result.add(f)
                }
            }
        }
        all.forEach { visit(it) }
        return result
    }

    // the folder and the folders it uses (directly or not), those it uses first
    private fun closure(folder: Folder): List<Folder> {
        val result = mutableListOf<Folder>()
        fun visit(f: Folder) {
            if (f !in result) {
                f.dependency.sortedBy { it.index }.forEach { visit(it) }
                result.add(f)
            }
        }
        visit(folder)
        return result
    }

    // --- building ---

    private fun build(folder: Folder, registryGrammarContext: SentenceContext): LanguageDefinition<Asm, SentenceContext>? {
        val folders = closure(folder)
        fun filesOf(kind: DefinitionKind) = folders.flatMap { it.fileOf(kind) }

        // any definition defined in more than one of the files the language is built from
        DefinitionKind.entries.forEach { kind ->
            val definers = mutableMapOf<QualifiedName, MutableList<DefinitionFile>>()
            filesOf(kind).forEach { file -> file.ownDomain?.allDefinitions?.forEach { definers.getOrPut(it.qualifiedName) { mutableListOf() }.add(file) } }
            definers.filter { it.value.size > 1 }.forEach { (qn, files) ->
                fail(folder, null, AglIssues.AGL_008_DEFINED_IN_TWO_FILES, "The language of folder '${folder.path}': '${qn.value}' is defined in more than one file: ${files.joinToString { "'${it.identity}'" }}")
            }
        }
        if (folder.failed) return null

        val grammarRes = processFiles(DefinitionKind.GRAMMAR, filesOf(DefinitionKind.GRAMMAR), registryGrammarContext)
        issues.addAllFrom(grammarRes.allIssues)
        val grammarDomain = grammarRes.asm as GrammarDomain?
        if (null == grammarDomain || grammarRes.allIssues.errors.isNotEmpty()) {
            folder.failed = true
            return null
        }
        val target = targetGrammar(folder) ?: return null
        val identity = LanguageIdentity(folder.options[OPTION_IDENTITY] ?: target.qualifiedName.value)
        if (null != registry.findOrNull<Any, Any>(identity)) {
            fail(folder, null, AglIssues.AGL_009_LANGUAGE_IN_REGISTRY, "The language of folder '${folder.path}' has the identity '${identity.value}' of a language already in the registry")
            return null
        }

        // The resolvers are kept by the processor. So that it does not keep this loader (the registry, the parse trees of all files),
        // they reach the files through 'source', which is dropped once every part is built, and remember their results.
        var source: Pair<LanguageFolderLoader, Map<DefinitionKind, List<DefinitionFile>>>? = Pair(this, DefinitionKind.entries.associateWith { filesOf(it) })
        val built = mutableMapOf<DefinitionKind, ProcessResult<Domain<*, *>>>()
        fun hasFiles(kind: DefinitionKind) = source!!.second[kind]!!.isNotEmpty()
        val targetCrossReference = folder.options[OPTION_CROSS_REFERENCE]?.asPossiblyQualifiedName
        val reg = registry
        fun process(kind: DefinitionKind, context: SentenceContext?): ProcessResult<Domain<*, *>> {
            val (loader, files) = source ?: error("Internal error: the definition files of a language built by Agl.registerLanguage are no longer available")
            val target = if (DefinitionKind.REFERENCES == kind) targetCrossReference else null
            return loader.processFiles(kind, files[kind]!!, context, target)
        }
        fun result(kind: DefinitionKind, context: () -> SentenceContext?): ProcessResult<Domain<*, *>> = built.getOrPut(kind) { process(kind, context()) }

        val config = Agl.configuration(Agl.configurationSimple()) {
            targetGrammarName(target.qualifiedName.value)
            defaultGoalRuleName(folder.options[OPTION_GOAL])
            targetCrossReferenceName(folder.options[OPTION_CROSS_REFERENCE])
            val typesFiles = hasFiles(DefinitionKind.TYPES)
            typesResolver { p ->
                val name = p.targetGrammar?.name ?: p.grammarDomain!!.name
                cast(built.getOrPut(DefinitionKind.TYPES) {
                    @Suppress("UNCHECKED_CAST")
                    when {
                        typesFiles -> TypesDomainSimple.withName(name, cast(process(DefinitionKind.TYPES, contextFromGrammar(p.grammarDomain!!))))
                        else -> TypesDomainSimple.fromString(name, contextFromGrammar(p.grammarDomain!!), net.akehurst.language.api.processor.TypesString(""))
                    } as ProcessResult<Domain<*, *>>
                })
            }
            // a kind without files has no definition (the defaults of configurationSimple would process an empty string)
            if (hasFiles(DefinitionKind.TRANSFORM)) {
                transformResolver { p -> cast(result(DefinitionKind.TRANSFORM) { contextFromGrammarAndTypesDomain(p.grammarDomain!!, p.baseTypesDomain) }) }
            } // else the default: the transform is generated from the grammar
            crossReferenceResolver(if (hasFiles(DefinitionKind.REFERENCES).not()) null else { p -> cast(result(DefinitionKind.REFERENCES) { contextForCrossReferences(p) }) })
            // q29b.6: read before the transform, so that the types of the definitions extended from registered languages are in the base types
            val referencesText = source!!.second[DefinitionKind.REFERENCES]!!.joinToString("\n") { it.text }
            crossReferenceExtendedResolver(if (hasFiles(DefinitionKind.REFERENCES).not()) null else { _ ->
                extendedCrossReferencesFromRegistry(reg, CrossReferenceString(referencesText), identity)
            })
            styleResolver(if (hasFiles(DefinitionKind.STYLE).not()) null else { p -> cast(result(DefinitionKind.STYLE) { contextFromGrammar(p.grammarDomain!!).union(contextFromTypesDomain(p.typesDomain)) }) })
            formatResolver(if (hasFiles(DefinitionKind.FORMAT).not()) null else { p -> cast(result(DefinitionKind.FORMAT) { contextFromTypesDomain(p.typesDomain) }) })
            completionResolver(if (hasFiles(DefinitionKind.COMPLETION).not()) null else { p -> cast(result(DefinitionKind.COMPLETION) { p.grammarDomain?.let { contextFromGrammar(it) } }) })
        }
        val definition = LanguageDefinitionFromAsm(identity, grammarDomain, false, config)
        // build every part now, so that the issues of all the definition files are reported here
        val proc = definition.processor
        val defIssues = IssueHolder(LanguageProcessorPhase.ALL)
        if (null == proc) {
            defIssues.addAllFrom(definition.issues)
            defIssues.error(null, AglIssues.AGL_014_NO_PROCESSOR_FOR_FOLDER, "No processor could be built for the language of folder '${folder.path}'")
        } else {
            proc.typesDomain
            proc.crossReferenceDomain
            proc.syntaxAnalyser
            proc.semanticAnalyser
            proc.formatDomain
            proc.completionDomain
            definition.styleDomain
            defIssues.addAllFrom(definition.issues)
            defIssues.addAllFrom(proc.allIssues)
        }
        source = null
        issues.addAllFrom(defIssues)
        return when {
            defIssues.errors.isNotEmpty() -> {
                folder.failed = true
                null
            }

            else -> registry.registerFromDefinition(definition)
        }
    }

    // the target grammar: given by the option 'grammar', or the one grammar of the folder that no other grammar of the folder extends or uses
    private fun targetGrammar(folder: Folder): Grammar? {
        val own = folder.fileOf(DefinitionKind.GRAMMAR).flatMap { grammarsOf(it) }
        val opt = folder.options[OPTION_GRAMMAR]
        return when {
            null != opt -> own.firstOrNull { it.qualifiedName.value == opt } ?: own.singleOrNull { it.name.value == opt } ?: run {
                fail(folder, null, AglIssues.AGL_010_GRAMMAR_OPTION_NOT_FOUND, "The folder '${folder.path}' has no grammar named '$opt' (option '$OPTION_GRAMMAR' in '$OPTIONS_FILE_NAME')")
                null
            }

            else -> {
                val used = own.flatMap { g -> (g.extends + g.allGrammarReferencesInRules).flatMap { candidateNames(it) } }.toSet()
                val candidates = own.filter { it.qualifiedName !in used }
                when (candidates.size) {
                    1 -> candidates[0]
                    else -> {
                        fail(
                            folder, null, AglIssues.AGL_011_TARGET_GRAMMAR_UNKNOWN,
                            "The target grammar of folder '${folder.path}' is not known, ${if (candidates.isEmpty()) "every grammar is used by another" else "none of ${candidates.joinToString { "'${it.qualifiedName.value}'" }} is used by another"}: give it with the option '$OPTION_GRAMMAR' in '$OPTIONS_FILE_NAME'"
                        )
                        null
                    }
                }
            }
        }
    }

    /**
     * Builds one domain from several definition files of one kind (LF10 a): each file's syntax analysis adds to the domain of the files before it,
     * then the whole domain is analysed in [context]. Each file is parsed once, its parse tree is reused for every language built from it.
     */
    private fun processFiles(kind: DefinitionKind, files: List<DefinitionFile>, context: SentenceContext?, targetCrossReferenceName: PossiblyQualifiedName? = null): ProcessResult<Domain<*, *>> {
        @Suppress("UNCHECKED_CAST")
        val proc = processorFor(kind) as LanguageProcessor<Domain<*, *>, SentenceContext>
        val resIssues = IssueHolder(LanguageProcessorPhase.ALL)
        val locationMap = LocationMapDefault()
        var domain: Domain<*, *>? = null
        for (file in files) {
            val sppt = file.sppt ?: continue
            val current = domain
            val res = proc.syntaxAnalysis(sppt, Agl.options { syntaxAnalysis { addToAsm(current) } })
            resIssues.addAllFrom(res.issues)
            (res.locationMap as? LocationMapDefault)?.let { locationMap.addAll(it) }
            domain = res.asm ?: domain
        }
        val d = domain
        return when {
            null == d || resIssues.errors.isNotEmpty() -> ProcessResultDefault(d, processIssues = resIssues)
            else -> {
                val sem = proc.semanticAnalysis(d, Agl.options {
                    semanticAnalysis {
                        context?.let { sentenceContext(it) }
                        locationMap(locationMap)
                        targetCrossReferenceName?.let { option(ReferencesSemanticAnalyser.OPTION_TARGET_CROSS_REFERENCE_NAME, it) }
                    }
                })
                resIssues.addAllFrom(sem.issues)
                ProcessResultDefault(d, processIssues = resIssues)
            }
        }
    }
}

// top level (not a member of the loader), so that the resolvers of a built language do not keep the loader
@Suppress("UNCHECKED_CAST")
private fun <T : Any> cast(res: ProcessResult<Domain<*, *>>): ProcessResult<T> = res as ProcessResult<T>
