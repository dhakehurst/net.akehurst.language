package net.akehurst.datastore.common

import net.akehurst.datastore.api.DatastoreObjectTyping
import net.akehurst.language.objectgraph.api.Mapped
import net.akehurst.language.objectgraph.api.ObjectMapping
import net.akehurst.language.types.api.TypeInstance
import net.akehurst.language.types.api.TypesDomain

/**
 * Types an object by asking [typing] for the qualified name of its type, looked up in [types].
 * Not handled if the typing does not decide it, or the name is not in [types]; then the next mapping is asked (e.g. reflection, by its class).
 */
class TypingMapping(
    private val types: TypesDomain,
    private val typing: DatastoreObjectTyping
) : ObjectMapping {
    override fun typeOf(obj: Any, ifNotFound: TypeInstance): Mapped<TypeInstance> =
        typing.qualifiedTypeNameOf(obj)?.let { types.findTypeByQualifiedNameOrNull(it)?.type() }
            ?.let { Mapped.Handled(it) }
            ?: Mapped.NotMine
}
