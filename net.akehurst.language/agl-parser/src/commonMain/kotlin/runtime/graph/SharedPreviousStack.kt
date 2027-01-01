/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.runtime.graph

import net.akehurst.kotlinx.collections.BinaryHeap

/**
 * One part of a shared previous set: the nodes (all with the same context: parser state [state], and the state [recorded]
 * that a node in a recording state of a filter records) that are previous nodes of every node of the rule instance [key]
 * (formal proof, Def sharedprev: the set Π(A,o,h,λ,c) is split by the context c of its members, F1).
 * Members are only ever added, never removed, while a parse runs (Lemma sharedprev).
 */
class PrevClass<E>(
    val key: Any,
    val state: Any,
    val recorded: Any? = null
) {
    // a class usually has few members: they are searched linearly until there are more than a few
    private var _memberSet: HashSet<E>? = null
    val members = ArrayList<E>(2)

    // the nodes that have this class as (part of) their previous set, made when first written
    private var _referencedBy: LinkedHashSet<E>? = null
    internal val referencedBy: Collection<E> get() = _referencedBy ?: emptySet()

    internal fun addReferencedBy(node: E) {
        (_referencedBy ?: LinkedHashSet<E>().also { _referencedBy = it }).add(node)
    }

    internal fun retainReferencedBy(keep: (E) -> Boolean) {
        _referencedBy?.retainAll(keep)
    }

    // the number of the last sweep that kept this class (SharedPreviousStack.sweep)
    internal var mark = 0

    internal fun add(member: E): Boolean {
        val set = _memberSet
        return when {
            null != set -> if (set.add(member)) {
                members.add(member); true
            } else false

            members.contains(member) -> false
            else -> {
                members.add(member)
                if (members.size > 8) _memberSet = HashSet(members)
                true
            }
        }
    }

    operator fun contains(member: E): Boolean = _memberSet?.contains(member) ?: members.contains(member)

    override fun toString(): String = "PrevClass{$key, $state, ${members.size} members}"
}

/**
 * The graph-structured stack with shared previous sets (formal proof §sec:cubic, Def sharedprev, Lemma sharedprev, Thm cubic).
 *
 * The previous set of a node is a set of [PrevClass]es (union semantics):
 *  - WIDTH (and EMBED) from an incomplete head μ to a leaf ℓ: μ is added to the class (ℓ, context of μ), ℓ refers to it;
 *  - HEIGHT from a complete node ν over its previous μ to a new node ν': μ is added to the class
 *    ((state of ν', start of ν', runtime lookahead of ν'), context of μ) and ν' refers to it (and to no other class);
 *  - the context of μ is its state, and the state it records if that is a recording state of a filter (C1, F1);
 *  - GRAFT from a complete node ν over its previous μ, taken for the class c of μ: the new node refers to c (nothing is copied).
 *
 * Nothing is ever removed from a class or from the previous set of a node. A node is grown (taken from the heap)
 * with the work that is new for it ([takePendingStates] for an incomplete node, [takePendingPairs] for a complete node):
 *  - a node that gets a new class: an incomplete node must read the transitions of the class's state (if new for it),
 *    a complete node must grow over every member of the class;
 *  - a class that gets a new member μ: every complete node that refers to the class must grow over μ;
 *  - a node μ that gets a new class d: every complete node that has μ as a previous must grow over (μ, d).
 * Each (previous, class) pair of a complete node, and each previous state of an incomplete node, is grown once.
 *
 * keepRegrowHeads: a node that is made a head again after it was grown is kept until [startGrowing] is called for it,
 *   even if a drop happens first (see [GraphStructuredStack]).
 */
