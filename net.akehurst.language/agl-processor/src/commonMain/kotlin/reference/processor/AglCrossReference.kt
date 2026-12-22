/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.builder.typesDomain

object AglCrossReference : LanguageObjectAbstract<CrossReferenceDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "CrossReferences"
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")
    override val extends by lazy { listOf(AglBase) }

    override val grammarString = """
        namespace $NAMESPACE_NAME

            grammar $NAME : Expressions {
            
                override namespace = 'namespace' possiblyQualifiedName import* declarations ;
                declarations = rootDeclaration* scope* references? ;
                rootDeclaration = globalPrefix | typeGroup | globalIdentifiable | identifiable | importIntoScope ;
                globalPrefix = 'global-prefix' STRING ;
                globalIdentifiable = 'globally-identify' possiblyQualifiedTypeReference 'by' expression ;
                typeGroup = 'type-group' IDENTIFIER '=' typeReferences ;
                scope = 'scope' possiblyQualifiedTypeReference '{' identifiable* scopeImport* '}' ;
                identifiable = 'identify' possiblyQualifiedTypeReference 'by' identifyingExpressions inScope? visibility? aliasFor? ;
                identifyingExpressions = [expression / '|']+ ;
                inScope = 'in-scope' expression ;
                visibility = 'visibility' expression ;
                aliasFor = 'alias-for' rootOrNavigation ;
                scopeImport = importDefinition | inheritDefinition | inheritNamedDefinition | inheritByPositionDefinition ;
                importDefinition = 'import' scopeForall? importKind rootOrNavigation recursive? visibility? condition? ;
                scopeForall = 'forall' rootOrNavigation ofType? ;
                importKind = 'members-of' | 'element' ;
                importIntoScope = 'import-into-scope' possiblyQualifiedTypeReference importKind rootOrNavigation recursive? visibility? condition? ;
                recursive = 'recursive' expression ;
                inheritDefinition = 'inherit' scopeForall? 'members-of' rootOrNavigation condition? ;
                inheritNamedDefinition = 'inherit' 'named' namedPath condition? ;
                inheritByPositionDefinition = 'inherit' 'by-position' condition? ;
                namedPath = [namedSegment / '.']+ ;
                namedSegment = IDENTIFIER | STRING ;
            
                references = 'references' '{' referenceDefinition* '}' ;
                referenceDefinition = 'in' possiblyQualifiedTypeReference '{' referenceExpression* '}' ;
                referenceExpression = propertyReferenceExpression | propertyReferenceWhen | collectionReferenceExpression ;
                propertyReferenceExpression = 'property' rootOrNavigation 'refers-to' typeReferences byGlobalIdentifier? from? condition? ;
                propertyReferenceWhen = 'property' rootOrNavigation 'when' '{' propertyWhenItem+ '}' ;
                propertyWhenItem = propertyWhenOption | propertyWhenElse ;
                propertyWhenOption = expression '->' 'refers-to' typeReferences byGlobalIdentifier? from? ;
                propertyWhenElse = 'else' '->' 'refers-to' typeReferences byGlobalIdentifier? from? ;
                byGlobalIdentifier = 'by' 'global-identifier' ;
                condition = 'when' expression ;
                from = 'from' fromInherited? rootOrNavigation fromElse? ;
                fromInherited = 'inherited' ;
                fromElse = 'else' rootOrNavigation ;
                collectionReferenceExpression = 'forall' rootOrNavigation ofType? condition? '{' referenceExpression* '}' ;
                ofType = 'of-type' typeReferences ;
                
                rootOrNavigation = rootExpression | navigationExpression ;
                
                typeReferences = [possiblyQualifiedTypeReference / '|']+ ;
                possiblyQualifiedTypeReference = possiblyQualifiedName ;
                simpleTypeName = IDENTIFIER ;
            }
    """.trimIndent()

    override val typesString: String = """
        namespace net.akehurst.language.reference.api
          import net.akehurst.language.base.api
          import std
          import net.akehurst.language.expressions.api
          import net.akehurst.language.types.api
          enum ScopeImportKind { IMPORT_MEMBERS, IMPORT_ELEMENT, INHERIT }
          interface CrossReferenceDomain : Domain<CrossReferenceNamespace, DeclarationsForNamespace> {
            
          }
          interface CrossReferenceNamespace : Namespace<DeclarationsForNamespace> {
            
          }
          interface DeclarationsForNamespace : Definition<DeclarationsForNamespace> {
            cmp val str typeGroup:List<TypeGroup>
            val str globalPrefix:String?
            cmp val str globalIdentifiable:List<GlobalIdentifiable>
            cmp var str references:List<ReferenceDefinition>
            cmp val str scopeDefinition:List<ScopeDefinition>
          }
          interface GlobalIdentifiable : Formatable {
            ref val str typeDefinition:TypeDefinition
            cmp val str identifiedBy:Expression
          }
          interface Identifiable : Formatable {
            ref val str typeDefinition:TypeDefinition
            cmp val str identifiedBy:Expression
            cmp val str identifiedByAlternatives:List<Expression>
            cmp val str visibility:Expression?
            cmp val str aliasFor:NavigationExpression?
            cmp val str inScope:Expression?
          }
          interface ReferenceDefinition : Formatable {
            ref val str inType:TypeDefinition
            cmp var str referenceExpressionList:List<ReferenceExpression>
          }
          interface ReferenceExpression : Formatable {
            
          }
          interface ReferenceExpressionCollection : ReferenceExpression {
            cmp val str expression:Expression
            ref val str ofType:List<Any>
            val str ofTypeName:List<PossiblyQualifiedName>
            cmp val str condition:Expression?
            cmp var str referenceExpressionList:List<ReferenceExpression>
          }
          interface ReferenceExpressionProperty : ReferenceExpression {
            cmp val str fromNavigation:NavigationExpression?
            cmp val str fromElseNavigation:NavigationExpression?
            val str fromInherited:Boolean
            val str byGlobalIdentifier:Boolean
            cmp val str referringPropertyNavigation:NavigationExpression
            ref val str refersTo:List<Any>
            val str refersToTypeName:List<PossiblyQualifiedName>
            cmp val str condition:Expression?
            val str whenOptionIndex:Integer
          }
          interface ScopeDefinition : Formatable {
            ref val str scopeForType:TypeDefinition
            cmp var str identifiables:List<Identifiable>
            cmp var str scopeImports:List<ScopeImport>
          }
          interface ScopeImport : Formatable {
            val str kind:ScopeImportKind
            cmp val str elements:Expression
            ref val str ofType:List<Any>
            val str ofTypeName:List<PossiblyQualifiedName>
            cmp val str target:NavigationExpression
            cmp val str recursive:Expression?
            cmp val str visibility:Expression?
            cmp val str condition:Expression?
            val str named:List<String>?
            val str intoScope:Boolean
            val str byPosition:Boolean
          }
          interface TypeGroup {
            val str name:SimpleName
            ref val str typeDefinition:List<TypeDefinition>
          }
        namespace net.akehurst.language.reference.asm
          import net.akehurst.language.reference.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.expressions.api
          import net.akehurst.language.base.asm
          import net.akehurst.language.types.api
          data CrossReferenceDomainDefault : CrossReferenceDomain, DomainAbstract<CrossReferenceNamespace, DeclarationsForNamespace> {
            constructor(name: SimpleName, options: OptionHolder, namespace: List<net.akehurst.language.reference.api.CrossReferenceNamespace>)
            val str name: SimpleName
          }
          data CrossReferenceNamespaceDefault : CrossReferenceNamespace, NamespaceAbstract<DeclarationsForNamespace> {
            constructor(qualifiedName: QualifiedName, options: OptionHolder, import: List<Import>)
            val str qualifiedName: QualifiedName
          }
          data DeclarationsForNamespaceDefault : DeclarationsForNamespace, DefinitionAbstract<DeclarationsForNamespace> {
            constructor(namespace: CrossReferenceNamespace, options: OptionHolder)
            val str name: SimpleName
            ref val str namespace: CrossReferenceNamespace
            cmp val str options: OptionHolder
            cmp var str references: List<ReferenceDefinition>
            cmp val str scopeDefinition: List<ScopeDefinition>
            cmp val str typeGroup: List<TypeGroup>
            var str globalPrefix: String?
            cmp val str globalIdentifiable: List<GlobalIdentifiable>
          }
          data GlobalIdentifiableDefault : GlobalIdentifiable {
            constructor(typeDefinition: TypeDefinition, identifiedBy: Expression)
            ref val str typeDefinition: TypeDefinition
            cmp val str identifiedBy: Expression
          }
          data IdentifiableDefault : Identifiable {
            constructor(typeDefinition: TypeDefinition, identifiedBy: Expression, visibility: Expression, aliasFor: NavigationExpression, identifiedByAlternatives: List<Expression>, inScope: Expression)
            cmp val str aliasFor: NavigationExpression?
            cmp val str inScope: Expression?
            cmp val str identifiedBy: Expression
            cmp val str identifiedByAlternatives: List<Expression>
            ref val str typeDefinition: TypeDefinition
            cmp val str visibility: Expression?
          }
          data ReferenceDefinitionDefault : ReferenceDefinition {
            constructor(inType: TypeDefinition, referenceExpressionList: List<ReferenceExpression>)
            ref val str inType: TypeDefinition
            cmp var str referenceExpressionList: List<ReferenceExpression>
          }
          data ReferenceExpressionAbstract : ReferenceExpression {
            constructor()
          }
          data ReferenceExpressionCollectionDefault : ReferenceExpressionAbstract, ReferenceExpressionCollection {
            constructor(expression: Expression, ofType: List<Any>, referenceExpressionList: List<ReferenceExpressionAbstract>, condition: Expression)
            cmp val str condition: Expression?
            cmp val str expression: Expression
            ref val str ofType: List<Any>
            val str ofTypeName: List<PossiblyQualifiedName>
            var str ofTypeExpanded: List<PossiblyQualifiedName>?
            cmp var str referenceExpressionList: List<ReferenceExpressionAbstract>
          }
          data ReferenceExpressionPropertyDefault : ReferenceExpressionAbstract, ReferenceExpressionProperty {
            constructor(referringPropertyNavigation: NavigationExpression, refersTo: List<Any>, fromNavigation: NavigationExpression, condition: Expression, fromElseNavigation: NavigationExpression, fromInherited: Boolean, whenOptionIndex: Integer, byGlobalIdentifier: Boolean)
            val str whenOptionIndex: Integer
            val str fromInherited: Boolean
            val str byGlobalIdentifier: Boolean
            cmp val str condition: Expression?
            cmp val str fromNavigation: NavigationExpression?
            cmp val str fromElseNavigation: NavigationExpression?
            cmp val str referringPropertyNavigation: NavigationExpression
            ref val str refersTo: List<Any>
            val str refersToTypeName: List<PossiblyQualifiedName>
            var str refersToTypeNameExpanded: List<PossiblyQualifiedName>?
          }
          data ScopeDefinitionDefault : ScopeDefinition {
            constructor(scopeForType: TypeDefinition)
            cmp var str identifiables: List<Identifiable>
            cmp var str scopeImports: List<ScopeImport>
            ref val str scopeForType: TypeDefinition
          }
          data ScopeImportDefault : ScopeImport {
            constructor(kind: ScopeImportKind, elements: Expression, ofType: List<Any>, target: NavigationExpression, recursive: Expression, visibility: Expression, condition: Expression, named: List<String>, intoScope: Boolean, byPosition: Boolean)
            val str kind: ScopeImportKind
            cmp val str elements: Expression
            ref val str ofType: List<Any>
            val str ofTypeName: List<PossiblyQualifiedName>
            var str ofTypeExpanded: List<PossiblyQualifiedName>?
            cmp val str target: NavigationExpression
            cmp val str recursive: Expression?
            cmp val str visibility: Expression?
            cmp val str condition: Expression?
            val str named: List<String>?
            val str intoScope: Boolean
            val str byPosition: Boolean
          }
          data TypeGroupDefault : TypeGroup {
            constructor(name: SimpleName, typeDefinition: List<TypeDefinition>)
            val str name: SimpleName
            ref val str typeDefinition: List<TypeDefinition>
          }
    """.trimIndent()

    override val kompositeString = """
        namespace net.akehurst.language.reference.api
            interface DeclarationsForNamespace {
                cmp scopeDefinition
                cmp references
                cmp options
                cmp typeGroup
                cmp globalIdentifiable
            }
            interface GlobalIdentifiable {
                cmp identifiedBy
            }
            
            interface ScopeDefinition {
                cmp identifiables
                cmp scopeImports
            }
            interface Identifiable {
                cmp identifiedBy
                cmp identifiedByAlternatives
                cmp visibility
                cmp aliasFor
                cmp inScope
            }
            interface ScopeImport {
                cmp elements
                cmp target
                cmp recursive
                cmp visibility
                cmp condition
            }
            interface ReferenceDefinition {
                cmp referenceExpressionList
            }
            interface ReferenceExpressionProperty {
                cmp referringPropertyNavigation
                cmp fromNavigation
                cmp fromElseNavigation
                cmp condition
            }
            interface ReferenceExpressionCollection {
                cmp expression
                cmp condition
                cmp referenceExpressionList
            }
        """.trimIndent()

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val crossReferenceString = """
        namespace ${NAMESPACE_NAME}.reference.asm
          references {
            in ScopeDefinitionDefault {
              property scopeForType refers-to TypeDefinition
            }
            in IdentifiableDefault {
              property typeDefinition refers-to TypeDefinition
            }
            in GlobalIdentifiableDefault {
              property typeDefinition refers-to TypeDefinition
            }
            in ScopeImportDefault {
              property ofType refers-to TypeDefinition | TypeGroup
            }
            in ReferenceDefinitionDefault {
              property inType refers-to TypeDefinition
            }
            in ReferenceExpressionPropertyDefault {
              property refersTo refers-to TypeDefinition | TypeGroup
            }
            in ReferenceExpressionCollectionDefault {
              property ofType refers-to TypeDefinition | TypeGroup
            }
            in TypeGroupDefault {
              property typeDefinition refers-to TypeDefinition
            }
          }
    """.trimIndent()

    override val styleString = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} : ${AglExpressions.NAME} { }
        """.trimIndent()

    // TODO: a formatter for the references language is still to be written (separate work, David 2026-11-18):
    //  a real formatString/formatDomain in the current format DSL. Until then asString gives the text (it round-trips).
    //  'formatterStr' at the end of this file is an old sketch in an earlier syntax.
    override val formatString: String = """
        namespace ${NAMESPACE_NAME}.reference.api
          // TODO
    """.trimIndent()

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    extendsGrammar(AglExpressions.defaultTargetGrammar.selfReference)
                    concatenation("namespace", overrideKind = OverrideKind.REPLACE) {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("import") }
                        ref("declarations")
                    }
                    concatenation("declarations") {
                        lst(0, -1) { ref("rootDeclaration") }; lst(0, -1) { ref("scope") }; opt { ref("references") }
                    }
                    choice("rootDeclaration") {
                        ref("globalPrefix")
                        ref("typeGroup")
                        ref("globalIdentifiable")
                        ref("identifiable")
                        ref("importIntoScope")
                    }
                    concatenation("globalPrefix") { lit("global-prefix"); ref("STRING") }
                    concatenation("globalIdentifiable") { lit("globally-identify"); ref("possiblyQualifiedTypeReference"); lit("by"); ref("expression") }
                    concatenation("typeGroup") { lit("type-group"); ref("IDENTIFIER"); lit("="); ref("typeReferences") }
                    concatenation("scope") {
                        lit("scope"); ref("possiblyQualifiedTypeReference"); lit("{"); lst(0, -1) { ref("identifiable") }; lst(0, -1) { ref("scopeImport") }; lit("}")
                    }
                    concatenation("identifiable") {
                        lit("identify"); ref("possiblyQualifiedTypeReference"); lit("by"); ref("identifyingExpressions"); opt { ref("inScope") }; opt { ref("visibility") }; opt { ref("aliasFor") }
                    }
                    separatedList("identifyingExpressions", 1, -1) { ref("expression"); lit("|") }
                    concatenation("inScope") { lit("in-scope"); ref("expression") }
                    concatenation("visibility") { lit("visibility"); ref("expression") }
                    concatenation("aliasFor") { lit("alias-for"); ref("rootOrNavigation") }
                    choice("scopeImport") {
                        ref("importDefinition")
                        ref("inheritDefinition")
                        ref("inheritNamedDefinition")
                        ref("inheritByPositionDefinition")
                    }
                    concatenation("importDefinition") {
                        lit("import"); opt { ref("scopeForall") }; ref("importKind"); ref("rootOrNavigation"); opt { ref("recursive") }; opt { ref("visibility") }; opt { ref("condition") }
                    }
                    // without 'forall' the import is for $self
                    concatenation("scopeForall") { lit("forall"); ref("rootOrNavigation"); opt { ref("ofType") } }
                    choice("importKind") {
                        lit("members-of")
                        lit("element")
                    }
                    concatenation("importIntoScope") {
                        lit("import-into-scope"); ref("possiblyQualifiedTypeReference"); ref("importKind"); ref("rootOrNavigation"); opt { ref("recursive") }; opt { ref("visibility") }; opt { ref("condition") }
                    }
                    concatenation("recursive") { lit("recursive"); ref("expression") }
                    concatenation("inheritDefinition") {
                        lit("inherit"); opt { ref("scopeForall") }; lit("members-of"); ref("rootOrNavigation"); opt { ref("condition") }
                    }
                    concatenation("inheritNamedDefinition") {
                        lit("inherit"); lit("named"); ref("namedPath"); opt { ref("condition") }
                    }
                    concatenation("inheritByPositionDefinition") {
                        lit("inherit"); lit("by-position"); opt { ref("condition") }
                    }
                    separatedList("namedPath", 1, -1) { ref("namedSegment"); lit(".") }
                    choice("namedSegment") {
                        ref("IDENTIFIER")
                        ref("STRING")
                    }
                    concatenation("references") {
                        lit("references"); lit("{"); lst(0, -1) { ref("referenceDefinition") }; lit("}")
                    }
                    concatenation("referenceDefinition") {
                        lit("in"); ref("possiblyQualifiedTypeReference"); lit("{"); lst(0, -1) { ref("referenceExpression") }; lit("}")
                    }
                    choice("referenceExpression") {
                        ref("propertyReferenceExpression")
                        ref("propertyReferenceWhen")
                        ref("collectionReferenceExpression")
                    }
                    concatenation("propertyReferenceWhen") {
                        lit("property"); ref("rootOrNavigation"); lit("when"); lit("{"); lst(1, -1) { ref("propertyWhenItem") }; lit("}")
                    }
                    // 'else' is also an expression (a navigation), last option wins, so 'else -> ...' is a propertyWhenElse
                    choice("propertyWhenItem") {
                        ref("propertyWhenOption")
                        ref("propertyWhenElse")
                    }
                    concatenation("propertyWhenOption") {
                        ref("expression"); lit("->"); lit("refers-to"); ref("typeReferences"); opt { ref("byGlobalIdentifier") }; opt { ref("from") }
                    }
                    concatenation("propertyWhenElse") {
                        lit("else"); lit("->"); lit("refers-to"); ref("typeReferences"); opt { ref("byGlobalIdentifier") }; opt { ref("from") }
                    }
                    concatenation("propertyReferenceExpression") {
                        lit("property"); ref("rootOrNavigation"); lit("refers-to"); ref("typeReferences"); opt { ref("byGlobalIdentifier") }; opt { ref("from") }; opt { ref("condition") }
                    }
                    concatenation("byGlobalIdentifier") { lit("by"); lit("global-identifier") }
                    concatenation("condition") { lit("when"); ref("expression") }
                    concatenation("from") { lit("from"); opt { ref("fromInherited") }; ref("rootOrNavigation"); opt { ref("fromElse") } }
                    concatenation("fromInherited") { lit("inherited") }
                    concatenation("fromElse") { lit("else"); ref("rootOrNavigation") }
                    concatenation("collectionReferenceExpression") {
                        lit("forall"); ref("rootOrNavigation"); opt { ref("ofType") }; opt { ref("condition") }; lit("{"); lst(0, -1) { ref("referenceExpression") }; lit("}")
                    }
                    concatenation("ofType") { lit("of-type"); ref("typeReferences") }
                    choice("rootOrNavigation") {
                        ref("rootExpression")
                        ref("navigationExpression")
                    }
                    separatedList("typeReferences", 1, -1) { ref("possiblyQualifiedTypeReference"); lit("|") }
                    concatenation("possiblyQualifiedTypeReference") { ref("possiblyQualifiedName") }
                    concatenation("simpleTypeName") { ref("IDENTIFIER") }

                }
            }
        }
    }

    override val typesDomain by lazy {
        typesDomain(NAME, true, AglExpressions.typesDomain.namespace) {
            namespace("net.akehurst.language.reference.api", listOf("net.akehurst.language.base.api", "std", "net.akehurst.language.expressions.api", "net.akehurst.language.types.api")) {
                interface_("ScopeDefinition") {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "scopeForType", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "identifiables", "List", false){
                        typeArgument("Identifiable")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "scopeImports", "List", false){
                        typeArgument("ScopeImport")
                    }
                }
                enum("ScopeImportKind", listOf("IMPORT_MEMBERS", "IMPORT_ELEMENT", "INHERIT"))
                interface_("ScopeImport") {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, STR), "kind", "ScopeImportKind", false)
                    propertyOf(setOf(VAL, CMP, STR), "elements", "Expression", false)
                    propertyOf(setOf(VAL, REF, STR), "ofType", "List", false){
                        typeArgument("Any")
                    }
                    propertyOf(setOf(VAL, STR), "ofTypeName", "List", false){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "target", "NavigationExpression", false)
                    propertyOf(setOf(VAL, CMP, STR), "recursive", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "visibility", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, STR), "named", "List", true){
                        typeArgument("String")
                    }
                    propertyOf(setOf(VAL, STR), "intoScope", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "byPosition", "Boolean", false)
                }
                interface_("ReferenceExpressionProperty") {
                    supertype("ReferenceExpression")
                    propertyOf(setOf(VAL, CMP, STR), "fromNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "fromElseNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, STR), "fromInherited", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "byGlobalIdentifier", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "referringPropertyNavigation", "NavigationExpression", false)
                    propertyOf(setOf(VAL, REF, STR), "refersTo", "List", false){
                        typeArgument("Any")
                    }
                    propertyOf(setOf(VAL, STR), "refersToTypeName", "List", false){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, STR), "whenOptionIndex", "Integer", false)
                }
                interface_("ReferenceExpressionCollection") {
                    supertype("ReferenceExpression")
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, REF, STR), "ofType", "List", false){
                        typeArgument("Any")
                    }
                    propertyOf(setOf(VAL, STR), "ofTypeName", "List", false){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAR, CMP, STR), "referenceExpressionList", "List", false){
                        typeArgument("ReferenceExpression")
                    }
                }
                interface_("ReferenceExpression") {
                    supertype("Formatable")
                }
                interface_("ReferenceDefinition") {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "inType", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "referenceExpressionList", "List", false){
                        typeArgument("ReferenceExpression")
                    }
                }
                interface_("Identifiable") {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedByAlternatives", "List", false){
                        typeArgument("Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "visibility", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "aliasFor", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "inScope", "Expression", true)
                }
                interface_("GlobalIdentifiable") {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", false)
                }
                interface_("TypeGroup") {
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "List", false){
                        typeArgument("TypeDefinition")
                    }
                }
                interface_("DeclarationsForNamespace") {
                    supertype("Definition"){ ref("DeclarationsForNamespace") }
                    propertyOf(setOf(VAL, CMP, STR), "typeGroup", "List", false){
                        typeArgument("TypeGroup")
                    }
                    propertyOf(setOf(VAL, STR), "globalPrefix", "String", true)
                    propertyOf(setOf(VAL, CMP, STR), "globalIdentifiable", "List", false){
                        typeArgument("GlobalIdentifiable")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "references", "List", false){
                        typeArgument("ReferenceDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "scopeDefinition", "List", false){
                        typeArgument("ScopeDefinition")
                    }
                }
                interface_("CrossReferenceNamespace") {
                    supertype("Namespace"){ ref("DeclarationsForNamespace") }
                }
                interface_("CrossReferenceDomain") {
                    supertype("Domain"){ ref("CrossReferenceNamespace"); ref("DeclarationsForNamespace") }
                }
            }
            namespace("net.akehurst.language.reference.asm", listOf("net.akehurst.language.reference.api", "std", "net.akehurst.language.base.api", "net.akehurst.language.expressions.api", "net.akehurst.language.base.asm", "net.akehurst.language.types.api")) {
                data("ScopeDefinitionDefault") {
                    supertype("ScopeDefinition")
                    constructor_ {
                        parameter(setOf(), "scopeForType", "TypeDefinition")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "identifiables", "List", false){
                        typeArgument("Identifiable")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "scopeImports", "List", false){
                        typeArgument("ScopeImport")
                    }
                    propertyOf(setOf(VAL, REF, STR), "scopeForType", "TypeDefinition", false)
                }
                data("ScopeImportDefault") {
                    supertype("ScopeImport")
                    constructor_ {
                        parameter(setOf(), "kind", "ScopeImportKind")
                        parameter(setOf(), "elements", "Expression")
                        parameter(setOf(), "ofType", "List") { typeArgument("Any") }
                        parameter(setOf(), "target", "NavigationExpression")
                        parameter(setOf(), "recursive", "Expression")
                        parameter(setOf(), "visibility", "Expression")
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "named", "List") { typeArgument("String") }
                        parameter(setOf(), "intoScope", "Boolean")
                        parameter(setOf(), "byPosition", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "kind", "ScopeImportKind", false)
                    propertyOf(setOf(VAL, CMP, STR), "elements", "Expression", false)
                    propertyOf(setOf(VAL, REF, STR), "ofType", "List", false){
                        typeArgument("Any")
                    }
                    propertyOf(setOf(VAL, STR), "ofTypeName", "List", false){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAR, STR), "ofTypeExpanded", "List", true){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "target", "NavigationExpression", false)
                    propertyOf(setOf(VAL, CMP, STR), "recursive", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "visibility", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, STR), "named", "List", true){
                        typeArgument("String")
                    }
                    propertyOf(setOf(VAL, STR), "intoScope", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "byPosition", "Boolean", false)
                }
                data("ReferenceExpressionPropertyDefault") {
                    supertype("ReferenceExpressionAbstract")
                    supertype("ReferenceExpressionProperty")
                    constructor_ {
                        parameter(setOf(), "referringPropertyNavigation", "NavigationExpression")
                        parameter(setOf(), "refersTo", "List") { typeArgument("Any") }
                        parameter(setOf(), "fromNavigation", "NavigationExpression")
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "fromElseNavigation", "NavigationExpression")
                        parameter(setOf(), "fromInherited", "Boolean")
                        parameter(setOf(), "whenOptionIndex", "Integer")
                        parameter(setOf(), "byGlobalIdentifier", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "whenOptionIndex", "Integer", false)
                    propertyOf(setOf(VAL, STR), "fromInherited", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "byGlobalIdentifier", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "fromNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "fromElseNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "referringPropertyNavigation", "NavigationExpression", false)
                    propertyOf(setOf(VAL, REF, STR), "refersTo", "List", false){
                        typeArgument("Any")
                    }
                    propertyOf(setOf(VAL, STR), "refersToTypeName", "List", false){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAR, STR), "refersToTypeNameExpanded", "List", true){
                        typeArgument("PossiblyQualifiedName")
                    }
                }
                data("ReferenceExpressionCollectionDefault") {
                    supertype("ReferenceExpressionAbstract")
                    supertype("ReferenceExpressionCollection")
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                        parameter(setOf(), "ofType", "List") { typeArgument("Any") }
                        parameter(setOf(), "referenceExpressionList", "List") { typeArgument("ReferenceExpressionAbstract") }
                        parameter(setOf(), "condition", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, REF, STR), "ofType", "List", false){
                        typeArgument("Any")
                    }
                    propertyOf(setOf(VAL, STR), "ofTypeName", "List", false){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAR, STR), "ofTypeExpanded", "List", true){
                        typeArgument("PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "referenceExpressionList", "List", false){
                        typeArgument("ReferenceExpressionAbstract")
                    }
                }
                data("ReferenceExpressionAbstract") {
                    supertype("ReferenceExpression")
                    constructor_ {}
                }
                data("ReferenceDefinitionDefault") {
                    supertype("ReferenceDefinition")
                    constructor_ {
                        parameter(setOf(), "inType", "TypeDefinition")
                        parameter(setOf(), "referenceExpressionList", "List") { typeArgument("ReferenceExpression") }
                    }
                    propertyOf(setOf(VAL, REF, STR), "inType", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "referenceExpressionList", "List", false){
                        typeArgument("ReferenceExpression")
                    }
                }
                data("IdentifiableDefault") {
                    supertype("Identifiable")
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(), "identifiedBy", "Expression")
                        parameter(setOf(), "visibility", "Expression")
                        parameter(setOf(), "aliasFor", "NavigationExpression")
                        parameter(setOf(), "identifiedByAlternatives", "List") { typeArgument("Expression") }
                        parameter(setOf(), "inScope", "Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "aliasFor", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "inScope", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedByAlternatives", "List", false){
                        typeArgument("Expression")
                    }
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "visibility", "Expression", true)
                }
                data("TypeGroupDefault") {
                    supertype("TypeGroup")
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "typeDefinition", "List") { typeArgument("TypeDefinition") }
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "List", false){
                        typeArgument("TypeDefinition")
                    }
                }
                data("DeclarationsForNamespaceDefault") {
                    supertype("DeclarationsForNamespace")
                    supertype("DefinitionAbstract"){ ref("net.akehurst.language.reference.api.DeclarationsForNamespace") }
                    constructor_ {
                        parameter(setOf(), "namespace", "CrossReferenceNamespace")
                        parameter(setOf(), "options", "OptionHolder")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "CrossReferenceNamespace", false)
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                    propertyOf(setOf(VAR, CMP, STR), "references", "List", false){
                        typeArgument("ReferenceDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "scopeDefinition", "List", false){
                        typeArgument("ScopeDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "typeGroup", "List", false){
                        typeArgument("TypeGroup")
                    }
                    propertyOf(setOf(VAR, STR), "globalPrefix", "String", true)
                    propertyOf(setOf(VAL, CMP, STR), "globalIdentifiable", "List", false){
                        typeArgument("GlobalIdentifiable")
                    }
                }
                data("GlobalIdentifiableDefault") {
                    supertype("GlobalIdentifiable")
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(), "identifiedBy", "Expression")
                    }
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", false)
                }
                data("CrossReferenceNamespaceDefault") {
                    supertype("NamespaceAbstract"){ ref("net.akehurst.language.reference.api.DeclarationsForNamespace") }
                    supertype("CrossReferenceNamespace")
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                }
                data("CrossReferenceDomainDefault") {
                    supertype("DomainAbstract"){ ref("net.akehurst.language.reference.api.CrossReferenceNamespace"); ref("net.akehurst.language.reference.api.DeclarationsForNamespace") }
                    supertype("CrossReferenceDomain")
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "namespace", "List") { typeArgument("net.akehurst.language.reference.api.CrossReferenceNamespace") }
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                }
            }
        }
    }

    override val asmTransformDomain by lazy  {
        asmTransform(name = NAME, typesDomain = typesDomain, createTypes = false) {
            namespace(qualifiedName = NAMESPACE_NAME) {
                ruleSet(NAME) {
                    //TODO: the other rules, currently only what completion (of references definitions) needs:
                    // the assignments say which property the type names give a value to
                    importTypes("net.akehurst.language.base.api", "net.akehurst.language.reference.asm")
                    createObject("scope", "ScopeDefinitionDefault") { /* custom SyntaxAnalyser */ assignment("scopeForType", "child[1]") }
                    createObject("identifiable", "IdentifiableDefault") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[1]") }
                    createObject("globalIdentifiable", "GlobalIdentifiableDefault") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[1]") }
                    createObject("typeGroup", "TypeGroupDefault") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[3]") }
                    // 'forall elements of-type T' of an import or inherit
                    createObject("scopeForall", "ScopeImportDefault") { /* custom SyntaxAnalyser */ assignment("ofType", "child[2]") }
                    createObject("importIntoScope", "ScopeImportDefault") { /* custom SyntaxAnalyser */ assignment("ofType", "child[1]") }
                    createObject("referenceDefinition", "ReferenceDefinitionDefault") { /* custom SyntaxAnalyser */ assignment("inType", "child[1]") }
                    createObject("propertyReferenceExpression", "ReferenceExpressionPropertyDefault") { /* custom SyntaxAnalyser */ assignment("refersTo", "child[3]") }
                    createObject("propertyWhenOption", "ReferenceExpressionPropertyDefault") { /* custom SyntaxAnalyser */ assignment("refersTo", "child[3]") }
                    createObject("propertyWhenElse", "ReferenceExpressionPropertyDefault") { /* custom SyntaxAnalyser */ assignment("refersTo", "child[3]") }
                    createObject("collectionReferenceExpression", "ReferenceExpressionCollectionDefault") { /* custom SyntaxAnalyser */ assignment("ofType", "child[2]") }
                    transToListOf("ofType", "PossiblyQualifiedName", "child[1]")
                    transToListOf("typeReferences", "PossiblyQualifiedName", "children")
                    transRule("possiblyQualifiedTypeReference", "PossiblyQualifiedName", "child[0]")
                    transRule("possiblyQualifiedName", "PossiblyQualifiedName", "children")
                }
            }
        }
    }

    override val crossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            // TypeDefinition is the type of the types in a context from a types domain (contextFromTypesDomain)
            declarationsFor("${NAMESPACE_NAME}.reference.asm") {
                reference("ScopeDefinitionDefault") { property("scopeForType", listOf("TypeDefinition"), null) }
                reference("IdentifiableDefault") { property("typeDefinition", listOf("TypeDefinition"), null) }
                reference("GlobalIdentifiableDefault") { property("typeDefinition", listOf("TypeDefinition"), null) }
                reference("ScopeImportDefault") { property("ofType", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("ReferenceDefinitionDefault") { property("inType", listOf("TypeDefinition"), null) }
                reference("ReferenceExpressionPropertyDefault") { property("refersTo", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("ReferenceExpressionCollectionDefault") { property("ofType", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("TypeGroupDefault") { property("typeDefinition", listOf("TypeDefinition"), null) }
            }
        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME,  sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglExpressions.NAME)
                }
            }
        }
    }

    override val formatDomain by lazy {
        formatDomain(NAME) {
//            TODO("not implemented")
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val defaultTargetGrammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule = "unit"

    override val syntaxAnalyser by lazy { ReferencesSyntaxAnalyser() }
    override val semanticAnalyser by lazy { ReferencesSemanticAnalyser() }
    override val completionProvider by lazy { ReferencesCompletionProvider() }


    const val formatterStr = """
@TODO
References -> when {
    referenceDefinitions.isEmpty -> "references { }"
    else -> "
      references {
        referenceDefinitions
      }
    "
}
ReferenceDefinitions -> [referenceDefinition / '\n']
ReferenceDefinition -> "in §typeReference property §propertyReference refers-to §typeReferences"
    """

}