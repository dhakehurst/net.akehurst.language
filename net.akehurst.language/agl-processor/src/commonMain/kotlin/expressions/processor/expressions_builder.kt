package net.akehurst.language.agl.expressions.processor

import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.api.FunctionDefinitionFloating
import net.akehurst.language.expressions.api.FunctionParameter
import net.akehurst.language.expressions.api.TypeReference
import net.akehurst.language.expressions.asm.FunctionDefinitionFloatingDefault
import net.akehurst.language.expressions.asm.FunctionParameterDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.asm.NamedTypeReferenceDefault
import net.akehurst.language.types.asm.StdLibDefault

@DslMarker
annotation class ExpressionsDslMarker

class CustomFunctionBuilder(
    name: String,
) {

    private var _name: SimpleName = SimpleName(name)
    private var _parameters = mutableListOf<FunctionParameter>()
    private var _returnTypeRef: TypeReference = NamedTypeReferenceDefault(StdLibDefault.NothingType.qualifiedTypeName, emptyList(), false)
    private var _bodyExpr: Expression  = RootExpressionDefault.NOTHING
    private var _execution: ((args: List<*>) -> Any?)? = null
    private var _executionSuspend: (suspend (args: List<*>) -> Any?)? = null

    /** a parameter of type [typeName], its type arguments (e.g. of a collection) given by [typeArguments] */
    fun parameter(name: String, typeName: String, nullable: Boolean = false, typeArguments: TypeReferenceArgumentBuilder.() -> Unit = {}) {
        val typeRef = typeReference(typeName, nullable, typeArguments)
        val defVal = null
        _parameters.add(FunctionParameterDefault(name, typeRef, defVal))
    }

    /** EP80 (David 24 Dec 2026): the return type, so that calls of the function are typed statically (else Nothing) */
    fun returnType(typeName: String, nullable: Boolean = false, typeArguments: TypeReferenceArgumentBuilder.() -> Unit = {}) {
        _returnTypeRef = typeReference(typeName, nullable, typeArguments)
    }

    fun execution(block: (args: List<*>) -> Any?) {
        _execution = block
    }

    fun executionSuspend(block: suspend (args: List<*>) -> Any?) {
        _executionSuspend = block
    }

    fun build() = FunctionDefinitionFloatingDefault(_name, _parameters, _returnTypeRef, _bodyExpr).also {
        it.execution = _execution
        it.executionSuspend = _executionSuspend
    }
}

private fun typeReference(typeName: String, nullable: Boolean, typeArguments: TypeReferenceArgumentBuilder.() -> Unit): TypeReference =
    NamedTypeReferenceDefault(typeName.asPossiblyQualifiedName, TypeReferenceArgumentBuilder().apply(typeArguments).build(), nullable)

@ExpressionsDslMarker
class TypeReferenceArgumentBuilder {
    private val _typeArguments = mutableListOf<TypeReference>()

    fun typeArgument(typeName: String, nullable: Boolean = false, typeArguments: TypeReferenceArgumentBuilder.() -> Unit = {}) {
        _typeArguments.add(typeReference(typeName, nullable, typeArguments))
    }

    fun build(): List<TypeReference> = _typeArguments
}
