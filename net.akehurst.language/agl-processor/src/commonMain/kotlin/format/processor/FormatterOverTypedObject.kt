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

package net.akehurst.language.format.processor

import net.akehurst.language.base.api.key
import net.akehurst.language.asm.api.AsmEnumLiteral
import net.akehurst.language.expressions.asm.withLastStepAsReference
import net.akehurst.kotlinx.collections.lazyMap
import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.agl.processor.FormatResultDefault
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.api.processor.FormatResult
import net.akehurst.language.api.processor.FormatString
import net.akehurst.language.api.processor.Formatter
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.asm.api.AsmReference
import net.akehurst.language.base.api.Formatable
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.FunctionCall
import net.akehurst.language.expressions.api.LiteralExpression
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.formatter.api.*
import net.akehurst.language.agl.util.ReentrantLockCommon
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault

class FormatterOverTypedObject(
    override val formatDomain: AglFormatDomain,
    objectGraph: ObjectGraphAccessorMutator
) : ExpressionsInterpreterOverTypedObjectCombined(objectGraph), Formatter {

    // the referring side of references: '&p' gives the reference of a 'ref' property, the value of any other
    override val referenceOfOtherPropertyIsValue: Boolean get() = true

    /**
     * A formatter like this one over [objectGraph], e.g. a front with an IssueHolder of its own (A3):
     * the issues of a format with it, and of the reads it makes, go to that front's holder only (see [withIssues]).
     */
    override fun forObjectGraph(objectGraph: ObjectGraphAccessorMutator): FormatterOverTypedObject =
        FormatterOverTypedObject(formatDomain, objectGraph).also { it.typeLookup = this.typeLookup }

    /** a formatter like this one that reports to [issues] (its [FormatResult]s hold those issues) */
    override fun withIssues(issues: IssueHolder): FormatterOverTypedObject = forObjectGraph(objectGraph.withIssues(issues))

    companion object {
        const val EVC_FORMAT_SET_NAME = "§EVC_FORMAT_SET_NAME"
        const val EOL_NAME = $$"$EOL"

        /** the property name of '$EOL' written in a template (the template element drops the '$') */
        const val EOL_PROPERTY_NAME = "EOL"
        val prefixMatchPattern = Regex("\\s+")

        suspend fun <T> Iterable<T>.joinToStringSuspend(
            separator: CharSequence = ", ",
            prefix: CharSequence = "",
            postfix: CharSequence = "",
            limit: Int = -1,
            truncated: CharSequence = "...",
            transform: (suspend (T) -> CharSequence)? = null
        ): String {
            val buffer = StringBuilder()
            buffer.append(prefix)
            var count = 0
            for (element in this) {
                if (++count > 1) buffer.append(separator)
                if (limit < 0 || count <= limit) {
                    buffer.append(transform?.invoke(element) ?: "")
                } else break
            }
            if (limit >= 0 && count > limit) buffer.append(truncated)
            buffer.append(postfix)
            return buffer.toString()
        }
    }

    private val _formatSet: Map<PossiblyQualifiedName, FormatSet> = lazyMap { formatSetName: PossiblyQualifiedName ->
        formatDomain.findFirstFormatSetByPossiblyQualifiedNameOrNull(formatSetName) ?: error("FormatSet named '${formatSetName.value}' cannot be found")
    }
    /**
     * the rules of a format set with their evaluated types, in priority order: the own rules (as written),
     * then the rules of each extended format set (in the order of 'extends', each in its own priority order).
     * A rule for a type that already has a rule earlier in the list is not used (an own rule replaces the extended rule).
     */
    private val _rules: Map<PossiblyQualifiedName, List<Pair<TypeInstance, AglFormatRule>>> = lazyMap { formatSetName: PossiblyQualifiedName ->
        val fs = formatDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(formatSetName) ?: error("FormatSet named '${formatSetName.value}' cannot be found")
        when (fs) {
            is FormatSet -> {
                val result = mutableListOf<Pair<TypeInstance, AglFormatRule>>()
                fun addRules(set: FormatSet, visited: MutableSet<FormatSet>) {
                    if (visited.add(set)) {
                        set.rules.forEach { rl ->
                            // the type as visible from the format's namespace (its imports first), as the semantic analyser finds it
                            val ti = formatTypeOrNull(listOf(objectGraph.typesDomain), set, rl.forTypeName.typeName)
                                ?.type(rl.forTypeName.typeArguments.map { super.evaluateTypeReference(it).asTypeArgument }, rl.forTypeName.isNullable)
                                ?: super.evaluateTypeReference(rl.forTypeName)
                            if (result.none { it.first == ti }) result.add(Pair(ti, rl))
                        }
                        set.extends.forEach { ref -> ref.resolved?.let { addRules(it, visited) } }
                    }
                }
                addRules(fs, mutableSetOf())
                result
            }

            else -> error("Definition named '${formatSetName.value}' is not a FormatSet")
        }
    }
    private val _ruleFor = mutableMapOf<Pair<PossiblyQualifiedName, TypeInstance>, AglFormatRule?>()
    private val _output = mutableMapOf<String, String>()

    // the caches, the outputs and the issues of the object graph are shared by all calls, so one format at a time
    private val _lock = ReentrantLockCommon()

    /**
     * The rule for the most specific of the types (of the rules) that [type] conforms to.
     * If several of them are most specific (e.g. unrelated supertypes of [type]), the first in priority order is used
     * (own rules before rules of extended format sets, then as written) and a warning is given.
     */
    fun findRuleFor(formatSetName: PossiblyQualifiedName, type: TypeInstance): AglFormatRule? {
        val key = Pair(formatSetName, type)
        if (_ruleFor.containsKey(key)) return _ruleFor[key]
        val candidates = _rules[formatSetName]?.filter { (ti, _) -> conformsToRuleType(type, ti) } ?: emptyList()
        val mostSpecific = candidates.filter { c ->
            candidates.none { o -> o !== c && conformsToRuleType(o.first, c.first) && conformsToRuleType(c.first, o.first).not() }
        }
        if (mostSpecific.size > 1) {
            issueWarn(
                mostSpecific[0].second, AglFormatIssues.FMT_101_AMBIGUOUS_RULE,
                "Format rules for ${mostSpecific.joinToString { "'${it.first.typeName.value}'" }} all match type '${type.typeName.value}' in formatSet '${formatSetName.value}', using the rule for '${mostSpecific[0].first.typeName.value}'"
            )
        }
        val rule = mostSpecific.firstOrNull()?.second
        _ruleFor[key] = rule
        return rule
    }

    /**
     * EP59 (David 2026-12-14): the type of a rule written without type arguments, for a type that has type parameters (e.g. 'Pair'),
     * stands for that type with any type arguments (as Kotlin's 'Pair<*, *>'); otherwise [type] must conform to it.
     * So a rule for 'Pair<String, Decl>' is more specific than a rule for 'Pair'.
     */
    private fun conformsToRuleType(type: TypeInstance, ruleType: TypeInstance): Boolean = when {
        type.conformsTo(ruleType) -> true
        ruleType.typeArguments.isEmpty() -> {
            val rd = ruleType.resolvedDefinitionOrNull
            val td = type.resolvedDefinitionOrNull
            null != rd && null != td && rd.typeParameters.isNotEmpty() && td.conformsTo(rd)
        }

        else -> false
    }

    override fun formatSelf(formatSetName: PossiblyQualifiedName, self: Any): FormatResult = _lock.withLock {
        val typesSelf = objectGraph.toTypedObject(self, StdLibDefault.AnyType)
        val evc = EvaluationContext.ofSelf(typesSelf)
        format(formatSetName, evc)
    }

    override fun format(formatSetName: PossiblyQualifiedName, evc: EvaluationContext): FormatResult = _lock.withLock {
        if (evc.namedValues.contains(EOL_NAME).not()) {
            evc.setNamedValue(EOL_NAME, objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "\n"))
        }
        // EC3: an unknown format set is an issue, not an exception; nothing is formatted
        if (null == formatDomain.findFirstFormatSetByPossiblyQualifiedNameOrNull(formatSetName)) {
            issueError(null, AglFormatIssues.FMT_102_FORMAT_SET_NOT_FOUND, "Format set '${formatSetName.value}' cannot be found")
            return@withLock FormatResultDefault(_output + Pair(FormatResultDefault.DEFAULT, ""), issues)
        }
        checkParameterValues(formatSetName, evc)
        val str = formatEvc(formatSetName, evc)
        FormatResultDefault(_output + Pair(FormatResultDefault.DEFAULT, str), issues)
    }

    /**
     * EP57: each parameter of the format set needs a value (e.g. from FormatOptions.environment): a missing value is an error
     * and \$nothing is used; a value whose type does not conform to the declared type (type arguments are not compared,
     * the run-time element types of collections are not known) is a warning
     */
    private fun checkParameterValues(formatSetName: PossiblyQualifiedName, evc: EvaluationContext) {
        val formatSet = formatDomain.findFirstFormatSetByPossiblyQualifiedNameOrNull(formatSetName) ?: return
        formatSet.parameters.forEach { p ->
            val value = evc.getOrInParent(p.name)
            when {
                null == value -> {
                    issueError(formatSet, AglFormatIssues.FMT_103_NO_PARAMETER_VALUE, "No value for parameter '${p.name}' of format set '${formatSet.qualifiedName.value}', \$nothing is used")
                    evc.setNamedValue(p.name, objectGraph.nothing())
                }

                else -> {
                    val declared = evaluateTypeReferenceOrNull(p.typeRef, null) // null: unknown type, reported by the semantic analysis
                    val valueDef = value.type.resolvedDefinitionOrNull
                    val declaredDef = declared?.resolvedDefinitionOrNull
                    if (null != valueDef && null != declaredDef && valueDef != StdLibDefault.NothingType.resolvedDefinition && valueDef.conformsTo(declaredDef).not()) {
                        issueWarn(
                            formatSet, AglFormatIssues.FMT_104_PARAMETER_VALUE_TYPE,
                            "The value for parameter '${p.name}' of format set '${formatSet.qualifiedName.value}' has type '${valueDef.name.value}' but the parameter has type '${declaredDef.name.value}'"
                        )
                    }
                }
            }
        }
    }

    private fun formatEvc(formatSetName: PossiblyQualifiedName, evc: EvaluationContext): String {
        val self = evc.self
        val resultStr = when (self) {
            null -> ""
            else -> when {
                // a reference is formatted as the text that refers, not as the element it refers to (whether resolved or not)
                self.self is AsmReference -> (self.self as AsmReference).referenceString
                self.type.isCollection && self.type.typeArguments.isNotEmpty() -> {
                    val selfRaw = self.self
                    val (coll, elType) = when {
                        selfRaw is Iterable<*> -> Pair(selfRaw.toList(), self.type.typeArguments[0].type)
                        selfRaw is Map<*, *> -> Pair(selfRaw.toList(), StdLibDefault.Pair.type(self.type.typeArguments))
                        else -> Pair(null, null)
                    }
                    when {
                        null == coll -> error("type.isCollection but self is not Iterable!")
                        null == elType -> error("type.isCollection but self is not Iterable!")
                        else -> {
                            val formatRule = findRuleFor(formatSetName, elType)
                            coll.joinToString("") {
                                if (it is AsmReference) return@joinToString it.referenceString
                                val typedElem = self.accessor.toTypedObject(it, elType)
                                val elemEvc = evc.childSelf(typedElem)
                                val resStr = when (formatRule) {
                                    null -> formatWhenNoRule(formatSetName, elType, elemEvc)
                                    else -> formatExpression(formatSetName, elemEvc, formatRule.formatExpression)
                                }
                                setAdditionalOutputIfRequired(typedElem, formatSetName, resStr)
                            }
                        }
                    }
                }

                else -> {
                    val formatRule = findRuleFor(formatSetName, self.type)  //model?.rules?.get(self.type.typeName)
                    val resStr = when (formatRule) {
                        null -> formatWhenNoRule(formatSetName, self.type, evc)
                        else -> formatExpression(formatSetName, evc, formatRule.formatExpression)
                    }
                    setAdditionalOutputIfRequired(self, formatSetName, resStr)
                }
            }
        }

        return resultStr
    }

    /** the option of [formatSet], else of the format sets it extends (in the order of 'extends'): an own option replaces an inherited one */
    private fun findOption(formatSet: FormatSet, name: String, visited: MutableSet<FormatSet>): Any? = when {
        visited.add(formatSet).not() -> null
        else -> formatSet.options.get<Any>(name) ?: formatSet.extends.firstNotNullOfOrNull { ref -> ref.resolved?.let { findOption(it, name, visited) } }
    }

    private fun setAdditionalOutputIfRequired(self: TypedObject, formatSetName: PossiblyQualifiedName, resultStr: String): String {
        val formatSet = _formatSet[formatSetName] ?: error("Format named '${formatSetName.value}' cannot be found")
        val outputOptionAny: Any? = findOption(formatSet, "output", mutableSetOf())
        return when {
            null == outputOptionAny -> resultStr // nothing needed - use result string
            else -> when {
                outputOptionAny !is LiteralExpression -> {
                    issueError(null, AglFormatIssues.FMT_105_OUTPUT_NOT_LITERAL, "The option '#output' must be a literal String.")
                    ""
                }

                outputOptionAny.value !is String -> {
                    issueError(null, AglFormatIssues.FMT_105_OUTPUT_NOT_LITERAL, "The option '#output' must be a literal String.")
                    ""
                }

                else -> {
                    val outputOption = (outputOptionAny.value as String)
                    val applicableTypeName = outputOption.substringBefore("->").trim()
                    val applicableType = typesDomain.findFirstDefinitionOrNull(SimpleName(applicableTypeName))
                    when {
                        null == applicableType -> {
                            issueError(null, AglFormatIssues.FMT_106_OUTPUT_TYPE_NOT_FOUND, "The applicable type '$applicableTypeName' of the option '#output' is not found.")
                            ""
                        }

                        !self.type.resolvedDefinition.conformsTo(applicableType) -> resultStr // do nothing type not applicable
                        else -> {
                            val formatExpr = """
                            namespace temp
                            format Temp {
                              $outputOption
                            }
                        """
                            val outputFmtDom = Agl.formatDomain(FormatString(formatExpr), typesDomain)
                            when {
                                outputFmtDom.allIssues.errors.isNotEmpty() || null == outputFmtDom.asm -> {
                                    issueError(null, AglFormatIssues.FMT_107_OUTPUT_DIRECTIVE, "Cannot process the output directive '$outputOption'.")
                                    issues.addAll(outputFmtDom.allIssues)
                                }

                                else -> {
                                    // self is accessed as the rest of the format is (S6)
                                    val outputName = Agl.format(outputFmtDom.asm!!, objectGraph, self)
                                    when {
                                        outputName.issues.errors.isNotEmpty() || null == outputName.sentence -> {
                                            issueError(null, AglFormatIssues.FMT_107_OUTPUT_DIRECTIVE, "Cannot process the output directive '$outputOption'.")
                                            issues.addAll(outputName.issues)
                                        }

                                        else -> when {
                                            _output.contains(outputName.sentence!!) -> {
                                                issueError(null, AglFormatIssues.FMT_108_DUPLICATE_OUTPUT, "Output named '${outputName.sentence!!}' is already defined.")
                                            }

                                            else -> _output[outputName.sentence!!] = resultStr
                                        }
                                    }
                                }

                            }
                            ""
                        }
                    }
                }
            }
        }
    }

    private fun formatWhenNoRule(formatSetName: PossiblyQualifiedName, elType: TypeInstance, evc: EvaluationContext): String {
        when {
            elType.isPrimitive -> Unit // not need to warn
            elType.resolvedDefinitionOrNull is EnumType -> Unit // an enum value prints as its literal
            evc.self?.self is Formatable -> Unit // MA2: an object without a format rule is printed by its asString
            else -> issueWarn(null, AglFormatIssues.FMT_109_NO_RULE, "No format rule found for type '${elType.typeName.value}' in formatSet '${formatSetName.value}'.")
        }
        val self = evc.self
        return when (self) {
            null -> ""
            else -> when {
                self.self is Formatable -> (self.self as Formatable).asString()
                else -> formatWhenNoRuleBasedOnTypeInfo(formatSetName, evc, self)
            }
        }
    }

    private fun formatWhenNoRuleBasedOnTypeInfo(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, self: TypedObject): String {
        val selfType = self.type.resolvedDefinition
        return when (selfType) {
            is SpecialType -> when {
                StdLibDefault.NothingType.resolvedDefinition == selfType -> ""
                StdLibDefault.AnyType.resolvedDefinition == selfType -> {
                    issues.warn(null, AglFormatIssues.FMT_109_NO_RULE, "No formatting rule found for type '${self?.type?.typeName?.value}'.")
                    self.self.toString()
                }

                else -> error("SpecialType not handled '${self.type.resolvedDefinition::class.simpleName}'")
            }

            is PrimitiveType -> objectGraph.valueOf(self).toString()
            // BT1: a Kotlin enum constant prints as its literal
            is EnumType -> objectGraph.valueOf(self).let { v ->
                when (v) {
                    is Enum<*> -> selfType.literalOfImplementationName(v.name)
                    is AsmEnumLiteral -> v.literal // EP61
                    else -> v.toString()
                }
            }
            is SingletonType, is ValueType -> {
                issues.warn(null, AglFormatIssues.FMT_109_NO_RULE, "No formatting rule found for type '${self?.type?.typeName?.value}'.")
                objectGraph.valueOf(self).toString()
            }

            is CollectionType -> when {
                selfType.isStdList || selfType.isStdSet -> {
                    val coll = objectGraph.valueOf(self) as Collection<Any>
                    coll.joinToString(separator = "") {
                        val tobj = objectGraph.toTypedObject(it, StdLibDefault.AnyType)
                        formatEvc(formatSetName, evc.childSelf(tobj))
                    }
                }

                selfType.isStdMap -> {
                    val coll = objectGraph.valueOf(self) as Map<Any, Any>
                    coll.values.joinToString(separator = "") { //TODO: what about the keys !
                        val tobj = objectGraph.toTypedObject(it, StdLibDefault.AnyType)
                        formatEvc(formatSetName, evc.childSelf(tobj))
                    }
                }

                else -> TODO()
            }

            is StructuredType -> {
                val containedProps = self.type.resolvedDefinition.allProperty
                    .filter { pdecl -> pdecl.isComposite || pdecl.isPrimitive || pdecl.holdsValue }
                when {
                    containedProps.isNotEmpty() -> containedProps.map { pdecl ->
                        val propValue = self.getProperty(pdecl.name.value)
                        formatEvc(formatSetName, evc.childSelf(propValue))
                    }.joinToString(separator = "") { it }

                    else -> self.self.toString()
                }
            }

            else -> error("Subtype of TypeDeclaration not handled '${self.type.resolvedDefinition::class.simpleName}'")
        }
    }

    private fun formatExpression(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, formatExpr: Expression): String = when (formatExpr) {
        is FormatEmbeddedExpression -> formatEmbeddedExpression(formatSetName, evc, formatExpr)
        is FormatExpressionTemplate -> formatFromTemplate(formatSetName, evc, formatExpr)
        //is FormatExpressionWhen -> formatFromWhen(formatSetName, evc, formatExpr)
        else -> evalExpressionAsString(formatSetName, evc, formatExpr)
    }

    private fun formatEmbeddedExpression(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, formatExpr: FormatEmbeddedExpression): String {
        val res = formatEvaluateExpression(formatSetName, evc, formatExpr.expression)
        val value = res.self
        return when (value) {
            null -> {
                issueError(formatExpr, AglFormatIssues.FMT_110_EXPRESSION_NULL, "Expression should result in a value, got 'null'")
                ""
            }

            is String -> value as String
            else -> {
                val via = formatExpr.via ?: formatSetName
                formatEvc(via, evc.childSelf(res))
            }
        }
    }

    private fun evalExpressionAsString(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, expression: Expression): String {
        val res = formatEvaluateExpression(formatSetName, evc, expression)
        val value = res.self
        return when (value) {
            null -> {
                issueError(expression, AglFormatIssues.FMT_110_EXPRESSION_NULL, "Expression should result in a value, got 'null'")
                ""
            }

            is String -> value as String
            else -> {
                issueError(expression, AglFormatIssues.FMT_111_EXPRESSION_NOT_STRING, "Expression should result in a String, got '${value::class.simpleName}'")
                "ERROR"
            }
        }
    }

    private fun formatFromTemplate(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, formatExpr: FormatExpressionTemplate): String {
        val sb = StringBuilder()
        when (formatExpr.content.size) {
            0 -> Unit
            1 -> {
                val text = formatTemplateContent(formatSetName, evc, formatExpr.content.last())
                sb.append(text)
            }

            else -> {
                // find the shortest prefix
                val textContent = formatExpr.content
                    .filter { it is TemplateElementText }
                    .associateWith { formatTemplateContent(formatSetName, evc, it) }
                val prefix = computePrefix(textContent.values)

                //handle first element
                val firstContent = formatTemplateContent(formatSetName, evc, formatExpr.content[0])
                //val prefix = computePrefix(firstContent)
                val firstWithoutLeadingEol = firstContent.substringAfter("\n", firstContent)
                val withPrefixRemoved1 = removePrefixFromAllLines(firstWithoutLeadingEol, prefix)
                sb.append(withPrefixRemoved1)

                // handle mid elements
                val contentMid = formatExpr.content.drop(1).dropLast(1) //TODO: if < 3 elements ?
                var indent = computeIndent(withPrefixRemoved1)
                var previousWasEmpty = false
                for (elem in contentMid) {
                    val res = formatTemplateContent(formatSetName, evc, elem)
                    if (res.isEmpty()) {
                        previousWasEmpty = true
                    } else {
                        val res2 = when (previousWasEmpty) {
                            true -> dropEmptyExpressionLine(sb, res) ?: res.trimStart('\n')
                            else -> res
                        }
                        val withPrefixRemoved = if (elem is TemplateElementText) {
                            removePrefixFromAllLines(res2, prefix)
                        } else {
                            addIndent(res2, indent)
                        }
                        if (elem is TemplateElementText) {
                            indent = computeIndent(removePrefixFromAllLines(res, prefix))
                        }
                        sb.append(withPrefixRemoved)
                        previousWasEmpty = false
                    }
                }

                // handle last element
                if (formatExpr.content.last() is TemplateElementText) {
                    val lastContent = formatTemplateContent(formatSetName, evc, formatExpr.content.last()).let {
                        when {
                            previousWasEmpty -> dropEmptyExpressionLine(sb, it) ?: it
                            else -> it
                        }
                    }
                    val lc = removePrefixFromAllLines(lastContent, prefix)
                    val trimmedLast = if (lc.contains("\n") && lc.substringAfterLast("\n").isBlank()) {
                        lc.substringBeforeLast("\n")
                    } else {
                        lc
                    }
                    sb.append(trimmedLast)
                } else {
                    val lastContent = formatTemplateContent(formatSetName, evc, formatExpr.content.last())
                    val lc = addIndent(lastContent, indent)
                    sb.append(lc)
                }
            }
        }

        return sb.toString()
    }

    /**
     * An expression that stood alone on its line formatted to "" (the text before it, already in [sb], ends with
     * a line holding only whitespace, and [followingText] starts a new line): drop that whole line,
     * i.e. its indentation and the EOL that starts it (or, for the first line, the EOL that ends it).
     * Returns the following text to append, or null if the expression did not stand alone on its line.
     */
    private fun dropEmptyExpressionLine(sb: StringBuilder, followingText: String): String? {
        if (followingText.startsWith('\n')) {
            val eolIndex = sb.lastIndexOf("\n")
            if (sb.substring(eolIndex + 1).isBlank()) {
                return if (eolIndex >= 0) {
                    sb.setLength(eolIndex)
                    followingText
                } else {
                    sb.setLength(0)
                    followingText.removePrefix("\n")
                }
            }
        }
        return null
    }

    private fun computePrefix(texts: Collection<String>): String {
        val lines = texts.flatMap {
            it.splitToSequence("\n") // get all text
                .drop(1)             // that is after an EOL
        }
            .dropLast(1) // don't consider very last line, which is closing quote
        val prefixes = lines
            .filter { it.isNotEmpty() }
            .map { prefixMatchPattern.matchAt(it, 0)?.value ?: "" }
        return prefixes.minByOrNull { it.length } ?: ""
    }

    private fun computePrefix(txt: String): String {
        return when {
            txt.startsWith("\n") -> {
                val txt = txt.substringAfter("\n")
                val len = txt.length - txt.trimStart().length
                txt.substring(0, len)
            }

            else -> ""
        }
    }

    private fun computeIndent(txt: String): String {
        return when {
            txt.contains("\n") -> {
                val txt = txt.substringAfterLast("\n")
                val len = txt.length - txt.trimStart().length
                txt.substring(0, len)
            }

            else -> ""
        }
    }

    /** the lines of a formatted value (not template text) after its first get [indent]: their own indentation is kept */
    private fun addIndent(txt: String, indent: String): String = when {
        txt.contains("\n") -> {
            val lines = txt.split("\n")
            lines[0] + "\n" + lines.drop(1).joinToString("\n") { if (it.isEmpty()) it else indent + it }
        }
        else -> txt
    }

    private fun removePrefixAddIndent(txt: String, prefix: String, indent: String): String {
        return when {
            txt.contains("\n") -> {
                val lines = txt.split("\n")
                val first = lines[0]
                val adjusted = lines.drop(1).map {
                    when {
                        it.startsWith(prefix) -> indent + it.removePrefix(prefix)
                        else -> indent + it
                    }
                }
                first + "\n" + adjusted.joinToString("\n")
            }

            else -> txt
        }
    }

    private fun removePrefixFromAllLines(txt: String, prefix: String): String {
        if (prefix.isEmpty()) return txt
        return txt.split("\n").joinToString("\n") { line ->
            if (line.startsWith(prefix)) line.removePrefix(prefix) else line
        }
    }

    private fun formatTemplateContent(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, content: TemplateElement): String {
        return when (content) {
            is TemplateElementText -> formatTemplateElementText(formatSetName, evc, content)
            is TemplateElementExpressionProperty -> formatTemplateElementExpressionSimple(formatSetName, evc, content)
            is TemplateElementExpressionList -> formatTemplateElementExpressionList(formatSetName, evc, content)
            is TemplateElementExpressionEmbedded -> formatTemplateElementExpressionEmbedded(formatSetName, evc, content)
            else -> error("Internal error: subtype of TemplateElement not handled: '${content::class.simpleName}'")
        }
    }

    private fun formatTemplateElementText(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, templateElement: TemplateElementText): String {
        return templateElement.text
    }

    private fun formatTemplateElementExpressionSimple(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, templateElement: TemplateElementExpressionProperty): String {
        // '$EOL' in a template is the new line (as '${$EOL}'), not a property 'EOL' (write '${EOL}' for that)
        val value = when (templateElement.propertyName) {
            EOL_PROPERTY_NAME -> getNamedValue(evc, EOL_NAME)
            else -> getNamedValue(evc, templateElement.propertyName)
        }
        return when {
            value.self is AsmReference -> (value.self as AsmReference).referenceString
            value.type.isPrimitive -> objectGraph.valueOf(value).toString()
            else -> formatEvc(formatSetName, evc.childSelf(value))
        }
    }

    private fun formatTemplateElementExpressionList(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, templateElement: TemplateElementExpressionList): String {
        val self = evc.self
        return when (self) {
            null -> ""
            else -> {
                val frmtSepList = templateElement.formatSeparatedList
                val typedlist = formatEvaluateExpression(formatSetName, evc, frmtSepList.listExpression)
                val typedSep = formatEvaluateExpression(formatSetName, evc, frmtSepList.separator)
                val obj = objectGraph.valueOf(typedlist)
                when (obj) {
                    is Collection<*> -> {
                        val list = obj.toList()
                        val sep = objectGraph.valueOf(typedSep) as String
                        val via = frmtSepList.via ?: formatSetName
                        (list as List<Any>).joinToString(separator = sep) {
                            val typedElement = objectGraph.toTypedObject(it, typedlist.type.typeArguments[0].type)
                            formatEvc(via, evc.childSelf(typedElement))
                        }
                    }

                    is Map<*, *> -> {
                        val list = obj.entries.map { (key, value) -> Pair(key, value) }
                        val sep = objectGraph.valueOf(typedSep) as String
                        val via = frmtSepList.via ?: formatSetName
                        val entryType = StdLibDefault.Pair.type(typedlist.type.typeArguments)
                        (list as List<Pair<Any, Any>>).joinToString(separator = sep) {
                            val typedElement = objectGraph.toTypedObject(it, entryType)
                            formatEvc(via, evc.childSelf(typedElement))
                        }
                    }

                    else -> {
                        issueError(templateElement, AglFormatIssues.FMT_112_NOT_A_COLLECTION, "Expected a collection object but got a '${obj::class.simpleName}'")
                        $$"$ERROR"
                    }
                }

            }
        }
    }

    private fun formatTemplateElementExpressionEmbedded(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, templateElement: TemplateElementExpressionEmbedded): String {
        val v = formatEvaluateExpression(formatSetName, evc, templateElement.expression)
        val value = objectGraph.valueOf(v)
        return when (value) {
            is AsmReference -> value.referenceString
            else -> value as String
        }
    }

    // TODO(David FD8): only reached for a FormatExpressionWhen, which is never created
    private fun formatFromWhen(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, formatExpr: FormatExpressionWhen): String {
        for (opt in formatExpr.options) {
            val condValue = formatEvaluateExpression(formatSetName, evc, opt.condition)
            when (condValue.type) {
                StdLibDefault.Boolean -> {
                    if (objectGraph.valueOf(condValue) as Boolean) {
                        val result = formatExpression(formatSetName, evc, opt.format)
                        return result // return after first condition found that is true
                    } else {
                        //condition not true
                    }
                }

                // EC3: an issue, not an exception; the option is not used
                else -> issueError(opt.condition, AglFormatIssues.FMT_113_CONDITION_NOT_BOOLEAN, "Conditions/Options in a when expression must result in a Boolean value: '${opt.condition}'")
            }
        }
        return ""
    }

    private fun getNamedValue(evc: EvaluationContext, name: String): TypedObject {
        val fromEvc = evc.getOrInParent(name)
        return when {
            null != fromEvc -> fromEvc
            else -> {
                val self = evc.self
                when (self) {
                    null -> objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, "")
                    else -> {
                        // a reference is formatted as the text that refers, not as the element it refers to
                        propertyAsReference(self, name)
                    }
                }
            }
        }
    }

    fun formatEvaluateExpression(formatSetName: PossiblyQualifiedName, evc: EvaluationContext, expression: Expression): TypedObject {
        val typedFsm = objectGraph.toTypedObject(formatSetName.value, StdLibDefault.String)
        val newEvc = evc.child(mapOf(EVC_FORMAT_SET_NAME to typedFsm))
        // a reference is formatted as the text that refers, so the last property read gives the reference itself ('&')
        return evaluateExpression(newEvc, expression.withLastStepAsReference())
    }

    // --- override Expression Interpreter ---

    // need to override ExpressionsInterpreter.evaluateExpression so that embedded FormatExpressions are interpreted correctly
    override fun evaluateExpression(evc: EvaluationContext, expression: Expression): TypedObject = when (expression) {
        is FormatExpression -> {
            val formatSetName = (evc.getOrInParent(EVC_FORMAT_SET_NAME)?.self as? String)?.asPossiblyQualifiedName ?: error("evaluating a FormatExpression requires a formatSetName!")
            val fmt = when (expression) {
                is FormatEmbeddedExpression -> formatEmbeddedExpression(formatSetName, evc, expression)
                is FormatExpressionTemplate -> formatFromTemplate(formatSetName, evc, expression)
                is FormatExpressionWhen -> formatFromWhen(formatSetName, evc, expression)
                else -> error("Subtype of FormatExpression not handled in evaluateExpression '${expression::class.simpleName}'")
            }
            objectGraph.toTypedObject(fmt, StdLibDefault.AnyType)
        }

        else -> super.evaluateExpression(evc, expression)
    }

    override fun evaluateFunctionCall(evc: EvaluationContext, expression: FunctionCall): TypedObject {
        val funcName = expression.possiblyQualifiedName.value
        val func = this.formatDomain.findFirstFunctionOrNull(SimpleName(funcName))
        val argValues = expression.arguments.map {
            evaluateExpression(evc, it)
        }
        return when (func) {
            null -> {
                val decl = objectGraph.functionLib.findOwnedDeclarationOrNull(expression.possiblyQualifiedName.value)
                    ?: return issueErrorReturnNothing(expression, AglFormatIssues.FMT_114_FUNCTION_NOT_FOUND, "Function named '${expression.possiblyQualifiedName.value}' not found.") // EC3
                objectGraph.callFunction(decl, argValues) { tr -> evaluateTypeReference(tr) }
            }

            else -> when {
                null != func.execution -> {
                    val retType = func.returnTypeReference?.let { evaluateTypeReference(it) } ?: StdLibDefault.AnyType
                    val args = argValues.map { objectGraph.untyped(it) }
                    val res = func.execution!!.invoke(args)
                    objectGraph.toTypedObject(res, retType)
                }

                null != func.body -> {
                    val argMap = func.parameters.mapIndexed { idx, prm -> Pair(prm.name, argValues[idx]) }.associate { it }
                    // DP19a (David 28 Dec 2026): a function body runs with no current object
                    val newEvc = evc.child(argMap + Pair(net.akehurst.language.expressions.asm.RootExpressionDefault.SELF.name, objectGraph.nothing()))
                    evaluateFunctionBody(newEvc, func.returnTypeReference, func.body!!) // E1a: a nullable result type is a catch point
                }

                else -> {
                    issueError(expression, AglFormatIssues.FMT_115_FUNCTION_FAILED, "Function named '$funcName' could not be executed.")
                    objectGraph.nothing()
                }
            }
        }
    }


}