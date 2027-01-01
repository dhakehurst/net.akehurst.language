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

package net.akehurst.language.format.processor

import net.akehurst.language.grammarTypemodel.api.ruleWithoutOwnTypeNoteOrNull
import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.expressions.processor.ExpressionsIssues
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.base.api.key
import net.akehurst.language.agl.semanticAnalyser.reportDuplicateDefinitionName
import net.akehurst.language.agl.processor.SemanticAnalysisResultDefault
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.SemanticAnalysisOptions
import net.akehurst.language.api.processor.SemanticAnalysisResult
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.LocationMap
import net.akehurst.language.automaton.api.AutomatonKind
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.formatter.api.AglFormatDomain
import net.akehurst.language.formatter.api.FormatFunctionDefinition
import net.akehurst.language.formatter.api.FormatSet
import net.akehurst.language.formatter.api.FormatExpressionTemplate
import net.akehurst.language.formatter.api.TemplateElementExpressionProperty
import net.akehurst.language.formatter.api.TemplateElementExpressionList
import net.akehurst.language.formatter.api.TemplateElementExpressionEmbedded
import net.akehurst.language.formatter.api.FormatEmbeddedExpression
import net.akehurst.language.formatter.api.FormatExpressionWhen
import net.akehurst.language.formatter.api.FormatExpression
import net.akehurst.language.expressions.api.NamedTypeReference
import net.akehurst.language.expressions.api.UnionTypeReference
import net.akehurst.language.expressions.api.TupleTypeReference
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.objectgraph.api.FunctionLib
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.processor.ExpressionTypeResolver
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.formatter.api.AglFormatRule
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.grammar.api.Grammar
import net.akehurst.language.grammar.api.GrammarDomain
import net.akehurst.language.grammar.processor.AglGrammarSemanticAnalyser.Companion.findGrammarOrNull
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder

class AglFormatSemanticAnalyser : SemanticAnalyser<AglFormatDomain, SentenceContext> {

    companion object {
        fun findFormatSetOrNull(context: SentenceContext, localNamespace: QualifiedName, nameOrQName: PossiblyQualifiedName): FormatSet? =
            context.findItemListByQualifiedName(nameOrQName.asQualifiedName(localNamespace).parts.map { it.value }) { itemTypeName ->
                true
            }.firstOrNull()?.item as? FormatSet
    }

    private val _issues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
    private var _locationMap: LocationMap? = null

    override fun clear() {
        _issues.clear()
    }

//    override fun configure(configurationContext: SentenceContext<GrammarItem>, configuration: Map<String, Any>): List<LanguageIssue> {
//        return emptyList()
//    }

    override fun analyse(
        sentenceIdentity: Any?,
        asm: AglFormatDomain,
        locationMap: LocationMap?,
        options: SemanticAnalysisOptions<SentenceContext>
    ): SemanticAnalysisResult {
        this._locationMap = locationMap ?: LocationMapDefault()
        val context = options.sentenceContext
        if (null == context) {
            issueWarn(null, AglFormatIssues.FMT_001_NO_CONTEXT, "No ContextFromGrammarRegistry supplied, grammar references cannot be resolved", null)
        } else {
            checkFormatDomain(context,asm)
        }
        asm.reportDuplicateDefinitionName(_issues, locationMap, "format set", AglFormatIssues.FMT_011_DUPLICATE_FORMAT_SET)
        return SemanticAnalysisResultDefault(emptyList(), _issues)
    }

    private fun issueWarn(item: Any?, definition: LanguageIssueDefinition, message: String, data: Any?) {
        val location = this._locationMap?.get(item)
        _issues.warn(location, definition, message, data = data)
    }

    private fun issueError(item: Any, definition: LanguageIssueDefinition, message: String, data: Any?) {
        val location = this._locationMap?.get(item)
        _issues.error(location, definition, message, data = data)
    }

    private fun checkFormatDomain(context: SentenceContext?, domain: AglFormatDomain) {
        // first resolve all 'extends', so that the checks of each format set see the format sets it extends
        domain.namespace.forEach { ns -> ns.formatSet.forEach { this.resolveRefs(context, domain, it) } }
        val typesDomains = typesDomainsOf(context)
        domain.namespace.forEach { ns ->
            ns.definition.forEach { def ->
                when (def) {
                    is FormatSet -> {
                        val paramTypes = parameterTypes(typesDomains, def, true)
                        this.checkExtendedParameters(typesDomains, def, paramTypes)
                        this.checkRuleTypes(context, domain, def, paramTypes)
                    }

                    is FormatFunctionDefinition -> this.checkFunctionDefinition(domain, typesDomains, def)
                }

            }
        }
        domain.namespace.forEach { ns -> ns.formatSet.forEach { checkOverlappingRules(context, it) } }
    }

