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

import net.akehurst.language.base.api.ReferenceKeyExt.asReferenceKey
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.kotlinx.utils.ReferenceKey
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

        /** [targetName]: the target references definition (q29b.8), null for the default (the definition no other extends) */
        fun fromString(context: SentenceContext?, crossReferenceString: CrossReferenceString, targetName: PossiblyQualifiedName? = null): ProcessResult<CrossReferenceDomain> {
            val proc = Agl.registry.agl.crossReference.processor ?: error("Agl CrossReference language not found!")
            return proc.process(
                sentence = crossReferenceString.value,
                Agl.options {
                    semanticAnalysis {
                        sentenceContext(context)
                        targetName?.let { option(net.akehurst.language.reference.processor.ReferencesSemanticAnalyser.OPTION_TARGET_CROSS_REFERENCE_NAME, it) }
                    }
                }
            )
        }
    }

    override val declarationsForNamespace: List<DeclarationsForNamespace> get() = namespace.flatMap { it.definition }

    /** a definition by its qualified name (the types namespace its lines read) */
    override fun findDeclarationsForNamespaceByQualifiedNameOrNull(namespaceQualifiedName: QualifiedName): DeclarationsForNamespace? =
        findDefinitionByQualifiedNameOrNull(namespaceQualifiedName)

    /** the target references definition named by the configuration ('crossReference:' in language.agl-opt, targetCrossReferenceName), null: the default (Definition refdef, Use) */
    var targetName: PossiblyQualifiedName? = null
        set(value) {
            field = value
            _flat = null
            _lookup = null
        }

    private var _flat: List<DeclarationsForNamespace>? = null

    /** set by the semantic analysis of the definition (which reports the problems of flattening) */
    fun setFlatDefinition(value: List<DeclarationsForNamespace>) {
        _flat = value
        _lookup = null
    }

    override val flatDefinition: List<DeclarationsForNamespace>
        get() = _flat ?: (targetFlat(ReferencesFlattening())?.views ?: declarationsForNamespace).also { _flat = it }

    /** the target definition of this domain ([targetName], else the one no other extends), null if there is none (no definitions, or it is not found) */
    fun targetDefinitions(): List<DeclarationsForNamespace> {
        val all = declarationsForNamespace
        val tn = targetName
        return when {
            null != tn -> listOfNotNull(
                all.firstOrNull { it.qualifiedName == tn } ?: all.firstOrNull { tn is SimpleName && it.name == tn } ?: all.firstOrNull { it.qualifiedName.value.endsWith("." + tn.value) }
            )

            else -> {
                val extended = all.flatMap { d -> d.extends.mapNotNull { it.resolved } }
                all.filter { d -> extended.none { it === d } }
            }
        }
    }

    /** the flat form of the target definition (C2: of the union of several, as if a definition extended them all) */
    fun targetFlat(flattening: ReferencesFlattening): FlatReferences? {
        val targets = targetDefinitions()
        return when (targets.size) {
            0 -> null
            1 -> flattening.flat(targets.first())
            else -> flattening.flatOfUnion(targets, targets.first())
        }
    }

    override val isEmpty: Boolean get() = flatDefinition.isEmpty() || flatDefinition.all { it.isEmpty }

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
                flatDefinition.any {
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
                flatDefinition.flatMap {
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
                flatDefinition.firstNotNullOfOrNull {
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

    override fun globalPrefixFor(typesDomain: TypesDomain, declaration: Any): String? =
        lookupFor(typesDomain).globalPrefixFor(declaration)

    override fun globalIdentifyingExpressionFor(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): CrossReferenceMatch<GlobalIdentifiable> =
        lookupFor(typesDomain).globalIdentifyingExpressionFor(typeQualifiedName)

    override fun isLookedUpByIdentityIndex(typesDomain: TypesDomain, typeQualifiedName: QualifiedName): Boolean =
        lookupFor(typesDomain).isLookedUpByIdentityIndex(typeQualifiedName)

    private var _lookup: CrossReferenceLookup? = null
        set(value) { field = value }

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

    // no trailing indent when there are no declarations
    override fun asString(indent: Indent, imports: List<Import>): String = super.asString(indent, imports).trimEnd()
}

/**
 * 'references Name : A, B { ... }' (q29b.3, q29b.4): a named references definition in a namespace.
 * Its qualified name is the types namespace its lines read (see [DeclarationsForNamespace]).
 */
class DeclarationsForNamespaceDefault(
    override val namespace: CrossReferenceNamespace,
    override val name: SimpleName,
    override val extends: List<DefinitionReference<DeclarationsForNamespace>> = emptyList(),
    override val options: OptionHolder = OptionHolderDefault(null, emptyMap())
) : DeclarationsForNamespace, DefinitionAbstract<DeclarationsForNamespace>() {

    override val importedNamespaces: List<Import> get() = namespace.import

    override val scopeDefinition: List<ScopeDefinition> = mutableListOf()
    override val references = mutableListOf<ReferenceDefinition>()
    override val typeGroup: List<TypeGroup> = mutableListOf()
    override var globalPrefix: String? = null
    override val globalIdentifiable = mutableListOf<GlobalIdentifiable>()
    override val sharedDeclaration = mutableListOf<SharedDeclaration>()

    init {
        namespace.addDefinition(this)
        (scopeDefinition as MutableList).add(ScopeDefinitionDefault(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last))
    }

    override val isEmpty: Boolean get() = scopeDefinition.isEmpty() && references.isEmpty() && globalIdentifiable.isEmpty() && sharedDeclaration.isEmpty()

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
        when (val i = list.indexOfFirst { it.name == value.name && it.isOverride == value.isOverride }) {
            -1 -> list.add(value)
            else -> list[i] = value
        }
    }

    override fun isScopeDefinedFor(typeName: SimpleName): Boolean = declarationsIsScopeDefinedFor(this, typeName)
    override fun referencesFor(typeName: SimpleName): List<ReferenceExpression> = declarationsReferencesFor(this, typeName)
    override fun referenceForPropertyOrNull(typeName: SimpleName, propertyName: String): ReferenceExpression? =
        referencesFor(typeName).firstOrNull { it is ReferenceExpressionPropertyDefault }

    override fun identifyingExpressionFor(scopeForTypeName: SimpleName, typeName: SimpleName): Expression? = declarationsIdentifyingExpressionFor(this, scopeForTypeName, typeName)

    /**
     * in the syntax of the references language, so that the result can be parsed again.
     * The first line has no indent, because the owning namespace adds it.
     */
    override fun asString(indent: Indent, imports: List<Import>): String {
        val ext = when {
            extends.isEmpty() -> ""
            else -> extends.joinToString(prefix = " : ", separator = ", ") { it.reference.asPossiblyQualifiedName.value }
        }
        val body = declarationsBodyAsString(this, indent.inc)
        return when {
            body.isBlank() -> "references ${name.value}$ext { }"
            else -> "references ${name.value}$ext {\n$body\n$indent}"
        }
    }

    override fun hashCode(): Int = qualifiedName.hashCode()
    override fun equals(other: Any?): Boolean = other is DeclarationsForNamespace && other.qualifiedName == this.qualifiedName && other.isSameContent(this)
    override fun toString(): String = "references ${qualifiedName.value}"
}

/** equal lines (used to compare definitions in tests, as the earlier data class did) */
private fun DeclarationsForNamespace.isSameContent(other: DeclarationsForNamespace): Boolean =
    this.scopeDefinition == other.scopeDefinition && this.references == other.references && this.typeGroup == other.typeGroup &&
            this.globalPrefix == other.globalPrefix && this.globalIdentifiable == other.globalIdentifiable &&
            this.sharedDeclaration.map { it.asString() } == other.sharedDeclaration.map { it.asString() } &&
            this.extends.map { it.reference } == other.extends.map { it.reference }

internal fun declarationsIsScopeDefinedFor(decl: DeclarationsForNamespace, typeName: SimpleName): Boolean =
    decl.scopeDefinition.any { it.scopeForType.key.asPossiblyQualifiedName.simpleName == typeName }

internal fun declarationsReferencesFor(decl: DeclarationsForNamespace, typeName: SimpleName): List<ReferenceExpression> =
    decl.references.filter { it.inType.key.asPossiblyQualifiedName.simpleName == typeName }.flatMap { it.referenceExpressionList.withWhenOptions() }

internal fun declarationsIdentifyingExpressionFor(decl: DeclarationsForNamespace, scopeForTypeName: SimpleName, typeName: SimpleName): Expression? {
    val scope = decl.scopeDefinition.firstOrNull { it.scopeForType.key.asPossiblyQualifiedName.simpleName == scopeForTypeName }
    val identifiable = scope?.identifiables?.firstOrNull { it.typeDefinition.key.asPossiblyQualifiedName.simpleName == typeName }
    return identifiable?.identifiedBy
}

/** the lines of a references definition, each on its own line, with [indent] */
internal fun declarationsBodyAsString(decl: DeclarationsForNamespace, indent: Indent): String {
    val lines = mutableListOf<String>()
    decl.globalPrefix?.let { lines.add("${indent}global-prefix '${it.replace("\\", "\\\\").replace("'", "\\'")}'") }
    decl.typeGroup.forEach { lines.add((it as? TypeGroupDefault)?.asString(indent) ?: "${indent}type-union ${it.name.value} = " + it.typeDefinition.joinToString(" | ") { t -> t.key.asString(".") }) }
    decl.globalIdentifiable.forEach { lines.add(it.asString(indent)) }
    decl.sharedDeclaration.forEach { lines.add(it.asString(indent)) }
    // identifiables of the root scope are written at the top level
    decl.findOwnedScopeDefinitionForTypeOrNull(CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last)?.let { root ->
        root.identifiables.forEach { lines.add(it.asString(indent)) }
        // and the 'import-into-scope' declarations
        root.scopeImports.forEach { lines.add(it.asString(indent)) }
    }
    decl.scopeDefinition
        .filter { it.scopeForType.key.asPossiblyQualifiedName != CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last }
        .forEach { lines.add(it.asString(indent)) }
    decl.references.forEach { lines.add(it.asString(indent)) }
    return lines.joinToString(separator = "\n")
}

data class TypeGroupDefault(
    override val name: SimpleName,
    override val typeDefinition: List<ResolvableReference<ReferenceKey, TypeDefinition>>,
    override val isOverride: Boolean = false,
    override val overriddenName: PossiblyQualifiedName = name
) : TypeGroup {
    /** the UnionType made from this 'type-union' when the definition's type references are resolved (TP22); a line of an extending definition may use it (Definition refdef) */
    var unionType: net.akehurst.language.types.api.UnionType? = null

    fun asString(indent: Indent): String = "${indent}${if (isOverride) "override " else ""}type-union ${overriddenName.value} = " + typeDefinition.joinToString(separator = " | ") { it.key.asString(".") }
    override fun equals(other: Any?): Boolean = other is TypeGroupDefault && other.name == name && other.typeDefinition == typeDefinition && other.isOverride == isOverride
    override fun hashCode(): Int = name.hashCode()
}

data class ScopeDefinitionDefault(
    override val scopeForType: ResolvableReference<ReferenceKey, TypeDefinition>
) : ScopeDefinition {
    constructor(scopeForTypeName: PossiblyQualifiedName) : this(ResolvableReferenceDefault(scopeForTypeName.asReferenceKey))

    override val identifiables = mutableListOf<Identifiable>()
    override val scopeImports = mutableListOf<ScopeImport>()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("${indent}scope ${scopeForType.key.asString(".")} {")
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

class SharedDeclarationDefault(
    override val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>
) : SharedDeclaration {
    constructor(typeName: PossiblyQualifiedName) : this(ResolvableReferenceDefault(typeName.asReferenceKey))

    override fun asString(indent: Indent, imports: List<Import>): String = "${indent}shared ${typeDefinition.key.asString(".")}"
}

data class GlobalIdentifiableDefault(
    override val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>,
    override val identifiedBy: Expression,
    override val isOverride: Boolean = false
) : GlobalIdentifiable {
    constructor(typeName: PossiblyQualifiedName, identifiedBy: Expression, isOverride: Boolean = false) : this(ResolvableReferenceDefault(typeName.asReferenceKey), identifiedBy, isOverride)

    override fun asString(indent: Indent, imports: List<Import>): String =
        "${indent}${if (isOverride) "override " else ""}globally-identify ${typeDefinition.key.asString(".")} by ${identifiedBy.asString(indent, emptyList())}"
}

data class IdentifiableDefault(
    override val typeDefinition: ResolvableReference<ReferenceKey, TypeDefinition>,
    override val identifiedByAlternatives: List<Expression>,
    override val visibility: Expression? = null,
    override val aliasFor: NavigationExpression? = null,
    override val inScope: Expression? = null,
    override val entry: Expression? = null,
    override val referTo: Boolean = false,
    override val shared: Boolean = false,
    override val isOverride: Boolean = false
) : Identifiable {
    constructor(
        typeName: PossiblyQualifiedName,
        identifiedByAlternatives: List<Expression>,
        visibility: Expression? = null,
        aliasFor: NavigationExpression? = null,
        inScope: Expression? = null,
        entry: Expression? = null,
        referTo: Boolean = false,
        shared: Boolean = false,
        isOverride: Boolean = false
    ) : this(ResolvableReferenceDefault(typeName.asReferenceKey), identifiedByAlternatives, visibility, aliasFor, inScope, entry, referTo, shared, isOverride)

    init {
        require(identifiedByAlternatives.isNotEmpty()) { "an Identifiable has at least one identifying expression" }
    }


    override fun asString(indent: Indent, imports: List<Import>): String {
        val inSc = inScope?.let { " in-scope ${it.asString(indent, emptyList())}" } ?: ""
        val vis = visibility?.let { " visibility ${it.asString(indent, emptyList())}" } ?: ""
        val alias = aliasFor?.let { " alias-for ${it.asString(indent, emptyList())}" } ?: ""
        val ent = entry?.let { " entry ${it.asString(indent, emptyList())}" } ?: ""
        val by = identifiedByAlternatives.joinToString(separator = " | ") { it.asString(indent, emptyList()) }
        val ov = if (isOverride) "override " else ""
        return when {
            referTo -> "${indent}${ov}refer-to ${typeDefinition.key.asString(".")} by $by$inSc$vis$alias$ent"
            shared -> "${indent}${ov}identify shared ${typeDefinition.key.asString(".")} by $by$inSc$vis$alias$ent"
            else -> "${indent}${ov}identify ${typeDefinition.key.asString(".")} by $by$inSc$vis$alias$ent"
        }
    }
}

data class ScopeImportDefault(
    override val kind: ScopeImportKind,
    override val elements: Expression,
    /** the 'of-type' names as written (may contain type-union names) */
    override val ofType: List<ResolvableReference<ReferenceKey, TypeDefinition>>,
    override val target: NavigationExpression,
    override val recursive: Expression? = null,
    override val visibility: Expression? = null,
    override val condition: Expression? = null,
    override val named: List<String>? = null,
    override val intoScope: Boolean = false,
    override val byPosition: Boolean = false
) : ScopeImport {
    override val ofTypeDefinition: List<TypeDefinition> get() = ofType.resolvedTypesWithTypeUnionsOpened()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val kw = when (kind) {
            ScopeImportKind.IMPORT_MEMBERS -> "import"
            ScopeImportKind.IMPORT_ELEMENT -> "import"
            ScopeImportKind.IMPORT_ENTRY -> "import"
            ScopeImportKind.INHERIT -> "inherit"
        }
        val what = when (kind) {
            ScopeImportKind.IMPORT_ELEMENT -> "element"
            ScopeImportKind.IMPORT_ENTRY -> "entry"
            else -> "members-of"
        }
        val ot = if (ofType.isEmpty()) "" else " of-type " + ofType.joinToString(" | ") { it.key.asString(".") }
        val rec = recursive?.let { " recursive ${it.asString(indent, emptyList())}" } ?: ""
        val vis = visibility?.let { " visibility ${it.asString(indent, emptyList())}" } ?: ""
        val cn = condition?.let { " when ${it.asString(indent, emptyList())}" } ?: ""
        return when {
            byPosition -> "${indent}inherit by-position$cn"
            intoScope -> "${indent}import-into-scope ${ofType.joinToString(" | ") { it.key.asString(".") }} $what ${target.asString(indent, emptyList())}$rec$vis$cn"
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
    override val inType: ResolvableReference<ReferenceKey, TypeDefinition>,

    override val referenceExpressionList: List<ReferenceExpression>
) : ReferenceDefinition {
    constructor(inTypeName: PossiblyQualifiedName, referenceExpressionList: List<ReferenceExpression>) : this(ResolvableReferenceDefault(inTypeName.asReferenceKey), referenceExpressionList)

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("${indent}in ${inType.key.asString(".")} {")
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
    /** the type names as written, may include 'type-union' names */
    override val refersTo: List<ResolvableReference<ReferenceKey, TypeDefinition>>,
    override val fromNavigation: NavigationExpression?,
    override val condition: Expression? = null,
    override val fromElseNavigation: NavigationExpression? = null,
    override val fromInherited: Boolean = false,
    override val whenOptionIndex: Int = -1,
    override val refersToEntry: Boolean = false,
    override val identifiedBy: Expression? = null,
    override val isOverride: Boolean = false
) : ReferenceExpressionAbstract(), ReferenceExpressionProperty {

    override val refersToTypeDefinition: List<TypeDefinition> get() = refersTo.resolvedTypesWithTypeUnionsOpened()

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
        sb.append("${indent}${if (isOverride) "override " else ""}property $rp ${targetAsString(indent)}$cn")
        return sb.toString()
    }

    /** 'refers-to T from ...' */
    fun targetAsString(indent: Indent): String = targetAsString(indent, refersTo, refersToEntry, identifiedBy, fromNavigation, fromInherited, fromElseNavigation)

    companion object {
        /** the reference expressions as text */
        fun listAsString(list: List<ReferenceExpression>, indent: Indent): String = list.joinToString(separator = "\n") { it.asString(indent) }

        /** 'refers-to T by e from ...' */
        fun targetAsString(indent: Indent, refersTo: List<ResolvableReference<ReferenceKey, TypeDefinition>>, refersToEntry: Boolean, identifiedBy: Expression?, fromNavigation: NavigationExpression?, fromInherited: Boolean, fromElseNavigation: NavigationExpression?): String {
            val rt = refersTo.joinToString(separator = " | ") { it.key.asString(".") }
            val fr = when (fromNavigation) {
                null -> ""
                else -> " from " + (if (fromInherited) "inherited " else "") + fromNavigation.asString(indent, emptyList()) + (fromElseNavigation?.let { " else " + it.asString(indent, emptyList()) } ?: "")
            }
            val bg = identifiedBy?.let { " by " + it.asString(indent, emptyList()) } ?: ""
            val en = if (refersToEntry) "entry " else ""
            return "refers-to $en$rt$bg$fr"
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

/** 'property p when { ... }': owns the navigation once, and its options (David 1 January 2027) */
class ReferenceExpressionPropertyWhenDefault(
    override val referringPropertyNavigation: NavigationExpression,
    override val option: List<ReferenceWhenOption>,
    override val isOverride: Boolean = false
) : ReferenceExpressionAbstract(), ReferenceExpressionPropertyWhen {

    override val optionAsProperty: List<ReferenceExpressionProperty> by lazy {
        option.mapIndexed { i, o ->
            ReferenceExpressionPropertyDefault(
                referringPropertyNavigation, o.refersTo, o.fromNavigation, o.condition, o.fromElseNavigation, o.fromInherited, i, o.refersToEntry, o.identifiedBy, isOverride
            )
        }
    }

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        sb.append("${indent}${if (isOverride) "override " else ""}property ${referringPropertyNavigation.asString(indent, emptyList())} when {\n")
        for (o in option) sb.append(o.asString(indent.inc, imports)).append("\n")
        sb.append("${indent}}")
        return sb.toString()
    }

    override fun toString(): String = asString(Indent(), emptyList())
}

/** one option of a 'property p when { ... }' */
data class ReferenceWhenOptionDefault(
    override val condition: Expression?,
    /** the type names as written, may include 'type-union' names */
    override val refersTo: List<ResolvableReference<ReferenceKey, TypeDefinition>>,
    override val fromNavigation: NavigationExpression? = null,
    override val fromElseNavigation: NavigationExpression? = null,
    override val fromInherited: Boolean = false,
    override val refersToEntry: Boolean = false,
    override val identifiedBy: Expression? = null
) : ReferenceWhenOption {
    override val refersToTypeDefinition: List<TypeDefinition> get() = refersTo.resolvedTypesWithTypeUnionsOpened()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val c = condition?.asString(indent, emptyList()) ?: "else"
        return "$indent$c -> " + ReferenceExpressionPropertyDefault.targetAsString(indent, refersTo, refersToEntry, identifiedBy, fromNavigation, fromInherited, fromElseNavigation)
    }
}

data class ReferenceExpressionCollectionDefault(
    override val expression: Expression,
    /** the 'of-type' names as written (may contain type-union names) */
    override val ofType: List<ResolvableReference<ReferenceKey, TypeDefinition>>,
    override val referenceExpressionList: List<ReferenceExpressionAbstract>,
    override val condition: Expression? = null
) : ReferenceExpressionAbstract(), ReferenceExpressionCollection {

    override val ofTypeDefinition: List<TypeDefinition> get() = ofType.resolvedTypesWithTypeUnionsOpened()

    override fun asString(indent: Indent, imports: List<Import>): String {
        val sb = StringBuilder()
        val ex = expression.asString(indent, emptyList())
        val ot = when {
            ofType.isEmpty() -> ""
            else -> " of-type " + ofType.joinToString(" | ") { it.key.asString(".") }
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

/** unresolved references for type names as written in 'refers-to' or 'of-type' (each a type or a type-union) */
fun List<PossiblyQualifiedName>.asTypeOrGroupReferences(): List<ResolvableReference<ReferenceKey, TypeDefinition>> = map { ResolvableReferenceDefault(it.asReferenceKey) }
