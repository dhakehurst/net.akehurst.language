/*
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.m2mTransformTest.processor

import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.asm.api.AsmCollection
import net.akehurst.language.asm.api.AsmNothing
import net.akehurst.language.asm.api.AsmPrimitive
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.AsmValue
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.m2mTransform.processor.M2mTypeNames
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.m2mTransform.api.M2mTransformTestCase
import net.akehurst.language.m2mTransform.api.M2mTransformTestExpectHolds
import net.akehurst.language.m2mTransform.api.M2mTransformTestExpectTarget
import net.akehurst.language.m2mTransform.asm.M2mTransformDomainDefault
import net.akehurst.language.m2mTransform.processor.M2MTransformResult
import net.akehurst.language.m2mTransform.processor.M2mCheckResult
import net.akehurst.language.m2mTransform.processor.M2mTransformInterpreterCombined
import net.akehurst.language.m2mTransformTest.api.M2mTransformTestDefinition
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.objectgraph.api.ExecutionTraceListener
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault

/**
 * the result of one test case: [failures] says why it failed (empty if it passed)
 */
data class M2mTransformTestCaseResult(
    val testCase: SimpleName,
    val failures: List<String>,
    /** the check of the relations, if the test case has 'expect holds' / 'expect not holds' (or no expectation) */
    val checkResult: M2mCheckResult?,
    /** the transform towards each domain of an 'expect target' */
    val transformResult: Map<DomainReference, M2MTransformResult>
) {
    val passed: Boolean get() = failures.isEmpty()
}

data class M2mTransformTestResult(
    val test: M2mTransformTestDefinition,
    val testCase: List<M2mTransformTestCaseResult>
) {
    val passed: Boolean get() = testCase.all { it.passed }

    fun asString(): String = testCase.joinToString(separator = "\n") { tc ->
        when {
            tc.passed -> "${tc.testCase.value}: passed"
            else -> "${tc.testCase.value}: FAILED\n" + tc.failures.joinToString(separator = "\n") { "  $it" }
        }
    }
}

/**
 * runs the test cases of a transform test (see 5_Documentation/dsl/m2m-transform-test.md).
 * The objects of each test case are made by evaluating its expressions; 'expect holds' / 'expect not holds' (and a test case with
 * no expectation) use the check mode of the transform (M2mTransformInterpreterCombined.check), 'expect target d := e' transforms the
 * given domains towards 'd' and compares the created target with the value of 'e'.
 */
object M2mTransformTestRunner {

    /**
     * @param test a transform test whose transform is resolved (semantic analysis with contextFromM2mTransformDomain)
     * @param typeDomains the types domain of each domain of the transform; a domain not given uses the transform's resolved one
     * @param accessorMutators how to access the objects of each types domain, keyed by the domain name of the transform
     *   (as in Agl.transform); a domain not given gets a new objectGraphSimpleAsm for each test case
     */
    fun run(
        test: M2mTransformTestDefinition,
        typeDomains: Map<DomainReference, TypesDomain> = emptyMap(),
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator> = emptyMap(),
        ruleArguments: Map<String, TypedObject> = emptyMap(),
        traceListener: ExecutionTraceListener? = null
    ): M2mTransformTestResult {
        val ruleSet = test.transform.resolved
            ?: return M2mTransformTestResult(test, test.testCase.map {
                M2mTransformTestCaseResult(it.name, listOf("Transform '${test.transform.reference.asString(".")}' is not resolved."), null, emptyMap())
            })
        return M2mTransformTestResult(test, test.testCase.map { tc -> runTestCase(ruleSet, tc, typeDomains, accessorMutators, ruleArguments, traceListener) })
    }

