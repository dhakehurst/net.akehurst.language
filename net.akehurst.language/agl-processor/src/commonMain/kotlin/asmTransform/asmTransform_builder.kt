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

package net.akehurst.language.asmTransform.builder

import net.akehurst.language.grammar.api.GrammarRuleNameExt.asReferenceKey
import net.akehurst.language.grammar.api.GrammarRuleNameExt.asGrammarRuleName
import net.akehurst.language.base.api.DefinitionReference
import net.akehurst.language.base.asm.DefinitionReferenceDefault
import net.akehurst.language.base.api.key
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault
import net.akehurst.language.agl.Agl
import net.akehurst.language.asmTransform.api.*
import net.akehurst.language.asmTransform.asm.*
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.VariableAssignmentStatement
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.asm.VariableAssignmentStatementDefault
import net.akehurst.language.expressions.asm.CreateObjectExpressionDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.asm.VariableDefinitionDefault
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.SubtypeListBuilder
import net.akehurst.language.types.builder.TypeArgumentBuilder
import net.akehurst.language.types.builder.TypeInstanceArgNamedBuilder

@DslMarker
annotation class AsmTransformModelDslMarker

fun asmTransform(
    name: String,
    typesDomain: TypesDomain,
    createTypes: Boolean,
    init: AsmTransformModelBuilder.() -> Unit
): AsmTransformDomain {
    val b = AsmTransformModelBuilder(SimpleName(name), typesDomain, createTypes)
    b.init()
    val m = b.build()
    return m
}

@AsmTransformModelDslMarker
class AsmTransformModelBuilder internal constructor(
    private val name: SimpleName,
    private val typesDomain: TypesDomain,
    private val createTypes: Boolean
) {

    private val _namespaces = mutableListOf<AsmTransformNamespace>()

    fun namespace(qualifiedName: String, init: AsmTransformNamespaceBuilder.() -> Unit) {
        val b = AsmTransformNamespaceBuilder(QualifiedName(qualifiedName), typesDomain, createTypes)
        b.init()
        val v = b.build()
        _namespaces.add(v)
    }

    fun build(): AsmTransformDomain = AsmTransformDomainDefault(name, namespace = _namespaces).also {
        it.typesDomain = typesDomain
    }
}

@AsmTransformModelDslMarker
class AsmTransformNamespaceBuilder internal constructor(
    private val qualifiedName: QualifiedName,
    private val typesDomain: TypesDomain,
    private val createTypes: Boolean
) {

    private val namespace = AsmTransformNamespaceDefault(qualifiedName)

    fun imports(vararg imports:String) {
        imports.forEach { namespace.addImport(Import(it)) }
    }

    fun ruleSet(name: String, init: AsmTransformRuleSetBuilder.() -> Unit) {
        val b = AsmTransformRuleSetBuilder(namespace, SimpleName(name), typesDomain, createTypes)
        b.init()
        b.build()
    }

    fun build(): AsmTransformNamespace = namespace
}

