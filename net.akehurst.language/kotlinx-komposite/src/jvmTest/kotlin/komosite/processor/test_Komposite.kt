/**
 * Copyright (C) 2019 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.kotlinx.komposite.processor

import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.base.api.asQualifiedName
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class test_Komposite {

    class Data(val sourceFileName: String, val fileContent: String) {
        override fun toString(): String = this.sourceFileName
    }

    companion object {
        val processor = Komposite.processor()

        val sourceFiles = listOf(
            "komposite/empty.komposite",
            "komposite/emptyNamespace.komposite",
            "komposite/emptyDeclaration.komposite",
            "komposite/properties.komposite",
            "komposite/namespaces.komposite"
        )

        @JvmStatic
        fun testDataProvider(): Collection<Data> = sourceFiles.map { sourceFile ->
            val stream = assertNotNull(test_Komposite::class.java.classLoader.getResourceAsStream(sourceFile), "resource not found: $sourceFile")
            Data(sourceFile, stream.reader().readText())
        }

        fun content(sourceFile: String) = testDataProvider().first { it.sourceFileName == sourceFile }.fileContent
    }

    @ParameterizedTest
    @MethodSource("testDataProvider")
    fun parse(data: Data) {
        val result = processor.parse(data.fileContent)
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        assertNotNull(result.sppt)
    }

    @ParameterizedTest
    @MethodSource("testDataProvider")
    fun process(data: Data) {
        val result = processor.process(data.fileContent)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm)
    }

    @Test
    fun properties_characteristics() {
        val result = processor.process(content("komposite/properties.komposite"))
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        val td = assertNotNull(result.asm!!.findTypeByQualifiedNameOrNull("a.b.c.C".asQualifiedName), "type a.b.c.C not found")
        val owned = assertNotNull(td.findAllPropertyOrNull(PropertyName("owned")))
        val referred = assertNotNull(td.findAllPropertyOrNull(PropertyName("referred")))
        val ignored = assertNotNull(td.findAllPropertyOrNull(PropertyName("ignored")))
        assertEquals(true to false, owned.isComposite to owned.isReference)
        assertEquals(false to true, referred.isComposite to referred.isReference)
        assertEquals(false to false, ignored.isComposite to ignored.isReference)
    }

    @Test
    fun namespaces() {
        val result = processor.process(content("komposite/namespaces.komposite"))
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())
        assertNotNull(result.asm!!.findTypeByQualifiedNameOrNull("a.b.A".asQualifiedName), "type a.b.A not found")
        assertNotNull(result.asm!!.findTypeByQualifiedNameOrNull("c.d.D".asQualifiedName), "type c.d.D not found")
    }

}