    private fun runTestCase(
        ruleSet: M2mTransformRuleSet,
        tc: M2mTransformTestCase,
        typeDomains: Map<DomainReference, TypesDomain>,
        accessorMutators: Map<SimpleName, ObjectGraphAccessorMutator>,
        ruleArguments: Map<String, TypedObject>,
        traceListener: ExecutionTraceListener?
    ): M2mTransformTestCaseResult {
        val failures = mutableListOf<String>()
        val ogByName = mutableMapOf<SimpleName, ObjectGraphAccessorMutator>()
        ruleSet.domainParameter.forEach { dp ->
            val dr = dp.name
            val domainName = dp.typesDomainName
            val og = accessorMutators[domainName] ?: (typeDomains[dr] ?: ruleSet.domainParameterResolved[dr])?.let {
                objectGraphSimpleAsm(it, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            }
            when (og) {
                null -> failures.add("No types domain given for domain '${dr.value}'.")
                else -> ogByName[domainName] = og
            }
        }
        if (failures.isNotEmpty()) return M2mTransformTestCaseResult(tc.name, failures, null, emptyMap())
        val ogOf = { dr: DomainReference -> ogByName[ruleSet.findOwnedDomainParameterOrNull(dr)!!.typesDomainName]!! }
        // type names in the test objects mean what they mean in the transform (its 'import-types'), the types of the object's domain first
        val typeNames = M2mTypeNames(ruleSet)
        val typeLookup = { dr: DomainReference ->
            val domains = (listOf(ogOf(dr).typesDomain) + ogByName.values.map { it.typesDomain }).distinct()
            val lookup: (PossiblyQualifiedName) -> TypeDefinition? = { pqn -> typeNames.lookup(pqn, domains) }
            lookup
        }

        // the objects of each given domain
        val domainGraphs = tc.domain.associate { d ->
            val dr = d.domainRef
            val exp = d.expression
            val og = ogOf(dr)
            val interp = ExpressionsInterpreterOverTypedObjectCombined(og).also { it.typeLookup = typeLookup(dr) }
            val value = interp.evaluateExpression(EvaluationContext.of(emptyMap()), exp)
            og.issues.errors.forEach { failures.add("In domain '${dr.value}': ${it.message}") }
            // a collection value gives its elements as the objects of the domain
            val objects = when {
                value.type.isCollection -> mutableListOf<TypedObject>().also { l -> og.forEachIndexed(value) { _, el -> l.add(el) } }
                else -> listOf(value)
            }
            Pair(dr, objects)
        }
        if (failures.isNotEmpty()) return M2mTransformTestCaseResult(tc.name, failures, null, emptyMap())

        val interpreter = M2mTransformInterpreterCombined(M2mTransformDomainDefault(SimpleName("test")), ogByName, traceListener = traceListener)
        val expectations = tc.expectation.ifEmpty { listOf(null) } // no expectation = 'expect holds'
        val holdsExpectations = expectations.filter { null == it || it is M2mTransformTestExpectHolds }
        // only the directions that the expectations ask about are checked; an expectation without a direction (or no expectation) needs all
        val allDirections = ruleSet.domainParameter.map { it.name }
        val directionsOf = { ex: M2mTransformTestExpectHolds? -> ex?.direction?.let { listOf(it) } ?: allDirections }
        val directions = allDirections.filter { d -> holdsExpectations.any { d in directionsOf(it as M2mTransformTestExpectHolds?) } }
        // each direction is checked on its own, so that an error in one direction fails only the expectations that include it
        val checkByDirection = directions.associateWith { d -> interpreter.check(ruleSet, domainGraphs, setOf(d), ruleArguments) }
        val checkResult = when {
            holdsExpectations.isEmpty() -> null
            else -> M2mCheckResult(
                IssueHolder(LanguageProcessorPhase.INTERPRET).also { ih -> checkByDirection.values.forEach { ih.addAllFrom(it.issues) } },
                checkByDirection.values.flatMap { it.ruleCheck }
            )
        }
        if (null != checkResult) {
            holdsExpectations.forEach { ex ->
                val expectHolds = (ex as M2mTransformTestExpectHolds?)?.holds ?: true
                val relation = ex?.relation
                val direction = ex?.direction
                val text = buildString {
                    append("expect ")
                    if (expectHolds.not()) append("not ")
                    append("holds")
                    relation?.let { append(" ${it.value}") }
                    direction?.let { append(" direction ${it.value}") }
                }
                val errors = directionsOf(ex).flatMap { d -> checkByDirection[d]?.issues?.errors ?: emptyList() }.distinct()
                if (errors.isNotEmpty()) {
                    failures.add("'$text' failed:\n" + errors.joinToString(separator = "\n") { "    Check error: ${it.message}" })
                    return@forEach
                }
                val selected = checkResult.ruleCheck.filter { (null == relation || it.rule.name == relation) && (null == direction || it.direction == direction) }
                val holds = selected.all { it.holds }
                when {
                    expectHolds && holds.not() -> failures.add(
                        "'$text' failed:\n" + selected.flatMap { rc ->
                            rc.notHeld.map { "    ${rc.rule.name.value} direction ${rc.direction.value}: ${it.reason}" }
                        }.joinToString(separator = "\n")
                    )

                    expectHolds.not() && holds -> failures.add("'$text' failed: it holds (${selected.sumOf { it.held.size }} bindings held)")
                    else -> Unit
                }
            }
        }

        val transformResults = mutableMapOf<DomainReference, M2MTransformResult>()
        expectations.filterIsInstance<M2mTransformTestExpectTarget>().forEach { ex ->
            val td = ex.domain
            val og = ogOf(td)
            val res = interpreter.transform(ruleSet, td, ruleArguments, domainGraphs)
            transformResults[td] = res
            res.issues.errors.forEach { failures.add("Transform error: ${it.message}") }
            val expected = ExpressionsInterpreterOverTypedObjectCombined(og).also { it.typeLookup = typeLookup(td) }.evaluateExpression(EvaluationContext.of(emptyMap()), ex.expression)
            val expectedList = when {
                expected.type.isCollection -> mutableListOf<Any?>().also { l -> og.forEachIndexed(expected) { _, el -> l.add(el.self) } }
                else -> when (val e = expected.self) {
                    is AsmCollection -> e.elements.toList()
                    else -> listOf(e)
                }
            }
            val actualList = res.targets.map { it.self }
            val diffs = mutableListOf<String>()
            when {
                expectedList.size != actualList.size -> diffs.add("expected ${expectedList.size} target object(s) but the transform created ${actualList.size}")
                else -> expectedList.indices.forEach { i -> diff(if (expectedList.size == 1) "" else "[$i]", expectedList[i], actualList[i], diffs, og, mutableSetOf()) }
            }
            if (diffs.isNotEmpty()) {
                failures.add("'expect target ${td.value}' failed:\n" + diffs.joinToString(separator = "\n") { "    $it" })
            }
        }
        return M2mTransformTestCaseResult(tc.name, failures, checkResult, transformResults)
    }

    /**
     * the differences between an expected and an actual value, with the path of each.
     * Objects that are not Asm values (e.g. Kotlin objects, made by reflection) are compared by their type and their stored,
     * non-reference properties, read through [og] (Kotlin equality would compare identity for most classes);
     * [visited] holds the pairs already compared, so a cycle (e.g. a back pointer) is not followed again.
     */
    private fun diff(path: String, expected: Any?, actual: Any?, out: MutableList<String>, og: ObjectGraphAccessorMutator, visited: MutableSet<Pair<Any, Any>>) {
        val e = expected.let { if (it is AsmReference) it.value ?: it else it }
        val a = actual.let { if (it is AsmReference) it.value ?: it else it }
        val at = path.ifEmpty { "target" }
        when {
            e is AsmStructure && a is AsmStructure -> when {
                e.qualifiedTypeName != a.qualifiedTypeName -> out.add("$at: expected a '${e.qualifiedTypeName.value}' but was a '${a.qualifiedTypeName.value}'")
                else -> (e.property.keys + a.property.keys).forEach { pn ->
                    val p = if (path.isEmpty()) pn.value else "$path.${pn.value}"
                    diff(p, e.property[pn]?.value, a.property[pn]?.value, out, og, visited)
                }
            }

            e is AsmCollection && a is AsmCollection -> when {
                e.elements.size != a.elements.size -> out.add("$at: expected ${e.elements.size} elements but was ${a.elements.size}")
                else -> e.elements.zip(a.elements).forEachIndexed { i, (ee, ae) -> diff("$path[$i]", ee, ae, out, og, visited) }
            }

            e is AsmValue && a is AsmValue -> if (e.equalToDeep(a).not()) out.add("$at: expected ${show(e)} but was ${show(a)}")
            null == e && a is AsmNothing -> Unit
            null == a && e is AsmNothing -> Unit
            // a property set to \$nothing holds Unit (asm simple), one never set holds nothing: both are \$nothing
            null == e && Unit == a -> Unit
            null == a && Unit == e -> Unit
            e == a -> Unit
            e is Collection<*> && a is Collection<*> -> when {
                e.size != a.size -> out.add("$at: expected ${e.size} elements but was ${a.size}")
                else -> e.zip(a).forEachIndexed { i, (ee, ae) -> diff("$path[$i]", ee, ae, out, og, visited) }
            }

            null != e && null != a && isKotlinObject(e) && isKotlinObject(a) -> diffObjects(path, at, e, a, out, og, visited)
            else -> out.add("$at: expected ${show(e)} but was ${show(a)}")
        }
    }

    /** not an Asm value, a primitive value or a collection: an object whose properties are compared */
    private fun isKotlinObject(v: Any): Boolean = when (v) {
        is AsmValue, is String, is Number, is Boolean, is Char, is Enum<*>, is Collection<*>, is Map<*, *> -> false
        else -> true
    }

    private fun diffObjects(path: String, at: String, e: Any, a: Any, out: MutableList<String>, og: ObjectGraphAccessorMutator, visited: MutableSet<Pair<Any, Any>>) {
        if (visited.any { it.first === e && it.second === a }) return
        visited.add(Pair(e, a))
        val et = og.toTypedObject(e, StdLibDefault.AnyType)
        val ats = og.toTypedObject(a, StdLibDefault.AnyType)
        when {
            et.type.qualifiedTypeName != ats.type.qualifiedTypeName ->
                out.add("$at: expected a '${et.type.qualifiedTypeName.value}' but was a '${ats.type.qualifiedTypeName.value}'")

            et.type.qualifiedTypeName == StdLibDefault.AnyType.qualifiedTypeName -> out.add("$at: expected ${show(e)} but was ${show(a)}") // no type known
            else -> et.type.allResolvedProperty.filter { it.isStored && it.isReference.not() }.forEach { pd ->
                val pn = pd.name.value
                val p = if (path.isEmpty()) pn else "$path.$pn"
                diff(p, og.untyped(og.getProperty(et, pn)), og.untyped(og.getProperty(ats, pn)), out, og, visited)
            }
        }
    }

    private fun show(v: Any?): String = when {
        v is AsmPrimitive && v.value is String -> "'${v.value}'"
        v is AsmValue -> v.asString().trim()
        v is String -> "'$v'"
        else -> v.toString()
    }
}
