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

package net.akehurst.language.documentation

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.types.processor.TypesIssues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

/**
 * The examples in 5_Documentation/issues/types.md: each raises its code, with its hint.
 */
class test_Doc_TypesIssues {

    private companion object {
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = 'a' NAME ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        /** the issues of the types definition on its own, and as the types definition of a language */
        fun issuesOf(types: String): List<LanguageIssue> {
            val typesStr = "namespace test.Test\n  import std\n" + types.trimIndent().prependIndent("  ")
            val own = Agl.registry.agl.types.processor!!.process(typesStr).allIssues.all.toList()
            val pr = Agl.processorFromStringSimple(GrammarString(grammarStr), typeStr = TypesString(typesStr))
            val lang = pr.issues.all.toList() + (pr.processor?.let { it.typesDomain; it.allIssues.all.toList() } ?: emptyList())
            return own + lang
        }

        fun assertRaises(definition: LanguageIssueDefinition, types: String) {
            val issues = issuesOf(types)
            val found = issues.filter { it.code == definition.code }
            if (found.isEmpty()) fail("expected an issue $definition, got:\n${issues.joinToString("\n")}")
            found.forEach { assertEquals(definition.hint, it.hint) }
        }
    }

    @Test
    fun TYP_001() = assertRaises(TypesIssues.TYP_001_GENERATED_NAME, "data Rule$1 { name: String }")

    @Test
    fun TYP_002() = assertRaises(TypesIssues.TYP_002_CHARACTERISTIC_ON_VALUE_TYPE, "data Person { cmp name: String }")

    @Test
    fun TYP_003() = assertRaises(TypesIssues.TYP_003_CHARACTERISTIC_ON_ANY, "data Box { cmp content: Any }")

    @Test
    fun TYP_004() = assertRaises(TypesIssues.TYP_004_REF_ON_MIXED_TYPE, "data Item { }\nunion Value = String | Item\ndata Box { ref content: Value }")

    @Test
    fun TYP_005() = assertRaises(TypesIssues.TYP_005_CHARACTERISTIC_MISSING, "data Item { }\ndata Box { content: Item }")

    @Test
    fun TYP_006() = assertRaises(TypesIssues.TYP_006_IMPORT_NOT_FOUND, "import shapes.common\ndata Box { name: String }")

    @Test
    fun TYP_007() = assertRaises(TypesIssues.TYP_007_TYPE_NOT_FOUND, "data Person { name: Strin }")

    @Test
    fun TYP_008() = assertRaises(TypesIssues.TYP_008_TYPE_ARGUMENT_COUNT, "data Person { names: List<String, Integer> }")

    @Test
    fun TYP_009() = assertRaises(TypesIssues.TYP_009_CONSTRUCTOR_PROPERTY_CONFLICT, "data Person {\n  constructor(val name: String)\n  constructor(val name: Integer)\n}")

    @Test
    fun TYP_010() = assertRaises(TypesIssues.TYP_010_DUPLICATE_PROPERTY, "data Person { name: String  name: String }")

    @Test
    fun TYP_011() = assertRaises(TypesIssues.TYP_011_DUPLICATE_TYPE_PARAMETER, "data Pair<A, A> { a: A }")

    @Test
    fun TYP_012() = assertRaises(TypesIssues.TYP_012_DUPLICATE_METHOD, "data Person {\n  fun greet(): String\n  fun greet(): String\n}")

    @Test
    fun TYP_013() = assertRaises(TypesIssues.TYP_013_ASSOCIATION_END_TYPE, "data Person { }\nassociation { end owner: Person  end name: String }")

    @Test
    fun TYP_014() = assertRaises(TypesIssues.TYP_014_DUPLICATE_TYPE, "data Person { name: String }\ndata Person { age: Integer }")

    @Test
    fun TYP_015() = assertRaises(TypesIssues.TYP_015_NULLABLE_UNION_ALTERNATIVE, "data Circle { }\ndata Square { }\ndata Drawing { var shape: Circle | Square? }")

