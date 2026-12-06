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

package net.akehurst.language.agl.generators

import net.akehurst.language.api.processor.GrammarString
import java.io.File
import kotlin.system.exitProcess

/**
 * Generate a LanguageObject Kotlin source file for each given grammar file.
 *
 * arguments: <outputDirectory> <packageName> <grammarFile.agl-grm>...
 *
 * The object is named after the grammar file (file name without '.agl-grm'),
 * it is written to <outputDirectory>/<package as path>/<objectName>.kt
 */
fun main(args: Array<String>) {
    if (args.size < 3) {
        System.err.println("usage: <outputDirectory> <packageName> <grammarFile.agl-grm>...")
        exitProcess(1)
    }
    val outDir = args[0]
    val packageName = args[1]
    val generator = GenerateLanguageObject()
    val dir = File(outDir, packageName.replace('.', File.separatorChar))
    dir.mkdirs()
    for (grammarFile in args.drop(2)) {
        val file = File(grammarFile)
        val objectName = file.name.substringBefore(".agl-grm")
        val source = generator.generate(packageName, objectName, GrammarString(file.readText()))
        val outFile = File(dir, "$objectName.kt")
        outFile.writeText(source)
        println("Generated ${outFile.path}")
    }
}
