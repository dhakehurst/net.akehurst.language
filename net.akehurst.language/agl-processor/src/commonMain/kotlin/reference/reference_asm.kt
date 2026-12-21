/**
 * Copyright (C) 2021 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.asm

import net.akehurst.language.agl.Agl
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.CrossReferenceString
import net.akehurst.language.api.processor.ProcessResult
import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.asm.DefinitionAbstract
import net.akehurst.language.base.asm.DomainAbstract
import net.akehurst.language.base.asm.NamespaceAbstract
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.MethodCall
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.api.RootExpression
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.reference.api.*
import net.akehurst.language.types.api.TypeDefinition
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.kotlinx.utils.ResolvableReferenceDefault

class CrossReferenceDomainDefault(
    override val name: SimpleName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    namespace: List<CrossReferenceNamespace> = emptyList()
) : DomainAbstract<CrossReferenceNamespace, DeclarationsForNamespace>(namespace,options), CrossReferenceDomain {
    companion object {
        val ROOT_SCOPE_TYPE_NAME = QualifiedName("§root")
        val IDENTIFY_BY_NOTHING = "§nothing"

        fun fromString(context: SentenceContext?, crossReferenceString: CrossReferenceString): ProcessResult<CrossReferenceDomain> {
            val proc = Agl.registry.agl.crossReference.processor ?: error("Agl CrossReference language not found!")
            return proc.process(
                sentence = crossReferenceString.value,
                Agl.options {
                    semanticAnalysis { sentenceContext(context) }
                }
            )
        }
    }

    override val declarationsForNamespace: List<DeclarationsForNamespace> get() = namespace.map { it.declarationsForNamespace }

    override fun findDeclarationsForNamespaceByQualifiedNameOrNull(namespaceQualifiedName: QualifiedName): DeclarationsForNamespace? =
        (findNamespaceOrNull(namespaceQualifiedName) as CrossReferenceNamespace?)?.declarationsForNamespace

    override val isEmpty: Boolean get() = declarationsForNamespace.isEmpty() || declarationsForNamespace.all { it.isEmpty }

    override fun isScopeDefinedForName(possiblyQualifiedTypeName: PossiblyQualifiedName): Boolean {
        return when (possiblyQualifiedTypeName) {
            is QualifiedName -> {
                val qn = possiblyQualifiedTypeName
                val qName = qn.front
                val tName = qn.last
                val ns = this.findDeclarationsForNamespaceByQualifiedNameOrNull(qName)
                return ns?.isScopeDefinedFor(tName) ?: false
            }

            is SimpleName -> {
                declarationsForNamespace.any {
                    it.isScopeDefinedFor(possiblyQualifiedTypeName)
                }
            }
        }
    }

    override fun referencesForName(possiblyQualifiedTypeName: PossiblyQualifiedName): List<ReferenceExpression> {
        return when (possiblyQualifiedTypeName) {
            is QualifiedName -> {
                val qn = possiblyQualifiedTypeName
                val qName = qn.front
                val tName = qn.last
                val ns = this.findDeclarationsForNamespaceByQualifiedNameOrNull(qName)
                return ns?.referencesFor(tName) ?: emptyList()
            }

            is SimpleName -> {
                declarationsForNamespace.flatMap {
                    it.referencesFor(possiblyQualifiedTypeName)
                }
            }
        }
    }

    override fun identifyingExpressionForName(scopeForTypeName: SimpleName, possiblyQualifiedTypeName: PossiblyQualifiedName): Expression? {
        return when (possiblyQualifiedTypeName) {
            is QualifiedName -> {
                val qn = possiblyQualifiedTypeName
                val qName = qn.front
                val tName = qn.last
                val ns = this.findDeclarationsForNamespaceByQualifiedNameOrNull(qName)
                return ns?.identifyingExpressionFor(scopeForTypeName, tName)
            }

            is SimpleName -> {
                declarationsForNamespace.firstNotNullOfOrNull {
                    it.identifyingExpressionFor(scopeForTypeName, possiblyQualifiedTypeName)
                }
            }
        }
    }

    override fun isScopeDefinedFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): Boolean =
        lookupFor(typesDomain).isScopeDefinedFor(typeQualifiedName)

    override fun identifyingExpressionFor(typesDomain: TypesDomain, scopeForTypeQualifiedName: QualifiedName, typeQualifiedName: QualifiedName): CrossReferenceMatch<Identifiable> =
        lookupFor(typesDomain).identifyingExpressionFor(scopeForTypeQualifiedName, typeQualifiedName)

    override fun allIdentifiablesFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): List<Identifiable> =
        lookupFor(typesDomain).allIdentifiablesFor(typeQualifiedName)

    override fun referencesFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): List<CrossReferenceMatch<ReferenceExpression>> =
        lookupFor(typesDomain).referencesFor(typeQualifiedName)

    override fun scopeImportsFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): List<ScopeImport> =
        lookupFor(typesDomain).scopeImportsFor(typeQualifiedName)

    override fun importsIntoScope(typesDomain: TypesDomain): List<ScopeImport> =
        lookupFor(typesDomain).importsIntoScope

    override fun findTypeNamedIn(typesDomain: TypesDomain, declaration: Any, typeName: PossiblyQualifiedName): TypeDefinition? =
        lookupFor(typesDomain).findTypeNamedIn(declaration, typeName)

    override fun globalPrefixFor(typesDomain: TypesDomain, declaration: Any): String? =
        lookupFor(typesDomain).globalPrefixFor(declaration)

    override fun globalIdentifyingExpressionFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): CrossReferenceMatch<GlobalIdentifiable> =
        lookupFor(typesDomain).globalIdentifyingExpressionFor(typeQualifiedName)

    private var _lookup: CrossReferenceLookup? = null

    /**
     * The lookup is cached for the last used TypesDomain.
     * The declarations must not change after the first lookup.
     */
    fun lookupFor(typesDomain: TypesDomain): CrossReferenceLookup {
        val lu = _lookup
        return if (null != lu && lu.typesDomain === typesDomain) {
            lu
        } else {
            CrossReferenceLookup(this, typesDomain).also { _lookup = it }
        }
    }

    override fun referenceForProperty(typeQualifiedName: QualifiedName, propertyName: String): List<QualifiedName> =
        _referenceForProperty[Pair(typeQualifiedName, propertyName)] ?: emptyList()

    fun addRecordReferenceForProperty(typeQualifiedName: QualifiedName, propertyName: String, refersToQualifiedTypeNames: List<QualifiedName>) {
        _referenceForProperty[Pair(typeQualifiedName, propertyName)] = refersToQualifiedTypeNames
    }

    private val _referenceForProperty = mutableMapOf<Pair<QualifiedName, String>, List<QualifiedName>>()
}

