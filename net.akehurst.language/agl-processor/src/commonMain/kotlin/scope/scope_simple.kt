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

package net.akehurst.language.scope.asm

import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.scope.api.ItemInScope
import net.akehurst.language.scope.api.Scope
import net.akehurst.language.scope.api.SCOPE_FOR_TYPE_UNKNOWN

class ScopeSimple(
    val parent: ScopeSimple?,
    val scopeIdentityInParent: String,
    forTypeName: QualifiedName
) : Scope {

    override var forTypeName: QualifiedName = forTypeName
        private set

    companion object {
        const val ROOT_ID = ""
    }

    override val scopeIdentity: String by lazy {
        when {
            null == parent -> "/$scopeIdentityInParent"
            "/" == parent.scopeIdentity -> "/$scopeIdentityInParent"
            else -> "${parent.scopeIdentity}/$scopeIdentityInParent"
        }
    }

    override val scopePath: List<String> by lazy {
        if (null == parent) emptyList() else parent.scopePath + scopeIdentityInParent
    }

    private val _childScopes = mutableMapOf<String, ScopeSimple>()

    // referableName -> (typeName, (location,item))
    private val _items: MutableMap<String, MutableMap<QualifiedName, Pair<Any?, Any>>> = mutableMapOf()

    override val rootScope: ScopeSimple by lazy {
        var s = this
        while (null != s.parent) s = s.parent
        s
    }

    // accessor needed for serialisation which assumes mutableMap for deserialisation
    override val childScopes: Map<String, ScopeSimple> = _childScopes

    override var ownerItem: Any? = null

    // accessor needed for serialisation which assumes mutableMap for deserialisation
    /**
     * referableName -> typeName -> item
     */
    override val items: Map<String, Map<QualifiedName, Pair<Any?, Any>>> get() = _items

    override val isEmpty: Boolean get() = items.isEmpty() && childScopes.isEmpty()

    override fun clear() {
        _childScopes.clear()
        _items.clear()
    }

    override fun contains(referableName: String, conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): Boolean =
        this.items[referableName]?.entries?.any { conformsToFunc.invoke(it.key) } ?: false

    override fun getChildScopeOrNull(childScopeIdentityInThis: String): Scope? {
        return this._childScopes[childScopeIdentityInThis]
    }

    override fun createOrGetChildScope(childScopeIdentityInThis: String, forTypeName: QualifiedName): ScopeSimple {
        var child = this._childScopes[childScopeIdentityInThis]
        if (null == child) {
            child = ScopeSimple(this, childScopeIdentityInThis, forTypeName)
            this._childScopes[childScopeIdentityInThis] = child
        } else if (SCOPE_FOR_TYPE_UNKNOWN == child.forTypeName && SCOPE_FOR_TYPE_UNKNOWN != forTypeName) {
            child.forTypeName = forTypeName
        }
        return child
    }

    override fun addToScope(referableName: String, qualifiedTypeName: QualifiedName, location:Any?, itemInScope: Any, replaceIfAlreadyExists:Boolean): Boolean {
        val map = this._items[referableName]
        return when (map) {
            null -> {
                val m = mutableMapOf(qualifiedTypeName to Pair(location,itemInScope))
                this._items[referableName] = m
                true
            }

            else -> when {
                replaceIfAlreadyExists.not() && map.containsKey(qualifiedTypeName) -> false
                else -> {
                    map[qualifiedTypeName] = Pair(location, itemInScope)
                    true
                }
            }
        }
    }

    /** will overwrite existing items with other if qualifiedTypeName is the same */
    override fun merge(other: Scope) {
        if (null == this.ownerItem) this.ownerItem = other.ownerItem
        other.childScopes.forEach { (k,v) ->
            val newScope = createOrGetChildScope(k,v.forTypeName)
            newScope.merge(v)
        }
        other.items.forEach { (k,v) ->
            val map = this._items[k]
            if (null == map) {
                this._items[k] = v.toMutableMap()
            } else {
                map.putAll(v) //TODO: this overwrites ? is that correct
            }
        }
    }

    override fun removeItemsWithLocation(location: Any) {
        _items.forEach { (k,v) ->
            val toGo = v.filter { it.value.first == location }
            toGo.forEach { v.remove(it.key) }
        }
    }

   override fun removeItemsIf(func:(item:ItemInScope) -> Boolean) {
        _items.forEach { (referableName, map) ->
            val toGo = map.filter { (typeName, p) -> func.invoke(ItemInScope(referableName, typeName, p.first, p.second)) }
            toGo.forEach { map.remove(it.key) }
        }
    }

    override fun findOwnedItemList(name: String, conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope> =
        this.items[name]?.filter { (typeName, _) -> conformsToFunc.invoke(typeName) }?.map { (typeName, p) -> ItemInScope(name, typeName, p.first, p.second) } ?: emptyList()

    override fun findOwnedItemList(conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope> =
        items.entries.flatMap { (referableName, map) ->
            map.entries.filter { (typeName, _) ->
                conformsToFunc.invoke(typeName)
            }.map { (typeName, p) -> ItemInScope(referableName, typeName, p.first, p.second) }
        }

    override fun findVisibleItemList(name: String, conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope> =
        items[name]?.filter { (typeName, _) ->
            conformsToFunc.invoke(typeName)
        }?.map { (typeName, p) -> ItemInScope(name, typeName, p.first, p.second) }
            ?: this.parent?.findVisibleItemList(name, conformsToFunc)
            ?: emptyList()

    override fun findItemListByQualifiedName(qualifiedName: List<String>): List<ItemInScope> = when (qualifiedName.size) {
        0 -> emptyList()
        1 -> this.findOwnedItemList(qualifiedName.first())
        else -> {
            val child = childScopes[qualifiedName.first()]
            child?.findItemListByQualifiedName(qualifiedName.drop(1)) ?: emptyList()
        }
    }

    override fun findItemListByQualifiedName(qualifiedName: List<String>, conformsToFunc: (itemTypeName: QualifiedName) -> Boolean): List<ItemInScope> =
        when (qualifiedName.size) {
            0 -> emptyList()
            1 -> this.findVisibleItemList(qualifiedName.first(), conformsToFunc)
            else -> {
                val child = childScopes[qualifiedName.first()]
                child?.findItemListByQualifiedName(qualifiedName.drop(1), conformsToFunc) ?: emptyList()
            }
        }

    override fun asString(indent: Indent): String {
        val scopeIndent = indent.inc
        val content = items.entries.joinToString(separator = "\n") { me ->
            val itemName = me.key
            val itemTypeMap = me.value
            val itemTypeIndent = scopeIndent.inc
            val itemContent = itemTypeMap.entries.joinToString(separator = "\n") {
                val item = it.value
                val itemType = it.key
                val scope = when {
                    this.childScopes.containsKey(itemName) -> {
                        val chScope = this.childScopes[itemName]
                        " ${chScope?.asString(itemTypeIndent)}"
                    }

                    else -> ""
                }
                "$itemTypeIndent'${itemName}': $itemType -> $item$scope"
            }

            "${scopeIndent}item '$itemName' {\n$itemContent\n$scopeIndent}"
        }
        val childScopes = this.childScopes.entries.joinToString(separator = "\n") { (k,v) ->
            val cs = v.asString(scopeIndent)
            "${scopeIndent}scope '$k' $cs"
        }
        return when {
            items.isEmpty() && childScopes.isEmpty() -> "{ }"
            items.isEmpty() -> "{\n$childScopes\n$indent}"
            childScopes.isEmpty() -> "{\n$content\n$indent}"
            else -> "{\n$content\n$childScopes\n$indent}"
        }
    }

    override fun hashCode(): Int = arrayOf(parent, scopeIdentityInParent, scopeIdentity).contentHashCode()

    override fun equals(other: Any?): Boolean = when {
        other !is ScopeSimple -> false
        parent != other.parent -> false
        scopeIdentityInParent != other.scopeIdentityInParent -> false
        scopeIdentity != other.scopeIdentity -> false
        else -> true
    }

    override fun toString(): String { return scopeIdentity }

}
