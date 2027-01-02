/**
 * Copyright (C) 2027 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.reference.asm

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.kotlinx.utils.ReferenceKey
import net.akehurst.kotlinx.utils.ResolvableReference
import net.akehurst.language.base.api.*
import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.MethodCall
import net.akehurst.language.expressions.api.NavigationExpression
import net.akehurst.language.issues.api.LanguageIssueDefinition
import net.akehurst.language.reference.api.*
import net.akehurst.language.reference.processor.ReferencesIssues
import net.akehurst.language.types.api.TypeDefinition

/*
 * References definitions that extend others (q29b, David 1 January 2027; DP120a, 2 January 2027).
 *
 * Each line of a references definition has a key, or is unkeyed. An extending definition inherits every line of the definitions it extends;
 * an own line with the key of an inherited one must be marked 'override', and then replaces it. Unkeyed items are added.
 * The flat form of a definition is kept as the definitions that contribute lines, each with the keyed lines of it that are used
 * (a definition whose lines are all used stands for itself, otherwise a view of it without the replaced lines), so each line keeps
 * the name context of the definition that writes it.
 */

/** what a keyed line gives: the identity of a type ('identify', 'globally-identify'), the names of a type ('refer-to'), a union, or the target of a property */
enum class ReferencesLineKind { IDENTIFY, REFER_TO, TYPE_UNION, PROPERTY }

/**
 * The key of a line: at most one line of a flat definition has a key.
 * [scope] is the scope type of a line in a 'scope' block (null at the top level), [type] the identified type, the 'in' type or the union's qualified name,
 * [chain] the 'forall' blocks a property line is in (navigation, resolved 'of-type' types, condition), [path] the referring property path.
 * Types are given by their qualified names once resolved (so names written differently for one type give one key).
 */
data class ReferencesLineKey(val kind: ReferencesLineKind, val scope: String?, val type: String, val chain: String = "", val path: String = "") {
    override fun toString(): String = when (kind) {
        ReferencesLineKind.IDENTIFY -> (scope?.let { "scope $it { identify $type }" } ?: "identify $type")
        ReferencesLineKind.REFER_TO -> (scope?.let { "scope $it { refer-to $type }" } ?: "refer-to $type")
        ReferencesLineKind.TYPE_UNION -> "type-union $type"
        ReferencesLineKind.PROPERTY -> "in $type {$chain property $path }"
    }
}

/** a keyed line, the definition that writes it, and (when resolved) the type its key names */
class ReferencesLine(
    val key: ReferencesLineKey,
    val line: Any,
    val definition: DeclarationsForNamespace,
    val isOverride: Boolean,
    val type: TypeDefinition?
) {
    fun asString(): String = (line as? Formatable)?.asString() ?: (line as? TypeGroupDefault)?.asString(Indent()) ?: line.toString()
}

/**
 * the flat form of a references definition: the definitions that contribute lines (bases first), the keyed lines used,
 * and the inherited lines left out (replaced by an 'override' line, or in a conflict)
 */
class FlatReferences(
    val definition: DeclarationsForNamespace?,
    val contributing: List<DeclarationsForNamespace>,
    val keyed: Map<ReferencesLineKey, ReferencesLine>,
    val excluded: List<Any>
) {
    /** each contributing definition, or a view of it without its lines that are left out */
    val views: List<DeclarationsForNamespace> by lazy {
        val left = ByIdentitySet(excluded)
        contributing.map { d ->
            val own = ReferencesFlattening.keyedLinesOf(d, emptyList())
            when {
                own.none { left.contains(it.line) } -> d
                else -> DeclarationsForNamespaceView(d) { left.contains(it).not() }
            }
        }
    }
}

class ByIdentitySet(items: Iterable<Any>) {
    private class Key(val obj: Any) {
        override fun equals(other: Any?): Boolean = other is Key && other.obj === obj
        override fun hashCode(): Int = obj.hashCode()
    }

