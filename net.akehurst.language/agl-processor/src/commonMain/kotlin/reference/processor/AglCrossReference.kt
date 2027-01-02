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
import net.akehurst.language.reference.asm.*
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
            
                override definition = 'references' IDENTIFIER extends? '{' rootDeclaration* scope* referenceDefinition* '}' ;
                extends = ':' [possiblyQualifiedName / ',']+ ;
                override = 'override' ;
                rootDeclaration = globalPrefix | typeGroup | globalIdentifiable | identifiable | referTo | sharedDeclaration | importIntoScope ;
                globalPrefix = 'global-prefix' STRING ;
                globalIdentifiable = override? 'globally-identify' possiblyQualifiedTypeReference 'by' expression ;
                typeGroup = override? 'type-union' possiblyQualifiedName '=' typeReferences ;
                scope = override? 'scope' possiblyQualifiedTypeReference '{' scopeItem* scopeImport* '}' ;
                scopeItem = identifiable | referTo ;
                identifiable = override? 'identify' shared? possiblyQualifiedTypeReference 'by' expression ;
                shared = 'shared' ;
                sharedDeclaration = 'shared' possiblyQualifiedTypeReference ;
                referTo = override? 'refer-to' possiblyQualifiedTypeReference 'by' identifyingExpressions inScope? visibility? aliasFor? entry? ;
                identifyingExpressions = [expression / '|']+ ;
                inScope = 'in-scope' expression ;
                visibility = 'visibility' expression ;
                aliasFor = 'alias-for' rootOrNavigation ;
                entry = 'entry' expression ;
                scopeImport = importDefinition | inheritDefinition | inheritNamedDefinition | inheritByPositionDefinition ;
                importDefinition = 'import' scopeForall? importKind rootOrNavigation recursive? visibility? condition? ;
                scopeForall = 'forall' rootOrNavigation ofType? ;
                importKind = 'members-of' | 'element' | 'entry' ;
                importIntoScope = 'import-into-scope' possiblyQualifiedTypeReference importKind rootOrNavigation recursive? visibility? condition? ;
                recursive = 'recursive' expression ;
                inheritDefinition = 'inherit' scopeForall? 'members-of' rootOrNavigation condition? ;
                inheritNamedDefinition = 'inherit' 'named' namedPath condition? ;
                inheritByPositionDefinition = 'inherit' 'by-position' condition? ;
                namedPath = [namedSegment / '.']+ ;
                namedSegment = IDENTIFIER | STRING ;
            
                referenceDefinition = override? 'in' possiblyQualifiedTypeReference '{' referenceExpression* '}' ;
                referenceExpression = propertyReferenceExpression | propertyReferenceWhen | collectionReferenceExpression ;
                propertyReferenceExpression = override? 'property' rootOrNavigation 'refers-to' refersToEntry? typeReferences identifiedBy? from? condition? ;
                propertyReferenceWhen = override? 'property' rootOrNavigation 'when' '{' propertyWhenItem+ '}' ;
                propertyWhenItem = propertyWhenOption | propertyWhenElse ;
                propertyWhenOption = expression '->' 'refers-to' refersToEntry? typeReferences identifiedBy? from? ;
                propertyWhenElse = 'else' '->' 'refers-to' refersToEntry? typeReferences identifiedBy? from? ;
                refersToEntry = 'entry' ;
                identifiedBy = 'by' expression ;
                condition = 'when' expression ;
                from = 'from' fromInherited? rootOrNavigation fromElse? ;
                fromInherited = 'inherited' ;
                fromElse = 'else' rootOrNavigation ;
                collectionReferenceExpression = override? 'forall' rootOrNavigation ofType? condition? '{' referenceExpression* '}' ;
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
          data CrossReferenceDomain : Domain<CrossReferenceNamespace, DeclarationsForNamespace> {
            constructor(name: SimpleName, options: OptionHolder, namespace: List<CrossReferenceNamespace>)
            val str name: SimpleName
          }
          data CrossReferenceNamespace : Namespace<DeclarationsForNamespace> {
            constructor(qualifiedName: QualifiedName, options: OptionHolder, import: List<Import>)
            val str qualifiedName: QualifiedName
          }
          data DeclarationsForNamespace : Definition<DeclarationsForNamespace> {
            constructor(namespace: CrossReferenceNamespace, name: SimpleName, extends: List<DefinitionReference<DeclarationsForNamespace>>, options: OptionHolder)
            cmp val str extends: List<DefinitionReference<DeclarationsForNamespace>>
            cmp var str typeGroup: List<TypeGroup>
            var str globalPrefix: String?
            cmp var str globalIdentifiable: List<GlobalIdentifiable>
            cmp var str sharedDeclaration: List<SharedDeclaration>
            cmp var str references: List<ReferenceDefinition>
            cmp var str scopeDefinition: List<ScopeDefinition>
            val str name: SimpleName
            ref val str namespace: CrossReferenceNamespace
            cmp val str options: OptionHolder
          }
          data GlobalIdentifiable : Formatable {
            constructor(typeDefinition: TypeDefinition, identifiedBy: Expression, isOverride: Boolean)
            ref val str typeDefinition: TypeDefinition
            cmp val str identifiedBy: Expression
            val str isOverride: Boolean
          }
          data Identifiable : Formatable {
            constructor(typeDefinition: TypeDefinition, identifiedByAlternatives: List<Expression>, visibility: Expression, aliasFor: NavigationExpression, inScope: Expression, entry: Expression, referTo: Boolean, shared: Boolean, isOverride: Boolean)
            ref val str typeDefinition: TypeDefinition
            drv identifiedBy: Expression
            cmp val str identifiedByAlternatives: List<Expression>
            cmp val str visibility: Expression?
            cmp val str aliasFor: NavigationExpression?
            cmp val str inScope: Expression?
            cmp val str entry: Expression?
            val str referTo: Boolean
            val str shared: Boolean
            val str isOverride: Boolean
          }
          data SharedDeclaration : Formatable {
            constructor(typeDefinition: TypeDefinition)
            ref val str typeDefinition: TypeDefinition
          }
          data ReferenceDefinition : Formatable {
            constructor(inType: TypeDefinition, referenceExpressionList: List<ReferenceExpression>)
            ref val str inType: TypeDefinition
            cmp var str referenceExpressionList: List<ReferenceExpression>
          }
          data ReferenceExpressionCollection : ReferenceExpression {
            constructor(expression: Expression, ofType: List<TypeDefinition>, referenceExpressionList: List<ReferenceExpression>, condition: Expression)
            cmp val str expression: Expression
            ref val str ofType: List<TypeDefinition>
            drv ofTypeDefinition: List<TypeDefinition>
            cmp val str condition: Expression?
            cmp var str referenceExpressionList: List<ReferenceExpression>
          }
          data ReferenceExpressionProperty : ReferenceExpression {
            constructor(referringPropertyNavigation: NavigationExpression, refersTo: List<TypeDefinition>, fromNavigation: NavigationExpression, condition: Expression, fromElseNavigation: NavigationExpression, fromInherited: Boolean, whenOptionIndex: Integer, refersToEntry: Boolean, identifiedBy: Expression, isOverride: Boolean)
            cmp val str fromNavigation: NavigationExpression?
            cmp val str fromElseNavigation: NavigationExpression?
            val str fromInherited: Boolean
            val str refersToEntry: Boolean
            cmp val str identifiedBy: Expression?
            cmp val str referringPropertyNavigation: NavigationExpression
            ref val str refersTo: List<TypeDefinition>
            drv refersToTypeDefinition: List<TypeDefinition>
            cmp val str condition: Expression?
            val str whenOptionIndex: Integer
            val str isOverride: Boolean
          }
          data ReferenceExpressionPropertyWhen : ReferenceExpression {
            constructor(referringPropertyNavigation: NavigationExpression, option: List<ReferenceWhenOption>, isOverride: Boolean)
            cmp val str referringPropertyNavigation: NavigationExpression
            cmp val str option: List<ReferenceWhenOption>
            val str isOverride: Boolean
          }
          data ReferenceWhenOption : Formatable {
            constructor(condition: Expression, refersTo: List<TypeDefinition>, fromNavigation: NavigationExpression, fromElseNavigation: NavigationExpression, fromInherited: Boolean, refersToEntry: Boolean, identifiedBy: Expression)
            cmp val str condition: Expression?
            ref val str refersTo: List<TypeDefinition>
            drv refersToTypeDefinition: List<TypeDefinition>
            cmp val str fromNavigation: NavigationExpression?
            cmp val str fromElseNavigation: NavigationExpression?
            val str fromInherited: Boolean
            val str refersToEntry: Boolean
            cmp val str identifiedBy: Expression?
          }
          data ScopeDefinition : Formatable {
            constructor(scopeForType: TypeDefinition)
            ref val str scopeForType: TypeDefinition
            cmp var str identifiables: List<Identifiable>
            cmp var str scopeImports: List<ScopeImport>
          }
          data ScopeImport : Formatable {
            constructor(kind: ScopeImportKind, elements: Expression, ofType: List<TypeDefinition>, target: NavigationExpression, recursive: Expression, visibility: Expression, condition: Expression, named: List<String>, intoScope: Boolean, byPosition: Boolean)
            val str kind: ScopeImportKind
            cmp val str elements: Expression
            ref val str ofType: List<TypeDefinition>
            drv ofTypeDefinition: List<TypeDefinition>
            cmp val str target: NavigationExpression
            cmp val str recursive: Expression?
            cmp val str visibility: Expression?
            cmp val str condition: Expression?
            val str named: List<String>?
            val str intoScope: Boolean
            val str byPosition: Boolean
          }
          data TypeGroup {
            constructor(name: SimpleName, typeDefinition: List<TypeDefinition>, isOverride: Boolean, overriddenName: PossiblyQualifiedName)
            val str name: SimpleName
            ref val str typeDefinition: List<TypeDefinition>
            val str isOverride: Boolean
            cmp val str overriddenName: PossiblyQualifiedName
          }
          enum ScopeImportKind { IMPORT_MEMBERS, IMPORT_ELEMENT, IMPORT_ENTRY, INHERIT }
          interface ReferenceExpression : Formatable {
            
          }
    """.trimIndent()

    override val kompositeString = """
        namespace net.akehurst.language.reference.api
            interface DeclarationsForNamespace {
                cmp extends
                cmp scopeDefinition
                cmp references
                cmp options
                cmp typeGroup
                cmp globalIdentifiable
                cmp sharedDeclaration
            }
            interface GlobalIdentifiable {
                cmp identifiedBy
            }
            
            interface ScopeDefinition {
                cmp identifiables
                cmp scopeImports
            }
            interface Identifiable {
                cmp identifiedByAlternatives
                cmp visibility
                cmp aliasFor
                cmp inScope
                cmp entry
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
            interface ReferenceExpressionPropertyWhen {
                cmp referringPropertyNavigation
                cmp option
            }
            interface ReferenceWhenOption {
                cmp condition
                cmp fromNavigation
                cmp fromElseNavigation
                cmp identifiedBy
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
        namespace ${NAMESPACE_NAME}.reference
          references api {
            refer-to TypeDefinition by name.value
            refer-to TypeGroup by name.value
            in ScopeDefinition {
              property scopeForType refers-to TypeDefinition
            }
            in Identifiable {
              property typeDefinition refers-to TypeDefinition
            }
            in GlobalIdentifiable {
              property typeDefinition refers-to TypeDefinition
            }
            in ScopeImport {
              property ofType refers-to TypeDefinition | TypeGroup
            }
            in ReferenceDefinition {
              property inType refers-to TypeDefinition
            }
            in ReferenceExpressionProperty {
              property refersTo refers-to TypeDefinition | TypeGroup
            }
            in ReferenceWhenOption {
              property refersTo refers-to TypeDefinition | TypeGroup
            }
            in ReferenceExpressionCollection {
              property ofType refers-to TypeDefinition | TypeGroup
            }
            in TypeGroup {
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
                    concatenation("definition", overrideKind = OverrideKind.REPLACE) {
                        lit("references"); ref("IDENTIFIER"); opt { ref("extends") }; lit("{")
                        lst(0, -1) { ref("rootDeclaration") }; lst(0, -1) { ref("scope") }; lst(0, -1) { ref("referenceDefinition") }
                        lit("}")
                    }
                    concatenation("extends") { lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") } }
                    concatenation("override") { lit("override") }
                    choice("rootDeclaration") {
                        ref("globalPrefix")
                        ref("typeGroup")
                        ref("globalIdentifiable")
                        ref("identifiable")
                        ref("referTo")
                        ref("sharedDeclaration")
                        ref("importIntoScope")
                    }
                    concatenation("globalPrefix") { lit("global-prefix"); ref("STRING") }
                    concatenation("globalIdentifiable") { opt { ref("override") }; lit("globally-identify"); ref("possiblyQualifiedTypeReference"); lit("by"); ref("expression") }
                    concatenation("typeGroup") { opt { ref("override") }; lit("type-union"); ref("possiblyQualifiedName"); lit("="); ref("typeReferences") }
                    concatenation("scope") {
                        opt { ref("override") }; lit("scope"); ref("possiblyQualifiedTypeReference"); lit("{"); lst(0, -1) { ref("scopeItem") }; lst(0, -1) { ref("scopeImport") }; lit("}")
                    }
                    choice("scopeItem") { ref("identifiable"); ref("referTo") }
                    concatenation("identifiable") {
                        opt { ref("override") }; lit("identify"); opt { ref("shared") }; ref("possiblyQualifiedTypeReference"); lit("by"); ref("expression")
                    }
                    concatenation("shared") { lit("shared") }
                    concatenation("sharedDeclaration") { lit("shared"); ref("possiblyQualifiedTypeReference") }
                    concatenation("referTo") {
                        opt { ref("override") }; lit("refer-to"); ref("possiblyQualifiedTypeReference"); lit("by"); ref("identifyingExpressions"); opt { ref("inScope") }; opt { ref("visibility") }; opt { ref("aliasFor") }; opt { ref("entry") }
                    }
                    separatedList("identifyingExpressions", 1, -1) { ref("expression"); lit("|") }
                    concatenation("inScope") { lit("in-scope"); ref("expression") }
                    concatenation("visibility") { lit("visibility"); ref("expression") }
                    concatenation("aliasFor") { lit("alias-for"); ref("rootOrNavigation") }
                    concatenation("entry") { lit("entry"); ref("expression") }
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
                        lit("entry")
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
                    concatenation("referenceDefinition") {
                        opt { ref("override") }; lit("in"); ref("possiblyQualifiedTypeReference"); lit("{"); lst(0, -1) { ref("referenceExpression") }; lit("}")
                    }
                    choice("referenceExpression") {
                        ref("propertyReferenceExpression")
                        ref("propertyReferenceWhen")
                        ref("collectionReferenceExpression")
                    }
                    concatenation("propertyReferenceWhen") {
                        opt { ref("override") }; lit("property"); ref("rootOrNavigation"); lit("when"); lit("{"); lst(1, -1) { ref("propertyWhenItem") }; lit("}")
                    }
                    // 'else' is also an expression (a navigation), last option wins, so 'else -> ...' is a propertyWhenElse
                    choice("propertyWhenItem") {
                        ref("propertyWhenOption")
                        ref("propertyWhenElse")
                    }
                    concatenation("propertyWhenOption") {
                        ref("expression"); lit("->"); lit("refers-to"); opt { ref("refersToEntry") }; ref("typeReferences"); opt { ref("identifiedBy") }; opt { ref("from") }
                    }
                    concatenation("propertyWhenElse") {
                        lit("else"); lit("->"); lit("refers-to"); opt { ref("refersToEntry") }; ref("typeReferences"); opt { ref("identifiedBy") }; opt { ref("from") }
                    }
                    concatenation("propertyReferenceExpression") {
                        opt { ref("override") }; lit("property"); ref("rootOrNavigation"); lit("refers-to"); opt { ref("refersToEntry") }; ref("typeReferences"); opt { ref("identifiedBy") }; opt { ref("from") }; opt { ref("condition") }
                    }
                    concatenation("identifiedBy") { lit("by"); ref("expression") }
                    concatenation("refersToEntry") { lit("entry") }
                    concatenation("condition") { lit("when"); ref("expression") }
                    concatenation("from") { lit("from"); opt { ref("fromInherited") }; ref("rootOrNavigation"); opt { ref("fromElse") } }
                    concatenation("fromInherited") { lit("inherited") }
                    concatenation("fromElse") { lit("else"); ref("rootOrNavigation") }
                    concatenation("collectionReferenceExpression") {
                        opt { ref("override") }; lit("forall"); ref("rootOrNavigation"); opt { ref("ofType") }; opt { ref("condition") }; lit("{"); lst(0, -1) { ref("referenceExpression") }; lit("}")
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
            // David 22 Dec 2026: one type per Kotlin interface, a concrete one is a data type whose implementation is the Kotlin class that implements it
            namespace("net.akehurst.language.reference.api", listOf("net.akehurst.language.base.api", "std", "net.akehurst.language.expressions.api", "net.akehurst.language.types.api")) {
                data("ScopeDefinition", ScopeDefinitionDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "scopeForType", "TypeDefinition", false, kotlinHoldsReference = true)
                    propertyOf(setOf(VAR, CMP, STR), "identifiables", "List", false){
                        typeArgument("Identifiable")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "scopeImports", "List", false){
                        typeArgument("ScopeImport")
                    }
                    constructor_ {
                        parameter(setOf(), "scopeForType", "TypeDefinition")
                    }
                }
                enum("ScopeImportKind", listOf("IMPORT_MEMBERS", "IMPORT_ELEMENT", "IMPORT_ENTRY", "INHERIT"))
                data("ScopeImport", ScopeImportDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, STR), "kind", "ScopeImportKind", false)
                    propertyOf(setOf(VAL, CMP, STR), "elements", "Expression", false)
                    propertyOf(setOf(VAL, REF, STR), "ofType", "List", false, kotlinHoldsReference = true){
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, DER), "ofTypeDefinition", "List", false){
                        typeArgument("TypeDefinition")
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
                    constructor_ {
                        parameter(setOf(), "kind", "ScopeImportKind")
                        parameter(setOf(), "elements", "Expression")
                        parameter(setOf(), "ofType", "List") { typeArgument("TypeDefinition") }
                        parameter(setOf(), "target", "NavigationExpression")
                        parameter(setOf(), "recursive", "Expression")
                        parameter(setOf(), "visibility", "Expression")
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "named", "List") { typeArgument("String") }
                        parameter(setOf(), "intoScope", "Boolean")
                        parameter(setOf(), "byPosition", "Boolean")
                    }
                }
                data("ReferenceExpressionProperty", ReferenceExpressionPropertyDefault::class) {
                    supertype("ReferenceExpression")
                    propertyOf(setOf(VAL, CMP, STR), "fromNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "fromElseNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, STR), "fromInherited", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "refersToEntry", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "referringPropertyNavigation", "NavigationExpression", false)
                    propertyOf(setOf(VAL, REF, STR), "refersTo", "List", false, kotlinHoldsReference = true){
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, DER), "refersToTypeDefinition", "List", false){
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, STR), "whenOptionIndex", "Integer", false)
                    propertyOf(setOf(VAL, STR), "isOverride", "Boolean", false)
                    constructor_ {
                        parameter(setOf(), "referringPropertyNavigation", "NavigationExpression")
                        parameter(setOf(), "refersTo", "List") { typeArgument("TypeDefinition") }
                        parameter(setOf(), "fromNavigation", "NavigationExpression")
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "fromElseNavigation", "NavigationExpression")
                        parameter(setOf(), "fromInherited", "Boolean")
                        parameter(setOf(), "whenOptionIndex", "Integer")
                        parameter(setOf(), "refersToEntry", "Boolean")
                        parameter(setOf(), "identifiedBy", "Expression")
                        parameter(setOf(), "isOverride", "Boolean")
                    }
                }
                data("ReferenceExpressionPropertyWhen", ReferenceExpressionPropertyWhenDefault::class) {
                    supertype("ReferenceExpression")
                    propertyOf(setOf(VAL, CMP, STR), "referringPropertyNavigation", "NavigationExpression", false)
                    propertyOf(setOf(VAL, CMP, STR), "option", "List", false) {
                        typeArgument("ReferenceWhenOption")
                    }
                    propertyOf(setOf(VAL, STR), "isOverride", "Boolean", false)
                    constructor_ {
                        parameter(setOf(), "referringPropertyNavigation", "NavigationExpression")
                        parameter(setOf(), "option", "List") { typeArgument("ReferenceWhenOption") }
                        parameter(setOf(), "isOverride", "Boolean")
                    }
                }
                data("ReferenceWhenOption", ReferenceWhenOptionDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAL, REF, STR), "refersTo", "List", false, kotlinHoldsReference = true) {
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, DER), "refersToTypeDefinition", "List", false) {
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "fromNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "fromElseNavigation", "NavigationExpression", true)
                    propertyOf(setOf(VAL, STR), "fromInherited", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "refersToEntry", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", true)
                    constructor_ {
                        parameter(setOf(), "condition", "Expression")
                        parameter(setOf(), "refersTo", "List") { typeArgument("TypeDefinition") }
                        parameter(setOf(), "fromNavigation", "NavigationExpression")
                        parameter(setOf(), "fromElseNavigation", "NavigationExpression")
                        parameter(setOf(), "fromInherited", "Boolean")
                        parameter(setOf(), "refersToEntry", "Boolean")
                        parameter(setOf(), "identifiedBy", "Expression")
                    }
                }
                data("ReferenceExpressionCollection", ReferenceExpressionCollectionDefault::class) {
                    supertype("ReferenceExpression")
                    propertyOf(setOf(VAL, CMP, STR), "expression", "Expression", false)
                    propertyOf(setOf(VAL, REF, STR), "ofType", "List", false, kotlinHoldsReference = true){
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, DER), "ofTypeDefinition", "List", false){
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "condition", "Expression", true)
                    propertyOf(setOf(VAR, CMP, STR), "referenceExpressionList", "List", false){
                        typeArgument("ReferenceExpression")
                    }
                    constructor_ {
                        parameter(setOf(), "expression", "Expression")
                        parameter(setOf(), "ofType", "List") { typeArgument("TypeDefinition") }
                        parameter(setOf(), "referenceExpressionList", "List") { typeArgument("ReferenceExpression") }
                        parameter(setOf(), "condition", "Expression")
                    }
                }
                interface_("ReferenceExpression") {
                    supertype("Formatable")
                }
                data("ReferenceDefinition", ReferenceDefinitionDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "inType", "TypeDefinition", false, kotlinHoldsReference = true)
                    propertyOf(setOf(VAR, CMP, STR), "referenceExpressionList", "List", false){
                        typeArgument("ReferenceExpression")
                    }
                    constructor_ {
                        parameter(setOf(), "inType", "TypeDefinition")
                        parameter(setOf(), "referenceExpressionList", "List") { typeArgument("ReferenceExpression") }
                    }
                }
                data("Identifiable", IdentifiableDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false, kotlinHoldsReference = true)
                    // derived: the first of identifiedByAlternatives, which alone holds it (owned once)
                    propertyOf(setOf(VAL, DER), "identifiedBy", "Expression", false)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedByAlternatives", "List", false){
                        typeArgument("Expression")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "visibility", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "aliasFor", "NavigationExpression", true)
                    propertyOf(setOf(VAL, CMP, STR), "inScope", "Expression", true)
                    propertyOf(setOf(VAL, CMP, STR), "entry", "Expression", true)
                    propertyOf(setOf(VAL, STR), "referTo", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "shared", "Boolean", false)
                    propertyOf(setOf(VAL, STR), "isOverride", "Boolean", false)
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(), "identifiedByAlternatives", "List") { typeArgument("Expression") }
                        parameter(setOf(), "visibility", "Expression")
                        parameter(setOf(), "aliasFor", "NavigationExpression")
                        parameter(setOf(), "inScope", "Expression")
                        parameter(setOf(), "entry", "Expression")
                        parameter(setOf(), "referTo", "Boolean")
                        parameter(setOf(), "shared", "Boolean")
                        parameter(setOf(), "isOverride", "Boolean")
                    }
                }
                data("SharedDeclaration", SharedDeclarationDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false, kotlinHoldsReference = true)
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                    }
                }
                data("GlobalIdentifiable", GlobalIdentifiableDefault::class) {
                    supertype("Formatable")
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "TypeDefinition", false, kotlinHoldsReference = true)
                    propertyOf(setOf(VAL, CMP, STR), "identifiedBy", "Expression", false)
                    propertyOf(setOf(VAL, STR), "isOverride", "Boolean", false)
                    constructor_ {
                        parameter(setOf(), "typeDefinition", "TypeDefinition")
                        parameter(setOf(), "identifiedBy", "Expression")
                        parameter(setOf(), "isOverride", "Boolean")
                    }
                }
                data("TypeGroup", TypeGroupDefault::class) {
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "typeDefinition", "List", false, kotlinHoldsReference = true){
                        typeArgument("TypeDefinition")
                    }
                    propertyOf(setOf(VAL, STR), "isOverride", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "overriddenName", "PossiblyQualifiedName", false)
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "typeDefinition", "List") { typeArgument("TypeDefinition") }
                        parameter(setOf(), "isOverride", "Boolean")
                        parameter(setOf(), "overriddenName", "PossiblyQualifiedName")
                    }
                }
                data("DeclarationsForNamespace", DeclarationsForNamespaceDefault::class) {
                    supertype("Definition"){ ref("DeclarationsForNamespace") }
                    propertyOf(setOf(VAL, CMP, STR), "extends", "List", false) {
                        typeArgument("DefinitionReference") { typeArgument("DeclarationsForNamespace") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "typeGroup", "List", false){
                        typeArgument("TypeGroup")
                    }
                    propertyOf(setOf(VAR, STR), "globalPrefix", "String", true)
                    propertyOf(setOf(VAR, CMP, STR), "globalIdentifiable", "List", false){
                        typeArgument("GlobalIdentifiable")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "sharedDeclaration", "List", false){
                        typeArgument("SharedDeclaration")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "references", "List", false){
                        typeArgument("ReferenceDefinition")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "scopeDefinition", "List", false){
                        typeArgument("ScopeDefinition")
                    }
                    constructor_ {
                        parameter(setOf(), "namespace", "CrossReferenceNamespace")
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "extends", "List") { typeArgument("DefinitionReference") { typeArgument("DeclarationsForNamespace") } }
                        parameter(setOf(), "options", "OptionHolder")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "CrossReferenceNamespace", false)
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                data("CrossReferenceNamespace", CrossReferenceNamespaceDefault::class) {
                    supertype("Namespace"){ ref("DeclarationsForNamespace") }
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                }
                data("CrossReferenceDomain", CrossReferenceDomainDefault::class) {
                    supertype("Domain"){ ref("CrossReferenceNamespace"); ref("DeclarationsForNamespace") }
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
                    importTypes("net.akehurst.language.base.api", "net.akehurst.language.reference.api")
                    createObject("scope", "ScopeDefinition") { /* custom SyntaxAnalyser */ assignment("scopeForType", "child[2]") }
                    createObject("identifiable", "Identifiable") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[3]") }
                    createObject("referTo", "Identifiable") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[2]") }
                    createObject("sharedDeclaration", "SharedDeclaration") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[1]") }
                    createObject("globalIdentifiable", "GlobalIdentifiable") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[2]") }
                    createObject("typeGroup", "TypeGroup") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[4]") }
                    // 'forall elements of-type T' of an import or inherit
                    createObject("scopeForall", "ScopeImport") { /* custom SyntaxAnalyser */ assignment("ofType", "child[2]") }
                    createObject("importIntoScope", "ScopeImport") { /* custom SyntaxAnalyser */ assignment("ofType", "child[1]") }
                    createObject("referenceDefinition", "ReferenceDefinition") { /* custom SyntaxAnalyser */ assignment("inType", "child[2]") }
                    createObject("propertyReferenceExpression", "ReferenceExpressionProperty") { /* custom SyntaxAnalyser */ assignment("refersTo", "child[5]") }
                    createObject("propertyWhenOption", "ReferenceWhenOption") { /* custom SyntaxAnalyser */ assignment("refersTo", "child[4]") }
                    createObject("propertyWhenElse", "ReferenceWhenOption") { /* custom SyntaxAnalyser */ assignment("refersTo", "child[4]") }
                    createObject("collectionReferenceExpression", "ReferenceExpressionCollection") { /* custom SyntaxAnalyser */ assignment("ofType", "child[3]") }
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
            declarationsFor("${NAMESPACE_NAME}.reference.api") {
                referTo("TypeDefinition", "name.value")
                referTo("TypeGroup", "name.value")
                reference("ScopeDefinition") { property("scopeForType", listOf("TypeDefinition"), null) }
                reference("Identifiable") { property("typeDefinition", listOf("TypeDefinition"), null) }
                reference("GlobalIdentifiable") { property("typeDefinition", listOf("TypeDefinition"), null) }
                reference("ScopeImport") { property("ofType", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("ReferenceDefinition") { property("inType", listOf("TypeDefinition"), null) }
                reference("ReferenceExpressionProperty") { property("refersTo", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("ReferenceWhenOption") { property("refersTo", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("ReferenceExpressionCollection") { property("ofType", listOf("TypeDefinition", "TypeGroup"), null) }
                reference("TypeGroup") { property("typeDefinition", listOf("TypeDefinition"), null) }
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
