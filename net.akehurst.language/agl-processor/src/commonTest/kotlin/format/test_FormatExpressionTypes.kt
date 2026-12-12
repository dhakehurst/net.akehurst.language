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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.format.asm.FormatDomainDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** EP54 (strong typing): the expressions of a format rule are typed statically on the rule's type, an untypable one is a warning */
class test_FormatExpressionTypes {

    private val types = typesDomain("Test", true) {
        namespace("test") {
            data("Base") {
                propertyOf(setOf(VAL, STR), "name", "String")
                propertyOf(setOf(VAL, STR), "items", "List") { typeArgument("String") }
            }
            data("Sub") {
                supertype("Base")
                propertyOf(setOf(VAL, STR), "extra", "String")
            }
        }
    }

    private fun warnings(rules: String): List<String> {
        val res = FormatDomainDefault.fromString(contextFromTypesDomain(types), FormatString("namespace test\nformat T {\n$rules\n}"))
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        return res.allIssues.warnings.map { it.message }
    }

    @Test
    fun known_properties_no_warning() {
        assertEquals(emptyList(), warnings($$"""Base -> "$name $[items sep ', '] ${name.length}$EOL" """))
    }

    @Test
    fun unknown_property_in_template() {
        val w = warnings($$"""Base -> "$nme" """)
        assertEquals(1, w.size, w.joinToString("\n"))
        assertTrue(w[0].contains("'nme'") && w[0].contains("'Base'"), w[0])
    }

    @Test
    fun unknown_list_in_template() {
        val w = warnings($$"""Base -> "$[itms sep ', ']" """)
        assertEquals(1, w.size, w.joinToString("\n"))
        assertTrue(w[0].contains("'itms'"), w[0])
    }

    @Test
    fun unknown_property_in_embedded_expression() {
        val w = warnings($$"""Base -> "${name.nope}" """)
        assertEquals(1, w.size, w.joinToString("\n"))
        assertTrue(w[0].contains("'nope'"), w[0])
    }

    @Test
    fun property_of_subtype_only_needs_cast() {
        assertEquals(1, warnings($$"""Base -> "$extra" """).size)
        assertEquals(emptyList(), warnings($$"""Base -> "${($self as Sub).extra}" """))
        assertEquals(emptyList(), warnings($$"""Sub -> "$extra $name" """))
    }

    @Test
    fun unknown_property_in_when_condition() {
        val w = warnings($$"""Base -> when { flag -> "a" else -> "b" }""")
        assertEquals(1, w.size, w.joinToString("\n"))
        assertTrue(w[0].contains("'flag'"), w[0])
    }

    @Test
    fun template_nested_in_when() {
        // a template in a 'when' option is a String, its expressions are typed (was an exception)
        assertEquals(emptyList(), warnings($$"""Base -> when { name == 'x' -> "a ${name}" else -> "b" }"""))
        val w = warnings($$"""Base -> when { name == 'x' -> "a ${nme}" else -> "b $[itms sep ',']" }""")
        assertEquals(2, w.size, w.joinToString("\n"))
        assertTrue(w[0].contains("'nme'") && w[1].contains("'itms'"), w.joinToString("\n"))
    }

    @Test
    fun template_nested_in_ternary() {
        assertEquals(emptyList(), warnings($$"""Base -> name == 'x' ? "a $name" : "b" """))
        assertEquals(1, warnings($$"""Base -> name == 'x' ? "a $nme" : "b" """).size)
    }

}