class SharedPreviousStack<E>(
    val _growingHeadHeap: BinaryHeap<E, E>,
    val stateOf: (E) -> Any,
    // the state a node in a recording state of a filter records (formal definition C1), else null: part of the context of a member
    val recordedOf: (E) -> Any?,
    val isComplete: (E) -> Boolean,
    val endOf: (E) -> Int,
    val keepRegrowHeads: Boolean = false
) {


    // The collections are made only when first written: most nodes need only some of them (an incomplete node never has pairs,
    // a complete node never has states, most nodes are never watched), and a node info is made for every node of the parse.
    private class NodeInfo<E> {
        val classes = ArrayList<PrevClass<E>>(2)
        private var _classSet: HashSet<PrevClass<E>>? = null

        // incomplete node: states of previous classes not yet grown over / already grown over
        private var _pendingStates: LinkedHashSet<Any>? = null
        private var _doneStates: HashSet<Any>? = null

        // complete node: (previous, class of previous) pairs not yet grown over / already grown over; null class = previous has no previous
        private var _pendingPairs: LinkedHashSet<Pair<E, PrevClass<E>?>>? = null
        private var _donePairs: HashSet<Pair<E, PrevClass<E>?>>? = null

        // complete nodes that have this node as a previous (to grow over a class this node gets later)
        private var _watchers: LinkedHashSet<E>? = null

        var hasBeenGrown = false

        // the number of the last sweep that kept this node
        var mark = 0

        /** adds [c] to the classes of this node, false if it is one already */
        fun addClass(c: PrevClass<E>): Boolean {
            val set = _classSet
            return when {
                null != set -> if (set.add(c)) {
                    classes.add(c); true
                } else false

                classes.contains(c) -> false
                else -> {
                    classes.add(c)
                    // a linear search is quicker than hashing for a few classes
                    if (classes.size > 8) _classSet = HashSet(classes)
                    true
                }
            }
        }

        val watchers: Collection<E> get() = _watchers ?: emptySet()
        fun addWatcher(w: E) {
            (_watchers ?: LinkedHashSet<E>().also { _watchers = it }).add(w)
        }

        fun retainWatchers(keep: (E) -> Boolean) {
            _watchers?.retainAll(keep)
        }

        /** adds [s] to the pending states unless it was grown over already; true if it was added */
        fun addPendingState(s: Any): Boolean = when {
            true == _doneStates?.contains(s) -> false
            else -> (_pendingStates ?: LinkedHashSet<Any>().also { _pendingStates = it }).add(s)
        }

        fun takePendingStates(): List<Any> {
            val p = _pendingStates ?: return emptyList()
            val r = p.toList()
            p.clear()
            (_doneStates ?: HashSet<Any>().also { _doneStates = it }).addAll(r)
            return r
        }

        /** adds [p] to the pending pairs unless it was grown over already; true if it was added */
        fun addPendingPair(p: Pair<E, PrevClass<E>?>): Boolean = when {
            true == _donePairs?.contains(p) -> false
            else -> (_pendingPairs ?: LinkedHashSet<Pair<E, PrevClass<E>?>>().also { _pendingPairs = it }).add(p)
        }

        fun takePendingPairs(): List<Pair<E, PrevClass<E>?>> {
            val p = _pendingPairs ?: return emptyList()
            val r = p.toList()
            p.clear()
            (_donePairs ?: HashSet<Pair<E, PrevClass<E>?>>().also { _donePairs = it }).addAll(r)
            return r
        }
    }

    private val _nodes = hashMapOf<E, NodeInfo<E>>()
    // classes by key, then by the state of their members (most keys have one class): no pair is made for a look-up
    private val _classes = hashMapOf<Any, Any>() // key -> PrevClass | ArrayList<PrevClass>

    // nodes made a head again because they got new work after they were grown, and not yet grown again (see GraphStructuredStack._toRegrow)
    private val _toRegrow = hashSetOf<E>()

    // the head being grown (between startGrowing and the next startGrowing)
    private var _growing: E? = null

    // the nodes in the heap: the heap can only search for a node by walking it
    private val _inHeap = hashSetOf<E>()

    private fun heapContains(node: E): Boolean = _inHeap.contains(node)

    private fun heapInsert(node: E) {
        if (_inHeap.add(node)) this._growingHeadHeap[node] = node
    }

    private fun heapRemove(node: E) {
        if (_inHeap.remove(node)) this._growingHeadHeap.remove(node)
    }

    val isEmpty: Boolean get() = _growingHeadHeap.isEmpty()
    val numberOfHeads get() = this._growingHeadHeap.size
    val hasNextHead: Boolean get() = this._growingHeadHeap.isNotEmpty()
    val peekFirstHead: E? get() = this._growingHeadHeap.peekRoot
    val heads get() = this._growingHeadHeap.toList()

    fun clear() {
        this._toRegrow.clear()
        this._growing = null
        this._inHeap.clear()
        this._nodes.clear()
        this._classes.clear()
        this._growingHeadHeap.clear()
    }

    fun contains(node: E): Boolean = _nodes.containsKey(node)

    private fun info(node: E): NodeInfo<E> = _nodes.getOrPut(node) { NodeInfo() }

    /**
     * [node] has work to do: make it a head if it is not one. A node that existed before (it was grown, or dropped before it was grown)
     * and is made a head again must be grown before it can be dropped (as GraphStructuredStack does when an existing node gets a new previous).
     */
    private fun makeHead(node: E, existed: Boolean) {
        if (heapContains(node).not()) {
            heapInsert(node)
            if (existed && keepRegrowHeads) this._toRegrow.add(node)
        } else if (node == this._growing) {
            // the node being grown got new work after its work was taken (takePendingStates/takePendingPairs):
            // it stays a head (is not dropped at the end of this growth) and is grown again
            if (keepRegrowHeads) this._toRegrow.add(node)
        }
    }

    /** the start node of a parse (no previous) */
    fun root(node: E): Boolean {
        val existed = _nodes.containsKey(node)
        val ni = info(node)
        if (isComplete(node)) {
            // a complete node with no previous (only the goal): grown once, with no previous
            val p = Pair(node, null as PrevClass<E>?)
            ni.addPendingPair(p)
        }
        makeHead(node, existed)
        return existed.not()
    }

    /** the class of [key] for members with the context ([stateOfMembers], [recordedOfMembers]) (Def sharedprev, F1) */
    @Suppress("UNCHECKED_CAST")
    fun classFor(key: Any, stateOfMembers: Any, recordedOfMembers: Any? = null): PrevClass<E> {
        fun same(c: PrevClass<*>) = c.state == stateOfMembers && c.recorded == recordedOfMembers
        return when (val v = _classes[key]) {
            null -> PrevClass<E>(key, stateOfMembers, recordedOfMembers).also { _classes[key] = it }
            is PrevClass<*> -> when {
                same(v) -> v as PrevClass<E>
                else -> PrevClass<E>(key, stateOfMembers, recordedOfMembers).also { _classes[key] = arrayListOf(v, it) }
            }

            else -> {
                val l = v as ArrayList<PrevClass<E>>
                l.firstOrNull { same(it) } ?: PrevClass<E>(key, stateOfMembers, recordedOfMembers).also { l.add(it) }
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun forEachClass(action: (PrevClass<E>) -> Unit) {
        for (v in _classes.values) when (v) {
            is PrevClass<*> -> action(v as PrevClass<E>)
            else -> for (c in v as List<PrevClass<E>>) action(c)
        }
    }

    // the number of the last sweep
    private var _sweepNumber = 0

    /**
     * WIDTH, EMBED, HEIGHT: [previous] becomes a previous of [next], in the class ([key], context of previous);
     * [next] refers only to that class, the set of its own previous (Def sharedprev, F1)
     */
    fun pushMember(previous: E, next: E, key: Any) {
        // previous has been grown (as GraphStructuredStack.push does, it is no longer a head unless it is still to be regrown)
        if (this._toRegrow.contains(previous).not()) heapRemove(previous)
        val c = classFor(key, stateOf(previous), recordedOf(previous))
        addMember(c, previous)
        addClass(next, c)
    }

    /** GRAFT: the class [cls] becomes (part of) the previous set of [next]; null: [next] has no previous (graft into the start node) */
    fun pushClass(cls: PrevClass<E>?, next: E) {
        when (cls) {
            null -> root(next)
            else -> {
                // as GraphStructuredStack.push does for the node below the new node: it is no longer a head unless it is still to be regrown.
                // All members of a class end at the same position (the start of its rule instance), so they can be heads only
                // when that is the end of next (a graft of zero length)
                if (cls.members.isNotEmpty() && endOf(cls.members[0]) == endOf(next)) {
                    for (m in cls.members) if (this._toRegrow.contains(m).not()) heapRemove(m)
                }
                addClass(next, cls)
            }
        }
    }

    /**
     * [node] stands for some of the members of a merged node (formal definition sec:merged) and has the class [c] of that node's
     * previous set. It is not made a head: the merged node has done its work, [node] only takes the steps of a leaf that is glued
     * for the other members (Def glued, P10).
     */
    fun addRestricted(node: E, c: PrevClass<E>) {
        val ni = info(node)
        ni.hasBeenGrown = true
        if (ni.addClass(c)) {
            c.addReferencedBy(node)
            for (w in ni.watchers) {
                if (notBeforeCurrentPosition(w).not()) continue
                val wi = _nodes[w]!!
                if (wi.addPendingPair(Pair(node, c as PrevClass<E>?))) makeHead(w, true)
            }
        }
    }

    /**
     * Late work (a member that joins a class, or a class that a previous gets, after the complete nodes over it were grown)
     * is not done by a complete node that ends before the current position, the end of the head being grown (Def sharedprev, G7):
     * all work stays at the current position. A node that ends later (a leaf) has not been grown yet and takes it when it is grown.
     */
    private fun notBeforeCurrentPosition(n: E): Boolean = _growing?.let { endOf(n) >= endOf(it) } ?: true

    private fun addMember(c: PrevClass<E>, member: E) {
        if (c.add(member)) {
            val mi = info(member)
            for (n in c.referencedBy) {
                if (isComplete(n) && notBeforeCurrentPosition(n)) {
                    val ni = _nodes[n]!!
                    mi.addWatcher(n)
                    if (addPairsFor(ni, member, mi)) makeHead(n, true)
                }
            }
        }
    }

    private fun addClass(node: E, c: PrevClass<E>) {
        val existed = _nodes[node]?.let { it.classes.isNotEmpty() || it.hasBeenGrown } ?: false
        val ni = info(node)
        val newNode = existed.not() && heapContains(node).not()
        if (ni.addClass(c)) {
            c.addReferencedBy(node)
            var work = false
            if (isComplete(node)) {
                for (m in c.members) {
                    val mi = info(m)
                    mi.addWatcher(node)
                    work = addPairsFor(ni, m, mi) || work
                }
            } else {
                work = ni.addPendingState(c.state) || work
            }
            // the classes of 'node' are a new class of the previous of the complete nodes that have 'node' as a previous
            for (w in ni.watchers) {
                if (notBeforeCurrentPosition(w).not()) continue
                val wi = _nodes[w]!!
                val p = Pair(node, c as PrevClass<E>?)
                if (wi.addPendingPair(p)) makeHead(w, true)
            }
            if (work || newNode) makeHead(node, existed)
        } else {
            // already a previous of node
            if (newNode) makeHead(node, existed)
        }
    }

    private fun addPairsFor(ni: NodeInfo<E>, member: E, mi: NodeInfo<E>): Boolean {
        var added = false
        if (mi.classes.isEmpty()) {
            val p = Pair(member, null as PrevClass<E>?)
            added = ni.addPendingPair(p) || added
        } else {
            for (d in mi.classes) {
                val p = Pair(member, d as PrevClass<E>?)
                added = ni.addPendingPair(p) || added
            }
        }
        return added
    }

    /**
     * [head] is about to be grown: returns the work that is new for it and marks it as done.
     * For an incomplete head: the previous states to read the transitions of.
     */
    fun takePendingStates(head: E): List<Any> {
        val ni = _nodes[head] ?: return emptyList()
        val r = ni.takePendingStates()
        ni.hasBeenGrown = true
        return r
    }

    /** For a complete head: the (previous, class of previous) pairs to grow over, grouped by previous in the order they were added. */
    fun takePendingPairs(head: E): List<Pair<E, PrevClass<E>?>> {
        val ni = _nodes[head] ?: return emptyList()
        val r = ni.takePendingPairs()
        ni.hasBeenGrown = true
        return r
    }

    /** [head] is about to be grown */
    fun startGrowing(head: E) {
        this._growing = head
        this._toRegrow.remove(head)
    }

    /** [head] is not grown (now) and is no longer a head; it keeps its previous sets */
    fun dropHead(head: E): Boolean {
        if (this._toRegrow.contains(head)) return false // still to be grown, see _toRegrow
        heapRemove(head)
        return true
    }

    fun extractRoot(): E {
        val r = this._growingHeadHeap.extractRoot()!!
        _inHeap.remove(r)
        return r
    }

    fun classesOf(node: E): List<PrevClass<E>> = _nodes[node]?.classes ?: emptyList()

    val numberOfNodes: Int get() = _nodes.size

    /**
     * Forgets the nodes and classes that can no longer be used (formal proof Def sharedprev; the classes stay append-only while they can be used).
     * Kept: [roots] (at least the heads), every class of a kept node, every member of a kept class, and every class whose members end where a kept
     * incomplete node ends (a HEIGHT over that node can still add a reference to it). Must only be called when no node ending before the end of
     * every head can be made again, i.e. between positions. [release] is called for every node that is forgotten.
     */
    fun sweep(isRoot: (E) -> Boolean, release: (E) -> Unit) {
        // kept nodes and classes are marked with this sweep's number, so no set of them is made
        val gen = ++_sweepNumber
        val incompleteEnds = hashSetOf<Int>()
        val classesByEnd = hashMapOf<Int, MutableList<PrevClass<E>>>()
        forEachClass { c -> if (c.members.isNotEmpty()) classesByEnd.getOrPut(endOf(c.members[0])) { mutableListOf() }.add(c) }
        val todoNodes = ArrayDeque<NodeInfo<E>>()
        val todoClasses = ArrayDeque<PrevClass<E>>()
        fun keepClass(c: PrevClass<E>) {
            if (c.mark != gen) {
                c.mark = gen
                todoClasses.add(c)
            }
        }
        fun keepNode(n: E) {
            val ni = _nodes[n] ?: return // a node without previous classes and work: nothing to keep
            if (ni.mark != gen) {
                ni.mark = gen
                todoNodes.add(ni)
                if (isComplete(n).not()) {
                    val e = endOf(n)
                    if (incompleteEnds.add(e)) classesByEnd[e]?.forEach { keepClass(it) }
                }
            }
        }
        for (r in _nodes.keys) if (isRoot(r)) keepNode(r)
        for (r in _growingHeadHeap.toList()) keepNode(r)
        while (todoNodes.isNotEmpty() || todoClasses.isNotEmpty()) {
            while (todoNodes.isNotEmpty()) {
                for (c in todoNodes.removeFirst().classes) keepClass(c)
            }
            while (todoClasses.isNotEmpty()) {
                for (m in todoClasses.removeFirst().members) keepNode(m)
            }
        }
        val itn = _nodes.entries.iterator()
        while (itn.hasNext()) {
            val e = itn.next()
            if (e.value.mark != gen) {
                val n = e.key // read before remove: on JS the entry is invalid after itn.remove()
                itn.remove()
                release(n)
            }
        }
        val isKept: (E) -> Boolean = { _nodes.containsKey(it) }
        @Suppress("UNCHECKED_CAST")
        val it = _classes.entries.iterator()
        while (it.hasNext()) {
            val e = it.next()
            when (val v = e.value) {
                is PrevClass<*> -> if ((v as PrevClass<E>).mark != gen) it.remove() else v.retainReferencedBy(isKept)
                else -> {
                    val l = v as ArrayList<PrevClass<E>>
                    l.removeAll { it.mark != gen }
                    for (c in l) c.retainReferencedBy(isKept)
                    when (l.size) {
                        0 -> it.remove()
                        1 -> e.setValue(l[0])
                        else -> Unit
                    }
                }
            }
        }
        for (ni in _nodes.values) ni.retainWatchers(isKept)
        _toRegrow.retainAll(isKept)
    }

    /** forgets every node and class (the parse is over: there are no heads), [release] is called for every node */
    fun releaseAll(release: (E) -> Unit) {
        for (n in _nodes.keys) release(n)
        clear()
    }

    /** every previous node of [node] (the members of its classes) */
    fun peekPrevious(node: E): Set<E> {
        val ni = _nodes[node] ?: return emptySet()
        return when (ni.classes.size) {
            0 -> emptySet()
            1 -> LinkedHashSet(ni.classes[0].members)
            else -> {
                val r = LinkedHashSet<E>()
                for (c in ni.classes) r.addAll(c.members)
                r
            }
        }
    }

    /** the previous nodes of every node reachable down from [head] (for the spines of failed parse reasons); null if [head] is not in the GSS */
    fun snapshotFor(head: E): Map<E, Set<E>>? {
        if (_nodes.containsKey(head).not()) return null
        val res = hashMapOf<E, Set<E>>()
        val todo = ArrayDeque<E>()
        todo.add(head)
        while (todo.isNotEmpty()) {
            val n = todo.removeFirst()
            if (res.containsKey(n)) continue
            val p = peekPrevious(n)
            res[n] = p
            for (x in p) if (res.containsKey(x).not()) todo.add(x)
        }
        return res
    }

    private fun prevOfToString(n: E, seen: MutableSet<E>): String {
        val prev = this.peekPrevious(n).toList()
        return when {
            prev.isEmpty() -> ""
            seen.add(n).not() -> " ..."
            1 == prev.size -> {
                val p = prev.first()
                " --> $p${this.prevOfToString(p, seen)}"
            }

            else -> {
                val p = prev.first()
                " -${prev.size}-> $p${this.prevOfToString(p, seen)}"
            }
        }
    }

    override fun toString(): String = when {
        heads.isEmpty() -> "<no heads>"
        else -> heads.joinToString(separator = "\n") { h -> "$h${this.prevOfToString(h, hashSetOf())}" }
    }
}
