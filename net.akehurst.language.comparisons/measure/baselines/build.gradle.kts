// Baselines for the AGL measurements: ANTLR 4 (grammars-v4 Java 8, Java and DOT grammars, and the older ANTLR Java 8
// grammars in src/main/antlr, which grammars-v4 no longer has) and ART's reference GLL.
// Everything is downloaded at a pinned version and checked by SHA-256; nothing downloaded is kept in git.
import java.net.URI
import javax.inject.Inject
import org.gradle.process.ExecOperations
import java.security.MessageDigest

plugins {
    java
}

val antlrVersion = "4.13.2"
val grammarsV4Commit = "ed7602ed3793c0d64db51c3eec804d0803a0d87a"
val artCommit = "52e81e085e454829a6cbde79ba179ce388494dce" // github.com/AJohnstone2007/referenceImplementation, CC BY 4.0

val antlrTool: Configuration by configurations.creating
dependencies {
    antlrTool("org.antlr:antlr4:$antlrVersion")
    implementation("org.antlr:antlr4-runtime:$antlrVersion")
    compileOnly(files(layout.buildDirectory.file("downloads/art/art.jar")).builtBy("fetchArt"))
    runtimeOnly(files(layout.buildDirectory.file("downloads/art/art.jar")).builtBy("fetchArt"))
}

/** Downloads each url to dir/<file name> unless it is there with the given SHA-256; fails on a different checksum. */
abstract class FetchFiles : DefaultTask() {
    @get:Input abstract val files: MapProperty<String, String> // url -> sha256
    @get:OutputDirectory abstract val dir: DirectoryProperty
    @TaskAction
    fun fetch() {
        files.get().forEach { (url, sha) ->
            val f = dir.get().file(url.substringAfterLast('/')).asFile
            fun ok() = f.exists() && MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) } == sha
            if (!ok()) {
                URI(url).toURL().openStream().use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                check(ok()) { "SHA-256 of $url is not $sha" }
            }
        }
    }
}

val fetchGrammarsV4 by tasks.registering(FetchFiles::class) {
    val raw = "https://raw.githubusercontent.com/antlr/grammars-v4/$grammarsV4Commit"
    files.putAll(
        mapOf(
            "$raw/java/java8/Java8Lexer.g4" to "16331464b1e303b6d2d4e8813f54c82b5707a56efb11eac69c0fa174e678267d",
            "$raw/java/java8/Java8Parser.g4" to "ed3ec7f0181bf6e258615ba3fae8ae4d2e8eee0ad4aab474c8a11ad16cdb1940",
            "$raw/java/java/JavaLexer.g4" to "b8d9b65d796197d234a1adaddd152afe491e9e411e6a6aad5300fe62df158ea6",
            "$raw/java/java/JavaParser.g4" to "15f52ab9ddaaefcb0c75b7b716fcfb0181be2610225a79aa37513fe13feabd52",
            "$raw/java/java/Java/JavaParserBase.java" to "b6dc4a43c4765dbf4a493c19e7e88e9900a1feaec3d1fd2b150c0e871796251c",
            "$raw/dot/DOT.g4" to "8af8ff4af7cdd70213bbb9031b3729fccc36963b88ea4762df37f1655ce19c8b",
        )
    )
    dir.set(layout.buildDirectory.dir("downloads/grammars-v4"))
}

val fetchArt by tasks.registering(FetchFiles::class) {
    val raw = "https://raw.githubusercontent.com/AJohnstone2007/referenceImplementation/$artCommit"
    files.putAll(
        mapOf(
            "$raw/art.jar" to "9fba8dd3f5b4a5a3fb00d549ea4469c084853ec5f9c40c12c87c51e967eaaab8",
            "$raw/rhulTests/jls2_right.art" to "4d6fcdeb17c19f10cc6bf6db8a8a1464eb965dbd65880b2a89d4bb44de839535",
            "$raw/rhulTests/Life.java" to "967d300a8a40d79d77027d7a1c9768ae050cd38c634323d5a84cb5ef4095089a",
        )
    )
    dir.set(layout.buildDirectory.dir("downloads/art"))
}

