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

package net.akehurst.language.agl.processor

import kotlinx.coroutines.runBlocking
import net.akehurst.kotlinx.filesystem.api.DirectoryHandle
import net.akehurst.kotlinx.filesystem.api.FileHandle
import net.akehurst.kotlinx.filesystem.api.FileSystemObjectHandle
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.RegisterLanguageResult
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import kotlin.test.*

/** an in-memory folder of text files, for the tests */
internal class MemDir(override val name: String, override val parent: MemDir?) : DirectoryHandle {
    val content = linkedMapOf<String, FileSystemObjectHandle>()
    override val path: String get() = parent?.let { "${it.path}/$name" } ?: name
    override val absolutePath: String get() = "/$path"
    override suspend fun exists() = true
    override suspend fun isSameEntry(other: FileSystemObjectHandle) = other === this
    override suspend fun canonicalKey(): String = absolutePath
    override suspend fun listContent(): List<FileSystemObjectHandle> = content.values.toList()
    override suspend fun entry(name: String): FileSystemObjectHandle? = content[name]
    override suspend fun file(name: String): FileHandle? = content[name] as? FileHandle
    override suspend fun directory(name: String): DirectoryHandle? = content[name] as? DirectoryHandle
    override suspend fun createFile(name: String): FileHandle = MemFile(name, this, "").also { content[name] = it }
    override suspend fun createDirectory(name: String): DirectoryHandle = MemDir(name, this).also { content[name] = it }
    override suspend fun rename(entry: FileSystemObjectHandle, newName: String, replace: Boolean): FileSystemObjectHandle? = null
    override suspend fun delete(entry: FileSystemObjectHandle, recursive: Boolean): Boolean = false

    /** adds a file, its path relative to this folder ('/'-separated) */
    fun add(relativePath: String, text: String): MemDir {
        val parts = relativePath.split('/')
        var dir = this
        parts.dropLast(1).forEach { p -> dir = dir.content.getOrPut(p) { MemDir(p, dir) } as MemDir }
        dir.content[parts.last()] = MemFile(parts.last(), dir, text)
        return this
    }
}

internal class MemFile(override val name: String, override val parent: MemDir, var text: String) : FileHandle {
    override val path: String get() = "${parent.path}/$name"
    override val absolutePath: String get() = "/$path"
    override val extension: String get() = name.substringAfterLast('.', "")
    override suspend fun exists() = true
    override suspend fun isSameEntry(other: FileSystemObjectHandle) = other === this
    override suspend fun canonicalKey(): String = absolutePath
    override suspend fun readContent(): String = text
    override suspend fun readBytes(): ByteArray = text.encodeToByteArray()
    override suspend fun writeContent(content: String) {
        text = content
    }

    override suspend fun writeBytes(content: ByteArray) {
        text = content.decodeToString()
    }

    override suspend fun openAsZipDirectory(): DirectoryHandle = error("not a zip")
}

class test_Agl_registerLanguage {

    private companion object {
        val baseGrammar = """
            namespace test.lang
              grammar Base {
                skip leaf WS = "\s+" ;
                leaf ID = "[a-z]+" ;
              }
        """.trimIndent()

        val langGrammar = """
            namespace test.lang
              grammar Lang : Base {
                unit = item* ;
                item = 'item' ID ;
              }
        """.trimIndent()

        fun register(vararg folder: MemDir): RegisterLanguageResult = runBlocking { Agl.registerLanguage(folder.toList()) }

        fun assertNoErrors(res: RegisterLanguageResult) = assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
    }

    @Test
    fun one_folder() {
        val lang = MemDir("Lang", null).add("grammar.agl-grm", baseGrammar.replace("grammar Base {", "grammar Lang {\n    unit = item* ;\n    item = 'item' ID ;"))
        val res = register(lang)
        assertNoErrors(res)
        assertEquals(listOf("test.lang.Lang"), res.language.map { it.identity.value })
        val pr = res.language[0].processor!!.process("item a item b")
        assertTrue(pr.allIssues.errors.isEmpty(), pr.allIssues.toString())
        assertNotNull(pr.asm)
    }