    /** DP19a (David 28 Dec 2026): a format function has no '\$self': its body and parameter defaults are checked where it is defined */
    private fun checkFunctionDefinition(formatDomain: AglFormatDomain, typesDomains: List<TypesDomain>, fn: FormatFunctionDefinition) {
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        val location = this._locationMap?.get(fn)
        val domain = typesDomains.firstOrNull() ?: return
        val ns = domain.namespace.firstOrNull { it !is StdLibDefault } ?: StdLibDefault
        val resolver = ExpressionTypeResolver(
            domain, ns, exprIssues, strict = true,
            specialValueTypes = mapOf(FormatterOverTypedObject.EOL_NAME to StdLibDefault.String),
            typeLookup = { name -> domain.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) },
            // a function body may be a template (or another format expression), typed as in a rule; a 'via' in a function is not checked
            // against the format set's parameters, because a function belongs to no format set
            otherExpressionType = { r, e, self -> formatExpressionType(r, e, self, location, mutableListOf()) },
            functionLib = object : FunctionLib {
                override val declaration: List<FunctionDefinitionFloating> get() = formatDomain.namespace.flatMap { it.function }
                override fun findOwnedDeclarationOrNull(functionName: String) = formatDomain.findFirstFunctionOrNull(SimpleName(functionName))
            },
            unknownFunctionIsError = false, refReadsBeforeResolution = true
        )
        resolver.checkFunctionDefinition(fn, location)
        exprIssues.errors.distinctBy { it.message }.forEach { i ->
            _issues.error(i.location ?: location, i.code, "Function '${fn.name.value}': ${i.message}", i.hint, data = i.data)
        }
    }

    private fun typesDomainsOf(context: SentenceContext?): List<TypesDomain> =
        context?.findOwnedItemList { it.value == TypesDomain::class.simpleName }?.mapNotNull { it.item as? TypesDomain } ?: emptyList()

    /**
     * EP57: the declared type of each parameter of [def], by name. When [report], a parameter declared twice, a default value
     * and (where the types of the language are known) an unknown type are errors; an unknown type is taken as Any.
     */
    private fun parameterTypes(typesDomains: List<TypesDomain>, def: FormatSet, report: Boolean): Map<String, TypeInstance> {
        val result = linkedMapOf<String, TypeInstance>()
        def.parameters.forEach { p ->
            if (report) {
                if (result.containsKey(p.name)) issueError(def, AglFormatIssues.FMT_002_DUPLICATE_PARAMETER, "Parameter '${p.name}' of format set '${def.qualifiedName.value}' is declared more than once", null)
                if (null != p.defaultValueExpression) issueError(def, AglFormatIssues.FMT_003_PARAMETER_DEFAULT_VALUE, "Parameter '${p.name}' of format set '${def.qualifiedName.value}' has a default value, format set parameters have no default values", null)
            }
            result[p.name] = typeOfParameterType(typesDomains, def, p.name, p.typeRef, report)
        }
        return result
    }

    private fun typeOfParameterType(typesDomains: List<TypesDomain>, def: FormatSet, paramName: String, typeRef: TypeReference, report: Boolean): TypeInstance {
        if (typeRef is UnionTypeReference) {
            // union types design (David 26 Dec 2026): the normalised union of the alternatives
            val alts = typeRef.alternatives.map { typeOfParameterType(typesDomains, def, paramName, it, report) }
            val u = UnionTypes.unionOf(alts.first().namespace, alts)
            return if (typeRef.isNullable) u.nullable() else u
        }
        if (typeRef is TupleTypeReference) {
            // DP43a: a tuple type written with its fields
            val fields = typeRef.field.map { f -> net.akehurst.language.types.asm.TypeArgumentNamedSimple(net.akehurst.language.types.api.PropertyName(f.name), typeOfParameterType(typesDomains, def, paramName, f.typeRef, report), f.characteristics) }
            return StdLibDefault.TupleType.typeTuple(fields, typeRef.isNullable)
        }
        typeRef as NamedTypeReference
        val pqn = typeRef.typeName
        val td = typesDomains.firstNotNullOfOrNull { it.findFirstDefinitionByPossiblyQualifiedNameOrNull(pqn) }
            ?: StdLibDefault.findVisibleTypeByPossiblyQualifiedNameOrNull(pqn)
        if (report) when (td) {
            null -> typeRef.typeDefinition.resolutionFailed()
            else -> typeRef.typeDefinition.resolved = td
        }
        return when (td) {
            null -> {
                if (report && typesDomains.isNotEmpty()) {
                    issueError(def, AglFormatIssues.FMT_004_PARAMETER_TYPE_NOT_FOUND, "Type '${pqn.value}' of parameter '$paramName' of format set '${def.qualifiedName.value}' not found in the types of the language", null)
                }
                StdLibDefault.AnyType
            }

            else -> td.type(typeRef.typeArguments.map { typeOfParameterType(typesDomains, def, paramName, it, report).asTypeArgument }, typeRef.isNullable)
        }
    }

    /**
     * EP57: formatting with [user] also formats with [target] (it extends [target] or uses it 'via'), with the same values,
     * so [user] must declare each parameter of [target], with a type that conforms to the type [target] declares
     */
    private fun checkNeededParameters(
        typesDomains: List<TypesDomain>, user: FormatSet, userTypes: Map<String, TypeInstance>, target: FormatSet, how: String, item: Any
    ) {
        if (target == user) return
        val ns: TypesNamespace? = null // signatures with qualified type names
        parameterTypes(typesDomains, target, false).forEach { (name, targetType) ->
            val userType = userTypes[name]
            when {
                null == userType -> issueError(
                    item, AglFormatIssues.FMT_005_NEEDED_PARAMETER_MISSING,
                    "Format set '${user.qualifiedName.value}' $how '${target.qualifiedName.value}', which needs parameter '$name: ${targetType.signature(ns, 0)}', format set '${user.name.value}' does not declare it",
                    null
                )

                userType.conformsTo(targetType).not() -> issueError(
                    item, AglFormatIssues.FMT_006_NEEDED_PARAMETER_TYPE,
                    "Format set '${user.qualifiedName.value}' $how '${target.qualifiedName.value}', which needs parameter '$name: ${targetType.signature(ns, 0)}', but parameter '$name' of format set '${user.name.value}' has type '${userType.signature(ns, 0)}'",
                    null
                )
            }
        }
    }

    private fun checkExtendedParameters(typesDomains: List<TypesDomain>, def: FormatSet, paramTypes: Map<String, TypeInstance>) {
        def.extends.forEach { ref -> ref.resolved?.let { checkNeededParameters(typesDomains, def, paramTypes, it, "extends", ref) } }
    }

    private fun resolveRefs(context: SentenceContext?, domain: AglFormatDomain, def: FormatSet) {
        def.extends.forEach { checkFormatSetExistsAndResolve(context, domain, def, it) }
    }

    /**
     * the type of each format rule must be in the types of the language (otherwise formatting fails).
     * EP54 (strong typing): each expression of the rule (a '$name' or '$[list sep ...]' in a template, an embedded expression,
     * a 'when' condition) is typed statically on the rule's type, as the expressions of the references DSL are (strict):
     * a property or method that the type does not have is an ERROR (EP54, David 22 Dec 2026; was a warning).
     */
    private fun checkRuleTypes(context: SentenceContext?, formatDomain: AglFormatDomain, def: FormatSet, paramTypes: Map<String, TypeInstance>) {
        val typesDomains = typesDomainsOf(context)
        if (typesDomains.isEmpty()) return // nothing to check against
        for (rule in def.rules) {
            val typeName = rule.forTypeName.typeName
            // the type as visible from the format's namespace (its imports first)
            val ruleType = formatTypeOrNull(typesDomains, def, typeName)
            val domain = ruleType?.let { rt -> typesDomains.firstOrNull { d -> null != d.findNamespaceOrNull(rt.namespace.qualifiedName) } }
            when (ruleType) {
                null -> rule.forTypeName.typeDefinition.resolutionFailed()
                else -> rule.forTypeName.typeDefinition.resolved = ruleType
            }
            when {
                null == ruleType || null == domain -> issueError(rule, AglFormatIssues.FMT_007_RULE_TYPE_NOT_FOUND, "Type '${typeName.value}' of format rule '${typeName.value} -> ...' not found in the types of the language" +
                        (typesDomains.firstNotNullOfOrNull { it.ruleWithoutOwnTypeNoteOrNull(typeName.value) }?.let { ": $it" } ?: ""), null)
                else -> {
                    val vias = mutableListOf<PossiblyQualifiedName>()
                    checkRuleExpressionTypes(formatDomain, rule, domain, ruleType, paramTypes, vias)
                    vias.distinct().forEach { via ->
                        val target = formatDomain.findFirstFormatSetByPossiblyQualifiedNameOrNull(via)
                            ?: findFormatSetOrNull(context!!, def.namespace.qualifiedName, via)
                        target?.let { checkNeededParameters(typesDomains, def, paramTypes, it, "uses (via)", rule) }
                    }
                }
            }
        }
    }

    private fun checkRuleExpressionTypes(formatDomain: AglFormatDomain, rule: AglFormatRule, domain: TypesDomain, td: TypeDefinition, paramTypes: Map<String, TypeInstance>, vias: MutableList<PossiblyQualifiedName>) {
        val exprIssues = IssueHolder(LanguageProcessorPhase.SEMANTIC_ANALYSIS)
        val location = this._locationMap?.get(rule)
        val resolver = ExpressionTypeResolver(
            domain, td.namespace, exprIssues, strict = true,
            specialValueTypes = paramTypes + mapOf(FormatterOverTypedObject.EOL_NAME to StdLibDefault.String),
            // a type named in the rule ('as T', 'is T', 'T()'): from the rule type's namespace, else found in the types as the rule types are
            typeLookup = { name -> td.namespace.findVisibleTypeByPossiblyQualifiedNameOrNull(name) ?: domain.findFirstDefinitionByPossiblyQualifiedNameOrNull(name) },
            otherExpressionType = { r, e, self -> formatExpressionType(r, e, self, location, vias) },
            // EP80: the functions of the format are typed (as the formatter finds them, first); a function of the object graph given
            // when formatting is not known here, so a call of an unknown function is not an error
            functionLib = object : FunctionLib {
                override val declaration: List<FunctionDefinitionFloating> get() = formatDomain.namespace.flatMap { it.function }
                override fun findOwnedDeclarationOrNull(functionName: String) = formatDomain.findFirstFunctionOrNull(SimpleName(functionName))
            },
            unknownFunctionIsError = false, refReadsBeforeResolution = true
        )
        // the rule's type with its type arguments as written (e.g. 'Pair<String, X> -> ...' types 'second' as X)
        val selfType = with(resolver) { rule.forTypeName.typeOfTypeReference() }.takeIf { null != it.resolvedDefinitionOrNull } ?: td.type()
        resolver.typeFor(rule.formatExpression, selfType, location)
        // DP19a: a '\$self' in a function body is reported at the function (checkFunctionDefinition), not at each rule that calls it
        exprIssues.errors.filter { it.code != ExpressionsIssues.EXP_036_NO_SELF.code }.distinctBy { it.message }.forEach { i ->
            _issues.error(i.location ?: location, i.code, "Format rule for '${rule.forTypeName.typeName.value}': ${i.message}", i.hint, data = i.data)
        }
    }

    /**
     * a format expression (a template, an embedded expression, a format 'when') gives a String;
     * the expressions it holds are typed on the same 'self', wherever the format expression is (also nested in a 'when' or a block)
     */
    private fun formatExpressionType(resolver: ExpressionTypeResolver, expr: Expression, self: TypeInstance, location: InputLocation?, vias: MutableList<PossiblyQualifiedName>): TypeInstance? {
        fun type(e: Expression) {
            resolver.typeFor(e, self, location)
        }
        when (expr) {
            is FormatExpressionTemplate -> expr.content.forEach { el ->
                when (el) {
                    is TemplateElementExpressionProperty -> when (el.propertyName) {
                        FormatterOverTypedObject.EOL_PROPERTY_NAME -> Unit // '$EOL', the new line
                        else -> type(RootExpressionDefault(el.propertyName))
                    }

                    is TemplateElementExpressionList -> {
                        el.formatSeparatedList.via?.let { vias.add(it) }
                        type(el.formatSeparatedList.listExpression)
                        type(el.formatSeparatedList.separator)
                    }

                    is TemplateElementExpressionEmbedded -> type(el.expression)
                    else -> Unit
                }
            }

            is FormatEmbeddedExpression -> {
                expr.via?.let { vias.add(it) }
                type(expr.expression)
            }
            is FormatExpressionWhen -> expr.options.forEach { o -> type(o.condition); type(o.format) }
            is FormatExpression -> Unit
            else -> return null
        }
        return StdLibDefault.String
    }

    /**
     * Two rules (own or of an extended format set) for types A and B where neither conforms to the other both match an object
     * whose type conforms to A and to B. For each such type T in the types of the language that has no rule of its own
     * (a rule for a type R that T conforms to, and that conforms to A and B) a warning is given:
     * when formatting, the rule written first (own rules before extended ones) is used.
     */
    private fun checkOverlappingRules(context: SentenceContext?, def: FormatSet) {
        val typesDomains = context?.findOwnedItemList { it.value == TypesDomain::class.simpleName }?.mapNotNull { it.item as? TypesDomain } ?: emptyList()
        if (typesDomains.isEmpty()) return
        val ruleTypes = mutableListOf<Pair<TypeDefinition, AglFormatRule>>()
        fun addRules(set: FormatSet, visited: MutableSet<FormatSet>) {
            if (visited.add(set)) {
                set.rules.forEach { rl ->
                    val td = formatTypeOrNull(typesDomains, set, rl.forTypeName.typeName)
                    if (null != td && ruleTypes.none { it.first == td }) ruleTypes.add(Pair(td, rl))
                }
                set.extends.forEach { ref -> ref.resolved?.let { addRules(it, visited) } }
            }
        }
        addRules(def, mutableSetOf())
        if (ruleTypes.size < 2) return
        // Bottom conforms to every type but has no values, so no object is ever formatted by its rule (C7e)
        val bottom = StdLibDefault.BottomType.resolvedDefinition
        val allTypes = typesDomains.flatMap { it.allDefinitions }.distinct().filter { it != bottom }
        for (a in ruleTypes.indices) {
            for (b in a + 1 until ruleTypes.size) {
                val ta = ruleTypes[a].first
                val tb = ruleTypes[b].first
                if (ta.conformsTo(tb) || tb.conformsTo(ta)) continue
                val ambiguous = allTypes.filter { t ->
                    t.conformsTo(ta) && t.conformsTo(tb) &&
                            ruleTypes.none { (r, _) -> t.conformsTo(r) && r.conformsTo(ta) && r.conformsTo(tb) }
                }
                if (ambiguous.isNotEmpty()) {
                    issueWarn(
                        ruleTypes[b].second, AglFormatIssues.FMT_008_AMBIGUOUS_RULES,
                        "In format set '${def.qualifiedName.value}' the rules for '${ta.name.value}' and '${tb.name.value}' both match ${ambiguous.joinToString { "'${it.name.value}'" }}, the rule for '${ta.name.value}' is used",
                        null
                    )
                }
            }
        }
    }

    /**
     * The format set to extend is looked for first in the format domain being analysed, then in the context.
     * A simple name is qualified with the namespace of the extending format set.
     * A format set that extends itself, directly or via other format sets, is an error; that reference is left unresolved.
     */
    private fun checkFormatSetExistsAndResolve(context: SentenceContext?, domain: AglFormatDomain, def: FormatSet, ref: DefinitionReference<FormatSet>) {
        val qname = ref.reference.asPossiblyQualifiedName.asQualifiedName(ref.localNamespace.qualifiedName)
        val fs = domain.findDefinitionByQualifiedNameOrNull(qname) as? FormatSet
            ?: context?.let { findFormatSetOrNull(it, ref.localNamespace.qualifiedName, ref.reference.asPossiblyQualifiedName) }
        when {
            null == fs -> this.issueError(ref, AglFormatIssues.FMT_009_FORMAT_SET_NOT_FOUND, "FormatSet '${ref.reference.asString(".")}' to extend not found", null)
            fs == def || extendsTransitively(fs, def, mutableSetOf()) ->
                this.issueError(ref, AglFormatIssues.FMT_010_EXTENDS_ITSELF, "FormatSet '${def.qualifiedName.value}' cannot extend '${ref.reference.asString(".")}', it would extend itself", null)

            else -> ref.resolved = fs
        }
    }

    /** true if [fs] extends [target], following the references resolved so far */
    private fun extendsTransitively(fs: FormatSet, target: FormatSet, visited: MutableSet<FormatSet>): Boolean = when {
        visited.add(fs).not() -> false
        else -> fs.extends.any { r -> r.resolved?.let { it == target || extendsTransitively(it, target, visited) } ?: false }
    }

}