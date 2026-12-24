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

package net.akehurst.language.types.asm

import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * A type is written with its simple name where its namespace is imported and the name finds it (TP20/21).
 * A deserialised domain may hold namespaces whose imports are not resolved, or a copy of a type, so the check
 * compares qualified names, and an import that is not resolved hides nothing (editor serialisation round trip).
 */
class test_TypeSignature_simpleName {

    @Test
    fun std_type_in_namespace_importing_std__resolved() {
        val dom = TypesDomainSimple(SimpleName("test"))
        val ns = TypesNamespaceSimple(QualifiedName("test"), import = listOf(Import("std")))
        dom.addNamespace(StdLibDefault)
        dom.addNamespace(ns)
        dom.resolveImports()
        assertEquals("String", StdLibDefault.String.signature(ns, 0))
        assertEquals("List<String>", StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).signature(ns, 0))
    }

    @Test
    fun std_type_in_namespace_importing_std__imports_not_resolved() {
        val ns = TypesNamespaceSimple(QualifiedName("test"), import = listOf(Import("std")))
        assertEquals("String", StdLibDefault.String.signature(ns, 0))
        assertEquals("List<String>", StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).signature(ns, 0))
    }

    @Test
    fun std_type_hidden_by_owned_type__qualified() {
        val dom = TypesDomainSimple(SimpleName("test"))
        val ns = TypesNamespaceSimple(QualifiedName("test"), import = listOf(Import("std")))
        dom.addNamespace(StdLibDefault)
        dom.addNamespace(ns)
        ns.createOwnedDataTypeNamed(SimpleName("String"))
        assertEquals("test.String", ns.findOwnedTypeOrNull(SimpleName("String"))?.qualifiedName?.value)
        dom.resolveImports()
        assertEquals("std.String", StdLibDefault.String.signature(ns, 0))
    }

    @Test
    fun std_type_not_imported__qualified() {
        val ns = TypesNamespaceSimple(QualifiedName("test"))
        assertEquals("std.String", StdLibDefault.String.signature(ns, 0))
    }
}
