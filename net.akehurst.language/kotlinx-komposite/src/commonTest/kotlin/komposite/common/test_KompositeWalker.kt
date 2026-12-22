/**
 * Copyright (C) 2019 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.kotlinx.komposite.common

import net.akehurst.language.base.api.PublicValueType
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.regex.api.EscapedLiteral
import net.akehurst.language.regex.api.UnescapedPattern
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain
import kotlin.js.ExperimentalJsExport
import kotlin.js.JsExport
import kotlin.jvm.JvmInline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import net.akehurst.kotlinx.komposite.api.KompositeException

@OptIn(ExperimentalJsExport::class)
//@JsExport
data class A(
    val prop1: String = "hello"
)

data class B(
    val name: List<String> = listOf("x", "y"),
    val metaInfo: Map<String, String> = mapOf("k" to "v")
)

@JvmInline
value class AValueClass(override val value: String) : PublicValueType

class test_KompositeWalker {

    @Test
    fun walk_null_with_no_type() {
        val reg = DatatypeRegistry()
        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            nullValue() { path, info, type ->
                result += "null:${type.typeName}"
                info
            }
        }

        val data = null
        sut.walk(WalkInfo(null, ""), data)

        val expected = "null:Nothing"

        assertEquals(expected, result)
    }

    @Test
    fun walk_null_with_non_nullable_type() {
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
        """, emptyMap()
        )
        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            nullValue() { path, info, type ->
                result += "null:${type.typeName}"
                info
            }
        }

        val data = null
        val type = reg.findFirstDefinitionOrNull(SimpleName("String"))!!.type(isNullable = false)
        // a null value with a non-nullable type is an error (David 9 Dec 2026)
        val e = assertFailsWith<KompositeException> { sut.walk(WalkInfo(null, ""), data, type) }
        assertEquals("data is null but targetType is not nullable: kotlin.String", e.message)
        assertEquals("", result)
    }

    @Test
    fun walk_null_with_nullable_type() {
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
        """, emptyMap()
        )
        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            nullValue() { path, info, type ->
                result += "null:${type.typeName}"
                info
            }
        }

        val data = null
        val type = reg.findFirstDefinitionOrNull(SimpleName("String"))!!.type(isNullable = true)
        sut.walk(WalkInfo(null, ""), data, type)

        val expected = "null:String"

        assertEquals(expected, result)
    }

    @Test
    fun walk_primitive_String_no_type() {
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
        """, emptyMap()
        )

        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            primitive { path, info, obj, type, mapper ->
                result += "'$obj':${type.name}"
                info
            }
        }

        val data = "Hello"
        sut.walk(WalkInfo(null, ""), data, null)

        assertEquals("'Hello':String", result)
    }

    @Test
    fun walk_primitive_String_with_type() {
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
        """, emptyMap()
        )

        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            primitive { path, info, obj, type, mapper ->
                result += "'$obj':${type.name}"
                info
            }
        }

        val data = "Hello"
        val type = reg.findFirstDefinitionOrNull(SimpleName("String"))!!.type()
        sut.walk(WalkInfo(null, ""), data, type)

        assertEquals("'Hello':String", result)
    }

    @Test
    fun walk_primitive_AValueClass_no_type() {
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
            namespace net.akehurst.language.komposite.common
                value AValueClass(value: String)
            
        """, emptyMap()
        )

        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            primitive { path, info, obj, type, mapper ->
                result += "'$obj':${type.name}"
                info
            }
        }

        val data = "Hello"
        sut.walk(WalkInfo(null, ""), data, null)

        assertEquals("'Hello':String", result)
    }

    @Test
    fun walk_primitive_AValueClass_with_type() {
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
            namespace net.akehurst.language.komposite.common
                value AValueClass(value: String)
            
        """, emptyMap()
        )

        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            primitive { path, info, data, type, mapper ->
                result += "'$data':${type.name}"
                info
            }
            valueType { path, info, data, type, value, mapper ->
                result += "'$data':${type.name}"
                info
            }
        }

        val data = "Hello"
        val type = reg.findFirstDefinitionOrNull(SimpleName("AValueClass"))!!.type()
        // a plain String is not an AValueClass: the mismatch is an error (David 9 Dec 2026)
        val e = assertFailsWith<KompositeException> { sut.walk(WalkInfo(null, ""), data, type) }
        assertEquals("data of type 'kotlin.String' does not conform to the declared type 'net.akehurst.language.komposite.common.AValueClass'", e.message)
        assertEquals("", result)
    }

    @Test
    fun walk_regex_value_classes_with_type() {
        // agl-regex value classes are PublicValueType through EscapedValue/UnescapedValue
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
            namespace net.akehurst.language.regex.api
                value EscapedLiteral(value: String)
                value UnescapedPattern(value: String)
            
        """, emptyMap()
        )

        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            valueType { path, info, data, type, value, mapper ->
                result += "'$value':${type.name};"
                info
            }
        }

        val lit: Any = EscapedLiteral("a.b")
        sut.walk(WalkInfo(null, ""), lit, reg.findFirstDefinitionOrNull(SimpleName("EscapedLiteral"))!!.type())
        val pat: Any = UnescapedPattern("[a-z]+")
        sut.walk(WalkInfo(null, ""), pat, reg.findFirstDefinitionOrNull(SimpleName("UnescapedPattern"))!!.type())

        assertEquals("'a.b':EscapedLiteral;'[a-z]+':UnescapedPattern;", result)
    }

    @Test
    fun walk_primitive_AValueClass_instance_with_type() {
        // as walk_primitive_AValueClass_with_type, but the data is a real (boxed) AValueClass value
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin
                primitive String
            
            namespace net.akehurst.language.komposite.common
                value AValueClass(value: String)
            
        """, emptyMap()
        )

        var result = ""
        val sut = kompositeWalker<String?, String>(reg) {
            primitive { path, info, data, type, mapper ->
                result += "'$data':${type.name}"
                info
            }
            valueType { path, info, data, type, value, mapper ->
                result += "'$value':${type.name}"
                info
            }
        }

        val data: Any = AValueClass("Hello")
        val type = reg.findFirstDefinitionOrNull(SimpleName("AValueClass"))!!.type()
        sut.walk(WalkInfo(null, ""), data, type)

        assertEquals("'Hello':AValueClass", result)
    }

    @Test
    fun walk_Map_no_type() {
        var result = ""
        val reg = DatatypeRegistry()
        reg.registerFromAglTypesString(
            """
            namespace kotlin 
                primitive Int
                primitive String
            
            namespace kotlin.collections 
               collection Map<K,V>
            
        """, emptyMap()
        )
        val sut = kompositeWalker<String, String>(reg) {
            primitive { path, info, value, type, m ->
                when (value) {
                    is Int -> result += "${value}:${type.name}"
                    is String -> result += "'${value}':${type.name}"
                }
                info
            }
            mapBegin { path, info, map, type, et, vt ->
                result += "Map<${et.typeName},${vt.typeName}> { "
                info
            }
            mapEntryKeyBegin { path, info, entry, et, vt ->
                result += "["
                info
            }
            mapEntryKeyEnd { path, info, entry, et, vt ->
                result += "]"
                info
            }
            mapEntryValueBegin { path, info, entry, et, vt ->
                result += " = "
                info
            }
            mapEntryValueEnd { path, info, entry, et, vt -> info }
            mapSeparate { path, info, map, type, previousEntry, et, vt ->
                result += ", "
                info
            }
            mapEnd { path, info, map, type, et, vt ->
                result += " }"
                info
            }
        }

        val data = mapOf<String, Int>(
            "a" to 1,
            "b" to 2,
            "c" to 3
        )
        sut.walk(WalkInfo("", ""), data, null)
        val expected = "Map<Any,Any> { ['a':String] = 1:Int, ['b':String] = 2:Int, ['c':String] = 3:Int }"
        assertEquals(expected, result)
    }

    @Test
    fun walk_Map_with_type() {
        var result = ""
        val reg = DatatypeRegistry()
        val tm = typesDomain("Test",true) {}
        reg.registerFromTypeModel(tm, emptyMap())
        val sut = kompositeWalker<String, String>(reg) {
            primitive { path, info, value, type, m ->
                when (value) {
                    is Int -> result += "${value}:${type.name}"
                    is String -> result += "'${value}':${type.name}"
                }
                info
            }
            mapBegin { path, info, map, type, et, vt ->
                result += "Map<${et.typeName},${vt.typeName}> { "
                info
            }
            mapEntryKeyBegin { path, info, entry, et, vt ->
                result += "["
                info
            }
            mapEntryKeyEnd { path, info, entry, et, vt ->
                result += "]"
                info
            }
            mapEntryValueBegin { path, info, entry, et, vt ->
                result += " = "
                info
            }
            mapEntryValueEnd { path, info, entry, et, vt -> info }
            mapSeparate { path, info, map, type, previousEntry, et, vt ->
                result += ", "
                info
            }
            mapEnd { path, info, map, type, et, vt ->
                result += " }"
                info
            }
        }

        val data = mapOf<String, Int>(
            "a" to 1,
            "b" to 2,
            "c" to 3
        )
        val type = StdLibDefault.Map.type(typeArguments = listOf(StdLibDefault.String.asTypeArgument, StdLibDefault.Integer.asTypeArgument))
        sut.walk(WalkInfo("", ""), data, type)
        val expected = "Map<String,Integer> { ['a':String] = 1:Integer, ['b':String] = 2:Integer, ['c':String] = 3:Integer }"
        assertEquals(expected, result)
    }

    @Test
    fun walk_Map_with_std_types_and_kotlin_primitives_registered() {
        var result = ""
        val reg = DatatypeRegistry()
        // the registry holds the kotlin primitives (kotlin.String, kotlin.Int, ...), which are found by simple name before std;
        // a kotlin.String must still conform to the declared std.String, a kotlin.Int to std.Integer (David, option A, 11 Dec 2026)
        reg.registerFromTypeModel(DatatypeRegistry.KOTLIN_STD_MODEL, emptyMap())
        val sut = kompositeWalker<String, String>(reg) {
            primitive { path, info, value, type, m ->
                when (value) {
                    is Int -> result += "${value}:${type.name}"
                    is String -> result += "'${value}':${type.name}"
                }
                info
            }
            mapBegin { path, info, map, type, et, vt ->
                result += "Map<${et.typeName},${vt.typeName}> { "
                info
            }
            mapEntryKeyBegin { path, info, entry, et, vt ->
                result += "["
                info
            }
            mapEntryKeyEnd { path, info, entry, et, vt ->
                result += "]"
                info
            }
            mapEntryValueBegin { path, info, entry, et, vt ->
                result += " = "
                info
            }
            mapEntryValueEnd { path, info, entry, et, vt -> info }
            mapSeparate { path, info, map, type, previousEntry, et, vt ->
                result += ", "
                info
            }
            mapEnd { path, info, map, type, et, vt ->
                result += " }"
                info
            }
        }

        val data = mapOf<String, Int>(
            "a" to 1,
            "b" to 2,
            "c" to 3
        )
        val type = StdLibDefault.Map.type(typeArguments = listOf(StdLibDefault.String.asTypeArgument, StdLibDefault.Integer.asTypeArgument))
        sut.walk(WalkInfo("", ""), data, type)
        // the walker reports the runtime types (kotlin.String, kotlin.Int), only the conformance check maps them to std
        val expected = "Map<String,Integer> { ['a':String] = 1:Int, ['b':String] = 2:Int, ['c':String] = 3:Int }"
        assertEquals(expected, result)
    }

    @Test
    fun walk_object_primitive_property_no_type() {
        val reg = DatatypeRegistry()
        val tm = typesDomain("Test",true) {
            namespace("net.akehurst.language.komposite.common", imports = listOf(StdLibDefault.qualifiedName.value)) {
                data("A") {
                    propertyPrimitiveType("prop1", "String", false)
                }
            }
        }
        reg.registerFromTypeModel(tm, emptyMap())

        var result = ""
        val sut = kompositeWalker<String, String>(reg) {
            objectBegin { path, info, obj, datatype ->
                result += "${datatype.name} { "
                info
            }
            objectEnd { path, info, obj, datatype ->
                result += " }"
                info
            }
            propertyBegin { path, info, property ->
                result += "${property.name} = "
                info
            }
            primitive { path, info, value, type, m ->
                when (value) {
                    is String -> result += "'${value}'"
                }
                info
            }
        }

        val data = A()
        sut.walk(WalkInfo("", ""), data, null)

        val expected = "A { prop1 = 'hello' }"
        assertEquals(expected, result)
    }

    @Test
    fun walk_object_primitive_property_with_type() {
        val reg = DatatypeRegistry()
        val tm = typesDomain("Test",true) {
            namespace("net.akehurst.language.komposite.common", imports = listOf(StdLibDefault.qualifiedName.value)) {
                data("A") {
                    propertyPrimitiveType("prop1", "String", false)
                }
            }
        }
        reg.registerFromTypeModel(tm, emptyMap())

        var result = ""
        val sut = kompositeWalker<String, String>(reg) {
            objectBegin { path, info, obj, datatype ->
                result += "${datatype.name} { "
                info
            }
            objectEnd { path, info, obj, datatype ->
                result += " }"
                info
            }
            propertyBegin { path, info, property ->
                result += "${property.name} = "
                info
            }
            primitive { path, info, value, type, m ->
                when (value) {
                    is String -> result += "'${value}'"
                }
                info
            }
        }

        val data = A()
        sut.walk(WalkInfo("", ""), data, null)

        val expected = "A { prop1 = 'hello' }"
        assertEquals(expected, result)
    }

    @Test
    fun walk_object_value_collection_properties_without_cmp_or_ref() {
        // List<String> and Map<String,String> cannot hold an object with identity, so the properties are neither 'cmp' nor 'ref' (TP4); they are walked by value
        val reg = DatatypeRegistry()
        val tm = typesDomain("Test", true) {
            namespace("net.akehurst.kotlinx.komposite.common", imports = listOf(StdLibDefault.qualifiedName.value)) {
                data("B") {
                    propertyListType("name", false) { ref("String") }
                    propertyOf(setOf(PropertyCharacteristic.READ_WRITE, PropertyCharacteristic.STORED), "metaInfo", "Map") {
                        typeArgument("String")
                        typeArgument("String")
                    }
                }
            }
        }
        reg.registerFromTypeModel(tm, emptyMap())
        val bProps = tm.findFirstDefinitionOrNull(SimpleName("B"))!!.let { it as net.akehurst.language.types.api.StructuredType }.property
        bProps.forEach {
            assertEquals(false, it.isComposite, "${it.name} isComposite")
            assertEquals(false, it.isReference, "${it.name} isReference")
        }

        var result = ""
        val sut = kompositeWalker<String, String>(reg) {
            objectBegin { path, info, obj, datatype -> result += "${datatype.name} { "; info }
            objectEnd { path, info, obj, datatype -> result += " }"; info }
            propertyBegin { path, info, property -> result += "${property.name} = "; info }
            propertyEnd { path, info, property -> result += "; "; info }
            collBegin { path, info, coll, type, et -> result += "["; info }
            collSeparate { path, info, coll, type, prev, et -> result += ", "; info }
            collEnd { path, info, coll, type, et -> result += "]"; info }
            mapBegin { path, info, map, type, et, vt -> result += "{"; info }
            mapEntryValueBegin { path, info, entry, et, vt -> result += "="; info }
            mapEnd { path, info, map, type, et, vt -> result += "}"; info }
            primitive { path, info, value, type, m -> result += "'${value}'"; info }
        }

        sut.walk(WalkInfo("", ""), B(), null)

        val expected = "B { name = ['x', 'y']; metaInfo = {'k'='v'};  }"
        assertEquals(expected, result)
    }

    //TODO
}