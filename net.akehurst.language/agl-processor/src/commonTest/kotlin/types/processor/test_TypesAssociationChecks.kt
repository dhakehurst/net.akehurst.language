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

package net.akehurst.language.types.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The static rules for association ends (W16 a, DP79a, N7, G3, DP73a; see 'Associations' in the types documentation) */
class test_TypesAssociationChecks {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        /** the codes of the errors of the types definition, also as the types definition of a language, each code once */
        fun errorCodes(types: String): List<String> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val own = Agl.registry.agl.types.processor!!.process(typesStr).allIssues.errors.toList()
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val lang = pr.issues.errors.toList() + (pr.processor?.let { it.typesDomain; it.allIssues.errors.toList() } ?: emptyList())
            return (own + lang).mapNotNull { it.code?.value }.distinct()
        }
    }

    @Test
    fun allowed_end_kinds() {
        listOf("A?", "List<A>", "Set<A>", "OrderedSet<A>", "Bag<A>", "Collection<A>").forEach { t ->
            assertEquals(emptyList(), errorCodes("data A { }\ndata B { }\nassociation { end ref var a: $t  end ref var b: B? }"), t)
        }
    }

    @Test
    fun map_end__TYP_013() {
        assertEquals(listOf("TYP-013"), errorCodes("data A { }\ndata B { }\nassociation { end ref var a: Map<String, A>  end ref var b: B? }"))
    }

    @Test
    fun list_separated_end__TYP_013() {
        assertEquals(listOf("TYP-013"), errorCodes("data A { }\ndata B { }\nassociation { end ref var a: ListSeparated<A, B>  end ref var b: B? }"))
    }

    @Test
    fun nested_collection_end__TYP_013() {
        assertEquals(listOf("TYP-013"), errorCodes("data A { }\ndata B { }\nassociation { end ref var a: List<List<A>>  end ref var b: B? }"))
    }

    @Test
    fun end_type_with_type_parameters__TYP_013() {
        assertEquals(listOf("TYP-013"), errorCodes("data Box<T> { }\ndata B { }\nassociation { end ref var box: Box?  end ref var b: B? }"))
    }

    @Test
    fun cmp_with_single_opposite_ok() {
        assertEquals(emptyList(), errorCodes("data Whole { }\ndata Part { }\nassociation { end cmp var part: List<Part>  end ref var whole: Whole? }"))
    }

    @Test
    fun owned_end_clashes_with_a_subtype_property__TYP_054() {
        assertEquals(listOf("TYP-054"), errorCodes("data A { }\ndata A2 : A { var b: String }\ndata B { }\nassociation { end owned ref var b: B?  end ref var a: A? }"))
    }

    @Test
    fun end_clashes_with_an_inherited_property__TYP_054() {
        assertEquals(listOf("TYP-054"), errorCodes("data A0 { var b: String }\ndata A : A0 { }\ndata B { }\nassociation { end ref var b: B?  end ref var a: A? }"))
    }

    @Test
    fun end_clashes_with_an_owned_end_of_another_association__TYP_054() {
        assertEquals(
            listOf("TYP-054"),
            errorCodes("data A { }\ndata B { }\ndata C { }\nassociation { end owned ref var x: B?  end ref var a: A? }\nassociation { end ref var x: C?  end ref var a2: A? }")
        )
    }

    @Test
    fun both_ends_same_name_on_one_type__TYP_054() {
        assertEquals(listOf("TYP-054"), errorCodes("data Node { }\nassociation { end ref var next: Node?  end ref var next: Node? }"))
    }

    @Test
    fun redefinition_of_end_same_type_ok() {
        assertEquals(emptyList(), errorCodes("data Animal { }\ndata Person { }\ndata Child : Person { ref var pet: Animal? }\nassociation { end ref var pet: Animal?  end ref var owner: Person? }"))
    }

    @Test
    fun redefinition_of_end_val_for_var__TYP_055() {
        assertEquals(listOf("TYP-055"), errorCodes("data Animal { }\ndata Person { }\ndata Child : Person { ref val pet: Animal? }\nassociation { end ref var pet: Animal?  end ref var owner: Person? }"))
    }

    @Test
    fun key_reads_owned_end__TYP_050() {
        assertTrue(
            "TYP-050" in errorCodes("data Person { }\ndata Car {\n  drv idn id: String = owner.toString()\n}\nassociation { end owned ref var owner: Person?  end ref var car: Car? }"),
        )
    }
}
