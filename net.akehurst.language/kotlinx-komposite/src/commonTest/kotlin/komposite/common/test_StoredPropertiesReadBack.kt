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

package net.akehurst.kotlinx.komposite.common

import net.akehurst.language.asm.simple.AglAsm
import net.akehurst.language.asmTransform.processor.AsmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.asm.BaseDefinitionDefault
import net.akehurst.language.base.asm.BaseNamespaceDefault
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.expressions.processor.set
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.m2mTransform.processor.M2mTransform
import net.akehurst.language.reference.processor.AglCrossReference
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.scope.processor.AglScope
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.processor.AglTypes
import net.akehurst.language.format.processor.AglFormat
import net.akehurst.language.completion.processor.AglCompletion
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A deserialiser constructs an object from its first constructor, then sets its other stored properties.
 * It can only set a property that is read-write (var). So every stored property of a data type must be
 * a parameter of its first constructor or be read-write, otherwise its value is lost on a round trip.
 * A property whose value the Kotlin class computes is derived, not stored.
 */
class test_StoredPropertiesReadBack {

    /**
     * the data types of the namespaces whose names start with [namespacePrefix],
     * except those named ...Abstract: they are abstract Kotlin classes, never constructed by a deserialiser
     */
    private fun dataTypes(typesDomain: TypesDomain, namespacePrefix: String): List<DataType> =
        typesDomain.namespace
            .filter { it.qualifiedName.value.startsWith(namespacePrefix) }
            .flatMap { it.definition }
            .filterIsInstance<DataType>()
            .filterNot { it.name.value.endsWith("Abstract") }

    private fun notReadBack(dataTypes: List<DataType>): List<String> =
        dataTypes
            .flatMap { dt ->
                val ctorParams = dt.constructors.firstOrNull()?.parameters?.map { it.name.value } ?: emptyList()
                dt.type().allResolvedProperty
                    .filter { it.isStored && it.isReadWrite.not() && it.name.value !in ctorParams }
                    .map { "${dt.qualifiedName.value}.${it.name.value}" }
            }
            .distinct()

    private fun check(typesDomain: TypesDomain, namespacePrefix: String) {
        val dataTypes = dataTypes(typesDomain, namespacePrefix)
        assertTrue(dataTypes.isNotEmpty(), "No data types in namespaces '$namespacePrefix*'")
        val notRead = notReadBack(dataTypes)
        assertTrue(notRead.isEmpty(), "Stored properties that are neither a constructor parameter nor var:\n${notRead.joinToString("\n")}")
    }

    @Test
    fun AglBase() = check(AglBase.typesDomain, "net.akehurst.language.base.")

    @Test
    fun AglExpressions() = check(AglExpressions.typesDomain, "net.akehurst.language.expressions.")

    @Test
    fun M2mTransform() = check(M2mTransform.typesDomain, "net.akehurst.language.m2mTransform.")

    @Test
    fun AglAsm() = check(AglAsm.typesDomain, "net.akehurst.language.asm.")

    @Test
    fun AglScope() = check(AglScope.typesDomain, "net.akehurst.language.scope.")

    @Test
    fun AglGrammar() = check(AglGrammar.typesDomain, "net.akehurst.language.grammar.")

    @Test
    fun AglCrossReference() = check(AglCrossReference.typesDomain, "net.akehurst.language.reference.")

    @Test
    fun AglStyle() = check(AglStyle.typesDomain, "net.akehurst.language.style.")

    @Test
    fun AsmTransform() = check(AsmTransform.typesDomain, "net.akehurst.language.asmTransform.")

    @Test
    fun AglTypes() = check(AglTypes.typesDomain, "net.akehurst.language.types.")

    @Test
    fun AglFormat() = check(AglFormat.typesDomain, "net.akehurst.language.formatter.")

    @Test
    fun AglCompletion() = check(AglCompletion.typesDomain, "net.akehurst.language.completion.")

    @Test
    fun M2mTransformTest() = check(M2mTransformTest.typesDomain, "net.akehurst.language.m2mTransformTest.")

    @Test
    fun owned_collection_declared_var_is_set_by_replacing_its_content() {
        // the Kotlin property is a read-only List holding a MutableList; set replaces the content
        val ns = BaseNamespaceDefault(QualifiedName("a.b"), OptionHolderDefault(null, emptyMap()), emptyList())
        val d1 = BaseDefinitionDefault(ns, SimpleName("A"))
        val d2 = BaseDefinitionDefault(ns, SimpleName("B"))
        val pd = (AglBase.typesDomain.findFirstDefinitionOrNull(SimpleName("BaseNamespace")) as DataType)
            .findAllPropertyOrNull(PropertyName("definition"))!!
        pd.set(ns, listOf(d2, d1))
        assertEquals(listOf(d2, d1), ns.definition)
        assertSame(d1, ns.findOwnedDefinitionOrNull(SimpleName("A")))
        assertSame(d2, ns.findOwnedDefinitionOrNull(SimpleName("B")))
    }

}
