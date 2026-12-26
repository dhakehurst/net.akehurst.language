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

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.agl.semanticAnalyser.laterDuplicateList
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2MTransformRelation
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.api.M2mTransformTestCase
import net.akehurst.language.m2mTransform.api.M2mTransformTestExpectHolds
import net.akehurst.language.m2mTransform.api.M2mTransformTestExpectTarget
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.m2mTransformTest.api.M2mTransformTestDefinition
import net.akehurst.language.m2mTransformTest.api.M2mTransformTestDomain
import net.akehurst.language.m2mTransform.processor.M2mTypeNames
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.types.asm.StdLibDefault

/**
 * a sentence context holding the transforms of [m2m], for the semantic analysis of transform tests
 */
fun contextFromM2mTransformDomain(m2m: M2mTransformDomain): SentenceContext = SentenceContextAny().also { ctx ->
    m2m.allTransformRuleSet.forEach { rs ->
        ctx.addToScope(null, rs.qualifiedName.parts.map { it.value }, M2mTransformTest.transformRuleSetItemTypeName, null, rs)
    }
}

/**
 * the transform under test of [test]: a qualified name as it is; a simple name in the namespace of the test, then in each imported
 * namespace (first import first)
 */
internal fun findTransformUnderTest(sentenceContext: SentenceContext, test: M2mTransformTestDefinition): M2mTransformRuleSet? {
    val pqn = test.transform.reference.asPossiblyQualifiedName
    val candidates = when (pqn) {
        is QualifiedName -> listOf(pqn)
        is SimpleName -> listOf(test.namespace.qualifiedName.append(pqn)) + test.namespace.import.map { QualifiedName(it.value).append(pqn) }
    }
    return candidates.firstNotNullOfOrNull { qn ->
        sentenceContext.findItemListByQualifiedName(qn.parts.map { it.value }) { it == M2mTransformTest.transformRuleSetItemTypeName }
            .firstNotNullOfOrNull { it.item as? M2mTransformRuleSet }
    }
}

/**
 * resolves the transform under test of each transform-test, and checks that each domain of a test-case is a domain of that transform
 */
class M2mTransformTestSemanticAnalyser : SemanticAnalyser<M2mTransformTestDomain, SentenceContext> {

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private var _locationMap: LocationMap = LocationMapDefault()

    override fun clear() {
        _issues.clear()
    }

    override fun analyse(
        sentenceIdentity: Any?,
        asm: M2mTransformTestDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        _locationMap = locationMap ?: LocationMapDefault()
        val sentenceContext = options.sentenceContext
        when (sentenceContext) {
            null -> _issues.warn(null, M2mTransformTestIssues.MTT_001_NO_CONTEXT, "No sentence context provided.")
            else -> asm.allTransformTest.forEach { test ->
                val transform = findTransformUnderTest(sentenceContext, test)
                when (transform) {
                    null -> _issues.error(_locationMap[test], M2mTransformTestIssues.MTT_002_TRANSFORM_NOT_FOUND, "Transform '${test.transform.reference.asString(".")}' not found for transform-test '${test.name.value}'.")
                    else -> {
                        test.transform.resolved = transform
                        checkTestCases(test, transform)
                    }
                }
            }
        }
        asm.reportDuplicateDefinitionName(_issues, locationMap, "transform-test", M2mTransformTestIssues.MTT_015_DUPLICATE_TRANSFORM_TEST)
        checkUniqueNames(asm)
        return SemanticAnalysisResultDefault(emptyList(), _issues)
    }

    /** names in the keyed lists of a transform-test are unique (2_architecture/keyed-collections.md KL7) */
    private fun checkUniqueNames(asm: M2mTransformTestDomain) {
        asm.allTransformTest.forEach { test ->
            test.testCase.laterDuplicateList { it.name }.forEach { tc ->
                _issues.error(_locationMap[tc] ?: _locationMap[test], M2mTransformTestIssues.MTT_003_DUPLICATE_TEST_CASE, "transform-test '${test.name.value}' already contains a test-case named '${tc.name.value}'.")
            }
            test.testCase.forEach { tc ->
                tc.domain.laterDuplicateList { it.domainRef }.map { it.domainRef }.distinct().forEach { dr ->
                    _issues.error(_locationMap[tc], M2mTransformTestIssues.MTT_004_DUPLICATE_DOMAIN, "test-case '${tc.name.value}' gives domain '${dr.value}' more than once.")
                }
            }
        }
    }

    private fun checkTestCases(test: M2mTransformTestDefinition, transform: M2mTransformRuleSet) {
        test.testCase.forEach { tc ->
            tc.domain.map { it.domainRef }.forEach { dr ->
                if ((null == transform.findOwnedDomainParameterOrNull(dr))) {
                    _issues.error(
                        _locationMap[tc], M2mTransformTestIssues.MTT_005_NOT_A_DOMAIN,
                        "In test-case '${tc.name.value}' of transform-test '${test.name.value}', '${dr.value}' is not a domain of transform '${transform.qualifiedName.value}'."
                    )
                }
            }
            checkExpectations(test, transform, tc)
            checkTypeNames(test, transform, tc)
        }
    }

