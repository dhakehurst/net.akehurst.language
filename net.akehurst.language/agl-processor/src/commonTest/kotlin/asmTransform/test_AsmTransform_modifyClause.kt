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
package net.akehurst.language.asmTransform.processor

import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.kotlinx.utils.ResolutionState
import net.akehurst.language.base.api.key
import net.akehurst.language.asmTransform.api.ModifyObjectRule
import net.akehurst.language.grammar.api.GrammarRuleName
import kotlin.test.assertSame
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromGrammarAndTypesDomain
import net.akehurst.language.api.processor.AsmTransformString
import net.akehurst.language.api.processor.GrammarString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asmTransform.asm.AsmTransformDomainDefault
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Modify clauses (David 2026-12-11): `r: ... modify (target) { u: T -> p := e }` sets properties of objects made by nested rules,
 * after the rule's result (`$result`) is made, e.g. an owner deciding a property of its members.
 */
class test_AsmTransform_modifyClause {

    private companion object {
        val GRAMMAR = """
            namespace test
            grammar Test {
                skip leaf WS = "\s+" ;
                unit = members ;
                members = member* ;
                member = part | attr | port ;
                part = 'part' NAME '{' members '}' ;
                attr = 'attribute' NAME '{' members '}' ;
                port = REF? 'port' NAME ;
                leaf REF = 'ref' ;
                leaf NAME = "[a-z]+" ;
            }
        """.trimIndent()
        val TYPES = """
            namespace test.model
              import std
              data Unit {
                cmp var member: List<Element>
              }
              data Element {
                var name: String
                var isComposite: Boolean?
                cmp var member: List<Element>
                drv isReference: Boolean?
              }
              data Part : Element { }
              data Attr : Element { }
              data Port : Element { }
        """.trimIndent()

        fun transform(partClause: String, attrClause: String) = """
            namespace test
            asm-transform Test {
                import-types test.model
                unit: Unit() { member := child[0] }
                members: children as List<Element>
                member: child[0] as Element
                part: Part() { name := child[1]  isComposite := true  member := child[3] }
                    $partClause
                attr: Attr() { name := child[1]  isComposite := false  member := child[3] }
                    $attrClause
                port: Port() { name := child[2]  isComposite := when { child[0] != ${'$'}nothing -> false else -> ${'$'}nothing } }
            }
        """.trimIndent()

        val PART_CLAUSE = $$"modify ($result.member) { p: Port -> isComposite := when { p.isComposite == $nothing -> false else -> p.isComposite } }"
        val ATTR_CLAUSE = $$"modify ($result.member) { Element -> isComposite := false }"

        fun errors(partClause: String, attrClause: String = ATTR_CLAUSE): List<String> {
            val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
            val res = AsmTransformDomainDefault.fromString(
                contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
                AsmTransformString(transform(partClause, attrClause))
            )
            return res.allIssues.errors.map { it.message }
        }
    }

    @Test
    fun owner_sets_members__outer_owner_last() {
        val proc = Agl.processorFromStringSimple(
            GrammarString(GRAMMAR),
            typeStr = TypesString(TYPES),
            transformStr = AsmTransformString(transform(PART_CLAUSE, ATTR_CLAUSE))
        ).also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("part a { port x  ref port y  attribute b { part c { } } }")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val expected = """
            test.model.Unit() { member := List(test.model.Part() {
              name := 'a'
              isComposite := true
              member := List(
                test.model.Port() {
                  name := 'x'
                  isComposite := false
                },
                test.model.Port() {
                  name := 'y'
                  isComposite := false
                },
                test.model.Attr() {
                  name := 'b'
                  isComposite := false
                  member := List(test.model.Part() {
                    name := 'c'
                    isComposite := false
                    member := List()
                  })
                }
              )
            }) }
        """.trimIndent()
        assertEquals(expected, res.asm!!.asString().trim())
    }