class CrossReferenceNamespaceDefault(
    override val qualifiedName: QualifiedName,
    options: OptionHolder = OptionHolderDefault(null, emptyMap()),
    import: List<Import> = emptyList()
) : NamespaceAbstract<DeclarationsForNamespace>(options, import), CrossReferenceNamespace {

    override val declarationsForNamespace get() = this.definition.first()

    // no trailing indent when there are no declarations
    override fun asString(indent: Indent, imports: List<Import>): String = super.asString(indent, imports).trimEnd()
}

data class DeclarationsForNamespaceDefault(
    override val namespace: CrossReferenceNamespace,
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap())
) : DeclarationsForNamespace, DefinitionAbstract<DeclarationsForNamespace>() {

    override val name = SimpleName("Declarations")

    override val importedNamespaces: List<Import> get() = namespace.import

    override val scopeDefinition: List<ScopeDefinition> = mutableListOf()
    override val references = mutableListOf<ReferenceDefinition>()
    override val typeGroup: List<TypeGroup> = mutableListOf()
    override var globalPrefix: String? = null
    override val globalIdentifiable = mutableListOf<GlobalIdentifiable>()

    init {
        namespace.addDefinition(this)
        (scopeDefinition as MutableList).add(ScopeDefinitionDefault(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last))
    }

    override val isEmpty: Boolean get() = scopeDefinition.isEmpty() && references.isEmpty() && globalIdentifiable.isEmpty()

    /** adds [value], also when there is a scope definition for the same type; a duplicate is reported by the semantic analyser (2_architecture/keyed-collections.md KL7) */
    fun addScopeDefinition(value: ScopeDefinition) {
        (scopeDefinition as MutableList).add(value)
    }

    /** adds [value], also when there is a type group with the same name; a duplicate is reported by the semantic analyser (2_architecture/keyed-collections.md KL7) */
    fun addTypeGroup(value: TypeGroup) {
        (typeGroup as MutableList).add(value)
    }

    /** adds [value], or replaces the scope definition for the same type */
    fun setScopeDefinition(value: ScopeDefinition) {
        val list = scopeDefinition as MutableList
        when (val i = list.indexOfFirst { it.scopeForType.key == value.scopeForType.key }) {
            -1 -> list.add(value)
            else -> list[i] = value
        }
    }

    /** adds [value], or replaces the type group with the same name */
    fun setTypeGroup(value: TypeGroup) {
        val list = typeGroup as MutableList
        when (val i = list.indexOfFirst { it.name == value.name }) {
            -1 -> list.add(value)
            else -> list[i] = value
        }
    }

    override fun isScopeDefinedFor(typeName: SimpleName): Boolean {
        return scopeDefinition.any { it.scopeForType.key.simpleName == typeName }
    }

    override fun referencesFor(typeName: SimpleName): List<ReferenceExpression> {
        return references.filter {
            it.inType.key.simpleName == typeName
        }.flatMap {
            it.referenceExpressionList
        }
    }

    override fun referenceForPropertyOrNull(typeName: SimpleName, propertyName: String): ReferenceExpression? {
        val refs = referencesFor(typeName)
        return refs.firstOrNull { it is ReferenceExpressionPropertyDefault }
    }

    override fun identifyingExpressionFor(scopeForTypeName: SimpleName, typeName: SimpleName): Expression? {
        val scope = scopeDefinition.firstOrNull { it.scopeForType.key.simpleName == scopeForTypeName }
        val identifiable = scope?.identifiables?.firstOrNull { it.typeDefinition.key.simpleName == typeName }
        return identifiable?.identifiedBy
    }

    /**
     * in the syntax of the references language, so that the result can be parsed again.
     * The first line has no indent, because the owning namespace adds it.
     */
    override fun asString(indent: Indent, imports: List<Import>): String {
        val lines = mutableListOf<String>()
        globalPrefix?.let { lines.add("${indent}global-prefix '${it.replace("\\", "\\\\").replace("'", "\\'")}'") }
        typeGroup.forEach { lines.add((it as TypeGroupDefault).asString(indent)) }
        globalIdentifiable.forEach { lines.add(it.asString(indent)) }
        // identifiables of the root scope are written at the top level
        findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.let { root ->
            root.identifiables.forEach { lines.add(it.asString(indent)) }
            // and the 'import-into-scope' declarations
            root.scopeImports.forEach { lines.add(it.asString(indent)) }
        }
        scopeDefinition
            .filter { it.scopeForType.key != CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last }
            .forEach { lines.add(it.asString(indent)) }
        if (references.isNotEmpty()) {
            val refs = references.joinToString(separator = "\n") { it.asString(indent.inc) }
            lines.add("${indent}references {\n$refs\n${indent}}")
        }
        return lines.joinToString(separator = "\n").removePrefix(indent.value)
    }
}