    @Test
    fun extends_grammar_of_another_folder__order_does_not_matter() {
        val base = MemDir("Base", null).add("grammar.agl-grm", baseGrammar)
        val lang = MemDir("Lang", null).add("grammar.agl-grm", langGrammar)
        val res = register(lang, base)
        assertNoErrors(res)
        assertEquals(listOf("test.lang.Base", "test.lang.Lang"), res.language.map { it.identity.value })
        val pr = res.registry.findOrNull<Any, Any>(LanguageIdentity("test.lang.Lang"))!!.processor!!.process("item a item b")
        assertTrue(pr.allIssues.errors.isEmpty(), pr.allIssues.toString())
    }

    @Test
    fun default_registry_is_new__Agl_registry_unchanged() {
        val base = MemDir("Base", null).add("grammar.agl-grm", baseGrammar)
        val res = register(base)
        assertNoErrors(res)
        assertNotSame(Agl.registry, res.registry)
        assertNull(Agl.registry.findOrNull<Any, Any>(LanguageIdentity("test.lang.Base")))
    }

    @Test
    fun given_registry_is_used() {
        val registry = LanguageRegistryDefault()
        val base = MemDir("Base", null).add("grammar.agl-grm", baseGrammar)
        val res = runBlocking { Agl.registerLanguage(listOf(base), registry) }
        assertNoErrors(res)
        assertSame(registry, res.registry)
        assertNotNull(registry.findOrNull<Any, Any>(LanguageIdentity("test.lang.Base")))
    }

    @Test
    fun several_files_and_subfolders__one_namespace() {
        // the grammar is split over two files in a subfolder, both in namespace test.lang
        val lang = MemDir("Lang", null)
            .add("grammars/base.agl-grm", baseGrammar)
            .add("grammars/lang.agl-grm", langGrammar)
            .add("types/a.agl-typ", "namespace test.lang\n  data Thing {\n    ref val other: Other\n  }")
            .add("types/b.agl-typ", "namespace test.lang\n  data Other {\n  }")
        val res = register(lang)
        assertNoErrors(res)
        val def = res.language.single()
        assertEquals("test.lang.Lang", def.identity.value)
        val td = def.processor!!.typesDomain
        assertNotNull(td.findFirstDefinitionByPossiblyQualifiedNameOrNull(QualifiedName("test.lang.Thing")))
        assertNotNull(td.findFirstDefinitionByPossiblyQualifiedNameOrNull(QualifiedName("test.lang.Other")))
    }

    @Test
    fun same_namespace_twice_in_one_file__one_namespace() {
        val lang = MemDir("Lang", null).add("grammar.agl-grm", baseGrammar + "\n" + langGrammar)
        val res = register(lang)
        assertNoErrors(res)
        val gd = res.language.single().grammarDomain!!
        assertEquals(1, gd.namespace.size)
        assertEquals(listOf("Base", "Lang"), gd.allDefinitions.map { it.name.value })
    }

    @Test
    fun clash_with_registry_grammar__error() {
        val lang = MemDir("Lang", null).add("grammar.agl-grm", baseGrammar.replace("namespace test.lang", "namespace net.akehurst.language"))
        val res = register(lang)
        assertTrue(res.issues.errors.any { it.message.contains("already in the registry") }, res.issues.toString())
        assertTrue(res.language.isEmpty())
    }

    @Test
    fun grammar_in_two_folders__error() {
        val a = MemDir("A", null).add("grammar.agl-grm", baseGrammar)
        val b = MemDir("B", null).add("grammar.agl-grm", baseGrammar)
        val res = register(a, b)
        assertTrue(res.issues.errors.any { it.message.contains("is also defined in") }, res.issues.toString())
        assertTrue(res.language.isEmpty())
    }

    @Test
    fun cycle__error() {
        val a = MemDir("A", null).add("grammar.agl-grm", "namespace test.lang\n  grammar A : B {\n    leaf X = 'x' ;\n  }")
        val b = MemDir("B", null).add("grammar.agl-grm", "namespace test.lang\n  grammar B : A {\n    leaf Y = 'y' ;\n  }")
        val res = register(a, b)
        assertTrue(res.issues.errors.any { it.message.contains("use each other") }, res.issues.toString())
        assertTrue(res.language.isEmpty())
    }

    @Test
    fun dependency_with_errors__dependent_not_built() {
        val base = MemDir("Base", null).add("grammar.agl-grm", baseGrammar.replace("leaf ID", "leaf ID ="))
        val lang = MemDir("Lang", null).add("grammar.agl-grm", langGrammar)
        val res = register(base, lang)
        assertTrue(res.issues.errors.isNotEmpty())
        assertTrue(res.language.isEmpty(), res.language.toString())
    }

