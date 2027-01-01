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

package net.akehurst.language.expressions.processor.nothingtokotlin

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.expressions.processor.CustomFunctionBuilder
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.EvaluationResult
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesAssociation
import net.akehurst.language.types.api.AssociationEnd
import net.akehurst.language.objectgraph.api.ExternalGetter
import net.akehurst.language.expressions.processor.ExternalGetterByReflection
import net.akehurst.language.types.builder.typesDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NkBox {
    var label: String? = "init"
    var extra: Any? = "init"
    var name: String = "init"
    var tag: List<String?> = emptyList()
    var nested: List<List<String?>> = emptyList()
    var entry: Map<String, String?> = emptyMap()
}

class NkItem(val name: String, val note: String?)

class NkPerson(val nick: String?)
class NkDoc
class NkPart

/** an application's own ExternalGetter (here delegating to the one by reflection), recording what agl gives it */
class NkRecordingGetter(private val inner: ExternalGetter) : ExternalGetter by inner {
    var constructorArgs: Map<String, Any?>? = null
    var linkValue: Any? = "unset"
    override fun createStructure(qualifiedName: QualifiedName, constructorArgs: Map<String, Any?>): Any? {
        this.constructorArgs = constructorArgs
        return inner.createStructure(qualifiedName, constructorArgs)
    }
    override fun setLinkEnd(association: TypesAssociation, end: AssociationEnd, obj: Any, value: Any?) {
        linkValue = value
        inner.setLinkEnd(association, end, obj, value)
    }
}

class NkHost {
    var lastArg: Any? = "unset"
}

/**
 * NK1 (David 27 Dec 2026): \$nothing, which is Unit inside agl, is given to Kotlin code as null at every boundary:
 * properties set by reflection (also Any?), collection elements at any depth, map values, arguments of bound methods and of functions that are not std.
 * A Kotlin target that cannot hold it is an ERROR. std methods and functions still work on agl values (\$nothing stays \$nothing).
 */
class test_NothingToKotlin {

    private companion object {
        /** NkBox has no mutators, its properties are set by reflection */
        val types: TypesDomain = typesDomain("Nk", true) {
            namespace("nk") {
                data("NkBox", NkBox::class) {
                    constructor_ { execution { _ -> NkBox() } }
                    propertyOf(setOf(VAR, STR), "label", "String", true)
                    propertyOf(setOf(VAR, STR), "extra", "Any", true)
                    propertyOf(setOf(VAR, STR), "name", "String", false)
                    propertyOf(setOf(VAR, STR), "tag", "List") { typeArgument("String", true) }
                    propertyOf(setOf(VAR, STR), "nested", "List") { typeArgument("List") { typeArgument("String", true) } }
                    propertyOf(setOf(VAR, STR), "entry", "Map") { typeArgument("String"); typeArgument("String", true) }
                }
                data("NkItem", NkItem::class) {
                    propertyOf(setOf(VAL, STR), "name", "String")
                    propertyOf(setOf(VAL, STR), "note", "String", true)
                }
                data("NkPerson", NkPerson::class) {
                    constructor_ {
                        // no execution: created by the ExternalGetter
                        parameter(setOf(VAL, STR), "nick", "String", true)
                    }
                }
                data("NkDoc", NkDoc::class)
                data("NkPart", NkPart::class)
                association {
                    end("NkDoc", setOf(REF, VAR), "doc", isNullable = true, ownedByAssociation = true)
                    end("NkPart", setOf(REF, VAR), "part", isNullable = true, ownedByAssociation = true)
                }
                data("NkHost", NkHost::class) {
                    propertyOf(setOf(VAR, STR), "lastArg", "Any", true)
                    methodPrimitive("take", "String") {
                        parameter("a", "String", true)
                        execution { self, args ->
                            (self as NkHost).lastArg = args[0]
                            "taken"
                        }
                    }
                }
            }
        }

        /** a function that is not std, it records its argument */
        var functionArg: Any? = "unset"
        val customFunctions = object : FunctionLib {
            val show: FunctionDefinitionFloating = CustomFunctionBuilder("show").apply {
                parameter("a", "String", true)
                returnType("String")
                execution { args -> functionArg = args[0]; "shown" }
            }.build()
            override val declaration: List<FunctionDefinitionFloating> get() = listOf(show)
            override fun findOwnedDeclarationOrNull(functionName: String): FunctionDefinitionFloating? = if (functionName == "show") show else null
        }

        fun og(issues: IssueHolder) = ObjectGraphAccessorMutatorByReflection(types, issues, LocationMapDefault(), ObjectMappingPolicy.reflection(types))
    }

