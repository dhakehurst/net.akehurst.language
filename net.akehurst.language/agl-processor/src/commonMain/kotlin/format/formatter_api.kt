/**
 * Copyright (C) 2023 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.formatter.api

import net.akehurst.language.expressions.api.FunctionParameter

import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.api.WhenOption
import net.akehurst.language.expressions.api.WhenOptionElse

interface AglFormatDomain : Domain<FormatNamespace, FormatDefinition> {

    val defaultWhiteSpace: String

    /**
     * all format rules indexed by the type name that the rule applies to
     */
    val rules: Map<SimpleName, AglFormatRule>

    fun findFirstFunctionDefinitionByNameOrNull(functionName: SimpleName): FormatFunctionDefinition?
    fun findFirstFormatSetDefinitionByNameOrNull(formatSetName: PossiblyQualifiedName): FormatSet?
}

interface FormatNamespace : Namespace<FormatDefinition> {
    val function: List<FormatFunctionDefinition>
    val formatSet: List<FormatSet>
}

interface FormatSetReference {
    val localNamespace: FormatNamespace
    val nameOrQName: PossiblyQualifiedName
    val resolved: FormatSet?

    fun resolveAs(resolved: FormatSet)
}

interface FormatDefinition : Definition<FormatDefinition>

interface FormatFunctionDefinition : FormatDefinition, FunctionDefinitionFloating {

}

interface FormatSet : FormatDefinition {
    override val namespace: FormatNamespace

    /**
     * EP57: the values that formatting with this format set needs from the caller (e.g. FormatOptions.environment),
     * written `format F(p: T, ...)`; in the rules each is a named value of the declared type
     */
    val parameters: List<FunctionParameter>
    val extends: List<FormatSetReference>
    val rules: List<AglFormatRule>
    val allRules:List<AglFormatRule>
}

interface AglFormatRule {
    val forTypeName: TypeReference
    val formatExpression: Expression
}

interface FormatExpression : Expression {

}

interface FormatEmbeddedExpression : FormatExpression {
    val expression: Expression
    val via: PossiblyQualifiedName?
}

interface FormatExpressionTemplate : FormatExpression {
    val content: List<TemplateElement>
}

interface FormatExpressionWhen : FormatExpression {
    val options: List<FormatWhenOption>
}

interface FormatWhenOption : WhenOption {
    val format: FormatExpression
}

interface FormatWhenOptionElse : WhenOptionElse {
    val format: FormatExpression
}

interface FormatSeparatedList {
    val listExpression: Expression
    val separator: Expression
    val via: PossiblyQualifiedName?
}

interface TemplateElement

interface TemplateElementText : TemplateElement {
    val text: String
}

interface TemplateElementExpressionProperty : TemplateElement {
    val propertyName: String
}

interface TemplateElementExpressionList : TemplateElement {
    val formatSeparatedList: FormatSeparatedList
}

interface TemplateElementExpressionListSeparator {
    val value:String
    val isNamedOfValue:Boolean
}


interface TemplateElementExpressionEmbedded : TemplateElement {
    val expression: FormatExpression
}