    @Test
    fun options_file() {
        val lang = MemDir("Lang", null)
            .add("grammar.agl-grm", baseGrammar + "\n" + langGrammar.replace("unit = item* ;", "unit = item* ;\n    other = ID ;"))
            .add("language.agl-opt", "// options\nidentity: my.Lang // a comment\ngoal: other")
        val res = register(lang)
        assertNoErrors(res)
        val def = res.language.single()
        assertEquals("my.Lang", def.identity.value)
        val pr = def.processor!!.process("abc")
        assertTrue(pr.allIssues.errors.isEmpty(), pr.allIssues.toString())
    }

    @Test
    fun options_file__unknown_option__error() {
        val lang = MemDir("Lang", null)
            .add("grammar.agl-grm", baseGrammar + "\n" + langGrammar)
            .add("language.agl-opt", "colour: red")
        val res = register(lang)
        assertTrue(res.issues.errors.any { it.message.contains("Unknown option 'colour'") }, res.issues.toString())
        assertTrue(res.language.isEmpty())
    }

    @Test
    fun two_target_grammar_candidates__error_unless_option() {
        val two = "namespace test.lang\n  grammar A {\n    leaf X = 'x' ;\n  }\n  grammar B {\n    leaf Y = 'y' ;\n  }"
        val res1 = register(MemDir("L", null).add("grammar.agl-grm", two))
        assertTrue(res1.issues.errors.any { it.message.contains("target grammar") }, res1.issues.toString())
        val res2 = register(MemDir("L", null).add("grammar.agl-grm", two).add("language.agl-opt", "grammar: A"))
        assertNoErrors(res2)
        assertEquals("test.lang.A", res2.language.single().identity.value)
    }

    @Test
    fun target_grammar_option__same_simple_name_in_two_namespaces() {
        // the target grammar comes first, a grammar with the same simple name in another namespace comes after it
        val lang = MemDir("L", null)
            .add("a.agl-grm", "namespace test.one\n  grammar G {\n    S = 'a' ;\n  }")
            .add("b.agl-grm", "namespace test.two\n  grammar G {\n    S = 'b' ;\n  }")
            .add("language.agl-opt", "grammar: test.one.G")
        val res = register(lang)
        assertNoErrors(res)
        val proc = res.language.single().processor!!
        assertEquals("test.one.G", proc.targetGrammar!!.qualifiedName.value)
        assertTrue(proc.parse("a").issues.errors.isEmpty())
        assertTrue(proc.parse("b").issues.errors.isNotEmpty())
    }

    @Test
    fun types_in_two_files_same_namespace_imports_combined() {
        // b.agl-typ refers to a std type through the import given only in a.agl-typ
        val lang = MemDir("Lang", null)
            .add("grammar.agl-grm", baseGrammar + "\n" + langGrammar)
            .add("a.agl-typ", "namespace test.lang\n  import std\n  data Thing {\n  }")
            .add("b.agl-typ", "namespace test.lang\n  data Other {\n    val name: String\n  }")
        val res = register(lang)
        assertNoErrors(res)
    }

    @Test
    fun definition_in_two_files__error() {
        val lang = MemDir("Lang", null)
            .add("grammar.agl-grm", baseGrammar + "\n" + langGrammar)
            .add("a.agl-typ", "namespace test.lang\n  data Thing {\n  }")
            .add("b.agl-typ", "namespace test.lang\n  data Thing {\n  }")
        val res = register(lang)
        assertTrue(res.issues.errors.any { it.message.contains("defined in more than one file") }, res.issues.toString())
        assertTrue(res.language.isEmpty())
    }

    @Test
    fun location_of_issue_is_its_file() {
        val lang = MemDir("Lang", null).add("sub/grammar.agl-grm", "namespace test.lang\n  grammar Lang {\n    unit = 'a' ;\n    unit = 'b' ;\n  }")
        val res = register(lang)
        assertTrue(res.issues.errors.isNotEmpty(), res.issues.toString())
        assertTrue(res.issues.errors.any { it.location?.sentenceIdentity == "Lang/sub/grammar.agl-grm" }, res.issues.errors.map { it.location?.sentenceIdentity }.toString())
    }
}
