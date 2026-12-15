package net.akehurst.language.asm.simple

import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain

object AglAsm {

    val komposite = """namespace net.akehurst.language.asm.api
interface Asm {
  cmp root
}
interface AsmStructure {
  cmp property
}
interface AsmStructureProperty {
  cmp value
}
interface AsmList {
  cmp elements
}
interface AsmListSeparated {
  cmp elements
}
"""

    val typesDomain: TypesDomain by lazy {
        typesDomain("Asm", true, AglBase.typesDomain.namespace) {
            namespace("net.akehurst.language.asm.api", listOf("net.akehurst.language.base.api", "std", "net.akehurst.kotlinx.collections")) {
                // TODO: value classes don't work (fully) in js and wasm
                data("PropertyValueName") {
                    supertype("PublicValueType")
                    constructor_ {
                        parameter(setOf(VAL, REF), "value", "String")
                    }
                    //propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
                interface_("AsmValue") {

                }
                interface_("AsmTreeWalker") {

                }
                interface_("AsmStructureProperty") {
                    propertyOf(setOf(VAL, CMP, STR), "value", "AsmValue", false)
                }
                interface_("AsmStructure") {
                    supertype("AsmValue")
                    propertyOf(setOf(VAR, CMP, STR), "property", "Map", false){
                        typeArgument("PropertyValueName")
                        typeArgument("AsmStructureProperty")
                    }
                }
                interface_("AsmReference") {

                }
                interface_("AsmPrimitive") {
                    supertype("AsmValue")
                }
                interface_("AsmEnumLiteral") {
                    supertype("AsmValue")
                }
                interface_("AsmPath") {

                }
                interface_("AsmNothing") {
                    supertype("AsmValue")
                }
                interface_("AsmListSeparated") {
                    supertype("AsmList")
                    propertyOf(setOf(VAR, CMP, STR), "elements", "ListSeparated", false){
                        typeArgument("AsmValue")
                        typeArgument("AsmValue")
                        typeArgument("AsmValue")
                    }
                }
                interface_("AsmList") {
                    supertype("AsmValue")
                    propertyOf(setOf(VAR, CMP, STR), "elements", "List", false){
                        typeArgument("AsmValue")
                    }
                }
                interface_("AsmLambda") {
                    supertype("AsmValue")
                }
                interface_("AsmAny") {
                    supertype("AsmValue")
                }
                interface_("Asm") {

                    propertyOf(setOf(VAR, CMP, STR), "root", "List", false){
                        typeArgument("AsmValue")
                    }
                }
            }
            namespace("net.akehurst.language.asm.simple", listOf("net.akehurst.language.asm.api", "std", "net.akehurst.language.base.api", "net.akehurst.kotlinx.collections")) {
                singleton("AsmNothingSimple")
                singleton("AglAsm")
                data("AsmValueAbstract") {
                    supertype("AsmValue")
                    constructor_ {}
                }
                data("AsmStructureSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmStructure")
                    constructor_ {
                        parameter(setOf(VAL, CMP), "qualifiedTypeName", "QualifiedName")
                        // identity is not serialised, so a deserialised structure gets a generated identity when first used
                        parameter(setOf(), "identity", "Any", true)
                    }
                    propertyOf(setOf(VAR, REF, STR), "parsePath", "String", false)
                    propertyOf(setOf(VAR, CMP, STR), "semanticQualifiedPath", "List", true) { typeArgument("String") }
                    propertyOf(setOf(VAR, CMP, STR), "semanticScopePath", "List", true) { typeArgument("String") }
                    propertyOf(setOf(VAR, CMP, STR), "property", "Map", false){
                        typeArgument("PropertyValueName")
                        typeArgument("AsmStructureProperty")
                    }
                    //propertyOf(setOf(VAL, CMP, STR), "qualifiedTypeName", "QualifiedName", false)
                }
                data("AsmStructurePropertySimple") {
                    supertype("AsmStructureProperty")
                    constructor_ {
                        parameter(setOf(VAL, CMP), "name", "PropertyValueName")
                        parameter(setOf(VAL, CMP), "value", "AsmValue")
                    }
                    //propertyOf(setOf(VAL, CMP, STR), "name", "PropertyValueName", false)
                   // propertyOf(setOf(VAR, CMP, STR), "value", "AsmValue", false)
                }
                data("AsmSimpleKt") {

                }
                data("AsmSimple") {
                    supertype("Asm")
                    constructor_ {
                        // the objectGraph is not serialised (it is not a property here), so it is null when deserialised
                        parameter(setOf(), "objectGraph", "Any", true)
                    }
                    propertyOf(setOf(VAR, REF, STR), "elementIndex", "Map", false){
                        typeArgument("AsmPath")
                        typeArgument("AsmStructure")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "root", "List", false){
                        typeArgument("AsmValue")
                    }
                }
                data("AsmReferenceSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmReference")
                    constructor_ {
                        parameter(setOf(VAL, CMP), "reference", "List") { typeArgument("String") }
                        parameter(setOf(VAR, REF), "value", "AsmStructure", true)
                        parameter(setOf(VAL, CMP), "written", "Any")
                    }
                    //propertyOf(setOf(VAL, REF, STR), "reference", "String", false)
                    //propertyOf(setOf(VAR, REF, STR), "value", "AsmStructure", false)
                }
                data("AsmPrimitiveSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmPrimitive")
                    constructor_ {
                        parameter(setOf(VAL, CMP), "qualifiedTypeName", "QualifiedName")
                        parameter(setOf(VAL, REF), "value", "Any")
                    }
                    //propertyOf(setOf(VAL, CMP, STR), "qualifiedTypeName", "QualifiedName", false)
                    //propertyOf(setOf(VAL, REF, STR), "value", "Any", false)
                }
                data("AsmEnumLiteralSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmEnumLiteral")
                    constructor_ {
                        parameter(setOf(VAL, CMP), "qualifiedTypeName", "QualifiedName")
                        parameter(setOf(VAL, CMP), "literal", "String")
                    }
                }
                data("AsmPathSimple") {
                    supertype("AsmPath")
                    constructor_ {
                        parameter(setOf(VAL, REF), "value", "String")
                    }
                   // propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
                data("AsmListSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmList")
                    constructor_ {
                        parameter(setOf(VAR, CMP), "elements", "List"){
                            typeArgument("AsmValue")
                        }
                    }
//                    propertyOf(setOf(VAR, CMP, STR), "elements", "List", false){
//                        typeArgument("AsmValue")
//                    }
                }
                data("AsmListSeparatedSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmListSeparated")
                    constructor_ {
                        parameter(setOf(VAR, CMP), "elements", "ListSeparated"){
                            typeArgument("AsmValue")
                            typeArgument("AsmValue")
                            typeArgument("AsmValue")
                        }
                    }
//                    propertyOf(setOf(VAR, CMP, STR), "elements", "ListSeparated", false){
//                        typeArgument("AsmValue")
//                        typeArgument("AsmValue")
//                        typeArgument("AsmValue")
//                    }
                }
                data("AsmLambdaSimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmLambda")
                    constructor_ {
                        parameter(setOf(VAL, REF), "lambda", "LambdaType"){
                            typeArgument("AsmValue")
                            typeArgument("AsmValue")
                        }
                    }
//                    propertyOf(setOf(VAL, REF, STR), "lambda", "LambdaType", false){
//                        typeArgument("AsmValue")
//                        typeArgument("AsmValue")
//                    }
                    propertyOf(setOf(VAL, CMP, STR), "qualifiedTypeName", "QualifiedName", false)
                }
                data("AsmAnySimple") {
                    supertype("AsmValueAbstract")
                    supertype("AsmAny")
                    constructor_ {
                        parameter(setOf(VAL, REF), "value", "Any")
                    }
                    //propertyOf(setOf(VAL, REF, STR), "value", "Any", false)
                }
            }
            namespace("net.akehurst.kotlinx.collections", listOf("std")) {
                interface_("ListSeparated") {
                    typeParameters("E", "I", "S")
                    supertype("List"){ ref("E") }
                }
            }
        }
    }

}