    @Test
    fun TYP_016() = assertRaises(TypesIssues.TYP_016_SUPERTYPE_CYCLE, "data A : B { val a: String }\ndata B : A { val b: String }")

    @Test
    fun TYP_017() = assertRaises(TypesIssues.TYP_017_UNGUARDED_UNION_CYCLE, "union U = V | Integer\nunion V = U | String")

    @Test
    fun TYP_018() = assertRaises(TypesIssues.TYP_018_INHERITED_PROPERTY_CONFLICT, "interface X { var p: String }\ninterface Y { var p: Integer }\ndata Z : X, Y { }")

    @Test
    fun TYP_019() = assertRaises(TypesIssues.TYP_019_REDEFINED_PROPERTY_TYPE, "data Shape { val name: String }\ndata Circle : Shape { val name: Integer }")

    @Test
    fun TYP_020() = assertRaises(TypesIssues.TYP_020_VAL_REDEFINES_VAR, "data Shape { var name: String }\ndata Circle : Shape { val name: String }")

    @Test
    fun TYP_021() = assertRaises(TypesIssues.TYP_021_CMP_REF_CHANGED, "data Item { }\ndata A { ref val p: Item }\ndata B : A { cmp val p: Item }")

    @Test
    fun TYP_022() = assertRaises(TypesIssues.TYP_022_EXPANSIVE_SUPERTYPE, "data Box<T> { val v: T }\ndata C<T> : Box<C<C<T>>> { }")

    @Test
    fun TYP_023() = assertRaises(TypesIssues.TYP_023_STD_SUPERTYPE, "data Tree<T> : List<Tree<T>> { }")

    @Test
    fun TYP_024() = assertRaises(TypesIssues.TYP_024_REDEFINED_METHOD, "interface A { fun f(x: Integer): String }\ndata B : A { fun f(x: Integer): Any }")

    @Test
    fun TYP_025() = assertRaises(TypesIssues.TYP_025_INHERITED_METHOD_CONFLICT, "interface A { fun f(x: Integer): String }\ninterface B { fun f(x: String): String }\ndata C : A, B { }")

    @Test
    fun TYP_028() = assertRaises(TypesIssues.TYP_028_REF_ON_LIST_SEPARATED, "data Item { }\ndata A { ref val p: ListSeparated<Item, Item, Item> }")

    @Test
    fun TYP_030() = assertRaises(TypesIssues.TYP_030_IDN_PROPERTY, "data Item {\n  var idn name: String\n}")

    @Test
    fun TYP_032() = assertRaises(TypesIssues.TYP_032_DEFAULT_CYCLE, "data A {\n  constructor(x: A = A() { })\n}")

    @Test
    fun TYP_034() = assertRaises(TypesIssues.TYP_034_UNUSED_CONSTRUCTOR_PARAMETER, "data Person {\n  constructor(val name: String, nickname: String)\n}")

    // TYP-035 needs a Kotlin class: see jvmTest test_MethodBindingCheck

    @Test
    fun TYP_036() = assertRaises(TypesIssues.TYP_036_CMP_ON_SINGLETON, "singleton Hide\ndata Action { cmp val kind: Hide }")

    @Test
    fun TYP_038() = assertRaises(TypesIssues.TYP_038_DEFAULT_IN_REDEFINITION, "interface Base { fun f(x: Integer = 0): Integer }\ndata A : Base { fun f(x: Integer = 1): Integer }")

    @Test
    fun TYP_039() = assertRaises(TypesIssues.TYP_039_INHERITED_DEFAULTS_DIFFER, "interface A { fun f(x: Integer = 1): Integer }\ninterface B { fun f(x: Integer = 2): Integer }\ndata C : A, B { }")

    @Test
    fun TYP_040() = assertRaises(TypesIssues.TYP_040_PAIR_HOLDS_OBJECT, "data Item { }\ndata A { cmp val p: Pair<String, Item> }")

    @Test
    fun TYP_041() = assertRaises(TypesIssues.TYP_041_PROPERTY_AND_FIELD_MARKED, "data Item { }\ndata A { cmp val t: TupleType<cmp a: Item, n: Integer> }")

