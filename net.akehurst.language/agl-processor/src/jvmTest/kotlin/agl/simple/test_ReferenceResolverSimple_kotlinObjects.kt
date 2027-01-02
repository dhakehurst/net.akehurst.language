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
package net.akehurst.language.agl.simple.kobj

import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.reflect.KotlinxReflect
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.ProcessResultDefault
import net.akehurst.language.agl.simple.SemanticAnalyserSimple
import net.akehurst.language.agl.simple.SyntaxAnalyserSimple
import net.akehurst.language.agl.simple.contextAsmSimple
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.ResolvedReferenceHandling
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.StructuredType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.PropertyDeclarationAbstract
import net.akehurst.language.types.asm.PropertyDeclarationStored
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

// top level classes: their qualified names are those of the types (namespace net.akehurst.language.agl.simple.kobj)
class KUnit {
    var decl: List<Any> = emptyList()
}

class KPkg {
    var name: String = ""
    var decl: List<Any> = emptyList()
}

class KUse {
    var name: String = ""
    var type: Any? = null
}

class KDep {
    var name: String = ""
    var client: List<Any> = emptyList()
}

/** TP16: a 'ref' property set by a constructor (no binding): it is given a kotlinx Reference */
class KUseC(val name: String, val type: Any?)

/** TP16: a 'ref' property that holds the target object itself, read by reflection (no binding lambda): not allowed */
class KUseObj {
    var name: String = ""
    var type: Any? = null
}

/** a reference that rejects every target (as a reference that checks the type of its target, CN10) */
class RejectingReference(private val inner: ResolvableReference<ReferenceKey, Any>) : ResolvableReference<ReferenceKey, Any> by inner {
    override var resolved: Any?
        get() = inner.resolved
        set(value) {
            if (null != value) throw IllegalArgumentException("Expected reference to 'KUse', but got '${value::class.simpleName}'")
            inner.resolved = null
        }

    // kotlinx resolveWith sets [resolved]; not delegated to [inner], so that it goes through the setter above
    override fun resolveWith(value: Any?): Boolean = super<ResolvableReference>.resolveWith(value)
}

/** a reference whose key its owner changes to '_gen1' once it is resolved (as a model may re-key a reference to its target's identity) */
class RekeyingReference(private val inner: ResolvableReference<ReferenceKey, Any>) : ResolvableReference<ReferenceKey, Any> by inner {
    override val reference: ReferenceKey get() = if (null == inner.resolved) inner.reference else ReferenceKey(listOf("_gen1"))
    override var resolved: Any?
        get() = inner.resolved
        set(value) {
            inner.resolved = value
        }

    // kotlinx resolveWith sets [resolved]; not delegated to [inner], so that it goes through the setter above
    override fun resolveWith(value: Any?): Boolean = super<ResolvableReference>.resolveWith(value)
}

/**
 * RK1 (David 16 Dec 2026): scopes are built and references resolved over Kotlin objects made with ObjectMappingPolicy.reflection,
 * as over AsmStructures. The containment of a Kotlin object is given by the composite ('cmp') properties of its type;
 * a reference is the kotlinx ResolvableReference the referring property holds, the resolver sets its target.
 */
class test_ReferenceResolverSimple_kotlinObjects {

