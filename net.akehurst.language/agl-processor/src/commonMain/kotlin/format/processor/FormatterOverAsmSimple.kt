/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.format.processor

import net.akehurst.language.agl.processor.FormatResultDefault
import net.akehurst.language.api.processor.FormatResult
import net.akehurst.language.api.processor.Formatter
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.Asm
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.expressions.processor.asmSimple
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.types.api.TypesDomain

class FormatterOverAsmSimple(
    override val formatDomain: AglFormatDomain,
    val typesDomain: TypesDomain,
    val issues: IssueHolder,
    locationMap: LocationMap,
    /** how the objects are accessed; null for the default, AsmStructures only (D9) */
    mappingPolicy: ObjectMappingPolicy? = null
) : Formatter {

    private val _formatter = FormatterOverTypedObject(
        formatDomain,
        ObjectGraphAccessorMutatorByReflection(typesDomain, issues, locationMap, mappingPolicy ?: ObjectMappingPolicy.asmSimple(typesDomain, null, issues, locationMap))
    )

    // the object graph (with its issues and location map) is shared by all calls, so one format at a time
    private val _lock = ReentrantLockCommon()

    override  fun formatSelf(formatSetName: PossiblyQualifiedName, self: Any): FormatResult = _lock.withLock {
        val sb = StringBuilder()

        for (root in (self as Asm).root) {
            val str = _formatter.formatSelf(formatSetName,root).sentence
            sb.append(str)
        }

        FormatResultDefault(mapOf(FormatResultDefault.DEFAULT to sb.toString() ), IssueHolder(LanguageProcessorPhase.FORMAT))
    }

    override  fun format(formatSetName: PossiblyQualifiedName, evc: EvaluationContext): FormatResult {
        TODO("not implemented")
    }

}