    /**
     * the type names in the objects of a test case mean what they would mean in the transform under test (David 26 Dec 2026):
     * through its 'import-types', the types of the object's domain first (see M2mTypeNames); more than one candidate is an ERROR (MTT-016)
     */
    private fun checkTypeNames(test: M2mTransformTestDefinition, transform: M2mTransformRuleSet, tc: M2mTransformTestCase) {
        val names = M2mTypeNames(transform)
        val reported = mutableSetOf<String>()
        fun check(dr: DomainReference, expression: Expression, location: Any) {
            val first = transform.domainParameterResolved[dr] ?: return
            val domains = (listOf(first) + transform.domainParameterResolved.values).distinct()
            val ns = first.namespace.firstOrNull { it.qualifiedName != StdLibDefault.qualifiedName } ?: first.namespace.firstOrNull() ?: return
            // only the type names are checked here, the other typing issues are not reported
            val resolver = ExpressionTypeResolver(
                first, ns, IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS), checkCreatedObjectProperties = false, unknownFunctionIsError = false,
                typeLookup = { pqn ->
                    val candidates = names.candidates(pqn, domains)
                    if (candidates.size > 1 && reported.add(pqn.value)) {
                        _issues.error(
                            _locationMap[location], M2mTransformTestIssues.MTT_016_AMBIGUOUS_TYPE_NAME,
                            "In test-case '${tc.name.value}' of transform-test '${test.name.value}', the type name '${pqn.value}' is ambiguous, it could be any of ${candidates.joinToString { "'${it.qualifiedName.value}'" }}"
                        )
                    }
                    candidates.firstOrNull()
                }
            )
            resolver.typeFor(expression, StdLibDefault.AnyType, null)
        }
        tc.domain.forEach { check(it.domainRef, it.expression, tc) }
        tc.expectation.filterIsInstance<M2mTransformTestExpectTarget>().forEach { check(it.domain, it.expression, it) }
    }

    private fun checkExpectations(test: M2mTransformTestDefinition, transform: M2mTransformRuleSet, tc: M2mTransformTestCase) {
        val inTc = "In test-case '${tc.name.value}' of transform-test '${test.name.value}'"
        val targetDomains = mutableSetOf<DomainReference>()
        tc.expectation.forEach { ex ->
            when (ex) {
                is M2mTransformTestExpectHolds -> {
                    ex.relation?.let { rn ->
                        val rule = transform.findAllRuleOrNull(rn)
                        when {
                            null == rule -> _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_006_RELATION_NOT_FOUND, "$inTc, transform '${transform.qualifiedName.value}' has no relation named '${rn.value}'.")
                            rule !is M2MTransformRelation -> _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_007_NOT_A_RELATION, "$inTc, rule '${rn.value}' of transform '${transform.qualifiedName.value}' is not a relation.")
                            rule.isTop.not() -> _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_008_NOT_A_TOP_RELATION, "$inTc, relation '${rn.value}' of transform '${transform.qualifiedName.value}' is not a top relation.")
                            else -> Unit
                        }
                    }
                    ex.direction?.let { dr ->
                        if ((null == transform.findOwnedDomainParameterOrNull(dr))) {
                            _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_009_DIRECTION_NOT_A_DOMAIN, "$inTc, direction '${dr.value}' is not a domain of transform '${transform.qualifiedName.value}'.")
                        }
                    }
                }

                is M2mTransformTestExpectTarget -> {
                    val dr = ex.domain
                    when {
                        (null == transform.findOwnedDomainParameterOrNull(dr)) ->
                            _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_010_TARGET_NOT_A_DOMAIN, "$inTc, target '${dr.value}' is not a domain of transform '${transform.qualifiedName.value}'.")

                        null != tc.findOwnedDomainOrNull(dr) ->
                            _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_011_GIVEN_AND_TARGET, "$inTc, domain '${dr.value}' is given and also expected as target.")

                        targetDomains.add(dr).not() ->
                            _issues.error(_locationMap[ex], M2mTransformTestIssues.MTT_012_DUPLICATE_TARGET, "$inTc, target '${dr.value}' is expected more than once.")
                    }
                }
            }
        }
        val hasHolds = tc.expectation.any { it is M2mTransformTestExpectHolds }
        if (hasHolds && targetDomains.isNotEmpty()) {
            _issues.error(_locationMap[tc], M2mTransformTestIssues.MTT_013_TARGET_WITH_HOLDS, "$inTc, 'expect target' cannot be combined with 'expect holds' or 'expect not holds'.")
        }
        if (tc.domain.size + targetDomains.size < 2) {
            _issues.error(_locationMap[tc], M2mTransformTestIssues.MTT_014_TOO_FEW_DOMAINS, "$inTc, at least two domains must be given (or one domain and an 'expect target').")
        }
    }
}
