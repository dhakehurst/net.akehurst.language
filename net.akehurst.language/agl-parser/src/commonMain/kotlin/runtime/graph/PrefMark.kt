/**
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.runtime.graph

import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.parser.api.OptionNum

/*
 * The marks of the preference rules (formal definition, Def marks). A mark is part of the identity of a stack node and of its
 * forest node, as the flag z is. Values are immutable; equal marks are equal values. A node whose mark would hold nothing has the
 * mark null.
 */

/**
 * An element (Def marks): a node of a rule (with option) that some line names, open on the left or right (by the set it is in),
 * with the lines whose operators it read ([lines], the one line if its rule and option have one line; reduced to the lowest line of each
 * block, (R1) of Def marks), the index of its open item
 * ([open]: an index into the body, for a list 0 = item, 1 = separator), its place ([place], the item symbol at the top of its chain)
 * and the rule of the parent at which its chain stops ([parent]); both null while not yet known.
 */
internal data class PrefElem(
    val rule: RuntimeRule,
    val option: OptionNum,
    val lines: Set<Int>,
    val open: Int,
    val place: RuntimeRule?,
    val parent: RuntimeRule?
) {
    override fun toString(): String = "${rule.tag}.$option$lines@$open${place?.let { ",pl=${it.tag}" } ?: ""}${parent?.let { ",U=${it.tag}" } ?: ""}"
}

/**
 * A pending entry of a node H (Def marks): a refused pair of H whose remaining conditions are on the place of H
 * ([place]: the place must derive it through steps with empty siblings; null: no such condition) and on the parent where the chain
 * of H stops ([parent]: it must be this rule, for a two-element spine line; null: no such condition).
 */
internal data class PrefEntry(val place: RuntimeRule?, val parent: RuntimeRule?) {
    override fun toString(): String = "E(${place?.tag ?: "-"},${parent?.tag ?: "-"})"
}

/**
 * the mark of a complete node: elements of its left-most and right-most spines, its pending entries, and, for a node whose symbol
 * cannot reach a named rule, the operators of lines it read ([ops]) and whether it read a terminal that is neither a literal nor an
 * operator of a line ([foreign]); these are what it can contribute to the operators read by its parent (Def prefrule, C2-3)
 */
internal data class PrefMarkComplete(
    val left: Set<PrefElem>,
    val right: Set<PrefElem>,
    val entries: Set<PrefEntry>,
    val ops: Set<RuntimeRule>,
    val foreign: Boolean = false
) {
    override fun toString(): String = "PM(L=$left,R=$right${if (entries.isEmpty()) "" else ",E=$entries"}${if (ops.isEmpty()) "" else ",O=${ops.map { it.tag }}"}${if (foreign) ",F" else ""})"
}

/**
 * What an incomplete node that is not a list keeps of a child: whether it is non-empty, the sets of its mark (places not yet set)
 * and its pending entries that are not yet decided.
 */
internal data class PrefChild(
    val nonEmpty: Boolean,
    val left: Set<PrefElem>,
    val right: Set<PrefElem>,
    val entries: Set<PrefEntry>
) {
    companion object {
        val EMPTY = PrefChild(false, emptySet(), emptySet(), emptySet())
        val PLAIN = PrefChild(true, emptySet(), emptySet(), emptySet())
    }

    override fun toString(): String = if (nonEmpty) (if (left.isEmpty() && right.isEmpty() && entries.isEmpty()) "+" else "+(L=$left,R=$right,E=$entries)") else "0"
}

/**
 * The mark of an incomplete node that is not a list: its children, and what it read so far: for a node of a named rule the lines read
 * ([read], reduced as in (R1) of Def marks: their only use is its rank), for a node whose symbol cannot reach a named rule the operators
 * ([ops]) and the foreign flag, which it hands to its parent; a node of any other rule keeps neither, since nothing uses them (C2-6).
 */
internal data class PrefMarkIncomplete(
    val ops: Set<RuntimeRule>,
    val children: List<PrefChild>,
    val foreign: Boolean = false,
    val read: Set<Int> = emptySet()
) {
    override fun toString(): String = "PI(${children.joinToString(" ")}${if (ops.isEmpty()) "" else ",O=${ops.map { it.tag }}"}${if (read.isEmpty()) "" else ",R=$read"})"
}

/** what an incomplete list node keeps of one of its non-empty children: item or separator, and its sets with places set */
internal data class PrefListChild(val separator: Boolean, val left: Set<PrefElem>, val right: Set<PrefElem>)

/**
 * The mark of an incomplete list node (Def marks): what it read (as for [PrefMarkIncomplete]), its first non-empty child, its last one when it has two or more
 * (null: fewer), and the unions of the left and right sets of the non-empty items in between. The pending entries of its children are
 * decided when they are attached, since the chain of a child always stops at a list.
 */
internal data class PrefMarkList(
    val ops: Set<RuntimeRule>,
    val first: PrefListChild?,
    val last: PrefListChild?,
    val middleLeft: Set<PrefElem>,
    val middleRight: Set<PrefElem>,
    val foreign: Boolean = false,
    val read: Set<Int> = emptySet()
) {
    companion object {
        val EMPTY = PrefMarkList(emptySet(), null, null, emptySet(), emptySet())
    }

    override fun toString(): String = "PL(first=$first,last=$last,midL=$middleLeft,midR=$middleRight${if (ops.isEmpty()) "" else ",O=${ops.map { it.tag }}"}${if (read.isEmpty()) "" else ",R=$read"})"
}
