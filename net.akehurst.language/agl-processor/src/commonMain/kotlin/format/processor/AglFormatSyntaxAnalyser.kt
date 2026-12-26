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

import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.base.processor.unquoteAglString
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.kotlinx.collections.toSeparatedList
import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.expressions.api.VariableAssignmentStatement
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.FunctionParameter
import net.akehurst.language.expressions.api.LiteralExpression
import net.akehurst.language.expressions.api.StatementBlockExpression
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.api.VariableDefinition
import net.akehurst.language.expressions.asm.LiteralExpressionDefault
import net.akehurst.language.expressions.asm.StatementBlockExpressionDefault
import net.akehurst.language.expressions.asm.VariableAssignmentStatementDefault
import net.akehurst.language.expressions.processor.ExpressionsSyntaxAnalyser
import net.akehurst.language.format.asm.*
import net.akehurst.language.formatter.api.*
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNodeInfo
import net.akehurst.language.types.asm.StdLibDefault

internal class AglFormatSyntaxAnalyser() : SyntaxAnalyserByMethodRegistrationAbstract<AglFormatDomain>() {

    override val extendsSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("Expressions") to ExpressionsSyntaxAnalyser()
    )

    private val templateAnalyser = AglTemplateSyntaxAnalyser()
        .also { it.setEmbeddedSyntaxAnalyser(QualifiedName("net.akehurst.language.Format"), this) }
    override val embeddedSyntaxAnalyser: Map<QualifiedName, SyntaxAnalyser<*>> = mapOf(
        QualifiedName("net.akehurst.language.Template") to templateAnalyser
    )

    override fun registerHandlers() {
        super.register(this::unit)
        super.register(this::namespace)
        super.register(this::definition)
        super.register(this::function)
        super.register(this::format)
        super.register(this::formatParameters)
        super.register(this::extends)
        super.register(this::formatRule)
        super.register(this::viaFormatSet)
        super.register(this::templateExpression)
        super.register(this::embeddedExpression)
        super.register(this::separatedList)
        super.register(this::separator)
    }

    // override unit from BaseSyntaxAnalyser
    // unit = option* namespace* ;
    fun unit(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglFormatDomain {
        val options = children[0] as List<Pair<String, String>>
        val namespace = children[1] as List<FormatNamespace>
        return domainFor(options.toMap(), namespace, locationForNode(sentence, nodeInfo.node)) { optHolder, nss ->
            FormatDomainDefault(SimpleName("Unit"), optHolder, nss)
        }
    }

    // override namespace from BaseSyntaxAnalyser
    fun namespace(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): FormatNamespace {
        val pqn = children[1] as PossiblyQualifiedName
        val options = children[2] as List<Pair<String, String>>
        val import = children[3] as List<Import>
        val definition = children[4] as List<(ns: FormatNamespace) -> FormatDefinition>

        val ns = namespaceFor(pqn.asQualifiedName(null), options.toMap(), import, locationForNode(sentence, nodeInfo.node)) { optHolder, imps ->
            FormatNamespaceDefault(pqn.asQualifiedName(null), optHolder, imps)
        }
        definition.forEach {
            val def = it.invoke(ns)
            addDefinitionOrReport(ns, def, locationForNode(sentence, nodeInfo.node), AglFormatIssues.FMT_011_DUPLICATE_FORMAT_SET)
        }
        return ns
    }

    fun definition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (ns: FormatNamespace) -> FormatDefinition =
        children[0] as ((ns: FormatNamespace) -> FormatDefinition)

    // override function from Expressions
    // function := 'fun' IDENTIFIER '(' [parameter sep ',']* ')' (':' typeReference)? '=' expression ;
    private fun function(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (ns: FormatNamespace) -> FormatFunctionDefinition {
        val name = children[1] as String
        val parameters = (children[3] as List<Any>).toSeparatedList<Any, FunctionParameter, String>().items
        val retType = (children[5]  as? List<*>)?.let{ it[1] as TypeReference}
        val body = children[7] as Expression
        return { namespace ->
            FormatFunctionDefinitionDefault(namespace, SimpleName(name), parameters, retType, body)
        }
    }

    // format = 'format' IDENTIFIER formatParameters? extends? '{' option* formatRule* '}' ;
    fun format(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (ns: FormatNamespace) -> FormatSet {
        val name = SimpleName(children[1] as String)
        val parameters = (children[2] as List<FunctionParameter>?) ?: emptyList()
        val extendsFunc = (children[3] as List<(ns: FormatNamespace) -> DefinitionReference<FormatSet>>?) ?: emptyList()
        val optionsList = (children[5] as List<Pair<String, Any>>)
        val rules: List<AglFormatRule> = children[6] as List<AglFormatRule>

        val options = OptionHolderDefault(null, optionsList.toMap())
        return { ns ->
            val extends = extendsFunc.map { it.invoke(ns) }
            FormatSetDefault(ns, name, extends, options, rules, parameters).also { setLocationFor(it, nodeInfo, sentence) }
        }
    }

    // formatParameters = '(' [parameter / ',']* ')' ;
    private fun formatParameters(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<FunctionParameter> =
        (children[1] as List<Any>).toSeparatedList<Any, FunctionParameter, String>().items

    // extends = ':' [possiblyQualifiedName / ',']+ ;
    fun extends(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): List<(ns: FormatNamespace) -> DefinitionReference<FormatSet>> {
        val extendNameList = children[1] as List<PossiblyQualifiedName>
        val sl = extendNameList.toSeparatedList<Any, PossiblyQualifiedName, String>()
        val extended = sl.items.map {
            // need to manually add the Reference as it is not seen by the super class
            { ns: FormatNamespace ->
                DefinitionReferenceDefault<FormatSet>(ns, it).also { setLocationFor(it, nodeInfo, sentence) }
            }
        }
        return extended
    }

    //formatRule = namedTypeReference '->' expression ;
    fun formatRule(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): AglFormatRule {
        val forTypeName = children[0] as NamedTypeReference
        val expression = children[2] as Expression
        return AglFormatRuleDefault(forTypeName, expression).also { setLocationFor(it, nodeInfo, sentence) }
    }

    // viaFormatSet = 'via' possiblyQualifiedName ;
    private fun viaFormatSet(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PossiblyQualifiedName =
        children[1] as PossiblyQualifiedName

    //formatExpression = expression viaFormatSet? | Template::templateString ;
    fun templateExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): FormatExpression =
        children[0] as FormatExpressionTemplate

    // embeddedExpression = expression viaFormatSet? ;
    private fun embeddedExpression(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): FormatEmbeddedExpression {
        val expression = children[0] as Expression
        val via = children[1] as PossiblyQualifiedName?
        return FormatEmbeddedExpressionDefault(expression,via)
    }

    // separatedList = rootExpression 'sep' separator viaFormatSet? ;
    private fun separatedList(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): FormatSeparatedList {
        val propertyReference = children[0] as Expression
        val separator = children[2] as Expression
        val via = children[3] as PossiblyQualifiedName?
        return FormatSeparatedListDefault(propertyReference,separator, via)
    }

    // separator = STRING | rootExpression ;
    private fun separator(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Expression {
        return when (nodeInfo.alt.option.value) {
            0 -> {
                val value = children[0] as String
                val value2 = unquoteAglString(value)
                LiteralExpressionDefault(StdLibDefault.String.qualifiedTypeName,value2)
            }
            1 -> children[0] as Expression
            else -> error("Option not supported ${nodeInfo.alt.option.value}")
        }
    }

}