data class TypeGroupDefault(
    override val name: SimpleName,
    override val typeDefinition: List<ResolvableReference<PossiblyQualifiedName, TypeDefinition>>
) : TypeGroup {
    fun asString(indent: Indent): String = "${indent}type-group ${name.value} = " + typeDefinition.joinToString(separator = " | ") { it.key.value }
}

data class ScopeDefinitionDefault(
    override val scopeForType: ResolvableReference<PossiblyQualifiedName, TypeDefinition>
) : ScopeDefinition {
    constructor(scopeForTypeName: PossiblyQualifiedName) : this(ResolvableReferenceDefault(scopeForTypeName))

    override val identifiables = mutableListOf<Identifiable>()
    override val scopeImports = mutableListOf<ScopeImport>()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("${indent}scope ${scopeForType.key.value} {")
        if (this.identifiables.isEmpty() && this.scopeImports.isEmpty()) {
            sb.append(" }")
        } else {
            val lines = this.identifiables.map { it.asString(indent.inc) } + this.scopeImports.map { it.asString(indent.inc) }
            sb.append("\n")
            sb.append(lines.joinToString(separator = "\n"))
            sb.append("\n$indent}")
        }
        return sb.toString()
    }
}

data class GlobalIdentifiableDefault(
    override val typeDefinition: ResolvableReference<PossiblyQualifiedName, TypeDefinition>,
    override val identifiedBy: Expression
) : GlobalIdentifiable {
    constructor(typeName: PossiblyQualifiedName, identifiedBy: Expression) : this(ResolvableReferenceDefault(typeName), identifiedBy)

    override fun asString(indent: Indent, imports: List<Import>): String =
        "${indent}globally-identify ${typeDefinition.key.value} by ${identifiedBy.asString(indent, emptyList())}"
}

