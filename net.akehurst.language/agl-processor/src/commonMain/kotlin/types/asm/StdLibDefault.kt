/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.types.asm

import net.akehurst.language.base.processor.escapeAglText
import net.akehurst.language.base.processor.unescapeAglText
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.kotlinx.collections.ListSeparated
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.kotlinx.collections.toBag
import net.akehurst.kotlinx.collections.toOrderedSet
import net.akehurst.kotlinx.collections.Bag
import net.akehurst.kotlinx.collections.OrderedSet
import net.akehurst.language.expressions.processor.AglValueKey
import net.akehurst.language.expressions.processor.AglIntegerArithmetic
import net.akehurst.language.expressions.processor.EvaluationFailedException
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.expressions.processor.aglContains
import net.akehurst.language.expressions.processor.aglDistinct
import net.akehurst.language.expressions.processor.aglMapEntryOrNull
import net.akehurst.kotlinx.collections.transitiveClosure
import kotlin.time.Instant
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.api.FunctionParameter
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.asm.FunctionDefinitionAbstract
import net.akehurst.language.expressions.asm.NamedTypeReferenceDefault
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.objectgraph.api.TypedLambda
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.*
import net.akehurst.language.types.builder.TypeNamespaceBuilder

class FunctionDefinitionPrimitive(
    name: SimpleName,
    parameters: List<FunctionParameter>,
    returnTypeReference: TypeReference?,
    body: Expression?
) : FunctionDefinitionFloating, FunctionDefinitionAbstract(name, parameters, returnTypeReference, body) {

}

object StdFunctionLib : FunctionLib {
    /** hidden index by name (2_architecture/keyed-collections.md KL3) */
    private val _declaration = linkedMapOf<String, FunctionDefinitionFloating>()

    override val declaration: List<FunctionDefinitionFloating> get() = _declaration.values.toList()

    init {
        _declaration["Pair"] = FunctionDefinitionPrimitive(
            SimpleName("Pair"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.Pair.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> Pair(args[0], args[1]) }
        }
        _declaration["Set"] = FunctionDefinitionPrimitive(
            SimpleName("Set"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.Set.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args.aglDistinct().toSet() } // C10a: agl value equality, Set(1, 1.0) has one element
        }
        _declaration["List"] = FunctionDefinitionPrimitive(
            SimpleName("List"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.List.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args }
        }
        // VN7 (David 2026-12-14): a construction function for each std collection type
        _declaration["OrderedSet"] = FunctionDefinitionPrimitive(
            SimpleName("OrderedSet"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.OrderedSet.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args.aglDistinct().toOrderedSet() } // C10a
        }
        _declaration["Bag"] = FunctionDefinitionPrimitive(
            SimpleName("Bag"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.Bag.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args.toBag() }
        }
        // items and separators alternate, item first and last: ListSeparated(a, '+', b, '*', c)
        _declaration["ListSeparated"] = FunctionDefinitionPrimitive(
            SimpleName("ListSeparated"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.ListSeparated.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args ->
                check(args.isEmpty() || 1 == args.size % 2) { "Function 'ListSeparated' takes items and separators alternating, starting and ending with an item, received ${args.size} arguments" }
                args.toSeparatedList<Any?, Any?, Any?>()
            }
        }
        // RQ4 (David 23 Dec 2026): the type named by a String ('a.b.T', 'List<String>'), \$nothing if not found;
        // it needs the types domains of the evaluation, so the expression interpreter evaluates it, not this execution
        _declaration["typeNamed"] = FunctionDefinitionPrimitive(
            SimpleName("typeNamed"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.Type.qualifiedName, emptyList(), true),
            null
        ).also {
            it.execution = { _ -> null }
        }
        _declaration["Map"] = FunctionDefinitionPrimitive(
            SimpleName("Map"),
            listOf(), //TODO
            NamedTypeReferenceDefault(StdLibDefault.Map.qualifiedName, emptyList(), false),
            null
        ).also {
            it.execution = { args -> args.associate { a -> a as Pair<*, *> } }
        }
    }

    override fun findOwnedDeclarationOrNull(functionName: String): FunctionDefinitionFloating? {
        return _declaration[functionName]
    }
}

object StdLibDefault : TypesNamespaceAbstract(OptionHolderDefault(null, emptyMap()), emptyList()) {

    override val qualifiedName: QualifiedName = QualifiedName("std")

    private val LambdaType_typeName = SimpleName("LambdaType")
    private val TupleType_typeName = SimpleName("TupleType")
    private val Collection_typeName = SimpleName("Collection")
    private val List_typeName = SimpleName("List")
    private val ListSeparated_typeName = SimpleName("ListSeparated")
    private val Set_typeName = SimpleName("Set")
    private val OrderedSet_typeName = SimpleName("OrderedSet")
    private val Bag_typeName = SimpleName("Bag")
    private val Map_typeName = SimpleName("Map")
    private val Type_typeName = SimpleName("Type")
    private val Property_typeName = SimpleName("Property")
    private val Reference_typeName = SimpleName("Reference")
    private val ReferenceKey_typeName = SimpleName("ReferenceKey")
    private val Ambiguity_typeName = SimpleName("Ambiguity")

