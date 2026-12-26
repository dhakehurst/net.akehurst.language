package net.akehurst.datastore.filesystem

import net.akehurst.datastore.api.DatastoreIssues
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import net.akehurst.datastore.api.DataItem
import net.akehurst.datastore.api.DataItemIdentity
import net.akehurst.datastore.api.DataItemProvenance
import net.akehurst.datastore.api.Datastore
import net.akehurst.datastore.api.DatastoreConfiguration
import net.akehurst.datastore.api.DatastoreIdentity
import net.akehurst.datastore.api.DataItemIssueLocation
import net.akehurst.kotlinx.issues.api.IssueKind
import net.akehurst.kotlinx.issues.ram.IssueDefault
import net.akehurst.datastore.common.DataItemDefault
import net.akehurst.datastore.common.DatastoreAbstract
import net.akehurst.kotlinx.filesystem.UserFileSystemDefault
import net.akehurst.kotlinx.filesystem.api.DirectoryHandle
import net.akehurst.kotlinx.filesystem.api.FileHandle
import net.akehurst.kotlinx.filesystem.api.FileSystemObjectHandle
import net.akehurst.kotlinx.filesystem.api.ZipErrorReason
import net.akehurst.kotlinx.filesystem.api.ZipException
import net.akehurst.kotlinx.text.toRegexFromGlob
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain

data class FilesystemIssueLocation(
    val path: String?
) : DataItemIssueLocation

/**
 * Provenance of a DataItem read from a FilesystemDatastore.
 */
data class FilesystemProvenance(
    val datastoreIdentity: DatastoreIdentity,
    val path: String
) : DataItemProvenance

