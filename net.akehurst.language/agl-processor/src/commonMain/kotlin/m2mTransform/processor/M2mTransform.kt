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
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.asm.ArgumentAssignmentDefault
import net.akehurst.language.m2mTransform.asm.CollectionTemplateDefault
import net.akehurst.language.m2mTransform.asm.CollectionTemplateGapDefault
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
import net.akehurst.language.m2mTransform.asm.M2mTransformRuleReferenceDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformRuleSetDefault
import net.akehurst.language.m2mTransform.asm.M2mTransformRuleSetReferenceDefault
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

    /**
     * type name under which an M2mTransformRuleSet is put in a sentence context: a transform of the text may extend it (a library transform, MT20),
     * and a transform test may test it
     */
    val transformRuleSetItemTypeName = QualifiedName("net.akehurst.language.m2mTransform.api.M2mTransformRuleSet")
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) }

    // must give the same grammar as grammarDomain, which is the one used (test_M2mTransformGrammarString)
    override val grammarString: String = """
namespace $NAMESPACE_NAME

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
  typeReference = Expressions::typeReference ;
  expression = Expressions::expression ;
  when = 'when' '{' whenExpression '}' ;
  whenExpression = relationHolds | relationHoldsForAll | mappingHolds | mappingHoldsForAll | expression ;
  relationHolds = 'related' ruleCall ;
  relationHoldsForAll = 'related' 'all' ruleCall ;
  mappingHolds = 'mapped' ruleCall ;
  mappingHoldsForAll = 'mapped' 'all' ruleCall ;
  where = 'where' '{' whereExpression+ '}' ;
  whereExpression = callRelationForAll | callRelation | callMappingForAll | callMapping ;
  callRelation = 'relate' ruleCall ;
  callRelationForAll = 'relate' 'all' ruleCall ;
  callMapping = 'map' ruleCall ;
  callMappingForAll = 'map' 'all' ruleCall ;
  ruleCall = ruleName arguments? '{' argAssignment+ '}' ;
  arguments = '(' [argAssignment / ',']+ ')' ;
  argAssignment = variableName ':=' expression ;
  propertyTemplateRhs = objectTemplate | collectionTemplate | expression ;
  objectTemplate = ( variableName ':' )? typeReference propertyTemplateBlock ;
  propertyTemplateBlock = '{' propertyTemplate* '}' ;
  propertyTemplate = '&'? propertyReference '==' propertyTemplateRhs ; //TODO: support navigations on lhs
  collectionTemplate = ( variableName ':' )? '[' collectionGap? [propertyTemplateRhs / collectionSeparator]* collectionGap? ']' ;
  collectionSeparator = ',' | collectionGap ;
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
          interface ArgumentAssignment {
            cmp val str name:SimpleName
            cmp val str expression:Expression
          }
          interface CollectionTemplate : PropertyTemplateRhs {
            cmp val str elements:List<PropertyTemplateRhs>
            cmp val str gaps:List<CollectionTemplateGap?>
            val drv isSubset:Boolean
          }
          interface CollectionTemplateGap {
            cmp val str name:SimpleName?
          }
          interface DomainAssignment {
            cmp val str domainRef:DomainReference
            cmp val str expression:Expression
          }
          interface DomainParameter {
            cmp val str name:DomainReference
            val str typesDomainName:SimpleName
          }
          interface DomainSignature {
            cmp val str domainRef:DomainReference
            cmp val str variable:VariableDefinition
          }
          interface DomainTemplate {
            cmp val str domainRef:DomainReference
            cmp val str rhs:PropertyTemplateRhs
          }
          interface M2MTransformDefinition : Definition<M2mTransformRuleSet> {
    
          }
          interface M2MTransformMapping : M2mTransformPatternRule {
            cmp val str domainAssignment:List<DomainAssignment>
          }
          interface M2MTransformRelation : M2mTransformPatternRule {
    
          }
          interface M2MTransformTable : M2mTransformRule {
            cmp val str row:List<TableRow>
          }
          interface M2mTransformAbstractRule : M2mTransformRule {
    
          }
          interface M2mTransformDomain : Domain<M2mTransformNamespace, M2mTransformRuleSet> {
            val drv allTransformRuleSet:List<M2mTransformRuleSet>
            val drv allTransformTest:List<M2mTransformTest>
          }
          interface M2mTransformNamespace : Namespace<M2mTransformRuleSet> {
            val drv testDefinition:List<M2mTransformTest>
          }
          interface M2mTransformPatternRule : M2mTransformRule {
            cmp val str pivot:List<VariableDefinition>
            cmp val str domainTemplate:List<DomainTemplate>
            cmp val str when_:Expression?
            cmp val str where:List<RuleWhere>
          }
          interface M2mTransformRule {
            val str isTop:Boolean
            val str isOverride:Boolean
            cmp val str name:SimpleName
            cmp val str parameters:List<VariableDefinition>
            cmp val str extends:List<M2mTransformRuleReference>
            cmp val str domainSignature:List<DomainSignature>
          }
          interface M2mTransformRuleReference {
            cmp val str nameOrQName:PossiblyQualifiedName
            var str resolved:M2mTransformRule?
          }
          interface M2mTransformRuleSet : M2MTransformDefinition {
            val str namespace:M2mTransformNamespace
            cmp val str domainParameter:List<DomainParameter>
            cmp val str extends:List<M2mTransformRuleSetReference>
            cmp val str importTypes:List<Import>
            cmp val str rule:List<M2mTransformRule>
            val drv topRule:List<M2mTransformRule>
            val drv allRule:List<M2mTransformRule>
          }
          interface M2mTransformRuleSetReference : DefinitionReference<M2mTransformRuleSet> {
    
          }
          interface M2mTransformTest {
            val str namespace:M2mTransformNamespace
            cmp val str name:SimpleName
            val drv qualifiedName:QualifiedName
            cmp val str options:OptionHolder
            cmp val str domainParameter:List<DomainParameter>
            cmp val str testCase:List<M2mTransformTestCase>
          }
          interface M2mTransformTestCase {
            cmp val str name:SimpleName
            cmp val str domain:List<DomainAssignment>
            cmp val str expectation:List<M2mTransformTestExpectation>
          }
          interface M2mTransformTestExpectHolds : M2mTransformTestExpectation {
            val str holds:Boolean
            val str relation:SimpleName?
            val str direction:DomainReference?
          }
          interface M2mTransformTestExpectTarget : M2mTransformTestExpectation {
            val str domain:DomainReference
            cmp val str expression:Expression
          }
          interface M2mTransformTestExpectation {
    
          }
          interface ObjectTemplate : PropertyTemplateRhs {
            cmp val str typeRef:TypeReference
            cmp val str propertyTemplate:List<PropertyTemplate>
          }
          interface PropertyTemplate {
            cmp val str propertyName:SimpleName
            cmp val str rhs:PropertyTemplateRhs
            val str isReference:Boolean
          }
          interface PropertyTemplateExpression : PropertyTemplateRhs {
            cmp val str expression:Expression
          }
          interface PropertyTemplateRhs {
            cmp var str identifier:SimpleName?
          }
          interface RuleCall {
            cmp val str ruleName:SimpleName
            cmp val str ruleArgument:List<ArgumentAssignment>
            cmp val str domainArgument:List<DomainAssignment>
            var str resolved:M2mTransformRule?
          }
          interface RuleWhen : Expression, RuleCall {
    
          }
          interface RuleWhenMappingHolds : RuleWhen {
    
          }
          interface RuleWhenMappingHoldsForAll : RuleWhen {
    
          }
          interface RuleWhenRelationHolds : RuleWhen {
    
          }
          interface RuleWhenRelationHoldsForAll : RuleWhen {
    
          }
          interface RuleWhere : RuleCall {
    
          }
          interface RuleWhereCallMapping : RuleWhere {
    
          }
          interface RuleWhereCallMappingForAll : RuleWhere {
    
          }
          interface RuleWhereCallRelation : RuleWhere {
    
          }
          interface RuleWhereCallRelationForAll : RuleWhere {
    
          }
          interface TableRow {
            cmp val str value:List<Expression>
          }
          interface VariableDefinition {
            cmp val str name:SimpleName
            cmp val str typeRef:TypeReference
          }
          value DomainReference ( val str value:String )
        namespace net.akehurst.language.m2mTransform.asm
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.base.asm
          import net.akehurst.language.expressions.api
          import net.akehurst.language.m2mTransform.api
          data ArgumentAssignmentDefault : ArgumentAssignment {
            constructor(cmp val str name: SimpleName, cmp val str expression: Expression)
          }
          data CollectionTemplateDefault : CollectionTemplate {
            constructor(cmp val str elements: List<PropertyTemplateRhs>, cmp val str gaps: List<CollectionTemplateGap?>)
            cmp var str identifier: SimpleName?
          }
          data CollectionTemplateGapDefault : CollectionTemplateGap {
            constructor(cmp val str name: SimpleName?)
          }
          data DomainAssignmentDefault : DomainAssignment {
            constructor(cmp val str domainRef: DomainReference, cmp val str expression: Expression)
          }
          data DomainParameterDefault : DomainParameter {
            constructor(cmp val str name: DomainReference, val str typesDomainName: SimpleName)
          }
          data DomainSignatureDefault : DomainSignature {
            constructor(cmp val str domainRef: DomainReference, cmp val str variable: VariableDefinition)
          }
          data DomainTemplateDefault : DomainTemplate {
            constructor(cmp val str domainRef: DomainReference, cmp val str rhs: PropertyTemplateRhs)
          }
          data M2MTransformAbstractRuleDefault : M2mTransformAbstractRule, M2mTransformRuleAbstract {
            constructor(val str isTop: Boolean, cmp val str name: SimpleName)
          }
          data M2MTransformMappingDefault : M2MTransformMapping, M2mTransformRuleAbstract {
            constructor(val str isTop: Boolean, cmp val str name: SimpleName)
            cmp val str pivot: List<VariableDefinition>
            cmp val str domainTemplate: List<DomainTemplate>
            cmp val str domainAssignment: List<DomainAssignment>
            cmp var str when_: Expression?
            cmp val str where: List<RuleWhere>
          }
          data M2MTransformRelationDefault : M2MTransformRelation, M2mTransformRuleAbstract {
            constructor(val str isTop: Boolean, cmp val str name: SimpleName)
            cmp val str pivot: List<VariableDefinition>
            cmp val str domainTemplate: List<DomainTemplate>
            cmp var str when_: Expression?
            cmp val str where: List<RuleWhere>
          }
          data M2MTransformTableDefault : M2MTransformTable, M2mTransformRuleAbstract {
            constructor(val str isTop: Boolean, cmp val str name: SimpleName)
            cmp val str row: List<TableRow>
          }
          data M2MTransformTestDefault : M2mTransformTest {
            constructor(val str namespace: M2mTransformNamespace, cmp val str name: SimpleName, cmp val str domainParameter: List<DomainParameter>, cmp val str options: OptionHolder = OptionHolderDefault() { })
            cmp val str testCase: List<M2mTransformTestCase>
          }
          data M2mTransformDomainDefault : DomainAbstract<M2mTransformNamespace, M2mTransformRuleSet>, M2mTransformDomain {
            constructor(cmp val str name: SimpleName, options: OptionHolder = OptionHolderDefault() { }, namespace: List<M2mTransformNamespace> = List())
          }
          data M2mTransformNamespaceDefault : M2mTransformNamespace, NamespaceAbstract<M2mTransformRuleSet> {
            constructor(cmp val str qualifiedName: QualifiedName, options: OptionHolder = OptionHolderDefault() { }, import: List<Import> = List())
          }
          data M2mTransformRuleAbstract : M2mTransformRule {
            constructor()
            cmp val str parameters: List<VariableDefinition>
            cmp val str extends: List<M2mTransformRuleReference>
            var str isOverride: Boolean
            cmp val str domainSignature: List<DomainSignature>
          }
          data M2mTransformRuleReferenceDefault : M2mTransformRuleReference {
            constructor(cmp val str nameOrQName: PossiblyQualifiedName)
            var str resolved: M2mTransformRule?
          }
          data M2mTransformRuleSetDefault : DefinitionAbstract<M2mTransformRuleSet>, M2mTransformRuleSet {
            constructor(val str namespace: M2mTransformNamespace, cmp val str name: SimpleName, cmp val str domainParameter: List<DomainParameter>, argExtends: List<M2mTransformRuleSetReference> = List(), cmp val str options: OptionHolder = OptionHolderDefault() { })
            cmp val str extends: List<M2mTransformRuleSetReference>
            cmp val str importTypes: List<Import>
            cmp val str rule: List<M2mTransformRule>
          }
          data M2mTransformRuleSetReferenceDefault : M2mTransformRuleSetReference {
            constructor(val str localNamespace: M2mTransformNamespace, cmp val str nameOrQName: PossiblyQualifiedName)
            var str resolved: M2mTransformRuleSet?
          }
          data M2mTransformTestCaseDefault : M2mTransformTestCase {
            constructor(cmp val str name: SimpleName)
            cmp val str domain: List<DomainAssignment>
            cmp val str expectation: List<M2mTransformTestExpectation>
          }
          data M2mTransformTestExpectHoldsDefault : M2mTransformTestExpectHolds {
            constructor(val str holds: Boolean, val str relation: SimpleName?, val str direction: DomainReference?)
          }
          data M2mTransformTestExpectTargetDefault : M2mTransformTestExpectTarget {
            constructor(val str domain: DomainReference, cmp val str expression: Expression)
          }
          data ObjectTemplateDefault : ObjectTemplate {
            constructor(cmp val str typeRef: TypeReference, cmp val str propertyTemplate: List<PropertyTemplate>)
            cmp var str identifier: SimpleName?
          }
          data PropertyTemplateDefault : PropertyTemplate {
            constructor(cmp val str propertyName: SimpleName, cmp val str rhs: PropertyTemplateRhs, val str isReference: Boolean)
          }
          data PropertyTemplateExpressionDefault : PropertyTemplateExpression {
            constructor(cmp val str expression: Expression)
            cmp var str identifier: SimpleName?
          }
          data RuleCallAbstract : RuleCall {
            constructor(cmp val str ruleName: SimpleName, cmp val str ruleArgument: List<ArgumentAssignment>, cmp val str domainArgument: List<DomainAssignment>)
            var str resolved: M2mTransformRule?
          }
          data RuleWhenMappingHoldsDefault : Expression, RuleCallAbstract, RuleWhenMappingHolds {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhenMappingHoldsForAllDefault : Expression, RuleCallAbstract, RuleWhenMappingHoldsForAll {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhenRelationHoldsDefault : Expression, RuleCallAbstract, RuleWhenRelationHolds {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhenRelationHoldsForAllDefault : Expression, RuleCallAbstract, RuleWhenRelationHoldsForAll {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallMappingDefault : Expression, RuleCallAbstract, RuleWhereCallMapping {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallMappingForAllDefault : Expression, RuleCallAbstract, RuleWhereCallMappingForAll {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallRelationDefault : Expression, RuleCallAbstract, RuleWhereCallRelation {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data RuleWhereCallRelationForAllDefault : Expression, RuleCallAbstract, RuleWhereCallRelationForAll {
            constructor(ruleName: SimpleName, ruleArgument: List<ArgumentAssignment>, domainArgument: List<DomainAssignment>)
          }
          data TableRowDefault : TableRow {
            constructor(cmp val str value: List<Expression>)
          }
          data VariableDefinitionDefault : VariableDefinition {
            constructor(cmp val str name: SimpleName, cmp val str typeRef: TypeReference)
          }
    """.trimIndent()

    override val kompositeString: String = """
        namespace net.akehurst.language.m2mTransform.api
            interface ArgumentAssignment {
                cmp name
                cmp expression
            }
            interface CollectionTemplate {
                cmp elements
                cmp gaps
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
                cmp extends
                cmp domainSignature
            }
            interface M2mTransformRuleReference {
                cmp nameOrQName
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
                cmp extends
                cmp domainSignature
            }
            class M2mTransformRuleReferenceDefault {
                cmp nameOrQName
            }
            class M2mTransformRuleSetDefault {
                cmp name
                cmp extends
                cmp importTypes
                cmp rule
            }
            class M2mTransformRuleSetReferenceDefault {
                cmp nameOrQName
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
              transform ${name.value}($[domainParameter sep ', '])${when { extends.isEmpty -> '' else -> ' : ' }}$[extends.map({ r -> r.nameOrQName.value }) sep ', '] {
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
            VariableDefinition -> "${name.value}: $typeRef"
            ObjectTemplate -> "${when { identifier == $nothing -> '' else -> identifier.value + ':' }}$typeRef ${$self via M2mPropertyBlock}"
            PropertyTemplateExpression -> "${when { identifier == $nothing -> '' else -> identifier.value + ':' }}$expression"
            PropertyTemplate -> "${when { isReference -> '&' else -> '' }}${propertyName.value} == $rhs"
          }
          format M2mRuleHead {
            M2mTransformRule -> "${when { isOverride -> 'override ' else -> '' }}"
          }
          format M2mRuleTail {
            M2mTransformRule -> "${when { parameters.isEmpty -> '' else -> '(' }}$[parameters sep ', ' via M2mTransform]${when { parameters.isEmpty -> '' else -> ')' }}${when { extends.isEmpty -> '' else -> ' : ' }}$[extends.map({ r -> r.nameOrQName.value }) sep ', ']"
          }
          format M2mPivot {
            VariableDefinition -> "pivot ${$self via M2mTransform}$EOL"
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
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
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
                    concatenation("typeReference") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "typeReference") }
                    concatenation("expression") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "expression") }
                    concatenation("when") { lit("when"); lit("{"); ref("whenExpression"); lit("}") }
                    choice("whenExpression") {
                        ref("relationHolds")
                        ref("relationHoldsForAll")
                        ref("mappingHolds")
                        ref("mappingHoldsForAll")
                        ref("expression")
                    }
                    concatenation("relationHolds") { lit("related"); ref("ruleCall") }
                    concatenation("relationHoldsForAll") { lit("related"); lit("all"); ref("ruleCall") }
                    concatenation("mappingHolds") { lit("mapped"); ref("ruleCall") }
                    concatenation("mappingHoldsForAll") { lit("mapped"); lit("all"); ref("ruleCall") }

                    concatenation("where") { lit("where"); lit("{"); lst(1, -1) { ref("whereExpression") }; lit("}") }
                    choice("whereExpression") {
                        ref("callRelationForAll")
                        ref("callRelation")
                        ref("callMappingForAll")
                        ref("callMapping")
                    }
                    concatenation("callRelation") { lit("relate"); ref("ruleCall") }
                    concatenation("callRelationForAll") { lit("relate"); lit("all"); ref("ruleCall") }
                    concatenation("callMapping") { lit("map"); ref("ruleCall") }
                    concatenation("callMappingForAll") { lit("map"); lit("all"); ref("ruleCall") }

                    concatenation("ruleCall") {
                        ref("ruleName"); opt { ref("arguments") }; lit("{"); lst(1, -1) { ref("argAssignment") }; lit("}")
                    }
                    concatenation("arguments") { lit("("); spLst(1, -1) { ref("argAssignment"); lit(",") }; lit(")"); }
                    concatenation("argAssignment") { ref("variableName"); lit(":="); ref("expression") }

                    choice("propertyTemplateRhs") {
                        ref("objectTemplate")
                        ref("collectionTemplate")
                        ref("expression")
                    }
                    concatenation("objectTemplate") { opt { grp { ref("variableName"); lit(":") } }; ref("typeReference"); ref("propertyTemplateBlock") }
                    concatenation("propertyTemplateBlock") { lit("{"); lst(0, -1) { ref("propertyTemplate") }; lit("}") }
                    concatenation("propertyTemplate") { opt { lit("&") }; ref("propertyReference"); lit("=="); ref("propertyTemplateRhs") }
                    concatenation("collectionTemplate") {
                        opt { grp { ref("variableName"); lit(":") } }; lit("["); opt { ref("collectionGap") }; spLst(0, -1) { ref("propertyTemplateRhs"); ref("collectionSeparator") }; opt { ref("collectionGap") }; lit("]")
                    }
                    choice("collectionSeparator") {
                        lit(",")
                        ref("collectionGap")
                    }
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
            namespace("net.akehurst.language.m2mTransform.api", listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.expressions.api")) {
                interface_("ArgumentAssignment") {
                    propertyOf(setOf(CMP, VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "expression", "Expression", false)
                }
                interface_("CollectionTemplate") {
                    supertype("PropertyTemplateRhs")
                    propertyOf(setOf(CMP, VAL, STR), "elements", "List", false) {
                        typeArgument("PropertyTemplateRhs")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "gaps", "List", false) {
                        typeArgument("CollectionTemplateGap", true)
                    }
                    propertyOf(setOf(VAL, DER), "isSubset", "Boolean", false)
                }
                interface_("CollectionTemplateGap") {
                    propertyOf(setOf(CMP, VAL, STR), "name", "SimpleName", true)
                }
                interface_("DomainAssignment") {
                    propertyOf(setOf(CMP, VAL, STR), "domainRef", "DomainReference", false)
                    propertyOf(setOf(CMP, VAL, STR), "expression", "Expression", false)
                }
                interface_("DomainParameter") {
                    propertyOf(setOf(CMP, VAL, STR), "name", "DomainReference", false)
                    propertyOf(setOf(VAL, STR), "typesDomainName", "SimpleName", false)
                }
                interface_("DomainSignature") {
                    propertyOf(setOf(CMP, VAL, STR), "domainRef", "DomainReference", false)
                    propertyOf(setOf(CMP, VAL, STR), "variable", "VariableDefinition", false)
                }
                interface_("DomainTemplate") {
                    propertyOf(setOf(CMP, VAL, STR), "domainRef", "DomainReference", false)
                    propertyOf(setOf(CMP, VAL, STR), "rhs", "PropertyTemplateRhs", false)
                }
                interface_("M2MTransformDefinition") {
                    supertype("Definition") { ref("M2mTransformRuleSet") }
                }
                interface_("M2MTransformMapping") {
                    supertype("M2mTransformPatternRule")
                    propertyOf(setOf(CMP, VAL, STR), "domainAssignment", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                }
                interface_("M2MTransformRelation") {
                    supertype("M2mTransformPatternRule")
                }
                interface_("M2MTransformTable") {
                    supertype("M2mTransformRule")
                    propertyOf(setOf(CMP, VAL, STR), "row", "List", false) {
                        typeArgument("TableRow")
                    }
                }
                interface_("M2mTransformAbstractRule") {
                    supertype("M2mTransformRule")
                }
                interface_("M2mTransformDomain") {
                    supertype("Domain") { ref("M2mTransformNamespace"); ref("M2mTransformRuleSet") }
                    propertyOf(setOf(VAL, DER), "allTransformRuleSet", "List", false) {
                        typeArgument("M2mTransformRuleSet")
                    }
                    propertyOf(setOf(VAL, DER), "allTransformTest", "List", false) {
                        typeArgument("M2mTransformTest")
                    }
                }
                interface_("M2mTransformNamespace") {
                    supertype("Namespace") { ref("M2mTransformRuleSet") }
                    propertyOf(setOf(VAL, DER), "testDefinition", "List", false) {
                        typeArgument("M2mTransformTest")
                    }
                }
                interface_("M2mTransformPatternRule") {
                    supertype("M2mTransformRule")
                    propertyOf(setOf(CMP, VAL, STR), "pivot", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainTemplate", "List", false) {
                        typeArgument("DomainTemplate")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "when_", "Expression", true)
                    propertyOf(setOf(CMP, VAL, STR), "where", "List", false) {
                        typeArgument("RuleWhere")
                    }
                }
                interface_("M2mTransformRule") {
                    propertyOf(setOf(VAL, STR), "isTop", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "isOverride", "Boolean", false)
                    propertyOf(setOf(CMP, VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "parameters", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "extends", "List", false) {
                        typeArgument("M2mTransformRuleReference")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainSignature", "List", false) {
                        typeArgument("DomainSignature")
                    }
                }
                interface_("M2mTransformRuleReference") {
                    propertyOf(setOf(CMP, VAL, STR), "nameOrQName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAR, STR), "resolved", "M2mTransformRule", true)
                }
                interface_("M2mTransformRuleSet") {
                    supertype("M2MTransformDefinition")
                    propertyOf(setOf(VAL, STR), "namespace", "M2mTransformNamespace", false)
                    propertyOf(setOf(CMP, VAL, STR), "domainParameter", "List", false) {
                        typeArgument("DomainParameter")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "extends", "List", false) {
                        typeArgument("M2mTransformRuleSetReference")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "importTypes", "List", false) {
                        typeArgument("Import")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "rule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                    propertyOf(setOf(VAL, DER), "topRule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                    propertyOf(setOf(VAL, DER), "allRule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                }
                interface_("M2mTransformRuleSetReference") {
                    supertype("DefinitionReference") { ref("M2mTransformRuleSet") }
                }
                interface_("M2mTransformTest") {
                    propertyOf(setOf(VAL, STR), "namespace", "M2mTransformNamespace", false)
                    propertyOf(setOf(CMP, VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, DER), "qualifiedName", "QualifiedName", false)
                    propertyOf(setOf(CMP, VAL, STR), "options", "OptionHolder", false)
                    propertyOf(setOf(CMP, VAL, STR), "domainParameter", "List", false) {
                        typeArgument("DomainParameter")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "testCase", "List", false) {
                        typeArgument("M2mTransformTestCase")
                    }
                }
                interface_("M2mTransformTestCase") {
                    propertyOf(setOf(CMP, VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "domain", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "expectation", "List", false) {
                        typeArgument("M2mTransformTestExpectation")
                    }
                }
                interface_("M2mTransformTestExpectHolds") {
                    supertype("M2mTransformTestExpectation")
                    propertyOf(setOf(VAL, STR), "holds", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "relation", "SimpleName", true)
                    propertyOf(setOf(VAL, STR), "direction", "DomainReference", true)
                }
                interface_("M2mTransformTestExpectTarget") {
                    supertype("M2mTransformTestExpectation")
                    propertyOf(setOf(VAL, STR), "domain", "DomainReference", false)
                    propertyOf(setOf(CMP, VAL, STR), "expression", "Expression", false)
                }
                interface_("M2mTransformTestExpectation") {
                }
                interface_("ObjectTemplate") {
                    supertype("PropertyTemplateRhs")
                    propertyOf(setOf(CMP, VAL, STR), "typeRef", "TypeReference", false)
                    propertyOf(setOf(CMP, VAL, STR), "propertyTemplate", "List", false) {
                        typeArgument("PropertyTemplate")
                    }
                }
                interface_("PropertyTemplate") {
                    propertyOf(setOf(CMP, VAL, STR), "propertyName", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "rhs", "PropertyTemplateRhs", false)
                    propertyOf(setOf(VAL, STR), "isReference", "Boolean", false)
                }
                interface_("PropertyTemplateExpression") {
                    supertype("PropertyTemplateRhs")
                    propertyOf(setOf(CMP, VAL, STR), "expression", "Expression", false)
                }
                interface_("PropertyTemplateRhs") {
                    propertyOf(setOf(CMP, VAR, STR), "identifier", "SimpleName", true)
                }
                interface_("RuleCall") {
                    propertyOf(setOf(CMP, VAL, STR), "ruleName", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "ruleArgument", "List", false) {
                        typeArgument("ArgumentAssignment")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainArgument", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                    propertyOf(setOf(VAR, STR), "resolved", "M2mTransformRule", true)
                }
                interface_("RuleWhen") {
                    supertype("Expression")
                    supertype("RuleCall")
                }
                interface_("RuleWhenMappingHolds") {
                    supertype("RuleWhen")
                }
                interface_("RuleWhenMappingHoldsForAll") {
                    supertype("RuleWhen")
                }
                interface_("RuleWhenRelationHolds") {
                    supertype("RuleWhen")
                }
                interface_("RuleWhenRelationHoldsForAll") {
                    supertype("RuleWhen")
                }
                interface_("RuleWhere") {
                    supertype("RuleCall")
                }
                interface_("RuleWhereCallMapping") {
                    supertype("RuleWhere")
                }
                interface_("RuleWhereCallMappingForAll") {
                    supertype("RuleWhere")
                }
                interface_("RuleWhereCallRelation") {
                    supertype("RuleWhere")
                }
                interface_("RuleWhereCallRelationForAll") {
                    supertype("RuleWhere")
                }
                interface_("TableRow") {
                    propertyOf(setOf(CMP, VAL, STR), "value", "List", false) {
                        typeArgument("Expression")
                    }
                }
                interface_("VariableDefinition") {
                    propertyOf(setOf(CMP, VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(CMP, VAL, STR), "typeRef", "TypeReference", false)
                }
                value("DomainReference", DomainReference::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "value", "String")
                    }
                }
            }
            namespace("net.akehurst.language.m2mTransform.asm", listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.base.asm", "net.akehurst.language.expressions.api", "net.akehurst.language.m2mTransform.api")) {
                data("ArgumentAssignmentDefault", ArgumentAssignmentDefault::class) {
                    supertype("ArgumentAssignment")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                data("CollectionTemplateDefault", CollectionTemplateDefault::class) {
                    supertype("CollectionTemplate")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "elements", "List") {
                            typeArgument("PropertyTemplateRhs")
                        }
                        parameter(setOf(CMP, VAL, STR), "gaps", "List") {
                            typeArgument("CollectionTemplateGap", true)
                        }
                    }
                    propertyOf(setOf(CMP, VAR, STR), "identifier", "SimpleName", true)
                }
                data("CollectionTemplateGapDefault", CollectionTemplateGapDefault::class) {
                    supertype("CollectionTemplateGap")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName", true)
                    }
                }
                data("DomainAssignmentDefault", DomainAssignmentDefault::class) {
                    supertype("DomainAssignment")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "domainRef", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                data("DomainParameterDefault", DomainParameterDefault::class) {
                    supertype("DomainParameter")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "name", "DomainReference")
                        parameter(setOf(VAL, STR), "typesDomainName", "SimpleName")
                    }
                }
                data("DomainSignatureDefault", DomainSignatureDefault::class) {
                    supertype("DomainSignature")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "domainRef", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "variable", "VariableDefinition")
                    }
                }
                data("DomainTemplateDefault", DomainTemplateDefault::class) {
                    supertype("DomainTemplate")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "domainRef", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "rhs", "PropertyTemplateRhs")
                    }
                }
                data("M2MTransformAbstractRuleDefault", M2MTransformAbstractRuleDefault::class) {
                    supertype("M2mTransformAbstractRule")
                    supertype("M2mTransformRuleAbstract")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                    }
                }
                data("M2MTransformMappingDefault", M2MTransformMappingDefault::class) {
                    supertype("M2MTransformMapping")
                    supertype("M2mTransformRuleAbstract")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "pivot", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainTemplate", "List", false) {
                        typeArgument("DomainTemplate")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainAssignment", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "when_", "Expression", true)
                    propertyOf(setOf(CMP, VAL, STR), "where", "List", false) {
                        typeArgument("RuleWhere")
                    }
                }
                data("M2MTransformRelationDefault", M2MTransformRelationDefault::class) {
                    supertype("M2MTransformRelation")
                    supertype("M2mTransformRuleAbstract")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "pivot", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domainTemplate", "List", false) {
                        typeArgument("DomainTemplate")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "when_", "Expression", true)
                    propertyOf(setOf(CMP, VAL, STR), "where", "List", false) {
                        typeArgument("RuleWhere")
                    }
                }
                data("M2MTransformTableDefault", M2MTransformTableDefault::class) {
                    supertype("M2MTransformTable")
                    supertype("M2mTransformRuleAbstract")
                    constructor_ {
                        parameter(setOf(VAL, STR), "isTop", "Boolean")
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "row", "List", false) {
                        typeArgument("TableRow")
                    }
                }
                data("M2MTransformTestDefault", M2MTransformTestDefault::class) {
                    supertype("M2mTransformTest")
                    constructor_ {
                        parameter(setOf(VAL, STR), "namespace", "M2mTransformNamespace")
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "domainParameter", "List") {
                            typeArgument("DomainParameter")
                        }
                        parameter(setOf(CMP, VAL, STR), "options", "OptionHolder", defaultValue = "OptionHolderDefault() { }")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "testCase", "List", false) {
                        typeArgument("M2mTransformTestCase")
                    }
                }
                data("M2mTransformDomainDefault", M2mTransformDomainDefault::class) {
                    supertype("DomainAbstract") { ref("M2mTransformNamespace"); ref("M2mTransformRuleSet") }
                    supertype("M2mTransformDomain")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolderDefault() { }")
                        parameter(setOf(), "namespace", "List", defaultValue = "List()") {
                            typeArgument("M2mTransformNamespace")
                        }
                    }
                }
                data("M2mTransformNamespaceDefault", M2mTransformNamespaceDefault::class) {
                    supertype("M2mTransformNamespace")
                    supertype("NamespaceAbstract") { ref("M2mTransformRuleSet") }
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolderDefault() { }")
                        parameter(setOf(), "import", "List", defaultValue = "List()") {
                            typeArgument("Import")
                        }
                    }
                }
                data("M2mTransformRuleAbstract") {
                    supertype("M2mTransformRule")
                    constructor_ {
                    }
                    propertyOf(setOf(CMP, VAL, STR), "parameters", "List", false) {
                        typeArgument("VariableDefinition")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "extends", "List", false) {
                        typeArgument("M2mTransformRuleReference")
                    }
                    propertyOf(setOf(VAR, STR), "isOverride", "Boolean", false)
                    propertyOf(setOf(CMP, VAL, STR), "domainSignature", "List", false) {
                        typeArgument("DomainSignature")
                    }
                }
                data("M2mTransformRuleReferenceDefault", M2mTransformRuleReferenceDefault::class) {
                    supertype("M2mTransformRuleReference")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "nameOrQName", "PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAR, STR), "resolved", "M2mTransformRule", true)
                }
                data("M2mTransformRuleSetDefault", M2mTransformRuleSetDefault::class) {
                    supertype("DefinitionAbstract") { ref("M2mTransformRuleSet") }
                    supertype("M2mTransformRuleSet")
                    constructor_ {
                        parameter(setOf(VAL, STR), "namespace", "M2mTransformNamespace")
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "domainParameter", "List") {
                            typeArgument("DomainParameter")
                        }
                        parameter(setOf(), "argExtends", "List", defaultValue = "List()") {
                            typeArgument("M2mTransformRuleSetReference")
                        }
                        parameter(setOf(CMP, VAL, STR), "options", "OptionHolder", defaultValue = "OptionHolderDefault() { }")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "extends", "List", false) {
                        typeArgument("M2mTransformRuleSetReference")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "importTypes", "List", false) {
                        typeArgument("Import")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "rule", "List", false) {
                        typeArgument("M2mTransformRule")
                    }
                }
                data("M2mTransformRuleSetReferenceDefault", M2mTransformRuleSetReferenceDefault::class) {
                    supertype("M2mTransformRuleSetReference")
                    constructor_ {
                        parameter(setOf(VAL, STR), "localNamespace", "M2mTransformNamespace")
                        parameter(setOf(CMP, VAL, STR), "nameOrQName", "PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAR, STR), "resolved", "M2mTransformRuleSet", true)
                }
                data("M2mTransformTestCaseDefault", M2mTransformTestCaseDefault::class) {
                    supertype("M2mTransformTestCase")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "domain", "List", false) {
                        typeArgument("DomainAssignment")
                    }
                    propertyOf(setOf(CMP, VAL, STR), "expectation", "List", false) {
                        typeArgument("M2mTransformTestExpectation")
                    }
                }
                data("M2mTransformTestExpectHoldsDefault", M2mTransformTestExpectHoldsDefault::class) {
                    supertype("M2mTransformTestExpectHolds")
                    constructor_ {
                        parameter(setOf(VAL, STR), "holds", "Boolean")
                        parameter(setOf(VAL, STR), "relation", "SimpleName", true)
                        parameter(setOf(VAL, STR), "direction", "DomainReference", true)
                    }
                }
                data("M2mTransformTestExpectTargetDefault", M2mTransformTestExpectTargetDefault::class) {
                    supertype("M2mTransformTestExpectTarget")
                    constructor_ {
                        parameter(setOf(VAL, STR), "domain", "DomainReference")
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                }
                data("ObjectTemplateDefault", ObjectTemplateDefault::class) {
                    supertype("ObjectTemplate")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "typeRef", "TypeReference")
                        parameter(setOf(CMP, VAL, STR), "propertyTemplate", "List") {
                            typeArgument("PropertyTemplate")
                        }
                    }
                    propertyOf(setOf(CMP, VAR, STR), "identifier", "SimpleName", true)
                }
                data("PropertyTemplateDefault", PropertyTemplateDefault::class) {
                    supertype("PropertyTemplate")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "propertyName", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "rhs", "PropertyTemplateRhs")
                        parameter(setOf(VAL, STR), "isReference", "Boolean")
                    }
                }
                data("PropertyTemplateExpressionDefault", PropertyTemplateExpressionDefault::class) {
                    supertype("PropertyTemplateExpression")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "expression", "Expression")
                    }
                    propertyOf(setOf(CMP, VAR, STR), "identifier", "SimpleName", true)
                }
                data("RuleCallAbstract") {
                    supertype("RuleCall")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "ruleName", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "ruleArgument", "List") {
                            typeArgument("ArgumentAssignment")
                        }
                        parameter(setOf(CMP, VAL, STR), "domainArgument", "List") {
                            typeArgument("DomainAssignment")
                        }
                    }
                    propertyOf(setOf(VAR, STR), "resolved", "M2mTransformRule", true)
                }
                data("RuleWhenMappingHoldsDefault", RuleWhenMappingHoldsDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhenMappingHolds")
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
                data("RuleWhenMappingHoldsForAllDefault", RuleWhenMappingHoldsForAllDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhenMappingHoldsForAll")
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
                data("RuleWhenRelationHoldsDefault", RuleWhenRelationHoldsDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhenRelationHolds")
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
                data("RuleWhenRelationHoldsForAllDefault", RuleWhenRelationHoldsForAllDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhenRelationHoldsForAll")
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
                data("RuleWhereCallMappingDefault", RuleWhereCallMappingDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhereCallMapping")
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
                data("RuleWhereCallMappingForAllDefault", RuleWhereCallMappingForAllDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhereCallMappingForAll")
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
                data("RuleWhereCallRelationDefault", RuleWhereCallRelationDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhereCallRelation")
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
                data("RuleWhereCallRelationForAllDefault", RuleWhereCallRelationForAllDefault::class) {
                    supertype("Expression")
                    supertype("RuleCallAbstract")
                    supertype("RuleWhereCallRelationForAll")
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
                data("TableRowDefault", TableRowDefault::class) {
                    supertype("TableRow")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "value", "List") {
                            typeArgument("Expression")
                        }
                    }
                }
                data("VariableDefinitionDefault", VariableDefinitionDefault::class) {
                    supertype("VariableDefinition")
                    constructor_ {
                        parameter(setOf(CMP, VAL, STR), "name", "SimpleName")
                        parameter(setOf(CMP, VAL, STR), "typeRef", "TypeReference")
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
                    importTypes(
                        "net.akehurst.language.m2mTransform.api",
                        "net.akehurst.language.m2mTransform.asm"
                    )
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