data class IdentifiableDefault(
    override val typeDefinition: ResolvableReference<PossiblyQualifiedName, TypeDefinition>,
    override val identifiedBy: Expression,
    override val visibility: Expression? = null,
    override val aliasFor: NavigationExpression? = null,
    override val identifiedByAlternatives: List<Expression> = listOf(identifiedBy),
    override val inScope: Expression? = null
) : Identifiable {
    constructor(
        typeName: PossiblyQualifiedName,
        identifiedBy: Expression,
        visibility: Expression? = null,
        aliasFor: NavigationExpression? = null,
        identifiedByAlternatives: List<Expression> = listOf(identifiedBy),
        inScope: Expression? = null
    ) : this(ResolvableReferenceDefault(typeName), identifiedBy, visibility, aliasFor, identifiedByAlternatives, inScope)

    override fun asString(indent: Indent, imports: List<Import>): String {
        val inSc = inScope?.let { " in-scope ${it.asString(indent, emptyList())}" } ?: ""
        val vis = visibility?.let { " visibility ${it.asString(indent, emptyList())}" } ?: ""
        val alias = aliasFor?.let { " alias-for ${it.asString(indent, emptyList())}" } ?: ""
        val by = identifiedByAlternatives.joinToString(separator = " | ") { it.asString(indent, emptyList()) }
        return "${indent}identify ${typeDefinition.key.value} by $by$inSc$vis$alias"
    }
}

