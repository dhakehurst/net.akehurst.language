/**
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.base.processor

import net.akehurst.language.agl.processor.AglIssues
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.base.api.Domain
import net.akehurst.language.api.processor.ResolvedReference
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder


/**
 * The only semantic rule of the Base language is that a namespace holds at most one definition with a given name
 * (2_architecture/keyed-collections.md KL7); semantic analysis resolves no references.
 */
class BaseSemanticAnalyser() : SemanticAnalyser<Any, SentenceContext> {

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private val _resolvedReferences = mutableListOf<ResolvedReference>()

    override fun clear() {
        _issues.clear()
        _resolvedReferences.clear()
    }

    override fun analyse(sentenceIdentity: Any?, asm: Any, locationMap: LocationMap?, options: SemanticAnalysisOptions<SentenceContext>): SemanticAnalysisResult {
        (asm as? Domain<*, *>)?.reportDuplicateDefinitionName(_issues, locationMap, definition = AglIssues.AGL_042_DUPLICATE_DEFINITION)
        return SemanticAnalysisResultDefault(_resolvedReferences, _issues)
    }

}