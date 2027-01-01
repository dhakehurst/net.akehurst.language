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

package net.akehurst.language.grammarTypemodel.builder

import net.akehurst.language.base.api.*
import net.akehurst.kotlinx.utils.Indent
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.grammarTypemodel.api.GrammarTypesNamespace
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypesDomainSimple
import net.akehurst.language.types.builder.*

fun TypeDomainBuilder.grammarTypeNamespace(
    namespaceQualifiedName: String,
    imports: List<String> = listOf(StdLibDefault.qualifiedName.value),
    resolveImports: Boolean = false,
    init: GrammarTypeNamespaceBuilder.() -> Unit
) {
    val b = GrammarTypeNamespaceBuilder(_domain, QualifiedName(namespaceQualifiedName), imports.map { Import(it) }.toMutableList(), resolveImports)
    b.init()
    val (ns, assocBuilders) = b.build()
    _domain.addNamespace(ns)
}

@Deprecated("does not allow namespaces",ReplaceWith("typeModel(...) { grammarTypeNamespace(...){...} }"))
fun grammarTypeModel(
    namespaceQualifiedName: String,
    modelName: String,
    imports: List<TypesNamespace> = listOf(StdLibDefault),
    init: GrammarTypeNamespaceBuilder.() -> Unit
): TypesDomain {
    val model = TypesDomainSimple(SimpleName(modelName))
    imports.forEach { model.addNamespace(it) }
    val b = GrammarTypeNamespaceBuilder(model, QualifiedName(namespaceQualifiedName), imports.map { Import(it.qualifiedName.value) }.toMutableList(), true)
    b.init()
    val (ns,assocBuilders) = b.build()
    model.addNamespace(ns)
    model.resolveImports()
    finaliseBuilderComposite(model)
    return model
}

@TypeModelDslMarker
class GrammarTypeNamespaceBuilder(
    typesDomain: TypesDomain,
    namespaceQualifiedName: QualifiedName,
    imports: MutableList<Import>,
    resolveImports:Boolean
)  : TypeNamespaceBuilder(namespaceQualifiedName,imports) {
    override val _namespace = GrammarTypesNamespaceSimple(namespaceQualifiedName, import =  imports).also {
        if(resolveImports) {
            it.resolveImports(typesDomain as Domain<Namespace<TypeDefinition>, TypeDefinition>)
        }
    }
    private val _grammarNamespace get() = _namespace as GrammarTypesNamespace
    private val _typeReferences = mutableListOf<TypeInstanceArgBuilder>()

    val StringType: PrimitiveType get() = StdLibDefault.String.resolvedDefinition as PrimitiveType

    fun stringTypeFor(grammarRuleName: String, isNullable: Boolean = false) {
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), if (isNullable) StdLibDefault.String.nullable() else StdLibDefault.String)
    }

    fun listTypeFor(grammarRuleName: String, elementType: TypeDefinition): TypeInstance {
        val t = StdLibDefault.List.type(listOf(elementType.type().asTypeArgument))
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), t)
        return t
    }

    fun listTypeOf(grammarRuleName: String, elementTypeName: String): TypeInstance {
        val elementType = _namespace.findOwnedDataTypeOrCreate(SimpleName(elementTypeName))!!
        return listTypeFor(grammarRuleName, elementType)
    }

    fun listSeparatedTypeFor(grammarRuleName: String, itemType: TypeInstance, separatorType: TypeInstance) {
        // ListSeparated<E, I, S>, E the join of the item and separator types
        val t = StdLibDefault.ListSeparated.type(listOf(itemType.join(separatorType).asTypeArgument, itemType.asTypeArgument, separatorType.asTypeArgument))
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), t)
    }

    fun listSeparatedTypeFor(grammarRuleName: String, itemType: TypeDefinition, separatorType: TypeDefinition) =
        listSeparatedTypeFor(grammarRuleName, itemType.type(), separatorType.type())

    fun listSeparatedTypeOf(grammarRuleName: String, itemTypeName: String, separatorType: TypeDefinition) {
        val itemType = _namespace.findOwnedDataTypeOrCreate(SimpleName(itemTypeName))!!
        listSeparatedTypeFor(grammarRuleName, itemType, separatorType)
    }

    fun listSeparatedTypeOf(grammarRuleName: String, itemTypeName: String, separatorTypeName: String) {
        val itemType = _namespace.findOwnedDataTypeOrCreate(SimpleName(itemTypeName))!!
        val separatorType = _namespace.findOwnedDataTypeOrCreate(SimpleName(separatorTypeName))!!
        listSeparatedTypeFor(grammarRuleName, itemType, separatorType)
    }

    /** the type of [grammarRuleName] is [typeName] with the type arguments given by [init], e.g. typeFor("as", "List") { ref("String") } for 'List<String>' */
    fun typeFor(grammarRuleName: String, typeName: String, isNullable: Boolean = false, init: TypeInstanceArgBuilder.() -> Unit = {}): TypeInstance {
        val tb = TypeInstanceArgBuilder(null, _namespace, typeName.asPossiblyQualifiedName, isNullable, _typeReferences)
        tb.init()
        val t = tb.build()
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), t)
        return t
    }

    /** the type of [grammarRuleName] is the tuple type given by [init] (e.g. a choice whose alternatives all give the same tuple type) */
    fun tupleTypeFor(grammarRuleName: String, isNullable: Boolean = false, init: TypeInstanceArgNamedBuilder.() -> Unit): TypeInstance {
        val b = TypeInstanceArgNamedBuilder(null, _namespace, StdLibDefault.TupleType, isNullable, _typeReferences)
        b.init()
        val t = b.build()
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), t)
        return t
    }

    fun interfaceFor(grammarRuleName: String, typeName: String, init: InterfaceTypeBuilder.() -> Unit = {}) {
        val tp = super.interface_(typeName, null,init)
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), tp.type())
    }

    fun dataFor(grammarRuleName: String, typeName: String, init: DataTypeBuilder.() -> Unit = {}): DataType {
        val tp = super.data(typeName,null,init)
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), tp.type())
        return tp
    }

    fun unionFor(grammarRuleName: String, typeName: String, init: SubtypeListBuilder.() -> Unit): UnionType {
        val t = super.union(typeName, init)
        _grammarNamespace.setTypeForGrammarRule(GrammarRuleName(grammarRuleName), t.type())
        return t
    }

}