    private val set = items.map { Key(it) }.toHashSet()
    fun contains(obj: Any): Boolean = set.contains(Key(obj))
}

/**
 * Flattens references definitions (Definition refdef, steps (1) to (6)).
 *
 * @param reportFor the definitions whose problems are reported (those of the text being analysed; a registered base was checked in its own language)
 * @param isBaseType true for a type of an extended language (DP120a: only a line about such a type can 'take over' from an inherited line)
 * @param report reports an issue at a line (or definition, or reference), as an ERROR, or a WARNING if the last argument is true
 */
class ReferencesFlattening(
    private val reportFor: Set<DeclarationsForNamespace> = emptySet(),
    private val isBaseType: (TypeDefinition) -> Boolean = { false },
    private val report: (Any?, LanguageIssueDefinition, String, Boolean) -> Unit = { _, _, _, _ -> }
) {

    companion object {
        private fun typeKey(ref: ResolvableReference<ReferenceKey, TypeDefinition>): String =
            ref.resolved?.qualifiedName?.value ?: ("?" + ref.key.asString("."))

        private fun pathOf(nav: NavigationExpression): String {
            val keep = nav.parts.dropLastWhile { it is MethodCall }
            return when (keep.size) {
                nav.parts.size -> nav.asString()
                else -> net.akehurst.language.expressions.asm.NavigationExpressionDefault(nav.start, keep).asString()
            }
        }

        private fun headerOf(re: ReferenceExpressionCollection): String {
            val ot = re.ofType.map { typeKey(it) }.sorted().joinToString("|")
            return " forall ${re.expression.asString()}" + (if (ot.isEmpty()) "" else " of-type $ot") + (re.condition?.let { " when ${it.asString()}" } ?: "") + " {"
        }

        /**
         * the keyed lines written in [d], in order. [bases] are the definitions it extends (directly or not), used to find the union an
         * 'override type-union' with a simple name replaces.
         */
        fun keyedLinesOf(d: DeclarationsForNamespace, bases: List<DeclarationsForNamespace>): List<ReferencesLine> {
            val result = mutableListOf<ReferencesLine>()
            for (sd in d.scopeDefinition) {
                val isRoot = CrossReferenceDomainDefault.ROOT_SCOPE_TYPE_NAME.last == sd.scopeForType.key.asPossiblyQualifiedName
                val scope = if (isRoot) null else typeKey(sd.scopeForType)
                for (id in sd.identifiables) {
                    val kind = if (id.referTo) ReferencesLineKind.REFER_TO else ReferencesLineKind.IDENTIFY
                    result.add(ReferencesLine(ReferencesLineKey(kind, scope, typeKey(id.typeDefinition)), id, d, id.isOverride, id.typeDefinition.resolved))
                }
            }
            for (gid in d.globalIdentifiable) {
                result.add(ReferencesLine(ReferencesLineKey(ReferencesLineKind.IDENTIFY, null, typeKey(gid.typeDefinition)), gid, d, gid.isOverride, gid.typeDefinition.resolved))
            }
            for (tg in d.typeGroup) {
                val qn = when {
                    tg.isOverride.not() -> d.qualifiedName.append(tg.name).value
                    else -> when (val on = tg.overriddenName) {
                        is QualifiedName -> on.value
                        is SimpleName -> bases.firstOrNull { b -> b.typeGroup.any { it.isOverride.not() && it.name == on } }?.qualifiedName?.append(on)?.value
                            ?: d.qualifiedName.append(on).value
                    }
                }
                result.add(ReferencesLine(ReferencesLineKey(ReferencesLineKind.TYPE_UNION, null, qn), tg, d, tg.isOverride, null))
            }
            for (ref in d.references) {
                val t = typeKey(ref.inType)
                fun visit(list: List<ReferenceExpression>, chain: String) {
                    for (re in list) {
                        when (re) {
                            is ReferenceExpressionProperty -> result.add(ReferencesLine(ReferencesLineKey(ReferencesLineKind.PROPERTY, null, t, chain, pathOf(re.referringPropertyNavigation)), re, d, re.isOverride, ref.inType.resolved))
                            is ReferenceExpressionPropertyWhen -> result.add(ReferencesLine(ReferencesLineKey(ReferencesLineKind.PROPERTY, null, t, chain, pathOf(re.referringPropertyNavigation)), re, d, re.isOverride, ref.inType.resolved))
                            is ReferenceExpressionCollection -> visit(re.referenceExpressionList, chain + headerOf(re))
                        }
                    }
                }
                visit(ref.referenceExpressionList, "")
            }
            return result
        }

        /** the definitions [d] extends, directly or through others, each once (a cycle is not followed) */
        fun allBasesOf(d: DeclarationsForNamespace): List<DeclarationsForNamespace> {
            val result = mutableListOf<DeclarationsForNamespace>()
            fun visit(x: DeclarationsForNamespace) {
                x.extends.mapNotNull { it.resolved }.forEach { b -> if (result.none { it === b } && b !== d) { result.add(b); visit(b) } }
            }
            visit(d)
            return result
        }
    }

    private val _memo = mutableMapOf<DeclarationsForNamespace, FlatReferences?>()
    private val _visiting = mutableListOf<DeclarationsForNamespace>()

    private fun error(d: DeclarationsForNamespace, at: Any?, code: LanguageIssueDefinition, msg: String) {
        if (reportFor.any { it === d }) report(at, code, msg, false)
    }

    private fun warning(d: DeclarationsForNamespace, at: Any?, code: LanguageIssueDefinition, msg: String) {
        if (reportFor.any { it === d }) report(at, code, msg, true)
    }

    /** the flat form of [d], null if it has none (it extends itself, a base is not found, or flattening a base gives an ERROR) */
    fun flat(d: DeclarationsForNamespace): FlatReferences? {
        if (_memo.containsKey(d)) return _memo[d]
        if (_visiting.any { it === d }) {
            val cycle = _visiting.dropWhile { it !== d } + d
            error(d, d, ReferencesIssues.REF_082_EXTENDS_ITSELF, "References '${d.qualifiedName.value}' extends itself: ${cycle.joinToString(" -> ") { it.qualifiedName.value }}")
            return null
        }
        _visiting.add(d)
        val result = flatNew(d)
        _visiting.removeAt(_visiting.lastIndex)
        _memo[d] = result
        return result
    }

    private fun flatNew(d: DeclarationsForNamespace): FlatReferences? {
        val baseFlats = mutableListOf<FlatReferences>()
        var ok = true
        for (ref in d.extends) {
            val b = ref.resolved
            when {
                null == b -> ok = false // not found or ambiguous: reported where it is resolved
                else -> when (val fb = flat(b)) {
                    null -> {
                        ok = false
                        if (_visiting.none { it === b }) error(d, ref, ReferencesIssues.REF_090_EXTENDS_DEFINITION_WITH_ERRORS, "References '${d.qualifiedName.value}' extends '${b.qualifiedName.value}', which has errors, so it has no lines")
                    }

                    else -> baseFlats.add(fb)
                }
            }
        }
        if (!ok) return null
        return build(d, baseFlats, keyedLinesOf(d, allBasesOf(d)))
    }

    /** the flat form of several definitions together, as if one definition extended them all (C2): the target of a text without one */
    fun flatOfUnion(definitions: List<DeclarationsForNamespace>, reportAt: DeclarationsForNamespace): FlatReferences? {
        val flats = definitions.map { flat(it) ?: return null }
        return build(null, flats, emptyList(), reportAt)
    }

    private fun build(d: DeclarationsForNamespace?, baseFlats: List<FlatReferences>, own: List<ReferencesLine>, reportAtForUnion: DeclarationsForNamespace? = null): FlatReferences {
        val reportDef = d ?: reportAtForUnion!!
        // (1) inherited
        val inherited = linkedMapOf<ReferencesLineKey, ReferencesLine>()
        val conflicts = linkedMapOf<ReferencesLineKey, MutableList<ReferencesLine>>()
        val contributing = mutableListOf<DeclarationsForNamespace>()
        val excluded = mutableListOf<Any>()
        for (fb in baseFlats) {
            fb.contributing.forEach { c -> if (contributing.none { it === c }) contributing.add(c) }
            excluded.addAll(fb.excluded)
            for ((k, l) in fb.keyed) {
                val existing = inherited[k]
                when {
                    null == existing && conflicts.containsKey(k).not() -> inherited[k] = l
                    null != existing && existing.line === l.line -> Unit // the same line by two paths (diamond)
                    else -> {
                        val list = conflicts.getOrPut(k) { mutableListOf<ReferencesLine>().also { lst -> existing?.let { lst.add(it) } } }
                        if (list.none { it.line === l.line }) list.add(l)
                        inherited.remove(k)
                    }
                }
            }
        }
        if (null != d && contributing.none { it === d }) contributing.add(d)
        val keyed = linkedMapOf<ReferencesLineKey, ReferencesLine>()
        keyed.putAll(inherited)
        // (2), (3), (6): own lines
        val ownKeys = mutableMapOf<ReferencesLineKey, ReferencesLine>()
        for (l in own) {
            val firstOwn = ownKeys[l.key]
            if (null != firstOwn) {
                // the second line stays in the definition, so that the checks that report it today still see it (REF-004, REF-007, REF-063)
                if (reportedByOtherChecks(firstOwn, l).not()) {
                    error(reportDef, l.line, ReferencesIssues.REF_092_TWO_LINES_ONE_KEY, "References '${reportDef.qualifiedName.value}' has two lines for '${l.key}': '${firstOwn.asString().trim()}' and '${l.asString().trim()}'")
                }
                continue
            }
            ownKeys[l.key] = l
            val inh = inherited[l.key]
            val conflict = conflicts[l.key]
            when {
                null != inh || null != conflict -> {
                    if (l.isOverride.not()) {
                        val other = inh ?: conflict!!.first()
                        error(
                            reportDef, l.line, ReferencesIssues.REF_083_INHERITED_LINE_NOT_OVERRIDDEN,
                            "The line '${l.asString().trim()}' has the key of the line '${other.asString().trim()}' of the extended references '${other.definition.qualifiedName.value}'"
                        )
                    }
                    inh?.let { excluded.add(it.line) }
                    conflict?.forEach { excluded.add(it.line) }
                    conflicts.remove(l.key)
                    keyed[l.key] = l
                }

                else -> {
                    val takenOver = takesOverFrom(l, inherited)
                    when {
                        l.isOverride && null == takenOver -> {
                            error(reportDef, l.line, ReferencesIssues.REF_084_OVERRIDE_NOTHING, "The line '${l.asString().trim()}' is marked 'override', but no extended references definition has a line it replaces")
                        }

                        l.isOverride.not() && null != takenOver -> warning(
                            reportDef, l.line, ReferencesIssues.REF_087_TAKES_OVER_INHERITED,
                            "The line '${l.asString().trim()}' takes over, for the type of the extended language, from the line '${takenOver.asString().trim()}' of '${takenOver.definition.qualifiedName.value}'"
                        )

                        else -> Unit
                    }
                    keyed[l.key] = l
                }
            }
        }
        // (4) conflicts that no own 'override' line resolves
        for ((k, ls) in conflicts) {
            ls.forEach { excluded.add(it.line) }
            val hint = if (null == d) " (write a references definition that extends them and overrides the line, and name it as the target)" else ""
            error(
                reportDef, reportDef, ReferencesIssues.REF_085_INHERITED_CONFLICT,
                "The extended references definitions give different lines for '$k': ${ls.joinToString(", ") { "'${it.asString().trim()}' of '${it.definition.qualifiedName.value}'" }}$hint"
            )
        }
        return FlatReferences(d, contributing, keyed, excluded)
    }

    /**
     * two own lines of one key that a check of a single definition already reports: two 'type-union' of one name (REF-004),
     * two 'globally-identify' (REF-007), two identity lines ('identify' or 'globally-identify') with different expressions (REF-063), two 'property' lines for one property in one block (REF-015)
     */
    private fun reportedByOtherChecks(first: ReferencesLine, second: ReferencesLine): Boolean = when (first.key.kind) {
        ReferencesLineKind.TYPE_UNION -> second.isOverride.not() && first.isOverride.not()
        ReferencesLineKind.IDENTIFY -> {
            val a = first.line
            val b = second.line
            when {
                a is GlobalIdentifiable && b is GlobalIdentifiable -> true
                a is GlobalIdentifiable && b is Identifiable -> a.identifiedBy.asString() != b.identifiedBy.asString()
                a is Identifiable && b is GlobalIdentifiable -> a.identifiedBy.asString() != b.identifiedBy.asString()
                a is Identifiable && b is Identifiable -> a.referTo.not() && b.referTo.not() && a.identifiedBy.asString() != b.identifiedBy.asString()
                else -> false
            }
        }

        // REF-015: two 'property' lines for one property in one block (or one 'forall' block)
        ReferencesLineKind.PROPERTY -> first.definition === second.definition && inOneList(first.definition, first.line, second.line)

        else -> false
    }

    private fun inOneList(d: DeclarationsForNamespace, a: Any, b: Any): Boolean {
        fun visit(list: List<ReferenceExpression>): Boolean = (list.any { it === a } && list.any { it === b }) ||
                list.filterIsInstance<ReferenceExpressionCollection>().any { visit(it.referenceExpressionList) }
        return d.references.any { visit(it.referenceExpressionList) }
    }

    /**
     * DP120a: the inherited line that [l] (an own line with a key no inherited line has) takes over from, for a type of an extended language, or null.
     * A 'refer-to' line for T over an 'identify' line for T; a line in 'scope S' over a top-level line for the same type; a line for a subtype
     * over the same kind of line for a supertype ('in', 'identify', 'refer-to').
     */
    private fun takesOverFrom(l: ReferencesLine, inherited: Map<ReferencesLineKey, ReferencesLine>): ReferencesLine? {
        val t = l.type ?: return null
        if (isBaseType(t).not()) return null
        val k = l.key
        val candidates = mutableListOf<ReferencesLineKey>()
        when (k.kind) {
            ReferencesLineKind.REFER_TO -> {
                candidates.add(k.copy(kind = ReferencesLineKind.IDENTIFY))
                if (null != k.scope) {
                    candidates.add(k.copy(scope = null))
                    candidates.add(k.copy(scope = null, kind = ReferencesLineKind.IDENTIFY))
                }
            }

            ReferencesLineKind.IDENTIFY -> if (null != k.scope) candidates.add(k.copy(scope = null))
            else -> Unit
        }
        candidates.forEach { c -> inherited[c]?.let { return it } }
        // a line for a subtype over the same kind of line for a supertype
        if (k.kind == ReferencesLineKind.TYPE_UNION) return null
        return inherited.values.firstOrNull { il ->
            val it = il.type
            null != it && it !== t && il.key.kind == k.kind && il.key.scope == k.scope && il.key.chain == k.chain && il.key.path == k.path && t.conformsTo(it)
        }
    }
}

