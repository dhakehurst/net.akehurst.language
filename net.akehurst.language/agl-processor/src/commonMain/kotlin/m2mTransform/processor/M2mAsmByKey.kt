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

import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.m2mTransform.api.*

/*
 * Views keyed by name or domain of the lists in the M2M ASM, for the analysers and the interpreter.
 * The ASM holds lists (names unique, checked by the semantic analyser); these are computed when asked, never stored,
 * so they cannot go stale when a list changes. For a duplicate key the last entry wins, as in the lists' find functions.
 */

internal val M2mTransformRuleSet.domainParameterByName: Map<DomainReference, SimpleName>
    get() = domainParameter.associate { Pair(it.name, it.typesDomainName) }

internal val M2mTransformTest.domainParameterByName: Map<DomainReference, SimpleName>
    get() = domainParameter.associate { Pair(it.name, it.typesDomainName) }

internal val M2mTransformRule.domainSignatureByDomain: Map<DomainReference, DomainSignature>
    get() = domainSignature.associateBy { it.domainRef }

internal val M2mTransformRule.domainRefs: List<DomainReference>
    get() = domainSignature.map { it.domainRef }

internal val M2mTransformPatternRule.domainTemplateByDomain: Map<DomainReference, PropertyTemplateRhs>
    get() = domainTemplate.associate { Pair(it.domainRef, it.rhs) }

/** each row of the table as the value for each domain */
internal val M2MTransformTable.rowValueByDomain: List<Map<DomainReference, Expression>>
    get() = row.map { r -> r.value.mapIndexedNotNull { i, v -> domainSignature.getOrNull(i)?.let { Pair(it.domainRef, v) } }.toMap() }

internal val RuleCall.ruleArgumentByName: Map<SimpleName, Expression>
    get() = ruleArgument.associate { Pair(it.name, it.expression) }

internal val RuleCall.domainArgumentByDomain: Map<DomainReference, Expression>
    get() = domainArgument.associate { Pair(it.domainRef, it.expression) }

internal val ObjectTemplate.propertyTemplateByName: Map<SimpleName, PropertyTemplate>
    get() = propertyTemplate.associateBy { it.propertyName }

internal val M2mTransformTestCase.domainByDomain: Map<DomainReference, Expression>
    get() = domain.associate { Pair(it.domainRef, it.expression) }