    @Test
    fun TYP_042() = assertRaises(TypesIssues.TYP_042_REFERENCE_IN_MAP_KEY, "data Item { }\ndata A { val m: Map<TupleType<ref a: Item>, Integer> }")

    @Test
    fun TYP_043() = assertRaises(TypesIssues.TYP_043_REFERENCE_IN_KEY, "data Item { }\ndata A {\n  constructor(val idn t: TupleType<ref a: Item>)\n}")

    @Test
    fun TYP_037() = assertRaises(TypesIssues.TYP_037_VALUE_TYPE_HOLDS_OBJECT, "data Person { }\nvalue Owner(val p: Person)")

    @Test
    fun TYP_045() = assertRaises(TypesIssues.TYP_045_DERIVED_CYCLE, "data A {\n  drv x: Integer = y + 1\n  drv y: Integer = x\n}")

    @Test
    fun TYP_046() = assertRaises(TypesIssues.TYP_046_INITIALISER_ORDER, "data A {\n  constructor(n: Integer)\n  val a: Integer = b\n  val b: Integer = n\n}")

    @Test
    fun TYP_047() = assertRaises(TypesIssues.TYP_047_INITIALISER_PARAMETER_MISSING, "data A {\n  constructor(n: Integer)\n  constructor()\n  val a: Integer = n\n}")

    @Test
    fun TYP_049() = assertRaises(TypesIssues.TYP_049_INHERITED_EXPRESSIONS_DIFFER, "interface X { drv d: Integer = 1 }\ninterface Y { drv d: Integer = 2 }\ndata Z : X, Y { }")

    @Test
    fun TYP_050() = assertRaises(TypesIssues.TYP_050_DERIVED_IDN_READS, "data A {\n  constructor(val n: String)\n  var m: String\n  drv idn k: String = n + m\n}")

    @Test
    fun TYP_048() = assertRaises(TypesIssues.TYP_048_INITIALISER_CYCLE, "data Node {\n  constructor()\n  cmp val next: Node = Node() { }\n}")

    @Test
    fun TYP_051() = assertRaises(TypesIssues.TYP_051_KEY_CYCLE, "data Package {\n  constructor(val name: String, ref val parent: Package)\n  drv idn id: String? = parent.id + name\n}")
    @Test
    fun TYP_052() = assertRaises(TypesIssues.TYP_052_TWO_CMP_ENDS, "data Whole { }\ndata Part { }\nassociation { end cmp var part: Part?  end cmp var whole: Whole? }")

    @Test
    fun TYP_053() = assertRaises(TypesIssues.TYP_053_CMP_OPPOSITE_NOT_SINGLE, "data Whole { }\ndata Part { }\nassociation { end cmp var part: List<Part>  end ref var whole: List<Whole> }")

    @Test
    fun TYP_054() = assertRaises(TypesIssues.TYP_054_END_NAME_CLASH, "data Person { var name: String }\ndata Car { }\nassociation { end ref var name: Car?  end ref var owner: Person? }")

    @Test
    fun TYP_055() = assertRaises(TypesIssues.TYP_055_END_REDEFINITION, "data Animal { }\ndata Dog : Animal { }\ndata Person { }\ndata Child : Person { ref var pet: Dog? }\nassociation { end ref var pet: Animal?  end ref var owner: Person? }")

    @Test
    fun TYP_056() = assertRaises(TypesIssues.TYP_056_LOOKUP_FORM, "value Key(val name: String) { val other: String }")

    @Test
    fun TYP_057() = assertRaises(TypesIssues.TYP_057_LOOKUP_TYPE, "data Item { val name: String }\nvalue Key(val context: String, val name: String) { drv item: Item = lookup(context, name) }")

    @Test
    fun TYP_058() = assertRaises(TypesIssues.TYP_058_VALUE_INTERFACE_SUPERTYPE, "value interface Key { }\ndata Thing : Key { }")

    @Test
    fun TYP_059() = assertRaises(TypesIssues.TYP_059_VALUE_TYPE_AS_SUPERTYPE, "value K(val n: String)\nvalue L : K(val n: String)")
}
