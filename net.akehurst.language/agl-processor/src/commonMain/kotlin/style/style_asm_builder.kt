/**
 * Copyright (C) 2025 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.style.builder

import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.agl.processor.SemanticAnalysisOptionsDefault
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.regex.api.UnescapedPattern
import net.akehurst.language.style.api.*
import net.akehurst.language.style.asm.*
import net.akehurst.language.style.processor.AglStyleSemanticAnalyser

@DslMarker
annotation class StyleModelDslMarker

fun styleDomain(name: String, sentenceContext: SentenceContext, init: StyleDomainBuilder.() -> Unit): AglStyleDomain {
    val b = StyleDomainBuilder(SimpleName(name))
    b.init()
    val styles  = b.build()

    val sa = AglStyleSemanticAnalyser()
    val opts = SemanticAnalysisOptionsDefault(sentenceContext = sentenceContext    )
    sa.analyse(null, styles, LocationMapDefault(), opts)

    return styles
}


@StyleModelDslMarker
class StyleDomainBuilder(
    private val _name: SimpleName
) {

    private val _namespaces = mutableListOf<StyleNamespace>()

    fun namespace(qualifiedName: String, init: StyleNamespaceBuilder.() -> Unit) {
        val b = StyleNamespaceBuilder(QualifiedName(qualifiedName))
        b.init()
        _namespaces.add( b.build() )
    }

    fun build(): AglStyleDomain = AglStyleDomainDefault(_name).also { mdl ->
        _namespaces.forEach { namespace -> mdl.addNamespace(namespace) }
    }
}

@StyleModelDslMarker
class StyleNamespaceBuilder internal constructor(
    qualifiedName: QualifiedName
) {
    private val _namespace = StyleNamespaceDefault(qualifiedName)

    fun styles(name: String, init: StylesBuilder.() -> Unit) {
        val b = StylesBuilder(_namespace, SimpleName(name))
        b.init()
        b.build()
    }

    fun build() = _namespace
}

@StyleModelDslMarker
class StylesBuilder internal constructor(
    private val _namespace: StyleNamespace,
    private val _name: SimpleName
) {

    private val _extends = mutableListOf<DefinitionReference<StyleSet>>()
    private val _rules = mutableListOf<AglStyleRule>()

    private val _importTypes = mutableListOf<Import>()

    fun importTypes(vararg namespaceQualifiedName: String) {
        namespaceQualifiedName.forEach { _importTypes.add(Import(it)) }
    }

    fun extends(styleSetName: String) {
        _extends.add(DefinitionReferenceDefault(_namespace, styleSetName.asPossiblyQualifiedName))
    }

    fun metaRule(unescapedPattern: String, init: StyleMetaRuleBuilder.() -> Unit) {
        val b = StyleMetaRuleBuilder(UnescapedPattern(unescapedPattern))
        b.init()
        _rules.add(b.build())
    }

    fun tagRule(vararg tag: String, init: StyleTagRuleBuilder.() -> Unit) {
        val b = StyleTagRuleBuilder(tag.map {
            when {
                it.startsWith("'") || it.startsWith("\"") -> AglStyleTerminalSelector(it)
                it.startsWith("$") -> AglStyleSpecialSelector(it)
                else -> {
                    val kind = AglStyleSemanticKind.entries.firstOrNull { k -> it.startsWith("${k.keyword} ") }
                    when (kind) {
                        null -> AglStyleRuleSelector(it)
                        else -> AglStyleSemanticSelector(kind, it.substringAfter(' ').asPossiblyQualifiedName)
                    }
                }
            }
        })
        b.init()
        _rules.add(b.build())
    }

    fun build() = AglStyleSetDefault(_namespace, _name, _extends).also { ss ->
        _importTypes.forEach { ss.addImportType(it) }
        (ss.rules as MutableList).addAll(_rules)
    }
}

@StyleModelDslMarker
class StyleMetaRuleBuilder internal constructor(
    private val _pattern: UnescapedPattern
) {
    private val _declarations = mutableListOf<AglStyleDeclaration>()

    /** a declaration whose value is a token (STYLE_VALUE), e.g. declaration("foreground", "#102030") */
    fun declaration(name: String, value: String) {
        _declarations.add(AglStyleDeclaration(name, AglStyleValueToken(value)))
    }

    fun declaration(name: String, value: AglStyleValue) {
        _declarations.add(AglStyleDeclaration(name, value))
    }

    fun build() = AglStyleMetaRuleDefault(_pattern.escapedFoAgl).also { rule ->
        _declarations.forEach {
            val l = rule.declaration as MutableList
            when (val i = l.indexOfFirst { d -> d.name == it.name }) {
                -1 -> l.add(it)
                else -> l[i] = it // last value kept, at the position of the first (as in CSS)
            }
        }
    }
}

@StyleModelDslMarker
class StyleTagRuleBuilder internal constructor(
    private val _selectors: List<AglStyleSelector>
) {
    private val _declarations = mutableListOf<AglStyleDeclaration>()

    /** a declaration whose value is a token (STYLE_VALUE), e.g. declaration("foreground", "#102030") */
    fun declaration(name: String, value: String) {
        _declarations.add(AglStyleDeclaration(name, AglStyleValueToken(value)))
    }

    fun declaration(name: String, value: AglStyleValue) {
        _declarations.add(AglStyleDeclaration(name, value))
    }

    fun build() = AglStyleTagRuleDefault(_selectors).also { rule ->
        _declarations.forEach {
            val l = rule.declaration as MutableList
            when (val i = l.indexOfFirst { d -> d.name == it.name }) {
                -1 -> l.add(it)
                else -> l[i] = it // last value kept, at the position of the first (as in CSS)
            }
        }
    }
}