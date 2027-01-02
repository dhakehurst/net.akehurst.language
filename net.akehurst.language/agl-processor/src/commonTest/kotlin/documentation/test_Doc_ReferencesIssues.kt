/*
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

package net.akehurst.language.documentation

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.documentation.test_Doc_GettingStarted.Companion.SHAPES_GRAMMAR
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.reference.processor.ReferencesIssues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/** the examples of 5_Documentation/issues/references.md (on the Shapes language): each raises its code */
class test_Doc_ReferencesIssues {

    private companion object {
        val options = Agl.options<Asm, SentenceContext> { semanticAnalysis { sentenceContext(contextAsmSimple()) } }

        fun definitionIssues(references: String): List<LanguageIssue> {
            val pr = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR), referenceStr = CrossReferenceString(references.trimIndent()))
            val proc = pr.processor!!
            proc.crossReferenceDomain // the references definition is processed when first needed
            return (pr.issues.all + proc.allIssues.all).toList()
        }

        fun sentenceIssues(references: String, sentence: String): List<LanguageIssue> {
            val p = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR), referenceStr = CrossReferenceString(references.trimIndent()))
            check(p.issues.errors.isEmpty()) { p.issues.toString() }
            return p.processor!!.process(sentence, options).allIssues.all.toList()
        }

        fun assertHas(definition: LanguageIssueDefinition, issues: List<LanguageIssue>) {
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }

        /** Circle and Square have no identity, only lookup names ('refer-to'): a name twice in one scope is REF-032, not a duplicate (REF-077) */
        val LOOKUP_NAMES_ONLY = """
            namespace example
                references Shapes {
                    refer-to Circle by name
                    refer-to Square by name
                    in Connection {
                        property source refers-to Circle|Square
                        property target refers-to Circle|Square
                    }
                }
        """

        val GOOD = """
            namespace example
                references Shapes {
                    identify Circle by name
                    identify Square by name
                    in Connection {
                        property source refers-to Circle|Square
                        property target refers-to Circle|Square
                    }
                }
        """
    }

    @Test
    fun REF_003() = assertHas(ReferencesIssues.REF_003_DUPLICATE_IN, definitionIssues("""
        namespace example
            references Shapes {
                identify Circle by name
                in Connection { property source refers-to Circle }
                in Connection { property target refers-to Circle }
            }
    """))

    @Test
    fun REF_004() = assertHas(ReferencesIssues.REF_004_DUPLICATE_TYPE_UNION, definitionIssues("""
        namespace example
            references Shapes {
                type-union Shape = Circle|Square
                type-union Shape = Circle
                identify Circle by name
            }
    """))

    @Test
    fun REF_011() = assertHas(ReferencesIssues.REF_011_TYPE_NOT_FOUND, definitionIssues("""
        namespace example
            references Shapes {
                identify Circle by name
                in Connection { property source refers-to Triangle }
            }
    """))

    @Test
    fun REF_045() = assertHas(ReferencesIssues.REF_045_TYPE_IN_EXPRESSION_NOT_FOUND, definitionIssues("""
        namespace example
            references Shapes {
                identify Circle by name as Text
            }
    """))

    @Test
    fun REF_046() = assertHas(ReferencesIssues.REF_046_UNION_ALTERNATIVE_NOT_A_TYPE, definitionIssues("""
        namespace example
            references Shapes {
                refer-to Circle by name as String | name
            }
    """))

    @Test
    fun REF_047() = assertHas(ReferencesIssues.REF_047_OWN_IDENTITY_USED, definitionIssues("""
        namespace example
            references Shapes {
                refer-to Circle by ${'$'}self.${'$'}identity
            }
    """))

    @Test
    fun REF_013() = assertHas(ReferencesIssues.REF_013_PROPERTY_NOT_FOUND, definitionIssues("""
        namespace example
            references Shapes {
                identify Circle by nme
            }
    """))

    @Test
    fun REF_015() = assertHas(ReferencesIssues.REF_015_DUPLICATE_PROPERTY_LINE, definitionIssues("""
        namespace example
            references Shapes {
                identify Circle by name
                identify Square by name
                in Connection {
                    property source refers-to Circle
                    property source refers-to Square
                }
            }
    """))

    @Test
    fun REF_020() = assertHas(ReferencesIssues.REF_020_REFERRING_PROPERTY_NOT_FOUND, definitionIssues("""
        namespace example
            references Shapes {
                identify Circle by name
                in Connection { property sourc refers-to Circle }
            }
    """))

    @Test
    fun REF_032() = assertHas(ReferencesIssues.REF_032_ALREADY_IN_SCOPE, sentenceIssues(LOOKUP_NAMES_ONLY, "circle c circle c"))

    @Test
    fun REF_077() = assertHas(ReferencesIssues.REF_077_DUPLICATE_IDENTITY, sentenceIssues(GOOD, "circle c circle c"))

    @Test
    fun REF_037() = assertHas(ReferencesIssues.REF_037_NOT_RESOLVED, sentenceIssues(GOOD, "circle c connect c to x"))

    @Test
    fun REF_026() {
        val p = Agl.processorFromStringSimple(GrammarString(SHAPES_GRAMMAR), referenceStr = CrossReferenceString(GOOD.trimIndent())).processor!!
        assertHas(ReferencesIssues.REF_026_NO_CONTEXT, p.process("circle c").allIssues.all.toList())
    }
}
