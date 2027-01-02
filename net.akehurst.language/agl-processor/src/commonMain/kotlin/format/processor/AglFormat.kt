/**
 * Copyright (C) 2020 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.format.processor

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.Agl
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
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.reference.api.CrossReferenceDomain
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.types.api.PropertyCharacteristic.*
import net.akehurst.language.format.asm.*


object AglFormat : LanguageObjectAbstract<AglFormatDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "Format"
    const val goalRuleName = "unit"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) } //TODO: should be AglExpressions

    override val grammarString = """
        namespace $NAMESPACE_NAME
        grammar Template {
            // no skip rules
            templateString = '"' templateContent* '"' ;
            templateContent = text | templateExpression ;
            text = RAW_TEXT ;
            templateExpression = templateExpressionProperty | templateExpressionList | templateExpressionEmbedded ;
            templateExpressionProperty = DOLLAR_IDENTIFIER ;
            templateExpressionList = '$[' $NAME::separatedList ']' ;
            templateExpressionEmbedded = '${'$'}{' $NAME::embeddedExpression '}' ;
            
            leaf DOLLAR_IDENTIFIER = "[$][a-zA-Z_][a-zA-Z_0-9-]*" ;
            leaf RAW_TEXT = "([^$\"\\]+|\\.)+" ;
        }
        
        grammar $NAME : ${AglExpressions.NAME} {
            override definition = format | function ;
            format = 'format' IDENTIFIER formatParameters? extends? '{' option* formatRule* '}' ;
            formatParameters = '(' [parameter / ',']* ')' ;
            extends = ':' [possiblyQualifiedName / ',']+ ;
            formatRule = namedTypeReference '->' expression ;
            
            override literalExpression = literal | templateExpression ;
            templateExpression = Template::templateString ;
            
            viaFormatSet = 'via' possiblyQualifiedName ;
            //embeddedExpression is used from Template, but part of this grammar
            embeddedExpression = expression viaFormatSet? ;
            
            // separatedList is used from Template, but part of this grammar
            separatedList = expression 'sep' separator viaFormatSet? ;
            separator = STRING | rootExpression ;
        }
    """

    override val typesString: String = """
        namespace net.akehurst.language.formatter.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.expressions.api
          data AglFormatDomain : Domain<FormatNamespace, FormatDefinition> {
            constructor(val str name: SimpleName, options: OptionHolder = OptionHolder() { }, namespaces: List<FormatNamespace> = List())
            drv defaultWhiteSpace: String
          }
          data AglFormatRule {
            constructor(cmp val str forTypeName: NamedTypeReference, cmp val str formatExpression: Expression)
          }
          data FormatEmbeddedExpression : FormatExpression {
            constructor(cmp val str expression: Expression, cmp val str via: PossiblyQualifiedName?)
          }
          data FormatExpressionTemplate : FormatExpression {
            constructor(cmp val str content: List<TemplateElement>)
          }
          data FormatExpressionWhen : FormatExpression {
            constructor(cmp val str options: List<FormatWhenOption>)
          }
          data FormatFunctionDefinition : FormatDefinition {
            constructor(namespace: FormatNamespace, name: SimpleName, parameters: List<FunctionParameter>, returnTypeReference: TypeReference?, body: Expression)
            ref val str namespace: FormatNamespace
            val str name: SimpleName
            cmp val str parameters: List<FunctionParameter>
            cmp val str returnTypeReference: TypeReference?
            cmp val str body: Expression?
            drv options: OptionHolder
          }
          data FormatNamespace : Namespace<FormatDefinition> {
            constructor(val str qualifiedName: QualifiedName, options: OptionHolder = OptionHolder() { }, import: List<Import> = List())
            drv function: List<FormatFunctionDefinition>
            drv formatSet: List<FormatSet>
          }
          data FormatSeparatedList {
            constructor(cmp val str listExpression: Expression, cmp val str separator: Expression, cmp val str via: PossiblyQualifiedName?)
          }
          data FormatSet : FormatDefinition {
            constructor(ref val str namespace: FormatNamespace, val str name: SimpleName, cmp val str extends: List<DefinitionReference<FormatSet>>, cmp val str options: OptionHolder = OptionHolder() { }, cmp val str rules: List<AglFormatRule>, cmp val str parameters: List<FunctionParameter> = List())
            drv allRules: List<AglFormatRule>
          }
          data FormatWhenOption : WhenOption {
            constructor(cmp val str condition: Expression, cmp val str format: FormatExpression)
            drv expression: Expression
          }
          data FormatWhenOptionElse : WhenOptionElse {
            constructor(cmp val str format: FormatExpression)
            drv expression: Expression
          }
          data TemplateElementExpressionEmbedded : TemplateElement {
            constructor(cmp val str expression: FormatExpression)
          }
          data TemplateElementExpressionList : TemplateElement {
            constructor(cmp val str formatSeparatedList: FormatSeparatedList)
          }
          data TemplateElementExpressionListSeparator {
            constructor(val str value: String, val str isNamedOfValue: Boolean)
          }
          data TemplateElementExpressionProperty : TemplateElement {
            constructor(val str propertyName: String)
          }
          data TemplateElementText : TemplateElement {
            constructor(val str text: String)
          }
          interface FormatDefinition : Definition<FormatDefinition> {
            
          }
          interface FormatExpression : Expression {
            
          }
          interface TemplateElement {
            
          }
    """.trimIndent()

    override val kompositeString: String = """
        namespace ${NAMESPACE_NAME}.format.api
          // TODO
    """.trimIndent()

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val crossReferenceString = """
        namespace net.akehurst.language.expressions
          references api {
            refer-to TypeDefinition by name.value
            in TypeReference {
              property typeDefinition refers-to TypeDefinition
            }
          }
    """.trimIndent()

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
          styles ${NAME} : ${AglBase.NAME} { }
      """

    override val formatString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(name = NAME, registry = Agl.registry) {
            namespace(NAMESPACE_NAME) {
                grammar("Template") {
                    concatenation("templateString") {
                        lit("\""); lst(0, -1) { ref("templateContent") }; lit("\"")
                    }
                    choice("templateContent") {
                        ref("text")
                        ref("templateExpression")
                    }
                    concatenation("text") { ref("RAW_TEXT") }
                    choice("templateExpression") {
                        ref("templateExpressionProperty")
                        ref("templateExpressionList")
                        ref("templateExpressionEmbedded")
                    }
                    concatenation("templateExpressionProperty") { ref("DOLLAR_IDENTIFIER") }
                    concatenation("templateExpressionList") {
                        lit("\$["); ebd(NAME, "separatedList"); lit("]")
                    }
                    concatenation("templateExpressionEmbedded") {
                        lit("\${"); ebd(NAME, "embeddedExpression"); lit("}")
                    }
                    concatenation("DOLLAR_IDENTIFIER", isLeaf = true) { pat("[$][a-zA-Z_][a-zA-Z_0-9-]*") }
                    concatenation("RAW_TEXT", isLeaf = true) {
                        pat("([^\$\"\\\\]+|\\\\.)+")
                    }
                }
                grammar(NAME) {
                    extendsGrammar(AglExpressions.defaultTargetGrammar.selfReference)
                    choice("definition", overrideKind = OverrideKind.REPLACE) {
                        ref("format")
                        ref("function")
                    }
                    concatenation("format") {
                        lit("format"); ref("IDENTIFIER"); opt { ref("formatParameters") }; opt { ref("extends") }; lit("{");
                        lst(0, -1) { ref("option") }
                        lst(0, -1) { ref("formatRule") }
                        lit("}")
                    }
                    concatenation("formatParameters") {
                        lit("("); spLst(0, -1) { ref("parameter"); lit(",") }; lit(")")
                    }
                    concatenation("extends") {
                        lit(":"); spLst(1, -1) { ref("possiblyQualifiedName"); lit(",") }
                    }
                    concatenation("formatRule") {
                        ref("namedTypeReference"); lit("->"); ref("expression")
                    }
                    // override literalExpression += literal | templateExpression ;
                    choice("literalExpression", overrideKind = OverrideKind.REPLACE) {
                        ref("literal")
                        ref("templateExpression")
                    }
                    concatenation("templateExpression") {
                        ebd("Template", "templateString")
                    }
                    concatenation("viaFormatSet") { lit("via"); ref("possiblyQualifiedName") }
                    //embeddedExpression is used from Template, but part of this grammar
                    // embeddedExpression = expression viaFormatSet? ;
                    concatenation("embeddedExpression") { ref("expression"); opt { ref("viaFormatSet") } }
                    // separatedList is used from Template, but part of this grammar
                    // separatedList = expression 'sep' separator viaFormatSet? ;
                    concatenation("separatedList") {
                        ref("expression"); lit("sep"); ref("separator"); opt { ref("viaFormatSet") }
                    }
                    choice("separator") {
                        ref("STRING")
                        ref("rootExpression") // includes '$id' with 'SPECIAL'
                    }
                }
            }
        }
    }

    const val komposite = """
    """

    override val typesDomain: TypesDomain by lazy {
        typesDomain(NAME, true, AglExpressions.typesDomain.namespace) {
            // David 22 Dec 2026: one type per Kotlin interface, a concrete one is a data type whose implementation is the Kotlin class that implements it
            namespace("net.akehurst.language.formatter.api", listOf("std", "net.akehurst.language.base.api", "net.akehurst.language.expressions.api")) {
                data("AglFormatDomain", FormatDomainDefault::class) {
                    supertype("Domain") { ref("FormatNamespace"); ref("FormatDefinition") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "namespaces", "List", defaultValue = "List()") { typeArgument("FormatNamespace") }
                    }
                    propertyOf(setOf(VAL, DER), "defaultWhiteSpace", "String", false)
                }
                data("FormatNamespace", FormatNamespaceDefault::class) {
                    supertype("Namespace") { ref("FormatDefinition") }
                    constructor_ {
                        parameter(setOf(VAL, STR), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "import", "List", defaultValue = "List()") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, DER), "function", "List", false) { typeArgument("FormatFunctionDefinition") }
                    propertyOf(setOf(VAL, DER), "formatSet", "List", false) { typeArgument("FormatSet") }
                }
                interface_("FormatDefinition") {
                    supertype("Definition") { ref("FormatDefinition") }
                }
                // the Kotlin interface also extends FunctionDefinitionFloating, which has no type (it holds execution lambdas)
                data("FormatFunctionDefinition", FormatFunctionDefinitionDefault::class) {
                    supertype("FormatDefinition")
                    constructor_ {
                        parameter(setOf(), "namespace", "FormatNamespace")
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "parameters", "List") { typeArgument("FunctionParameter") }
                        parameter(setOf(), "returnTypeReference", "TypeReference", true)
                        parameter(setOf(), "body", "Expression")
                    }
                    propertyOf(setOf(VAL, REF, STR), "namespace", "FormatNamespace", false)
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, CMP, STR), "parameters", "List", false) { typeArgument("FunctionParameter") }
                    propertyOf(setOf(VAL, CMP, STR), "returnTypeReference", "TypeReference", true)
                    propertyOf(setOf(VAL, CMP, STR), "body", "Expression", true)
                    propertyOf(setOf(VAL, DER), "options", "OptionHolder", false)
                }
                data("FormatSet", FormatSetDefault::class) {
                    supertype("FormatDefinition")
                    constructor_ {
                        parameter(setOf(VAL, REF, STR), "namespace", "FormatNamespace")
                        parameter(setOf(VAL, STR), "name", "SimpleName")
                        parameter(setOf(VAL, CMP, STR), "extends", "List") { typeArgument("DefinitionReference") { typeArgument("FormatSet") } }
                        parameter(setOf(VAL, CMP, STR), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(VAL, CMP, STR), "rules", "List") { typeArgument("AglFormatRule") }
                        parameter(setOf(VAL, CMP, STR), "parameters", "List", defaultValue = "List()") { typeArgument("FunctionParameter") }
                    }
                    propertyOf(setOf(VAL, DER), "allRules", "List", false) { typeArgument("AglFormatRule") }
                }
                data("AglFormatRule", AglFormatRuleDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "forTypeName", "NamedTypeReference")
                        parameter(setOf(VAL, CMP, STR), "formatExpression", "Expression")
                    }
                }
                interface_("FormatExpression") {
                    supertype("Expression")
                }
                data("FormatEmbeddedExpression", FormatEmbeddedExpressionDefault::class) {
                    supertype("FormatExpression")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "expression", "Expression")
                        parameter(setOf(VAL, CMP, STR), "via", "PossiblyQualifiedName", true)
                    }
                }
                data("FormatExpressionTemplate", FormatExpressionTemplateDefault::class) {
                    supertype("FormatExpression")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "content", "List") { typeArgument("TemplateElement") }
                    }
                }
                data("FormatExpressionWhen", FormatExpressionWhenDefault::class) {
                    supertype("FormatExpression")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "options", "List") { typeArgument("FormatWhenOption") }
                    }
                }
                data("FormatWhenOption", FormatWhenOptionDefault::class) {
                    supertype("WhenOption")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "condition", "Expression")
                        parameter(setOf(VAL, CMP, STR), "format", "FormatExpression")
                    }
                    // the format
                    propertyOf(setOf(VAL, DER), "expression", "Expression", false)
                }
                data("FormatWhenOptionElse", FormatWhenOptionElseDefault::class) {
                    supertype("WhenOptionElse")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "format", "FormatExpression")
                    }
                    // the format
                    propertyOf(setOf(VAL, DER), "expression", "Expression", false)
                }
                data("FormatSeparatedList", FormatSeparatedListDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "listExpression", "Expression")
                        parameter(setOf(VAL, CMP, STR), "separator", "Expression")
                        parameter(setOf(VAL, CMP, STR), "via", "PossiblyQualifiedName", true)
                    }
                }
                interface_("TemplateElement") {}
                data("TemplateElementText", TemplateElementTextDefault::class) {
                    supertype("TemplateElement")
                    constructor_ {
                        parameter(setOf(VAL, STR), "text", "String")
                    }
                }
                data("TemplateElementExpressionProperty", TemplateElementExpressionPropertyDefault::class) {
                    supertype("TemplateElement")
                    constructor_ {
                        parameter(setOf(VAL, STR), "propertyName", "String")
                    }
                }
                data("TemplateElementExpressionList", TemplateElementExpressionListDefault::class) {
                    supertype("TemplateElement")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "formatSeparatedList", "FormatSeparatedList")
                    }
                }
                data("TemplateElementExpressionListSeparator", TemplateElementExpressionListSeparatorDefault::class) {
                    constructor_ {
                        parameter(setOf(VAL, STR), "value", "String")
                        parameter(setOf(VAL, STR), "isNamedOfValue", "Boolean")
                    }
                }
                data("TemplateElementExpressionEmbedded", TemplateElementExpressionEmbeddedDefault::class) {
                    supertype("TemplateElement")
                    constructor_ {
                        parameter(setOf(VAL, CMP, STR), "expression", "FormatExpression")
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
            namespace(NAMESPACE_NAME) {
                ruleSet(NAME) {
                    //TODO: the other rules, currently only what completion (of format definitions) needs:
                    // the assignment says which property a type name gives a value to
                    importTypes("net.akehurst.language.base.api", "net.akehurst.language.expressions.api")
                    createObject("namedTypeReference", "NamedTypeReference") { /* custom SyntaxAnalyser */ assignment("typeDefinition", "child[0]") }
                    transRule("possiblyQualifiedName", "PossiblyQualifiedName", "children")
                }
            }
        }
    }

    override val crossReferenceDomain: CrossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {
            // TypeDefinition is the type of the types in a context from a types domain (contextFromTypesDomain)
            declarationsFor("net.akehurst.language.expressions.api") {
                referTo("TypeDefinition", "name.value")
                reference("TypeReference") { property("typeDefinition", listOf("TypeDefinition"), null) }
            }
        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME, sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                    tagRule("DOLLAR_IDENTIFIER") {
                        declaration("foreground", "darkblue")
                        declaration("font-style", "italic")
                    }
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

    override val syntaxAnalyser: SyntaxAnalyser<AglFormatDomain>? by lazy { AglFormatSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<AglFormatDomain, SentenceContext>? by lazy { AglFormatSemanticAnalyser() }
    override val completionProvider: CompletionProvider<AglFormatDomain, SentenceContext>? by lazy { AglFormatCompletionProvider() }

}