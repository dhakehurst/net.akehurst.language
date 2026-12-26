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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.UnionType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * A types definition imports a namespace that only exists because the asm transform creates it
 * ('#create-missing-types'): the import resolves to the created namespace.
 * An import that names no namespace of the types definition, the grammar or the transform is an error (not an exception).
 */
class test_AsmTransformSemanticAnalyser_importCreatedNamespace {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Common {
                skip leaf WS = "\s+" ;
                reference = NAME ;
                leaf NAME = "[A-Za-z]+" ;
            }
            grammar Struct : Common {
                unit = stmt* ;
                stmt = entity | interface | use ;
                entity = 'entity' NAME ';' ;
                interface = 'interface' NAME ';' ;
                use = 'use' reference ';' ;
            }
        """.trimIndent()

        val TRANSFORM = """
            #create-missing-types
            #override-default-transform
            namespace test
            asm-transform Common {
                reference: Reference() { to := child[0] as String }
            }
            asm-transform Struct : Common {
                entity: Entity() { identity := child[1] as String }
                interface: Interface() { identity := child[1] as String }
                use: Use() { target := child[1] as Reference }
            }
        """.trimIndent()

        // namespace 'test.Struct' is not in the types definition, its types are created by the transform
        val TYPES = """
            #override-default-types
            namespace test.Common
              import std
              import test.Struct
              data Reference { val to: String }
              union Target { Entity | Interface }
        """.trimIndent()
    }

    @Test
    fun types_import_namespace_created_by_transform() {
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(TRANSFORM))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        val target = proc.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("test.Common.Target"))
        assertTrue(proc.allIssues.errors.isEmpty(), proc.allIssues.toString())
        assertTrue(target is UnionType, "Target: $target")
        assertEquals(
            listOf("test.Struct.Entity", "test.Struct.Interface"),
            target.alternatives.map { it.resolvedDefinitionOrNull?.qualifiedName?.value }
        )
    }

    @Test
    fun types_import_namespace_that_does_not_exist() {
        val types = """
            #override-default-types
            namespace test.Common
              import std
              import test.Unknown
              data Reference { val to: String }
        """.trimIndent()
        val pr = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(types), transformStr = AsmTransformString(TRANSFORM))
        assertTrue(pr.issues.errors.isEmpty(), pr.issues.toString())
        val proc = pr.processor!!
        proc.typesDomain // builds the types (and transform) domain
        val errors = proc.allIssues.errors.filter { it.message.contains("Import 'test.Unknown' in namespace 'test.Common' is not found") }
        assertEquals(1, errors.size, proc.allIssues.toString())
        val error = errors[0]
        assertEquals(2, error.location?.line, error.toString()) // the namespace, line 1 is the option
    }
}