    private companion object {
        const val NS = "net.akehurst.language.agl.simple.kobj"

        val grammarStr = GrammarString(
            """
            namespace $NS
            grammar Test {
              skip leaf WS = "\s+" ;
              unit = decl* ;
              decl = pkg | use | dep ;
              pkg = 'pkg' ID '{' decl* '}' ;
              use = 'use' ID ':' path ;
              path = [ID / '.']+ ;
              dep = 'dep' ID ':' paths ;
              paths = [path / ',']* ;
              leaf ID = "[A-Za-z_][A-Za-z0-9_]*" ;
            }
            """.trimIndent()
        )
        val typesStr = TypesString(
            """
            namespace $NS
              import std
              data KDecl {
                val name: String
              }
              data KUnit {
                cmp var decl: List<KDecl>
              }
              data KPkg : KDecl {
                var name: String
                cmp var decl: List<KDecl>
              }
              data KUse : KDecl {
                var name: String
                ref var type: KPkg?
              }
              data KDep : KDecl {
                var name: String
                ref var client: List<KPkg>
              }
              data KUseC : KDecl {
                constructor(val name: String, ref val type: KPkg?)
              }
            """.trimIndent()
        )
        val transformStr = AsmTransformString(
            """
            namespace $NS
            asm-transform Test {
              import-types $NS
              ID: ${'$'}self as String
              decl: child[0] as KDecl
              path: children.items as List<String>
              paths: children.items as List<List<String>>
              dep: KDep() {
                name := child[1] as String
                &client := child[3] as List<List<String>>
              }
              pkg: KPkg() {
                name := child[1] as String
                decl := (with(child[3]) children) as List<KDecl>
              }
              unit: KUnit() {
                decl := children as List<KDecl>
              }
              use: KUse() {
                name := child[1] as String
                &type := child[3] as List<String>
              }
            }
            """.trimIndent()
        )
        val referenceStr = CrossReferenceString(
            """
            namespace ${NS.substringBeforeLast('.')}
              references ${NS.substringAfterLast('.')} {
                refer-to KPkg by name
                refer-to KUse by name
                refer-to KDep by name
                scope KPkg {
                  refer-to KPkg by name
                  refer-to KUse by name
                  refer-to KDep by name
                }
                in KUse { property type refers-to KPkg }
                in KDep { property client refers-to KPkg }
              }
            """.trimIndent()
        )

        init {
            // the classes are found by the qualified names of their types
            KotlinxReflect.registerClass("$NS.KUnit", KUnit::class)
            KotlinxReflect.registerClass("$NS.KPkg", KPkg::class)
            KotlinxReflect.registerClass("$NS.KUse", KUse::class)
            KotlinxReflect.registerClass("$NS.KDep", KDep::class)
            KotlinxReflect.registerClass("$NS.KUseC", KUseC::class)
        }

        val processor = Agl.processorFromStringSimple(
            grammarStr, typesStr, transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                syntaxAnalyserResolver { p ->
                    bindKUseType(p.typesDomain)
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

        /** TP16: no bindings, KUse.type is set by reflection */
        val processorReflectionOnly = Agl.processorFromStringSimple(
            grammarStr, typesStr, transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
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

        /**
         * The binding of KUse.type, as bound types have (e.g. built with the types builder):
         * a name given to the reference property becomes an unresolved kotlinx ResolvableReference (BuilderBindingMapping).
         */
        fun bindKUseType(typesDomain: TypesDomain) {
            val td = typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KUse")) as StructuredType
            val pd = td.findOwnedPropertyOrNull(PropertyName("type")) as PropertyDeclarationAbstract
            pd.accessor = { (it as KUse).type }
            pd.mutator = { self, v -> (self as KUse).type = v }
            // the Kotlin classes hold a kotlinx Reference (part of the Kotlin binding, David 23 Dec 2026)
            (pd as PropertyDeclarationStored).kotlinHoldsReference = true
            val tdC = typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KUseC")) as StructuredType
            (tdC.findOwnedPropertyOrNull(PropertyName("type")) as PropertyDeclarationStored).kotlinHoldsReference = true
            val tdDep = typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KDep")) as StructuredType
            val pdClient = tdDep.findOwnedPropertyOrNull(PropertyName("client")) as PropertyDeclarationAbstract
            pdClient.accessor = { (it as KDep).client }
            @Suppress("UNCHECKED_CAST")
            pdClient.mutator = { self, v -> (self as KDep).client = v as List<Any> }
        }

        /**
         * A processor whose KUse.type accessor does not give the reference object it holds (it gives the name as written):
         * a property declared 'ref' must give a kotlinx Reference (David 17 Dec 2026).
         */
        val processorBadAccessor = Agl.processorFromStringSimple(
            grammarStr, typesStr, transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                syntaxAnalyserResolver { p ->
                    bindKUseType(p.typesDomain)
                    val td = p.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KUse")) as StructuredType
                    val pd = td.findOwnedPropertyOrNull(PropertyName("type")) as PropertyDeclarationAbstract
                    pd.accessor = { ((it as KUse).type as? ResolvableReference<*, *>)?.reference }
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

        /**
         * CN10: a processor whose KUse.type holds a reference that checks the type of its target and rejects every one
         * (as a binding whose reference is typed, e.g. expects a sub-type of what the references definition gives)
         */
        val processorRejectingReference = Agl.processorFromStringSimple(
            grammarStr, typesStr, transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                syntaxAnalyserResolver { p ->
                    bindKUseType(p.typesDomain)
                    val td = p.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KUse")) as StructuredType
                    val pd = td.findOwnedPropertyOrNull(PropertyName("type")) as PropertyDeclarationAbstract
                    @Suppress("UNCHECKED_CAST")
                    pd.mutator = { self, v -> (self as KUse).type = (v as? ResolvableReference<ReferenceKey, Any>)?.let { RejectingReference(it) } ?: v }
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

        /** David 21 Dec 2026: the same language, KUse.type is a required reference ('ref var type: KPkg', not nullable) */
        val processorRequired = Agl.processorFromStringSimple(
            grammarStr, TypesString(typesStr.value.replace("ref var type: KPkg?", "ref var type: KPkg")), transformStr, referenceStr,
            configurationBase = Agl.configuration(Agl.configurationSimple()) {
                syntaxAnalyserResolver { p ->
                    bindKUseType(p.typesDomain)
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

        /** the same language, its sentences give AsmStructures */
        val processorAsm = Agl.processorFromStringSimple(grammarStr, typesStr, transformStr, referenceStr).let {
            assertTrue(it.issues.errors.isEmpty(), it.issues.toString())
            it.processor!!
        }

        fun process(sentence: String) = processor.process(sentence, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })

        fun unitOf(asm: Asm?): KUnit = assertIs<KUnit>(asm!!.root.single())

        @Suppress("UNCHECKED_CAST")
        fun refOf(use: Any): ResolvableReference<ReferenceKey, Any> = assertIs<ResolvableReference<*, *>>((use as KUse).type) as ResolvableReference<ReferenceKey, Any>
    }

    @Test
    fun objects_are_kotlin_objects() {
        val r = process("pkg A { } use u : A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        assertIs<KPkg>(unit.decl[0])
        assertIs<KUse>(unit.decl[1])
        assertTrue(unit.decl.none { it is AsmStructure })
    }

    @Test
    fun simple_name__resolved_to_the_kotlin_object() {
        val r = process("pkg A { } use u : A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val ref = refOf(unit.decl[1])
        assertEquals(ReferenceKey(listOf("A")), ref.reference)
        assertSame(unit.decl[0], ref.resolved)
        assertEquals(ResolutionState.RESOLVED, ref.resolution)
    }

    @Test
    fun qualified_name__resolved_through_nested_scopes() {
        val r = process("pkg A { pkg B { } } use u : A.B")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val b = (unit.decl[0] as KPkg).decl[0]
        assertSame(b, refOf(unit.decl[1]).resolved)
    }

    @Test
    fun name_in_enclosing_scope__resolved_from_inside_a_package() {
        val r = process("pkg A { } pkg C { use u : A }")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val use = (unit.decl[1] as KPkg).decl[0]
        assertSame(unit.decl[0], refOf(use).resolved)
    }

    @Test
    fun unresolved__error_and_reference_failed() {
        val r = process("pkg A { } use u : X")
        assertEquals(1, r.allIssues.errors.size, r.allIssues.toString())
        assertTrue(r.allIssues.errors.single().message.contains("Reference 'X' not resolved"), r.allIssues.toString())
        val ref = refOf(unitOf(r.asm).decl[1])
        assertEquals(null, ref.resolved)
        assertEquals(ResolutionState.FAILED, ref.resolution)
    }

    @Test
    fun duplicate_definition__reported_as_for_asm_structures() {
        val r = process("pkg A { } pkg A { }")
        assertEquals(1, r.allIssues.errors.size, r.allIssues.toString())
        assertTrue(r.allIssues.errors.single().message.contains("already exists in scope"), r.allIssues.toString())
    }

    @Test
    fun resolved_reference__in_resolved_references() {
        val r = process("pkg A { } use u : A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val rr = r.semanticAnalysis!!.resolvedReferences.single()
        assertSame(unit.decl[1], rr.source)
        assertSame(unit.decl[0], rr.target)
    }

    @Test
    fun ref_property_accessor_not_giving_a_reference__error() {
        val r = processorBadAccessor.process("pkg A { } use u : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(
            r.allIssues.errors.any { it.message.contains("Property 'type' of 'KUse' is declared 'ref' to") && it.message.contains("or a kotlinx Reference to one") },
            r.allIssues.toString()
        )
    }

    @Test
    fun reference_rejecting_its_target__error_on_that_reference_and_resolution_goes_on() {
        // CN10 (David 18 Dec 2026): an exception from setting the target of a Kotlin object's reference is an ERROR on that reference,
        // the reference is left unresolved (FAILED), and the other references are still resolved
        val r = processorRejectingReference.process("pkg A { } use u : A use v : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        val errors = r.allIssues.errors.filter { it.message.contains("Cannot set the target of the reference in property 'type' of 'KUse' to 'KPkg'") }
        assertEquals(2, errors.size, r.allIssues.toString())
        assertTrue(errors.all { it.message.contains("IllegalArgumentException: Expected reference to 'KUse', but got 'KPkg'") }, r.allIssues.toString())
        val unit = unitOf(r.asm)
        for (use in unit.decl.drop(1)) {
            val ref = refOf(use)
            assertEquals(null, ref.resolved)
            assertEquals(ResolutionState.FAILED, ref.resolution)
        }
        assertTrue(r.semanticAnalysis!!.resolvedReferences.isEmpty())
    }

    @Test
    fun object_given_to_ref_property__reference_to_it_keyed_by_scope_path() {
        // CN4 (David 17 Dec 2026): an object (not a name) given to a 'ref' property is a reference resolved to it,
        // its key is the target's absolute scope path, worked out once the scopes are built
        val r = process("pkg A { pkg B { } } use u : A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val b = (unit.decl[0] as KPkg).decl[0]
        val og = net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection(
            processor.typesDomain, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault(), ObjectMappingPolicy.reflection(processor.typesDomain)
        )
        val use = unit.decl[1] as KUse
        og.setProperty(og.toTypedObject(use, og.typeFor(use, net.akehurst.language.types.asm.StdLibDefault.AnyType)), "type", og.toTypedObject(b, og.typeFor(b, net.akehurst.language.types.asm.StdLibDefault.AnyType)))
        val ref = assertIs<net.akehurst.language.expressions.processor.ReferenceToObject>(use.type)
        assertSame(b, ref.resolved)
        // the key is not known until semantic analysis: empty (kotlinx keys are never null, David 18 Dec 2026)
        assertEquals(emptyList(), ref.reference.part)
        val sr = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(b, ref.resolved)
        assertEquals(listOf("A", "B"), ref.reference.part)
    }

    @Test
    fun unset_reference__nothing_to_resolve() {
        // CN5 (David 17 Dec 2026), with kotlinx keys never null (18 Dec 2026): an unset reference property holds no reference (null)
        val r = process("pkg A { } use u : A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val use = unitOf(r.asm).decl[1] as KUse
        use.type = null
        val sr = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertEquals(null, use.type)
    }

    // ---- kotlinx ReferenceHolder (David 18 Dec 2026): a single-valued reference property may hold a holder, which may be unset ----

    /** 'pkg A { } use u : A', then u.type replaced by [holder] and analysed again */
    private fun withHolder(holder: Any?, proc: net.akehurst.language.api.processor.LanguageProcessor<Asm, net.akehurst.language.api.semanticAnalyser.SentenceContext> = processor): Pair<KUnit, net.akehurst.language.api.processor.SemanticAnalysisResult> {
        val r = proc.process("pkg A { } use u : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        (unit.decl[1] as KUse).type = holder
        val sr = proc.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        return Pair(unit, sr)
    }

    @Test
    fun holder__set__resolved_through_the_holder() {
        val holder = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("A")))
        val (unit, sr) = withHolder(holder)
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], holder.resolved)
        assertEquals(net.akehurst.kotlinx.utils.ResolutionState.RESOLVED, holder.resolution)
    }

    @Test
    fun holder__unset__nothing_to_resolve() {
        val holder = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>()
        val (_, sr) = withHolder(holder)
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertEquals(false, holder.isSet)
    }

    @Test
    fun holder__not_found__reference_failed() {
        val holder = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("X")))
        val (_, sr) = withHolder(holder)
        assertTrue(sr.issues.errors.isNotEmpty(), sr.issues.toString())
        assertEquals(net.akehurst.kotlinx.utils.ResolutionState.FAILED, holder.resolution)
    }

    @Test
    fun holder__immutable__error_not_resolved() {
        val holder = net.akehurst.kotlinx.utils.ReferenceHolderImmutable<ReferenceKey, Any>(ReferenceKey(listOf("A")))
        val (_, sr) = withHolder(holder)
        assertTrue(sr.issues.errors.any { it.message.contains("can't be changed") }, sr.issues.toString())
        assertEquals(null, holder.resolved)
    }

    @Test
    fun holder__computed__error_not_resolved() {
        // kotlinx ReferenceHolderComputed (e5743fe): read-only, nothing is resolved into it; a target found for it is an ERROR (no silent skipping)
        val holder = net.akehurst.kotlinx.utils.ReferenceHolderComputed<ReferenceKey, Any> { net.akehurst.kotlinx.utils.ReferenceImmutable(ReferenceKey(listOf("A")), null) }
        val (_, sr) = withHolder(holder)
        assertTrue(sr.issues.errors.any { it.message.contains("held by a ReferenceHolderComputed, which can't be changed") }, sr.issues.toString())
        assertEquals(null, holder.resolved)
    }

    @Test
    fun required__holder_unset__error() {
        // David 21 Dec 2026: an unset holder in a required reference property is an ERROR (an optional one is not, see holder__unset__nothing_to_resolve)
        val holder = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>()
        val (_, sr) = withHolder(holder, processorRequired)
        assertEquals(1, sr.issues.errors.count { it.message.contains("The required reference in property 'type' of 'KUse' is not set") }, sr.issues.toString())
        assertEquals(false, holder.isSet)
    }

    @Test
    fun required__null__error() {
        val (_, sr) = withHolder(null, processorRequired)
        assertEquals(1, sr.issues.errors.count { it.message.contains("The required reference in property 'type' of 'KUse' is not set") }, sr.issues.toString())
    }

    @Test
    fun required__holder_set__resolved() {
        val holder = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("A")))
        val (unit, sr) = withHolder(holder, processorRequired)
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], holder.resolved)
    }

    @Test
    fun holder__managed_wrong_kotlin_type__error_not_resolved() {
        // a ManagedReference that only accepts a KUse: the target found (a KPkg) is refused (CN10: an ERROR, left unresolved)
        val holder = net.akehurst.kotlinx.utils.ManagedReference<ReferenceKey, Any>(ReferenceKey(listOf("A")), "type", KUse::class)
        val (_, sr) = withHolder(holder)
        assertTrue(sr.issues.errors.any { it.message.contains("to 'KPkg'") }, sr.issues.toString())
        assertEquals(null, holder.resolved)
        assertEquals(net.akehurst.kotlinx.utils.ResolutionState.FAILED, holder.resolution) // kotlinx: wrong type when resolving = FAILED
    }

    @Test
    fun managed_resolvable_reference_wrong_kotlin_type__not_accepted__error_and_failed() {
        // kotlinx ResolvableReference.accepts (inwork-2.4.10 df1cd92): checked before setting the target, nothing is thrown
        val ref = net.akehurst.kotlinx.utils.ManagedResolvableReference<ReferenceKey, Any>(ReferenceKey(listOf("A")), "type", KUse::class)
        val (_, sr) = withHolder(ref)
        assertTrue(sr.issues.errors.any { it.message.contains("to 'KPkg': the reference does not accept a 'KPkg'") }, sr.issues.toString())
        assertEquals(null, ref.resolved)
        assertEquals(net.akehurst.kotlinx.utils.ResolutionState.FAILED, ref.resolution)
    }

    // ---- TP16 (David 21 Dec 2026): a 'ref' property is a kotlinx Reference, or has a binding lambda ----

    @Test
    fun tp16_reflection_setter__name_given_as_reference__resolved() {
        val r = processorReflectionOnly.process("pkg A { } use u : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val ref = (unit.decl[1] as KUse).type
        assertTrue(ref is ResolvableReference<*, *>, "${ref?.let { it::class.simpleName }}")
        assertEquals(ReferenceKey(listOf("A")), ref.reference)
        assertSame(unit.decl[0], ref.resolved)
    }

    @Test
    fun tp16_constructor__ref_argument_given_as_reference() {
        // the constructor of KUseC (types: constructor(val name: String, ref val type: KPkg?)), as the interpreter orders its arguments
        val td = processor.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KUseC")) as net.akehurst.language.types.api.DataType
        val con = td.constructors.single()
        val byName = net.akehurst.language.expressions.processor.orderedConstructorArgs(con, mapOf("name" to "u", "type" to listOf("A")))
        assertEquals("u", byName[0])
        val nameRef = byName[1]
        assertTrue(nameRef is ResolvableReference<*, *>, "${nameRef?.let { it::class.simpleName }}")
        assertEquals(ReferenceKey(listOf("A")), nameRef.reference)
        assertEquals(null, nameRef.resolved)
        val pkg = KPkg()
        val objRef = net.akehurst.language.expressions.processor.orderedConstructorArgs(con, mapOf("name" to "u", "type" to pkg))[1]
        assertTrue(objRef is ResolvableReference<*, *>, "${objRef?.let { it::class.simpleName }}")
        assertSame(pkg, objRef.resolved)
    }

    @Test
    fun read_directly__object_held__no_error() {
        // 'ref' means only not owned; a Kotlin class may hold the target object itself (kotlinHoldsReference false, the default)
        val r = processorReflectionOnly.process("pkg A { } use u : A", Agl.options { semanticAnalysis { enabled(false) } })
        val unit = unitOf(r.asm)
        (unit.decl[1] as KUse).type = unit.decl[0] // the target held directly, no binding lambda
        val sr = processorReflectionOnly.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], (unit.decl[1] as KUse).type)
    }

    @Test
    fun read_directly__neither_target_nor_reference__error() {
        val r = processorReflectionOnly.process("pkg A { } use u : A", Agl.options { semanticAnalysis { enabled(false) } })
        val unit = unitOf(r.asm)
        (unit.decl[1] as KUse).type = 42 // neither a KPkg nor a kotlinx Reference
        val sr = processorReflectionOnly.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(sr.issues.errors.any { it.message.contains("or a kotlinx Reference to one, got 'Int'") }, sr.issues.toString())
    }

    @Test
    fun set_object__kotlin_holds_object__object_given() {
        // the default: the Kotlin class holds the target object, so an object given to the 'ref' property is set as itself
        val r = processorReflectionOnly.process("pkg A { } use u : A", Agl.options { semanticAnalysis { enabled(false) } })
        val unit = unitOf(r.asm)
        val og = net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection(
            processorReflectionOnly.typesDomain, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault(), ObjectMappingPolicy.reflection(processorReflectionOnly.typesDomain)
        )
        val use = unit.decl[1] as KUse
        val pkg = unit.decl[0]
        og.setProperty(og.toTypedObject(use, og.typeFor(use, net.akehurst.language.types.asm.StdLibDefault.AnyType)), "type", og.toTypedObject(pkg, og.typeFor(pkg, net.akehurst.language.types.asm.StdLibDefault.AnyType)))
        assertSame(pkg, use.type)
        // a reference resolved to an object is given as its target
        og.setProperty(og.toTypedObject(use, og.typeFor(use, net.akehurst.language.types.asm.StdLibDefault.AnyType)), "type", og.toTypedObject(net.akehurst.kotlinx.utils.ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("A")), pkg), net.akehurst.language.types.asm.StdLibDefault.AnyType))
        assertSame(pkg, use.type)
    }

    @Test
    fun tp16_read_by_lambda__object_allowed() {
        val r = processor.process("pkg A { } use u : A", Agl.options { semanticAnalysis { enabled(false) } })
        val unit = unitOf(r.asm)
        (unit.decl[1] as KUse).type = unit.decl[0] // the binding lambda (bindKUseType) gives the target itself
        val sr = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
    }

    @Test
    fun holder__read_by_expression__value_and_reference() {
        val holder = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("A")))
        val (unit, _) = withHolder(holder)
        val og = net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection(
            processor.typesDomain, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault(), ObjectMappingPolicy.reflection(processor.typesDomain)
        )
        val use = unit.decl[1] as KUse
        val tu = og.toTypedObject(use, og.typeFor(use, net.akehurst.language.types.asm.StdLibDefault.AnyType))
        assertSame(unit.decl[0], og.getProperty(tu, "type").self)
        val ref = assertIs<net.akehurst.language.expressions.processor.ReferenceHolderAsReference>(og.getPropertyAsReference(tu, "type").self)
        assertSame(holder, ref.holder)
        use.type = net.akehurst.kotlinx.utils.MutableReferenceDefault<ReferenceKey, Any>()
        assertEquals(net.akehurst.language.types.asm.StdLibDefault.NothingType.qualifiedTypeName, og.getProperty(tu, "type").type.qualifiedTypeName)
    }

    // ---- CN8 (David 17 Dec 2026): option for references that are already resolved ----

    /** 'pkg A { } use u : A', then u.type re-keyed (as a model may do) to a key that the lookup cannot find, still resolved to A */
    private fun rekeyedAndAnalysedAgain(handling: ResolvedReferenceHandling, target: (KUnit) -> Any = { it.decl[0] }): Triple<KUnit, ResolvableReference<ReferenceKey, Any>, net.akehurst.language.api.processor.SemanticAnalysisResult> {
        val r = process("pkg A { } use u : A")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val ref = net.akehurst.kotlinx.utils.ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("_gen1")), target(unit))
        (unit.decl[1] as KUse).type = ref
        val sr = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()); resolvedReferenceHandling(handling) } })
        return Triple(unit, ref, sr)
    }

    @Test
    fun resolved_reference__RESOLVE_AGAIN__is_looked_up_again() {
        val (_, ref, sr) = rekeyedAndAnalysedAgain(ResolvedReferenceHandling.RESOLVE_AGAIN)
        assertTrue(sr.issues.errors.any { it.message.contains("Reference '_gen1' not resolved") }, sr.issues.toString())
        assertEquals(ResolutionState.FAILED, ref.resolution)
    }

    @Test
    fun resolved_reference__SKIP_RESOLVED__keeps_target_and_is_listed() {
        val (unit, ref, sr) = rekeyedAndAnalysedAgain(ResolvedReferenceHandling.SKIP_RESOLVED)
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], ref.resolved)
        assertEquals(ResolutionState.RESOLVED, ref.resolution)
        assertEquals(1, sr.resolvedReferences.size)
        assertSame(unit.decl[0], sr.resolvedReferences.single().target)
    }

    @Test
    fun resolved_reference__SKIP_RESOLVED_IN_OBJECTS__kotlin_object_keeps_target() {
        val (unit, ref, sr) = rekeyedAndAnalysedAgain(ResolvedReferenceHandling.SKIP_RESOLVED_IN_OBJECTS)
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], ref.resolved)
        assertEquals(1, sr.resolvedReferences.size)
    }

    @Test
    fun resolved_reference__SKIP_IF_TARGET_IN_CONTEXT__target_in_context_keeps_target() {
        val (unit, ref, sr) = rekeyedAndAnalysedAgain(ResolvedReferenceHandling.SKIP_IF_TARGET_IN_CONTEXT)
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], ref.resolved)
        assertEquals(1, sr.resolvedReferences.size)
    }

    @Test
    fun resolved_reference__SKIP_IF_TARGET_IN_CONTEXT__target_not_in_context_is_looked_up_again() {
        val (_, ref, sr) = rekeyedAndAnalysedAgain(ResolvedReferenceHandling.SKIP_IF_TARGET_IN_CONTEXT) { KPkg().also { it.name = "Elsewhere" } }
        assertTrue(sr.issues.errors.any { it.message.contains("Reference '_gen1' not resolved") }, sr.issues.toString())
        assertEquals(ResolutionState.FAILED, ref.resolution)
    }

    /**
     * One reference reached by two referring properties (KUse.type, and KUse.typeAlias, whose accessor gives the same reference),
     * re-keyed by its owner once resolved: the second property does not look it up again in the same run (whatever the option)
     */
    private val processorTwoPropertiesOneReference = processorTwoPropertiesOneReference("KPkg")

    /** as above, the second property refers to [aliasRefersTo] */
    private fun processorTwoPropertiesOneReference(aliasRefersTo: String) = Agl.processorFromStringSimple(
        grammarStr,
        TypesString(typesStr.value.replace("ref var type: KPkg?", "ref var type: KPkg?\n                ref var typeAlias: KPkg?")),
        transformStr,
        CrossReferenceString(referenceStr.value.replace("in KUse { property type refers-to KPkg }", "in KUse {\n                  property type refers-to KPkg\n                  property typeAlias refers-to $aliasRefersTo\n                }")),
        configurationBase = Agl.configuration(Agl.configurationSimple()) {
            syntaxAnalyserResolver { p ->
                bindKUseType(p.typesDomain)
                val td = p.typesDomain.findTypeByQualifiedNameOrNull(QualifiedName("$NS.KUse")) as StructuredType
                val pd = td.findOwnedPropertyOrNull(PropertyName("type")) as PropertyDeclarationAbstract
                @Suppress("UNCHECKED_CAST")
                pd.mutator = { self, v -> (self as KUse).type = (v as? ResolvableReference<ReferenceKey, Any>)?.let { RekeyingReference(it) } ?: v }
                val pdAlias = td.findOwnedPropertyOrNull(PropertyName("typeAlias")) as PropertyDeclarationAbstract
                pdAlias.accessor = { (it as KUse).type }
                pdAlias.mutator = { _, _ -> }
                (pdAlias as PropertyDeclarationStored).kotlinHoldsReference = true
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

    @Test
    fun resolved_in_this_run__RESOLVE_AGAIN__second_property_does_not_look_it_up_again() {
        val r = processorTwoPropertiesOneReference.process("pkg A { } use u : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val ref = refOf(unit.decl[1])
        assertIs<RekeyingReference>(ref)
        assertEquals(ReferenceKey(listOf("_gen1")), ref.reference)
        assertSame(unit.decl[0], ref.resolved)
        assertEquals(ResolutionState.RESOLVED, ref.resolution)
    }

    @Test
    fun not_found_in_this_run__second_property_does_not_look_it_up_again__reported_once() {
        // one slot reached by two referring properties (with different target types, so the errors would differ): an unresolved name is one error, not one per property
        val r = processorTwoPropertiesOneReference("KPkg|KUse").process("pkg A { } use u : X", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        val errors = r.allIssues.errors.map { it.message }
        assertEquals(1, errors.size, errors.joinToString("\n"))
        assertTrue(errors.single().contains("Reference 'X' not resolved"), errors.single())
        val ref = refOf(unitOf(r.asm).decl[1])
        assertEquals(ResolutionState.FAILED, ref.resolution)
    }

    @Test
    fun resolved_in_this_run__then_analysed_again__RESOLVE_AGAIN__is_looked_up_again() {
        // a later run: the reference is looked up again by its key, which the owner has changed
        val r = processorTwoPropertiesOneReference.process("pkg A { } use u : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val sr = processorTwoPropertiesOneReference.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(sr.issues.errors.any { it.message.contains("Reference '_gen1' not resolved") }, sr.issues.toString())
    }

    @Test
    fun resolved_reference_in_collection__SKIP_RESOLVED__keeps_target_others_resolved() {
        val r = process("pkg A { } pkg C { } dep d : A, C")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val dep = unit.decl[2] as KDep
        val rekeyed = net.akehurst.kotlinx.utils.ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("_gen1")), unit.decl[0])
        dep.client = listOf(rekeyed, net.akehurst.kotlinx.utils.ResolvableReferenceDefault<ReferenceKey, Any>(ReferenceKey(listOf("C"))))
        val sr = processor.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()); resolvedReferenceHandling(ResolvedReferenceHandling.SKIP_RESOLVED) } })
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertSame(unit.decl[0], rekeyed.resolved)
        assertSame(unit.decl[1], (dep.client[1] as ResolvableReference<*, *>).resolved)
        assertEquals(2, sr.resolvedReferences.size)
    }

    @Test
    fun resolved_reference_in_asm__SKIP_RESOLVED_IN_OBJECTS__is_looked_up_again() {
        val r = processorAsm.process("pkg A { } use u : A", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val sr = processorAsm.semanticAnalysis(r.asm!!, Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()); resolvedReferenceHandling(ResolvedReferenceHandling.SKIP_RESOLVED_IN_OBJECTS) } })
        assertTrue(sr.issues.errors.isEmpty(), sr.issues.toString())
        assertEquals(1, sr.resolvedReferences.size)
    }

    @Test
    fun collection_of_references__p_gives_targets_and_nothing__ref_p_gives_references() {
        // CN6/CN7 (David 17 Dec 2026): 'x.p' on a collection of references = their targets (\$nothing if unresolved), declared kind; 'x.&p' = the references
        val r = process("pkg A { } dep d : A, X")
        val unit = unitOf(r.asm)
        val a = unit.decl[0]
        val dep = unit.decl[1] as KDep
        val og = net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection(
            processor.typesDomain, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault(),
            ObjectMappingPolicy.reflection(processor.typesDomain)
        )
        val typed = og.toTypedObject(dep, og.typeFor(dep, net.akehurst.language.types.asm.StdLibDefault.AnyType))
        val targets = assertIs<List<*>>(og.getProperty(typed, "client").self).map { (it as? net.akehurst.language.objectgraph.api.TypedObject)?.self ?: it }
        assertEquals(2, targets.size)
        assertSame(a, targets[0])
        assertEquals(Unit, targets[1])
        val refs = assertIs<List<*>>(og.getPropertyAsReference(typed, "client").self).map { (it as? net.akehurst.language.objectgraph.api.TypedObject)?.self ?: it }
        assertEquals(dep.client, refs)
        assertTrue(refs.all { it is ResolvableReference<*, *> })
    }

    // ---- RK2 (David 16 Dec 2026): the 'property' line of a collection-valued reference property resolves each name ----

    @Test
    fun collection_of_names__each_resolved_in_kotlin_object() {
        val r = process("pkg A { pkg B { } } pkg C { } dep d : A.B, C")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val a = unit.decl[0] as KPkg
        val dep = assertIs<KDep>(unit.decl[2])
        assertEquals(2, dep.client.size)
        val refs = dep.client.map { assertIs<ResolvableReference<*, *>>(it) }
        assertEquals(ReferenceKey(listOf("A", "B")), refs[0].reference)
        assertSame(a.decl[0], refs[0].resolved)
        assertSame(unit.decl[1], refs[1].resolved)
        assertTrue(refs.all { it.resolution == ResolutionState.RESOLVED })
        assertEquals(2, r.semanticAnalysis!!.resolvedReferences.size)
    }

    @Test
    fun collection_of_names__unresolved_one_is_error_others_resolved() {
        val r = process("pkg A { } dep d : X, A")
        assertEquals(1, r.allIssues.errors.size, r.allIssues.toString())
        assertTrue(r.allIssues.errors.single().message.contains("Reference 'X' not resolved"), r.allIssues.toString())
        val unit = unitOf(r.asm)
        val refs = (unit.decl[1] as KDep).client.map { assertIs<ResolvableReference<*, *>>(it) }
        assertEquals(ResolutionState.FAILED, refs[0].resolution)
        assertSame(unit.decl[0], refs[1].resolved)
    }

    @Test
    fun collection_of_names__each_resolved_in_asm() {
        val r = processorAsm.process("pkg A { pkg B { } } pkg C { } dep d : A.B, C", Agl.options { semanticAnalysis { sentenceContext(contextAsmSimple()) } })
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        val unit = r.asm!!.root.single() as AsmStructure
        @Suppress("UNCHECKED_CAST")
        val decl = unit.getProperty(PropertyValueName("decl")) as List<AsmStructure>
        val a = decl[0]
        @Suppress("UNCHECKED_CAST")
        val aDecl = a.getProperty(PropertyValueName("decl")) as List<AsmStructure>
        val client = decl[2].getProperty(PropertyValueName("client")) as Collection<*>
        val refs = client.map { assertIs<AsmReference>(it) }
        assertEquals(listOf("A", "B"), refs[0].reference.part)
        assertSame(aDecl[0], refs[0].resolved)
        assertSame(decl[1], refs[1].resolved)
    }

    @Test
    fun collection_of_names__empty_collection_is_not_an_error() {
        val r = process("pkg A { } dep d :")
        assertTrue(r.allIssues.errors.isEmpty(), r.allIssues.toString())
        assertEquals(0, (unitOf(r.asm).decl[1] as KDep).client.size)
    }
}
