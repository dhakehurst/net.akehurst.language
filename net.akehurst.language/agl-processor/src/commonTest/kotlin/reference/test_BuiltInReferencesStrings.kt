/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.processor

import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.reference.asm.CrossReferenceDomainDefault
import net.akehurst.language.style.processor.AglStyle
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The references strings of agl's own DSLs pass the same checks as a user's references file (e.g. REF-072: 'refers-to T' needs an identity or a
 * 'refer-to' line for T; David 1 January 2027) and give the same domain as their builders.
 */
class test_BuiltInReferencesStrings {

    private fun check(lang: LanguageObjectAbstract<*, *>) {
        val res = CrossReferenceDomainDefault.fromString(contextFromTypesDomain(lang.typesDomain), CrossReferenceString(lang.crossReferenceString))
        assertEquals(emptyList(), res.allIssues.errors.map { it.message }.distinct(), res.allIssues.toString())
        assertEquals(lang.crossReferenceDomain.asString(), res.asm!!.asString())
    }

    @Test
    fun style() = check(AglStyle)

    @Test
    fun crossReference() = check(AglCrossReference)
}
