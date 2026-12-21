plugins {
    id("project-conventions")
    //alias(libs.plugins.reflex)
}

dependencies {

}

kotlin {
    compilerOptions {
        freeCompilerArgs.add("-Xmulti-dollar-interpolation")
        freeCompilerArgs.add("-Xes-long-as-bigint")
    }

    js("js") {
        binaries.library()
        compilations["main"].packageJson {
            customField(
                "author", mapOf(
                    "name" to "Dr. David H. Akehurst",
                    "email" to "dr.david.h@akehurst.net",
                    "url" to "https://medium.com/@dr.david.h.akehurst"
                )
            )
            customField("license", "Apache-2.0")
            customField("keywords", listOf("parser", "grammar", "langauge", "dsl", "agl"))
            customField("homepage", "https://github.com/dhakehurst/net.akehurst.language")
            customField("description:", "Generic Language (DSL) support, (parser, syntax-analyser, formatter, processor, etc), built using Kotlin multiplatform")
        }
    }

   // macosArm64()

    sourceSets {
        commonMain {
            dependencies {
                api(project(":agl-base-api"))
                api(project(":agl-parser"))
                api(project(":agl-regex"))

                api(libs.nak.kotlinx.utils) // needed for asyncLazy
                api(libs.nak.kotlinx.collections) // needed for topologicalSort, OrderedSet
                api(libs.nak.kotlinx.reflect) // needed for KotlinxReflect generated code
                api(libs.nak.kotlinx.filesystem.api) // needed for Agl.registerLanguage (folders of definition files)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.kotest.framework.engine)
            }
        }

        commonTest.configure {
            // add language repository so we can test the grammars with specific sentences here
            resources.srcDir(projectDir.resolve("../language-repository/languages"))
        }
        jvmMain {
            dependencies {
                implementation(libs.kotlinx.coroutines.core)
            }
        }
        jvmTest {
            dependencies {
                implementation(kotlin("reflect")) // test_M2mTransform_typesMatchKotlin compares the types with the Kotlin classes
            }
        }
    }
}