    init {
        val nsb = TypeNamespaceBuilder(QualifiedName("std"), emptyList(), this)
        nsb.apply {
            special("Any", kotlin.Any::class)
            special("Nothing", kotlin.Unit::class)
            // C7e (David 28 Dec 2026): below every type, no values; Nothing (the type of \$nothing) is Bottom?
            special("Bottom")
            special(LambdaType_typeName.value)

            primitive("String", kotlin.String::class) {
                // EP64 (David 2026-12-16): a String is a sequence of characters, names as for List where the meaning is the same;
                // all arguments are plain text (no regular expressions); EP67 (David 2026-12-17): no 'length', 'size' only
                derivedPropertyOf("size", "Integer", false, accessor = { self -> (self as String).length.toLong() })
                derivedPropertyOf("isEmpty", "Boolean", false, accessor = { self -> (self as String).isEmpty() })
                derivedPropertyOf("lowercase", "String", false, accessor = { self -> (self as String).lowercase() })
                derivedPropertyOf("uppercase", "String", false, accessor = { self -> (self as String).uppercase() })
                methodPrimitive("hasPrefix", "Boolean", false) {
                    parameter("prefix", "String")
                    description("True if this String starts with the given String.")
                    execution { self, args -> (self as String).startsWith(args[0] as String) }
                }
                methodPrimitive("hasSuffix", "Boolean", false) {
                    parameter("suffix", "String")
                    description("True if this String ends with the given String.")
                    execution { self, args -> (self as String).endsWith(args[0] as String) }
                }
                methodPrimitive("hasInfix", "Boolean", false) {
                    parameter("infix", "String")
                    description("True if the given String occurs in this String.")
                    execution { self, args -> (self as String).contains(args[0] as String) }
                }
                methodPrimitive("indexOf", "Integer", true) {
                    parameter("text", "String")
                    description("The position (from 0) of the first occurrence of the given String, \$nothing if it does not occur.")
                    execution { self, args -> (self as String).indexOf(args[0] as String).takeIf { it >= 0 }?.toLong() }
                }
                methodPrimitive("sub", "String", true) {
                    parameter("from", "Integer")
                    parameter("to", "Integer")
                    description("The characters from position 'from' up to, not including, position 'to'; \$nothing if the positions are not 0 <= from <= to <= size.")
                    execution { self, args ->
                        val str = self as String
                        val from = (args[0] as Long)
                        val to = (args[1] as Long)
                        if (from in 0..to && to <= str.length) str.substring(from.toInt(), to.toInt()) else null
                    }
                }
                methodPrimitive("removePrefix", "String", false) {
                    parameter("prefix", "String")
                    description("This String without the given String at its start, if present.")
                    execution { self, args -> (self as String).removePrefix(args[0] as String) }
                }
                methodPrimitive("removeSuffix", "String", false) {
                    parameter("suffix", "String")
                    description("This String without the given String at its end, if present.")
                    execution { self, args -> (self as String).removeSuffix(args[0] as String) }
                }
                methodPrimitive("replace", "String", false) {
                    parameter("old", "String")
                    parameter("new", "String")
                    description("This String with every occurrence of 'old' replaced by 'new'.")
                    execution { self, args -> (self as String).replace(args[0] as String, args[1] as String) }
                }
                // EP66 (David 2026-12-16): the escapes of agl text (EP65)
                methodPrimitive("unescape", "String", false) {
                    description("This String with the escapes of agl text replaced (\\t \\b \\n \\r \\uXXXX, any other \\x gives x), as the agl analysers do for a '...' literal.")
                    execution { self, args -> unescapeAglText(self as String) }
                }
                methodPrimitive("escape", "String", false) {
                    parameter("chars", "String", defaultValue = "''")
                    description("This String written as agl text: backslash and control characters always escaped, and each of the given characters as backslash followed by it; 'unescape' gives this String back.")
                    execution { self, args -> escapeAglText(self as String, (args.getOrNull(0) as String?) ?: "") }
                }
                methodPrimitive("split", "List", false) {
                    parameter("separator", "String")
                    returnTypeArgument("String")
                    description("The parts of this String between occurrences of the separator.")
                    execution { self, args -> (self as String).split(args[0] as String) }
                }
                methodPrimitive("toBoolean", "Boolean", true) {
                    execution { self, args -> (self as String).toBooleanStrictOrNull() }
                }
                methodPrimitive("toInteger", "Integer", true) {
                    execution { self, args -> (self as String).toLongOrNull() }
                }
                methodPrimitive("toReal", "Real", true) {
                    execution { self, args -> (self as String).toDoubleOrNull()?.takeIf { it.isFinite() } } // a Real is always finite (David 26 Dec 2026)
                }
                // EP45 (David 2026-12-08): 's.toEnum<E>()' gives the literal of enum type E named by the String,
                // the expression type resolver types it E? and the interpreter evaluates it (it needs the type argument)
                methodPrimitive("toEnum", "Any", true) {
                    description("The literal of the enum type given as type argument, e.g. 'child[1].toEnum<Kind>()', named by this String; \$nothing if there is no such literal.")
                    execution { self, args -> null }
                }
                methodPrimitive("removeSurrounding", "String", false) {
                    parameter("delimiter", "String")
                    description("Remove the given string value from the start and end of this string, if present.")
                    execution { self, args -> (self as String).removeSurrounding(args[0] as CharSequence) }
                }
            }
            primitive("Boolean", kotlin.Boolean::class)
            primitive("Integer", kotlin.Long::class)
            primitive("Real", kotlin.Double::class)
            primitive("Timestamp", kotlin.time.Instant::class)
            primitive("Binary", kotlin.ByteArray::class)
            primitive("Exception", kotlin.Throwable::class)

            data("Pair", kotlin.Pair::class) {
                typeParameters("F", "S")
                constructor_ {
                    execution { Pair(it[0], it[1]) }
                    parameter(setOf(VAL), "first", "F", accessor = kotlin.Pair<*, *>::first)
                    parameter(setOf(VAL), "second", "S", accessor = kotlin.Pair<*, *>::second)
                }
            }

            // Q14, DP49, DP51a (David 29 Dec 2026): the value of an ambiguous choice 'a || b', one reading per alternative that has one; never empty
            data(Ambiguity_typeName.value, net.akehurst.language.types.asm.Ambiguity::class) {
                typeParameters("T")
                constructor_ {
                    execution { net.akehurst.language.types.asm.Ambiguity(it[0] as List<*>) }
                    parameter(setOf(VAL), "alternative", "List", false, net.akehurst.language.types.asm.Ambiguity<*>::alternative) { typeArgument("T") }
                }
            }

            //TODO: future enhancement (agreed 2026-11-13): a lazy std type, Flow (suspend) / Sequence (sync), so that
            // map/filter chains run in one pass without making intermediate Lists, with 'toList' to materialise.
            collection(Collection_typeName.value, listOf("E"), kotlin.collections.Collection::class) {
                propertyPrimitive<Any, Int>("size", "Integer", false, "Number of elements in the Collection.", accessor = { self -> Collection_elements(self).size })
                propertyPrimitive<Any, Boolean>("isEmpty", "Boolean", false, "True if the Collection has no elements.", accessor = { self -> Collection_elements(self).isEmpty() })
                propertyPrimitive<Any, Boolean>("isNotEmpty", "Boolean", false, "True if the Collection has some elements.", accessor = { self -> Collection_elements(self).isNotEmpty() })
                propertyPrimitive<Collection<*>, List<*>>(
                    "flatten", "List", false,
                    "A List of the elements of the Collections that are the elements of this Collection.",
                    accessor = { self -> self.flatMap { Collection_flatMapElements("flatten", it) } }
                ) {
                    typeArgument("Any")
                }
                propertyPrimitive<Collection<*>, Map<*, *>?>(
                    "asMap", "Map", true,
                    "Returns a Map object with elements being the Pairs of this Collection. If elements are not Pairs, or Map with 'key' and 'value' entry, then returns nothing.",
                    accessor = { self -> self?.let { Collection_asMap(self) } }
                ) {
                    typeArgument("Any")
                    typeArgument("Any")
                }
                propertyPrimitive<Collection<*>, ListSeparated<*, *, *>>(
                    "separate", "ListSeparated",
                    accessor = { self -> self.toSeparatedList() }
                ) {
                    typeArgument("Any")
                    typeArgument("Any")
                }

                methodPrimitive("contains", "Boolean") {
                    description("Returns true if this Collection contains the element")
                    parameter("element", "E")
                    execution { self, args ->
                        check(1 == args.size) { "Method '${methodName}' has wrong number of argument, expecting 1, received ${args.size}" }
                        val element = args[0]
                        Collection_elements(self).aglContains(element) // C10a: agl value equality
                    }
                    // no need for separate suspend version
                }
                methodPrimitive("intersect", "Boolean") {
                    description("Returns true other Collection intersects this Collection.")
                    parameter("other", "Collection") { typeArgument("Any") }
                    execution { self, args ->
                        check(1 == args.size) { "Method '${methodName}' has wrong number of argument, expecting 1, received ${args.size}" }
                        check(args[0] is Collection<*>) { "Method '${methodName}' takes an '${StdLibDefault.Collection.qualifiedName.value}' as its argument, received '${args[0]?.let { it::class.simpleName }}'." }
                        val other = (args[0] as Collection<*>)
                        val otherKeys = Collection_elements(other).mapTo(HashSet()) { AglValueKey(it) } // C10a: agl value equality
                        Collection_elements(self).filter { AglValueKey(it) in otherKeys }.aglDistinct().toSet()
                    }
                    // no need for separate suspend version
                }
                methodPrimitive("filter", "List") {
                    description("A list created by filtering the elements to those for which the given lambda expression evaluates to true.")
                    parameter("lambda", "Lambda") // TODO: lambda must return Boolean
                    executionTyped { self, args -> Collection_filterTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_filterTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                    returnTypeArgument("E")
                    execution { self, args ->
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function1<*, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda = args[0] as Function1<Any, Boolean>
                        (self as Collection<Any>).filter {
                            lambda.invoke(it)
                        }
                    }
                    executionSuspend { self, args ->
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function2<*, *, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda: suspend (Any) -> Boolean = args[0] as suspend (Any) -> Boolean
                        (self as Collection<Any>).filter {
                            lambda.invoke(it)
                        }
                    }
                }
                // TODO #90: a function giving a list of n copies of a value
                methodPrimitive("map", "List") {
                    description("Returns true other Collection intersects this Collection.")
                    returnTypeArgument("Any") //TODO: should be return type of lambda !
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_mapTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_mapTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                    execution { self, args ->
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function1<*, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda = args[0] as Function1<Any, *>
                        (self as Collection<Any>).map {
                            lambda.invoke(it)
                        }
                    }
                    executionSuspend { self, args ->
                        check(self is Collection<*>) { "Method '${methodName}' is not applicable to '${self::class.simpleName}' objects." }
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function2<*, *, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda: suspend (Any) -> Any = args[0] as suspend (Any) -> Any
                        (self as Collection<Any>).map {
                            lambda.invoke(it)
                        }

                    }
                }
                methodPrimitive("flatMap", "List") {
                    description("A list of the elements of the Collections that the given lambda expression gives for each element.")
                    returnTypeArgument("Any") //TODO: should be element type of the return type of lambda !
                    parameter("lambda", "Lambda") // TODO: lambda must return a Collection
                    executionTyped { self, args -> Collection_flatMapTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_flatMapTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                    execution { self, args ->
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function1<*, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda = args[0] as Function1<Any, *>
                        (self as Collection<Any>).flatMap {
                            Collection_flatMapElements(methodName, lambda.invoke(it))
                        }
                    }
                    executionSuspend { self, args ->
                        check(self is Collection<*>) { "Method '${methodName}' is not applicable to '${self::class.simpleName}' objects." }
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function2<*, *, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda: suspend (Any) -> Any = args[0] as suspend (Any) -> Any
                        (self as Collection<Any>).flatMap {
                            Collection_flatMapElements(methodName, lambda.invoke(it))
                        }
                    }
                }
                methodPrimitive("plus", "Collection") {
                    description("This Collection followed by the elements of the other Collection, as the '+' operator. A Set gives a Set (union), otherwise a List.")
                    returnTypeArgument("Any")
                    parameter("other", "Collection") { typeArgument("Any") }
                    execution { self, args -> Collection_plus(methodName, self, args) }
                    executionSuspend { self, args -> Collection_plus(methodName, self, args) }
                }
                methodPrimitive("union", "Set") {
                    description("A Set of the distinct elements of this Collection and the other Collection, in order.")
                    returnTypeArgument("Any")
                    parameter("other", "Collection") { typeArgument("Any") }
                    execution { self, args -> Collection_union(methodName, self, args) }
                    executionSuspend { self, args -> Collection_union(methodName, self, args) }
                }
                // EP45: converters between the collection types, e.g. to assign a List to an OrderedSet property
                methodPrimitive("toList", "List") {
                    description("A List of the elements of this Collection, in order.")
                    returnTypeArgument("E")
                    execution { self, args -> Collection_convert(methodName, self, args) { it.toList() } }
                    executionSuspend { self, args -> Collection_convert(methodName, self, args) { it.toList() } }
                }
                methodPrimitive("toSet", "Set") {
                    description("A Set of the distinct elements of this Collection, in order.")
                    returnTypeArgument("E")
                    execution { self, args -> Collection_convert(methodName, self, args) { it.aglDistinct().toSet() } }
                    executionSuspend { self, args -> Collection_convert(methodName, self, args) { it.aglDistinct().toSet() } }
                }
                methodPrimitive("toOrderedSet", "OrderedSet") {
                    description("An OrderedSet of the distinct elements of this Collection, in order.")
                    returnTypeArgument("E")
                    execution { self, args -> Collection_convert(methodName, self, args) { it.aglDistinct().toOrderedSet() } }
                    executionSuspend { self, args -> Collection_convert(methodName, self, args) { it.aglDistinct().toOrderedSet() } }
                }
                // DP7a, DP21 (David 28 Dec 2026): 'c.resolved()' on C<Reference<T>> (or C<Reference<T>?>) gives C<T> of the resolved elements only;
                // on a Map<K, Reference<T>> the resolved entries, Map<K, T>. It never fails. The resolver gives the static result type.
                methodPrimitive("resolved", "Collection") {
                    description("The targets of the resolved references of this Collection of References, of the same kind; a Map keeps its resolved entries.")
                    returnTypeArgument("Any")
                    execution { self, args ->
                        check(args.isEmpty()) { "Method '${methodName}' takes no arguments, received ${args.size}" }
                        Collection_resolved(self)
                    }
                    executionSuspend { self, args ->
                        check(args.isEmpty()) { "Method '${methodName}' takes no arguments, received ${args.size}" }
                        Collection_resolved(self)
                    }
                }
                // DP49 (generated '||' rules): the elements that are not \$nothing, a Collection of the same kind with non-nullable element type
                methodPrimitive("filterNotNothing", "Collection") {
                    description("The elements of this Collection that are not \$nothing, a Collection of the same kind; the element type is not nullable.")
                    returnTypeArgument("E")
                    execution { self, args -> Collection_convert(methodName, self, args) { c -> Collection_filterNotNothing(self, c) } }
                    executionSuspend { self, args -> Collection_convert(methodName, self, args) { c -> Collection_filterNotNothing(self, c) } }
                }
                methodPrimitive("toBag", "Bag") {
                    description("A Bag of the elements of this Collection, duplicates kept.")
                    returnTypeArgument("E")
                    execution { self, args -> Collection_convert(methodName, self, args) { it.toBag() } }
                    executionSuspend { self, args -> Collection_convert(methodName, self, args) { it.toBag() } }
                }

                // --- aggregates (typed executions only); the expression type resolver gives the static result type from the lambda's type ---
                methodPrimitive("groupBy", "Map") {
                    description("A Map from each key the lambda '{ e -> key }' gives to the List of the elements with that key; keys in the order first seen, elements in order.")
                    returnTypeArgument("Any") // the resolver gives Map<type of the lambda, List<E>>
                    returnTypeArgument("List") { typeArgument("E") }
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_groupByTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_groupByTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("count", "Integer") {
                    description("The number of elements for which the lambda '{ e -> Boolean }' gives true; without a lambda, the number of elements (as 'size').")
                    parameter("lambda", "Lambda", false, "size")
                    executionTyped { self, args -> Collection_countTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_countTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("sum", "Any") {
                    description("The sum of the Integer or Real values the lambda '{ e -> number }' gives; an Integer if all are Integers, otherwise a Real; 0 for an empty Collection; \$nothing if any value is \$nothing.")
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_sumTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_sumTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("average", "Real", true) {
                    description("The average (a Real) of the Integer or Real values the lambda '{ e -> number }' gives; \$nothing if there are none or any is \$nothing.")
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_averageTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_averageTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("min", "Any", true) {
                    description("The smallest of the values (Integer, Real, String or Timestamp) the lambda '{ e -> value }' gives; \$nothing if there are none or any is \$nothing.")
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_minMaxTyped(methodName, self, args, false) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_minMaxTyped(methodName, self, args, false) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("max", "Any", true) {
                    description("The largest of the values (Integer, Real, String or Timestamp) the lambda '{ e -> value }' gives; \$nothing if there are none or any is \$nothing.")
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_minMaxTyped(methodName, self, args, true) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_minMaxTyped(methodName, self, args, true) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("sortedBy", "List") {
                    description("A List of the elements sorted (stable) by the values (Integer, Real, String or Timestamp) the lambda '{ e -> value }' gives, smallest first; elements with value \$nothing first.")
                    returnTypeArgument("E")
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_sortedByTyped(methodName, self, args, false) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_sortedByTyped(methodName, self, args, false) { l, el -> l.invokeTypedSuspend(el) } }
                }
                methodPrimitive("sortedByDescending", "List") {
                    description("A List of the elements sorted (stable) by the values (Integer, Real, String or Timestamp) the lambda '{ e -> value }' gives, largest first; elements with value \$nothing last.")
                    returnTypeArgument("E")
                    parameter("lambda", "Lambda")
                    executionTyped { self, args -> Collection_sortedByTyped(methodName, self, args, true) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> Collection_sortedByTyped(methodName, self, args, true) { l, el -> l.invokeTypedSuspend(el) } }
                }
            }
            collection(Set_typeName.value, listOf("E"), kotlin.collections.Set::class) {
                supertype("Collection") { ref("E") }

                methodPrimitive("transitiveClosure", "Set", false) {
                    description("")
                    returnTypeArgument("E")
                    parameter("lambda", "Lambda") // TODO: lambda should return Set<E>
                }
            }
            collection(List_typeName.value, listOf("E"), kotlin.collections.List::class) {
                supertype("Collection") { ref("E") }
                propertyPrimitive<List<*>, Any?>("first", "E", false, "First element in the List.", accessor = { self -> self.firstOrNull() })
                propertyPrimitive<List<*>, Any?>("last", "E", false, "Last element in the List.", accessor = { self -> (self as List<*>).lastOrNull() }) // F8: an empty List is checked by the interpreter (Q6)
                propertyPrimitive<List<*>, Any?>("front", "List", false, "All elements in the List except the last one.", accessor = { self -> (self as List<*>).dropLast(1) }) { typeArgument("E") }
                propertyPrimitive<List<*>, Any?>("back", "List", false, "All elements in the List except the first one.", accessor = { self -> (self as List<*>).drop(1) }) { typeArgument("E") }
                propertyPrimitive<List<*>, Any?>("join", "String", false, "The String value of all elements (toString) concatenated.", accessor = { self ->
                    (self as List<*>).joinToString(separator = "") {
                        when (it) {
                            is TypedObject -> it.self.toString()
                            else -> it.toString()
                        }
                    }
                })

                // C11 (David 28 Dec 2026): 'get' is replaced by 'getOrNothing'; 'l[i]' gives the element and fails out of range (Q6)
                methodPrimitive("getOrNothing", "E", true) {
                    description("Returns the element at the given index, \$nothing if the index is out of range.")
                    parameter("index", "Integer")
                    execution { self, args -> List_getOrNothing(methodName, self, args) }
                    executionSuspend { self, args -> List_getOrNothing(methodName, self, args) }
                }
                methodPrimitive("separate", ListSeparated_typeName.value, false) {
                    description("Returns a ListSeparated version of this List.")
                    returnTypeArgument("E")
                    returnTypeArgument("E")
                    returnTypeArgument("E")
                    execution { self, args ->
                        check(args.isEmpty()) { "Method '${methodName}' has wrong number of argument, expecting 0, received ${args.size}" }
                        (self as List<*>).toSeparatedList()
                    }
                }
                // VN7 (David 2026-12-14): a ListSeparated with the same separator between every two items, e.g. List(a, b, c).separatedBy(',')
                methodPrimitive("separatedBy", ListSeparated_typeName.value, false) {
                    description("Returns a ListSeparated of the elements of this List as its items, with the given separator between every two items.")
                    parameter("separator", "Any")
                    returnTypeArgument("Any")
                    returnTypeArgument("E")
                    returnTypeArgument("Any")
                    execution { self, args -> List_separatedBy(methodName, self, args) }
                    executionSuspend { self, args -> List_separatedBy(methodName, self, args) }
                }
                methodPrimitive("transitiveClosure", "List", false) {
                    description("")
                    returnTypeArgument("E")
                    parameter("lambda", "Lambda") // TODO: lambda should return List<E>
                    executionTyped { self, args -> List_transitiveClosureTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> List_transitiveClosureTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                    execution { self, args ->
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        check(args[0] is Function1<*, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda: (Any) -> List<Any> = args[0] as (Any) -> List<Any>
                        (self as List<Any>).transitiveClosure {
                            //val args = mapOf("it" to it)
                            lambda.invoke(it)
                        }

                    }
                    executionSuspend { self, args ->
                        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
                        // Lambda has extra paramter for coroutine (because it is a suspend function)
                        check(args[0] is Function2<*, *, *>) { "Method '${methodName}' first argument must be a lambda, got '${args[0]?.let { it::class.simpleName }}'." }
                        val lambda: suspend (Any) -> List<Any> = args[0] as suspend (Any) -> List<Any>
                        (self as List<Any>).transitiveClosure {
                            //val args = mapOf("it" to it)
                            lambda.invoke(it)
                        }
                    }
                }
                methodPrimitive("foldRight", "Any", true) {
                    description("Accumulates a value starting with 'initial', applying the lambda '{ element, acc -> ... }' to each element (from the last to the first) and the value accumulated so far, as Kotlin List.foldRight.")
                    parameter("initial", "Any")
                    parameter("lambda", "Lambda") // a lambda with two parameters: the element and the accumulated value
                    executionTyped { self, args -> List_foldRightTyped(methodName, self, args) { l, el, acc -> l.invokeTyped(typedList(self, AnyType, listOf(el, acc))) } }
                    executionTypedSuspend { self, args -> List_foldRightTyped(methodName, self, args) { l, el, acc -> l.invokeTypedSuspend(typedList(self, AnyType, listOf(el, acc))) } }
                    execution { self, args ->
                        check(2 == args.size) { "Method '${methodName}' takes 2 arguments (initial value, lambda) got ${args.size} arguments." }
                        check(args[1] is Function1<*, *>) { "Method '${methodName}' second argument must be a lambda, got '${args[1]?.let { it::class.simpleName }}'." }
                        val lambda = args[1] as (Any?) -> Any?
                        // the lambda's two parameters are given as one list of the two values
                        (self as List<Any?>).foldRight(args[0]) { el, acc -> lambda.invoke(listOf(el, acc)) }
                    }
                    executionSuspend { self, args ->
                        check(2 == args.size) { "Method '${methodName}' takes 2 arguments (initial value, lambda) got ${args.size} arguments." }
                        check(args[1] is Function2<*, *, *>) { "Method '${methodName}' second argument must be a lambda, got '${args[1]?.let { it::class.simpleName }}'." }
                        val lambda = args[1] as suspend (Any?) -> Any?
                        var acc = args[0]
                        for (el in (self as List<Any?>).asReversed()) acc = lambda.invoke(listOf(el, acc))
                        acc
                    }
                }
            }
            collection(ListSeparated_typeName.value, listOf("E", "I", "S"), net.akehurst.kotlinx.collections.ListSeparated::class) {
                supertype("List") { ref("E") }
                propertyPrimitive<ListSeparated<*, *, *>, Any?>("elements", "List", false, "Elements in the ListSeparated.", accessor = { self -> (self as ListSeparated<*, *, *>).elements }) { typeArgument("E") }
                propertyPrimitive<ListSeparated<*, *, *>, Any?>("items", "List", false, "Items in the ListSeparated.", accessor = { self -> (self as ListSeparated<*, *, *>).items }) { typeArgument("I") }
                propertyPrimitive<ListSeparated<*, *, *>, Any?>("separators", "List", false, "Separators in the ListSeparated.", accessor = { self -> (self as ListSeparated<*, *, *>).separators }) { typeArgument("S") }
                // TF5 (David 2026-12-24): a separated list made by an asm-transform maps its items and its separators each with its own lambda
                methodPrimitive("mapSeparated", ListSeparated_typeName.value) {
                    description("Returns a ListSeparated with each item mapped by the first lambda and each separator mapped by the second.")
                    // the return types of the lambdas are not known here, the asm-transform rule gives the type of the result
                    returnTypeArgument("Any")
                    returnTypeArgument("Any")
                    returnTypeArgument("Any")
                    parameter("itemLambda", "Lambda")
                    parameter("separatorLambda", "Lambda")
                    executionTyped { self, args -> ListSeparated_mapSeparatedTyped(methodName, self, args) { l, el -> l.invokeTyped(el) } }
                    executionTypedSuspend { self, args -> ListSeparated_mapSeparatedTyped(methodName, self, args) { l, el -> l.invokeTypedSuspend(el) } }
                    execution { self, args ->
                        check(2 == args.size) { "Method '${methodName}' takes 2 lambda arguments got ${args.size} arguments." }
                        check(args.all { it is Function1<*, *> }) { "Method '${methodName}' arguments must be lambdas." }
                        val itemLambda = args[0] as Function1<Any?, Any?>
                        val sepLambda = args[1] as Function1<Any?, Any?>
                        (self as List<Any?>).mapIndexed { i, el -> if (0 == i % 2) itemLambda.invoke(el) else sepLambda.invoke(el) }.toSeparatedList<Any?, Any?, Any?>()
                    }
                    executionSuspend { self, args ->
                        check(2 == args.size) { "Method '${methodName}' takes 2 lambda arguments got ${args.size} arguments." }
                        val itemLambda = args[0] as suspend (Any?) -> Any?
                        val sepLambda = args[1] as suspend (Any?) -> Any?
                        (self as List<Any?>).mapIndexed { i, el -> if (0 == i % 2) itemLambda.invoke(el) else sepLambda.invoke(el) }.toSeparatedList<Any?, Any?, Any?>()
                    }
                }
            }
            collection(OrderedSet_typeName.value, listOf("E"), net.akehurst.kotlinx.collections.OrderedSet::class) {
                supertype("Collection") { ref("E") }
                // ordered, so the first and last elements are defined (the value may be held as a List, e.g. one created by an asm-transform)
                propertyPrimitive<Collection<*>, Any?>("first", "E", false, "First element in the OrderedSet.", accessor = { self -> self.firstOrNull() })
                propertyPrimitive<Collection<*>, Any?>("last", "E", false, "Last element in the OrderedSet.", accessor = { self -> self.lastOrNull() })
            }
            // unordered and non-unique (an OCL Bag); also the value made when an abstract Collection is asked for
            collection(Bag_typeName.value, listOf("E"), net.akehurst.kotlinx.collections.Bag::class) {
                supertype("Collection") { ref("E") }
            }
            collection(Map_typeName.value, listOf("K", "V"), kotlin.collections.Map::class) {
                supertype("Collection") { ref("Pair") { ref("K"); ref("V") } }

                propertyPrimitive<Map<*, *>, Any?>("keys", "Set", false, "Keys in the Map.", accessor = { self -> (self as Map<*, *>).keys }) { typeArgument("K") }
                propertyPrimitive<Map<*, *>, Any?>("values", "Collection", false, "Values in the Map.", accessor = { self -> (self as Map<*, *>).values }) { typeArgument("V") }
                // C11 (David 28 Dec 2026): 'm[k]' gives the value and fails for a missing key (Q6), 'm.getOrNothing(k)' gives \$nothing
                methodPrimitive("getOrNothing", "V", true) {
                    description("Returns the value for the given key, \$nothing if the Map has no such key.")
                    parameter("key", "K")
                    execution { self, args -> Map_getOrNothing(methodName, self, args) }
                    executionSuspend { self, args -> Map_getOrNothing(methodName, self, args) }
                }
            }

            // --- reflection: the type of a value ('.\$type') and its properties ---
            // interfaces, values of them cannot be constructed in expressions, they are given by '.\$type'
            interface_(Type_typeName.value, TypeInstance::class) {
                propertyPrimitive<TypeInstance, String>("name", "String", false, "Simple name of the type.", accessor = { self -> self.typeName.value })
                propertyPrimitive<TypeInstance, String>("qualifiedName", "String", false, "Qualified name of the type.", accessor = { self -> self.qualifiedTypeName.value })
                propertyPrimitive<TypeInstance, Boolean>("isNullable", "Boolean", false, "True if the type is nullable.", accessor = { self -> self.isNullable })
                propertyPrimitive<TypeInstance, List<TypeInstance>>("typeArgument", "List", false, "Type arguments of the type.", accessor = { self -> self.typeArguments.map { it.type } }) {
                    typeArgument(Type_typeName.value)
                }
                propertyPrimitive<TypeInstance, List<TypeInstance>>("supertype", "List", false, "Direct supertypes of the type.", accessor = { self -> self.resolvedDefinitionOrNull?.supertypes ?: emptyList() }) {
                    typeArgument(Type_typeName.value)
                }
                propertyPrimitive<TypeInstance, List<TypeInstance>>("allSupertype", "List", false, "All (transitive) supertypes of the type.", accessor = { self -> self.resolvedDefinitionOrNull?.allSuperTypes ?: emptyList() }) {
                    typeArgument(Type_typeName.value)
                }
                propertyPrimitive<TypeInstance, List<PropertyDeclaration>>(
                    "property", "List", false, "Properties of the type, own and inherited, with type arguments resolved.",
                    accessor = { self -> Type_properties(self) }
                ) {
                    typeArgument(Property_typeName.value)
                }
                // RQ5 (David 23 Dec 2026): the type definition of the type; the type resolver types it as
                // net.akehurst.language.types.api.TypeDefinition where that type is visible, else it is an ERROR
                propertyPrimitive<TypeInstance, Any?>("definition", "Any", true, "The type definition of the type (typed TypeDefinition where the types definitions are visible).", accessor = { self -> self.resolvedDefinitionOrNull })
                propertyPrimitive<TypeInstance, Boolean>("isSpecial", "Boolean", false, "True if the type is a special type (e.g. Any, Nothing).", accessor = { self -> self.resolvedDefinitionOrNull is SpecialType })
                propertyPrimitive<TypeInstance, Boolean>("isSingleton", "Boolean", false, "True if the type is a singleton type.", accessor = { self -> self.resolvedDefinitionOrNull is SingletonType })
                propertyPrimitive<TypeInstance, Boolean>("isPrimitive", "Boolean", false, "True if the type is a primitive type.", accessor = { self -> self.resolvedDefinitionOrNull is PrimitiveType })
                propertyPrimitive<TypeInstance, Boolean>("isEnum", "Boolean", false, "True if the type is an enum type.", accessor = { self -> self.resolvedDefinitionOrNull is EnumType })
                propertyPrimitive<TypeInstance, Boolean>("isValue", "Boolean", false, "True if the type is a value type.", accessor = { self -> self.resolvedDefinitionOrNull is ValueType })
                propertyPrimitive<TypeInstance, Boolean>("isUnion", "Boolean", false, "True if the type is a union type.", accessor = { self -> self.resolvedDefinitionOrNull is UnionType })
                propertyPrimitive<TypeInstance, Boolean>("isTuple", "Boolean", false, "True if the type is a tuple type.", accessor = { self -> self.resolvedDefinitionOrNull is TupleType })
                propertyPrimitive<TypeInstance, Boolean>("isCollection", "Boolean", false, "True if the type is a collection type.", accessor = { self -> self.resolvedDefinitionOrNull is CollectionType })
                propertyPrimitive<TypeInstance, Boolean>("isData", "Boolean", false, "True if the type is a data type.", accessor = { self -> self.resolvedDefinitionOrNull is DataType })
                propertyPrimitive<TypeInstance, Boolean>("isInterface", "Boolean", false, "True if the type is an interface type.", accessor = { self -> self.resolvedDefinitionOrNull is InterfaceType })
                methodPrimitive("findPropertyByName", Property_typeName.value, true) {
                    parameter("name", "String")
                    description("The property of this type with the given name, own or inherited, \$nothing if there is none.")
                    execution { self, args -> Type_properties(self as TypeInstance).firstOrNull { it.name.value == args[0] } }
                }
                methodPrimitive("conformsTo", "Boolean", false) {
                    parameter("other", Type_typeName.value)
                    description("True if this type conforms to (is the same as, or a subtype of) the other type.")
                    execution { self, args -> (self as TypeInstance).conformsTo(args[0] as TypeInstance) }
                }
            }
            interface_(Property_typeName.value, PropertyDeclaration::class) {
                propertyPrimitive<PropertyDeclaration, String>("name", "String", false, "Name of the property.", accessor = { self -> self.name.value })
                propertyPrimitive<PropertyDeclaration, TypeInstance>("type", Type_typeName.value, false, "Type of the property.", accessor = { self -> self.typeInstance })
                //TODO: future enhancement (David 2026-11-20): 'owner' of a property inherited from a generic type has no type arguments
                // (e.g. 'List', not 'List<Item>'), as PropertyDeclaration.owner is a TypeDefinition. To fix, a Property value would carry
                // the type it was read from, and 'owner' would be the matching (resolved) supertype of that type.
                propertyPrimitive<PropertyDeclaration, TypeInstance>(
                    "owner", Type_typeName.value, false, "The type that declares the property (without type arguments).",
                    accessor = { self -> ((self as? PropertyDeclarationResolved)?.original?.owner ?: self.owner).type() }
                )
                propertyPrimitive<PropertyDeclaration, Boolean>("isComposite", "Boolean", false, "True if the property is composite (the owner owns the value).", accessor = { self -> self.isComposite })
                propertyPrimitive<PropertyDeclaration, Boolean>("isReference", "Boolean", false, "True if the property is a reference.", accessor = { self -> self.isReference })
                propertyPrimitive<PropertyDeclaration, Boolean>("isReadOnly", "Boolean", false, "True if the property is read only.", accessor = { self -> self.isReadOnly })
                propertyPrimitive<PropertyDeclaration, Boolean>("isDerived", "Boolean", false, "True if the property is derived.", accessor = { self -> self.isDerived })
                //TODO: future enhancement (David 2026-11-20): 'setValue(obj, value)', not wanted for now
                methodPrimitive("getValue", "Any", true) {
                    parameter("obj", "Any")
                    description("The value of this property of the given object, \$nothing if the object has no such property.")
                    executionTyped { self, args -> Property_getValueTyped(self, args) }
                    executionTypedSuspend { self, args -> Property_getValueTypedSuspend(self, args) }
                }
            }
            // RQ10, RP6 (David 24 Dec 2026): the key of a reference, the parts of the name it was written with
            value(ReferenceKey_typeName.value, net.akehurst.kotlinx.utils.ReferenceKey::class) {
                constructor_ {
                    parameter(setOf(VAL), "part", "List", false, net.akehurst.kotlinx.utils.ReferenceKey::part) { typeArgument("String") }
                }
            }
            // the value of a reference property read with '&' ('a.&b'), T is the declared type of the property
            interface_(Reference_typeName.value, net.akehurst.language.asm.api.AsmReference::class) {
                typeParameters("T")
                propertyPrimitive<net.akehurst.language.asm.api.AsmReference, net.akehurst.kotlinx.utils.ReferenceKey>(
                    "reference", ReferenceKey_typeName.value, false, "The key of the reference: the parts of the name it was written with, e.g. ReferenceKey(['A','B']) for 'A.B'.",
                    accessor = { self -> self.reference }
                )
                propertyPrimitive<net.akehurst.language.asm.api.AsmReference, String>(
                    "locator", "String", false, "How the referred element is found, e.g. 'scope:a/b', 'scope:/p/a' or 'global:/x/y' (I12).",
                    accessor = { self -> self.locator.asString() }
                )
                propertyPrimitive<net.akehurst.language.asm.api.AsmReference, Any?>(
                    "value", "T", true, "The element the reference refers to, \$nothing until it is resolved.",
                    accessor = { self -> self.value }
                )
            }
        }
        nsb.build()
    }

    val AnyType by lazy { super.findOwnedSpecialTypeOrNull(SimpleName("Any"))!!.type() }
    val NothingType by lazy { super.findOwnedSpecialTypeOrNull(SimpleName("Nothing"))!!.type() }

    /** below every type, with no values; the type of an empty collection's elements (List() : List<Bottom>) and the join of no types (C7e) */
    val BottomType by lazy { super.findOwnedSpecialTypeOrNull(SimpleName("Bottom"))!!.type() }

    val String by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("String"))!!.type() }
    val Boolean by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("Boolean"))!!.type() }

    /**
     * 64 bit Integer (Long)
     */
    val Integer by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("Integer"))!!.type() }

    /**
     * 64 bit Real (Double)
     */
    val Real by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("Real"))!!.type() }
    val Timestamp by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("Timestamp"))!!.type() }