// ANTLR parsers, one Java package per grammar: java8 (java/java8), javamod (java/java), dot (dot)
abstract class GenerateParsers @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Classpath abstract val tool: ConfigurableFileCollection
    @get:InputDirectory abstract val grammars: DirectoryProperty
    @get:InputDirectory abstract val kept: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty
    @TaskAction
    fun generate() {
        val o = out.get().asFile.also { it.deleteRecursively(); it.mkdirs() }
        fun gen(pkg: String, vararg g: String) = exec.javaexec {
            classpath = tool
            mainClass.set("org.antlr.v4.Tool")
            workingDir = grammars.get().asFile
            args = listOf("-package", pkg, "-o", File(o, pkg).path) + g
        }
        gen("java8", "Java8Lexer.g4", "Java8Parser.g4")
        gen("javamod", "JavaLexer.g4", "JavaParser.g4")
        gen("dot", "DOT.g4")
        // the older ANTLR Java 8 grammars kept here (no longer in grammars-v4); packages come from their @header
        fun genKept(vararg g: String) = exec.javaexec {
            classpath = tool
            mainClass.set("org.antlr.v4.Tool")
            workingDir = kept.get().asFile
            args = listOf("-o", o.path, "-lib", o.path) + g
        }
        genKept("antlr4/spec/Java8LexerSpec.g4"); genKept("antlr4/spec/Java8ParserSpec.g4")
        genKept("antlr4/optm/Java8LexerOpt.g4"); genKept("antlr4/optm/Java8ParserOpt.g4")
        File(o, "javamod/JavaParserBase.java").writeText("package javamod;\n" + grammars.get().file("JavaParserBase.java").asFile.readText())
    }
}
val generateParsers by tasks.registering(GenerateParsers::class) {
    tool.from(antlrTool)
    grammars.set(fetchGrammarsV4.flatMap { it.dir })
    kept.set(layout.projectDirectory.dir("src/main/antlr"))
    out.set(layout.buildDirectory.dir("generated/antlr"))
}
sourceSets.main { java.srcDir(generateParsers) }
tasks.withType<JavaCompile>().configureEach { options.compilerArgs.add("-nowarn") }

// Run a baseline:  ./gradlew :measure-baselines:<task> -Pargs="..."  (arguments as in the class's usage comment).
// The JVM is the one running Gradle, so ANTLR, ART and AGL are measured on the same JDK.
fun JavaExec.baseline(main: String) {
    group = "measure"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set(main)
    maxHeapSize = System.getenv("MEASURE_XMX") ?: "8g"
    jvmArgs("-Xss512m")
    args((findProperty("args") as String? ?: "").split(' ').filter { it.isNotBlank() })
}
tasks.register<JavaExec>("antlr") { baseline("AntlrDriver") }
tasks.register<JavaExec>("javaToArt") { baseline("JavaToArt") }
tasks.register<JavaExec>("art") { dependsOn(fetchArt); baseline("ArtBatch"); workingDir = layout.buildDirectory.dir("downloads/art").get().asFile }

// The Java corpus: OpenJDK 8 GA (github.com/openjdk/jdk8u, tag jdk8-b132), javaTestFiles/javac = langtools/test/tools/javac,
// javaTestFiles/java8-stdlib = jdk/src/share/classes/java: 5,355 .java files. Needs git.
abstract class FetchJavaCorpus @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:OutputDirectory abstract val dir: DirectoryProperty
    @TaskAction
    fun fetch() {
        val d = dir.get().asFile
        val clone = File(temporaryDir, "jdk8u")
        if (File(d, "javac").exists() && File(d, "java8-stdlib").exists()) return
        clone.deleteRecursively()
        fun git(vararg a: String) = exec.exec { commandLine(listOf("git") + a) }
        git("clone", "-q", "--filter=blob:none", "--sparse", "--no-checkout", "https://github.com/openjdk/jdk8u", clone.path)
        git("-C", clone.path, "sparse-checkout", "set", "langtools/test/tools/javac", "jdk/src/share/classes/java")
        git("-C", clone.path, "checkout", "-q", "jdk8-b132")
        File(clone, "langtools/test/tools/javac").copyRecursively(File(d, "javac"), overwrite = true)
        File(clone, "jdk/src/share/classes/java").copyRecursively(File(d, "java8-stdlib"), overwrite = true)
        clone.deleteRecursively()
        val n = d.walkTopDown().count { it.isFile && it.name.endsWith(".java") }
        check(n == 5355) { "expected 5,355 .java files, found $n" }
    }
}
val fetchJavaCorpus by tasks.registering(FetchJavaCorpus::class) {
    group = "measure"
    dir.set(layout.buildDirectory.dir("downloads/javaTestFiles"))
}

// The 20 GLL comparison files as ART token text (ART has no Java lexer): ../corpus/gll20-src.txt, relative to the Java corpus.
val gll20Tok by tasks.registering(JavaExec::class) {
    group = "measure"
    dependsOn(fetchJavaCorpus)
    val list = layout.buildDirectory.file("gll20/files.txt")
    val src = layout.projectDirectory.file("../corpus/gll20-src.txt")
    val corpus = layout.buildDirectory.dir("downloads/javaTestFiles")
    val outDir = layout.buildDirectory.dir("gll20/tok")
    inputs.file(src); outputs.dir(outDir)
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("JavaToArt")
    doFirst { list.get().asFile.writeText(src.asFile.readLines().filter { it.isNotBlank() }.joinToString("\n") { corpus.get().file(it.trim()).asFile.path } + "\n") }
    args(list.get().asFile.path, outDir.get().asFile.path)
}
