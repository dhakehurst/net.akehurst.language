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

package net.akehurst.language.scope.processor

import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain

object AglScope {

    const val komposite = """namespace net.akehurst.language.scope.api
interface Scope {
    cmp scopeMap
    cmp childScopes
    cmp items
}
"""

    // TODO #91: one type per Kotlin interface, as in the DSL language objects
    val typesDomain: TypesDomain by lazy {
        //TODO: NamespaceAbstract.definition wrongly generated with net.akehurst.language.base.asm.NamespaceAbstract.DT
        typesDomain("Scope", true, AglBase.typesDomain.namespace) {
            namespace("net.akehurst.language.scope.api", listOf("std", "net.akehurst.language.base.api")) {
                interface_("Scope") {
                    typeParameters("ItemInScopeType")

                    propertyOf(setOf(VAR, CMP, STR), "childScopes", "Map", false){
                        typeArgument("String")
                        typeArgument("Scope")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "items", "Map", false){
                        typeArgument("String")
                        typeArgument("Map") {
                            typeArgument("QualifiedName")
                            typeArgument("Pair") {
                                typeArgument("Any", nullable = true)
                                typeArgument("ItemInScopeType")
                            }
                        }
                    }
                }
                data("ItemInScope") {
                    typeParameters("ItemInScopeType")

                    constructor_ {
                        parameter(setOf(), "referableName", "String")
                        parameter(setOf(), "qualifiedTypeName", "QualifiedName")
                        parameter(setOf(), "location", "Any")
                        parameter(setOf(), "item", "ItemInScopeType")
                    }
                    propertyOf(setOf(VAL, REF, STR), "item", "ItemInScopeType", false)
                    propertyOf(setOf(VAL, REF, STR), "location", "Any", false)
                    propertyOf(setOf(VAL, STR), "qualifiedTypeName", "QualifiedName", false)
                    propertyOf(setOf(VAL, STR), "referableName", "String", false)
                }
            }
            namespace("net.akehurst.language.scope.asm", listOf("net.akehurst.language.scope.api", "std", "net.akehurst.language.base.api")) {
                data("ScopeSimple") {
                    typeParameters("ItemInScopeType")
                    supertype("Scope"){ ref("ItemInScopeType") }
                    constructor_ {
                        parameter(setOf(), "parent", "ScopeSimple")
                        parameter(setOf(), "scopeIdentityInParent", "String")
                        parameter(setOf(), "forTypeName", "QualifiedName")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "childScopes", "Map", false){
                        typeArgument("String")
                        typeArgument("ScopeSimple")
                    }
                    propertyOf(setOf(VAL, STR), "forTypeName", "QualifiedName", false)
                    propertyOf(setOf(VAR, CMP, STR), "items", "Map", false){
                        typeArgument("String")
                        typeArgument("Map") {
                            typeArgument("QualifiedName")
                            typeArgument("Pair") {
                                typeArgument("Any", nullable = true)
                                typeArgument("ItemInScopeType")
                            }
                        }
                    }
                    propertyOf(setOf(VAL, REF, STR), "parent", "ScopeSimple", false){
                        typeArgument("ItemInScopeType")
                    }
                    propertyOf(setOf(VAL, STR), "scopeIdentityInParent", "String", false)
                }
            }
        }
    }

}