    /**
     * a sequence of bytes (ByteArray)
     */
    val Binary by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("Binary"))!!.type() }
    val Exception by lazy { super.findOwnedPrimitiveTypeOrNull(SimpleName("Exception"))!!.type() }

    val Pair by lazy { super.findOwnedDataTypeOrNull(SimpleName("Pair"))!! }
    val Ambiguity by lazy { super.findOwnedDataTypeOrNull(Ambiguity_typeName)!! }
    val Lambda by lazy { super.findOwnedSpecialTypeOrNull(LambdaType_typeName)!!.type() }
    val TupleType by lazy { TupleTypeSimple(this, TupleType_typeName) }

    val Collection by lazy { super.findOwnedCollectionTypeOrNull(Collection_typeName)!! }
    val Set by lazy { super.findOwnedCollectionTypeOrNull(Set_typeName)!! }
    val List by lazy { super.findOwnedCollectionTypeOrNull(List_typeName)!! }
    val ListSeparated by lazy { super.findOwnedCollectionTypeOrNull(ListSeparated_typeName)!! }
    val OrderedSet by lazy { super.findOwnedCollectionTypeOrNull(OrderedSet_typeName)!! }
    val Bag by lazy { super.findOwnedCollectionTypeOrNull(Bag_typeName)!! }
    val Map by lazy { super.findOwnedCollectionTypeOrNull(Map_typeName)!! }

    /** reflection: the type of a value, given by '.\$type' */
    val Type by lazy { super.findOwnedInterfaceTypeOrNull(Type_typeName)!! }

    /** the value of a reference property read with '&' ('a.&b') */
    val Reference by lazy { super.findOwnedInterfaceTypeOrNull(Reference_typeName)!! }
    val ReferenceKey by lazy { super.findOwnedValueTypeOrNull(ReferenceKey_typeName)!! }

    /** reflection: a property of a type */
    val Property by lazy { super.findOwnedInterfaceTypeOrNull(Property_typeName)!! }

    /** the properties, own and inherited (with type arguments resolved), of the type */
    private fun Type_properties(self: TypeInstance): List<PropertyDeclaration> = when (self.resolvedDefinitionOrNull) {
        null -> emptyList()
        else -> self.allResolvedProperty.toList()
    }

    private fun Property_getValueArg(methodName: String, args: List<TypedObject>): TypedObject {
        check(1 == args.size) { "Method '${methodName}' takes 1 argument got ${args.size} arguments." }
        return args[0]
    }

    private fun Property_getValueTyped(self: TypedObject, args: List<TypedObject>): TypedObject {
        val obj = Property_getValueArg("getValue", args)
        val prop = self.untyped as PropertyDeclaration
        return when {
            obj.isNothing -> obj
            else -> obj.getProperty(prop.name.value)
        }
    }

    private suspend fun Property_getValueTypedSuspend(self: TypedObject, args: List<TypedObject>): TypedObject {
        val obj = Property_getValueArg("getValue", args)
        val prop = self.untyped as PropertyDeclaration
        return when {
            obj.isNothing -> obj
            else -> obj.getPropertySuspend(prop.name.value)
        }
    }

    override fun findInOrCloneTo(other: TypesDomain): TypesNamespace = this

    // --- typed executions: elements and lambda results are kept as TypedObjects (each with its own type and accessor-mutator) ---

    private fun typedLambdaArgument(methodName: String, args: List<TypedObject>): TypedLambda {
        check(1 == args.size) { "Method '${methodName}' takes 1 lambda argument got ${args.size} arguments." }
        val lambda = args[0]
        return when {
            lambda is TypedLambda -> lambda
            // a lambda value not made by createLambdaValue, e.g. typedAs({ it -> ... }, Lambda)
            lambda.self is Function1<*, *> || lambda.self is Function2<*, *, *> -> UntypedLambdaAsTypedLambda(lambda)
            else -> error("Method '${methodName}' first argument must be a lambda, got '${lambda.type.qualifiedTypeName.value}'.")
        }
    }

    /** invokes an untyped lambda with the untyped argument, the result typed by the lambda's accessor-mutator */
    private class UntypedLambdaAsTypedLambda(val lambda: TypedObject) : TypedLambda, TypedObject by lambda {
        override fun invokeTyped(arg: TypedObject): TypedObject {
            val fn = lambda.self
            check(fn is Function1<*, *>) { "Lambda can only be invoked from suspending evaluation" }
            return lambda.accessor.toTypedObject((fn as (Any) -> Any?).invoke(arg.untyped), AnyType)
        }

        override suspend fun invokeTypedSuspend(arg: TypedObject): TypedObject = when (val fn = lambda.self) {
            is Function1<*, *> -> invokeTyped(arg)
            else -> lambda.accessor.toTypedObject((fn as suspend (Any) -> Any?).invoke(arg.untyped), AnyType)
        }
    }

    /** one pass over the elements, as they are */
    private fun typedElements(collection: TypedObject): List<TypedObject> {
        val elements = mutableListOf<TypedObject>()
        collection.forEachIndexed { _, el -> elements.add(el) }
        return elements
    }

    private fun typedList(owner: TypedObject, elementType: TypeInstance, elements: List<TypedObject>): TypedObject =
        owner.accessor.createCollection(StdLibDefault.List.type(listOf(elementType.asTypeArgument)), elements)

    /** the element type of a collection; of a Map, a Pair of its key and value types (a Map is a Collection of Pairs) */
    private fun elementTypeOf(collection: TypedObject): TypeInstance = when (collection.type.resolvedDefinitionOrNull) {
        Map -> Pair.type(collection.type.typeArguments.take(2).ifEmpty { listOf(AnyType.asTypeArgument, AnyType.asTypeArgument) })
        else -> collection.type.typeArguments.getOrNull(0)?.type ?: AnyType
    }

    /** items are at even positions of the elements, separators at odd positions */
    private inline fun ListSeparated_mapSeparatedTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        check(2 == args.size) { "Method '${methodName}' takes 2 lambda arguments got ${args.size} arguments." }
        val itemLambda = typedLambdaArgument(methodName, listOf(args[0]))
        val sepLambda = typedLambdaArgument(methodName, listOf(args[1]))
        val result = typedElements(self).mapIndexed { i, el -> if (0 == i % 2) invoke(itemLambda, el) else invoke(sepLambda, el) }
        return self.accessor.createCollection(ListSeparated.type(listOf(AnyType.asTypeArgument, AnyType.asTypeArgument, AnyType.asTypeArgument)), result)
    }

    private inline fun Collection_mapTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        val result = typedElements(self).map { invoke(lambda, it) }
        return typedList(self, AnyType, result) //TODO: element type should be return type of lambda
    }

    private inline fun Collection_filterTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        val result = typedElements(self).filter { true == invoke(lambda, it).self }
        return typedList(self, elementTypeOf(self), result)
    }

    private inline fun Collection_flatMapTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        val result = typedElements(self).flatMap { el ->
            val res = invoke(lambda, el)
            when {
                res.isNothing -> emptyList()
                res.type.resolvedDefinition.conformsTo(Collection) -> typedElements(res)
                else -> error("Method '${methodName}': the lambda must give a Collection, got '${res.type.qualifiedTypeName.value}'.")
            }
        }
        return typedList(self, AnyType, result) //TODO: element type should be element type of return type of lambda
    }

    private inline fun List_transitiveClosureTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        val result = typedElements(self).transitiveClosure { el ->
            val res = invoke(lambda, el)
            when {
                res.isNothing -> emptyList()
                else -> typedElements(res)
            }
        }
        return typedList(self, elementTypeOf(self), result)
    }

    private inline fun List_foldRightTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject, TypedObject) -> TypedObject): TypedObject {
        check(2 == args.size) { "Method '${methodName}' takes 2 arguments (initial value, lambda) got ${args.size} arguments." }
        val lambda = typedLambdaArgument(methodName, listOf(args[1]))
        var acc = args[0]
        for (el in typedElements(self).asReversed()) acc = invoke(lambda, el, acc)
        return acc
    }

    // --- aggregates ---

    private inline fun Collection_groupByTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        val elType = elementTypeOf(self)
        // TypedObjects are equal when their values are, so the keys group by value; LinkedHashMap keeps the first-seen order
        val groups = LinkedHashMap<TypedObject, MutableList<TypedObject>>()
        typedElements(self).forEach { el -> groups.getOrPut(invoke(lambda, el)) { mutableListOf() }.add(el) }
        val keyType = groups.keys.map { it.type }.toSet().singleOrNull() ?: AnyType
        val listType = StdLibDefault.List.type(listOf(elType.asTypeArgument))
        val map = LinkedHashMap<TypedObject, TypedObject>()
        groups.forEach { (k, v) -> map[k] = typedList(self, elType, v) }
        return self.accessor.typedAs(map, StdLibDefault.Map.type(listOf(keyType.asTypeArgument, listType.asTypeArgument)))
    }

    private inline fun Collection_countTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        check(args.size <= 1) { "Method '${methodName}' takes 0 or 1 lambda argument got ${args.size} arguments." }
        val count = when {
            args.isEmpty() -> typedElements(self).size
            else -> {
                val lambda = typedLambdaArgument(methodName, args)
                typedElements(self).count { true == invoke(lambda, it).self }
            }
        }
        return self.accessor.toTypedObject(count.toLong(), StdLibDefault.Integer)
    }

    /**
     * the values the lambda gives for the elements; null if any is \$nothing (AG2 (b), David 2026-12-09: as the operators,
     * an absent value makes the aggregate absent; filter first to leave such elements out)
     */
    private inline fun aggregateValuesOrNull(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): List<Any>? {
        val lambda = typedLambdaArgument(methodName, args)
        val values = mutableListOf<Any>()
        for (el in typedElements(self)) {
            val v = invoke(lambda, el)
            if (v.isNothing) return null
            values.add(v.self)
        }
        return values
    }

    private fun numberValue(methodName: String, v: Any): Number = when (v) {
        is Long, is Double -> v as Number
        is Int -> v.toLong()
        is Float -> v.toDouble()
        else -> error("Method '${methodName}': the lambda must give an Integer or a Real, got '${v::class.simpleName}'.")
    }

    private inline fun Collection_sumTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val values = aggregateValuesOrNull(methodName, self, args, invoke)?.map { numberValue(methodName, it) } ?: return self.accessor.nothing()
        val sum: Any = when {
            // C9a (David 28 Dec 2026): Integer overflow is an error, as Real overflow; the evaluation fails to the nearest catch point (Q6)
            values.all { it is Long } -> values.fold(0L) { acc, v ->
                AglIntegerArithmetic.add(acc, v as Long) ?: failAggregate(self, ExpressionsIssues.EXP_125_INTEGER_OVERFLOW, "Method '$methodName': the sum is outside the range of an Integer (64 bits)")
            }

            else -> values.sumOf { it.toDouble() }.also {
                // a Real is always finite (David 26 Dec 2026)
                if (it.isFinite().not()) failAggregate(self, ExpressionsIssues.EXP_124_REAL_NOT_FINITE, "Method '$methodName': the sum is not a finite Real")
            }
        }
        return self.accessor.toTypedObject(sum, AnyType)
    }

    private inline fun Collection_averageTyped(methodName: String, self: TypedObject, args: List<TypedObject>, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val values = aggregateValuesOrNull(methodName, self, args, invoke)?.map { numberValue(methodName, it) } ?: return self.accessor.nothing()
        return when {
            values.isEmpty() -> self.accessor.nothing()
            else -> {
                // a Real is always finite (David 26 Dec 2026)
                val average = values.sumOf { it.toDouble() } / values.size
                if (average.isFinite().not()) failAggregate(self, ExpressionsIssues.EXP_124_REAL_NOT_FINITE, "Method '$methodName': the average is not a finite Real")
                self.accessor.toTypedObject(average, StdLibDefault.Real)
            }
        }
    }

    /** Q6: an aggregate whose value is outside its domain (e.g. Integer overflow) raises the ERROR [definition] and fails the evaluation, as the operators do */
    private fun failAggregate(self: TypedObject, definition: LanguageIssueDefinition, message: String): Nothing {
        self.accessor.issues.error(null, definition, message)
        throw EvaluationFailedException(message)
    }

    /** compares two values given by an aggregate's lambda: Integers and Reals as numbers, Strings, Timestamps */
    private fun compareAggregateValues(methodName: String, a: Any, b: Any): Int = when {
        a is Long && b is Long -> a.compareTo(b)
        (a is Long || a is Double) && (b is Long || b is Double) -> (a as Number).toDouble().compareTo((b as Number).toDouble())
        a is String && b is String -> a.compareTo(b)
        a is Instant && b is Instant -> a.compareTo(b)
        else -> error("Method '${methodName}': values '${a::class.simpleName}' and '${b::class.simpleName}' cannot be compared; the lambda must give Integer/Real, String or Timestamp values.")
    }

    private inline fun Collection_minMaxTyped(methodName: String, self: TypedObject, args: List<TypedObject>, max: Boolean, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        var result: TypedObject? = null
        for (el in typedElements(self)) {
            val v = invoke(lambda, el)
            if (v.isNothing) return v // AG2 (b): an absent value makes the result absent
            val r = result
            result = when {
                null == r -> v
                else -> {
                    val c = compareAggregateValues(methodName, v.self, r.self)
                    if ((max && c > 0) || (max.not() && c < 0)) v else r
                }
            }
        }
        return result ?: self.accessor.nothing()
    }

    private inline fun Collection_sortedByTyped(methodName: String, self: TypedObject, args: List<TypedObject>, descending: Boolean, invoke: (TypedLambda, TypedObject) -> TypedObject): TypedObject {
        val lambda = typedLambdaArgument(methodName, args)
        val keyed = typedElements(self).map { el -> Pair(el, invoke(lambda, el).let { if (it.isNothing) null else it.self }) }
        // as Kotlin sortedBy/sortedByDescending: stable, absent values (null) are smallest
        val cmp = Comparator<Pair<TypedObject, Any?>> { x, y ->
            val a = x.second
            val b = y.second
            when {
                null == a && null == b -> 0
                null == a -> -1
                null == b -> 1
                else -> compareAggregateValues(methodName, a, b)
            }
        }
        val sorted = keyed.sortedWith(if (descending) cmp.reversed() else cmp).map { it.first }
        return typedList(self, elementTypeOf(self), sorted)
    }

    private fun Collection_otherArgument(methodName: String, args: List<*>): Collection<*> {
        check(1 == args.size) { "Method '${methodName}' has wrong number of argument, expecting 1, received ${args.size}" }
        check(args[0] is Collection<*>) { "Method '${methodName}' takes a '${Collection.qualifiedName.value}' as its argument, received '${args[0]?.let { it::class.simpleName }}'." }
        return args[0] as Collection<*>
    }

    /**
     * the elements of self then those of other, as the '+' operator (A23, B17): the result has the kind of self,
     * an OrderedSet or a Set keeps the distinct elements (by agl value equality, C10a), a Bag or a List all of them
     */
    private fun Collection_plus(methodName: String, self: Any, args: List<*>): Collection<*> {
        val other = Collection_otherArgument(methodName, args)
        val all = Collection_elements(self).toList() + Collection_elements(other)
        return when (self) {
            is OrderedSet<*> -> all.aglDistinct().toOrderedSet()
            is Set<*> -> all.aglDistinct().toSet()
            is Bag<*> -> all.toBag()
            else -> all
        }
    }

    /** a Set of the distinct elements (by agl value equality, C10a) of self and other, in order */
    private fun Collection_union(methodName: String, self: Any, args: List<*>): Collection<*> =
        (Collection_elements(self).toList() + Collection_otherArgument(methodName, args)).aglDistinct().toSet()

    /** C11: the element at the index, null (\$nothing) if the index is out of range */
    private fun List_getOrNothing(methodName: String, self: Any, args: List<*>): Any? {
        check(1 == args.size) { "Method '${methodName}' has wrong number of argument, expecting 1, received ${args.size}" }
        check(args[0] is Long) { "Method '${methodName}' takes an ${Integer.qualifiedTypeName} as its argument, received ${args[0]?.let { it::class.simpleName }}" }
        val idx = args[0] as Long
        val list = self as List<*>
        return if (idx < 0 || idx >= list.size) null else list[idx.toInt()]
    }

    /** C11: the value for the key (found by agl value equality, C10a), null (\$nothing) if the Map has no such key */
    private fun Map_getOrNothing(methodName: String, self: Any, args: List<*>): Any? {
        check(1 == args.size) { "Method '${methodName}' has wrong number of argument, expecting 1, received ${args.size}" }
        return aglMapEntryOrNull(self as Map<*, *>, args[0])?.value
    }

    /** 'toList', 'toSet', 'toOrderedSet', 'toBag': no arguments, the elements of 'self' converted by [convert] */
    private fun List_separatedBy(methodName: String, self: Any, args: List<*>): ListSeparated<*, *, *> {
        check(1 == args.size) { "Method '${methodName}' takes 1 argument, received ${args.size}" }
        val sep = args[0]
        val alternating = (self as List<*>).flatMapIndexed { i, e -> if (0 == i) listOf(e) else listOf(sep, e) }
        return alternating.toSeparatedList<Any?, Any?, Any?>()
    }

    /** the target of a resolved reference, null for an unresolved one or \$nothing */
    private fun Collection_targetOrNull(e: Any?): Any? = when (e) {
        null, Unit -> null
        is net.akehurst.kotlinx.utils.Reference<*, *> -> e.resolved?.takeUnless { it == Unit }
        else -> e
    }

    /** 'resolved' (DP7a, DP21): the targets of the resolved references, of the kind of [self]; Sets merge targets that are equal by agl '==' (DP9.5) */
    private fun Collection_resolved(self: Any?): Any = when (self) {
        is Map<*, *> -> self.entries.mapNotNull { en -> Collection_targetOrNull(en.value)?.let { Pair(en.key, it) } }.toMap(LinkedHashMap())
        is OrderedSet<*> -> self.mapNotNull { Collection_targetOrNull(it) }.aglDistinct().toOrderedSet()
        is Set<*> -> self.mapNotNull { Collection_targetOrNull(it) }.aglDistinct().toCollection(LinkedHashSet())
        is Bag<*> -> self.mapNotNull { Collection_targetOrNull(it) }.toBag()
        is Collection<*> -> self.mapNotNull { Collection_targetOrNull(it) }
        else -> error("Expected a Collection, got '${self?.let { it::class.simpleName }}'")
    }

    private fun isNothingElement(e: Any?): Boolean = null == e || Unit == e || e is net.akehurst.language.asm.api.AsmNothing

    /** 'filterNotNothing' (DP49): the elements that are not \$nothing, of the kind of [self] (a Map is not changed: its entries are Pairs) */
    private fun Collection_filterNotNothing(self: Any, elements: Collection<*>): Collection<*> = when (self) {
        is Map<*, *> -> elements
        is OrderedSet<*> -> elements.filterNot { isNothingElement(it) }.toOrderedSet()
        is Set<*> -> elements.filterNot { isNothingElement(it) }.toCollection(LinkedHashSet())
        is Bag<*> -> elements.filterNot { isNothingElement(it) }.toBag()
        else -> elements.filterNot { isNothingElement(it) }
    }

    private fun Collection_convert(methodName: String, self: Any, args: List<*>, convert: (Collection<*>) -> Collection<*>): Collection<*> {
        check(args.isEmpty()) { "Method '${methodName}' takes no arguments, received ${args.size}" }
        return convert(Collection_elements(self))
    }

    /**
     * the elements of a Collection value; a Map is a Collection of Pairs (its entries as 'Pair(key, value)'),
     * so the members a Map inherits from Collection work on a Kotlin Map too (T14 follow-up, 2026-12-18)
     */
    private fun Collection_elements(self: Any?): Collection<*> = when (self) {
        is Map<*, *> -> self.entries.map { kotlin.Pair(it.key, it.value) }
        is Collection<*> -> self
        else -> error("Expected a Collection, got '${self?.let { it::class.simpleName }}'")
    }

    /** the elements of the value a 'flatMap' lambda gave for one element; the value must be a Collection (or $nothing, giving no elements) */
    private fun Collection_flatMapElements(methodName: String, lambdaResult: Any?): Collection<Any?> {
        val res = when (lambdaResult) {
            is TypedObject -> lambdaResult.self
            else -> lambdaResult
        }
        return when (res) {
            null, Unit -> emptyList()
            is Collection<*> -> res
            else -> error("Method '${methodName}': the lambda must give a Collection, got '${res::class.simpleName}'.")
        }
    }

    private fun Collection_asMap(self: Any): Map<Any, Any>? {
        check(self is Collection<*>) { "Property 'asMap' is not applicable to '${self::class.simpleName}' objects." }
        return self.associate {
            val el = when (it) {
                is TypedObject -> it.self
                else -> it
            }
            when (el) {
                is Pair<*, *> -> el as Pair<Any, Any>
                is Map<*, *> -> when {
                    el.containsKey("key") && el.containsKey("value") -> Pair(el["key"]!!, el["value"]!!)
                    else -> error("To convert a Collection<Map> via 'asMap' there must be a 'key' and a 'value' entry")
                }

                else -> error("To convert a Collection via 'asMap' the elements must be either Pairs or Maps with key and value entries")
            }
        }
    }
}