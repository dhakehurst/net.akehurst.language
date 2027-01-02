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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Reference DSL 'visibility' given by an enum value (EP61: an enum value without a Kotlin enum class carries its type),
 * as in a metamodel whose visibility is an enumeration (e.g. VisibilityKind), not a String.
 */
class test_ReferenceResolverSimple_enumVisibility {

    private companion object {
        val grammarStr = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = package* ;
                package = 'package' ID '{' member* '}' ;
                member = def | use | allImport ;
                def = vis 'def' ID ;
                use = 'use' ID ':' ID ;
                allImport = vis 'import' ID ;
                vis = 'private' | 'public' ;
                leaf ID = "[A-Za-z]+" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace test.model
              import std
              enum VisibilityKind { private, public }
              data Unit { cmp var package: List<Package> }
              data Package { var id: String  cmp var member: List<Member> }
              data Member { }
              data Def : Member { var visibility: VisibilityKind  var id: String }
              data Use : Member { var id: String  ref var type: Def }
              data AllImport : Member { var visibility: VisibilityKind  ref var package: Package }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { package := children as List<Package> }
                package: Package() { id := child[1]  member := with(child[3]) children as List<Member> }
                member: child[0] as Member
                def: Def() { visibility := child[0]  id := child[2] }
                use: Use() { id := child[1]  &type := child[3] }
                allImport: AllImport() { visibility := child[0]  &package := child[2] }
                vis: child[0].toEnum<VisibilityKind>() as VisibilityKind
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace test
                references model {
                    refer-to Package by id
                    refer-to Def by id visibility visibility
                    refer-to Use by id
                    scope Package {
                        import forall member of-type AllImport members-of package visibility visibility
                    }
                    in Use { property type refers-to Def }
                    in AllImport { property package refers-to Package }
                }
            """.trimIndent()
        )
        val processor = Agl.processorFromStringSimple(
            grammarStr, typeStr = typesStr, transformStr = transformStr, referenceStr = referenceStr
        ).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun test(sentence: String, expectedErrors: List<String> = emptyList()) {
            val result = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
            assertTrue(result.allIssues.errors.none { it.phase.name != "SEMANTIC_ANALYSIS" }, result.allIssues.toString())
            assertEquals(expectedErrors, result.allIssues.errors.map { it.message }, result.asm?.asString())
        }
    }

    @Test
    fun public_member_imported() = test("package A { public def X } package B { public import A use u : X }")

    @Test
    fun private_member_not_imported() = test(
        "package A { private def X } package B { public import A use u : X }",
        listOf("Reference 'X' not resolved, to type(s) [Def] in scope '/B'")
    )

    @Test
    fun private_import_not_seen_from_outside() = test(
        "package A { public def X } package B { private import A } package C { public import B use u : X }",
        listOf("Reference 'X' not resolved, to type(s) [Def] in scope '/C'")
    )
}
