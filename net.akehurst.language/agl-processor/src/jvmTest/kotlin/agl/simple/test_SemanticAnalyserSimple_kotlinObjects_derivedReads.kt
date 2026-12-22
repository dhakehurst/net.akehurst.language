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
package net.akehurst.language.agl.simple.kobjread

import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.agl.simple.SyntaxAnalyserSimple
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.PropertyDeclarationAbstract
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KrUnit {
    var decl: List<Any> = emptyList()
}

/**
 * A Kotlin object whose implementation derives properties that the types model declares stored
 * (as omg's SysML objects derive OwningMembership.memberName or Connector.source/target):
 * reading them fails while what they are derived from is not set.
 */
class KrPkg {
    var name: String = ""
    var decl: List<Any> = emptyList()
    var label: String?
        get() = throw IllegalStateException("label is derived: 'name' of the redefined feature is not set")
        set(@Suppress("UNUSED_PARAMETER") value) {}
    var other: Any?
        get() = throw IllegalStateException("other is derived: 'subsettedFeature' is not set")
        set(@Suppress("UNUSED_PARAMETER") value) {}
    var otherAll: List<Any>
        get() = throw IllegalStateException("otherAll is derived: 'subsettedFeature' is not set")
        set(@Suppress("UNUSED_PARAMETER") value) {}
}

class KdUnit {
    var item: List<Any> = emptyList()
}

open class KdBase {
    var name: String = ""
    open var target: Any? = null
}

/** redefines the stored 'target' of KdBase with a derived one: it computes an object (as omg's OwningMembership.memberElement) */
class KdOwning : KdBase() {
    override var target: Any?
        get() = this
        set(@Suppress("UNUSED_PARAMETER") value) {}
}

/**
 * Semantic analysis of Kotlin objects reads only what it needs: the names that identify elements, the referring properties
 * of the references definition and what contains elements. A property it does not need is not read, so a property that the
 * implementation derives, and that cannot be computed yet, gives no error (omg check of agl 223d3f0b, 21 Dec 2026).
 */
class test_SemanticAnalyserSimple_kotlinObjects_derivedReads {

