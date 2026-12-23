package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.agl.simple.contextAsmSimpleWithAsmPath
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class test_AglGrammar {

    @Test
    fun identity() {
        assertEquals("net.akehurst.language.Grammar", AglGrammar.identity.value)
    }

    @Test
    fun process_grammarString_EQ_grammarModel() {
        val res = Agl.registry.agl.grammar.processor!!.process(
            AglBase.grammarString + "\n" + AglGrammar.grammarString,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars(Agl.registry))
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        // Base and AglGrammar are both in namespace net.akehurst.language, so the result holds both grammars
        val actual = res.asm!!.findDefinitionByQualifiedNameOrNull(AglGrammar.defaultTargetGrammar.qualifiedName)!!.asString()
        val expected = AglGrammar.defaultTargetGrammar.asString()

        assertEquals(expected, actual)
    }

    @Test
    fun process_typesString_EQ_typesModel() {
        val res = Agl.registry.agl.types.processor!!.process(
           AglBase.typesString + "\n" +
            AglGrammar.typesString,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextAsmSimpleWithAsmPath())
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        res.asm!!.addNamespace(StdLibDefault)
        res.asm!!.resolveImports()
        val actual = res.asm!!.asString()
        val expected = AglGrammar.typesDomain.asString()

        assertEquals(expected, actual)
    }

    @Test
    fun process_transformString_EQ_transformModel() {
        val res = Agl.registry.agl.asmTransform.processor!!.process(
            // AglBase.typesString + "\n" +
            AglGrammar.asmTransformString, // this is created from asString on the model, thus base namespace is already included!
            Agl.options {
                semanticAnalysis {
                    //context(ContextAsmSimpleWithScopePath())
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val actual = res.asm!!.asString()
        val expected = AglGrammar.asmTransformDomain.asString()

        assertEquals(expected, actual)
    }

    @Test
    fun grammarModel_EQ_grammarString() {
        val actual = AglGrammar.grammarDomain.asString()
        val expected = AglGrammar.grammarString

        assertEquals(expected, actual)
    }

    @Test
    fun typeModel() {
        val actual = AglGrammar.typesDomain

        assertNotNull(actual)
        val grm = actual.findFirstDefinitionOrNull(SimpleName("Grammar"))
        assertNotNull(grm)

        val grm_name = grm.findAllPropertyOrNull(PropertyName("name"))
        assertNotNull(grm_name)
        assertEquals("SimpleName", grm_name.typeInstance.resolvedDefinition.name.value)

        val grm_extends = grm.findAllPropertyOrNull(PropertyName("extends"))
        assertNotNull(grm_extends)
        assertTrue(grm_extends.isReadWrite)

    }

    @Test
    fun transformModel_EQ_transformString() {
        val actual = AglGrammar.asmTransformDomain.asString()
        val expected = AglGrammar.asmTransformString

        assertEquals(expected, actual)
    }

    @Test
    fun styleModel_EQ_styleString() {

        val processedStyleString = Agl.registry.agl.style.processor!!.process(
            AglGrammar.styleString
        ).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }

        assertEquals(AglGrammar.styleString, AglGrammar.styleDomain.asString())
        assertEquals(AglGrammar.styleDomain.asString(), processedStyleString.asString())

        AglGrammar.styleDomain.allDefinitions.forEach { def ->
            def.extends.forEach { ex ->
                assertNotNull(ex.resolved)
            }
            assertEquals(2,def.rules.size)
            assertEquals(6,def.allRules.size)
        }
    }

    @Test
    fun supertype_correctly_created() {
        val grmNs = AglGrammar.typesDomain.findFirstDefinitionOrNull(SimpleName("GrammarNamespace"))
        assertNotNull(grmNs)
        assertEquals(1, grmNs.supertypes.size)
        assertEquals("Namespace", grmNs.supertypes[0].typeName.value)
        assertEquals("Grammar", grmNs.supertypes[0].typeArguments[0].type.typeName.value)
    }

}