data class ScopeImportDefault(
    override val kind: ScopeImportKind,
    override val elements: Expression,
    /** the 'of-type' names as written (may contain type-group names) */
    override val ofType: List<ResolvableReference<PossiblyQualifiedName, Any>>,
    override val target: NavigationExpression,
    override val recursive: Expression? = null,
    override val visibility: Expression? = null,
    override val condition: Expression? = null,
    override val named: List<String>? = null,
    override val intoScope: Boolean = false,
    override val byPosition: Boolean = false
) : ScopeImport {
    /** 'ofType' with the type-group names replaced by their types, null if it has none */
    var ofTypeExpanded: List<PossiblyQualifiedName>? = null
    override val ofTypeName: List<PossiblyQualifiedName> get() = ofTypeExpanded ?: ofType.map { it.key }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val kw = when (kind) {
            ScopeImportKind.IMPORT_MEMBERS -> "import"
            ScopeImportKind.IMPORT_ELEMENT -> "import"
            ScopeImportKind.INHERIT -> "inherit"
        }
        val what = when (kind) {
            ScopeImportKind.IMPORT_ELEMENT -> "element"
            else -> "members-of"
        }
        val ot = if (ofType.isEmpty()) "" else " of-type " + ofType.joinToString(" | ") { it.key.value }
        val rec = recursive?.let { " recursive ${it.asString(indent, emptyList())}" } ?: ""
        val vis = visibility?.let { " visibility ${it.asString(indent, emptyList())}" } ?: ""
        val cn = condition?.let { " when ${it.asString(indent, emptyList())}" } ?: ""
        return when {
            byPosition -> "${indent}inherit by-position$cn"
            intoScope -> "${indent}import-into-scope ${ofType.joinToString(" | ") { it.key.value }} $what ${target.asString(indent, emptyList())}$rec$vis$cn"
            null == named -> {
                // 'forall $self' (with no of-type) is written without 'forall'
                val fa = when {
                    ofType.isEmpty() && elements is RootExpression && (elements as RootExpression).name == RootExpressionDefault.SELF.name -> ""
                    else -> " forall ${elements.asString(indent, emptyList())}$ot"
                }
                "${indent}$kw$fa $what ${target.asString(indent, emptyList())}$rec$vis$cn"
            }
            else -> "${indent}$kw named ${named.joinToString(".") { n -> if (IDENTIFIER_REGEX.matches(n)) n else "'$n'" }}$cn"
        }
    }

    private companion object {
        val IDENTIFIER_REGEX = Regex("[a-zA-Z_][a-zA-Z_0-9]*") // EP48: as Base IDENTIFIER
    }
}

data class ReferenceDefinitionDefault(
    /**
     * name of the asm type in which the property is a reference
     */
    override val inType: ResolvableReference<PossiblyQualifiedName, TypeDefinition>,

    override val referenceExpressionList: List<ReferenceExpression>
) : ReferenceDefinition {
    constructor(inTypeName: PossiblyQualifiedName, referenceExpressionList: List<ReferenceExpression>) : this(ResolvableReferenceDefault(inTypeName), referenceExpressionList)

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("${indent}in ${inType.key.value} {")
        when {
            referenceExpressionList.isEmpty() -> sb.append(" }")
            else -> {
                sb.append("\n")
                sb.append(ReferenceExpressionPropertyDefault.listAsString(referenceExpressionList, indent.inc))
                sb.append("\n${indent}}")
            }
        }
        return sb.toString()
    }
}

abstract class ReferenceExpressionAbstract : ReferenceExpression