open class FilesystemDatastore(
    identity: DatastoreIdentity,
    configuration: DatastoreConfiguration
) : DatastoreAbstract(identity, configuration) {

    companion object {

        /**
         * The content of a file. Setting 'asString' stages the new content in the datastore's transaction;
         * the file is written on commit. Reading 'asString' gives the staged content, if any, else the file's content.
         * Reading 'asBinary' gives the file's raw bytes, or, if content was staged through 'asString', that text encoded as UTF-8.
         */
        class FileContent(val file: FileHandle, internal val datastore: FilesystemDatastore) {
            override fun hashCode(): Int = file.hashCode()
            override fun equals(other: Any?): Boolean = other is FileContent && other.file == this.file && other.datastore === this.datastore
            override fun toString(): String = "FileContent(${file.path})"
        }

        class FilesystemConfig(val configuration: DatastoreConfiguration) {
            suspend fun fsRoot(): DirectoryHandle {
                val rootPathStr = configuration.getAsStringOrNull(FilesystemProvider.CONFIG_FS_ROOT)
                    ?: error("Filesystem Root is a compulsory configuration argument")
                return UserFileSystemDefault.getDirectory(rootPathStr)
                    ?: error("Filesystem Root '$rootPathStr' is not found")
            }
        }
    }

    private val _parsedConfig by lazy { FilesystemConfig(configuration) }

    override suspend fun createTypes(): TypesDomain =
        typesDomain("Filesystem", true) {
            namespace("filesystem") {
                data("FileSystemObjectHandle", implementation = FileSystemObjectHandle::class) {
                    propertyOf(setOf(VAL), "name", "String")
                }
                data("DirectoryHandle", implementation = DirectoryHandle::class) {
                    supertype("FileSystemObjectHandle")
                }
                data("FileHandle", implementation = FileHandle::class) {
                    supertype("FileSystemObjectHandle")
                    // a new file, at a path relative to the filesystem root; it is created on commit
                    constructor_ {
                        parameter(emptySet(), "path", "String")
                        execution { args -> newFile(args[0] as String) }
                    }
                    propertyOf(setOf(VAL), "extension", "String")
                    propertyOfWithBinding<FileHandle, FileContent>(
                        setOf(CMP, VAL), "content", "FileContent",
                        accessorSuspend = { FileContent(it, this@FilesystemDatastore) }
                    )
                }
                data("FileContent", implementation = FileContent::class) {
                    propertyOfWithBinding<FileContent, String>(
                        setOf(VAR), "asString", "String",
                        accessorSuspend = { it.datastore.contentOf(it.file) },
                        mutatorSuspend = { it, value -> it.datastore.stageContent(it.file, value ?: "") }
                    )
                    propertyOfWithBinding<FileContent, ByteArray>(
                        setOf(VAL), "asBinary", "Binary",
                        accessorSuspend = { it.datastore.bytesOf(it.file) }
                    )
                }
            }
        }

    /**
     * input: empty
     * output: the files and directories under the filesystem root whose path, relative to the root, matches the access glob
     */
    override suspend fun doRead(
        accessConfiguration: DatastoreConfiguration,
        input: Flow<DataItem>
    ): Flow<DataItem> {
        // the glob selects files by their path relative to the filesystem root; it defaults to all ('**')
        val globStr = accessConfiguration.getAsStringOrNull(FilesystemProvider.ACCESS_GLOB) ?: "**"
        val glob = globStr.toRegexFromGlob('/')
        val am = accessorMutator()
        val root = _parsedConfig.fsRoot()
        val rootPath = root.path.trimEnd('/') + "/"
        return walk(root)
            .filter { glob.matches(it.path.removePrefix(rootPath)) }
            .map {
                DataItemDefault(
                    parent = null,
                    identity = DataItemIdentity(it.path),
                    data = am.toTypedObject(it, StdLibDefault.AnyType),
                    provenance = provenanceFor(null, it)
                )
            }
    }

    /**
     * all files and directories under 'root' (not 'root' itself), depth first, each directory's children in listContent() order,
     * each emitted as the walk finds it (a directory is listed only when the walk reaches it).
     * A directory that was already entered is listed (as an entry) but not entered again, so a symbolic link back to it
     * (e.g. to an ancestor) does not make the walk loop. Directories are compared as kotlinx-filesystem's walkFiles does:
     * by canonicalKey where the file system gives one (JVM: the real path), else by isSameEntry against the directories
     * on the path from the root (browser).
     */
    private fun walk(root: DirectoryHandle): Flow<FileSystemObjectHandle> = flow {
        val enteredKeys = mutableSetOf<String>()
        suspend fun alreadyEntered(dir: DirectoryHandle, ancestors: List<DirectoryHandle>): Boolean {
            val key = dir.canonicalKey()
            return when {
                null != key -> enteredKeys.add(key).not()
                else -> ancestors.any { it.isSameEntry(dir) }
            }
        }

        suspend fun FlowCollector<FileSystemObjectHandle>.visit(dir: DirectoryHandle, ancestors: List<DirectoryHandle>) {
            if (alreadyEntered(dir, ancestors)) return
            val path = ancestors + dir
            for (entry in dir.listContent()) {
                emit(entry)
                if (entry is DirectoryHandle) visit(entry, path)
            }
        }
        visit(root, emptyList())
    }

    /**
     * input: DataItems with FileHandle data, whose content has been set (staged) through 'content.asString'
     * output: the same items. The staged content is written to the files on commit, and discarded on rollback.
     * An item whose data is not a FileHandle gets an error issue. Content is staged by the datastore whose 'content.asString'
     * was set, so write a FileHandle through the datastore it was read from (or created by).
     */
    override suspend fun doWrite(
        accessConfiguration: DatastoreConfiguration,
        input: Flow<DataItem>
    ): Flow<DataItem> {
        return input.map { item ->
            when (item.data.self) {
                is FileHandle -> item
                else -> DataItemDefault(
                    item.parent, item.identity, item.data, provenanceFor(item, null),
                    net.akehurst.kotlinx.issues.ram.IssueHolder<DataItemIssueLocation>(
                        item.issues.all.toList() + IssueDefault(IssueKind.ERROR, FilesystemIssueLocation(null), DatastoreIssues.DS_001_INPUT_TYPE.code, "the write input to a FilesystemDatastore must be a FileHandle.")
                    )
                )
            }
        }
    }

    /**
     * FilesystemProvenance of the path of 'source' (a FileSystemObjectHandle), for an item read from the filesystem.
     * For any other item (e.g. an error item of write), the input item's provenance, else a DatastoreProvenance.
     */
    override fun provenanceFor(input: DataItem?, source: Any?): DataItemProvenance = when (source) {
        is FileSystemObjectHandle -> FilesystemProvenance(identity, source.path)
        else -> input?.provenance ?: super.provenanceFor(input, source)
    }

    // --- new files ---

    /**
     * A file that does not exist yet, at 'relativePath' under the filesystem root.
     * It is created on commit, if content was set for it; until then nothing is on disk.
     */
    class NewFileHandle internal constructor(
        val relativePath: String,
        rootPath: String,
        internal val datastore: FilesystemDatastore
    ) : FileHandle {
        override val parent: DirectoryHandle? get() = null
        override val name: String = relativePath.substringAfterLast('/')
        override val path: String = rootPath + relativePath
        override val absolutePath: String get() = path
        override val extension: String get() = if (name.contains('.')) name.substringAfterLast('.') else ""
        override suspend fun exists(): Boolean = false
        override suspend fun readContent(): String? = null
        override suspend fun readBytes(): ByteArray? = null
        override suspend fun writeContent(content: String) = error("Set 'content.asString' of a new file; it is written on commit")
        override suspend fun writeBytes(content: ByteArray) = error("Set 'content.asString' of a new file; it is written on commit")
        override suspend fun openAsZipDirectory(): DirectoryHandle =
            throw ZipException(ZipErrorReason.NOT_A_ZIP, "'$relativePath' is a new file; it does not exist until commit")
        override suspend fun isSameEntry(other: FileSystemObjectHandle): Boolean = this == other
        override suspend fun canonicalKey(): String? = null
        override fun hashCode(): Int = path.hashCode()
        override fun equals(other: Any?): Boolean = other is NewFileHandle && other.path == this.path && other.datastore === this.datastore
        override fun toString(): String = "NewFileHandle($relativePath)"
    }

    private var _rootPath: String? = null

    override suspend fun onOpen() {
        _rootPath = _parsedConfig.fsRoot().path.trimEnd('/') + "/"
    }

    /** a handle for a new file at 'relativePath' (e.g. 'out/new.txt') under the filesystem root */
    internal fun newFile(relativePath: String): NewFileHandle {
        checkOpen()
        val segments = relativePath.split('/')
        check(relativePath.isNotBlank() && !relativePath.startsWith("/") && segments.none { it.isEmpty() || it == "." || it == ".." }) {
            "The path of a new file must be relative to the filesystem root, without '.' or '..' segments: '$relativePath'"
        }
        return NewFileHandle(relativePath, _rootPath!!, this)
    }

    /**
     * the directory holding 'file', creating missing directories if 'create' (each created one is added to 'created', with its parent);
     * null if not found, or an entry on the path is not a directory
     */
    private suspend fun directoryFor(file: NewFileHandle, create: Boolean, created: MutableList<Pair<DirectoryHandle, DirectoryHandle>>? = null): DirectoryHandle? {
        var dir: DirectoryHandle = _parsedConfig.fsRoot()
        for (seg in file.relativePath.split('/').dropLast(1)) {
            val parent = dir
            dir = when (val e = dir.entry(seg)) {
                null -> if (create) (dir.createDirectory(seg)?.also { created?.add(Pair(parent, it)) } ?: return null) else return null
                is DirectoryHandle -> e
                else -> error("Cannot create '${file.relativePath}': '$seg' is not a directory")
            }
        }
        return dir
    }

    // --- staged content: file path -> (file, content), applied on commit ---

    private val _staged = mutableMapOf<String, Pair<FileHandle, String>>()

    internal suspend fun contentOf(file: FileHandle): String? = _staged[file.path]?.second ?: file.readContent()

    internal suspend fun bytesOf(file: FileHandle): ByteArray? = _staged[file.path]?.second?.encodeToByteArray() ?: file.readBytes()

    internal fun stageContent(file: FileHandle, content: String) {
        checkInTransaction()
        _staged[file.path] = Pair(file, content)
    }

    /** checks that each new file can be created: no entry on its path is a file where a directory is needed, and its name is not a directory */
    override suspend fun onPrepare() {
        _staged.values.map { it.first }.filterIsInstance<NewFileHandle>().forEach { file ->
            val dir = directoryFor(file, create = false)
            if (null != dir) {
                check(dir.entry(file.name).let { null == it || it is FileHandle }) { "Cannot create '${file.relativePath}': it is a directory" }
            }
        }
    }

    /** one staged file being committed: its directory, its name, and the temporary and backup files of the commit */
    private class Commit(val dir: DirectoryHandle, val name: String, val content: String) {
        var temp: FileHandle? = null
        var backup: FileSystemObjectHandle? = null
        var placed = false
    }

    /**
     * Writes the staged contents, all or nothing:
     * 1. each content is written to a new temporary file next to its target (a new file's missing directories are created first);
     * 2. each existing target is renamed to a backup, and its temporary file renamed to the target's name;
     * 3. the backups are deleted.
     * If step 1 or 2 fails, everything done is undone (targets put back from their backups, temporary files, new files and created
     * directories deleted) and the failure is rethrown, so no file is changed. A failure to delete a backup in step 3 is ignored:
     * the commit has succeeded, the backup ('.<name>.agl-backup-<n>') is left next to the file.
     * (In a browser a rename may itself not be atomic, see kotlinx-filesystem DirectoryHandle.rename.)
     */
    override suspend fun onCommit() {
        val created = mutableListOf<Pair<DirectoryHandle, DirectoryHandle>>()
        val commits = mutableListOf<Commit>()
        try {
            for ((file, content) in _staged.values) {
                val (dir, name) = when (file) {
                    is NewFileHandle -> Pair(directoryFor(file, create = true, created) ?: error("Cannot create '${file.relativePath}'"), file.name)
                    else -> Pair(file.parent ?: error("Cannot write '${file.path}': its directory is not known"), file.name)
                }
                val c = Commit(dir, name, content).also { commits.add(it) }
                val temp = dir.createFile(freeName(dir, name, "tmp")) ?: error("Cannot create a temporary file for '${file.path}'")
                c.temp = temp
                temp.writeContent(content)
            }
            for (c in commits) {
                val existing = c.dir.entry(c.name)
                check(null == existing || existing is FileHandle) { "Cannot write '${c.name}' in '${c.dir.path}': it is a directory" }
                if (null != existing) {
                    c.backup = c.dir.rename(existing, freeName(c.dir, c.name, "backup")) ?: error("Cannot rename '${existing.path}' to a backup")
                }
                c.dir.rename(c.temp!!, c.name) ?: error("Cannot rename the temporary file of '${c.name}' in '${c.dir.path}'")
                c.temp = null
                c.placed = true
            }
        } catch (t: Throwable) {
            undo(commits, created)?.let { t.addSuppressed(it) }
            throw t
        } finally {
            _staged.clear()
        }
        for (c in commits) {
            c.backup?.let { b ->
                try {
                    c.dir.delete(b)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    // the commit succeeded; only the backup is left
                }
            }
        }
    }

    /** undoes a failed commit, in reverse order; returns the first failure of undoing, if any */
    private suspend fun undo(commits: List<Commit>, created: List<Pair<DirectoryHandle, DirectoryHandle>>): Throwable? {
        var first: Throwable? = null
        suspend fun attempt(action: suspend () -> Unit) {
            try {
                action()
            } catch (t: Throwable) {
                if (null == first) first = t else first!!.addSuppressed(t)
            }
        }
        for (c in commits.asReversed()) {
            if (c.placed) attempt { c.dir.entry(c.name)?.let { c.dir.delete(it) } }
            c.backup?.let { b -> attempt { c.dir.rename(b, c.name) } }
            c.temp?.let { t -> attempt { c.dir.delete(t) } }
        }
        for ((parent, dir) in created.asReversed()) attempt { parent.delete(dir) }
        return first
    }

    /** a name in 'dir' for a temporary or backup file of 'name' that no entry has: '.<name>.agl-<kind>-<n>' */
    private suspend fun freeName(dir: DirectoryHandle, name: String, kind: String): String {
        var n = 0
        while (true) {
            val candidate = ".$name.agl-$kind-$n"
            if (null == dir.entry(candidate)) return candidate
            n++
        }
    }

    override suspend fun onRollback() {
        _staged.clear()
    }
}