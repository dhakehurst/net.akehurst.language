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

package net.akehurst.language.types.builder

import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.grammar.builder.grammarDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Domain.merge: a namespace both domains contain gets the imports and clones of the definitions of the other (LF12 a) */
class test_DomainMerge {

    @Test
    fun types__shared_namespace__imports_combined_definitions_cloned() {
        val d1 = typesDomain("D1", true) {
            namespace("test", imports = listOf("std")) {
                data("A") {}
            }
        }
        val d2 = typesDomain("D2", true) {
            namespace("test", imports = listOf("std", "other")) {
                data("B") {
                    supertype("A")
                }
            }
        }
        val ns2 = d2.findNamespaceOrNull(QualifiedName("test"))!!
        val b2 = ns2.findOwnedTypeOrNull(SimpleName("B"))!!

        d1.merge(d2)

        val ns1 = d1.findNamespaceOrNull(QualifiedName("test"))!!
        assertNotSame(ns1, ns2)
        assertTrue(ns1.import.contains(Import("other")), ns1.import.toString())
        val b1 = assertNotNull(ns1.findOwnedTypeOrNull(SimpleName("B")))
        assertNotSame(b2, b1)
        assertSame(ns1, b1.namespace)
        // the definition of the other domain is not moved
        assertSame(ns2, b2.namespace)
        assertEquals(setOf("B"), ns2.ownedTypes.map { it.name.value }.toSet())
        assertEquals(setOf("A", "B"), ns1.ownedTypes.map { it.name.value }.toSet())
    }

    @Test
    fun types__namespace_only_in_other__added() {
        val d1 = typesDomain("D1", true) {
            namespace("one") { data("A") {} }
        }
        val d2 = typesDomain("D2", true) {
            namespace("two") { data("B") {} }
        }
        d1.merge(d2)
        assertNotNull(d1.findNamespaceOrNull(QualifiedName("two")))
    }

    @Test
    fun grammar__shared_namespace_with_definitions__error() {
        val d1 = grammarDomain("D1") {
            namespace("test") {
                grammar("A") { concatenation("S") { lit("a") } }
            }
        }
        val d2 = grammarDomain("D2") {
            namespace("test") {
                grammar("B") { concatenation("S") { lit("b") } }
            }
        }
        val e = assertFailsWith<IllegalStateException> { d1.merge(d2) }
        assertTrue(e.message!!.contains("cannot be cloned"), e.message)
        // nothing moved
        assertEquals(listOf("A"), d1.findNamespaceOrNull(QualifiedName("test"))!!.definition.map { it.name.value })
        assertEquals(listOf("B"), d2.findNamespaceOrNull(QualifiedName("test"))!!.definition.map { it.name.value })
    }
}
