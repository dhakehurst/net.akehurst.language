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

package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
import net.akehurst.language.agl.semanticAnalyser.contextFromTypesDomain
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.format.asm.FormatDomainDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.CompletionProvider
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.m2mTransform.api.CollectionCombinationKind
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.asm.ArgumentAssignmentDefault
import net.akehurst.language.m2mTransform.asm.CollectionTemplateDefault
import net.akehurst.language.m2mTransform.asm.CollectionTemplateGapDefault
import net.akehurst.language.m2mTransform.asm.CollectionPartCombinationDefault
import net.akehurst.language.m2mTransform.asm.CollectionPartElementDefault
import net.akehurst.language.m2mTransform.asm.CollectionPartSegmentDefault
import net.akehurst.language.m2mTransform.asm.DomainAssignmentDefault
import net.akehurst.language.m2mTransform.asm.DomainParameterDefault
import net.akehurst.language.m2mTransform.asm.DomainSignatureDefault
import net.akehurst.language.m2mTransform.asm.DomainTemplateDefault
import net.akehurst.language.m2mTransform.asm.M2MTransformAbstractRuleDefault
import net.akehurst.language.m2mTransform.asm.M2MTransformMappingDefault
import net.akehurst.language.m2mTransform.asm.M2MTransformRelationDefault
import net.akehurst.language.m2mTransform.asm.M2MTransformTableDefault
import net.akehurst.language.m2mTransform.asm.M2MTransformTestDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformDomainDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformNamespaceDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformRuleSetDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformTestCaseDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformTestExpectHoldsDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformTestExpectTargetDefault
import net.akehurst.language.m2mTransform.asm.ObjectTemplateDefault
import net.akehurst.language.m2mTransform.asm.PropertyTemplateDefault
import net.akehurst.language.m2mTransform.asm.PropertyTemplateExpressionDefault
import net.akehurst.language.m2mTransform.asm.RuleWhenMappingHoldsDefault
import net.akehurst.language.m2mTransform.asm.RuleWhenMappingHoldsForAllDefault
import net.akehurst.language.m2mTransform.asm.RuleWhenRelationHoldsDefault
import net.akehurst.language.m2mTransform.asm.RuleWhenRelationHoldsForAllDefault
import net.akehurst.language.m2mTransform.asm.RuleWhereCallMappingDefault
import net.akehurst.language.m2mTransform.asm.RuleWhereCallMappingForAllDefault
import net.akehurst.language.m2mTransform.asm.RuleWhereCallRelationDefault
import net.akehurst.language.m2mTransform.asm.RuleWhereCallRelationForAllDefault
import net.akehurst.language.m2mTransform.asm.CallBoundsDefault
import net.akehurst.language.m2mTransform.asm.TableRowDefault
import net.akehurst.language.m2mTransform.asm.VariableDefinitionDefault
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.builder.typesDomain

