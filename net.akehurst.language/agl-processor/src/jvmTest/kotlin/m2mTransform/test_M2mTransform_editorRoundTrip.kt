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

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.expressions.processor.CustomFunctionBuilder
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.M2mTransformString
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The M2M ASM as both domain of one relational m2m (an editor model <-> M2mTransformDomain), as a downstream editor uses it:
 * specific rules map to editor objects, any other rule falls back to a raw text block in both directions
 * (two one-way mappings extending an abstract rule, functions registered by the user of the interpreter).
 * Objects of the M2M ASM are created through constructor parameter defaults (MA5).
 */
class test_M2mTransform_editorRoundTrip {

    companion object {
        val ED = TypesDomainSimple.fromString(
            SimpleName("Ed"), SentenceContextAny(), TypesString(
                """
                namespace ed
                  import std
                  data EdDoc { constructor(val namespace: String, val name: String) cmp val param: List<EdParam>  cmp val block: List<EdBlock> }
                  data EdParam { constructor(val name: String, val domain: String) }
                  data EdBlock { constructor(val text: String) }
                  data EdAbstract : EdBlock { constructor(val text: String, val name: String) }
                """.trimIndent()
            )
        ).asm!!
        val M2M = M2mTransform.typesDomain

        val m2mProc get() = Agl.registry.agl.m2mTransform.processor!!

        val TEXT = """
            namespace ex
            transform T(a: A, b: B) {
              abstract rule R1 { }
              relation Raw {
                domain a x: X { }
                domain b y: Y { }
              }
            }
        """.trimIndent()

        val RULES = """
            namespace test
            transform EditorToM2m(ed: Ed, m: M2mTransform) {
              top relation DocToDomain {
                domain ed d: EdDoc { namespace == nsn  name == n  param == ps  block == bs }
                domain m dom: M2mTransformDomain {
                  name == SimpleName { value == 'ParsedTransformUnit' }
                  namespace == [ mns: M2mTransformNamespace {
                    qualifiedName == QualifiedName { value == nsn }
                    definition == [ rs: M2mTransformRuleSet {
                      namespace == mns
                      name == SimpleName { value == n }
                      domainParameter == mps
                      rule == rules
                    } ]
                  } ]
                }
                where {
                  relate all ParamToParam { ed := ps  m := mps }
                  relate all BlockToRule(tr := rs) { ed := bs  m := rules }
                }
              }
              relation ParamToParam {
                domain ed p: EdParam { name == n  domain == dn }
                domain m mp: DomainParameter { name == DomainReference { value == n }  typesDomainName == SimpleName { value == dn } }
              }
              abstract rule BlockToRule(tr: M2mTransformRuleSet) {
                domain ed b: EdBlock
                domain m r: M2mTransformRule
              }
              mapping TextToRule(tr: M2mTransformRuleSet) : BlockToRule {
                domain ed b: EdBlock { text == t }
                domain m r: M2mTransformRule := parseRule(t, tr)
              }
              mapping RuleToText(tr: M2mTransformRuleSet) : BlockToRule {
                domain m r: M2mTransformRule { }
                domain ed b: EdBlock := EdBlock(text := ruleText(r)) {}
              }
              relation AbstractRule(tr: M2mTransformRuleSet) : TextToRule, RuleToText {
                domain ed b: EdAbstract { text == '' name == n }
                domain m r: M2mTransformAbstractRule { isTop == false  name == SimpleName { value == n } }
              }
            }
        """.trimIndent()

        class Lib : FunctionLib {
            val own = mutableMapOf<String, FunctionDefinitionFloating>()
            override val declaration: List<FunctionDefinitionFloating> get() = StdFunctionLib.declaration + own.values
            override fun findOwnedDeclarationOrNull(functionName: String) = own[functionName] ?: StdFunctionLib.findOwnedDeclarationOrNull(functionName)

            init {
                own["ruleText"] = CustomFunctionBuilder("ruleText").apply {
                    parameter("r", "M2mTransformRule")
                    returnType("String")
                    execution { a -> (a[0] as Formatable).asString().trim() }
                }.build()
                own["parseRule"] = CustomFunctionBuilder("parseRule").apply {
                    parameter("t", "String"); parameter("tr", "M2mTransformRuleSet")
                    returnType("M2mTransformRule")
                    execution { a ->
                        val tr = a[1] as net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
                        val params = tr.domainParameter.joinToString { "${it.name.value}: ${it.typesDomainName.value}" }
                        val text = "namespace ${tr.namespace.qualifiedName.value}\ntransform ${tr.name.value}($params) {\n${a[0]}\n}"
                        val res = m2mProc.process(text, Agl.options { semanticAnalysis { enabled(false) } })
                        res.asm!!.allTransformRuleSet.first().rule.first()
                    }
                }.build()
            }
        }
    }

    fun ogs(): Pair<ObjectGraphAccessorMutatorByReflection, ObjectGraphAccessorMutatorByReflection> {
        val lib = Lib()
        val ogEd = objectGraphSimpleAsm(ED, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault(), null, lib)
        val issM = IssueHolder(LanguageProcessorPhase.INTERPRET)
        val ogM = ObjectGraphAccessorMutatorByReflection(M2M, issM, LocationMapDefault(), ObjectMappingPolicy.reflection(M2M), lib)
        return Pair(ogEd, ogM)
    }

    fun transform(rules: String, src: Pair<String, Any>, towards: String, ogEd: ObjectGraphAccessorMutatorByReflection, ogM: ObjectGraphAccessorMutatorByReflection) = Agl.transform(
        M2mTransformString(rules),
        typeDomains = mapOf(DomainReference("ed") to ED, DomainReference("m") to M2M),
        accessorMutators = mapOf(ED.name to ogEd, M2M.name to ogM),
        domains = mapOf(DomainReference(src.first) to listOf((if (src.first == "ed") ogEd else ogM).toTypedObject(src.second, StdLibDefault.AnyType))),
        ruleArguments = emptyMap(),
        targetDomainReference = DomainReference(towards)
    )

    /**
     * load: parse the transform text, then enforce towards the editor model;
     * save: enforce the editor model towards a new M2M ASM, then print it (formatAsm); the printed text is that of the parsed transform
     */
    @Test
    fun load_then_save() {
        val parsed = m2mProc.process(TEXT, Agl.options { semanticAnalysis { enabled(false) } })
        assertTrue(parsed.allIssues.errors.isEmpty(), parsed.allIssues.toString())
        val m2mAsm: M2mTransformDomain = parsed.asm!!

        val (ogEd, ogM) = ogs()
        val load = transform(RULES, Pair("m", m2mAsm), "ed", ogEd, ogM)
        assertTrue(load.issues.errors.isEmpty(), load.issues.toString())
        val edDoc = load.targets.single().self as AsmStructure
        assertEquals(
            listOf("EdAbstract", "EdBlock"),
            (edDoc.getProperty(PropertyValueName("block")) as List<*>).map { (it as AsmStructure).typeName.value }
        )

        val (ogEd2, ogM2) = ogs()
        val save = transform(RULES, Pair("ed", edDoc), "m", ogEd2, ogM2)
        assertTrue(save.issues.errors.isEmpty(), save.issues.toString())
        assertTrue(ogM2.issues.errors.isEmpty(), ogM2.issues.toString())
        val saved = save.targets.single().self as M2mTransformDomain

        val expected = m2mProc.formatAsm(m2mAsm)
        val actual = m2mProc.formatAsm(saved)
        assertTrue(actual.issues.errors.isEmpty(), actual.issues.toString())
        assertEquals(expected.sentence, actual.sentence)
    }
}
