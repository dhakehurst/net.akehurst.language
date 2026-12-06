/**
 * Copyright (C) 2018 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.grammar.processor

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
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
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.regex.api.CommonRegexPatterns
import net.akehurst.language.style.api.AglStyleDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain

object AglGrammar : LanguageObjectAbstract<GrammarDomain, SentenceContext>() {
    const val OPTION_defaultGoalRule = "defaultGoalRule"
    const val OPTION_skipRequiredBetweenTokens = "skipRequiredBetweenTokens"
    /** grammar option '#scanner: Classic' (or OnDemand), a [net.akehurst.language.scanner.api.ScannerKind] name */
    const val OPTION_scanner = "scanner"
    /** grammar option '#regexEngine: AGL' (or PLATFORM), a [net.akehurst.language.regex.api.RegexEngineKind] name */
    const val OPTION_regexEngine = "regexEngine"

    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "Grammar"
    const val TYPES_API_NS_QN = "$NAMESPACE_NAME.grammar.api"
    const val TYPES_ASM_NS_QN = "$NAMESPACE_NAME.grammar.asm"

    override val identity: LanguageIdentity = LanguageIdentity("${NAMESPACE_NAME}.$NAME")

    override val extends by lazy { listOf(AglBase) }

    override val grammarString = """
        namespace $NAMESPACE_NAME
          grammar $NAME : Base {
            override namespace = 'namespace' possiblyQualifiedName option* import* grammar* ;
            grammar = 'grammar' IDENTIFIER extends? '{' option* rule+ '}' ;
            extends = ':' [possiblyQualifiedName / ',']+ ;
            rule = grammarRule | overrideRule | preferenceRule ;
            grammarRule = ruleTypeLabels IDENTIFIER '=' rhs ';' ;
            overrideRule = 'override' ruleTypeLabels IDENTIFIER overrideOperator rhs ';' ;
            overrideOperator = '==' | '=' | '+=|' ;
            ruleTypeLabels = 'skip'? 'leaf'? ;
            rhs = empty | concatenation | choice ;
            empty = /* empty */ ;
            choice = ambiguousChoice | simpleChoice ;
            ambiguousChoice = [concatenation / '||'] 2+ ;
            simpleChoice = [concatenation / '|'] 2+ ;
            concatenation = concatenationItem+ ;
            concatenationItem = simpleItemOrGroup | listOfItems ;
            simpleItemOrGroup = simpleItem | group ;
            simpleItem = terminal | nonTerminal | embedded ;
            listOfItems = simpleList | separatedList ;
            multiplicity = '*' | '+' | '?' | range ;
            range = rangeUnBraced | rangeBraced ;
            rangeUnBraced = POSITIVE_INTEGER rangeMax? ;
            rangeBraced = '{' POSITIVE_INTEGER rangeMax? '}' ;
            rangeMax = rangeMaxUnbounded | rangeMaxBounded ;
            rangeMaxUnbounded = '+' ;
            rangeMaxBounded = '..' POSITIVE_INTEGER_GT_ZERO ;
            simpleList = simpleItemOrGroup multiplicity ;
            separatedList = '[' simpleItemOrGroup '/' simpleItemOrGroup ']' multiplicity ;
            group = '(' groupedContent ')' ;
            groupedContent = concatenation | choice ;
            nonTerminal = possiblyQualifiedName ;
            embedded = possiblyQualifiedName '::' nonTerminal ;
            terminal = LITERAL | PATTERN ;
            leaf LITERAL = "${CommonRegexPatterns.LITERAL.escapedFoAgl.value}" ;
            leaf PATTERN = "${CommonRegexPatterns.PATTERN.escapedFoAgl.value}" ;
            leaf POSITIVE_INTEGER = "[0-9]+" ;
            leaf POSITIVE_INTEGER_GT_ZERO = "[1-9][0-9]*" ;
            preferenceRule = 'preference' simpleItem '{' preferenceOption+ '}' ;
            preferenceOption = spine choiceNumber? 'on' terminalList associativity ;
            choiceNumber = POSITIVE_INTEGER | CHOICE_INDICATOR ;
            terminalList = [simpleItem / ',']+ ;
            spine = [nonTerminal / '<-']+ ;
            associativity = 'left' | 'right' ;
            leaf CHOICE_INDICATOR = "EMPTY|ITEM" ;
          }
        """.trimIndent()

    override val typesString: String = """
        namespace net.akehurst.language.regex.api
          import std
          data EscapedLiteral : EscapedValue {
            constructor(value: String)
            ref val str value: String
          }
          data EscapedPattern : EscapedValue {
            constructor(value: String)
            ref val str value: String
          }
          data UnescapedLiteral : UnescapedValue {
            constructor(value: String)
            ref val str value: String
          }
          data UnescapedPattern : UnescapedValue {
            constructor(value: String)
            ref val str value: String
          }
          interface EscapedValue {
            
          }
          interface UnescapedValue {
            
          }
        namespace net.akehurst.language.grammar.api
          import std
          import net.akehurst.language.base.api
          data GrammarRuleName : PublicValueType {
            constructor(value: String)
            ref val str value: String
          }
          enum Associativity { LEFT, RIGHT }
          enum ChoiceIndicator { NONE, EMPTY, ITEM, NUMBER }
          enum OverrideKind { REPLACE, APPEND_ALTERNATIVE, SUBSTITUTION }
          enum SeparatedListKind { Flat, Left, Right }
          interface Choice : RuleItem {
            cmp var str alternative:List<RuleItem>
          }
          interface ChoiceAmbiguous : Choice {
            
          }
          interface ChoiceLongest : Choice {
            
          }
          interface Concatenation : RuleItem {
            cmp var str items:List<RuleItem>
          }
          interface ConcatenationItem : RuleItem {
            
          }
          interface Embedded : TangibleItem {
            cmp val str embeddedGrammarReference:GrammarReference
          }
          interface EmptyRule : TangibleItem {
            
          }
          interface Grammar : Definition<Grammar> {
            cmp var str extends:List<GrammarReference>
            cmp var str grammarRule:List<GrammarRule>
            cmp var str preferenceRule:List<PreferenceRule>
          }
          interface GrammarDomain : Domain<GrammarNamespace, Grammar> {
            
          }
          interface GrammarItem : Formatable {
            
          }
          interface GrammarNamespace : Namespace<Grammar> {
            
          }
          interface GrammarReference {
            
          }
          interface GrammarRule : GrammarItem {
            cmp val str rhs:RuleItem
          }
          interface Group : SimpleItem {
            cmp val str groupedContent:RuleItem
          }
          interface ListOfItems : ConcatenationItem {
            cmp val str item:RuleItem
          }
          interface NonTerminal : TangibleItem {
            cmp val str targetGrammar:GrammarReference?
          }
          interface NormalRule : GrammarRule {
            
          }
          interface OptionalItem : ConcatenationItem {
            cmp val str item:RuleItem
          }
          interface OverrideRule : GrammarRule {
            
          }
          interface PreferenceOption : Formatable {
            
          }
          interface PreferenceRule : GrammarItem {
            cmp var str optionList:List<PreferenceOption>
          }
          interface RuleItem {
            
          }
          interface SeparatedList : ListOfItems {
            cmp val str separator:RuleItem
          }
          interface SimpleItem : ConcatenationItem {
            
          }
          interface SimpleList : ListOfItems {
            
          }
          interface Spine {
            
          }
          interface TangibleItem : SimpleItem {
            
          }
          interface Terminal : TangibleItem {
            
          }
        namespace net.akehurst.language.grammar.asm
          import net.akehurst.language.grammar.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.base.asm
          import net.akehurst.language.regex.api
          data ChoiceAbstract : Choice, RuleItemAbstract {
            constructor(alternative: List)
            cmp var str alternative: List<RuleItem>
          }
          data ChoiceAmbiguousDefault : ChoiceAbstract, ChoiceAmbiguous {
            constructor(alternative: List)
            cmp var str alternative: List<RuleItem>
          }
          data ChoiceLongestDefault : ChoiceAbstract, ChoiceLongest {
            constructor(alternative: List)
            cmp var str alternative: List<RuleItem>
          }
          data ConcatenationDefault : Concatenation, RuleItemAbstract {
            constructor(items: List)
            cmp var str items: List<RuleItem>
          }
          data ConcatenationItemAbstract : ConcatenationItem, RuleItemAbstract {
            constructor()
          }
          data EmbeddedDefault : Embedded, TangibleItemAbstract {
            constructor(embeddedGoalName: GrammarRuleName, embeddedGrammarReference: GrammarReference)
            cmp val str embeddedGoalName: GrammarRuleName
            cmp val str embeddedGrammarReference: GrammarReference
          }
          data EmptyRuleDefault : EmptyRule, TangibleItemAbstract {
            constructor()
          }
          data GrammarAbstract : Grammar {
            constructor(namespace: GrammarNamespace, name: SimpleName, options: OptionHolder)
            cmp var str extends: List<GrammarReference>
            cmp var str grammarRule: List<GrammarRule>
            cmp val str name: SimpleName
            ref val str namespace: GrammarNamespace
            cmp val str options: OptionHolder
            cmp var str preferenceRule: List<PreferenceRule>
          }
          data GrammarDefault : GrammarAbstract {
            constructor(namespace: GrammarNamespace, name: SimpleName, options: OptionHolder)
          }
          data GrammarDefaultKt {
            
          }
          data GrammarDomainDefault : DomainAbstract<GrammarNamespace, Grammar>, GrammarDomain {
            constructor(name: SimpleName, options: OptionHolder, namespace: List)
            cmp val str name: SimpleName
          }
          data GrammarItemAbstract : GrammarItem {
            constructor()
          }
          data GrammarNamespaceDefault : GrammarNamespace, NamespaceAbstract<Grammar> {
            constructor(qualifiedName: QualifiedName, options: OptionHolder, import: List)
            cmp val str qualifiedName: QualifiedName
          }
          data GrammarReferenceDefault : GrammarReference {
            constructor(localNamespace: Namespace, nameOrQName: PossiblyQualifiedName)
            ref val str localNamespace: Namespace<Grammar>
            ref val str nameOrQName: PossiblyQualifiedName
            ref var str resolved: Grammar
          }
          data GrammarRuleAbstract : GrammarItemAbstract, GrammarRule {
            constructor()
          }
          data GroupDefault : Group, SimpleItemAbstract {
            constructor(groupedContent: RuleItem)
            cmp val str groupedContent: RuleItem
          }
          data ListOfItemsAbstract : ConcatenationItemAbstract, ListOfItems {
            constructor()
          }
          data NonTerminalDefault : NonTerminal, TangibleItemAbstract {
            constructor(targetGrammar: GrammarReference?, ruleReference: GrammarRuleName)
            cmp val str ruleReference: GrammarRuleName
            cmp val str targetGrammar: GrammarReference?
          }
          data NormalRuleDefault : GrammarRuleAbstract, NormalRule {
            constructor(grammar: Grammar, name: GrammarRuleName, isSkip: Boolean, isLeaf: Boolean)
            ref val str grammar: Grammar
            ref val str isLeaf: Boolean
            ref val str isOverride: Boolean
            ref val str isSkip: Boolean
            cmp val str name: GrammarRuleName
            cmp var str rhs: RuleItem
          }
          data OptionalItemDefault : ConcatenationItemAbstract, OptionalItem {
            constructor(item: RuleItem)
            cmp val str item: RuleItem
          }
          data OverrideRuleDefault : GrammarRuleAbstract, OverrideRule {
            constructor(grammar: Grammar, name: GrammarRuleName, isSkip: Boolean, isLeaf: Boolean, overrideKind: OverrideKind)
            ref val str grammar: Grammar
            ref val str isLeaf: Boolean
            ref val str isOverride: Boolean
            ref val str isSkip: Boolean
            cmp val str name: GrammarRuleName
            cmp var str overriddenRhs: RuleItem
            ref val str overrideKind: OverrideKind
            cmp val str rhs: RuleItem
          }
          data PreferenceOptionDefault : PreferenceOption {
            constructor(spine: Spine, choiceIndicator: ChoiceIndicator, choiceNumber: Integer, onTerminals: List, associativity: Associativity)
            ref val str associativity: Associativity
            ref val str choiceIndicator: ChoiceIndicator
            ref val str choiceNumber: Integer
            ref var str onTerminals: List<SimpleItem>
            ref val str spine: Spine
          }
          data PreferenceRuleDefault : GrammarItemAbstract, PreferenceRule {
            constructor(grammar: Grammar, forItem: SimpleItem, optionList: List)
            ref val str forItem: SimpleItem
            ref val str grammar: Grammar
            cmp var str optionList: List<PreferenceOption>
          }
          data RuleItemAbstract : RuleItem {
            constructor()
            ref var str index: List<Integer>
          }
          data SeparatedListDefault : ListOfItemsAbstract, SeparatedList {
            constructor(min: Integer, max: Integer, item: RuleItem, separator: RuleItem)
            cmp val str item: RuleItem
            ref val str max: Integer
            ref val str min: Integer
            cmp val str separator: RuleItem
          }
          data SimpleItemAbstract : ConcatenationItemAbstract, SimpleItem {
            constructor()
          }
          data SimpleListDefault : ListOfItemsAbstract, SimpleList {
            constructor(min: Integer, max: Integer, item: RuleItem)
            cmp val str item: RuleItem
            ref val str max: Integer
            ref val str min: Integer
          }
          data SpineDefault : Spine {
            constructor(parts: List)
            ref var str parts: List<NonTerminal>
          }
          data TangibleItemAbstract : SimpleItemAbstract, TangibleItem {
            constructor()
          }
          data TerminalDefault : TangibleItemAbstract, Terminal {
            constructor(escapedValue: EscapedValue, isPattern: Boolean)
            cmp val str escapedValue: EscapedValue
            ref val str id: String
            ref val str isPattern: Boolean
          }
    """.trimIndent()

    override val kompositeString = """
        namespace $NAMESPACE_NAME.grammar.api
            interface Grammar {
                cmp extends
                cmp options
                cmp grammarRule
                cmp preferenceRule
            }
            interface GrammarRule {
                cmp rhs
            }
            interface OverrideRule {
                cmp overridenRhs
            }
            interface PreferenceRule {
                cmp optionList
            }
            interface Choice {
                cmp alternative
            }
            interface Concatenation {
                cmp items
            }
            interface OptionalItem {
                cmp item
            }
            interface ListOfItems {
                cmp item
            }
            interface SeparatedList {
                cmp separator
            }
            interface Group {
                cmp groupedContent
            }
            interface NonTerminal {
                cmp targetGrammar
            }
            interface Embedded {
                cmp embeddedGrammarReference
            }
        """.trimIndent()

    override val asmTransformString: String = """
        namespace $NAMESPACE_NAME
          asm-transform Grammar {
            import-types net.akehurst.language.grammar.api
            import-types net.akehurst.language.grammar.asm
            unit: GrammarDomain() {

            }
          }
    """.trimIndent()

    override val crossReferenceString: String = """
        namespace $NAMESPACE_NAME

    """

    override val styleString: String = """
        namespace $NAMESPACE_NAME
          styles $NAME : ${AglBase.NAME} {
            LITERAL {
              foreground: blue;
            }
            PATTERN {
              foreground: darkblue;
            }
          }
      """.trimIndent()

    override val formatString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain: GrammarDomain by lazy {
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    extendsGrammar(AglBase.defaultTargetGrammar.selfReference)
                    concatenation("namespace", overrideKind = OverrideKind.REPLACE) {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("grammar") }
                    }
                    concatenation("grammar") {
                        lit("grammar"); ref("IDENTIFIER"); opt { ref("extends") }; lit("{")
                        lst(0, -1) { ref("option") }
                        lst(1, -1) { ref("rule") }
                        lit("}")
                    }
                    concatenation("extends") {
                        lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") }
                    }
                    choice("rule") {
                        ref("grammarRule")
                        ref("overrideRule")
                        ref("preferenceRule")
                    }
                    concatenation("grammarRule") {
                        ref("ruleTypeLabels"); ref("IDENTIFIER"); lit("="); ref("rhs"); lit(";")
                    }
                    concatenation("overrideRule") {
                        lit("override"); ref("ruleTypeLabels"); ref("IDENTIFIER"); ref("overrideOperator"); ref("rhs"); lit(";")
                    }
                    choice("overrideOperator") {
                        lit("==")
                        lit("=")
                        lit("+=|")
                    }
                    concatenation("ruleTypeLabels") {
                        opt { lit("skip") }; opt { lit("leaf") }
                    }
                    choice("rhs") {
                        ref("empty");
                        ref("concatenation")
                        ref("choice")
                    }
                    empty("empty")
                    choice("choice") {
                        ref("ambiguousChoice")
                        ref("simpleChoice")
                    }
                    separatedList("ambiguousChoice", 2, -1) { ref("concatenation"); lit("||") }
                    separatedList("simpleChoice", 2, -1) { ref("concatenation"); lit("|") }
                    list("concatenation", 1, -1) { ref("concatenationItem") }
                    choice("concatenationItem") {
                        ref("simpleItemOrGroup")
                        ref("listOfItems")
                    }
                    choice("simpleItemOrGroup") {
                        ref("simpleItem")
                        ref("group")
                    }
                    choice("simpleItem") {
                        ref("terminal")
                        ref("nonTerminal")
                        ref("embedded")
                    }
                    choice("listOfItems") {
                        ref("simpleList")
                        ref("separatedList")
                        // TODO: Associative lists ?
                    }
                    choice("multiplicity") {
                        lit("*")
                        lit("+")
                        lit("?")
                        ref("range")
                    }
                    choice("range") {
                        ref("rangeUnBraced")
                        ref("rangeBraced")
                    }
                    concatenation("rangeUnBraced") {
                        ref("POSITIVE_INTEGER"); opt { ref("rangeMax") }
                    }
                    concatenation("rangeBraced") {
                        lit("{"); ref("POSITIVE_INTEGER"); opt { ref("rangeMax") }; lit("}")
                    }
                    choice("rangeMax") {
                        ref("rangeMaxUnbounded")
                        ref("rangeMaxBounded")
                    }
                    concatenation("rangeMaxUnbounded") { lit("+") }
                    concatenation("rangeMaxBounded") {
                        lit(".."); ref("POSITIVE_INTEGER_GT_ZERO")
                    }
                    concatenation("simpleList") {
                        ref("simpleItemOrGroup"); ref("multiplicity")
                    }
                    concatenation("separatedList") {
                        lit("["); ref("simpleItemOrGroup"); lit("/"); ref("simpleItemOrGroup"); lit("]"); ref("multiplicity")
                    }
                    concatenation("group") {
                        lit("("); ref("groupedContent"); lit(")")
                    }
                    choice("groupedContent") {
                        ref("concatenation")
                        ref("choice")
                    }
                    concatenation("nonTerminal") { ref("possiblyQualifiedName") }
                    concatenation("embedded") {
                        ref("possiblyQualifiedName"); lit("::"); ref("nonTerminal")
                    }
                    choice("terminal") {
                        ref("LITERAL")
                        ref("PATTERN")
                    }
                    concatenation("LITERAL", isLeaf = true) { pat(CommonRegexPatterns.LITERAL.value) }
                    concatenation("PATTERN", isLeaf = true) { pat(CommonRegexPatterns.PATTERN.value) }
                    concatenation("POSITIVE_INTEGER", isLeaf = true) { pat("[0-9]+") }
                    concatenation("POSITIVE_INTEGER_GT_ZERO", isLeaf = true) { pat("[1-9][0-9]*") }

                    concatenation("preferenceRule") {
                        lit("preference"); ref("simpleItem"); lit("{")
                        lst(1, -1) { ref("preferenceOption") }
                        lit("}")
                    }
                    concatenation("preferenceOption") {
                        ref("spine"); opt { ref("choiceNumber") }; lit("on"); ref("terminalList"); ref("associativity")
                    }
                    choice("choiceNumber") {
                        concat { ref("POSITIVE_INTEGER") }
                        concat { ref("CHOICE_INDICATOR") }
                    }
                    separatedList("terminalList", 1, -1) { ref("simpleItem"); lit(",") }
                    separatedList("spine", 1, -1) { ref("nonTerminal"); lit("<-") }
                    choice("associativity") {
                        lit("left")
                        lit("right")
                    }
                    concatenation("CHOICE_INDICATOR", isLeaf = true) { pat("EMPTY|ITEM") }
                }
            }
        }
    }

    /** implemented as kotlin classes **/
    override val typesDomain: TypesDomain by lazy {
        //TODO: GrammarTypeNamespace?
        typesDomain("Grammar", true, AglBase.typesDomain.namespace) {
            // escaped/unescaped values from agl-regex, used by Terminal (and Matchable)
            namespace("net.akehurst.language.regex.api", listOf("std")) {
                interface_("EscapedValue") {}
                interface_("UnescapedValue") {}
                data("EscapedPattern") {
                    supertype("EscapedValue")
                    constructor_ { parameter(setOf(), "value", "String", false) }
                    propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
                data("UnescapedPattern") {
                    supertype("UnescapedValue")
                    constructor_ { parameter(setOf(), "value", "String", false) }
                    propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
                data("EscapedLiteral") {
                    supertype("EscapedValue")
                    constructor_ { parameter(setOf(), "value", "String", false) }
                    propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
                data("UnescapedLiteral") {
                    supertype("UnescapedValue")
                    constructor_ { parameter(setOf(), "value", "String", false) }
                    propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
            }
            grammarTypeNamespace(TYPES_API_NS_QN, listOf("std", "net.akehurst.language.base.api")) {
                enum("SeparatedListKind", listOf("Flat", "Left", "Right"))
                enum("OverrideKind", listOf("REPLACE", "APPEND_ALTERNATIVE", "SUBSTITUTION"))
                enum("Associativity", listOf("LEFT", "RIGHT"))
                enum("ChoiceIndicator", listOf("NONE", "EMPTY", "ITEM", "NUMBER"))
                // TODO: value classes don't work (fully) in js and wasm
                data("GrammarRuleName") {
                    supertype("PublicValueType")
                    constructor_ {
                        parameter(setOf(), "value", "String")
                    }
                    propertyOf(setOf(VAL, REF, STR), "value", "String", false)
                }
                interface_("Terminal") {
                    supertype("TangibleItem")
                }
                interface_("TangibleItem") {
                    supertype("SimpleItem")
                }
                interface_("Spine") {

                }
                interface_("SimpleList") {
                    supertype("ListOfItems")
                }
                interface_("SimpleItem") {
                    supertype("ConcatenationItem")
                }
                interface_("SeparatedList") {
                    supertype("ListOfItems")
                    propertyOf(setOf(VAL, CMP, STR), "separator", "RuleItem", false)
                }
                interface_("RuleItem") {

                }
                interface_("PreferenceRule") {
                    supertype("GrammarItem")
                    propertyOf(setOf(VAR, CMP, STR), "optionList", "List", false) {
                        typeArgument("PreferenceOption")
                    }
                }
                interface_("PreferenceOption") {
                    supertype("Formatable")
                }
                interface_("OverrideRule") {
                    supertype("GrammarRule")
                }
                interface_("OptionalItem") {
                    supertype("ConcatenationItem")
                    propertyOf(setOf(VAL, CMP, STR), "item", "RuleItem", false)
                }
                interface_("NormalRule") {
                    supertype("GrammarRule")
                }
                interface_("NonTerminal") {
                    supertype("TangibleItem")
                    propertyOf(setOf(VAL, CMP, STR), "targetGrammar", "GrammarReference", true)
                }
                interface_("ListOfItems") {
                    supertype("ConcatenationItem")
                    propertyOf(setOf(VAL, CMP, STR), "item", "RuleItem", false)
                }
                interface_("Group") {
                    supertype("SimpleItem")
                    propertyOf(setOf(VAL, CMP, STR), "groupedContent", "RuleItem", false)
                }
                interfaceFor("grammarRule", "GrammarRule") {
                    supertype("GrammarItem")
                    propertyOf(setOf(VAL, CMP, STR), "rhs", "RuleItem", false)
                }
                interface_("GrammarReference") {

                }
                interface_("GrammarNamespace") {
                    supertype("Namespace") { ref("Grammar") }
                }
                interface_("GrammarDomain") {
                    supertype("Domain") { ref("GrammarNamespace"); ref("Grammar") }
                }
                interface_("GrammarItem") {
                    supertype("Formatable")
                }
                interface_("Grammar") {
                    supertype("Definition") { ref("Grammar") }
                    propertyOf(setOf(VAR, CMP, STR), "extends", "List", false) {
                        typeArgument("GrammarReference")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "grammarRule", "List", false) {
                        typeArgument("GrammarRule")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "preferenceRule", "List", false) {
                        typeArgument("PreferenceRule")
                    }
                }
                interface_("EmptyRule") {
                    supertype("TangibleItem")
                }
                interface_("Embedded") {
                    supertype("TangibleItem")
                    propertyOf(setOf(VAL, CMP, STR), "embeddedGrammarReference", "GrammarReference", false)
                }
                interface_("ConcatenationItem") {
                    supertype("RuleItem")
                }
                interface_("Concatenation") {
                    supertype("RuleItem")
                    propertyOf(setOf(VAR, CMP, STR), "items", "List", false) {
                        typeArgument("RuleItem")
                    }
                }
                interface_("ChoiceLongest") {
                    supertype("Choice")
                }
                interface_("ChoiceAmbiguous") {
                    supertype("Choice")
                }
                interface_("Choice") {
                    supertype("RuleItem")
                    propertyOf(setOf(VAR, CMP, STR), "alternative", "List", false) {
                        typeArgument("RuleItem")
                    }
                }
            }
            namespace(TYPES_ASM_NS_QN, listOf(TYPES_API_NS_QN, "std", "net.akehurst.language.base.api", "net.akehurst.language.base.asm", "net.akehurst.language.regex.api")) {
                data("TerminalDefault") {
                    supertype("TangibleItemAbstract")
                    supertype("Terminal")
                    constructor_ {
                        parameter(setOf(), "escapedValue", "EscapedValue")
                        parameter(setOf(), "isPattern", "Boolean")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "escapedValue", "EscapedValue", false)
                    propertyOf(setOf(VAL, REF, STR), "id", "String", false)
                    propertyOf(setOf(VAL, REF, STR), "isPattern", "Boolean", false)
                }
                data("TangibleItemAbstract") {
                    supertype("SimpleItemAbstract")
                    supertype("TangibleItem")
                    constructor_ {}
                }
                data("SpineDefault") {
                    supertype("Spine")
                    constructor_ {
                        parameter(setOf(), "parts", "List")
                    }
                    propertyOf(setOf(VAR, REF, STR), "parts", "List", false) {
                        typeArgument("NonTerminal")
                    }
                }
                data("SimpleListDefault") {
                    supertype("ListOfItemsAbstract")
                    supertype("SimpleList")
                    constructor_ {
                        parameter(setOf(), "min", "Integer")
                        parameter(setOf(), "max", "Integer")
                        parameter(setOf(), "item", "RuleItem")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "item", "RuleItem", false)
                    propertyOf(setOf(VAL, REF, STR), "max", "Integer", false)
                    propertyOf(setOf(VAL, REF, STR), "min", "Integer", false)
                }
                data("SimpleItemAbstract") {
                    supertype("ConcatenationItemAbstract")
                    supertype("SimpleItem")
                    constructor_ {}
                }
                data("SeparatedListDefault") {
                    supertype("ListOfItemsAbstract")
                    supertype("SeparatedList")
                    constructor_ {
                        parameter(setOf(), "min", "Integer")
                        parameter(setOf(), "max", "Integer")
                        parameter(setOf(), "item", "RuleItem")
                        parameter(setOf(), "separator", "RuleItem")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "item", "RuleItem", false)
                    propertyOf(setOf(VAL, REF, STR), "max", "Integer", false)
                    propertyOf(setOf(VAL, REF, STR), "min", "Integer", false)
                    propertyOf(setOf(VAL, CMP, STR), "separator", "RuleItem", false)
                }
                data("RuleItemAbstract") {
                    supertype("RuleItem")
                    constructor_ {}
                    propertyOf(setOf(VAR, REF, STR), "index", "List", false) {
                        typeArgument("Integer")
                    }
                }
                data("PreferenceRuleDefault") {
                    supertype("GrammarItemAbstract")
                    supertype("PreferenceRule")
                    constructor_ {
                        parameter(setOf(), "grammar", "Grammar")
                        parameter(setOf(), "forItem", "SimpleItem")
                        parameter(setOf(), "optionList", "List")
                    }
                    propertyOf(setOf(VAL, REF, STR), "forItem", "SimpleItem", false)
                    propertyOf(setOf(VAL, REF, STR), "grammar", "Grammar", false)
                    propertyOf(setOf(VAR, CMP, STR), "optionList", "List", false) {
                        typeArgument("PreferenceOption")
                    }
                }
                data("PreferenceOptionDefault") {
                    supertype("PreferenceOption")
                    constructor_ {
                        parameter(setOf(), "spine", "Spine")
                        parameter(setOf(), "choiceIndicator", "ChoiceIndicator")
                        parameter(setOf(), "choiceNumber", "Integer")
                        parameter(setOf(), "onTerminals", "List")
                        parameter(setOf(), "associativity", "Associativity")
                    }
                    propertyOf(setOf(VAL, REF, STR), "associativity", "Associativity", false)
                    propertyOf(setOf(VAL, REF, STR), "choiceIndicator", "ChoiceIndicator", false)
                    propertyOf(setOf(VAL, REF, STR), "choiceNumber", "Integer", false)
                    propertyOf(setOf(VAR, REF, STR), "onTerminals", "List", false) {
                        typeArgument("SimpleItem")
                    }
                    propertyOf(setOf(VAL, REF, STR), "spine", "Spine", false)
                }
                data("OverrideRuleDefault") {
                    supertype("GrammarRuleAbstract")
                    supertype("OverrideRule")
                    constructor_ {
                        parameter(setOf(), "grammar", "Grammar")
                        parameter(setOf(), "name", "GrammarRuleName")
                        parameter(setOf(), "isSkip", "Boolean")
                        parameter(setOf(), "isLeaf", "Boolean")
                        parameter(setOf(), "overrideKind", "OverrideKind")
                    }
                    propertyOf(setOf(VAL, REF, STR), "grammar", "Grammar", false)
                    propertyOf(setOf(VAL, REF, STR), "isLeaf", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "isOverride", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "isSkip", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "name", "GrammarRuleName", false)
                    propertyOf(setOf(VAR, CMP, STR), "overriddenRhs", "RuleItem", false)
                    propertyOf(setOf(VAL, REF, STR), "overrideKind", "OverrideKind", false)
                    propertyOf(setOf(VAL, CMP, STR), "rhs", "RuleItem", false)
                }
                data("OptionalItemDefault") {
                    supertype("ConcatenationItemAbstract")
                    supertype("OptionalItem")
                    constructor_ {
                        parameter(setOf(), "item", "RuleItem")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "item", "RuleItem", false)
                }
                data("NormalRuleDefault") {
                    supertype("GrammarRuleAbstract")
                    supertype("NormalRule")
                    constructor_ {
                        parameter(setOf(), "grammar", "Grammar")
                        parameter(setOf(), "name", "GrammarRuleName")
                        parameter(setOf(), "isSkip", "Boolean")
                        parameter(setOf(), "isLeaf", "Boolean")
                    }
                    propertyOf(setOf(VAL, REF, STR), "grammar", "Grammar", false)
                    propertyOf(setOf(VAL, REF, STR), "isLeaf", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "isOverride", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "isSkip", "Boolean", false)
                    propertyOf(setOf(VAL, CMP, STR), "name", "GrammarRuleName", false)
                    propertyOf(setOf(VAR, CMP, STR), "rhs", "RuleItem", false)
                }
                data("NonTerminalDefault") {
                    supertype("TangibleItemAbstract")
                    supertype("NonTerminal")
                    constructor_ {
                        parameter(setOf(), "targetGrammar", "GrammarReference", true)
                        parameter(setOf(), "ruleReference", "GrammarRuleName")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "ruleReference", "GrammarRuleName", false)
                    propertyOf(setOf(VAL, CMP, STR), "targetGrammar", "GrammarReference", true)
                }
                data("ListOfItemsAbstract") {
                    supertype("ConcatenationItemAbstract")
                    supertype("ListOfItems")
                    constructor_ {}
                }
                data("GroupDefault") {
                    supertype("SimpleItemAbstract")
                    supertype("Group")
                    constructor_ {
                        parameter(setOf(), "groupedContent", "RuleItem")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "groupedContent", "RuleItem", false)
                }
                data("GrammarRuleAbstract") {
                    supertype("GrammarItemAbstract")
                    supertype("GrammarRule")
                    constructor_ {}
                }
                data("GrammarReferenceDefault") {
                    supertype("GrammarReference")
                    constructor_ {
                        parameter(setOf(), "localNamespace", "Namespace")
                        parameter(setOf(), "nameOrQName", "PossiblyQualifiedName")
                    }
                    propertyOf(setOf(VAL, REF, STR), "localNamespace", "Namespace", false) {
                        typeArgument("Grammar")
                    }
                    propertyOf(setOf(VAL, REF, STR), "nameOrQName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAR, REF, STR), "resolved", "Grammar", false)
                }
                data("GrammarNamespaceDefault") {
                    supertype("GrammarNamespace")
                    supertype("NamespaceAbstract") { ref("net.akehurst.language.grammar.api.Grammar") }
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "qualifiedName", "QualifiedName", false)
                }
                data("GrammarDomainDefault") {
                    supertype("GrammarDomain")
                    supertype("DomainAbstract") { ref("net.akehurst.language.grammar.api.GrammarNamespace"); ref("net.akehurst.language.grammar.api.Grammar") }
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "namespace", "List")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "name", "SimpleName", false)
                }
                data("GrammarItemAbstract") {
                    supertype("GrammarItem")
                    constructor_ {}
                }
                data("GrammarDefaultKt") {

                }
                data("GrammarDefault") {
                    supertype("GrammarAbstract")
                    constructor_ {
                        parameter(setOf(), "namespace", "GrammarNamespace")
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                    }
                }
                data("GrammarAbstract") {
                    supertype("Grammar")
                    constructor_ {
                        parameter(setOf(), "namespace", "GrammarNamespace")
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "extends", "List", false) {
                        typeArgument("GrammarReference")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "grammarRule", "List", false) {
                        typeArgument("GrammarRule")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "GrammarNamespace", false)
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                    propertyOf(setOf(VAR, CMP, STR), "preferenceRule", "List", false) {
                        typeArgument("PreferenceRule")
                    }
                }
                data("EmptyRuleDefault") {
                    supertype("TangibleItemAbstract")
                    supertype("EmptyRule")
                    constructor_ {}
                }
                data("EmbeddedDefault") {
                    supertype("TangibleItemAbstract")
                    supertype("Embedded")
                    constructor_ {
                        parameter(setOf(), "embeddedGoalName", "GrammarRuleName")
                        parameter(setOf(), "embeddedGrammarReference", "GrammarReference")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "embeddedGoalName", "GrammarRuleName", false)
                    propertyOf(setOf(VAL, CMP, STR), "embeddedGrammarReference", "GrammarReference", false)
                }
                data("ConcatenationItemAbstract") {
                    supertype("RuleItemAbstract")
                    supertype("ConcatenationItem")
                    constructor_ {}
                }
                data("ConcatenationDefault") {
                    supertype("RuleItemAbstract")
                    supertype("Concatenation")
                    constructor_ {
                        parameter(setOf(), "items", "List")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "items", "List", false) {
                        typeArgument("RuleItem")
                    }
                }
                data("ChoiceLongestDefault") {
                    supertype("ChoiceAbstract")
                    supertype("ChoiceLongest")
                    constructor_ {
                        parameter(setOf(), "alternative", "List")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "alternative", "List", false) {
                        typeArgument("RuleItem")
                    }
                }
                data("ChoiceAmbiguousDefault") {
                    supertype("ChoiceAbstract")
                    supertype("ChoiceAmbiguous")
                    constructor_ {
                        parameter(setOf(), "alternative", "List")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "alternative", "List", false) {
                        typeArgument("RuleItem")
                    }
                }
                data("ChoiceAbstract") {
                    supertype("RuleItemAbstract")
                    supertype("Choice")
                    constructor_ {
                        parameter(setOf(), "alternative", "List")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "alternative", "List", false) {
                        typeArgument("RuleItem")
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
                        "net.akehurst.language.grammar.api",
                        "net.akehurst.language.grammar.asm"
                    )
                    createObject("unit", "GrammarDomain") {

                    }
                    //TODO: currently the types are not found in the typemodel
                    //    createObject("unit", "DefinitionBlock") {
                    //        assignment("definitions", "child[1]")
                    //    }
                    /*
                    createObject("grammar", "Grammar") {
                        assignment("namespace", "child[1]")
                        assignment("name", "child[1]")
                        assignment("options", "child[4]")
                    }


                    createObject("embedded", "Embedded") {
                        assignment("embeddedGoalName", "child[2].name")
                        assignment(
                            "embeddedGrammarReference",
                            """
                            GrammarReference {
                                localNamespace := ???
                                nameOrQName := child[0]
                            }
                            """.trimIndent()
                        )
                    }
                    createObject("terminal", "Terminal") {
                        assignment("value", "child[0].dropAtBothEnds(1)")
                        assignment("isPattern", "1 == \$alternative")
                    }

                    transRule("qualifiedName", "String", "children.join()")

                    leafStringRule("LITERAL")
                    leafStringRule("PATTERN")
                    leafStringRule("POSITIVE_INTEGER")
                    leafStringRule("POSITIVE_INTEGER_GT_ZERO")

                     */
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            this.declarationsFor(NAMESPACE_NAME) {

            }
        }
    }

    override val formatDomain: AglFormatDomain by lazy {
        formatDomain(NAME) {
//            TODO("not implemented")
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val styleDomain: AglStyleDomain by lazy {
        styleDomain(NAME,  sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                    tagRule("LITERAL") {
                        declaration("foreground", "blue")
                    }
                    tagRule("PATTERN") {
                        declaration("foreground", "darkblue")
                    }
                }
            }
        }
    }

    val formatStr = $$"""
namespace net.akehurst.language.Grammar {
    Namespace -> 'namespace $possiblyQualifiedName'
    Grammar -> 'grammar $name ${extendsOpt()}{
                 ${options.join($eol)}
                 ${rules.join($eol)}
               }'
    fun Grammar.extendsOpt() = when {
      extends.isEmpty -> ''
      else -> ': ${extends.join(',')} '
    }
    GrammarReference -> nameOrQName
    GrammarOption -> '#$name: $value'
    GrammarRule -> '${isOverride?'override ':''}${isSkip?'skip ':''}${isLeaf?'leaf ':''}$name = $rhs ;'
    PreferenceRule -> ''
    ChoiceLongest -> when {
         2 >= alternative.size -> alternative.join(' | ')
         else -> alternative.join('$eol$indent| ')
    }
    ChoiceAmbiguous -> when {
         2 >= alternative.size -> alternative.join(' || ')
         else -> alternative.join('$eol$indent| ')
    }
    Concatenation -> items.join(' ')
    OptionalItem -> '${item}?'
    SimpleList -> '$item${multiplicity()}'
    SeparatedList -> '[ $item / $separator ]${multiplicity()}'
    fun ListOfItems.multiplicity() = when {
        0==min && 1==max -> '?'
        1==min && -1==max -> '+'
        0==min && -1==max -> '*'
        -1==max -> '$min+'
        else -> '{$min..$max}'
    }
    Group -> '($groupedContent)'
    EmptyRule -> ''
    Terminal -> when {
        isPattern -> '"value"'
        else '\'$value\''
    }
    NonTerminal -> name
    Embedded -> '${embeddedGrammarReference}::${embeddedGoalName}'
}
""".trimIndent().replace("$", "\$")

    override val defaultTargetGrammar: Grammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.$NAME"))!! }
    override val defaultTargetGoalRule: String = "unit"

    override val syntaxAnalyser: SyntaxAnalyser<GrammarDomain> by lazy { AglGrammarSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<GrammarDomain, SentenceContext> by lazy { AglGrammarSemanticAnalyser() }
    override val completionProvider: CompletionProvider<GrammarDomain, SentenceContext> by lazy { AglGrammarCompletionProvider() }

    override fun toString(): String = "${NAMESPACE_NAME}.$NAME"

}