data class ReferenceExpressionPropertyDefault(
    override val referringPropertyNavigation: NavigationExpression,
    /** the type names as written, may include 'type-group' names */
    override val refersTo: List<ResolvableReference<PossiblyQualifiedName, Any>>,
    override val fromNavigation: NavigationExpression?,
    override val condition: Expression? = null,
    override val fromElseNavigation: NavigationExpression? = null,
    override val fromInherited: Boolean = false,
    override val whenOptionIndex: Int = -1,
    override val byGlobalIdentifier: Boolean = false
) : ReferenceExpressionAbstract(), ReferenceExpressionProperty {

    /** set when the 'type-group' names are expanded (by the syntax analyser, once the namespace is complete) */
    var refersToTypeNameExpanded: List<PossiblyQualifiedName>? = null

    /** the type names, 'type-group' names replaced by their lists */
    override val refersToTypeName: List<PossiblyQualifiedName> get() = refersToTypeNameExpanded ?: refersTo.map { it.key }

    override val referringPropertyPath: NavigationExpression by lazy {
        val keep = referringPropertyNavigation.parts.dropLastWhile { it is MethodCall }
        when (keep.size) {
            referringPropertyNavigation.parts.size -> referringPropertyNavigation
            else -> NavigationExpressionDefault(referringPropertyNavigation.start, keep)
        }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val rp = referringPropertyNavigation.asString(indent, emptyList())
        val cn = when (condition) {
            null -> ""
            else -> " when " + condition.asString(indent, emptyList())
        }
        sb.append("${indent}property $rp ${targetAsString(indent)}$cn")
        return sb.toString()
    }

    /** 'refers-to T from ...' */
    fun targetAsString(indent: Indent): String {
        val rt = refersTo.joinToString(separator = " | ") { it.key.value }
        val fr = when (fromNavigation) {
            null -> ""
            else -> " from " + (if (fromInherited) "inherited " else "") + fromNavigation.asString(indent, emptyList()) + (fromElseNavigation?.let { " else " + it.asString(indent, emptyList()) } ?: "")
        }
        val bg = if (byGlobalIdentifier) " by global-identifier" else ""
        return "refers-to $rt$bg$fr"
    }

    companion object {
        /** the reference expressions as text, the options of a 'property p when { ... }' together */
        fun listAsString(list: List<ReferenceExpression>, indent: Indent): String {
            val lines = mutableListOf<String>()
            var i = 0
            while (i < list.size) {
                val re = list[i]
                if (re is ReferenceExpressionPropertyDefault && re.whenOptionIndex == 0) {
                    val options = mutableListOf(re)
                    while (i + 1 < list.size && (list[i + 1] as? ReferenceExpressionPropertyDefault)?.whenOptionIndex?.let { it > 0 } == true) {
                        i++
                        options.add(list[i] as ReferenceExpressionPropertyDefault)
                    }
                    val sb = StringBuilder()
                    sb.append("${indent}property ${re.referringPropertyNavigation.asString(indent, emptyList())} when {\n")
                    for (o in options) {
                        val c = o.condition?.asString(indent.inc, emptyList()) ?: "else"
                        sb.append("${indent.inc}$c -> ${o.targetAsString(indent.inc)}\n")
                    }
                    sb.append("${indent}}")
                    lines.add(sb.toString())
                } else {
                    lines.add(re.asString(indent))
                }
                i++
            }
            return lines.joinToString(separator = "\n")
        }
    }

    /*    override fun isReference(propertyName: String): Boolean {
            return this.referringPropertyName == propertyName
        }

        override fun referredToTypeNameFor(propertyName: String): List<String> = when (propertyName) {
            this.referringPropertyName -> this.refersToTypeName
            else -> emptyList()
        }*/
}

data class ReferenceExpressionCollectionDefault(
    override val expression: Expression,
    /** the 'of-type' names as written (may contain type-group names) */
    override val ofType: List<ResolvableReference<PossiblyQualifiedName, Any>>,
    override val referenceExpressionList: List<ReferenceExpressionAbstract>,
    override val condition: Expression? = null
) : ReferenceExpressionAbstract(), ReferenceExpressionCollection {

    /** 'ofType' with the type-group names replaced by their types, null if it has none */
    var ofTypeExpanded: List<PossiblyQualifiedName>? = null
    override val ofTypeName: List<PossiblyQualifiedName> get() = ofTypeExpanded ?: ofType.map { it.key }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val ex = expression.asString(indent, emptyList())
        val ot = when {
            ofType.isEmpty() -> ""
            else -> " of-type " + ofType.joinToString(" | ") { it.key.value }
        }
        val cond = when (condition) {
            null -> ""
            else -> " when " + condition.asString(indent, emptyList())
        }
        sb.append("${indent}forall $ex$ot$cond {")
        when {
            referenceExpressionList.isEmpty() -> sb.append(" }")
            else -> {
                sb.append("\n")
                sb.append(ReferenceExpressionPropertyDefault.listAsString(referenceExpressionList, indent.inc))
                sb.append("\n${indent}}")
            }
        }
        return sb.toString()
    }

    /*    override fun isReference(propertyName: String): Boolean {
            return this.referenceExpressionList.any { it.isReference(propertyName) }
        }

        override fun referredToTypeNameFor(propertyName: String): List<String> = emptyList()*/

}

/** unresolved references for type names as written in 'refers-to' or 'of-type' (each a type or a type-group) */
fun List<PossiblyQualifiedName>.asTypeOrGroupReferences(): List<ResolvableReference<PossiblyQualifiedName, Any>> = map { ResolvableReferenceDefault(it) }