/** a references definition without its keyed lines that another definition's flat form does not use (their 'override' lines replace them) */
class DeclarationsForNamespaceView(
    val original: DeclarationsForNamespace,
    private val used: (Any) -> Boolean
) : DeclarationsForNamespace {
    override val namespace: Namespace<DeclarationsForNamespace> get() = original.namespace
    override val name: SimpleName get() = original.name
    override val qualifiedName: QualifiedName get() = original.qualifiedName
    override val options: OptionHolder get() = original.options
    override val extends: List<DefinitionReference<DeclarationsForNamespace>> get() = original.extends
    override val importedNamespaces: List<Import> get() = original.importedNamespaces
    override val globalPrefix: String? get() = original.globalPrefix
    override val sharedDeclaration: List<SharedDeclaration> get() = original.sharedDeclaration
    override val typeGroup: List<TypeGroup> get() = original.typeGroup
    override val globalIdentifiable: List<GlobalIdentifiable> by lazy { original.globalIdentifiable.filter { used(it) } }
    override val scopeDefinition: List<ScopeDefinition> by lazy {
        original.scopeDefinition.map { sd ->
            when {
                sd.identifiables.all { used(it) } -> sd
                else -> ScopeDefinitionView(sd, sd.identifiables.filter { used(it) })
            }
        }
    }
    override val references: List<ReferenceDefinition> by lazy {
        original.references.map { rd ->
            val list = filtered(rd.referenceExpressionList)
            when {
                list === rd.referenceExpressionList -> rd
                else -> ReferenceDefinitionView(rd, list)
            }
        }
    }

    private fun filtered(list: List<ReferenceExpression>): List<ReferenceExpression> {
        var changed = false
        val result = list.mapNotNull { re ->
            when (re) {
                is ReferenceExpressionCollection -> {
                    val inner = filtered(re.referenceExpressionList)
                    when {
                        inner === re.referenceExpressionList -> re
                        else -> {
                            changed = true
                            ReferenceExpressionCollectionView(re, inner)
                        }
                    }
                }

                else -> when {
                    used(re) -> re
                    else -> {
                        changed = true
                        null
                    }
                }
            }
        }
        return if (changed) result else list
    }

    override val isEmpty: Boolean get() = original.isEmpty
    override fun isScopeDefinedFor(typeName: SimpleName): Boolean = declarationsIsScopeDefinedFor(this, typeName)
    override fun referencesFor(typeName: SimpleName): List<ReferenceExpression> = declarationsReferencesFor(this, typeName)
    override fun referenceForPropertyOrNull(typeName: SimpleName, propertyName: String): ReferenceExpression? = referencesFor(typeName).firstOrNull { it is ReferenceExpressionProperty }
    override fun identifyingExpressionFor(scopeForTypeName: SimpleName, typeName: SimpleName): Expression? = declarationsIdentifyingExpressionFor(this, scopeForTypeName, typeName)
    override fun asString(indent: Indent, imports: List<Import>): String = original.asString(indent, imports)
    override fun toString(): String = "view of $original"
}

