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

package net.akehurst.language.types.asm

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * A type found by its simple name is searched for in the namespace's own types, then its imports, then the other namespaces
 * of the domain, 'std' last (5_Documentation/dsl/types.md). The types semantic analyser finds types this way, so the
 * types (TypeInstance.resolvedDefinitionOrNull) must too: e.g. 'List' without 'import std'.
 */
class test_TypeLookupWithoutImport {

    private companion object {
        fun domain(text: String): TypesDomain {
            val res = TypesDomainSimple.fromString(SimpleName("Test"), SentenceContextAny(), TypesString(text.trimIndent()))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            return res.asm!!
        }

        fun TypesDomain.ns(name: String): TypesNamespace = findNamespaceOrNull(QualifiedName(name))!!
        fun TypesDomain.def(name: String) = findFirstDefinitionByPossiblyQualifiedNameOrNull(name.asPossiblyQualifiedName)!!
    }

    @Test
    fun std_type_without_import_std() {
        val td = domain(
            """
            namespace drawing
              data Drawing { cmp val discs: List<Disc> }
              data Disc { constructor(val label: String) }
            """
        )
        val discs = td.def("drawing.Drawing").findAllPropertyOrNull(PropertyName("discs"))!!
        assertSame(StdLibDefault.List, discs.typeInstance.resolvedDefinitionOrNull)
        assertSame(td.def("drawing.Disc"), discs.typeInstance.typeArguments[0].type.resolvedDefinitionOrNull)
        val label = td.def("drawing.Disc").findAllPropertyOrNull(PropertyName("label"))!!
        assertSame(StdLibDefault.String.resolvedDefinition, label.typeInstance.resolvedDefinitionOrNull)
    }

    @Test
    fun std_type_without_import_std__found_via_domain() {
        val td = domain(
            """
            namespace drawing
              data Drawing { cmp val discs: List<Disc> }
              data Disc { }
            """
        )
        assertSame(StdLibDefault.List, td.findTypeDefinitionOrNull(td.ns("drawing"), SimpleName("List")))
    }

    @Test
    fun type_of_other_namespace_without_import() {
        val td = domain(
            """
            namespace a
              data A { cmp val b: B }
            namespace b
              data B { }
            """
        )
        val b = td.def("a.A").findAllPropertyOrNull(PropertyName("b"))!!
        assertSame(td.def("b.B"), b.typeInstance.resolvedDefinitionOrNull)
        assertSame(td.def("b.B"), td.findTypeDefinitionOrNull(td.ns("a"), SimpleName("B")))
    }

    @Test
    fun own_namespace_type_hides_std_type() {
        val td = domain(
            """
            namespace a
              data Type { }
              data A { cmp val t: Type }
            """
        )
        val t = td.def("a.A").findAllPropertyOrNull(PropertyName("t"))!!
        assertSame(td.def("a.Type"), t.typeInstance.resolvedDefinitionOrNull)
    }

    @Test
    fun other_namespace_type_hides_std_type() {
        val td = domain(
            """
            namespace a
              data A { cmp val t: Type }
            namespace k
              data Type { }
            """
        )
        val t = td.def("a.A").findAllPropertyOrNull(PropertyName("t"))!!
        assertSame(td.def("k.Type"), t.typeInstance.resolvedDefinitionOrNull)
    }

    @Test
    fun reading_a_list_property_by_reflection_without_import_std() {
        // as reported: reading the property threw "Cannot resolve TypeDefinition 'List', not found in namespace 'drawing'"
        val td = domain(
            """
            namespace drawing
              data Drawing { cmp val discs: List<Disc> }
              data Disc { }
            """
        )
        val am = ObjectGraphAccessorMutatorByReflection(td, IssueHolder(), LocationMapDefault())
        val discs = td.def("drawing.Drawing").findAllPropertyOrNull(PropertyName("discs"))!!
        val value = am.toTypedObject(emptyList<Any>(), discs.typeInstance)
        assertSame(StdLibDefault.List, value.type.resolvedDefinitionOrNull)
        assertEquals("Disc", value.type.typeArguments[0].type.typeName.value)
    }

    @Test
    fun analysis_check_same_with_and_without_import_std() {
        // a check on the property's type (here: a Pair can't hold an object with identity, TYP-040)
        // gives the same result with and without 'import std', in the types definition of a language
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                sentence = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        fun errors(imp: String): List<String> {
            val typesStr = "namespace test.Test\n$imp\n  data Item { }\n  data A { cmp val p: Pair<String, Item> }"
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val proc = pr.processor ?: return pr.issues.errors.map { "${it.code?.value}: ${it.message}" }
            proc.typesDomain
            return (pr.issues.errors + proc.allIssues.errors).map { "${it.code?.value}: ${it.message}" }
        }
        val withImport = errors("  import std")
        val without = errors("")
        assertEquals(listOf("TYP-040"), withImport.map { it.substringBefore(':') }, withImport.toString())
        // the messages differ only in how they print 'String' ('std.String' when std is not imported)
        assertEquals(withImport.map { it.substringBefore(':') }, without.map { it.substringBefore(':') }, without.toString())
    }
}
