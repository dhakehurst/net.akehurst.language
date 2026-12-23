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

import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.EnumType
import net.akehurst.language.types.api.InterfaceType
import net.akehurst.language.types.api.SingletonType
import net.akehurst.language.types.api.ValueType
import java.io.File
import java.net.JarURLConnection
import kotlin.reflect.KClass
import kotlin.reflect.full.isSubclassOf
import kotlin.reflect.full.memberProperties
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The Types types are written by hand, one type per Kotlin interface of the api package (David 22 Dec 2026, try-out):
 * an interface that is only a supertype is an interface type, a concrete one is a data type whose implementation is
 * the Kotlin class that implements it; a value type is its Kotlin value class.
 * Where a Kotlin interface has more than one implementation class, the interface is an interface type and each of those
 * classes is a data type (or singleton) of the asm namespace, implemented by itself (David 23 Dec 2026).
 * Checks that the types and the Kotlin code do not drift apart.
 */
class test_AglTypes_typesMatchKotlin {

    private companion object {
        const val API = "net.akehurst.language.types.api"
        const val ASM = "net.akehurst.language.types.asm"

        /** interfaces of the api package that are not given types */
        val NOT_TYPED = setOf(
            // an association is created by TypesNamespace.findOwnedAssociationForEndOrCreate; its ends hold evaluation lambdas
            "TypesAssociation"
        )

        /** the interfaces of the Kotlin package [pkg] (from the class files on the classpath) */
        fun interfacesOfPackage(pkg: String): List<KClass<*>> {
            val path = pkg.replace('.', '/')
            val names = this::class.java.classLoader.getResources(path).toList().flatMap { url ->
                when (url.protocol) {
                    "file" -> File(url.toURI()).listFiles()!!.map { it.name }
                    "jar" -> (url.openConnection() as JarURLConnection).jarFile.entries().toList()
                        .map { it.name }.filter { it.startsWith("$path/") && it.indexOf('/', path.length + 1) == -1 }.map { it.substringAfterLast('/') }
                    else -> emptyList()
                }
            }
            return names.filter { it.endsWith(".class") && it.contains('$').not() }
                .map { Class.forName("$pkg.${it.removeSuffix(".class")}").kotlin }
                .filter { it.java.isInterface }
        }
    }

    @Test
    fun types_match_kotlin_classes() {
        val problems = mutableListOf<String>()
        val ns = AglTypes.typesDomain.namespace.first { it.qualifiedName.value == API }
        val asmNs = AglTypes.typesDomain.namespace.first { it.qualifiedName.value == ASM }
        val all = ns.definition + asmNs.definition
        all.forEach { td ->
            val qn = td.qualifiedName.value
            val kinterface = runCatching { Class.forName(qn).kotlin }.getOrNull()
            when {
                null == kinterface -> problems.add("no Kotlin interface '$qn'")
                // a value type is the Kotlin (value) class itself
                td is ValueType -> {
                    if (td.implementation != kinterface) problems.add("value type '$qn' has implementation ${td.implementation?.simpleName}, not its own class")
                    td.constructors.forEach { c ->
                        val names = c.parameters.map { it.name.value }
                        if (kinterface.constructors.none { kc -> kc.parameters.map { it.name } == names }) problems.add("'$qn' has no Kotlin constructor (${names.joinToString()})")
                    }
                }

                // an enum type is the Kotlin enum class itself, with the same literals
                td is EnumType -> {
                    val kLiterals = kinterface.java.enumConstants?.map { (it as Enum<*>).name }
                    if (kLiterals != td.literals) problems.add("enum type '$qn' has literals ${td.literals}, Kotlin ${kLiterals}")
                }

                // a singleton is the Kotlin object
                td is SingletonType -> if (td.implementation != kinterface || null == kinterface.objectInstance) problems.add("singleton '$qn' is not implemented by the Kotlin object")
                // a class of the asm namespace is a data type implemented by itself
                kinterface.java.isInterface.not() && (td.namespace.qualifiedName.value != ASM || td !is DataType || td.implementation != kinterface) -> problems.add("'$qn' is not a Kotlin interface, nor an asm data type implemented by that class")
                else -> when (td) {
                    is InterfaceType -> if (null != td.implementation) problems.add("interface type '$qn' has an implementation")
                    is DataType -> {
                        val impl = td.implementation
                        when {
                            null == impl -> problems.add("data type '$qn' has no implementation class")
                            impl.isSubclassOf(kinterface).not() -> problems.add("implementation of '$qn' (${impl.simpleName}) does not implement it")
                            else -> {
                                val kProps = impl.memberProperties.associateBy { it.name }
                                td.property.forEach { p ->
                                    val kp = kProps[p.name.value]
                                    when {
                                        null == kp -> problems.add("'$qn' implementation has no property '${p.name.value}'")
                                        p.typeInstance.isNullable != kp.returnType.isMarkedNullable ->
                                            problems.add("'$qn.${p.name.value}' nullable is ${p.typeInstance.isNullable}, in Kotlin ${kp.returnType.isMarkedNullable}")
                                    }
                                }
                                td.constructors.forEach { c ->
                                    val names = c.parameters.map { it.name.value }
                                    val found = impl.constructors.any { kc -> kc.parameters.map { it.name } == names }
                                    if (!found) problems.add("'$qn' implementation has no constructor (${names.joinToString()})")
                                }
                                // a type's implementation must not be an instance of another type's implementation, else typing an object is ambiguous
                                all.filter { it !== td && it is DataType && it.implementation != null && impl.isSubclassOf(it.implementation!!) }.forEach {
                                    problems.add("implementation of '$qn' is also an implementation of '${it.qualifiedName.value}'")
                                }
                            }
                        }
                    }

                    else -> problems.add("'$qn' is neither an interface nor a data type")
                }
            }
        }
        // every Kotlin interface of the package has a type
        interfacesOfPackage(API).forEach { ki ->
            val sn = ki.simpleName!!
            if (sn !in NOT_TYPED && ns.definition.none { it.name.value == sn }) problems.add("Kotlin interface '$API.$sn' has no type")
        }
        assertTrue(problems.isEmpty(), problems.joinToString(separator = "\n"))
    }
}