    @Test
    fun modify_rule_names_the_object() {
        val trf = transform(PART_CLAUSE, ATTR_CLAUSE).replace("member: child[0] as Element", "member: { m: Element -> name := m.name + '!' }")
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES), transformStr = AsmTransformString(trf))
            .also { assertTrue(it.issues.errors.isEmpty(), it.issues.toString()) }.processor!!
        val res = proc.process("part a { port x }")
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val str = res.asm!!.asString()
        assertTrue(str.contains("name := 'a!'") && str.contains("name := 'x!'"), str)
    }

    @Test
    fun no_errors() {
        assertEquals(emptyList(), errors(PART_CLAUSE))
    }

    @Test
    fun unknown_type__error() {
        val errs = errors($$"modify ($result.member) { Foo -> isComposite := false }")
        assertTrue(errs.any { it.startsWith("Type 'Foo' not found (in a modify clause of the transformation rule for 'part')") }, errs.toString())
    }

    @Test
    fun target_can_never_be_the_type__error() {
        val errs = errors($$"modify ($result.member) { Unit -> member := $nothing }")
        assertTrue(errs.any { it.startsWith("The target of the modify clause gives 'test.model.Element', which can never be a 'test.model.Unit'") }, errs.toString())
    }

    @Test
    fun unknown_property__error() {
        val errs = errors($$"modify ($result.member) { Port -> colour := 'red' }")
        assertTrue(errs.any { it.startsWith("Type 'test.model.Port' has no property 'colour' (in a modify clause of the transformation rule for 'part')") }, errs.toString())
    }

    @Test
    fun value_does_not_conform__error() {
        val errs = errors($$"modify ($result.member) { Port -> isComposite := 'yes' }")
        assertTrue(errs.any { it.startsWith("The value of 'isComposite' has type 'std.String', which does not conform to the type 'std.Boolean?' of property 'Port.isComposite'") }, errs.toString())
    }

    @Test
    fun derived_property__error() {
        val errs = errors($$"modify ($result.member) { Port -> isReference := true }")
        assertTrue(errs.any { it.startsWith("Property 'Port.isReference' is derived, it cannot be set") }, errs.toString())
    }

    @Test
    fun asString_round_trip() {
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(
            contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
            AsmTransformString(transform(PART_CLAUSE, ATTR_CLAUSE))
        )
        val str = res.asm!!.asString()
        assertTrue(str.contains("modify (\$result.member) { p: Port ->"), str)
        val res2 = AsmTransformDomainDefault.fromString(
            contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain),
            AsmTransformString(str)
        )
        assertEquals(str, res2.asm!!.asString())
    }

    @Test
    fun references_to_grammar_rules_and_types__resolved() {
        // TP6 (a), TP7 (David 18 Dec 2026): a rule refers to its grammar rule, a modify rule/clause to its type, by the name as written
        val trf = transform(PART_CLAUSE, ATTR_CLAUSE).replace("member: child[0] as Element", "member: { m: Element -> name := m.name + '!' }")
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain), AsmTransformString(trf))
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        val rs = res.asm!!.allDefinitions.single()
        val grammar = proc.grammarDomain!!.allDefinitions.single()
        rs.rule.forEach { r ->
            assertSame(grammar.findAllGrammarRuleOrNull(r.grammarRule.key.asGrammarRuleName), r.grammarRule.resolved, "grammar rule of '${r.grammarRule.key.asGrammarRuleName.value}'")
        }
        val modifyRule = rs.findOwnedRuleForGrammarRuleOrNull(GrammarRuleName("member")) as ModifyObjectRule
        assertEquals("Element", modifyRule.typeDefinition.resolved?.name?.value)
        val clause = rs.findOwnedRuleForGrammarRuleOrNull(GrammarRuleName("part"))!!.modifyClauses.single()
        assertEquals("Port", clause.typeDefinition.resolved?.name?.value)
    }

    @Test
    fun unknown_grammar_rule__reference_failed() {
        val trf = transform(PART_CLAUSE, ATTR_CLAUSE).replace("member: child[0] as Element", "member: child[0] as Element\n    nosuchrule: child[0] as Element")
        val proc = Agl.processorFromStringSimple(GrammarString(GRAMMAR), typeStr = TypesString(TYPES)).processor!!
        val res = AsmTransformDomainDefault.fromString(contextFromGrammarAndTypesDomain(proc.grammarDomain!!, proc.baseTypesDomain), AsmTransformString(trf))
        assertTrue(res.allIssues.errors.any { it.message.contains("has no rule 'nosuchrule'") }, res.allIssues.toString())
        val r = res.asm!!.allDefinitions.single().findOwnedRuleForGrammarRuleOrNull(GrammarRuleName("nosuchrule"))!!
        assertEquals(null, r.grammarRule.resolved)
        assertEquals(ResolutionState.FAILED, r.grammarRule.resolution)
    }
}
