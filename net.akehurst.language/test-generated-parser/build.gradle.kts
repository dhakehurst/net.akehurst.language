plugins {
    id("project-conventions")
}

// do not publish
tasks.withType<AbstractPublishToMaven> { onlyIf { false } }

dependencies {
    "commonMainImplementation"(project(":agl-processor"))
    "commonTestImplementation"("junit:junit:4.13.2")
}

// Generate LanguageObjects from the grammar files in src/commonTest/agl, they are compiled and tested with the tests.
// (A first step towards a gradle plugin that generates LanguageObjects from .agl-* files.)
val languageObjectGenerator: Configuration by configurations.creating
dependencies {
    languageObjectGenerator(project(path = ":agl-generators", configuration = "jvmRuntimeElements"))
}
val generatedLanguageObjectsDir = layout.buildDirectory.dir("generated/languageObjects/commonTest/kotlin")
val generateLanguageObjects by tasks.registering(JavaExec::class) {
    group = "generate"
    description = "Generate LanguageObjects from src/commonTest/agl/*.agl-grm"
    val grammarFiles = fileTree("src/commonTest/agl") { include("*.agl-grm") }
    inputs.files(grammarFiles)
    outputs.dir(generatedLanguageObjectsDir)
    classpath = languageObjectGenerator
    mainClass.set("net.akehurst.language.agl.generators.MainGenerateLanguageObjectKt")
    doFirst { generatedLanguageObjectsDir.get().asFile.deleteRecursively() }
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(generatedLanguageObjectsDir.get().asFile.path, "test.generated") + grammarFiles.files.sortedBy { it.name }.map { it.path }
    })
}
kotlin {
    sourceSets {
        commonTest {
            kotlin.srcDir(generateLanguageObjects.map { generatedLanguageObjectsDir.get() })
        }
    }
}
