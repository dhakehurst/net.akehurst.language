/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * DP80a, Q27 (David 31 December 2026, 2 January 2027): a 'when' condition and a source template only ask. Setting an end of a new
 * object there may not change an object that existed before (EXP-163); new objects may link to each other.
 */
class test_m2mTransform_askingDoesNotChange {

    private companion object {
        val TYPES = """
            namespace d
              import std
              data Person {
                constructor(val name: String)
              }
              data Car {
                constructor(val name: String)
              }
              association { end ref var car: List<Car>  end ref var owner: Person? }
        """.trimIndent()

        val target by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Target"), SentenceContextAny(), TypesString(TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }

        /** both domains have the same types; the source model is [ogS] with [source], the target starts empty */
        fun run(ogS: ObjectGraphAccessorMutator, rules: String, source: List<TypedObject>) = Agl.transform(
            M2mTransformString("namespace example\ntransform T(s:${target.name.value}, d:${target.name.value}) {\n$rules\n}"),
            typeDomains = mapOf(DomainReference("s") to target, DomainReference("d") to target),
            accessorMutators = mapOf(target.name to ogS),
            domains = mapOf(DomainReference("s") to source, DomainReference("d") to emptyList()),
            ruleArguments = emptyMap(),
            targetDomainReference = DomainReference("d")
        )

        fun person(og: ObjectGraphAccessorMutator, name: String): TypedObject =
            og.createStructureValue("d.Person".asPossiblyQualifiedName, mapOf("name" to og.toTypedObject(AsmPrimitiveSimple.stdString(name), StdLibDefault.AnyType)))

        fun cars(og: ObjectGraphAccessorMutator, p: TypedObject): List<Any?> = (og.getProperty(p, "car").self as? List<*>) ?: emptyList<Any?>()

        fun relation(whenExpr: String) = """
            top relation R {
              domain s p: Person { name == n }
              domain d q: Person { name == n }
              when { $whenExpr }
            }
        """.trimIndent()
    }

    @Test
    fun a_when_may_not_link_to_an_existing_object() {
        val og = objectGraphSimpleAsm(target, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val p = person(og, "p")
        val res = run(og, relation("Car(name := 'spare') { owner := p } != ${'$'}nothing"), listOf(p))
        assertTrue(res.issues.errors.any { it.code?.value == "EXP-163" }, res.issues.toString())
        assertEquals(emptyList(), cars(og, p), "nothing is changed")
        assertEquals(0, res.targets.size, "a when with an ERROR does not hold")
    }

    @Test
    fun a_when_may_link_new_objects_to_each_other() {
        val og = objectGraphSimpleAsm(target, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
        val p = person(og, "p")
        val res = run(og, relation("Car(name := 'spare') { owner := Person(name := 'other') { } } != ${'$'}nothing"), listOf(p))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(emptyList(), cars(og, p))
        assertEquals(1, res.targets.size, "the when holds: the relation is applied")
    }
}
