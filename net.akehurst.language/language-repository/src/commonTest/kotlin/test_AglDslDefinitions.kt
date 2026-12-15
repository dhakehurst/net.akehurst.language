/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
package net.akehurst.language.repository

import io.kotest.core.spec.style.FunSpec
import io.kotest.datatest.withData
import net.akehurst.language.api.processor.LanguageObject
import net.akehurst.language.asmTransform.processor.AsmTransform
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.completion.processor.AglCompletion
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.format.processor.AglFormat
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTest
import net.akehurst.language.reference.processor.AglCrossReference
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.processor.AglTypes
import kotlin.test.assertTrue

/**
 * The definitions of AGL's own languages (DSLs) in 'languages/agl/<name>' are copies of the definition strings of the language objects.
 * Each grammar file holds the grammar of the language object, after the grammars it extends or embeds (e.g. Base, Expressions),
 * all in one namespace (the namespace line of each grammar string is left out, a namespace given twice would replace the first),
 * so that the file stands alone; the same for the types file in "api", which holds the types of the Kotlin API of the language (the types file next to the grammar is written for the repository: it holds the types the asm-transform of the repository builds).
 * This test checks that the copies still hold the strings of the language objects, so that they do not drift apart.
 * (The other definition files in those directories are written for the repository, the language objects do not have them yet.)
 */
class test_AglDslDefinitions : FunSpec({

    val languageObjects: List<Pair<String, LanguageObject<*, *>>> = listOf(
        "Base" to AglBase,
        "Expressions" to AglExpressions,
        "Grammar" to AglGrammar,
        "Types" to AglTypes,
        "AsmTransform" to AsmTransform,
        "CrossReferences" to AglCrossReference,
        "Style" to AglStyle,
        "Format" to AglFormat,
        "Completion" to AglCompletion,
        "M2mTransform" to M2mTransform,
        "M2mTransformTest" to M2mTransformTest,
    )

    val foldersWithRealTypes = setOf("Style", "Base", "Expressions", "Completion", "M2mTransformTest", "AsmTransform", "CrossReferences", "Format", "M2mTransform", "Grammar", "Types")

    context("grammar") {
        withData(languageObjects.map { it.first }) { name ->
            val lo = languageObjects.first { it.first == name }.second
            val fileText = rootFs["agl"][name]["grammar.agl-grm"].readString()
            val body = lo.grammarString.lines().filterNot { it.trim() == "namespace ${lo.identity.value.substringBeforeLast('.')}" }.joinToString("\n").trim()
            assertTrue(fileText.contains(body), "languages/agl/$name/grammar.agl-grm does not hold the grammarString of ${lo.identity.value}")
        }
    }
    context("types") {
        // a folder whose types.agl-typ holds the real API types has no api copy any more (David 13 Dec 2026: drop the copies)
        withData(languageObjects.map { it.first }.filter { it !in foldersWithRealTypes }) { name ->
            val lo = languageObjects.first { it.first == name }.second
            val fileText = rootFs["agl"][name]["api"]["types.agl-typ"].readString()
            assertTrue(fileText.contains(lo.typesString.trim()), "languages/agl/$name/api/types.agl-typ does not hold the typesString of ${lo.identity.value}")
        }
    }
})