class ScopeDefinitionView(val original: ScopeDefinition, override val identifiables: List<Identifiable>) : ScopeDefinition {
    override val scopeForType: ResolvableReference<ReferenceKey, TypeDefinition> get() = original.scopeForType
    override val scopeImports: List<ScopeImport> get() = original.scopeImports
    override fun asString(indent: Indent, imports: List<Import>): String = original.asString(indent, imports)
}

class ReferenceDefinitionView(val original: ReferenceDefinition, override val referenceExpressionList: List<ReferenceExpression>) : ReferenceDefinition {
    override val inType: ResolvableReference<ReferenceKey, TypeDefinition> get() = original.inType
    override fun asString(indent: Indent, imports: List<Import>): String = original.asString(indent, imports)
}

/** a 'forall' block without some of its lines, or with the lines of the blocks with the same header in several definitions (merged) */
class ReferenceExpressionCollectionView(val original: ReferenceExpressionCollection, override val referenceExpressionList: List<ReferenceExpression>) : ReferenceExpressionCollection {
    override val expression: Expression get() = original.expression
    override val ofType: List<ResolvableReference<ReferenceKey, TypeDefinition>> get() = original.ofType
    override val ofTypeDefinition: List<TypeDefinition> get() = original.ofTypeDefinition
    override val condition: Expression? get() = original.condition
    override fun asString(indent: Indent, imports: List<Import>): String = original.asString(indent, imports)
}
