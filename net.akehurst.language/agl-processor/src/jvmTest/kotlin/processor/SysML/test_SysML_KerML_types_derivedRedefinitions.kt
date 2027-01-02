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
package net.akehurst.language.agl.processor.SysML

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.KerML.KerML_metamodel
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypesDomain
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * DP2 (David 21 Dec 2026): an inherited property that the KerML/SysML metamodel redefines with a derived property is derived
 * in the redefining type (and the types below it), e.g. OwningMembership::ownedMemberName {redefines memberName}.
 * An implementation may compute it, so agl must not read it as a stored property.
 */
class test_SysML_KerML_types_derivedRedefinitions {

    private companion object {
        val FILES = listOf(
            "KerML/v1.0_2026-04/languages/agl-metamodel", "KerML/v1.0_2026-04/languages/std-metamodel",
            "SysML/v2.0_2026-04/languages/agl-metamodel", "SysML/v2.0_2026-04/languages/std-metamodel",
            "KerML/v1.1_2026-09/languages/agl-metamodel", "KerML/v1.1_2026-09/languages/std-metamodel",
            "SysML/v2.1_2026-09/languages/agl-metamodel", "SysML/v2.1_2026-09/languages/std-metamodel",
        )

        // type -> property -> derived?
        val EXPECTED = mapOf(
            "KerML.Root.Namespaces.Membership" to mapOf("memberName" to false, "memberShortName" to false, "memberElement" to false, "source" to true, "target" to false),
            "KerML.Root.Namespaces.OwningMembership" to mapOf("memberName" to true, "memberShortName" to true, "memberElement" to true, "source" to true, "target" to true),
            "KerML.Core.Types.FeatureMembership" to mapOf("memberName" to true, "memberShortName" to true, "memberElement" to true),
            "KerML.Kernel.Connectors.Connector" to mapOf("source" to true, "target" to true),
            "KerML.Root.Dependencies.Dependency" to mapOf("source" to false, "target" to false),
            "KerML.Core.Types.Specialization" to mapOf("general" to false, "specific" to false),
        )
        val EXPECTED_SYSML = mapOf(
            "SysML.Systems.Requirements.RequirementConstraintMembership" to mapOf("memberName" to true, "memberShortName" to true),
            "SysML.Systems.Connections.BindingConnectorAsUsage" to mapOf("source" to true, "target" to true),
            "SysML.Systems.DefinitionAndUsage.Usage" to mapOf("isVariable" to true),
        )

        fun typesDomain(dir: String): TypesDomain {
            val d = File("../language-repository/languages/$dir")
            // a SysML metamodel variant without types of its own ('std-metamodel', and 'agl-metamodel' of v2.0): they come with the KerML references that its references extend
            val res = when {
                dir.startsWith("SysML/") && File(d, "types.agl-typ").exists().not() -> KerML_metamodel.sysmlProcessor(dir.split("/")[1], dir.split("/").last())
                else -> Agl.processorFromStringSimple(
                    GrammarString(File(d, "grammar.agl-grm").readText()),
                    typeStr = TypesString(File(d, "types.agl-typ").readText()),
                    transformStr = AsmTransformString(File(d, "transform.agl-trf").readText()),
                )
            }
            assertTrue(res.issues.errors.isEmpty(), "$dir: ${res.issues}")
            return res.processor!!.typesDomain
        }
    }

    @Test
    fun derived_redefinitions__derived_in_the_redefining_type_and_below() {
        for (dir in FILES) {
            val td = typesDomain(dir)
            val expected = if (dir.startsWith("SysML")) EXPECTED + EXPECTED_SYSML else EXPECTED
            for ((typeName, props) in expected) {
                val t = td.findTypeByQualifiedNameOrNull(QualifiedName(typeName)) ?: fail("$dir: type '$typeName' not found")
                val ti = t.type()
                for ((pn, derived) in props) {
                    val p = ti.findAllResolvedPropertyOrNull(PropertyName(pn)) ?: fail("$dir: property '$typeName.$pn' not found")
                    assertEquals(derived, p.isDerived, "$dir: '$typeName.$pn' derived")
                }
            }
        }
    }
}