object M2mTransform : LanguageObjectAbstract<M2mTransformDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "M2mTransform"
    const val EXPRESSIONS_NAME = "M2mExpressions"

    /**
     * type name under which an M2mTransformRuleSet is put in a sentence context: a transform of the text may extend it (a library transform, MT20),
     * and a transform test may test it
     */
    val transformRuleSetItemTypeName = QualifiedName("net.akehurst.language.m2mTransform.api.M2mTransformRuleSet")

    /**
     * EP80 (David 24 Dec 2026): type name under which a FunctionLib is put in a sentence context (any name): the functions, other than the std ones,
     * that the expressions of a transform call, so that the calls are typed statically. The same functions are given to the interpreter's object graphs.
     */
    val functionLibItemTypeName = QualifiedName("net.akehurst.language.objectgraph.api.FunctionLib")

    /**
     * IV1 (David 24 Dec 2026): a semantic analysis option (`option(OPTIONS_KEY_ENFORCE_DIRECTIONS, true)`), default false:
     * a WARNING for each relation and each of its domains that it cannot be enforced (transformed) towards, see [M2mEnforceDirection].
     * Off by default because such a relation is fine for checking; a transform towards that domain always reports an ERROR.
     */
    const val OPTIONS_KEY_ENFORCE_DIRECTIONS = "${NAMESPACE_NAME}.${NAME}.enforce.directions"
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) }

    // must give the same grammar as grammarDomain, which is the one used (test_M2mTransformGrammarString)
    override val grammarString: String = """
namespace $NAMESPACE_NAME

// item 11 (David 28 Dec 2026): 'related'/'mapped' calls are expressions, so 'and', 'or', 'not' and parentheses combine them
// with other Boolean expressions in a 'when' (outside a 'when' a call is a semantic ERROR, M2M-054)
grammar $EXPRESSIONS_NAME : Expressions {
  override expression +=| whenCall ;
  whenCall = relationHoldsForAll | relationHolds | mappingHoldsForAll | mappingHolds ;
  relationHolds = 'related' ruleCall ;
  relationHoldsForAll = 'related' 'all' ruleCall ;
  mappingHolds = 'mapped' ruleCall ;
  mappingHoldsForAll = 'mapped' 'all' ruleCall ;
  ruleCall = ruleName arguments? '{' argAssignment+ '}' ;
  arguments = '(' [argAssignment / ',']+ ')' ;
  argAssignment = variableName ':=' expression ;
  leaf ruleName = IDENTIFIER ;
  leaf variableName = IDENTIFIER ;
}

grammar $NAME : Base {
  override namespace = 'namespace' possiblyQualifiedName option* import* transform* ;
  transform = 'transform' IDENTIFIER '(' domainParams ')' extends? '{' option* typeImport* transformRule* '}' ;
  domainParams = [parameterDefinition / ','] 2+ ;
  parameterDefinition = IDENTIFIER ':' DOMAIN_NAME ;
  leaf DOMAIN_NAME = IDENTIFIER ;
  extends = ':' [possiblyQualifiedName / ',']+ ;
  typeImport = 'import-types' possiblyQualifiedName ;
  transformRule = abstractRule | relationRule | mappingRule | tableRule ;
  abstractRule = 'override'? 'abstract' 'top'? 'rule' ruleName ruleParameters? extends? '{' domainSignature* '}' ;
  relationRule = 'override'? 'top'? 'relation' ruleName ruleParameters? extends? '{' pivot* domainTemplate 2+ when? where? '}' ;
  mappingRule = 'override'? 'top'? 'mapping' ruleName ruleParameters? extends? '{' domainTemplate+ domainAssignment when? where? '}' ;
  tableRule = 'override'? 'top'? 'table' ruleName ruleParameters? extends? '{' unnamedDomainSignature 2+ values+ when? where? '}' ;
  ruleParameters = '(' [variableDefinition / ',']+ ')' ;
  pivot = 'pivot' variableDefinition ;
  domainPrimitive = 'primitive' 'domain' variableDefinition ;
  domainSignature = 'domain' domainReference variableDefinition ;
  unnamedDomainSignature = 'domain' domainReference ':' typeReference ;
  domainTemplate = domainSignature domainTemplateRhs ;
  domainTemplateRhs = domainPrimitiveRhs | domainObjectRhs ;
  domainPrimitiveRhs = '==' expression ;
  domainObjectRhs = propertyTemplateBlock ;
  domainAssignment = domainSignature ':=' expression ;
  variableDefinition = variableName ':' typeReference ;
  values = 'values' [expression / 'to'] 2+ ;
  typeReference = $EXPRESSIONS_NAME::typeReference ;
  expression = $EXPRESSIONS_NAME::expression ;
  when = 'when' '{' expression '}' ;
  where = 'where' '{' whereExpression+ '}' ;
  whereExpression = callRelationForAll | callRelation | callMappingForAll | callMapping ;
  callRelation = 'relate' ruleCall ;
  callRelationForAll = 'relate' callMultiplicity ruleCall ;
  callMapping = 'map' ruleCall ;
  callMappingForAll = 'map' callMultiplicity ruleCall ;
  // R3d (David 28 Dec 2026): 'all' (0..*), 'all[min..max]', 'opt' (= all[0..1])
  callMultiplicity = callAll | 'opt' ;
  callAll = 'all' callBounds? ;
  callBounds = '[' INTEGER '..' callUpperBound ']' ;
  callUpperBound = INTEGER | '*' ;
  ruleCall = $EXPRESSIONS_NAME::ruleCall ;
  propertyTemplateRhs = objectTemplate | collectionTemplate | expression ;
  objectTemplate = ( variableName ':' )? typeReference propertyTemplateBlock ;
  propertyTemplateBlock = '{' propertyTemplate* '}' ;
  propertyTemplate = '&'? propertyReference '==' propertyTemplateRhs ; //TODO: support navigations on lhs
  // RL2-RL9 (David 26 Dec 2026): parts combined by ',' (concatenation), '&' (partition/interleave), '|' (union),
  // precedence ',' over '&' over '|', parentheses allowed; a ',' next to a gap may be left out
  collectionTemplate = ( variableName ':' )? '[' collectionUnion? ']' ;
  collectionUnion = [collectionInterleave / '|']+ ;
  collectionInterleave = [collectionSequence / '&']+ ;
  collectionSequence = collectionGapRun | collectionMemberSequence ;
  collectionMemberSequence = collectionGapRun? collectionElementRun collectionNextRun* collectionGapRun? ;
  collectionNextRun = collectionGapRun collectionElementRun ;
  collectionGapRun = ','? [collectionGap / ',']+ ','? ;
  collectionElementRun = [collectionElement / ',']+ ;
  collectionElement = propertyTemplateRhs | collectionGroup ;
  collectionGroup = '(' collectionUnion ')' ;
  collectionGap = ( variableName ':' )? '...' ;
  leaf domainReference = IDENTIFIER ;
  leaf ruleName = IDENTIFIER ;
  leaf propertyReference = IDENTIFIER ;
  leaf variableName = IDENTIFIER ;
  testUnit = option* import* testNamespace* ;
  testNamespace = 'namespace' possiblyQualifiedName option* import* transformTest* ;
  transformTest = 'transform-test' IDENTIFIER '(' domainParams ')' '{' testCase* '}' ;
  testCase = 'test-case' IDENTIFIER '{' testDomain 2+ '}' ;
  testDomain = 'domain' IDENTIFIER ':=' expression ;
}
    """


    override val typesString: String = """
        namespace net.akehurst.language.m2mTransform.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.expressions.api
          data ArgumentAssignment {
            constructor(val str name: SimpleName, cmp val str expression: Expression)
          }
          enum CollectionCombinationKind { CONCATENATION, INTERLEAVE, UNION }
          interface CollectionPart {

          }
          data CollectionPartCombination : CollectionPart {
            constructor(val str kind: CollectionCombinationKind, cmp val str part: List<CollectionPart>)
          }
          data CollectionPartElement : CollectionPart {
            constructor(ref val str element: PropertyTemplateRhs)
          }
          data CollectionPartSegment : CollectionPart {
            constructor(ref val str segment: CollectionTemplateGap)
          }
          data CollectionTemplate : PropertyTemplateRhs {
            constructor(cmp val str elements: List<PropertyTemplateRhs>, cmp val str gaps: List<CollectionTemplateGap?>, cmp val str combination: CollectionPartCombination? = ${'$'}nothing)
            constructor(part: CollectionPartCombination)
            drv isSubset: Boolean
            drv part: CollectionPartCombination
          }
          data CollectionTemplateGap {
            constructor(val str name: SimpleName?)
            ref var str guide: RuleCall?
            var str guideDomain: DomainReference?
          }
          data DomainAssignment {
            constructor(val str domainRef: DomainReference, cmp val str expression: Expression)
          }
          data DomainParameter {
            constructor(val str name: DomainReference, val str typesDomainName: SimpleName)
          }
          data DomainSignature {
            constructor(val str domainRef: DomainReference, cmp val str variable: VariableDefinition)
          }
          data DomainTemplate {
            constructor(val str domainRef: DomainReference, cmp val str rhs: PropertyTemplateRhs)
          }
          data M2MTransformMapping : M2mTransformPatternRule {
            constructor(val str isTop: Boolean, val str name: SimpleName)
            cmp var str domainAssignment: List<DomainAssignment>
          }
          data M2MTransformRelation : M2mTransformPatternRule {
            constructor(val str isTop: Boolean, val str name: SimpleName)
          }
          data M2MTransformTable : M2mTransformRule {
            constructor(val str isTop: Boolean, val str name: SimpleName)
            cmp var str row: List<TableRow>
          }
          data M2mTransformAbstractRule : M2mTransformRule {
            constructor(val str isTop: Boolean, val str name: SimpleName)
          }
          data M2mTransformDomain : Domain<M2mTransformNamespace, M2mTransformRuleSet> {
            constructor(val str name: SimpleName, options: OptionHolder = OptionHolder() { }, namespace: List<M2mTransformNamespace> = List())
            drv allTransformRuleSet: List<M2mTransformRuleSet>
            drv allTransformTest: List<M2mTransformTest>
          }
          data M2mTransformNamespace : Namespace<M2mTransformRuleSet> {
            constructor(val str qualifiedName: QualifiedName, options: OptionHolder = OptionHolder() { }, import: List<Import> = List())
            drv testDefinition: List<M2mTransformTest>
          }
          data M2mTransformRuleSet : M2MTransformDefinition {
            constructor(ref val str namespace: M2mTransformNamespace, val str name: SimpleName, cmp val str domainParameter: List<DomainParameter>, argExtends: List<DefinitionReference<M2mTransformRuleSet>> = List(), cmp val str options: OptionHolder = OptionHolder() { })
            cmp var str extends: List<DefinitionReference<M2mTransformRuleSet>>
            var str importTypes: List<Import>
            cmp var str rule: List<M2mTransformRule>
            drv topRule: List<M2mTransformRule>
            drv allRule: List<M2mTransformRule>
          }
          data M2mTransformTest {
            constructor(ref val str namespace: M2mTransformNamespace, val str name: SimpleName, cmp val str domainParameter: List<DomainParameter>, cmp val str options: OptionHolder = OptionHolder() { })
            drv qualifiedName: QualifiedName
            cmp var str testCase: List<M2mTransformTestCase>
          }
          data M2mTransformTestCase {
            constructor(val str name: SimpleName)
            cmp var str domain: List<DomainAssignment>
            cmp var str expectation: List<M2mTransformTestExpectation>
          }
          data M2mTransformTestExpectHolds : M2mTransformTestExpectation {
            constructor(val str holds: Boolean, val str relation: SimpleName?, val str direction: DomainReference?)
          }
          data M2mTransformTestExpectTarget : M2mTransformTestExpectation {
            constructor(val str domain: DomainReference, cmp val str expression: Expression)
          }
          data ObjectTemplate : PropertyTemplateRhs {
            constructor(cmp val str typeRef: TypeReference, cmp val str propertyTemplate: List<PropertyTemplate>)
          }
          data PropertyTemplate {
            constructor(val str propertyName: SimpleName, cmp val str rhs: PropertyTemplateRhs, val str isReference: Boolean)
          }
          data PropertyTemplateExpression : PropertyTemplateRhs {
            constructor(cmp val str expression: Expression)
          }
          data RuleWhenMappingHolds : RuleWhen {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhenMappingHoldsForAll : RuleWhen {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhenRelationHolds : RuleWhen {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhenRelationHoldsForAll : RuleWhen {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallMapping : RuleWhere {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallMappingForAll : RuleWhereForAll {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>, bounds: CallBounds)
          }
          data RuleWhereCallRelation : RuleWhere {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallRelationForAll : RuleWhereForAll {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>, bounds: CallBounds)
          }
          data CallBounds {
            constructor(val str min: Integer, val str max: Integer?, val str isOpt: Boolean)
          }
          data TableRow {
            constructor(cmp val str value: List<Expression>)
          }
          data VariableDefinition {
            constructor(val str name: SimpleName, cmp val str typeRef: TypeReference)
          }
          interface M2MTransformDefinition : Definition<M2mTransformRuleSet> {

          }
          interface M2mTransformPatternRule : M2mTransformRule {
            cmp var str pivot:List<VariableDefinition>
            cmp var str domainTemplate:List<DomainTemplate>
            cmp var str when_:Expression?
            cmp var str where:List<RuleWhere>
          }
          interface M2mTransformRule {
            val str isTop:Boolean
            var str isOverride:Boolean
            val str name:SimpleName
            cmp var str parameters:List<VariableDefinition>
            ref var str extends:List<M2mTransformRule>
            cmp var str domainSignature:List<DomainSignature>
          }
          interface M2mTransformTestExpectation {

          }
          interface PropertyTemplateRhs {
            var str identifier:SimpleName?
          }
          interface RuleCall {
            val str ruleName:SimpleName
            cmp val str ruleArgument:List<ArgumentAssignment>
            cmp val str domainArgument:List<DomainAssignment>
            ref var str resolved:M2mTransformRule?
          }
          interface RuleWhen : Expression, RuleCall {

          }
          interface RuleWhere : RuleCall {

          }
          interface RuleWhereForAll : RuleWhere {

          }
          value DomainReference ( val str value:String )
    """.trimIndent()

    override val kompositeString: String = """
        namespace net.akehurst.language.m2mTransform.api
            interface ArgumentAssignment {
                cmp name
                cmp expression
            }
            interface CollectionPartCombination {
                cmp part
            }
            interface CollectionTemplate {
                cmp elements
                cmp gaps
                cmp combination
            }
            interface CollectionTemplateGap {
                cmp name
            }
            interface DomainAssignment {
                cmp domainRef
                cmp expression
            }
            interface DomainParameter {
                cmp name
            }
            interface DomainSignature {
                cmp domainRef
                cmp variable
            }
            interface DomainTemplate {
                cmp domainRef
                cmp rhs
            }
            interface M2MTransformMapping {
                cmp domainAssignment
            }
            interface M2MTransformTable {
                cmp row
            }
            interface M2mTransformPatternRule {
                cmp pivot
                cmp domainTemplate
                cmp when_
                cmp where
            }
            interface M2mTransformRule {
                cmp name
                cmp parameters
                cmp domainSignature
            }
            interface M2mTransformRuleSet {
                cmp domainParameter
                cmp extends
                cmp importTypes
                cmp rule
            }
            interface M2mTransformTest {
                cmp name
                cmp options
                cmp domainParameter
                cmp testCase
            }
            interface M2mTransformTestCase {
                cmp name
                cmp domain
                cmp expectation
            }
            interface M2mTransformTestExpectTarget {
                cmp expression
            }
            interface ObjectTemplate {
                cmp typeRef
                cmp propertyTemplate
            }
            interface PropertyTemplate {
                cmp propertyName
                cmp rhs
            }
            interface PropertyTemplateExpression {
                cmp expression
            }
            interface PropertyTemplateRhs {
                cmp identifier
            }
            interface RuleCall {
                cmp ruleName
                cmp ruleArgument
                cmp domainArgument
            }
            interface TableRow {
                cmp value
            }
            interface VariableDefinition {
                cmp name
                cmp typeRef
            }
        namespace net.akehurst.language.m2mTransform.asm
            class ArgumentAssignmentDefault {
                cmp name
            }
            class CollectionTemplateDefault {
                cmp elements
                cmp identifier
                cmp combination
            }
            class CollectionTemplateGapDefault {
                cmp name
            }
            class DomainAssignmentDefault {
                cmp domainRef
            }
            class DomainParameterDefault {
                cmp name
            }
            class DomainSignatureDefault {
                cmp domainRef
            }
            class DomainTemplateDefault {
                cmp domainRef
            }
            class M2MTransformAbstractRuleDefault {
                cmp name
            }
            class M2MTransformMappingDefault {
                cmp name
                cmp pivot
                cmp domainTemplate
                cmp domainAssignment
                cmp when_
                cmp where
            }
            class M2MTransformRelationDefault {
                cmp name
                cmp pivot
                cmp domainTemplate
                cmp when_
                cmp where
            }
            class M2MTransformTableDefault {
                cmp name
                cmp row
            }
            class M2MTransformTestDefault {
                cmp name
                cmp testCase
            }
            class M2mTransformDomainDefault {
                cmp name
            }
            class M2mTransformNamespaceDefault {
                cmp qualifiedName
            }
            class M2mTransformRuleAbstract {
                cmp parameters
                cmp domainSignature
            }
            class M2mTransformRuleSetDefault {
                cmp name
                cmp extends
                cmp importTypes
                cmp rule
            }
            class M2mTransformTestCaseDefault {
                cmp name
                cmp domain
                cmp expectation
            }
            class M2mTransformTestExpectTargetDefault {
                cmp expression
            }
            class ObjectTemplateDefault {
                cmp typeRef
                cmp identifier
            }
            class PropertyTemplateDefault {
                cmp propertyName
            }
            class PropertyTemplateExpressionDefault {
                cmp expression
                cmp identifier
            }
            class RuleCallAbstract {
                cmp ruleName
            }
            class TableRowDefault {
                cmp value
            }
            class VariableDefinitionDefault {
                cmp name
            }
    """.trimIndent()

    override val asmTransformString: String = """
        namespace $NAMESPACE_NAME

    """.trimIndent()

    override val crossReferenceString = """
        namespace $NAMESPACE_NAME

    """.trimIndent()

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} : ${AglBase.NAME} { }
      """

    override val formatString: String = $$"""
        namespace net.akehurst.language
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.expressions.api
          import net.akehurst.language.m2mTransform.api
          format M2mTransform {
            M2mTransformDomain -> "$[options.ownOptions sep '' via M2mOption]$[namespace sep $EOL]"
            M2mTransformNamespace -> "
              namespace ${qualifiedName.value}
                $[options.ownOptions sep '' via M2mOption]$[import sep '' via M2mImport]$[definition sep $EOL]${when { testDefinition.isEmpty -> '' else -> "${$self via M2mTests}" }}
            "
            M2mTransformRuleSet -> "
              transform ${name.value}($[domainParameter sep ', '])${when { extends.isEmpty -> '' else -> ' : ' }}$[extends.map({ r -> r.reference.part.separatedBy('.').join }) sep ', '] {
                $[options.ownOptions sep '' via M2mOption]$[importTypes sep '' via M2mImportTypes]$[rule sep $EOL]
              }
            "
            DomainParameter -> "${name.value}: ${typesDomainName.value}"
            M2mTransformAbstractRule -> "
              ${$self via M2mRuleHead}abstract ${when { isTop -> 'top ' else -> '' }}rule ${name.value}${$self via M2mRuleTail} {
                $[domainSignature sep $EOL]
              }
            "
            M2MTransformRelation -> "
              ${$self via M2mRuleHead}${when { isTop -> 'top ' else -> '' }}relation ${name.value}${$self via M2mRuleTail} {
                $[pivot sep '' via M2mPivot]$[domainTemplate.map({ dt -> Pair(dt, domainSignature.filter({ s -> s.domainRef == dt.domainRef }).first) }) sep $EOL via M2mDomainTemplate]${$self via M2mWhenWhere}
              }
            "
            M2MTransformMapping -> "
              ${$self via M2mRuleHead}${when { isTop -> 'top ' else -> '' }}mapping ${name.value}${$self via M2mRuleTail} {
                $[domainTemplate.map({ dt -> Pair(dt, domainSignature.filter({ s -> s.domainRef == dt.domainRef }).first) }) sep $EOL via M2mDomainTemplate]
                $[domainAssignment.map({ da -> Pair(da, domainSignature.filter({ s -> s.domainRef == da.domainRef }).first) }) sep $EOL via M2mDomainAssignment]${$self via M2mWhenWhere}
              }
            "
            M2MTransformTable -> "
              ${$self via M2mRuleHead}${when { isTop -> 'top ' else -> '' }}table ${name.value}${$self via M2mRuleTail} {
                $[domainSignature sep $EOL via M2mTableSignature]
                $[row sep $EOL]
              }
            "
            TableRow -> "values $[value sep ' to ']"
            DomainSignature -> "domain ${domainRef.value} ${variable}"
            net.akehurst.language.m2mTransform.api.VariableDefinition -> "${name.value}: $typeRef"
            ObjectTemplate -> "${when { identifier == $nothing -> '' else -> identifier.value + ':' }}$typeRef ${$self via M2mPropertyBlock}"
            PropertyTemplateExpression -> "${when { identifier == $nothing -> '' else -> identifier.value + ':' }}$expression"
            PropertyTemplate -> "${when { isReference -> '&' else -> '' }}${propertyName.value} == $rhs"
          }
          format M2mRuleHead {
            M2mTransformRule -> "${when { isOverride -> 'override ' else -> '' }}"
          }
          format M2mRuleTail {
            M2mTransformRule -> "${when { parameters.isEmpty -> '' else -> '(' }}$[parameters sep ', ' via M2mTransform]${when { parameters.isEmpty -> '' else -> ')' }}${when { extends.isEmpty -> '' else -> ' : ' }}$[&extends.map({ r -> r.reference.part.separatedBy('.').join }) sep ', ']"
          }
          format M2mPivot {
            net.akehurst.language.m2mTransform.api.VariableDefinition -> "pivot ${$self via M2mTransform}$EOL"
          }
          format M2mPropertyBlock {
            ObjectTemplate -> "${when { propertyTemplate.isEmpty -> '{ }' else -> "${$self via M2mPropertyLines}" }}"
          }
          format M2mPropertyLines {
            ObjectTemplate -> "
              {
                $[propertyTemplate sep $EOL via M2mTransform]
              }
            "
          }
          format M2mDomainTemplate {
            Pair -> "${second via M2mTransform} ${first via M2mDomainTemplateRhs}"
          }
          format M2mDomainTemplateRhs {
            DomainTemplate -> "${when { rhs is ObjectTemplate -> "${(rhs as ObjectTemplate) via M2mPropertyBlock}" else -> "== ${(rhs as PropertyTemplateExpression).expression}" }}"
          }
          format M2mDomainAssignment {
            Pair -> "${second via M2mTransform} := ${(first as DomainAssignment).expression}"
          }
          format M2mTableSignature {
            DomainSignature -> "domain ${domainRef.value} : ${variable.typeRef}"
          }
          format M2mWhenWhere {
            M2mTransformPatternRule -> "${when { when_ == $nothing -> '' else -> "${$self via M2mWhen}" }}${when { where.isEmpty -> '' else -> "${$self via M2mWhere}" }}"
          }
          format M2mWhen {
            M2mTransformPatternRule -> "${$EOL}when { $when_ }"
          }
          format M2mWhere {
            M2mTransformPatternRule -> "
      
              where {
                $[where sep $EOL]
              }
            "
          }
          format M2mTests {
            M2mTransformNamespace -> "$EOL$[testDefinition sep $EOL via M2mTransform]"
          }
          format M2mOption {
            Pair -> "#${first}${when { second == true -> '' else -> ': ' + second }}$EOL"
          }
          format M2mImport {
            Import -> "import ${value}$EOL"
          }
          format M2mImportTypes {
            Import -> "import-types ${value}$EOL"
          }
    """.trimIndent()

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(name = NAME, registry = Agl.registry) {
            namespace(NAMESPACE_NAME) {
                grammar(EXPRESSIONS_NAME) {
                    extendsGrammar(AglExpressions.defaultTargetGrammar.selfReference)
                    concatenation("expression", overrideKind = OverrideKind.APPEND_ALTERNATIVE) { ref("whenCall") }
                    choice("whenCall") {
                        ref("relationHoldsForAll")
                        ref("relationHolds")
                        ref("mappingHoldsForAll")
                        ref("mappingHolds")
                    }
                    concatenation("relationHolds") { lit("related"); ref("ruleCall") }
                    concatenation("relationHoldsForAll") { lit("related"); lit("all"); ref("ruleCall") }
                    concatenation("mappingHolds") { lit("mapped"); ref("ruleCall") }
                    concatenation("mappingHoldsForAll") { lit("mapped"); lit("all"); ref("ruleCall") }
                    concatenation("ruleCall") {
                        ref("ruleName"); opt { ref("arguments") }; lit("{"); lst(1, -1) { ref("argAssignment") }; lit("}")
                    }
                    concatenation("arguments") { lit("("); spLst(1, -1) { ref("argAssignment"); lit(",") }; lit(")"); }
                    concatenation("argAssignment") { ref("variableName"); lit(":="); ref("expression") }
                    concatenation("ruleName", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("variableName", isLeaf = true) { ref("IDENTIFIER") }
                }
                grammar(NAME) {
                    extendsGrammar(AglBase.defaultTargetGrammar.selfReference)

                    concatenation("namespace", overrideKind = OverrideKind.REPLACE) {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("transform") }
                    }
                    concatenation("transform") {
                        lit("transform"); ref("IDENTIFIER"); lit("("); ref("domainParams"); lit(")"); opt { ref("extends") }
                        lit("{")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("typeImport") }
                        lst(0, -1) { ref("transformRule") }
                        lit("}")
                    }
                    separatedList("domainParams", 2, -1) { ref("parameterDefinition"); lit(",") }
                    concatenation("parameterDefinition") { ref("IDENTIFIER"); lit(":"); ref("DOMAIN_NAME") }
                    concatenation("DOMAIN_NAME", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("extends") { lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") } }
                    concatenation("typeImport") { lit("import-types"); ref("possiblyQualifiedName") }
                    choice("transformRule") {
                        ref("abstractRule")
                        ref("relationRule")
                        ref("mappingRule")
                        ref("tableRule")
                    }
                    concatenation("abstractRule") {
                        opt { lit("override") }; lit("abstract"); opt { lit("top") }; lit("rule"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(0, -1) { ref("domainSignature") }
                        lit("}")
                    }
                    concatenation("relationRule") {
                        opt { lit("override") }; opt { lit("top") }; lit("relation"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(0, -1) { ref("pivot") }
                        lst(2, -1) { ref("domainTemplate") }
                        opt { ref("when") }
                        opt { ref("where") }
                        lit("}")
                    }
                    concatenation("mappingRule") {
                        opt { lit("override") }; opt { lit("top") }; lit("mapping"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(1, -1) { ref("domainTemplate") }
                        ref("domainAssignment")
                        opt { ref("when") }
                        opt { ref("where") }
                        lit("}")
                    }
                    concatenation("tableRule") {
                        opt { lit("override") }; opt { lit("top") }; lit("table"); ref("ruleName"); opt { ref("ruleParameters") }; opt { ref("extends") }; lit("{")
                        lst(2, -1) { ref("unnamedDomainSignature") }
                        lst(1, -1) { ref("values") }
                        opt { ref("when") }
                        opt { ref("where") }
                        lit("}")
                    }
                    concatenation("ruleParameters") {
                        lit("("); spLst(1, -1) { ref("variableDefinition"); lit(",") }; lit(")")
                    }
                    concatenation("pivot") { lit("pivot"); ref("variableDefinition") }
                    concatenation("domainPrimitive") { lit("primitive"); lit("domain"); ref("variableDefinition"); }
                    concatenation("domainSignature") {
                        lit("domain"); ref("domainReference"); ref("variableDefinition")
                    }
                    concatenation("unnamedDomainSignature") {
                        lit("domain"); ref("domainReference"); lit(":"); ref("typeReference")
                    }
                    concatenation("domainTemplate") {
                        ref("domainSignature"); ref("domainTemplateRhs")
                    }
                    choice("domainTemplateRhs") {
                        ref("domainPrimitiveRhs")
                        ref("domainObjectRhs")
                    }
                    concatenation("domainPrimitiveRhs") { lit("=="); ref("expression") }
                    concatenation("domainObjectRhs") { ref("propertyTemplateBlock") }
                    concatenation("domainAssignment") {
                        ref("domainSignature"); lit(":="); ref("expression")
                    }
                    concatenation("variableDefinition") { ref("variableName"); lit(":"); ref("typeReference") }
                    concatenation("values") { lit("values"); spLst(2, -1) { ref("expression"); lit("to") } }
                    concatenation("typeReference") { ebd(EXPRESSIONS_NAME, "typeReference") }
                    concatenation("expression") { ebd(EXPRESSIONS_NAME, "expression") }
                    concatenation("when") { lit("when"); lit("{"); ref("expression"); lit("}") }

                    concatenation("where") { lit("where"); lit("{"); lst(1, -1) { ref("whereExpression") }; lit("}") }
                    choice("whereExpression") {
                        ref("callRelationForAll")
                        ref("callRelation")
                        ref("callMappingForAll")
                        ref("callMapping")
                    }
                    concatenation("callRelation") { lit("relate"); ref("ruleCall") }
                    concatenation("callRelationForAll") { lit("relate"); ref("callMultiplicity"); ref("ruleCall") }
                    concatenation("callMapping") { lit("map"); ref("ruleCall") }
                    concatenation("callMappingForAll") { lit("map"); ref("callMultiplicity"); ref("ruleCall") }
                    choice("callMultiplicity") {
                        ref("callAll")
                        lit("opt")
                    }
                    concatenation("callAll") { lit("all"); opt { ref("callBounds") } }
                    concatenation("callBounds") { lit("["); ref("INTEGER"); lit(".."); ref("callUpperBound"); lit("]") }
                    choice("callUpperBound") {
                        ref("INTEGER")
                        lit("*")
                    }

                    concatenation("ruleCall") { ebd(EXPRESSIONS_NAME, "ruleCall") }

                    choice("propertyTemplateRhs") {
                        ref("objectTemplate")
                        ref("collectionTemplate")
                        ref("expression")
                    }
                    concatenation("objectTemplate") { opt { grp { ref("variableName"); lit(":") } }; ref("typeReference"); ref("propertyTemplateBlock") }
                    concatenation("propertyTemplateBlock") { lit("{"); lst(0, -1) { ref("propertyTemplate") }; lit("}") }
                    concatenation("propertyTemplate") { opt { lit("&") }; ref("propertyReference"); lit("=="); ref("propertyTemplateRhs") }
                    concatenation("collectionTemplate") {
                        opt { grp { ref("variableName"); lit(":") } }; lit("["); opt { ref("collectionUnion") }; lit("]")
                    }
                    separatedList("collectionUnion", 1, -1) { ref("collectionInterleave"); lit("|") }
                    separatedList("collectionInterleave", 1, -1) { ref("collectionSequence"); lit("&") }
                    choice("collectionSequence") {
                        ref("collectionGapRun")
                        ref("collectionMemberSequence")
                    }
                    concatenation("collectionMemberSequence") {
                        opt { ref("collectionGapRun") }; ref("collectionElementRun"); lst(0, -1) { ref("collectionNextRun") }; opt { ref("collectionGapRun") }
                    }
                    concatenation("collectionNextRun") { ref("collectionGapRun"); ref("collectionElementRun") }
                    concatenation("collectionGapRun") { opt { lit(",") }; spLst(1, -1) { ref("collectionGap"); lit(",") }; opt { lit(",") } }
                    separatedList("collectionElementRun", 1, -1) { ref("collectionElement"); lit(",") }
                    choice("collectionElement") {
                        ref("propertyTemplateRhs")
                        ref("collectionGroup")
                    }
                    concatenation("collectionGroup") { lit("("); ref("collectionUnion"); lit(")") }
                    concatenation("collectionGap") { opt { grp { ref("variableName"); lit(":") } }; lit("...") }

                    concatenation("domainReference", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("ruleName", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("propertyReference", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("variableName", isLeaf = true) { ref("IDENTIFIER") }
                    concatenation("testUnit") {
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("testNamespace") }
                    }
                    concatenation("testNamespace") {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("transformTest") }
                    }
                    concatenation("transformTest") {
                        lit("transform-test"); ref("IDENTIFIER"); lit("("); ref("domainParams"); lit(")"); lit("{")
                        lst(0, -1) { ref("testCase") }
                        lit("}")
                    }
                    concatenation("testCase") {
                        lit("test-case"); ref("IDENTIFIER"); lit("{")
                        lst(2, -1) { ref("testDomain") }
                        lit("}")
                    }
                    concatenation("testDomain") {
                        lit("domain"); ref("IDENTIFIER"); lit(":="); ref("expression")
                    }
                }
            }
        }
    }

    override val typesDomain by lazy {
        typesDomain(NAME, true, AglExpressions.typesDomain.namespace) {
            // David 22 Dec 2026: one type per Kotlin interface, a concrete one is a data type whose implementation is the Kotlin class that implements it
            namespace("net.akehurst.language.m2mTransform.api", listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.expressions.api")) {
                data("ArgumentAssignment", ArgumentAssignmentDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                enum("CollectionCombinationKind", listOf("CONCATENATION", "INTERLEAVE", "UNION"), CollectionCombinationKind::class)
                interface_("CollectionPart") {
                }
                data("CollectionPartCombination", CollectionPartCombinationDefault::class) {
                    supertype("CollectionPart")
                    constructor_ {
                        parameter(setOf(VAL, STR), "kind", "CollectionCombinationKind")
                        parameter(setOf(CMP, VAL, STR), "part", "List") {
                            typeArgument("CollectionPart")
                        }
                    }
                }
                data("CollectionPartElement", CollectionPartElementDefault::class) {
                    supertype("CollectionPart")
                    constructor_ {
                        parameter(setOf(REF, VAL, STR), "element", "PropertyTemplateRhs")
                    }
                }
                data("CollectionPartSegment", CollectionPartSegmentDefault::class) {
                    supertype("CollectionPart")
                    constructor_ {
                        parameter(setOf(REF, VAL, STR), "segment", "CollectionTemplateGap")
                    }
                }
                data("CollectionTemplate", CollectionTemplateDefault::class) {
                    supertype("PropertyTemplateRhs")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "elements", "List") {
                            typeArgument("PropertyTemplateRhs")
                        }
                        parameter(setOf(CMP, VAL, STR), "gaps", "List") {
                            typeArgument("CollectionTemplateGap", true)
                        }
                        parameter(setOf(CMP, VAL, STR), "combination", "CollectionPartCombination", true, defaultValue = "\$nothing")
                    }
                    constructor_ {
                        parameter(setOf(), "part", "CollectionPartCombination")
                    }
                    propertyOf(setOf(VAL, DER), "isSubset", "Boolean", false)
                    propertyOf(setOf(VAL, DER), "part", "CollectionPartCombination", false)
                }
                data("CollectionTemplateGap", CollectionTemplateGapDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName", true)
                    }
                    propertyOf(setOf(VAR, REF, STR), "guide", "RuleCall", true)
                    propertyOf(setOf(VAR, STR), "guideDomain", "DomainReference", true)
                }
                data("DomainAssignment", DomainAssignmentDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "domainRef", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                data("DomainParameter", DomainParameterDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "DomainReference")
                        parameter(setOf(VAL, STR), "typesDomainName", "SimpleName")
                    }
                }
                data("DomainSignature", DomainSignatureDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "domainRef", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "variable", "VariableDefinition")
                    }
                }
                data("DomainTemplate", DomainTemplateDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "domainRef", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "rhs", "PropertyTemplateRhs")
                    }
                }
                interface_("M2MTransformDefinition") {
                    supertype("Definition") { ref("M2mTransformRuleSet") }
                }
                data("M2MTransformMapping", M2MTransformMappingDefault::class) {
                    supertype("M2mTransformPatternRule")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "domainAssignment", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                }
                data("M2MTransformRelation", M2MTransformRelationDefault::class) {
                    supertype("M2mTransformPatternRule")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                    }
                }
                data("M2MTransformTable", M2MTransformTableDefault::class) {
                    supertype("M2mTransformRule")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "row", "List", false) {
                        typeArgument("TableRow")
                    }
                }
                data("M2mTransformAbstractRule", M2MTransformAbstractRuleDefault::class) {
                    supertype("M2mTransformRule")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                    }
                }
                data("M2mTransformDomain", M2mTransformDomainDefault::class) {
                    supertype("Domain") { ref("M2mTransformNamespace"); ref("M2mTransformRuleSet") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "namespace", "List", defaultValue = "List()") {
                            typeArgument("M2mTransformNamespace")
                        }
                    }
                    propertyOf(setOf(VAL, DER), "allTransformRuleSet", "List", false) {
                        typeArgument("M2mTransformRuleSet")
                    }
                    propertyOf(setOf(VAL, DER), "allTransformTest", "List", false) {
                        typeArgument("M2mTransformTest")
                    }
                }
                data("M2mTransformNamespace", M2mTransformNamespaceDefault::class) {
                    supertype("Namespace") { ref("M2mTransformRuleSet") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "import", "List", defaultValue = "List()") {
                            typeArgument("Import")
                        }
                    }
                    propertyOf(setOf(VAL, DER), "testDefinition", "List", false) {
                        typeArgument("M2mTransformTest")
                    }
                }
                interface_("M2mTransformPatternRule") {
                    supertype("M2mTransformRule")
                    propertyOf(setOf(CMP, VAR, STR), "pivot", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "domainTemplate", "List", false) {
                        typeArgument("DomainTemplate")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "when_", "Expression", true)
                    propertyOf(setOf(CMP, VAR, STR), "where", "List", false) {
                        typeArgument("RuleWhere")
                    }
                }
                interface_("M2mTransformRule") {
                    propertyOf(setOf(VAL, STR), "isTop", "Boolean", false)
                    propertyOf(setOf(VAR, STR), "isOverride", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(CMP, VAR, STR), "parameters", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(REF, VAR, STR), "extends", "List", false, kotlinHoldsReference = true) {
                        typeArgument("M2mTransformRule")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "domainSignature", "List", false) {
                        typeArgument("DomainSignature")
                    }
                }
                data("M2mTransformRuleSet", M2mTransformRuleSetDefault::class) {
                    supertype("M2MTransformDefinition")
                    constructor_ {
                        parameter(setOf(VAL, REF, STR), "namespace", "M2mTransformNamespace")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "domainParameter", "List") {
                            typeArgument("DomainParameter")
                        }
                        parameter(setOf(), "argExtends", "List", defaultValue = "List()") {
                            typeArgument("DefinitionReference") {
                                typeArgument("M2mTransformRuleSet")
                            }
                        }
                        parameter(setOf(CMP, VAL, STR), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "extends", "List", false) {
                        typeArgument("DefinitionReference") {
                            typeArgument("M2mTransformRuleSet")
                        }
                    }
                    propertyOf(setOf(VAR, STR), "importTypes", "List", false) {
                        typeArgument("Import")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "rule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                    propertyOf(setOf(VAL, DER), "topRule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                    propertyOf(setOf(VAL, DER), "allRule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                }
                data("M2mTransformTest", M2MTransformTestDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, REF, STR), "namespace", "M2mTransformNamespace")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "domainParameter", "List") {
                            typeArgument("DomainParameter")
                        }
                        parameter(setOf(CMP, VAL, STR), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                    }
                    propertyOf(setOf(VAL, DER), "qualifiedName", "QualifiedName", false)
                    propertyOf(setOf(CMP, VAR, STR), "testCase", "List", false) {
                        typeArgument("M2mTransformTestCase")
                    }
                }
                data("M2mTransformTestCase", M2mTransformTestCaseDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "domain", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "expectation", "List", false) {
                        typeArgument("M2mTransformTestExpectation")
                    }
                }
                data("M2mTransformTestExpectHolds", M2mTransformTestExpectHoldsDefault::class) {
                    supertype("M2mTransformTestExpectation")
                    constructor_ {
                        parameter(setOf(VAL, STR), "holds", "Boolean")
                        parameter(setOf(VAL, STR), "relation", "SimpleName", true)
                        parameter(setOf(VAL, STR), "direction", "DomainReference", true)
                    }
                }
                data("M2mTransformTestExpectTarget", M2mTransformTestExpectTargetDefault::class) {
                    supertype("M2mTransformTestExpectation")
                    constructor_ {
                        parameter(setOf(VAL, STR), "domain", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                interface_("M2mTransformTestExpectation") {
                }
                data("ObjectTemplate", ObjectTemplateDefault::class) {
                    supertype("PropertyTemplateRhs")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "typeRef", "TypeReference")
                        parameter(setOf(CMP, VAL, STR), "propertyTemplate", "List") {
                            typeArgument("PropertyTemplate")
                        }
                    }
                }
                data("PropertyTemplate", PropertyTemplateDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "propertyName", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "rhs", "PropertyTemplateRhs")
                        parameter(setOf(VAL, STR), "isReference", "Boolean")
                    }
                }
                data("PropertyTemplateExpression", PropertyTemplateExpressionDefault::class) {
                    supertype("PropertyTemplateRhs")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                interface_("PropertyTemplateRhs") {
                    propertyOf(setOf(VAR, STR), "identifier", "SimpleName", true)
                }
                interface_("RuleCall") {
                    propertyOf(setOf(VAL, STR), "ruleName", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "ruleArgument", "List", false) {
                        typeArgument("ArgumentAssignment")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainArgument", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                    propertyOf(setOf(VAR, REF, STR), "resolved", "M2mTransformRule", true)
                }
                interface_("RuleWhen") {
                    supertype("Expression")
                    supertype("RuleCall")
                }
                data("RuleWhenMappingHolds", RuleWhenMappingHoldsDefault::class) {
                    supertype("RuleWhen")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                }
                data("RuleWhenMappingHoldsForAll", RuleWhenMappingHoldsForAllDefault::class) {
                    supertype("RuleWhen")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                }
                data("RuleWhenRelationHolds", RuleWhenRelationHoldsDefault::class) {
                    supertype("RuleWhen")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                }
                data("RuleWhenRelationHoldsForAll", RuleWhenRelationHoldsForAllDefault::class) {
                    supertype("RuleWhen")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                }
                interface_("RuleWhere") {
                    supertype("RuleCall")
                }
                interface_("RuleWhereForAll") {
                    supertype("RuleWhere")
                }
                data("RuleWhereCallMapping", RuleWhereCallMappingDefault::class) {
                    supertype("RuleWhere")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                }
                data("RuleWhereCallMappingForAll", RuleWhereCallMappingForAllDefault::class) {
                    supertype("RuleWhereForAll")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                        parameter(setOf(), "bounds", "CallBounds")
                    }
                }
                data("RuleWhereCallRelation", RuleWhereCallRelationDefault::class) {
                    supertype("RuleWhere")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                }
                data("RuleWhereCallRelationForAll", RuleWhereCallRelationForAllDefault::class) {
                    supertype("RuleWhereForAll")
                    constructor_ {
                        parameter(setOf(), "ruleName", "SimpleName")
                        parameter(setOf(), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                        parameter(setOf(), "bounds", "CallBounds")
                    }
                }
                data("CallBounds", CallBoundsDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "min", "Integer")
                        parameter(setOf(VAL, STR), "max", "Integer", true)
                        parameter(setOf(VAL, STR), "isOpt", "Boolean")
                    }
                }
                data("TableRow", TableRowDefault::class) {
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "value", "List") {
                            typeArgument("Expression")
                        }
                    }
                }
                data("VariableDefinition", VariableDefinitionDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "typeRef", "TypeReference")
                    }
                }
                value("DomainReference", DomainReference::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "value", "String")
                    }
                }
            }
        }
    }

    override val asmTransformDomain: AsmTransformDomain by lazy {
        asmTransform(
            name = NAME,
            typesDomain = typesDomain,
            createTypes = false
        ) {
            namespace(qualifiedName = NAMESPACE_NAME) {
                ruleSet(NAME) {
                    importTypes("net.akehurst.language.m2mTransform.api")
                    createObject("unit", "M2mTransformDomain") {

                    }
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            //TODO

        }
    }

    /** processed from [formatString] (a builder would repeat its templates); test_M2mTransform_format checks it has no issues */
    override val formatDomain: AglFormatDomain by lazy {
        FormatDomainDefault.fromString(contextFromTypesDomain(typesDomain), FormatString(formatString)).asm
            ?: error("The format definition of M2mTransform cannot be processed")
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME,  sentenceContext = contextFromGrammar(AglStyle.grammarDomain, grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(AglExpressions.NAME) { //TODO: include from AglExpression not repeat
                    extends(AglBase.NAME)
                }
                styles(NAME) {
                    extends(AglBase.NAME)
                    tagRule("typeReference") {
                        declaration("foreground", "DarkBlue")
                    }
                    // TODO: no grammar rule is named 'propertyName' (the rule is 'propertyReference'), so this style is never used (MT5)
                    tagRule("propertyName") {
                        declaration("foreground", "Blue")
                    }
                }
            }
        }
    }

    override val defaultTargetGrammar: Grammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule: String = "unit"

    override val syntaxAnalyser: SyntaxAnalyser<M2mTransformDomain> by lazy { M2mTransformSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<M2mTransformDomain, SentenceContext> by lazy { M2mTransformSemanticAnalyser() }
    override val completionProvider: CompletionProvider<M2mTransformDomain, SentenceContext> by lazy { M2mTransformCompletionProvider() }

    override fun toString(): String = "${NAMESPACE_NAME}.${NAME}"

}