    private fun evaluate(self: Any, expression: String): EvaluationResult {
        val og = og(IssueHolder(LanguageProcessorPhase.INTERPRET))
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og, customFunctions = customFunctions)
        val selfType = types.findTypeByQualifiedNameOrNull(QualifiedName("nk.${self::class.simpleName}"))!!.type()
        return interpreter.evaluateStrWithIssues(EvaluationContext.ofSelf(og.toTypedObject(self, selfType)), expression)
    }

    private fun createdBox(expression: String): NkBox {
        val r = evaluate(NkItem("i", null), expression)
        assertTrue(r.issues.isEmpty(), r.issues.joinToString("\n"))
        return assertIs<NkBox>(r.value.self)
    }

    @Test
    fun nullable_property_set_by_reflection_is_set_to_null() {
        assertNull(createdBox("NkBox() { label := \$nothing }").label)
    }

    @Test
    fun nullable_property_set_by_reflection_from_a_null_read_is_set_to_null() {
        assertNull(createdBox("NkBox() { label := note }").label)
    }

    @Test
    fun any_property_set_by_reflection_is_set_to_null_not_Unit() {
        assertNull(createdBox("NkBox() { extra := \$nothing }").extra)
    }

    @Test
    fun non_nullable_property_set_by_reflection_is_an_error() {
        val r = evaluate(NkItem("i", null), "NkBox() { name := \$nothing }")
        assertEquals(1, r.issues.size, r.issues.joinToString("\n"))
        val issue = r.issues.first()
        assertEquals(LanguageIssueKind.ERROR, issue.kind)
        // F7 (store check, David 30 Dec 2026): \$nothing does not fit 'name: String', so the mapping is not asked to set it
        assertEquals(net.akehurst.language.expressions.processor.ExpressionsIssues.EXP_150_STORE_CHECK.code, issue.code, issue.message)
        assertEquals("init", assertIs<NkBox>(r.value.self).name)
    }

    @Test
    fun list_elements_are_null() {
        assertEquals(listOf("a", null), createdBox("NkBox() { tag := List('a', \$nothing) }").tag)
    }

    @Test
    fun nested_list_elements_are_null() {
        assertEquals(listOf(listOf("a", null)), createdBox("NkBox() { nested := List(List('a', \$nothing)) }").nested)
    }

    @Test
    fun map_values_are_null() {
        assertEquals(mapOf("k" to null), createdBox("NkBox() { entry := Map(Pair('k', \$nothing)) }").entry)
    }

    @Test
    fun bound_method_argument_is_null() {
        val host = NkHost()
        val r = evaluate(host, "\$self.take(\$nothing)")
        assertTrue(r.issues.isEmpty(), r.issues.joinToString("\n"))
        assertEquals("taken", r.value.self)
        assertNull(host.lastArg)
    }

    @Test
    fun function_argument_is_null() {
        functionArg = "unset"
        val r = evaluate(NkItem("i", null), "show(\$nothing)")
        assertTrue(r.issues.isEmpty(), r.issues.joinToString("\n"))
        assertEquals("shown", r.value.self)
        assertNull(functionArg)
    }

    @Test
    fun std_methods_and_functions_keep_nothing() {
        val r = evaluate(NkItem("i", null), "List('a', \$nothing).contains(\$nothing)")
        assertTrue(r.issues.isEmpty(), r.issues.joinToString("\n"))
        assertEquals(true, r.value.self)
    }

    @Test
    fun m2m_mapping_sets_nullable_property_from_absent_value_to_null() {
        val m2m = """
            namespace test
            transform T(a: Nk, b: Nk) {
              top mapping Item2Box {
                domain a i: NkItem { note == n }
                domain b x: NkBox := NkBox() { label := n }
              }
            }
        """.trimIndent()
        val og = og(IssueHolder(LanguageProcessorPhase.INTERPRET))
        val src = og.toTypedObject(NkItem("x", null), types.findTypeByQualifiedNameOrNull(QualifiedName("nk.NkItem"))!!.type())
        val res = Agl.transform(
            M2mTransformString(m2m), mapOf(DomainReference("a") to types, DomainReference("b") to types),
            mapOf(SimpleName("Nk") to og), mapOf(DomainReference("a") to listOf(src)), emptyMap(), DomainReference("b")
        )
        assertTrue(res.issues.all.isEmpty(), res.issues.all.joinToString("\n"))
        assertEquals(1, res.targets.size)
        assertNull(assertIs<NkBox>(res.targets.first().self).label)
    }

    @Test
    fun application_external_getter_is_given_null_constructor_argument() {
        val getter = NkRecordingGetter(ExternalGetterByReflection(types))
        val og = ObjectGraphAccessorMutatorByReflection(types, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), getter)
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(og)
        val self = og.toTypedObject(NkItem("i", null), types.findTypeByQualifiedNameOrNull(QualifiedName("nk.NkItem"))!!.type())
        val r = interpreter.evaluateStrWithIssues(EvaluationContext.ofSelf(self), "NkPerson(nick := \$nothing) { }")
        assertTrue(r.issues.isEmpty(), r.issues.joinToString("\n"))
        assertEquals(mapOf("nick" to null), getter.constructorArgs)
        assertNull(assertIs<NkPerson>(r.value.self).nick)
    }

    @Test
    fun link_set_to_nothing_is_cleared_and_application_external_getter_is_given_null() {
        val getter = NkRecordingGetter(ExternalGetterByReflection(types))
        val og = ObjectGraphAccessorMutatorByReflection(types, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), getter)
        val doc = og.toTypedObject(NkDoc(), types.findTypeByQualifiedNameOrNull(QualifiedName("nk.NkDoc"))!!.type())
        val part = og.toTypedObject(NkPart(), types.findTypeByQualifiedNameOrNull(QualifiedName("nk.NkPart"))!!.type())
        og.setProperty(part, "doc", doc)
        assertTrue(og.getProperty(doc, "part").isNothing.not())
        og.setProperty(part, "doc", og.nothing())
        assertNull(getter.linkValue)
        assertTrue(og.getProperty(part, "doc").isNothing)
        assertTrue(og.getProperty(doc, "part").isNothing)
    }
}
