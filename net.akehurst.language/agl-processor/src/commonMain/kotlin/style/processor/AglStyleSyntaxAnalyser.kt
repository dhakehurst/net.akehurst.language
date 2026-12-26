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

package net.akehurst.language.style.processor

import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.base.processor.unquoteAglString
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.sppt.treedata.locationForNode
import net.akehurst.language.base.processor.BaseSyntaxAnalyser
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.regex.api.EscapedPattern
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.style.api.*
import net.akehurst.language.style.asm.*

internal class AglStyleSyntaxAnalyser : SyntaxAnalyserByMethodRegistrationAbstract<AglStyleDomain>() {

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("Base") to BaseSyntaxAnalyser()
    )

    override val embeddedSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<AglStyleDomain>> = emptyMap()

    override fun registerHandlers() {
        super.register(this::unit)
        super.register(this::namespace)
        super.register(this::styleSet)
        super.register(this::extends)
        super.register(this::typeImport)
        super.register(this::rule)
        super.register(this::metaRule)
        super.register(this::tagRule)
        super.register(this::selectorExpression)
        super.register(this::selectorAndComposition)
        super.register(this::selectorSingle)
        super.register(this::terminalSelector)
        super.register(this::ruleSelector)
        super.register(this::specialSelector)
        super.register(this::semanticSelector)
        super.register(this::semanticKind)
        super.register(this::style)
        super.register(this::styleValue)
        super.register(this::possiblyQualifiedName)
    }

    private val _localStore = mutableMapOf<String, Any>()

    /** the location of each possiblyQualifiedName node, in the order the nodes end (used to locate each name of an 'extends') */
    private val _pqnLocations = mutableListOf<InputLocation>()

    /** the location of each 'style' node, in the order the nodes end (used to locate a repeated declaration) */
    private val _styleLocations = mutableListOf<InputLocation>()

    // possiblyQualifiedName = [IDENTIFIER / '.']+ ; (from Base, the same value as BaseSyntaxAnalyser gives, but its location is kept)
    fun possiblyQualifiedName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PossiblyQualifiedName {
        _pqnLocations.add(sentence.locationForNode(nodeInfo.node))
        return (children as List<String>).joinToString(separator = "").asPossiblyQualifiedName
    }

    // unit = namespace rule* ;
    fun unit(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleDomainDefault {
        val ns = children[0] as StyleNamespaceDefault
        val ruleBuilder = children[1] as List<((ns: StyleNamespaceDefault) -> Unit)>
        ruleBuilder.forEach { it.invoke(ns) }
        _pqnLocations.clear()
        _styleLocations.clear()
        return domainFor<StyleNamespace, AglStyleDomainDefault>(emptyMap(), listOf<StyleNamespace>(ns), locationForNode(sentence, nodeInfo.node)) { _, nss ->
            AglStyleDomainDefault(name = SimpleName("ParsedStyleUnit"), namespace = nss)
        }
    }

    // namespace = namespace possiblyQualifiedName ;
    // namespace = 'namespace' possiblyQualifiedName option* import* definition* ; (from Base)
    // the options and imports are kept (SD3); the imports are used to find the style sets an 'extends' names
    fun namespace(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): StyleNamespace {
        val qualifiedName = children[1] as PossiblyQualifiedName
        val options = children[2] as List<Pair<String, Any>>
        val imports = children[3] as List<Import>
        return namespaceFor(qualifiedName.asQualifiedName(null), options.toMap(), imports, locationForNode(sentence, nodeInfo.node)) { optHolder, imps ->
            StyleNamespaceDefault(qualifiedName = qualifiedName.asQualifiedName(null), options = optHolder, import = imps)
        }
    }

    // styleSet = 'styles' IDENTIFIER extends? '{' typeImport* rule* '}' ;
    fun styleSet(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (ns: StyleNamespaceDefault) -> Unit {
        val name = SimpleName(children[1] as String)
        val extendsLambda = children[2] as? (StyleNamespace) -> List<DefinitionReference<StyleSet>>
        val typeImports = children[4] as List<Import>
        val rules: List<AglStyleTagRule> = children[5] as List<AglStyleTagRule>
        val location = sentence.locationForNode(nodeInfo.node)
        return { ns ->
            when {
                // a second style set with the same name is reported, not added (the first one is kept)
                null != ns.findOwnedDefinitionOrNull(name) -> issues.error(
                    location, AglStyleIssues.STY_001_DUPLICATE_STYLE_SET,
                    "namespace '${ns.qualifiedName.value}' already contains a style set named '${name.value}'."
                )

                else -> {
                    val extends = extendsLambda?.invoke(ns) ?: emptyList()
                    val ss = AglStyleSetDefault(ns, name, extends)
                        .also { setLocationFor(it, nodeInfo, sentence) }
                    typeImports.forEach { ss.addImportType(it) }
                    (ss.rules as MutableList).addAll(rules)
                }
            }
        }
    }

    // typeImport = 'import-types' possiblyQualifiedName ;
    fun typeImport(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Import =
        Import((children[1] as PossiblyQualifiedName).value)

    // extends = ':' [possiblyQualifiedName / ',']+ ;
    fun extends(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (StyleNamespace) -> List<DefinitionReference<StyleSet>> {
        val extendNameList = children[1] as List<PossiblyQualifiedName>
        val sl = extendNameList.toSeparatedList<Any, PossiblyQualifiedName, String>()
        // the names are the last possiblyQualifiedName nodes ended before this one, in order
        val nameLocations = _pqnLocations.takeLast(sl.items.size)
        repeat(sl.items.size) { _pqnLocations.removeAt(_pqnLocations.lastIndex) }
        return { ns ->
            sl.items.mapIndexed { i, pqn ->
                // need to manually add the Reference as it is not seen by the super class; each reference is located at its name
                DefinitionReferenceDefault<StyleSet>(ns, pqn).also { locationMap.add(nodeInfo.path + i.toString(), it, nameLocations[i]) }
            }
        }
    }

    //  rule = metaRule | styleRule ;
    fun rule(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleRule =
        children[0] as AglStyleRule

    // metaRule = '$$' PATTERN '{' style* '}' ;
    fun metaRule(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleMetaRule {
        val patternStr = children[1] as String //TODO: ? selector combinations, and/or/contains etc
        val escaped = EscapedPattern(patternStr.removeSurrounding("\""))
        val styles: List<AglStyleDeclaration> = children[3] as List<AglStyleDeclaration>
        val rule = AglStyleMetaRuleDefault(escaped)
        addDeclarations(rule.declaration, styles)
        return rule
    }

    // tagRule = selectorExpression '{' style* '}' ;
    fun tagRule(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleTagRule {
        val selector = children[0] as List<AglStyleSelector> //TODO: ? selector combinations, and/or/contains etc

        val styles: List<AglStyleDeclaration> = children[2] as List<AglStyleDeclaration>
        val rule = AglStyleTagRuleDefault(selector)
        addDeclarations(rule.declaration, styles)
        return rule
    }

    // selectorExpression
    //             = selectorAndComposition
    //             | selectorSingle
    //             ; //TODO
    fun selectorExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<AglStyleSelector> =
        when (nodeInfo.alt.option.asIndex) {
            0 -> children[0] as List<AglStyleSelector>
            1 -> listOf(children[0] as AglStyleSelector)
            else -> error("Internal error: alternative 'selectorExpression' not handled")
        }


    // selectorAndComposition = [selectorSingle /',']2+ ;
    fun selectorAndComposition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<AglStyleSelector> =
        (children as List<Any>).toSeparatedList<Any, AglStyleSelector, String>().items

    // selectorSingle = terminalSelector | ruleSelector | specialSelector | semanticSelector ;
    fun selectorSingle(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleSelector =
        children[0] as AglStyleSelector

    // terminalSelector = LITERAL | PATTERN ;
    // the terminal as written, with its enclosing quotes and escapes (e.g. '\''), which is how it is matched
    fun terminalSelector(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleTerminalSelector =
        AglStyleTerminalSelector(children[0] as String)

    // ruleSelector = IDENTIFIER ;
    fun ruleSelector(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleRuleSelector =
        AglStyleRuleSelector(children[0] as String)

    // specialSelector = SPECIAL_IDENTIFIER ;
    fun specialSelector(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleSpecialSelector =
        AglStyleSpecialSelector(children[0] as String)

    // semanticSelector = semanticKind possiblyQualifiedName ;
    // matched against the tag a token gets from semantic analysis, e.g. 'refers-to Circle'
    fun semanticSelector(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleSemanticSelector {
        val kindText = children[0] as String
        val typeName = children[1] as PossiblyQualifiedName
        val kind = AglStyleSemanticKind.entries.firstOrNull { it.keyword == kindText } ?: error("Internal error: semanticKind '$kindText' not handled")
        return AglStyleSemanticSelector(kind, typeName)
    }

    // semanticKind = 'type' | 'identify' | 'refers-to' ;
    fun semanticKind(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): String =
        children[0] as String

    // style = STYLE_ID ':' styleValue ';' ;
    fun style(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleDeclaration {
        val name = children[0] as String
        val value = children[2] as AglStyleValue
        _styleLocations.add(sentence.locationForNode(nodeInfo.node))
        return AglStyleDeclaration(name, value)
    }

    /**
     * the declarations of a rule, in order; a name declared more than once gives a warning, the last value is used (as in CSS).
     * The declarations are the last 'style' nodes ended before the rule.
     */
    private fun addDeclarations(declaration: List<AglStyleDeclaration>, styles: List<AglStyleDeclaration>) {
        val list = declaration as MutableList
        val locations = _styleLocations.takeLast(styles.size)
        repeat(styles.size) { _styleLocations.removeAt(_styleLocations.lastIndex) }
        styles.forEachIndexed { i, st ->
            when (val existing = list.indexOfFirst { it.name == st.name }) {
                -1 -> list.add(st)
                else -> {
                    issues.warn(locations[i], AglStyleIssues.STY_002_DUPLICATE_DECLARATION, "Style '${st.name}' is declared more than once in this rule, the last value is used")
                    list[existing] = st // keeps the position of the first, as before
                }
            }
        }
    }

    // styleValue = STYLE_VALUE | STRING ;
    // a STRING value (e.g. 'it\'s here') is a literal: written form kept, the text is without the enclosing quotes and with the agl escapes replaced (EP65)
    fun styleValue(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglStyleValue {
        val str = children[0] as String
        return when (nodeInfo.alt.option.asIndex) {
            0 -> AglStyleValueToken(str)
            else -> AglStyleValueLiteral(str, unquoteAglString(str))
        }
    }

}