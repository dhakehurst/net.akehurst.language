package net.akehurst.language.base.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.base.api.Domain
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class test_AglBase {

    @Test
    fun test_typeModel() {
        val actual = AglBase.typesDomain

        assertNotNull(actual)
        val ns = actual.findFirstDefinitionByNameOrNull(SimpleName("NamespaceDefault"))
        assertNotNull(ns)
        assertEquals("net.akehurst.language.base.asm.NamespaceDefault",ns.qualifiedName.value)
        val ns__def = ns.findAllPropertyOrNull(PropertyName("_definition"))
        assertNotNull(ns__def)

        val tm = typesDomain("Test",true,actual.namespace) {
            namespace("test") {
                data("TestDefinition")
            }
        }
        val tDef = tm.findFirstDefinitionByNameOrNull(SimpleName("TestDefinition"))
        assertNotNull(tDef)
        assertEquals("TestDefinition",tDef.name.value)
        val nsOfTDef = ns.type(listOf(tDef.type().asTypeArgument))

        val resProp = nsOfTDef.allResolvedProperty[PropertyName("_definition")]
        assertNotNull(resProp)
        assertEquals("Map",resProp.typeInstance.typeName.value)
        assertEquals(2, resProp.typeInstance.typeArguments.size)
        assertEquals("SimpleName",resProp.typeInstance.typeArguments[0].type.typeName.value)
        assertEquals("DefinitionDefault",resProp.typeInstance.typeArguments[1].type.typeName.value)
    }


    @Test
    fun s() {
        val str = "a.b.c.d"
        val pqn = str.asPossiblyQualifiedName
        assertTrue(pqn is QualifiedName)
    }

    @Test
    fun process_with_semantic_analysis() {
        val text = """
            namespace a.b
              import x.y
              definition D1
              definition D2
            namespace c
              definition E
        """.trimIndent()
        val res = Agl.registry.agl.base.processor!!.process(text)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertNotNull(res.asm)
    }

    @Test
    fun asString_with_definitions_round_trip() {
        val text = """
            namespace a.b
              import x.y
              definition D1
              definition D2
            namespace c
              definition E
        """.trimIndent()
        val proc = Agl.registry.agl.base.processor!!
        val res1 = proc.process(text)
        assertTrue(res1.allIssues.errors.isEmpty(), res1.allIssues.toString())
        val str = (res1.asm as Domain<*, *>).asString()
        assertEquals(text, str)
        val res2 = proc.process(str)
        assertTrue(res2.allIssues.errors.isEmpty(), res2.allIssues.toString())
        assertEquals(str, (res2.asm as Domain<*, *>).asString())
    }
}
