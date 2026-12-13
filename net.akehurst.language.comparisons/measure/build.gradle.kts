// Performance measurements of AGL (timing, memory, automaton sizes, trees), see README.md.
// agl-processor comes from the agl build in the same checkout (includeBuild in settings.gradle), so a checkout of a
// release tag measures exactly that release.

plugins {
    kotlin("multiplatform")
}

kotlin {
    jvm()
    js {
        nodejs {
            testTask {
                useMocha { timeout = "0" } // a measurement run takes as long as it takes
            }
        }
        browser {
            testTask {
                useKarma { useChromeHeadlessNoSandbox() }
            }
        }
    }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs {
        nodejs {
            testTask {
                useMocha { timeout = "0" }
            }
        }
        browser {
            testTask {
                useKarma { useChromeHeadlessNoSandbox() }
            }
        }
    }

    sourceSets {
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.nal.agl.processor)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.jol.core)
            }
        }
    }
}

// The measurements are configured by MEASURE_* environment variables (see README.md); every run is a fresh run.
tasks.withType<Test>().configureEach {
    systemProperty("jol.magicFieldOffset", "true")
    val baselines = project(":measure-baselines").layout.buildDirectory
    environment("MEASURE_JAVA_DIR", baselines.dir("downloads/javaTestFiles").get().asFile.path) // see :measure-baselines:fetchJavaCorpus
    environment("MEASURE_OUT", layout.buildDirectory.dir("measure-out").get().asFile.path)
    System.getenv().filterKeys { it.startsWith("MEASURE_") }.forEach { (k, v) -> environment(k, v) } // the caller's settings win
    maxHeapSize = System.getenv("MEASURE_XMX") ?: "8g"
    jvmArgs("-Xss16m")
    outputs.upToDateWhen { false }
    val corpora = System.getenv("MEASURE_CORPORA")
    if (corpora == null || corpora.contains("java")) dependsOn(":measure-baselines:fetchJavaCorpus")
}

// The JS and Wasm tests read their settings from a generated file: Karma's browser cannot see environment variables.
val measureJsConfig = tasks.register("measureJsConfig") {
    val dir = layout.buildDirectory.dir("generated/measureJsConfig")
    val corpus = System.getenv("MEASURE_JS_CORPUS") ?: ""
    val r = System.getenv("MEASURE_JS_R") ?: "10"
    val w = System.getenv("MEASURE_JS_W") ?: "3"
    inputs.property("corpus", corpus); inputs.property("r", r); inputs.property("w", w)
    outputs.dir(dir)
    doLast {
        val f = dir.get().file("measureJsConfig.kt").asFile
        f.parentFile.mkdirs()
        f.writeText(
            """
            |package net.akehurst.language.comparisons.measure
            |
            |const val MEASURE_JS_CORPUS = "$corpus"
            |const val MEASURE_JS_R = $r
            |const val MEASURE_JS_W = $w
            |""".trimMargin()
        )
    }
}
kotlin.sourceSets.matching { it.name == "webTest" }.configureEach { kotlin.srcDir(measureJsConfig) }
tasks.matching { it.name in setOf("jsNodeTest", "jsBrowserTest", "wasmJsNodeTest", "wasmJsBrowserTest") }.configureEach { outputs.upToDateWhen { false } }
