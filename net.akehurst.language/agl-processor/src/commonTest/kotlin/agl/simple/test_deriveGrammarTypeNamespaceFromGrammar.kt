/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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
import net.akehurst.language.agl.grammarTypeModel.GrammarTypeModelTest
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import net.akehurst.language.grammarTypemodel.builder.grammarTypeModel
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.UnionType
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import net.akehurst.language.types.api.PropertyCharacteristic

class test_deriveGrammarTypeNamespaceFromGrammar {

    private companion object {
        val grammarProc = Agl.registry.agl.grammar.processor ?: error("Internal error: AGL language processor not found")

        fun test(grammarStr: String, expectedTr: AsmTransformDomain, expectedTm: TypesDomain) {
            val result = grammarProc.process(grammarStr, Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars(Agl.registry))
                }
            })
            assertNotNull(result.asm)
            assertTrue(result.allIssues.isEmpty(), result.allIssues.toString())
            val grammarMdl = result.asm!!

            val grmrTypeModel = TypesDomainSimple(grammarMdl.name)
            grmrTypeModel.addNamespace(StdLibDefault)
            val atfg = AsmTransformDomainDefault.fromGrammarDomain(grammarMdl)
            //val actualTr = atfg.build()

            assertTrue(atfg.allIssues.isEmpty(), atfg.allIssues.toString())
            // val actualTm = atfg.typeModel

            // GrammarTypeModelTest.tmAssertEquals(expectedTm, actualTm)
            //  AsmTransformModelTest.trAssertEquals(expectedTr, actualTr)
        }
    }

    // --- Group ---
    @Test // S = ID (A | B)* ;
    fun concat_list_group_choice() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = ID (A | B)* ;
                A = NAME NUMBER ;
                B = NAME NAME ;
                leaf ID = "[a-z]" ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z][a-zA-Z0-9]+" ;
            }
        """.trimIndent()

        val result = grammarProc.process(grammarStr)
        assertNotNull(result.asm)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())

        val actual = AsmTransformDomainDefault.fromGrammarDomain(result.asm!!).asm!!.typesDomain!!
        val expected = typesDomain("Test", true) {
            grammarTypeNamespace("test.Test") {
                stringTypeFor("ID")
                stringTypeFor("NAME")
                stringTypeFor("NUMBER")
                dataFor("S", "S") {
                    propertyPrimitiveType("id", "String", false)
                    propertyListType("\$choiceList", false) {
                        ref("S$1")
                    }
                }
                union("S$1") {
                    typeRef("A",false)
                    typeRef("B",false)
                }
                dataFor("A", "A") {
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("number", "String", false)
                }
                dataFor("B", "B") {
                    propertyPrimitiveType("name", "String", false)
                    propertyPrimitiveType("name2", "String", false)
                }
            }
        }

        assertEquals(expected.asString(), actual.asString())
        GrammarTypeModelTest.tmAssertEquals(expected, actual)
    }

    @Test
    fun embedded() {
        val grammarStr = """
            namespace test
            grammar I {
                S = A | SA ;
                SA = S A ;
                A = a ;
                leaf a = 'a' ;
            }
            grammar O {
               S = B | SBC ;
               SBC = S BC ;
               BC = B | C ;
               B = 'b' I::S 'b' ;
               C = 'c' I::S 'c' ;
            }
        """.trimIndent()

        val result = grammarProc.process(grammarStr, Agl.options {
            semanticAnalysis {
                sentenceContext(contextFromRegistryGrammars(Agl.registry))
            }
        })
        assertNotNull(result.asm)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())

        val actual = AsmTransformDomainDefault.fromGrammarDomain(result.asm!!).asm!!.typesDomain!!
        val tmI = grammarTypeModel("test.I", "Inner") {
            stringTypeFor("a")
            dataFor("S", "S") {
                subtypes("A", "SA")
            }
            dataFor("SA", "SA") {
                supertypes("S")
                propertyDataTypeOf("s", "S", false)
                propertyDataTypeOf("a", "A", false)
            }
            dataFor("A", "A") {
                supertypes("S")
                propertyPrimitiveType("a", "String", false)
            }
        }
        val expected = grammarTypeModel(
            "test.O", "O", listOf(
                StdLibDefault,
                tmI.namespace[1]
            )
        ) {
            dataFor("S", "S") {
                subtypes("B", "SBC")
            }
            dataFor("SBC", "SBC") {
                supertypes("S")
                propertyDataTypeOf("s", "S", false)
                propertyDataTypeOf("bc", "BC", false)
            }
            dataFor("BC", "BC") {
                subtypes("B", "C")
                propertyDataTypeOf("s", "test.I.S", false) // common to all alternatives (EP22)
            }
            dataFor("C", "C") {
                supertypes("BC")
                propertyDataTypeOf("s", "test.I.S", false)
            }
            dataFor("B", "B") {
                supertypes("S", "BC")
                propertyDataTypeOf("s", "test.I.S", false)
            }
        }

        assertEquals(expected.asString(), actual.asString())
        GrammarTypeModelTest.tmAssertEquals(expected, actual)
    }

    @Test
    fun embedded_goal_inherited_by_the_embedded_grammar() {
        // the goal 'S' of 'I::S' is a rule that 'I' inherits from 'B': its type is the one of 'B' (before: "Internal error: type for 'S' not found")
        val grammarStr = """
            namespace test
            grammar B {
                S = 'x' ;
            }
            grammar I : B {
                T = 'y' ;
            }
            grammar O {
               R = 'r' I::S ;
            }
        """.trimIndent()

        val result = grammarProc.process(grammarStr, Agl.options {
            semanticAnalysis {
                sentenceContext(contextFromRegistryGrammars(Agl.registry))
            }
        })
        assertNotNull(result.asm)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())

        val actual = AsmTransformDomainDefault.fromGrammarDomain(result.asm!!).asm!!.typesDomain!!
        val r = actual.findFirstDefinitionByPossiblyQualifiedNameOrNull(net.akehurst.language.base.api.QualifiedName("test.O.R")) as? net.akehurst.language.types.api.StructuredType
        assertNotNull(r, actual.asString())
        assertEquals("test.B.S", r.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName("s"))?.typeInstance?.qualifiedTypeName?.value, actual.asString())
    }

    @Test
    fun embedded2() {
        val grammarStr = """
            namespace test
            grammar I {
                S = A | SA ;
                SA = S A ;
                A = a ;
                leaf a = 'a' ;
            }
            grammar O {
               S = B | S BC ;
               BC = B | C ;
               B = 'b' I::S 'b' ;
               C = 'c' I::S 'c' ;
            }
        """.trimIndent()

        val result = grammarProc.process(grammarStr, Agl.options {
            semanticAnalysis {
                sentenceContext(contextFromRegistryGrammars(Agl.registry))
            }
        })
        assertNotNull(result.asm)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())

        val actual = AsmTransformDomainDefault.fromGrammarDomain(result.asm!!).asm!!.typesDomain!!
        val tmI = grammarTypeModel("test.I", "Inner") {
            stringTypeFor("a")
            dataFor("S", "S") {
                subtypes("A", "SA")
            }
            dataFor("SA", "SA") {
                supertypes("S")
                propertyDataTypeOf("s", "S", false)
                propertyDataTypeOf("a", "A", false)
            }
            dataFor("A", "A") {
                supertypes("S")
                propertyPrimitiveType("a", "String", false)
            }
        }
        val expected = grammarTypeModel(
            "test.O", "O", listOf(
                StdLibDefault,
                tmI.namespace[1]
            )
        ) {
            unionFor("S", "S") {
                typeRef("B")
                tupleType {
                    typeRef("s", "test.O.S", false, setOf(PropertyCharacteristic.COMPOSITE))
                    typeRef("bc", "BC", false, setOf(PropertyCharacteristic.COMPOSITE))
                }
            }
            dataFor("BC", "BC") {
                subtypes("B", "C")
                propertyDataTypeOf("s", "test.I.S", false) // common to all alternatives (EP22)
            }
            dataFor("C", "C") {
                supertypes("BC")
                propertyDataTypeOf("s", "test.I.S", false)
            }
            dataFor("B", "B") {
                supertypes("BC")
                propertyDataTypeOf("s", "test.I.S", false)
            }
        }

        assertEquals(expected.asString(), actual.asString())
        GrammarTypeModelTest.tmAssertEquals(expected, actual)
    }

    @Test
    fun expressions_infix() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = exprList ;
                exprList = expr (';' expr)* ;
                expr = root | mul | add ;
                root = var | literal ;
                var = NAME ;
                literal = NUMBER ;
                mul = expr '*' expr ;
                add = expr '+' expr ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z]+" ;
            }
        """.trimIndent()

        val result = grammarProc.process(grammarStr)
        assertNotNull(result.asm)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())

        val actual = AsmTransformDomainDefault.fromGrammarDomain(result.asm!!).asm!!.typesDomain!!
        val expected = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("exprList", "ExprList", false)
                }
                dataFor("exprList", "ExprList") {
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyListOfTupleType(Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value, false) {
                        typeRef("expr", "Expr", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                }
                dataFor("expr", "Expr") {
                    subtypes("Root", "Mul", "Add")
                }
                dataFor("root", "Root") {
                    supertypes("Expr")
                    subtypes("Var", "Literal")
                }
                dataFor("var", "Var") {
                    supertypes("Root")
                    propertyPrimitiveType("name", "String", false)
                }
                dataFor("literal", "Literal") {
                    supertypes("Root")
                    propertyPrimitiveType("number", "String", false)
                }
                dataFor("mul", "Mul") {
                    supertypes("Expr")
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyDataTypeOf("expr2", "Expr", false)
                }
                dataFor("add", "Add") {
                    supertypes("Expr")
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyDataTypeOf("expr2", "Expr", false)
                }
            }
        }

        GrammarTypeModelTest.tmAssertEquals(expected, actual)
    }

    @Test
    fun expressions_sepList() {
        val grammarStr = """
            namespace test
            grammar Test {
                skip WS = "\s+" ;
                S = exprList ;
                exprList = expr (';' expr)* ;
                expr = root | mul | add ;
                root = var | literal ;
                mul = [expr / MUL_OP]2+ ;
                leaf MUL_OP = '*';
                add = [expr / ADD_OP]2+ ;
                leaf ADD_OP = '+';
                var = NAME ;
                literal = NUMBER ;
                leaf NUMBER = "[0-9]+" ;
                leaf NAME = "[a-zA-Z]+" ;
            }
        """.trimIndent()

        val result = grammarProc.process(grammarStr)
        assertNotNull(result.asm)
        assertTrue(result.allIssues.errors.isEmpty(), result.allIssues.toString())

        val actual = AsmTransformDomainDefault.fromGrammarDomain(result.asm!!).asm!!.typesDomain!!
        val expected = typesDomain("FromGrammarParsedGrammarUnit", true) {
            grammarTypeNamespace("test.Test") {
                dataFor("S", "S") {
                    propertyDataTypeOf("exprList", "ExprList", false)
                }
                dataFor("exprList", "ExprList") {
                    propertyDataTypeOf("expr", "Expr", false)
                    propertyListOfTupleType(Grammar2TransformRuleSet.UNNAMED_LIST_PROPERTY_NAME.value, false) {
                        typeRef("expr", "Expr", false, setOf(net.akehurst.language.types.api.PropertyCharacteristic.COMPOSITE))
                    }
                }
                dataFor("expr", "Expr") {
                    subtypes("Root", "Mul", "Add")
                }
                dataFor("root", "Root") {
                    supertypes("Expr")
                    subtypes("Var", "Literal")
                }
                dataFor("var", "Var") {
                    supertypes("Root")
                    propertyPrimitiveType("name", "String", false)
                }
                dataFor("literal", "Literal") {
                    supertypes("Root")
                    propertyPrimitiveType("number", "String", false)
                }
                dataFor("mul", "Mul") {
                    supertypes("Expr")
                    // the element type is the join of item and separator, 'Expr | String', which holds objects, so 'cmp'
                    propertyOf(setOf(VAR, CMP),"expr", "ListSeparated") {
                        unionTypeArgument("Expr", "String")
                        typeArgument("Expr")
                        typeArgument("String")
                    }
                }
                //listTypeOf("add", "Expr")
                dataFor("add", "Add") {
                    supertypes("Expr")
                    // the element type is the join of item and separator, 'Expr | String', which holds objects, so 'cmp'
                    propertyOf(setOf(VAR, CMP),"expr", "ListSeparated") {
                        unionTypeArgument("Expr", "String")
                        typeArgument("Expr")
                        typeArgument("String")
                    }
                }
            }
        }

        GrammarTypeModelTest.tmAssertEquals(expected, actual)
    }

    @Test
    fun override_choice__inherited_rules_keep_base_types() {
        val grammarStr = """
            namespace test
            grammar Base {
                S = P ;
                P = A | B ;
                A = 'a' ;
                B = 'b' C ;
                C = 'c' ;
            }
            grammar Derived : Base {
                override P = A | B | D ;
                D = 'd' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())

        val actual = result.processor!!.typesDomain
        val baseNs = actual.findNamespaceOrNull(QualifiedName("test.Base"))!!
        val derivedNs = actual.findNamespaceOrNull(QualifiedName("test.Derived"))!!

        // inherited rules (A, B, C) do not reach the overridden P, so their types are only in Base;
        // S reaches P, so Derived has its own copy of S (EP31 b)
        assertEquals(setOf("S", "P", "D"), derivedNs.ownedTypes.map { it.name.value }.toSet())
        assertEquals(setOf("S", "P", "A", "B", "C"), baseNs.ownedTypes.map { it.name.value }.toSet())
        val b = baseNs.findOwnedTypeOrNull(SimpleName("B")) as DataType
        assertEquals(listOf("c"), b.property.map { it.name.value })

        // Derived.P is a union, because A and B are owned by Base; base types get no supertype from Derived
        val baseP = baseNs.findOwnedTypeOrNull(SimpleName("P")) as DataType
        val derivedP = derivedNs.findOwnedTypeOrNull(SimpleName("P")) as UnionType
        assertEquals(listOf("A", "B", "D"), derivedP.alternatives.map { it.resolvedDefinition.name.value })
        assertEquals(listOf(baseP), b.supertypes.map { it.resolvedDefinition })
        // the alternative owned by Derived is a subtype of the overridden type, so the union conforms to it
        val d = derivedNs.findOwnedTypeOrNull(SimpleName("D")) as DataType
        assertEquals(listOf(baseP), d.supertypes.map { it.resolvedDefinition })
        assertTrue(derivedP.conformsTo(baseP))
        assertTrue(b.conformsTo(derivedP))
    }

    @Test
    fun override_choice__all_own_alternatives__subtype_of_overridden() {
        val grammarStr = """
            namespace test
            grammar Base {
                S = P ;
                P = A | B ;
                A = 'a' ;
                B = 'b' ;
            }
            grammar Derived : Base {
                override P = D | E ;
                D = 'd' ;
                E = 'e' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())

        val actual = result.processor!!.typesDomain
        val baseNs = actual.findNamespaceOrNull(QualifiedName("test.Base"))!!
        val derivedNs = actual.findNamespaceOrNull(QualifiedName("test.Derived"))!!
        val baseP = baseNs.findOwnedTypeOrNull(SimpleName("P")) as DataType
        val derivedP = derivedNs.findOwnedTypeOrNull(SimpleName("P")) as DataType
        assertEquals(listOf(baseP), derivedP.supertypes.map { it.resolvedDefinition })
        val d = derivedNs.findOwnedTypeOrNull(SimpleName("D")) as DataType
        assertEquals(listOf(derivedP), d.supertypes.map { it.resolvedDefinition })
        assertTrue(d.conformsTo(baseP))
    }

    @Test
    fun override_choice__inherited_rule_reaching_override_is_copied() {
        // EP31 b (David 2026-12-03): an inherited rule that reaches an overridden rule is re-derived
        // in the extending grammar's namespace; the copy is a new type, not a subtype of the base type
        val grammarStr = """
            namespace test
            grammar Base {
                S = 'x' Q ;
                Q = 'q' P ;
                P = A | B ;
                A = 'a' ;
                B = 'b' ;
            }
            grammar Derived : Base {
                override P = A | B | D ;
                D = 'd' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())

        val actual = result.processor!!.typesDomain
        val baseNs = actual.findNamespaceOrNull(QualifiedName("test.Base"))!!
        val derivedNs = actual.findNamespaceOrNull(QualifiedName("test.Derived"))!!
        assertEquals(setOf("S", "Q", "P", "D"), derivedNs.ownedTypes.map { it.name.value }.toSet())
        assertEquals(setOf("S", "Q", "P", "A", "B"), baseNs.ownedTypes.map { it.name.value }.toSet())

        val baseQ = baseNs.findOwnedTypeOrNull(SimpleName("Q")) as DataType
        val derivedQ = derivedNs.findOwnedTypeOrNull(SimpleName("Q")) as DataType
        val baseP = baseNs.findOwnedTypeOrNull(SimpleName("P"))!!
        val derivedP = derivedNs.findOwnedTypeOrNull(SimpleName("P"))!!
        assertEquals(baseP, baseQ.findOwnedPropertyOrNull(net.akehurst.language.types.api.PropertyName("p"))!!.typeInstance.resolvedDefinition)
        assertEquals(derivedP, derivedQ.findOwnedPropertyOrNull(net.akehurst.language.types.api.PropertyName("p"))!!.typeInstance.resolvedDefinition)
        val derivedS = derivedNs.findOwnedTypeOrNull(SimpleName("S")) as DataType
        assertEquals(derivedQ, derivedS.findOwnedPropertyOrNull(net.akehurst.language.types.api.PropertyName("q"))!!.typeInstance.resolvedDefinition)
        assertTrue(derivedQ.supertypes.isEmpty())

        // a sentence of Derived is built with the copied types
        val sentence = result.processor!!.process("xqd", Agl.options { parse { goalRuleName("S") } })
        assertTrue(sentence.allIssues.errors.isEmpty(), sentence.allIssues.toString())
        assertEquals("test.Derived.S", (sentence.asm!!.root[0] as net.akehurst.language.asm.api.AsmStructure).qualifiedTypeName.value)
    }

    private fun typeArgNames(t: net.akehurst.language.types.api.TypeInstance) = t.typeArguments.map { it.type.resolvedDefinition.name.value }
    private fun typeArgSignatures(t: net.akehurst.language.types.api.TypeInstance) = t.typeArguments.map { it.type.signature(null, 0) }

    @Test
    fun separatedList__element_type_is_join_of_item_and_separator() {
        // ListSeparated<E, I, S>: E the join of the item and separator types, their normalised union (union types design, David 26 Dec 2026),
        // also when a choice rule (x) makes a common supertype of them: a union is not collapsed to a common supertype (UN2)
        val grammarStr = """
            namespace test
            grammar Test {
                S = [a / op]2+ ;
                a = N ;
                op = O ;
                x = a | op ;
                leaf N = "[0-9]+" ;
                leaf O = '+' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(StdLibDefault.ListSeparated, pt.resolvedDefinition)
        assertEquals(listOf("test.Test.A | test.Test.Op", "test.Test.A", "test.Test.Op"), typeArgSignatures(pt))

        // items are typed as the item type, separators as the separator type
        val sentence = result.processor!!.process("1+2+3")
        assertTrue(sentence.allIssues.errors.isEmpty(), sentence.allIssues.toString())
        val list = (sentence.asm!!.root[0] as net.akehurst.language.asm.api.AsmStructure).property.values.single().value as net.akehurst.kotlinx.collections.ListSeparated<*, *, *>
        assertEquals(listOf("test.Test.A", "test.Test.Op", "test.Test.A", "test.Test.Op", "test.Test.A"), list.elements.map { (it as net.akehurst.language.asm.api.AsmStructure).qualifiedTypeName.value })
    }

    @Test
    fun separatedList__element_type_without_common_supertype_is_union() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = [a / O]2+ ;
                a = N ;
                leaf N = "[0-9]+" ;
                leaf O = '+' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(listOf("test.Test.A | std.String", "test.Test.A", "std.String"), typeArgSignatures(pt))
    }

    @Test
    fun choice_of_lists__rule__is_list_of_join_of_element_types() {
        // a choice whose alternatives are all lists is a List of the join of their element types (their normalised union),
        // also when a choice rule (x) makes a common supertype of them (UN2)
        val grammarStr = """
            namespace test
            grammar Test {
                S = l ;
                l = a+ | b+ ;
                a = 'a' N ;
                b = 'b' N ;
                x = a | b ;
                leaf N = "[0-9]+" ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(StdLibDefault.List, pt.resolvedDefinition)
        assertEquals(listOf("test.Test.A | test.Test.B"), typeArgSignatures(pt))
    }

    @Test
    fun choice_of_lists__item__is_list_of_join_of_element_types() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = 'p' (a+ | b+) ;
                a = 'a' N ;
                b = 'b' N ;
                x = a | b ;
                leaf N = "[0-9]+" ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(StdLibDefault.List, pt.resolvedDefinition)
        assertEquals(listOf("test.Test.A | test.Test.B"), typeArgSignatures(pt))
    }

    @Test
    fun choice_of_lists__no_common_supertype__is_list_of_union() {
        val grammarStr = """
            namespace test
            grammar Test {
                S = l ;
                l = a+ | b+ ;
                a = 'a' N ;
                b = 'b' N ;
                leaf N = "[0-9]+" ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(listOf("test.Test.A | test.Test.B"), typeArgSignatures(pt))
    }

    @Test
    fun choice_of_separated_lists__is_separated_list_of_joins() {
        // all alternatives separated lists: ListSeparated<join of E, join of I, join of S>
        val grammarStr = """
            namespace test
            grammar Test {
                S = l ;
                l = [a / op]2+ | [b / op2]2+ ;
                a = 'a' N ;
                b = 'b' N ;
                op = O ;
                op2 = P ;
                x = a | b ;
                y = op | op2 ;
                leaf N = "[0-9]+" ;
                leaf O = '+' ;
                leaf P = '-' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(StdLibDefault.ListSeparated, pt.resolvedDefinition)
        assertEquals(listOf("test.Test.A | test.Test.B | test.Test.Op | test.Test.Op2", "test.Test.A | test.Test.B", "test.Test.Op | test.Test.Op2"), typeArgSignatures(pt))

        val sentence = result.processor!!.process("a1+a2")
        assertTrue(sentence.allIssues.errors.isEmpty(), sentence.allIssues.toString())
    }

    @Test
    fun choice_of_separated_list_and_list__is_list_of_join() {
        // a separated list is a List of its elements, so with a list the choice is a List of the join of the element types
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                S = l ;
                l = [N / ',']2+ | N+ ;
                leaf N = "[0-9]+" ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val s = ns.findOwnedTypeOrNull(SimpleName("S")) as DataType
        val pt = s.property.single().typeInstance
        assertEquals(StdLibDefault.List, pt.resolvedDefinition)
        assertEquals(listOf("String"), typeArgNames(pt))

        for (sen in listOf("1,2", "1 2")) {
            val sentence = result.processor!!.process(sen)
            assertTrue(sentence.allIssues.errors.isEmpty(), sentence.allIssues.toString())
        }
    }

    @Test
    fun choice_supertype_pulls_up_property_nullable_in_some_alternatives_as_val() {
        // (David 26 Dec 2026) a pulled-up property is var only if all alternatives have the identical type, otherwise val:
        // a var 'e: E?' on the supertype would make the alternative's 'e: E' an invalid redefinition (Q5)
        val grammarStr = """
            namespace test
            grammar Test {
                S = B | C ;
                B = 'b' E? X ;
                C = 'c' E X ;
                E = 'e' ;
                X = 'x' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        fun prop(type: String, name: String) = (ns.findOwnedTypeOrNull(SimpleName(type)) as DataType).findOwnedPropertyOrNull(net.akehurst.language.types.api.PropertyName(name))!!
        val se = prop("S", "e")
        assertTrue(se.typeInstance.isNullable)
        assertTrue(se.isReadOnly, "S.e should be val")
        assertTrue(prop("S", "x").isReadWrite, "S.x should be var")
        assertTrue(prop("C", "e").isReadWrite)
        assertTrue(prop("B", "e").isReadWrite)
    }

    @Test
    fun replacing_override_not_compatible__not_a_subtype() {
        // (David 26 Dec 2026) the override's type (here each alternative of its choice) is a subtype of the overridden type only if compatible:
        // Base.L has 'e: Base.E', the overriding choice type Derived.L does not (its alternatives Derived.E and B have no such property),
        // so Derived.L is not a subtype of Base.L, and Derived.E does not inherit an 'e' that its objects never get
        val grammarStr = """
            namespace test
            grammar Base {
                S = 'x' L ;
                L = E ;
                E = 'e' F? ;
                F = '(' L ')' ;
            }
            grammar Derived : Base {
                override L = E | B ;
                B = 'b' ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val td = result.processor!!.typesDomain
        val baseL = td.findNamespaceOrNull(QualifiedName("test.Base"))!!.findOwnedTypeOrNull(SimpleName("L"))!!
        val derivedNs = td.findNamespaceOrNull(QualifiedName("test.Derived"))!!
        val derivedL = derivedNs.findOwnedTypeOrNull(SimpleName("L")) as DataType
        val derivedE = derivedNs.findOwnedTypeOrNull(SimpleName("E")) as DataType
        assertTrue(derivedL.supertypes.none { it.resolvedDefinition == baseL }, derivedL.supertypes.toString())
        assertEquals(null, derivedE.findAllPropertyOrNull(net.akehurst.language.types.api.PropertyName("e")))
        val redefinitionErrors = net.akehurst.language.types.processor.TypesSemanticAnalyser.checkRedefinedProperties(td, null, td).errors
        assertTrue(redefinitionErrors.isEmpty(), redefinitionErrors.toString())
    }

    @Test
    fun recursive_choice_of_concatenations__is_not_Nothing() {
        // 'instate' refers back to 'expression' while its tuple types are being made; it was typed Nothing inside 'expression',
        // which a union reads as "nullable" (union types design, David 26 Dec 2026)
        val grammarStr = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                expression = root | instate ;
                root = NAME ;
                instate = expression 'is' 'in' 'state' expression | expression 'is' 'in' 'observable' 'state' expression ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()

        val result = Agl.processorFromStringSimple(GrammarString(grammarStr))
        assertTrue(result.issues.errors.isEmpty(), result.issues.toString())
        val ns = result.processor!!.typesDomain.findNamespaceOrNull(QualifiedName("test.Test"))!!
        val expression = ns.findOwnedTypeOrNull(SimpleName("Expression")) as net.akehurst.language.types.api.UnionType
        assertEquals(listOf("Root", "Instate"), expression.alternatives.map { it.typeName.value })
        assertTrue(expression.alternatives.none { it.isNullable })
    }
}