// JS export (JA1, David 2026-12-09): JS users get Agl, the processors, their results and the core domain API.
// Declarations listed here cannot be exported and are Kotlin-only on purpose:
// DSL-marker annotations, Kotlin DSL builders (JS users write the DSL strings instead) and processor internals.
exportPublic {
    excludePatterns.set(
        listOf(
            // DSL-marker annotations
            "net.akehurst.language.agl.expressions.processor.ExpressionsDslMarker",
            "net.akehurst.language.agl.format.builder.FormatModelDslMarker",
            "net.akehurst.language.agl.m2mTransform.testing.M2MTransformTestSuitDslMarker",
            "net.akehurst.language.agl.processor.LanguageProcessorConfigurationDslMarker",
            "net.akehurst.language.agl.processor.ProcessOptionsDslMarker",
            "net.akehurst.language.agl.simple.ContextSimpleDslMarker",
            "net.akehurst.language.asm.builder.AsmSimpleBuilderMarker",
            "net.akehurst.language.asmTransform.builder.AsmTransformModelDslMarker",
            "net.akehurst.language.completion.builder.CompletionDomainDslMarker",
            "net.akehurst.language.grammar.builder.GrammarBuilderMarker",
            "net.akehurst.language.m2mTransform.builder.M2mModelDslMarker",
            "net.akehurst.language.reference.builder.CrossReferenceModelBuilderMarker",
            "net.akehurst.language.style.builder.StyleModelDslMarker",
            "net.akehurst.language.types.builder.TypeModelDslMarker",
            // Kotlin DSL builders
            "net.akehurst.language.agl.expressions.processor.CustomFunctionBuilder",
            "net.akehurst.language.asm.builder.AsmElementSimpleBuilder",
            "net.akehurst.language.grammar.builder.ChoiceItemBuilder",
            "net.akehurst.language.grammar.builder.ConcatenationItemBuilder",
            "net.akehurst.language.grammar.builder.SimpleItemsBuilder",
            "net.akehurst.language.grammarTypemodel.builder.GrammarTypeNamespaceBuilder",
            "net.akehurst.language.types.builder.ConstructorBuilder",
            "net.akehurst.language.types.builder.ConstructorBuilder.Companion.ConstructorInfo",
            "net.akehurst.language.types.builder.MethodParameterBuilder",
            "net.akehurst.language.types.builder.TypeNamespaceBuilder",
            // processor internals
            "net.akehurst.language.agl.m2mTransform.processor.interpreter.M2mPatternExecutorCombined",
            "net.akehurst.language.agl.processor.addDefinitions",
            "net.akehurst.language.agl.processor.contextFromLanguageDefinition",
            "net.akehurst.language.agl.processor.contextFromLanguageObject",
            "net.akehurst.language.agl.simple.SemanticAnalyserSimple.Companion",
            "net.akehurst.language.completion.processor.CompletionProviderFromDomain.Companion",
            "net.akehurst.language.expressions.processor.<get-clazz>",
            "net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined",
            "net.akehurst.language.format.processor.FormatterOverTypedObject",
            "net.akehurst.language.m2mTransform.processor.M2mTransformExecution",
            "net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterCombined.Companion",
            "net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterHelpers",
            "net.akehurst.language.objectgraph.api.first",
            "net.akehurst.language.objectgraph.api.firstSuspend",
            "net.akehurst.language.objectgraph.api.traceStep",
            "net.akehurst.language.objectgraph.api.withTypeCache",
        )
    )
}
/*
//  since change in Kotlin compiler, can't see transitive deps in module (without additional work yet done
// thus we get each module to generate KotlinxReflect for itself - to fix in future FIXME
kotlinxReflect {
    forReflectionMain.set(
        listOf(
            "net.akehurst.language.base.**",
            "net.akehurst.language.grammar.**",
            "net.akehurst.language.style.**",
            "net.akehurst.language.types.**",
            "net.akehurst.language.grammarTypemodel.**",
            "net.akehurst.language.asm.**",
            "net.akehurst.language.expressions.**",
            "net.akehurst.language.reference.**",
            "net.akehurst.language.scope.**",
            "net.akehurst.language.api.semanticAnalyser.SentenceContext",

            "net.akehurst.language.api.processor.**",
            "net.akehurst.language.agl.processor.**",
            "net.akehurst.language.agl.simple.ContextWithScope",
            "net.akehurst.language.agl.simple.NULL_SENTENCE_IDENTIFIER",
            "net.akehurst.language.agl.simple.CreateScopedItemDefault",
            "net.akehurst.language.agl.simple.ResolveScopedItemDefault",
            "net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault",
            "net.akehurst.language.agl.semanticAnalyser.**"
        )
    )
}
*/
/*
exportPublic {
    exportPatterns.set(
        listOf(
            "net.akehurst.language.agl.Agl",
            "net.akehurst.language.api.**",
            "net.akehurst.language.base.api.**",
            "net.akehurst.language.base.asm.**",
            "net.akehurst.language.grammar.api.**",
            "net.akehurst.language.grammar.asm.**",
            "net.akehurst.language.style.api.**",
            "net.akehurst.language.style.asm.**",

            "net.akehurst.language.types.api.**",
            "net.akehurst.language.agl.regex.**",
            "net.akehurst.language.agl.scanner.**",
            "net.akehurst.language.agl.processor.**",
            "net.akehurst.language.agl.language.**",
            "net.akehurst.language.typemodel.simple.**",
            "net.akehurst.language.asm.simple.**",
            "net.akehurst.language.agl.syntaxAnalyser.**",
            "net.akehurst.language.agl.semanticAnalyser.**",
            "net.akehurst.language.agl.sppt.**",
            "net.akehurst.language.agl.grammarTypeModel.**"
//            "net.akehurst.language.agl.default.**"
        )
    )
}
*/


/*
jacoco {
    toolVersion = "0.8.5"
}
tasks.jvm8Test {
    finalizedBy(tasks.jacocoTestReport) // report is always generated after tests run
}
tasks.withType<JacocoReport>{
    val coverageSourceDirs = arrayOf("src/commonMain", "src/jvm8Main")
    val classFiles = File("${buildDir}/classes/kotlin/jvm8/").walkBottomUp().toSet()

    classDirectories.setFrom(classFiles)
    sourceDirectories.setFrom(files(coverageSourceDirs))
    executionData.setFrom(files("${buildDir}/jacoco/jvm8Test.exec"))
    reports {
        xml.isEnabled = true
        html.isEnabled = true
    }
}

*/