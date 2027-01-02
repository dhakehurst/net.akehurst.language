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
package net.akehurst.language.agl.simple.kkeys

import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.kotlinx.utils.Reference
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.agl.simple.SyntaxAnalyserSimple
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.AglValueEquality
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.types.processor.TypesIssues
import net.akehurst.language.types.processor.TypesSemanticAnalyser
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KkUnit {
    var node: List<Any> = emptyList()
    var link: List<Any> = emptyList()
}

class KkNode {
    var name: String = ""
}

/** a derived 'idn' implemented in Kotlin that reads its reference: its key is set at resolution (DP45b) */
class KkLink {
    var label: String = ""
    var target: Any? = null
    val id: String
        get() {
            check("bad" != label) { "the key of 'bad' cannot be computed" }
            val t = when (val tg = target) {
                is Reference<*, *> -> tg.resolved
                else -> tg
            } as? KkNode ?: throw IllegalStateException("target is not resolved")
            return "$label->${t.name}"
        }
}

/**
 * DP45b, D7d (David 29 Dec 2026): the key of an object whose derived 'idn' is implemented in Kotlin, of a type that holds references,
 * is set at resolution; before, the object equals only itself; a key that can't be set is an ERROR naming the object; such a type is no Map key type.
 */
class test_SemanticAnalyserSimple_keysAtResolution {

    private companion object {
        const val NS = "net.akehurst.language.agl.simple.kkeys"

        val grammarStr = GrammarString(
            """
            namespace $NS
            grammar Test {
              skip leaf WS = "\s+" ;
              unit = node* link* ;
              node = 'node' ID ;
              link = 'link' ID '->' ID ;
              leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        /** types built in code, bound to the Kotlin classes (a derived 'idn' needs a Kotlin implementation, W9 c) */
        fun types(withMap: Boolean = false): TypesDomain = typesDomain("Test", true) {
            namespace(NS) {
                data("KkUnit", KkUnit::class) {
                    propertyOf(setOf(CMP, VAR), "node", "List") { typeArgument("KkNode") }
                    propertyOf(setOf(CMP, VAR), "link", "List") { typeArgument("KkLink") }
                    if (withMap) propertyOf(setOf(REF, VAR), "byLink", "Map", true) { typeArgument("KkLink"); typeArgument("String") }
                }
                data("KkNode", KkNode::class) {
                    propertyOf(setOf(VAR), "name", "String")
                }
                data("KkLink", KkLink::class) {
                    propertyOf(setOf(VAR), "label", "String")
                    propertyOf(setOf(REF, VAR), "target", "KkNode", true)
                }
            }
        }.also { td ->
            (td.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KkLink")) as StructuredType)
                .appendPropertyDerived(PropertyName("id"), StdLibDefault.String, "", "", isIdentity = true)
        }

        val transformStr = AsmTransformString(
            """
            namespace $NS
            asm-transform Test {
              import-types $NS
              ID: ${'$'}self as String
              node: KkNode() { name := child[1] as String }
              link: KkLink() {
                label := child[1] as String
                &target := child[3] as String
              }
              unit: KkUnit() {
                node := (with(child[0]) children) as List<KkNode>
                link := (with(child[1]) children) as List<KkLink>
              }
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace ${NS.substringBeforeLast('.')}
              references ${NS.substringAfterLast('.')} {
                refer-to KkNode by name
                in KkLink { property target refers-to KkNode }
              }
            """.trimIndent()
        )

        init {
            KotlinxReflect.registerClass("$NS.KkUnit", KkUnit::class)
            KotlinxReflect.registerClass("$NS.KkNode", KkNode::class)
            KotlinxReflect.registerClass("$NS.KkLink", KkLink::class)
        }

        val typesDomain: TypesDomain = types()

        val processor = Agl.processorFromStringSimple(
            grammarStr, null, transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                typesResolver { ProcessResultDefault(typesDomain) }
                syntaxAnalyserResolver { p ->
                    ProcessResultDefault(SyntaxAnalyserSimple(p.typesDomain, p.transformDomain, QualifiedName("$NS.Test"), ObjectMappingPolicy.reflection(p.typesDomain)))
                }
                semanticAnalyserResolver { p ->
                    ProcessResultDefault(SemanticAnalyserSimple(p.typesDomain, p.crossReferenceDomain, ObjectMappingPolicy.reflection(p.typesDomain)))
                }
            }
        ).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        val accessor by lazy { ObjectGraphAccessorMutatorByReflection(processor.typesDomain, IssueHolder(), LocationMapDefault()) }

        fun typed(o: Any) = accessor.typedAs(o, accessor.typeFor(o, net.akehurst.language.types.asm.StdLibDefault.AnyType))

        fun process(sentence: String) = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
    }

    @Test
    fun before_resolution_no_key__equal_only_to_itself() {
        val n = KkNode().apply { name = "a" }
        val l1 = KkLink().apply { label = "x"; target = ResolvableReferenceDefault<String, KkNode>("a") }
        val l2 = KkLink().apply { label = "x"; target = ResolvableReferenceDefault<String, KkNode>("a") }
        assertTrue(AglValueEquality.equal(typed(l1), typed(l1)))
        assertFalse(AglValueEquality.equal(typed(l1), typed(l2)))
        // resolved: the key is read, the links are equal and hash the same
        (l1.target as ResolvableReferenceDefault<String, KkNode>).resolved = n
        (l2.target as ResolvableReferenceDefault<String, KkNode>).resolved = n
        assertTrue(AglValueEquality.equal(typed(l1), typed(l2)))
        assertEquals(AglValueEquality.hash(typed(l1)), AglValueEquality.hash(typed(l2)))
    }

    @Test
    fun after_resolution_equal_by_key() {
        val res = process("node a node b link x -> a link x -> a link y -> b")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val unit = res.asm!!.root.first() as KkUnit
        val (l1, l2, l3) = unit.link
        assertTrue(AglValueEquality.equal(typed(l1), typed(l2)))
        assertFalse(AglValueEquality.equal(typed(l1), typed(l3)))
    }

    @Test
    fun unresolved_reference__key_not_set_error() {
        val res = process("node a link x -> zz")
        val errors = res.allIssues.errors.filter { it.code == ReferencesIssues.REF_053_KEY_NOT_SET.code }
        assertEquals(1, errors.size, res.allIssues.toString())
        assertEquals(ReferencesIssues.REF_053_KEY_NOT_SET.hint, errors.first().hint)
        assertTrue(errors.first().message.contains("'zz'"), errors.first().message)
    }

    @Test
    fun key_that_cannot_be_read__key_not_set_error() {
        val res = process("node a link bad -> a")
        val errors = res.allIssues.errors.filter { it.code == ReferencesIssues.REF_053_KEY_NOT_SET.code }
        assertEquals(1, errors.size, res.allIssues.toString())
        assertTrue(errors.first().message.contains("reading it failed"), errors.first().message)
    }

    @Test
    fun type_with_key_set_at_resolution_as_map_key__error() {
        val found = TypesSemanticAnalyser.checkReferencesInKeys(types(withMap = true), null).filter { it.code == TypesIssues.TYP_044_MAP_KEY_SET_AT_RESOLUTION.code }
        assertEquals(1, found.size, found.toString())
        assertEquals(TypesIssues.TYP_044_MAP_KEY_SET_AT_RESOLUTION.hint, found.first().hint)
    }
}
