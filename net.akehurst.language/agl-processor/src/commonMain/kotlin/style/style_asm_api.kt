/*
 * Copyright (C) 2024 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.style.api

import net.akehurst.language.grammar.api.GrammarRuleNameExt.asReferenceKey
import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.language.base.api.ReferenceKeyExt.asReferenceKey
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.regex.api.EscapedPattern
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.grammar.api.GrammarRule
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammar.api.TerminalSymbol
import net.akehurst.language.types.api.TypeDefinition

interface AglStyleDomain : Domain<StyleNamespace, StyleSet> {

}

interface StyleNamespace : Namespace<StyleSet> {
    val styleSet: List<StyleSet>
}

interface StyleSet : Definition<StyleSet> {
    override val namespace: StyleNamespace
    val extends: List<DefinitionReference<StyleSet>>
    /** 'import-types ns': namespaces of types that semantic selectors can name with a simple name */
    val importTypes: List<Import>
    val rules : List<AglStyleRule>
    val metaRules: List<AglStyleMetaRule>
    val tagRules: List<AglStyleTagRule>

    val allRules: List<AglStyleRule>

    fun addImportType(value: Import)
}

interface AglStyleRule : Formatable {
    /** in the order written; a name occurs at most once, the last value of a repeated name is kept (as in CSS) */
    val declaration: List<AglStyleDeclaration>

    fun findOwnedDeclarationOrNull(name: String): AglStyleDeclaration? = declaration.firstOrNull { it.name == name }
}

interface AglStyleMetaRule : AglStyleRule {
    val pattern: EscapedPattern
}

interface AglStyleTagRule : AglStyleRule {
    val selector: List<AglStyleSelector>
}

/**
 * a selector of a style tag rule, one class per kind:
 * a grammar rule, a terminal, a semantic selector ('type T', 'identify T', 'refers-to T') or a special selector ('$keyword', '$nostyle').
 * Except for a special selector, a selector refers to something: its reference holds the name as written (the key) and,
 * after semantic analysis, the object it refers to.
 */
sealed interface AglStyleSelector {
    /**
     * what a token's tag must equal for this selector to match it:
     * for a resolved semantic selector '<kind> <qualified type name>' (see SemanticTag), otherwise the selector as written
     */
    val matchTag: String

    /** the selector as written in the style definition */
    fun asString(): String
}

/** a selector naming a grammar rule, e.g. 'IDENTIFIER' */
class AglStyleRuleSelector(
    val grammarRule: ResolvableReference<ReferenceKey, GrammarRule>
) : AglStyleSelector {
    constructor(ruleName: String) : this(ResolvableReferenceDefault(GrammarRuleName(ruleName).asReferenceKey))

    override val matchTag: String get() = grammarRule.key.asGrammarRuleName.value
    override fun asString(): String = grammarRule.key.asGrammarRuleName.value
    override fun toString(): String = asString()
}

/**
 * a selector naming a terminal of the grammar, as written with its quotes and escapes: a literal ('if', '\'') or a pattern ("[a-z]+");
 * that is how it is matched
 */
class AglStyleTerminalSelector(
    val terminalSymbol: ResolvableReference<ReferenceKey, TerminalSymbol>
) : AglStyleSelector {
    constructor(asWritten: String) : this(ResolvableReferenceDefault(ReferenceKey(listOf(asWritten))))

    /** a pattern ("...") rather than a literal ('...'), as written */
    val isPattern: Boolean get() = terminalSymbol.key.asString(".").startsWith("\"")

    override val matchTag: String get() = terminalSymbol.key.asString(".")
    override fun asString(): String = terminalSymbol.key.asString(".")
    override fun toString(): String = asString()
}

enum class AglStyleSemanticKind(val keyword: String) { TYPE("type"), IDENTIFY("identify"), REFERS_TO("refers-to") }

/** a semantic selector ('type T', 'identify T', 'refers-to T'), matched against the tags from semantic analysis of a sentence (see SemanticTag) */
class AglStyleSemanticSelector(
    val kind: AglStyleSemanticKind,
    val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>
) : AglStyleSelector {
    constructor(kind: AglStyleSemanticKind, typeName: PossiblyQualifiedName) : this(kind, ResolvableReferenceDefault(typeName.asReferenceKey))

    override val matchTag: String
        get() = typeDefinition.resolved?.let { "${kind.keyword} ${it.qualifiedName.value}" } ?: asString()

    override fun asString(): String = "${kind.keyword} ${typeDefinition.key.asString(".")}"
    override fun toString(): String = asString()
}

/** a special selector, e.g. '$keyword', '$nostyle'; it refers to nothing */
class AglStyleSpecialSelector(
    val value: String
) : AglStyleSelector {
    override val matchTag: String get() = value
    override fun asString(): String = value
    override fun toString(): String = asString()
}

data class AglStyleDeclaration(
    val name: String,
    val value: AglStyleValue
)

/**
 * the value of a style declaration, either a token (STYLE_VALUE, e.g. #102030, bold, red)
 * or a literal (STRING, e.g. '#102030', 'Courier New')
 */
sealed interface AglStyleValue {
    /** the value as written in the style definition, for a literal with its quotes and escapes */
    val asWritten: String

    /** the value to use: for a token the text as written, for a literal the text without its quotes and escapes */
    val unescaped: String
}

/** a value written as a STYLE_VALUE token, e.g. #102030 */
data class AglStyleValueToken(
    override val asWritten: String
) : AglStyleValue {
    override val unescaped: String get() = asWritten
}

/** a value written as a STRING literal, e.g. 'it\'s here' (asWritten) with unescaped text it's here */
data class AglStyleValueLiteral(
    override val asWritten: String,
    override val unescaped: String
) : AglStyleValue