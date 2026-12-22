/*
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.base.processor

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.api.processor.CompletionProvider
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObject
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.*
import net.akehurst.language.base.asm.DefinitionDefault
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.base.asm.DomainDefault
import net.akehurst.language.base.asm.NamespaceDefault
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.grammarTypemodel.builder.grammarTypeNamespace
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.regex.api.CommonRegexPatterns
import net.akehurst.language.style.api.AglStyleDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain

object AglBase : LanguageObjectAbstract<Any, SentenceContext>() {
    const val NAMESPACE_NAME = "net.akehurst.language"
    const val NAME = "Base"

    override val identity: LanguageIdentity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends = emptyList<LanguageObject<Any, SentenceContext>>()

    override val grammarString: String = """
        namespace $NAMESPACE_NAME
          grammar $NAME {
            skip leaf WHITESPACE = "\s+" ;
            skip leaf MULTI_LINE_COMMENT = "/[*][^*]*[*]+([^*/][^*]*[*]+)*/" ;
            skip leaf SINGLE_LINE_COMMENT = "//[^\n\r]*" ;
        
            unit = option* namespace* ;
            namespace = 'namespace' possiblyQualifiedName option* import* definition* ;
            import = 'import' possiblyQualifiedName ;
            definition = 'definition' IDENTIFIER ;
            possiblyQualifiedName = [IDENTIFIER / '.']+ ;
            // EP48: option names may contain '-' (e.g. #override-default-transform), identifiers may not
            option = '#' OPTION_NAME (':' optionValue)? ;
            optionValue = IDENTIFIER | literal ;
            literal = BOOLEAN | INTEGER | REAL | STRING ;
            leaf IDENTIFIER = "[a-zA-Z_][a-zA-Z_0-9]*" ;
            leaf OPTION_NAME = "[a-zA-Z_][a-zA-Z_0-9-]*" ;
            leaf BOOLEAN = "true|false" ;
            leaf INTEGER = "[-]?[0-9]+" ;
            leaf REAL = "[-]?[0-9]+[.][0-9]+" ;
            leaf NATURAL = "[0-9]+" ;
            leaf NATURAL_GT_ZERO = "[1-9][0-9]*" ;
            leaf UNSIGNED_REAL = "[0-9]+[.][0-9]+" ;
            leaf STRING = "'([^'\\]+|\\.)*'" ;
          }
      """.trimIndent()

    override val typesString: String = """
        namespace net.akehurst.kotlinx.utils
          import std
          data ResolvableReferenceDefault {
            constructor(cmp val str reference: Any, resolved: Any? = ${'$'}nothing)
          }
        namespace net.akehurst.language.base.api
          import std
          data Indent {
            constructor(val str value: String, val str increment: String)
          }
          interface Definition<DT> : Formatable {
            val str namespace:Namespace<DT>
            val str name:SimpleName
            val drv qualifiedName:QualifiedName
            cmp val str options:OptionHolder
          }
          interface DefinitionReference<DT> {
            val str localNamespace:Namespace<DT>
            cmp val str reference:PossiblyQualifiedName
            var str resolved:DT?
          }
          interface Domain<NT,DT> : Formatable {
            val str name:SimpleName
            cmp var str namespace:List<NT>
            cmp val str options:OptionHolder
          }
          interface Formatable {
            
          }
          interface Namespace<DT> : Formatable {
            val str qualifiedName:QualifiedName
            cmp val str options:OptionHolder
            val str import:List<Import>
            cmp val str definition:List<DT>
          }
          interface OptionHolder {
            var str parent:OptionHolder?
            cmp val str ownOptions:Map<String, Any>
          }
          interface PossiblyQualifiedName {
            val str value:String
          }
          interface PublicValueType {
            
          }
          value Import : PublicValueType ( val str value:String )
          value QualifiedName : PossiblyQualifiedName, PublicValueType ( val str value:String )
          value SimpleName : PossiblyQualifiedName, PublicValueType ( val str value:String )
        namespace net.akehurst.language.base.asm
          import net.akehurst.language.base.api
          import std
          data DefinitionAbstract<DT> : Definition<DT> {
            constructor()
          }
          data DefinitionDefault : DefinitionAbstract<DefinitionDefault> {
            constructor(cmp val str namespace: Namespace<DefinitionDefault>, val str name: SimpleName, cmp val str options: OptionHolder)
          }
          data DefinitionReferenceDefault<DT> : DefinitionReference<DT> {
            constructor(localNamespace: Namespace<DT>, reference: PossiblyQualifiedName)
          }
          data DomainAbstract<NT,DT> : Domain<NT, DT> {
            constructor(cmp var str namespace: List<NT>, cmp var str options: OptionHolder)
          }
          data DomainDefault : DomainAbstract<NamespaceDefault, DefinitionDefault> {
            constructor(val str name: SimpleName, options: OptionHolder, namespace: List<NamespaceDefault>)
          }
          data NamespaceAbstract<DT> : Namespace<DT> {
            constructor(cmp val str options: OptionHolder, argImport: List<Import>)
            cmp val str definition: List<DT>
            var str import: List<Import>
          }
          data NamespaceDefault : NamespaceAbstract<DefinitionDefault> {
            constructor(val str qualifiedName: QualifiedName, options: OptionHolder, import: List<Import>)
          }
          data OptionHolderDefault : OptionHolder {
            constructor(var str parent: OptionHolder? = ${'$'}nothing, ownOptions: Map<String, Any> = Map())
          }
    """.trimIndent()

    override val kompositeString = """
        namespace net.akehurst.language.base.api
            interface Domain {
                cmp namespace
                cmp options
            }
            interface Namespace {
                cmp options
            }
            interface Definition {
                cmp options
            }
        
        namespace net.akehurst.language.base.asm
            class NamespaceAbstract {
                cmp definition
                cmp options
            }
    """.trimIndent()

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          asm-transform Base {
        
          }
    """.trimIndent()

    override val crossReferenceString = """
        namespace $NAMESPACE_NAME
    """.trimIndent() //TODO:

    override val styleString: String = """
        namespace $NAMESPACE_NAME
          styles $NAME {
            $$ "${CommonRegexPatterns.LITERAL.escapedFoAgl.value}" {
              foreground: darkgreen;
              font-weight: bold;
            }
            MULTI_LINE_COMMENT {
              foreground: gray;
              font-style: italic;
            }
            SINGLE_LINE_COMMENT {
              foreground: darkgray;
              font-style: italic;
            }
            IDENTIFIER {
              foreground: darkred;
              font-style: italic;
            }
          }
      """

    override val formatString: String = """
        namespace ${NAMESPACE_NAME}
        
    """.trimIndent() //TODO:

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain: GrammarDomain by lazy {
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    concatenation("WHITESPACE", isSkip = true, isLeaf = true) { pat("\\s+") }
                    concatenation("MULTI_LINE_COMMENT", isSkip = true, isLeaf = true) { pat("/[*][^*]*[*]+([^*/][^*]*[*]+)*/") }
                    concatenation("SINGLE_LINE_COMMENT", isSkip = true, isLeaf = true) { pat("//[^\\n\\r]*") }

                    concatenation("unit") { lst(0, -1) { ref("option") }; lst(0, -1) { ref("namespace") } }
                    concatenation("namespace") {
                        lit("namespace"); ref("possiblyQualifiedName")
                        lst(0, -1) { ref("option") };
                        lst(0, -1) { ref("import") }
                        lst(0, -1) { ref("definition") }
                    }
                    concatenation("import") { lit("import"); ref("possiblyQualifiedName") }
                    concatenation("definition") { lit("definition"); ref("IDENTIFIER") }
                    separatedList("possiblyQualifiedName", 1, -1) { ref("IDENTIFIER"); lit(".") }
                    concatenation("option") {
                        lit("#"); ref("OPTION_NAME"); opt { grp { lit(":"); ref("optionValue") } }
                    }
                    choice("optionValue") {
                        ref("IDENTIFIER")
                        ref("literal")
                    }
                    choice("literal") {
                        ref("BOOLEAN")
                        ref("INTEGER")
                        ref("REAL")
                        ref("STRING")
                    }
                    // EP48 (David 2026-12-07): no '-' in identifiers ('a-1' is 'a - 1' in expressions); option names may contain '-'
                    concatenation("IDENTIFIER", isLeaf = true) { pat("[a-zA-Z_][a-zA-Z_0-9]*") }
                    concatenation("OPTION_NAME", isLeaf = true) { pat("[a-zA-Z_][a-zA-Z_0-9-]*") }
                    concatenation("BOOLEAN", isLeaf = true) { pat("true|false") }
                    concatenation("INTEGER", isLeaf = true) { pat("[-]?[0-9]+") }
                    concatenation("REAL", isLeaf = true) { pat("[-]?[0-9]+[.][0-9]+") }
                    // EP47 (David 2026-12-07): unsigned numbers, for languages where the sign is an operator (e.g. Expressions)
                    concatenation("NATURAL", isLeaf = true) { pat("[0-9]+") }
                    concatenation("NATURAL_GT_ZERO", isLeaf = true) { pat("[1-9][0-9]*") }
                    concatenation("UNSIGNED_REAL", isLeaf = true) { pat("[0-9]+[.][0-9]+") }
                    concatenation("STRING", isLeaf = true) { pat("'([^'\\\\]+|\\\\.)*'") }
                }
            }
        }
    }

    /** implemented as kotlin classes **/
    override val typesDomain: TypesDomain by lazy {
        //TODO: NamespaceAbstract.definition wrongly generated with net.akehurst.language.base.asm.NamespaceAbstract.DT
        typesDomain(NAME, true, listOf(StdLibDefault)) {
            grammarTypeNamespace("net.akehurst.language.base.api", listOf("std")) {
                value("SimpleName", SimpleName::class) {
                    supertype("PossiblyQualifiedName")
                    supertype("PublicValueType")
                    constructor_ {
                        parameter(setOf(VAL), "value", "String", false, SimpleName::value)
                    }
                   // propertyOf(setOf(VAL, STR), "value", "String", false, SimpleName::value)
                }
                value("QualifiedName", QualifiedName::class) {
                    supertype("PossiblyQualifiedName")
                    supertype("PublicValueType")
                    constructor_ {
                        parameter(setOf(VAL), "value", "String", false, QualifiedName::value)
                    }
                    //propertyOf(setOf(VAL, STR), "value", "String", false, QualifiedName::value)
                }
                value("Import", Import::class) {
                    supertype("PublicValueType")
                    constructor_ {
                        parameter(setOf(VAL), "value", "String", false, Import::value)
                    }
                    //propertyOf(setOf(VAL, STR), "value", "String", false, Import::value)
                }
                interface_("PublicValueType") {
                }
                interface_("PossiblyQualifiedName") {
                    propertyOf(setOf(VAL, STR), "value", "String", false)
                }
                interface_("OptionHolder") {
                    propertyOf(setOf(VAR, STR), "parent", "OptionHolder", true)
                    propertyOf(setOf(VAL, CMP, STR), "ownOptions", "Map", false) {
                        typeArgument("String")
                        typeArgument("Any")
                    }
                }
                interface_("Namespace") {
                    typeParameters("DT")
                    supertype("Formatable")
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                    propertyOfWithBinding(setOf(VAL, CMP, STR), "options", "OptionHolder", false, Namespace<*>::options)
                    propertyOf(setOf(VAL, STR), "import", "List", false) {
                        typeArgument("Import")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "definition", "List", false) {
                        typeArgument("DT")
                    }
                }
                interface_("Domain") {
                    typeParameters("NT", "DT")
                    supertype("Formatable")
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOfWithBinding(setOf(VAR, CMP, STR), "namespace", "List", false, Domain<*, *>::namespace) {
                        typeArgument("NT")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                interface_("Formatable") {
                }
                interface_("DefinitionReference") {
                    typeParameters("DT")
                    propertyOf(setOf(VAL, STR), "localNamespace", "Namespace", false) {
                        typeArgument("DT")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "reference", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAR, STR), "resolved", "DT", true)

                }
                interface_("Definition") {
                    typeParameters("DT")
                    supertype("Formatable")
                    propertyOf(setOf(VAL, STR), "namespace", "Namespace", false) {
                        typeArgument("DT")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, DER), "qualifiedName", "QualifiedName", false)
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                data("Indent") {
                    constructor_ {
                        parameter(setOf(VAL), "value", "String")
                        parameter(setOf(VAL), "increment", "String")
                    }
                    //propertyOf(setOf(VAL, STR), "increment", "String", false)
                    //propertyOf(setOf(VAL, STR), "value", "String", false)
                }
            }
            namespace("net.akehurst.language.base.asm", listOf("net.akehurst.language.base.api", "std")) {
                data("OptionHolderDefault", OptionHolderDefault::class) {
                    supertype("OptionHolder")
                    constructor_ {
                        parameter(setOf(VAR, STR), "parent", "OptionHolder", true, defaultValue = "\$nothing")
                        parameter(setOf(), "ownOptions", "Map", false, defaultValue = "Map()") {
                            typeArgument("String")
                            typeArgument("Any")
                        }
                    }
//                    propertyOf(setOf(VAR, STR), "options", "Map", false) {
//                        typeArgument("String")
//                        typeArgument("String")
//                    }
//                    propertyOf(setOf(VAR, REF, STR), "parent", "OptionHolder", false)
                }
                data("NamespaceDefault", NamespaceDefault::class) {
                    supertype("NamespaceAbstract") { ref("DefinitionDefault") }
                    constructor_ {
                        parameter(setOf(VAL), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    //propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                }
                data("NamespaceAbstract") {
                    typeParameters("DT")
                    supertype("Namespace") { ref("DT") }
                    constructor_ {
                        parameter(setOf(VAL, CMP), "options", "OptionHolder")
                        parameter(setOf(), "argImport", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, CMP, STR), "definition", "List", false) {
                        typeArgument("DT")
                    }
                    propertyOf(setOf(VAR, STR), "import", "List", false) {
                        typeArgument("Import")
                    }
                    //propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                data("DomainDefault", DomainDefault::class) {
                    supertype("DomainAbstract") { ref("NamespaceDefault"); ref("DefinitionDefault") }
                    constructor_ {
                        parameter(setOf(VAL), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "namespace", "List") { typeArgument("NamespaceDefault") }
                    }
                    //propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                }
                data("DomainAbstract") {
                    typeParameters("NT", "DT")
                    supertype("Domain") { ref("NT"); ref("DT") }
                    constructor_ {
                        parameter(setOf(VAR, CMP), "namespace", "List"){
                            typeArgument("NT")
                        }
                        parameter(setOf(VAR, CMP), "options", "OptionHolder")
                    }
//                    propertyOf(setOf(VAR, CMP, STR), "namespace", "List", false) {
//                        typeArgument("NT")
//                    }
//                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                data("DefinitionDefault", DefinitionDefault::class) {
                    supertype("DefinitionAbstract") { ref("DefinitionDefault") }
                    constructor_ {
                        parameter(setOf(VAL, CMP), "namespace", "Namespace") { typeArgument("DefinitionDefault") }
                        parameter(setOf(VAL), "name", "SimpleName")
                        parameter(setOf(VAL, CMP), "options", "OptionHolder")
                    }
//                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
//                    propertyOf(setOf(VAL, REF, STR), "namespace", "Namespace", false) {
//                        typeArgument("DefinitionDefault")
//                    }
//                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                data("DefinitionReferenceDefault", DefinitionReferenceDefault::class) {
                    typeParameters("DT")
                    supertype("DefinitionReference") { ref("DT") }
                    constructor_ {
                        parameter(setOf(), "localNamespace", "Namespace") { typeArgument("DT") }
                        parameter(setOf(), "reference", "PossiblyQualifiedName")
                    }
                }
                data("DefinitionAbstract") {
                    typeParameters("DT")
                    supertype("Definition") { ref("DT") }
                    constructor_ {}
                }
            }
            // the kotlinx reference held by a 'ref' property of agl's own ASMs (TP16); written with its key, read back unresolved
            namespace("net.akehurst.kotlinx.utils", listOf("std")) {
                data("ResolvableReferenceDefault", ResolvableReferenceDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "reference", "Any", false)
                        parameter(setOf(), "resolved", "Any", true, defaultValue = "\$nothing")
                    }
                }
            }
        }
    }

    override val asmTransformDomain: AsmTransformDomain by lazy {
        asmTransform(NAME, typesDomain, false) {
            namespace(NAMESPACE_NAME) {
                ruleSet(NAME) {
                    //TODO("not implemented")
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            declarationsFor(NAMESPACE_NAME) {

            }
        }
    }

    override val formatDomain: AglFormatDomain by lazy {
        formatDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                //TODO("not implemented")
            }
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val styleDomain: AglStyleDomain by lazy {
        styleDomain(NAME, sentenceContext = contextFromGrammar(AglStyle.grammarDomain)) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    metaRule(CommonRegexPatterns.LITERAL.value) {
                        declaration("foreground", "darkgreen")
                        declaration("font-weight", "bold")
                    }
                    tagRule("MULTI_LINE_COMMENT") {
                        declaration("foreground", "gray")
                        declaration("font-style", "italic")
                    }
                    tagRule("SINGLE_LINE_COMMENT") {
                        declaration("foreground", "darkgray")
                        declaration("font-style", "italic")
                    }
                    tagRule("IDENTIFIER") {
                        declaration("foreground", "darkred")
                        declaration("font-style", "italic")
                    }
                }
            }
        }
    }

    override val defaultTargetGoalRule: String = "unit"
    override val defaultTargetGrammar: Grammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("net.akehurst.language.Base"))!! }

    override val syntaxAnalyser: SyntaxAnalyser<Any>? by lazy { BaseSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<Any, SentenceContext>? by lazy { BaseSemanticAnalyser() }
    override val completionProvider: CompletionProvider<Any, SentenceContext>? by lazy { BaseCompletionProvider() }


    //TODO: gen this from the ASM
    override fun toString(): String = grammarString.trimIndent()

}