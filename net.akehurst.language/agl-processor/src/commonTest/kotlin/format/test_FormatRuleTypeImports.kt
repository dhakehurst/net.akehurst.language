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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.format.asm.FormatDomainDefault
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The type of a format rule written with a simple name is the one visible from the format's namespace:
 * the namespaces it imports are searched first (in order), not the first type of that name in any namespace.
 */
class test_FormatRuleTypeImports {

    private val types = typesDomain("Test", true) {
        namespace("a") {
            data("Item") {
                constructor_ { parameter(setOf(VAL, STR), "label", "String") }
            }
        }
        namespace("b") {
            data("Item") {
                constructor_ { parameter(setOf(VAL, STR), "name", "String") }
            }
        }
    }

    private val FORMAT = $$"""
        namespace test
          import b
        format T {
          Item -> "item $name"
        }
    """.trimIndent()

    @Test
    fun rule_type_from_imported_namespace_has_no_issues() {
        val res = FormatDomainDefault.fromString(contextFromTypesDomain(types), FormatString(FORMAT))
        assertTrue(res.allIssues.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun rule_type_from_imported_namespace_formats() {
        val fd = FormatDomainDefault.fromString(contextFromTypesDomain(types), FormatString(FORMAT)).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val issues = IssueHolder(LanguageProcessorPhase.FORMAT)
        val og = objectGraphSimpleAsm(types, null, issues, LocationMapDefault())
        val item = og.createStructureValue(QualifiedName("b.Item"), mapOf("name" to og.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "x")))
        val res = FormatterOverTypedObject(fd, og).formatSelf("test.T".asPossiblyQualifiedName, item.self)
        assertTrue(res.issues.isEmpty(), res.issues.toString())
        assertEquals("item x", res.sentence)
    }
}
