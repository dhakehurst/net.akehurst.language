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

package net.akehurst.language.agl.simple

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.LanguageProcessor
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Part I, replacing a sentence (DP82a) with association ends (review drop-P3 D1): the references of an old object are not resolved again,
 * in this step or a later one, because it is in no domain any more.
 * 'Person.car' and 'Car.owner' are the two ends of an association. File A has car c with '&owner := p'; file B has person p with '&car := c'.
 * File A is parsed again (its new car is also named c). Right: no ERROR, and p is linked only to the new car.
 * Faulty: the old car's text 'p' is resolved again, so p is also linked to the old car (List end), or both links fail (single end).
 */
class test_AssociationEnds_reparse {

    private companion object {
        fun grammarStr(carIsList: Boolean) = GrammarString(
            """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                model = person* carDecl* ;
                person = 'person' NAME ${if (carIsList) "NAME*" else "NAME"} ;
                carDecl = car | owned ;
                car = 'car' NAME ;
                owned = 'car' NAME 'owner' NAME ;
                leaf NAME = "[a-z0-9]+" ;
            }
            """.trimIndent()
        )

        fun typesStr(carEnd: String, ownerKind: String = "var") = TypesString(
            """
            namespace test.model
              import std
              data Model {
                cmp var person: List<Person>
                cmp var car: List<Car>
              }
              data Person { var name: String }
              data Car { var name: String }
              association { end ref var car: $carEnd  end ref $ownerKind owner: Person? }
            """.trimIndent()
        )

        fun transformStr(carIsList: Boolean) = AsmTransformString(
            """
            namespace test
            asm-transform Test {
                import-types test.model
                model: Model() { person := with(child[0]) children as List<Person>  car := with(child[1]) children as List<Car> }
                person: Person() { name := child[1]  ${if (carIsList) "&car := with(child[2]) children.map({ n -> List(n as String) })" else "&car := child[2]"} }
                carDecl: child[0] as Car
                car: Car() { name := child[1] }
                owned: Car() { name := child[1]  &owner := child[3] }
            }
            """.trimIndent()
        )

        val referenceStr = CrossReferenceString(
            """
            namespace test
              references model {
                refer-to Person by name
                refer-to Car by name
                in Person { property car refers-to Car }
                in Car { property owner refers-to Person }
              }
            """.trimIndent()
        )

        fun processor(carIsList: Boolean, refs: CrossReferenceString = referenceStr, ownerKind: String = "var"): LanguageProcessor<Asm, SentenceContext> = Agl.processorFromStringSimple(
            grammarStr(carIsList), typeStr = typesStr(if (carIsList) "List<Car>" else "Car?", ownerKind), transformStr = transformStr(carIsList), referenceStr = refs
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!

        fun model(asm: Asm?) = asm!!.root.first() as AsmStructure

        fun named(model: AsmStructure, list: String, name: String) = (model.getProperty(PropertyValueName(list)) as Collection<*>).map { it as AsmStructure }
            .first { it.getProperty(PropertyValueName("name")) == name }

        /** the objects held at [name] of [obj] (resolved references followed) */
        fun objects(obj: AsmStructure, name: String): List<AsmStructure> = when (val v = obj.getPropertyOrNull(PropertyValueName(name))) {
            null -> emptyList()
            is Collection<*> -> v.mapNotNull { target(it) }
            is net.akehurst.language.asm.api.AsmList -> v.elements.mapNotNull { target(it) }
            else -> listOfNotNull(target(v))
        }

        fun target(v: Any?): AsmStructure? = when (v) {
            is AsmReference -> v.value
            is AsmStructure -> v
            else -> null
        }

        fun reparse(carIsList: Boolean, personFileFirst: Boolean = false) {
            val processor = processor(carIsList)
            val context = contextAsmSimple()
            fun process(id: String, sentence: String) = processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })
            val b0 = if (personFileFirst) process("B", "person p c") else null
            val a1 = process("A", "car c owner p")
            if (personFileFirst) assertEquals(emptyList(), a1.allIssues.errors.toList(), a1.allIssues.toString())
            val b = b0 ?: process("B", "person p c")
            if (personFileFirst.not()) assertEquals(emptyList(), b.allIssues.errors.toList(), b.allIssues.toString())
            val p = named(model(b.asm), "person", "p")
            val c1 = named(model(a1.asm), "car", "c")
            assertEquals(listOf(c1), objects(p, "car"))
            // file A parsed again: a new car, also named c
            val a2 = process("A", "car c owner p")
            assertEquals(emptyList(), a2.allIssues.errors.toList(), a2.allIssues.toString())
            val c2 = named(model(a2.asm), "car", "c")
            assertTrue(c1 !== c2)
            assertEquals(listOf(c2), objects(p, "car"), "p is linked only to the new car")
            assertEquals(listOf(p), objects(c2, "owner"))
            assertSame(null, objects(c1, "owner").firstOrNull(), "the old car holds nothing")
        }
    }

    @Test
    fun reparse_owner_file__list_end__person_linked_only_to_the_new_car() = reparse(carIsList = true)

    @Test
    fun reparse_owner_file__single_end__no_error_and_person_linked_to_the_new_car() = reparse(carIsList = false)

    @Test
    fun reparse_owner_file__person_file_first__list_end() = reparse(carIsList = true, personFileFirst = true)

    @Test
    fun reparse_owner_file__person_file_first__single_end() = reparse(carIsList = false, personFileFirst = true)

    // identity review V4 (rule 10 (i)): a name that found nothing in its own step is tried again at the end of later steps

    @Test
    fun name_of_another_file_found_in_a_later_step__resolved_and_linked() {
        val processor = processor(true)
        val context = contextAsmSimple()
        fun process(id: String, sentence: String) = processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })
        val a = process("A", "car c owner p")
        assertEquals(listOf<String?>("REF-037"), a.allIssues.errors.map { it.code?.value }, a.allIssues.toString())
        val b = process("B", "person p")
        assertEquals(emptyList(), b.allIssues.errors.toList(), b.allIssues.toString())
        val p = named(model(b.asm), "person", "p")
        val c = named(model(a.asm), "car", "c")
        assertEquals(listOf(p), objects(c, "owner"))
        assertEquals(listOf(c), objects(p, "car"))
    }

    @Test
    fun name_of_another_file_still_not_found__no_new_error() {
        val processor = processor(true)
        val context = contextAsmSimple()
        fun process(id: String, sentence: String) = processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })
        val a = process("A", "car c owner p")
        val b = process("B", "person q")
        assertEquals(emptyList(), b.allIssues.errors.toList(), b.allIssues.toString())
        assertEquals(emptyList(), objects(named(model(a.asm), "car", "c"), "owner"))
        // still tried again in the step after
        val b2 = process("C", "person p")
        assertEquals(emptyList(), b2.allIssues.errors.toList(), b2.allIssues.toString())
        assertEquals(listOf(named(model(b2.asm), "person", "p")), objects(named(model(a.asm), "car", "c"), "owner"))
    }

    @Test
    fun name_of_a_file_parsed_again__not_tried_again() {
        // D1: the names of the old objects of a file parsed again are not tried again
        val processor = processor(true)
        val context = contextAsmSimple()
        fun process(id: String, sentence: String) = processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })
        val a1 = process("A", "car c owner p")
        val a2 = process("A", "car d")
        val b = process("B", "person p")
        assertEquals(emptyList(), b.allIssues.errors.toList(), b.allIssues.toString())
        val p = named(model(b.asm), "person", "p")
        assertEquals(emptyList(), objects(p, "car"))
        assertEquals(emptyList(), objects(named(model(a1.asm), "car", "c"), "owner"))
        assertTrue(a2.allIssues.errors.isEmpty(), a2.allIssues.toString())
    }

    @Test
    fun identity_of_another_file_reading_a_name_resolved_in_a_later_step__computed_then() {
        // rule 10 (ii) for other sentences: car c's identity reads its owner's name, known only once 'p' is found in file B's step
        val refs = CrossReferenceString(
            """
            namespace test
              references model {
                identify Car by owner.name
                refer-to Person by name
                refer-to Car by name
                in Person { property car refers-to Car }
                in Car { property owner refers-to Person }
              }
            """.trimIndent()
        )
        val processor = processor(true, refs, ownerKind = "val")
        val context = contextAsmSimple()
        fun process(id: String, sentence: String) = processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })
        val a = process("A", "car c owner p")
        val c = named(model(a.asm), "car", "c") as net.akehurst.language.asm.simple.AsmStructureSimple
        assertTrue(c.objectIdentity !is net.akehurst.language.reference.asm.ObjectIdentity.Known, "${c.objectIdentity}")
        val b = process("B", "person p")
        assertEquals(emptyList(), b.allIssues.errors.toList(), b.allIssues.toString())
        val id = c.objectIdentity
        assertTrue(id is net.akehurst.language.reference.asm.ObjectIdentity.Known, "$id")
        assertEquals(listOf<Any?>("p"), id.identity)
        assertEquals(listOf<Any>(c), context.identityIndex.entriesOf("A").map { it.first })
    }

    @Test
    fun identity_of_another_file_reading_a_released_object__computed_again() {
        // DP82a with rule 10 (ii): car c's identity (file A) reads its owner's name; file B, which holds the owner, is parsed again without p,
        // so c's owner is released and c has no identity any more, in the same step
        val refs = CrossReferenceString(
            """
            namespace test
              references model {
                identify Car by owner.name
                refer-to Person by name
                refer-to Car by name
                in Person { property car refers-to Car }
                in Car { property owner refers-to Person }
              }
            """.trimIndent()
        )
        val processor = processor(true, refs, ownerKind = "val")
        val context = contextAsmSimple()
        fun process(id: String, sentence: String) = processor.process(sentence, Agl.options { parse { sentenceIdentity { id } }; semanticAnalysis { sentenceContext(context) } })
        val b1 = process("B", "person p")
        assertEquals(emptyList(), b1.allIssues.errors.toList(), b1.allIssues.toString())
        val a = process("A", "car c owner p")
        assertEquals(emptyList(), a.allIssues.errors.toList(), a.allIssues.toString())
        val c = named(model(a.asm), "car", "c") as net.akehurst.language.asm.simple.AsmStructureSimple
        val id1 = c.objectIdentity
        assertTrue(id1 is net.akehurst.language.reference.asm.ObjectIdentity.Known, "$id1")
        assertEquals(listOf<Any?>("p"), id1.identity)
        // file B parsed again: p is gone
        process("B", "person q")
        val id2 = c.objectIdentity
        assertTrue(id2 !is net.akehurst.language.reference.asm.ObjectIdentity.Known, "$id2")
        assertEquals(emptyList(), context.identityIndex.entriesOf("A").map { it.first })
    }
}
