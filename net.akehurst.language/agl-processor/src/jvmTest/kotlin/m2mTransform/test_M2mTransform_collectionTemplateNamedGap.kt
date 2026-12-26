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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransformTest.processor.M2mTransformTestRunner
import net.akehurst.language.m2mTransformTest.processor.contextFromM2mTransformDomain
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Application report (25 Dec 2026): enforcing a target collection template with a named gap ('rest:...')
 * that a 'where' call fills. The gap's elements go into the collection at the gap's place,
 * whether the collection is a constructor argument of its object or a settable property.
 */
class test_M2mTransform_collectionTemplateNamedGap {

    private companion object {
        val ED = TypesDomainSimple.fromString(
            SimpleName("Ed"), SentenceContextAny(), TypesString(
                """
                namespace ed
                  import std
                  data Section { constructor(val id: String, cmp val children: List<Child>) }
                  data Child { constructor(val name: String) }
                """.trimIndent()
            )
        ).asm!!
        val M2M = M2mTransform.typesDomain

        val DOC = TypesDomainSimple.fromString(
            SimpleName("Doc"), SentenceContextAny(), TypesString(
                """
                namespace doc
                  import std
                  data Document {
                    constructor(val id: String)
                    cmp var item: List<Item>
                  }
                  data Item { constructor(val name: String) }
                """.trimIndent()
            )
        ).asm!!

        // the list of property templates is a constructor argument of ObjectTemplate
        val TRANSFORM_CTOR_ARG = """
            namespace test
            transform EdToM2m(ed: Ed, m: M2mTransform) {
              top relation Section2Template {
                domain ed s: Section { id == i  children == cs }
                domain m o: ObjectTemplate {
                  typeRef == NamedTypeReference { &typeDefinition == 'Section'  typeArguments == [ ]  isNullable == false }
                  propertyTemplate == [
                    PropertyTemplate { propertyName == SimpleName { value == 'id' }  isReference == false
                      rhs == PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == i } } }
                    rest:...
                  ]
                }
                where { relate all Child2Property { ed := cs  m := rest } }
              }
              relation Child2Property {
                domain ed c: Child { name == n }
                domain m pt: PropertyTemplate { propertyName == SimpleName { value == n }  isReference == false
                  rhs == PropertyTemplateExpression { expression == LiteralExpression { qualifiedTypeName == QualifiedName { value == 'std.String' }  value == '' } } }
              }
            }
        """.trimIndent()

        fun ptText(name: String, value: String) =
            "PropertyTemplate(propertyName := SimpleName(value := '$name') { }, rhs := PropertyTemplateExpression(expression := LiteralExpression(qualifiedTypeName := QualifiedName(value := 'std.String') { }, value := '$value') { }) { }, isReference := false) { }"

        val SECTION = "Section(id := 's1', children := List(Child(name := 'a') { }, Child(name := 'b') { })) { }"
        val TEMPLATE = "ObjectTemplate(" +
                "typeRef := NamedTypeReference(&typeDefinition := 'Section', typeArguments := List(), isNullable := false) { }, " +
                "propertyTemplate := List(${ptText("id", "s1")}, ${ptText("a", "")}, ${ptText("b", "")})" +
                ") { }"

        val TEST_CTOR_ARG = """
            namespace test
            transform-test T for EdToM2m {
              test-case Holds {
                domain ed := $SECTION
                domain m := $TEMPLATE
                expect holds
              }
              test-case ToM {
                domain ed := $SECTION
                expect target m := $TEMPLATE
              }
              test-case ToEd {
                domain m := $TEMPLATE
                expect target ed := $SECTION
              }
            }
        """.trimIndent()

        // the list of items is a settable property of Document
        val TRANSFORM_PROPERTY = """
            namespace test
            transform EdToDoc(ed: Ed, d: Doc) {
              top relation Section2Document {
                domain ed s: Section { id == i  children == cs }
                domain d o: Document {
                  id == i
                  item == [ Item { name == 'first' }  rest:... ]
                }
                where { relate all Child2Item { ed := cs  d := rest } }
              }
              relation Child2Item {
                domain ed c: Child { name == n }
                domain d itm: Item { name == n }
              }
            }
        """.trimIndent()

        val DOCUMENT = "Document(id := 's1') { item := List(Item(name := 'first') { }, Item(name := 'a') { }, Item(name := 'b') { }) }"

        val TEST_PROPERTY = """
            namespace test
            transform-test T for EdToDoc {
              test-case Holds {
                domain ed := $SECTION
                domain d := $DOCUMENT
                expect holds
              }
              test-case ToD {
                domain ed := $SECTION
                expect target d := $DOCUMENT
              }
              test-case ToEd {
                domain d := $DOCUMENT
                expect target ed := $SECTION
              }
            }
        """.trimIndent()
    }

    private fun ogReflection(td: TypesDomain, issues: IssueHolder) =
        ObjectGraphAccessorMutatorByReflection(td, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(td), StdFunctionLib)

    private fun runTest(transform: String, test: String, typeDomains: Map<DomainReference, TypesDomain>, ogs: Map<SimpleName, net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator>) {
        val m2m = Agl.m2mTransformDomain(M2mTransformString(transform), typeDomains).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
        val res = Agl.registry.agl.m2mTransformTest.processor!!.process(
            test,
            Agl.options { semanticAnalysis { sentenceContext(contextFromM2mTransformDomain(m2m)) } }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val result = M2mTransformTestRunner.run(res.asm!!.allTransformTest.single(), typeDomains, ogs)
        assertTrue(result.passed, result.asString())
    }

    @Test
    fun named_gap_in_constructor_argument_list() {
        runTest(
            TRANSFORM_CTOR_ARG, TEST_CTOR_ARG,
            mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M),
            mapOf(
                SimpleName("Ed") to objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
                SimpleName("M2mTransform") to ogReflection(M2M, IssueHolder(LanguageProcessorPhase.INTERPRET))
            )
        )
    }

    @Test
    fun named_gap_in_settable_property_list() {
        runTest(
            TRANSFORM_PROPERTY, TEST_PROPERTY,
            mapOf(DomainReference("ed") to ED, DomainReference("d") to DOC),
            mapOf(
                SimpleName("Ed") to objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault()),
                SimpleName("Doc") to objectGraphSimpleAsm(DOC, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            )
        )
    }
}