    private companion object {
        const val NS = "net.akehurst.language.agl.simple.kobjread"

        val grammarStr = GrammarString(
            """
            namespace $NS
            grammar Test {
              skip leaf WS = "\s+" ;
              unit = pkg* ;
              pkg = 'pkg' ID '{' pkg* '}' ;
              leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace $NS
              import std
              data KrUnit {
                cmp var decl: List<KrPkg>
              }
              data KrPkg {
                cmp var name: String
                cmp var label: String?
                ref var other: KrPkg?
                ref var otherAll: List<KrPkg>
                cmp var decl: List<KrPkg>
              }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            namespace $NS
            asm-transform Test {
              import-types $NS
              ID: ${'$'}self as String
              pkg: KrPkg() {
                name := child[1] as String
                decl := (with(child[3]) children) as List<KrPkg>
              }
              unit: KrUnit() {
                decl := children as List<KrPkg>
              }
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace $NS
              identify KrPkg by name
              scope KrPkg {
                identify KrPkg by name
              }
            """.trimIndent()
        )

        init {
            KotlinxReflect.registerClass("$NS.KrUnit", KrUnit::class)
            KotlinxReflect.registerClass("$NS.KrPkg", KrPkg::class)
            KotlinxReflect.registerClass("$NS.KdUnit", KdUnit::class)
            KotlinxReflect.registerClass("$NS.KdBase", KdBase::class)
            KotlinxReflect.registerClass("$NS.KdOwning", KdOwning::class)
        }

        val processor = Agl.processorFromStringSimple(
            grammarStr, typesStr, transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                syntaxAnalyserResolver { p ->
                    bindDerived(p.typesDomain)
                    ProcessResultDefault(SyntaxAnalyserSimple(p.typesDomain, p.transformDomain, QualifiedName("$NS.Test"), ObjectMappingPolicy.reflection(p.typesDomain, IssueHolder(LanguageProcessorPhase.SYNTAX_ANALYSIS))))
                }
                semanticAnalyserResolver { p ->
                    ProcessResultDefault(SemanticAnalyserSimple(p.typesDomain, p.crossReferenceDomain, ObjectMappingPolicy.reflection(p.typesDomain, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS))))
                }
            }
        ).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        /** bound accessors (as omg's bound types have): an exception from one is an ERROR (BT2) */
        fun bindDerived(typesDomain: TypesDomain) {
            val td = typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KrPkg")) as StructuredType
            (td.findOwnedPropertyOrNull(PropertyName("label")) as PropertyDeclarationAbstract).accessor = { (it as KrPkg).label }
            (td.findOwnedPropertyOrNull(PropertyName("other")) as PropertyDeclarationAbstract).accessor = { (it as KrPkg).other }
            (td.findOwnedPropertyOrNull(PropertyName("otherAll")) as PropertyDeclarationAbstract).accessor = { (it as KrPkg).otherAll }
        }

        val processorDerivedRef = Agl.processorFromStringSimple(
            GrammarString(
                """
                namespace $NS
                grammar TestD {
                  skip leaf WS = "\s+" ;
                  unit = item* ;
                  item = base | owning ;
                  base = 'b' ID ;
                  owning = 'o' ID ;
                  leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
                }
                """.trimIndent()
            ),
            TypesString(
                """
                namespace $NS
                  import std
                  data KdUnit {
                    cmp var item: List<KdBase>
                  }
                  data KdBase {
                    var name: String
                    ref var target: KdBase?
                  }
                  data KdOwning : KdBase {
                    drv target: KdBase?
                  }
                """.trimIndent()
            ),
            AsmTransformString(
                """
                namespace $NS
                asm-transform TestD {
                  import-types $NS
                  ID: ${'$'}self as String
                  item: child[0] as KdBase
                  base: KdBase() { name := child[1] as String }
                  owning: KdOwning() { name := child[1] as String }
                  unit: KdUnit() { item := children as List<KdBase> }
                }
                """.trimIndent()
            ),
            CrossReferenceString(
                """
                namespace $NS
                  identify KdBase by name
                  references {
                    in KdBase { property target refers-to KdBase }
                  }
                """.trimIndent()
            ),
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                syntaxAnalyserResolver { p ->
                    ProcessResultDefault(SyntaxAnalyserSimple(p.typesDomain, p.transformDomain, QualifiedName("$NS.TestD"), ObjectMappingPolicy.reflection(p.typesDomain, IssueHolder(LanguageProcessorPhase.SYNTAX_ANALYSIS))))
                }
                semanticAnalyserResolver { p ->
                    val td = p.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KdOwning")) as StructuredType
                    (td.findOwnedPropertyOrNull(PropertyName("target")) as PropertyDeclarationAbstract).accessor = { (it as KdOwning).target }
                    ProcessResultDefault(SemanticAnalyserSimple(p.typesDomain, p.crossReferenceDomain, ObjectMappingPolicy.reflection(p.typesDomain, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS))))
                }
            }
        ).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun process(sentence: String) = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
    }

    @Test
    fun value_typed_property__not_read_when_looking_for_contained_elements() {
        val r = process("pkg A { pkg B { } }")
        assertTrue(r.allIssues.errors.none { it.message.contains("'label'") }, r.allIssues.toString())
    }

    @Test
    fun nested_elements__still_found() {
        // B is contained in A (through 'decl'): the duplicate in A's scope is found
        val r = process("pkg A { pkg B { } pkg B { } }")
        assertEquals(1, r.allIssues.errors.count { it.message.contains("already exists in scope") }, r.allIssues.toString())
    }

    @Test
    fun referring_property_derived_in_the_elements_type__not_resolved() {
        // KdOwning redeclares the stored reference 'target' of KdBase derived: its computed value is not a name to resolve
        val r = processorDerivedRef.process("b a o x", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertTrue(r.asm!!.root.single() is KdUnit)
    }
}
