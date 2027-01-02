/*
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.agl.m2mTransform.processor.interpreter.PartnerAnswer
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AsmPrimitiveSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * R14, DP106a (David 1 January 2027): the partner search by identity (rule 11) for a type whose identity reads a lookup property that searches the
 * target is treated as DP97a with DP103a: a candidate from before the run at the place that already matches the whole template is the partner,
 * else the object is built (its key is computed at DP94a).
 */
class test_m2mTransform_partnerLookup {

    private companion object {
        val TYPES = """
            namespace drawing
              import std
              data Item {
                constructor(val label: String)
              }
              value Key(val context: String, val name: String) {
                drv item: Item? = lookup(context, name)
              }
              data Tag {
                constructor(val key: Key)
                var size: String?
              }
              data Plain {
                constructor(val key: Key)
              }
        """.trimIndent()

        val drawing by lazy {
            val res = TypesDomainSimple.fromString(SimpleName("Drawing"), SentenceContextAny(), TypesString(TYPES))
            assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
            res.asm!!
        }

        val refs by lazy {
            crossReferenceDomain("Drawing") {
                declarationsFor("drawing") {
                    identify("Tag", "key.item.label")
                    identify("Plain", "key.name")
                }
            }
        }

        fun graph(): ObjectGraphAccessorMutator = objectGraphSimpleAsm(drawing, refs, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())

        fun str(v: String) = AsmPrimitiveSimple.stdString(v)

        fun key(og: ObjectGraphAccessorMutator, context: String, name: String): TypedObject {
            val k = AsmStructureSimple(QualifiedName("drawing.Key"))
            k.setProperty(PropertyValueName("context"), str(context))
            k.setProperty(PropertyValueName("name"), str(name))
            return og.toTypedObject(k, StdLibDefault.AnyType)
        }

        fun withKey(og: ObjectGraphAccessorMutator, type: String, key: TypedObject): TypedObject {
            val t = AsmStructureSimple(QualifiedName("drawing.$type"))
            t.setProperty(PropertyValueName("key"), og.untyped(key))
            return og.toTypedObject(t, StdLibDefault.AnyType)
        }

        fun typeOf(og: ObjectGraphAccessorMutator, name: String) = og.typeFor(AsmStructureSimple(QualifiedName("drawing.$name")), StdLibDefault.AnyType)
    }

    // the identity reads a lookup: the one found by identity is not the partner unless it already matches the whole template
    @Test
    fun identity_reading_a_lookup_finds_only_a_full_match_from_before_the_run() {
        val og = graph()
        val existing = withKey(og, "Tag", key(og, "c", "a"))
        val partners = M2mTargetPartners(og, listOf(existing))
        val args = mapOf("key" to key(og, "c", "a"))
        val notMatching = partners.find(typeOf(og, "Tag"), args, null, null, emptyMap()) { false }
        assertEquals(PartnerAnswer.None(false), notMatching)
        val matching = partners.find(typeOf(og, "Tag"), args, null, null, emptyMap()) { true }
        assertIs<PartnerAnswer.Found>(matching)
        assertSame(og.untyped(existing), og.untyped(matching.partner))
    }

    // an identity that reads no lookup is compared as before: the object with the identity is the partner
    @Test
    fun identity_reading_no_lookup_is_compared() {
        val og = graph()
        val existing = withKey(og, "Plain", key(og, "c", "a"))
        val partners = M2mTargetPartners(og, listOf(existing))
        val found = partners.find(typeOf(og, "Plain"), mapOf("key" to key(og, "c", "a")), null, null, emptyMap()) { false }
        assertIs<PartnerAnswer.Found>(found)
        assertSame(og.untyped(existing), og.untyped(found.partner))
    }
}