@AsmTransformModelDslMarker
class AsmTransformRuleSetBuilder internal constructor(
    private val namespace: AsmTransformNamespaceDefault,
    private val name: SimpleName,
    private val typesDomain: TypesDomain,
    private val createTypes: Boolean
) {

    private val _importTypes = mutableListOf<Import>()
    private val _extends = mutableListOf<DefinitionReference<AsmTransformRuleSet>>()
    private val _rules = mutableListOf<AsmTransformationRule>()
    private val defaultTypeNamespaceQualifiedName = namespace.qualifiedName.append(name)

    private fun resolveType(grName: GrammarRuleName, typeName: String): TypeDefinition {
        val pqt = typeName.asPossiblyQualifiedName
        return if (createTypes) {
            when (pqt) {
                is SimpleName -> {
                    val tns = typesDomain.findNamespaceOrCreate(defaultTypeNamespaceQualifiedName, listOf(StdLibDefault.qualifiedName.asImport))
                    val td = tns.findOwnedDataTypeOrCreate(pqt)
                    if (tns is GrammarTypesNamespaceSimple) {
                        tns.setTypeForGrammarRule(grName, td.type())
                    }
                    td
                }

                is QualifiedName -> {
                    val nsqn = pqt.front
                    val tn = pqt.last
                    val tns = typesDomain.findNamespaceOrCreate(nsqn, listOf(StdLibDefault.qualifiedName.asImport))
                    val td = tns.findOwnedDataTypeOrCreate(tn)
                    if (tns is GrammarTypesNamespaceSimple) {
                        tns.setTypeForGrammarRule(grName, td.type())
                    }
                    td
                }
            }
        } else {
            val defaultNs = typesDomain.findNamespaceOrNull(defaultTypeNamespaceQualifiedName) ?: null
            val importedNs = _importTypes.mapNotNull { typesDomain.findNamespaceOrNull(it.asQualifiedName) }
            val nss = ( defaultNs?.let { listOf(it) } ?: emptyList() ) + importedNs
            val qt = nss.firstNotNullOfOrNull { it.findVisibleTypeByPossiblyQualifiedNameOrNull(pqt) } ?: error("Type '$pqt' not found")
            return qt
        }
    }

    /** adds [tr]; a builder used from code throws when the rule set already has a rule for the same grammar rule (EC2) */
    private fun addRule(tr: AsmTransformationRule) {
        check(_rules.none { it.grammarRule.key.asGrammarRuleName == tr.grammarRule.key.asGrammarRuleName }) { "Transform rule set '${namespace.qualifiedName.value}.${name.value}' already contains a rule for grammar rule '${tr.grammarRule.key.asGrammarRuleName.value}'" }
        _rules.add(tr)
    }

    fun expression(expressionStr: String): Expression {
        val res = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(res.allIssues.isEmpty()) { res.allIssues.toString() }
        return res.asm!!
    }

    private fun trRule(grammarRuleName: String, typeName: String, expression: Expression) {
        val qt = resolveType(GrammarRuleName(grammarRuleName), typeName)
        val tr = AsmTransformationRuleDefault(expression)
        tr.grammarRule = ResolvableReferenceDefault(GrammarRuleName(grammarRuleName).asReferenceKey)
        addRule(tr)
        tr.resolveTypeAs(qt.type())
        /*
        if (createTypes) {
            val tns = typeModel.findNamespaceOrCreate(defaultTypeNamespaceQualifiedName, listOf(SimpleTypeModelStdLib.qualifiedName.asImport))
            val t = tns.findVisibleTypeByPossiblyQualifiedNameOrNull(tr.possiblyQualifiedTypeName) ?: tns.findOwnedDataTypeOrCreate(tr.possiblyQualifiedTypeName.simpleName)
            tr.resolveTypeAs(t.type())
        } else {
            val tns = typeModel.findNamespaceOrNull(defaultTypeNamespaceQualifiedName)!!
            val t = tns.findVisibleTypeByPossiblyQualifiedNameOrNull(tr.possiblyQualifiedTypeName) ?: error("Type '${tr.possiblyQualifiedTypeName}' not found")
            tr.resolveTypeAs(t.type())
        }
         */
    }

    fun extends(vararg list: String) {
        list.forEach {
            _extends.add(DefinitionReferenceDefault(namespace, it.asPossiblyQualifiedName))
        }
    }

    fun importTypes(vararg imports:String) {
        imports.forEach { _importTypes.add(Import(it)) }
    }

    fun leafStringRule(grammarRuleName: String) {
        val tr = AsmTransformationRuleDefault(RootExpressionDefault.SELF) //("leaf"))
        tr.grammarRule = ResolvableReferenceDefault(GrammarRuleName(grammarRuleName).asReferenceKey)
        tr.resolveTypeAs(StdLibDefault.String)
        addRule(tr)
    }

    /**
     * a rule for [grammarRuleName] with the expression [expressionStr], whose type is [typeName] (found anywhere in the types domain)
     * with the type arguments given by [typeArguments], e.g. transRule("as", "List", "children") { typeArgument("String") }
     */
    fun transRule(grammarRuleName: String, typeName: String, expressionStr: String, isNullable: Boolean = false, typeArguments: TypeArgumentBuilder.() -> Unit = {}) {
        val expression = expression(expressionStr)
        val typeDef = typesDomain.findFirstDefinitionOrNull(SimpleName(typeName)) ?: error("Type '$typeName' not found in type-model '${typesDomain.name}'")
        // the namespace only gives the type argument names a context; without createTypes the types domain must not gain a namespace
        val ns = when {
            createTypes -> typesDomain.findNamespaceOrCreate(defaultTypeNamespaceQualifiedName, listOf(StdLibDefault.qualifiedName.asImport))
            else -> typesDomain.findNamespaceOrNull(defaultTypeNamespaceQualifiedName) ?: typeDef.namespace
        }
        val tab = TypeArgumentBuilder(null, ns)
        tab.typeArguments()
        val tr = asmTransformationRule(
            type = typeDef.type(tab.build(), isNullable),
            expression = expression
        )
        tr.grammarRule = ResolvableReferenceDefault(GrammarRuleName(grammarRuleName).asReferenceKey)
        addRule(tr)
    }

    fun transToListOf(grammarRuleName: String, elementTypeName: String, expressionStr: String) {
        val expression = expression(expressionStr)
        val elTypeDef = typesDomain.findFirstDefinitionOrNull(SimpleName(elementTypeName)) ?: error("Type '$elementTypeName' not found in type-model '${typesDomain.name}'")
        val listType = StdLibDefault.List.type(listOf(elTypeDef.type().asTypeArgument))
        val tr = asmTransformationRule(
            type = listType,
            expression = expression
        )
        tr.grammarRule = ResolvableReferenceDefault(GrammarRuleName(grammarRuleName).asReferenceKey)
        addRule(tr)
    }

    fun child0StringRule(grammarRuleName: String) = transRule(grammarRuleName, "String", "child[0]")

    fun subtypeRule(grammarRuleName: String, typeName: String) {
        trRule(grammarRuleName, typeName, expression("child[0]"))
    }

    fun unionRule(grammarRuleName: String, typeName: String, expressionStr: String, init: SubtypeListBuilder.() -> Unit) {
        val ns = typesDomain.findNamespaceOrCreate(defaultTypeNamespaceQualifiedName, listOf(StdLibDefault.qualifiedName.asImport))
        val b = SubtypeListBuilder(ns, mutableListOf())
        b.init()
        val subtypes = b.build()
        val expr = expression(expressionStr)
        val tr = AsmTransformationRuleDefault(expr)
        tr.grammarRule = ResolvableReferenceDefault(GrammarRuleName(grammarRuleName).asReferenceKey)
        val t = ns.findOwnedUnionTypeOrCreate(SimpleName(typeName)) { ut ->
            subtypes.forEach { ut.addAlternative(it) }
        }
        tr.resolveTypeAs(t.type())
        addRule(tr)
    }

    /** a rule whose type is a tuple type (e.g. a choice whose alternatives all give the same tuple type) */
    fun tupleRule(grammarRuleName: String, expressionStr: String, init: TypeInstanceArgNamedBuilder.() -> Unit) {
        val ns = typesDomain.findNamespaceOrCreate(defaultTypeNamespaceQualifiedName, listOf(StdLibDefault.qualifiedName.asImport))
        val b = SubtypeListBuilder(ns, mutableListOf())
        b.tupleType(false, init)
        val tupleType = b.build().single()
        val tr = AsmTransformationRuleDefault(expression(expressionStr))
        tr.grammarRule = ResolvableReferenceDefault(GrammarRuleName(grammarRuleName).asReferenceKey)
        tr.resolveTypeAs(tupleType)
        addRule(tr)
    }

    fun createObject(grammarRuleName: String, typeName: String, modifyStatements: AssignmentBuilder.() -> Unit = {}) {
        val qtn = resolveType(GrammarRuleName(grammarRuleName), typeName).qualifiedName
        val expr = CreateObjectExpressionDefault(qtn, emptyList())
        val ab = AssignmentBuilder()
        ab.modifyStatements()
        val ass = ab.build()
        expr.propertyAssignments = ass
        trRule(grammarRuleName, typeName, expr)
    }

    fun build(): AsmTransformRuleSet {
        val trs = AsmTransformRuleSetDefault(
            namespace = namespace,
            name = name,
            _rules = _rules,
            argExtends = _extends
        )
        _importTypes.forEach { trs.addImportType(it) }
        return trs
    }
}

@AsmTransformModelDslMarker
class AssignmentBuilder() {

    private val _assignments = mutableListOf<Pair<String, Expression>>()

    fun assignment(lhsPropertyName: String, expressionStr: String) {
        val res = Agl.registry.agl.expressions.processor!!.process(expressionStr)
        check(res.allIssues.isEmpty()) { res.allIssues.toString() }
        val expr = res.asm!!
        _assignments.add(Pair(lhsPropertyName, expr))
    }

    fun build(): List<VariableAssignmentStatement> {
        return _assignments.map {
            val variable = VariableDefinitionDefault(it.first, null)
            VariableAssignmentStatementDefault(variable, it.second)
        }
    }
}