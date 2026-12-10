package net.akehurst.language.expressions.processor

import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.expressions.asm.PropertyCallDefault
import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.groupedByPrecedence
import net.akehurst.language.expressions.asm.PrefixExpressionDefault
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdFunctionLib
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentNamedSimple

/**
 * [strict] (strong typing, EP20): a property or method that the static type does not have is an error
 * (for a union type, a property every alternative has; the supertype of a grammar choice declares the properties all alternatives share, EP22);
 * navigation on '\$nothing' gives '\$nothing' without an error (EP7).
 * [specialValueTypes]: the static types of special values (e.g. '\$container' in the references DSL).
 */
/** EP45 (David 2026-12-08): 's.toEnum<E>()' converts a String to the literal of enum type E */
const val METHOD_TO_ENUM = "toEnum"

/** std Collection aggregates, their result types follow the type of the lambda (see ExpressionTypeResolver.typeOfAggregate) */
const val METHOD_GROUP_BY = "groupBy"
const val METHOD_COUNT = "count"
const val METHOD_SUM = "sum"
const val METHOD_AVERAGE = "average"
const val METHOD_MIN = "min"
const val METHOD_MAX = "max"
const val METHOD_SORTED_BY = "sortedBy"
const val METHOD_SORTED_BY_DESCENDING = "sortedByDescending"
val AGGREGATE_METHODS = setOf(METHOD_GROUP_BY, METHOD_COUNT, METHOD_SUM, METHOD_AVERAGE, METHOD_MIN, METHOD_MAX, METHOD_SORTED_BY, METHOD_SORTED_BY_DESCENDING)

class ExpressionTypeResolver(
    val typesDomain: TypesDomain,
    val contextNamespace: TypesNamespace,
    val issues: IssueHolder,
    val strict: Boolean = false,
    val specialValueTypes: Map<String, TypeInstance> = emptyMap(),
    /**
     * EP44: the property assignments of 'T() { p := e }' are checked against the properties of T.
     * false where the assignments are checked otherwise, e.g. asm-transform rules (whose '#create-missing-types' creates the properties)
     */
    val checkCreatedObjectProperties: Boolean = true,
    /**
     * EP49: finds the type named in 'T()', 'as T', 'is T' and type arguments, where the user of the resolver has its own lookup
     * (e.g. an asm-transform rule set, see findAsmTransformTypeOrNull); null for the lookup in [typesDomain] / [contextNamespace]
     */
    val typeLookup: ((PossiblyQualifiedName) -> TypeDefinition?)? = null,
    /** where an unknown enum literal ('Kind.unknown') is reported, if not in [issues] (e.g. a user that discards the other typing issues) */
    val enumLiteralIssues: IssueHolder? = null
) {

    /**
     * more precise static types of some root names than the property of 'self' gives, set by the user of the resolver
     * (EP45: in an asm-transform rule, 'children' typed from the grammar rule)
     */
    var rootTypes: Map<String, TypeInstance> = emptyMap()

    /**
     * the static type of 'name[i]' for an integer literal 'i', by root name, null if not known
     * (EP45: in an asm-transform rule, 'child[i]' has the type of item i of the grammar rule)
     */
    var indexedRootTypes: Map<String, (Int) -> TypeInstance?> = emptyMap()

    /** types of the variables of the enclosing statement blocks, innermost last */
    private val _variables = mutableListOf<Map<String, TypeInstance>>()

    private fun variableTypeOrNull(name: String): TypeInstance? = _variables.asReversed().firstNotNullOfOrNull { it[name] }

    /** the location given for issues found while typing the current expression (issue #20); expressions have no location of their own */
    private var _location: InputLocation? = null

    /**
     * The type of [expression] evaluated on [self].
     * Issues found get [location], the location (in the definition) of the item the expression is part of, if given.
     */
    fun typeFor(expression: Expression, self: TypeInstance, location: InputLocation? = null): TypeInstance {
        val prev = _location
        _location = location
        try {
            return expression.typeOfExpressionFor(self)
        } finally {
            _location = prev
        }
    }

    fun typeOfExpressionStr(expression: String, self: TypeDefinition): TypeInstance {
        val result = Agl.registry.agl.expressions.processor!!.process(expression)
        check(result.allIssues.errors.isEmpty()) { result.allIssues.toString() }
        val asm = result.asm!!
        return asm.typeOfExpressionFor(self.type())
    }

    fun Expression.typeOfExpressionFor(self: TypeInstance): TypeInstance = when (this) {
        is RootExpression -> this.typeOfRootExpressionFor(self)
        is LiteralExpression -> this.typeOfLiteralExpressionFor(self)
        is CreateObjectExpression -> this.typeOfCreateObjectExpressionFor(self)
        is CreateTupleExpression -> this.typeOfCreateTupleExpressionFor(self)
        is OnExpression -> this.typeOfOnExpressionFor(self)
        is NavigationExpression -> this.typeOfNavigationExpressionFor(self)
        is LambdaExpression -> this.typeOfLambdaExpressionFor(self)
        is WithExpression -> this.typeOfWithExpressionFor(self)
        is WhenExpression -> this.typeOfWhenExpressionFor(self)
        is TernaryConditionExpression -> this.typeOfTernaryConditionFor(self)
        is InfixExpression -> this.typeOfInfixExpressionFor(self)
        is PrefixExpression -> this.typeOfPrefixExpressionFor(self)
        is CastExpression -> this.typeOfCastExpressionFor(self)
        is TypeTestExpression -> {
            if (strict) this.expression.typeOfExpressionFor(self) // for its issues
            StdLibDefault.Boolean
        }
        is StatementBlockExpression -> this.typeOfStatementBlockExpressionFor(self)
        is GroupExpression -> this.typeOfGroupExpressionFor(self)
        is FunctionCall -> this.typeOfFunctionCallFor(self)
        else -> error("Subtype of Expression not handled in 'typeOfExpressionFor' : '${this::class.simpleName}'")

    }

    fun LiteralExpression.typeOfLiteralExpressionFor(self: TypeInstance): TypeInstance =
        typesDomain.findByQualifiedNameOrNull(this.qualifiedTypeName)?.type() ?: StdLibDefault.NothingType

    fun RootExpression.typeOfRootExpressionFor(self: TypeInstance): TypeInstance = when {
        this.asReference -> asReferenceType(self, this.name, this.typeOfRootExpressionValueFor(self))
        else -> this.typeOfRootExpressionValueFor(self)
    }

    private fun RootExpression.typeOfRootExpressionValueFor(self: TypeInstance): TypeInstance = when {
        null == variableTypeOrNull(this.name) && rootTypes.containsKey(this.name) -> rootTypes[this.name]!!
        this.isNothing -> StdLibDefault.NothingType
        this.isSelf -> self
        null != variableTypeOrNull(this.name) -> variableTypeOrNull(this.name)!!
        specialValueTypes.containsKey(this.name) -> specialValueTypes[this.name]!!
        strict -> propertyTypeOrNull(self, this.name) ?: unknownProperty(self, this.name)
        else -> {
            when (self.resolvedDefinition) {
                is StructuredType -> {
                    self.allResolvedProperty[PropertyName(this.name)]?.typeInstance ?: run {
                        issues.error(_location, "Type '${self.typeName.value}' has no property '${this.name}'")
                        StdLibDefault.NothingType
                    }
                }

                else -> {
                    issues.error(_location, "Type '${self.typeName.value}' is not a structured type (data or interface), so it has no property '${this.name}'")
                    StdLibDefault.NothingType
                }
            }
        }
    }

    /**
     * Enum literal 'Kind.literal' or 'a.b.Kind.literal' (David 2026-12-10, from EP45): the start of [nav] if it names an enum type
     * followed by one of its literals; null if it does not.
     * A variable or a property of 'self' with the root name wins over a type (as in Kotlin).
     * Gives the enum type and the number of parts used (the type name parts after the root, plus the literal);
     * an unknown literal of an enum type is an ERROR (the type is then Nothing).
     */
    fun enumLiteralStartOrNull(nav: NavigationExpression, self: TypeInstance?, isVariable: (String) -> Boolean, lookup: (PossiblyQualifiedName) -> TypeDefinition?): Pair<TypeInstance, Int>? {
        val st = nav.start as? RootExpression ?: return null
        if (st.asReference || st.isNothing || st.isSelf || st.name.startsWith("$")) return null
        if (isVariable(st.name)) return null
        if (null != self && self.resolvedDefinitionOrNull is StructuredType && self.allResolvedProperty.containsKey(PropertyName(st.name))) return null
        val names = mutableListOf(st.name)
        for ((i, p) in nav.parts.withIndex()) {
            if (p !is PropertyCall || p.asReference || p.propertyName.startsWith("$")) return null
            val td = lookup(names.joinToString(".").asPossiblyQualifiedName)
            if (td is EnumType) {
                return when {
                    p.propertyName in td.literals -> Pair(td.type(), i + 1)
                    else -> {
                        (enumLiteralIssues ?: issues).error(_location, "Enum type '${td.qualifiedName.value}' has no literal '${p.propertyName}'")
                        Pair(StdLibDefault.NothingType, i + 1)
                    }
                }
            }
            names.add(p.propertyName)
        }
        return null
    }

    private fun lookupTypeDefinitionOrNull(name: PossiblyQualifiedName): TypeDefinition? =
        typeLookup?.invoke(name) ?: contextNamespace.createTypeInstance(null, name, emptyList(), false).resolvedDefinitionOrNull

    fun NavigationExpression.typeOfNavigationExpressionFor(self: TypeInstance): TypeInstance {
        val st = this.start
        // 'Kind.literal'
        enumLiteralStartOrNull(this, self, { n -> null != variableTypeOrNull(n) || rootTypes.containsKey(n) || indexedRootTypes.containsKey(n) }, ::lookupTypeDefinitionOrNull)?.let { (t, used) ->
            return this.parts.drop(used).fold(t) { acc, p -> p.typeOfNavigationPartFor(acc) }
        }
        if (st is RootExpression && null == variableTypeOrNull(st.name)) {
            val first = this.parts.firstOrNull()
            val indexed = indexedRootTypes[st.name]
            val index = ((first as? IndexOperation)?.indices?.singleOrNull() as? LiteralExpression)?.value as? Long
            val t = if (null != indexed && null != index) indexed(index.toInt()) else null
            if (null != t) return this.parts.drop(1).fold(t) { acc, p -> p.typeOfNavigationPartFor(acc) }
        }
        val start = when (st) {
            is RootExpression -> when {
                null == variableTypeOrNull(st.name) && rootTypes.containsKey(st.name) -> rootTypes[st.name]
                st.isNothing -> StdLibDefault.NothingType
                st.isSelf -> self
                strict -> st.typeOfRootExpressionFor(self)
                // not strict: a variable (e.g. a lambda parameter) before a property of self
                null != variableTypeOrNull(st.name) -> variableTypeOrNull(st.name)
                else -> {
                    self.allResolvedProperty[PropertyName(st.name)]?.typeInstance
                }
            }

            // e.g. a literal, '(when { ... }).p', 'List(...).size', 'T() { ... }.p'
            else -> st.typeOfExpressionFor(self)
        }
        val r = this.parts.fold(start) { acc, it ->
            when (acc) {
                null -> StdLibDefault.NothingType
                else -> it.typeOfNavigationPartFor(acc)
            }
        }
        return r ?: StdLibDefault.NothingType
    }

    fun NavigationPart.typeOfNavigationPartFor(self: TypeInstance): TypeInstance = when (this) {
        is PropertyCall -> this.typeOfPropertyCallFor(self)
        is MethodCall -> this.typeOfMethodCallFor(self)
        is IndexOperation -> this.typeOfIndexOperationFor(self)
        else -> error("subtype of NavigationPart not handled")

    }

    fun lastPropertyDeclarationFor(expr: NavigationExpression, self: TypeInstance): PropertyDeclaration? {
        val st = expr.start
        var pd: PropertyDeclaration? = when (st) {
            is LiteralExpression -> null
            is RootExpression -> when {
                st.isNothing -> null
                st.isSelf -> null
                else -> {
                    self.allResolvedProperty[PropertyName(st.name)]
                }
            }

            // the start is not a property (e.g. '(when { ... }).p'): no declaration
            else -> null
        }
        var acc = pd?.typeInstance
        expr.parts.forEach {
            when (it) {
                is PropertyCall -> {
                    pd = acc?.let { ti -> resolvedOrIssue(ti) }?.allResolvedProperty?.get(PropertyName(it.propertyName))
                    acc = pd?.typeInstance
                }
                // an index into a collection (e.g. 'a.b[0].c'): the element type, the last property stays the collection property
                is IndexOperation -> acc = acc?.typeArguments?.firstOrNull()?.type
                else -> {
                    //everything else must be property calls or index operations
                    pd = null
                    acc = null
                }
            }
        }
        return pd
    }

    /** the type, or null with an error issue if it does not resolve (e.g. a missing import) */
    private fun resolvedOrIssue(ti: TypeInstance): TypeInstance? = when (ti.resolvedDefinitionOrNull) {
        null -> {
            issues.error(_location, "Cannot resolve type '${ti.typeName.value}' in namespace '${ti.namespace.qualifiedName.value}', is an import needed?")
            null
        }

        else -> ti
    }

    fun PropertyCall.typeOfPropertyCallFor(self: TypeInstance?): TypeInstance = when {
        this.asReference && null != self -> asReferenceType(self, this.propertyName, this.typeOfPropertyCallValueFor(self))
        else -> this.typeOfPropertyCallValueFor(self)
    }

    /**
     * '&p' / 'a.&p' on a property declared 'ref': std Reference<T> (a List of them for a collection property), T the declared (element) type.
     * On a property not declared 'ref': an error, the type is Nothing (EP35, David 2026-12-05).
     * Otherwise (no such property, already reported) the type of the value of p.
     */
    private fun asReferenceType(self: TypeInstance, name: String, valueType: TypeInstance): TypeInstance {
        val pd = self.allResolvedProperty[PropertyName(name)]
        return when {
            null == pd -> valueType
            pd.isReference.not() -> {
                issues.error(_location, "'&$name': property '$name' of '${self.typeName.value}' is not declared 'ref', '&' gives the reference of a 'ref' property")
                StdLibDefault.NothingType
            }
            valueType.resolvedDefinitionOrNull is CollectionType -> {
                val el = valueType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                StdLibDefault.List.type(listOf(StdLibDefault.Reference.type(listOf(el.asTypeArgument)).asTypeArgument))
            }

            else -> StdLibDefault.Reference.type(listOf(valueType.asTypeArgument))
        }
    }

    private fun PropertyCall.typeOfPropertyCallValueFor(self: TypeInstance?): TypeInstance = when {
        // the special property '.\$type' of every value
        PropertyCallDefault.TYPE == this.propertyName && null != self -> StdLibDefault.Type.type()
        strict && specialValueTypes.containsKey(this.propertyName) -> specialValueTypes[this.propertyName]!!
        strict && null != self -> propertyTypeOrNull(self, this.propertyName) ?: unknownProperty(self, this.propertyName)
        else -> self?.allResolvedProperty?.get(PropertyName(this.propertyName))?.typeInstance ?: StdLibDefault.NothingType
    }

    fun MethodCall.typeOfMethodCallFor(self: TypeInstance?): TypeInstance = when {
        strict && null != self -> typeOfMethodCallStrict(self)
        METHOD_TO_ENUM == this.methodName && 1 == this.typeArguments.size ->
            this.typeArguments[0].typeOfTypeReference().takeIf { it.resolvedDefinitionOrNull is EnumType }?.nullable() ?: StdLibDefault.NothingType
        // a lambda argument is typed as in strict mode (its parameter, 'map'/'flatMap' results), without the strict issues
        null != self && self != StdLibDefault.NothingType && this.arguments.any { it is LambdaExpression }
                && null != self.allResolvedMethod[MethodName(this.methodName)] -> typeOfMethodCallStrict(self)
        else -> self?.allResolvedMethod?.get(MethodName(this.methodName))?.returnType ?: StdLibDefault.NothingType
    }

    /**
     * The return type of the method; a lambda argument is typed with its parameter of the element type of a collection [self] (else Any),
     * 'map' gives a List of the lambda's type, 'flatMap' a List of the element type of the lambda's type.
     */
    private fun MethodCall.typeOfMethodCallStrict(self: TypeInstance): TypeInstance {
        if (self == StdLibDefault.NothingType) return StdLibDefault.NothingType
        val meth = self.allResolvedMethod[MethodName(this.methodName)]
        if (null == meth) {
            issues.error(_location, "Type '${self.typeName.value}' has no method '${this.methodName}'")
            return StdLibDefault.NothingType
        }
        if (METHOD_TO_ENUM == this.methodName) return typeOfToEnum()
        if (this.typeArguments.isNotEmpty()) {
            issues.error(_location, "Method '${this.methodName}' takes no type arguments")
        }
        val elementType = when (self.resolvedDefinitionOrNull) {
            // a Map is a Collection of Pairs (AG1, David 2026-12-09)
            StdLibDefault.Map -> StdLibDefault.Pair.type(self.typeArguments.take(2).ifEmpty { listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument) })
            is CollectionType -> self.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
            else -> StdLibDefault.AnyType
        }
        val argTypes = this.arguments.map { arg ->
            when (arg) {
                is LambdaExpression -> {
                    // EP50: a lambda with no parameter has the implicit parameter 'it'
                    _variables.add(arg.variables.ifEmpty { listOf("it") }.associateWith { elementType })
                    try {
                        arg.expression.typeOfExpressionFor(self)
                    } finally {
                        _variables.removeAt(_variables.lastIndex)
                    }
                }

                else -> arg.typeOfExpressionFor(self)
            }
        }
        val lambdaType = this.arguments.indexOfFirst { it is LambdaExpression }.let { if (it < 0) null else argTypes[it] }
            // not strict: a body that cannot be typed (\$nothing) is not known, so Any
            ?.let { if (!strict && it == StdLibDefault.NothingType) StdLibDefault.AnyType else it }
        return when {
            null != lambdaType && this.methodName == "map" -> StdLibDefault.List.type(listOf(lambdaType.asTypeArgument))
            null != lambdaType && this.methodName == "flatMap" -> {
                val et = when (lambdaType.resolvedDefinitionOrNull) {
                    is CollectionType -> lambdaType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                    else -> lambdaType
                }
                StdLibDefault.List.type(listOf(et.asTypeArgument))
            }

            this.methodName in AGGREGATE_METHODS && self.resolvedDefinitionOrNull is CollectionType -> typeOfAggregate(meth.returnType, elementType, lambdaType)
            else -> meth.returnType
        }
    }

    /**
     * Collection aggregates: the result type follows the type of the lambda (an ERROR where the lambda's type does not fit):
     * groupBy -> Map<K, List<E>>; count -> Integer (lambda Boolean, or no argument); sum -> Integer or Real;
     * average -> Real?; min/max -> the lambda's type (Integer, Real, String or Timestamp), nullable; sortedBy(Descending) -> List<E>.
     */
    private fun MethodCall.typeOfAggregate(declaredReturnType: TypeInstance, elementType: TypeInstance, lambdaType: TypeInstance?): TypeInstance {
        val name = this.methodName
        val lambdaOptional = METHOD_COUNT == name
        when {
            this.arguments.size > 1 || (this.arguments.isEmpty() && lambdaOptional.not()) || (1 == this.arguments.size && null == lambdaType) -> {
                issues.error(_location, "Method '$name' takes ${if (lambdaOptional) "0 or 1" else "1"} lambda argument")
                return StdLibDefault.NothingType
            }
        }
        if (null == lambdaType) return declaredReturnType // count()
        val isNothing = lambdaType == StdLibDefault.NothingType
        // the lambda's type without '?' if it is one of the types the aggregate can use
        fun oneOf(vararg types: TypeInstance): TypeInstance? = if (isNothing) null else types.firstOrNull { lambdaType.conformsTo(it.nullable()) }
        val number = oneOf(StdLibDefault.Integer, StdLibDefault.Real)
        val comparable = oneOf(StdLibDefault.Integer, StdLibDefault.Real, StdLibDefault.String, StdLibDefault.Timestamp)
        val isNumber = null != number
        val isComparable = null != comparable
        fun wrongLambda(expected: String): TypeInstance {
            issues.error(_location, "Method '$name': the lambda must give $expected, it gives '${lambdaType.signature(contextNamespace, 0)}'")
            return StdLibDefault.NothingType
        }
        return when (name) {
            METHOD_GROUP_BY -> StdLibDefault.Map.type(listOf(lambdaType.asTypeArgument, StdLibDefault.List.type(listOf(elementType.asTypeArgument)).asTypeArgument))
            METHOD_COUNT -> if (isNothing || null != oneOf(StdLibDefault.Boolean)) declaredReturnType else wrongLambda("a Boolean")
            METHOD_SUM -> when {
                isNothing -> StdLibDefault.Integer
                isNumber -> if (lambdaType.isNullable) number!!.nullable() else number!! // AG2 (b): a \$nothing value gives \$nothing
                else -> wrongLambda("an Integer or a Real")
            }

            METHOD_AVERAGE -> if (isNothing || isNumber) StdLibDefault.Real.nullable() else wrongLambda("an Integer or a Real")
            METHOD_MIN, METHOD_MAX -> when {
                isNothing -> StdLibDefault.NothingType
                isComparable -> comparable!!.nullable()
                else -> wrongLambda("an Integer, Real, String or Timestamp")
            }

            else -> if (isNothing || isComparable) declaredReturnType else wrongLambda("an Integer, Real, String or Timestamp") // sortedBy, sortedByDescending
        }
    }

    /** EP45 's.toEnum<E>()': E?, an ERROR unless there is exactly one type argument that is an enum type */
    private fun MethodCall.typeOfToEnum(): TypeInstance {
        if (1 != this.typeArguments.size) {
            issues.error(_location, "Method '$METHOD_TO_ENUM' needs the enum type as its one type argument, e.g. 'toEnum<Kind>()'")
            return StdLibDefault.NothingType
        }
        this.arguments.forEach { it.typeOfExpressionFor(StdLibDefault.AnyType) } // for their issues
        if (this.arguments.isNotEmpty()) {
            issues.error(_location, "Method '$METHOD_TO_ENUM' takes no arguments")
        }
        val t = resolvedOrIssue(this.typeArguments[0].typeOfTypeReference()) ?: return StdLibDefault.NothingType
        return when (t.resolvedDefinition) {
            is EnumType -> t.nullable()
            else -> {
                issues.error(_location, "The type argument of '$METHOD_TO_ENUM' must be an enum type, '${t.typeName.value}' is not")
                StdLibDefault.NothingType
            }
        }
    }

    /**
     * the type of property [name] of [type] (EP20, strong typing): its own or a supertype's property;
     * of a union type, a property of every alternative (their common supertype; nullable if any is nullable)
     */
    private fun propertyTypeOrNull(type: TypeInstance, name: String): TypeInstance? = when (val td = type.resolvedDefinitionOrNull) {
        null -> null
        is UnionType -> {
            val alts = td.alternatives.map { propertyTypeOrNull(it, name) }
            when {
                alts.isEmpty() || alts.any { null == it } -> null
                alts.map { it!!.signature(null, 0).removeSuffix("?") }.toSet().size == 1 -> alts.firstOrNull { it!!.isNullable } ?: alts.first()
                else -> commonSuperTypeOf(alts.map { it!! })
            }
        }

        else -> type.allResolvedProperty[PropertyName(name)]?.typeInstance
    }

    /** an error (strict), unless [self] is '\$nothing' (EP7: navigation on an absent value gives '\$nothing') */
    private fun unknownProperty(self: TypeInstance, name: String): TypeInstance {
        if (self != StdLibDefault.NothingType) {
            issues.error(_location, "Type '${self.typeName.value}' has no property '$name'")
        }
        return StdLibDefault.NothingType
    }

    fun IndexOperation.typeOfIndexOperationFor(self: TypeInstance?): TypeInstance =
        self?.typeArguments?.firstOrNull()?.type ?: StdLibDefault.NothingType

    fun WithExpression.typeOfWithExpressionFor(self: TypeInstance): TypeInstance {
        val ctxType = this.withContext.typeOfExpressionFor(self)
        return this.expression.typeOfExpressionFor(ctxType)
    }

    fun WhenExpression.typeOfWhenExpressionFor(self: TypeInstance): TypeInstance {
        if (strict) this.options.forEach { it.condition.typeOfExpressionFor(self) } // for its issues
        val opts = this.options.map {
            it.expression.typeOfExpressionFor(self)
        } + this.elseOption.expression.typeOfExpressionFor(self)
        // a '\$nothing' option does not contribute to the type, unless all options are '\$nothing'
        val notNothing = opts.filter { it != StdLibDefault.NothingType }
        return commonSuperTypeOf(notNothing.ifEmpty { opts })
    }

    fun TernaryConditionExpression.typeOfTernaryConditionFor(self: TypeInstance): TypeInstance {
        if (strict) condition.typeOfExpressionFor(self) // for its issues
        val opts = listOf(
            trueExpression.typeOfExpressionFor(self),
            falseExpression.typeOfExpressionFor(self),
        )
        return commonSuperTypeOf(opts)
    }

    //TODO: add operator functions to StdLib
    fun InfixExpression.typeOfInfixExpressionFor(self: TypeInstance): TypeInstance {
        // operator precedence is semantic, the ASM keeps the chain as written
        val grouped = this.groupedByPrecedence
        if (grouped !== this) return grouped.typeOfExpressionFor(self)
        var result = this.expressions.first().typeOfExpressionFor(self)
        for (i in this.operators.indices) {
            val op = this.operators[i]
            val rhsExpr = this.expressions[i + 1]
            val rhs = rhsExpr.typeOfExpressionFor(self)
            result = typeOfInfixOperator(result, op, rhs)
        }
        return result
    }

    /**
     * EP46: 'not' needs a Boolean and gives a Boolean, '-' needs an Integer or Real and gives the same type.
     * An absent operand ($nothing) is allowed (EP4/EP7), any other operand type is an ERROR.
     */
    fun PrefixExpression.typeOfPrefixExpressionFor(self: TypeInstance): TypeInstance {
        val t = this.expression.typeOfExpressionFor(self)
        fun isA(st: TypeInstance) = t.conformsTo(st.nullable())
        return when {
            t == StdLibDefault.NothingType -> if (PrefixExpressionDefault.NOT == this.operator) StdLibDefault.Boolean else StdLibDefault.NothingType
            PrefixExpressionDefault.NOT == this.operator && isA(StdLibDefault.Boolean) -> StdLibDefault.Boolean
            PrefixExpressionDefault.MINUS == this.operator && (isA(StdLibDefault.Integer) || isA(StdLibDefault.Real)) -> t
            else -> {
                issues.error(_location, "'${this.operator}' not supported for type '${t.signature(contextNamespace, 0)}'")
                StdLibDefault.NothingType
            }
        }
    }

    private fun typeOfInfixOperator(lhs: TypeInstance, op: String, rhs: TypeInstance): TypeInstance = when (op) {
        "==", "!=", "<", "<=", ">", ">=", "and", "or", "xor" -> StdLibDefault.Boolean
        // EP6: an Integer is promoted to Real
        "+", "-", "*", "/", "%" -> when {
            // EP7: an absent operand, the result has the type of the other operand (or is $nothing)
            lhs == StdLibDefault.NothingType -> rhs
            (lhs == StdLibDefault.Integer && rhs == StdLibDefault.Real) || (lhs == StdLibDefault.Real && rhs == StdLibDefault.Integer) -> StdLibDefault.Real
            else -> lhs
        }
        else -> error("Unsupported Operator '$op'")
    }

    fun CreateObjectExpression.typeOfCreateObjectExpressionFor(self: TypeInstance): TypeInstance {
        val createdDef = when (typeLookup) {
            null -> typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(this.possiblyQualifiedTypeName)
            else -> typeLookup.invoke(this.possiblyQualifiedTypeName)
        }
        val created = createdDef?.type() ?: StdLibDefault.NothingType
        if (checkCreatedObjectProperties && created != StdLibDefault.NothingType) {
            // EP44 (David 2026-12-07): each 'p := e' must set a property of the created type, and e must conform to its type (no implied cast, as EP41);
            // the value is evaluated where the object is created, so 'e' is typed on 'self'
            for (ass in this.propertyAssignments) {
                val name = ass.variable.name
                val rhsType = ass.rhs.typeOfExpressionFor(self)
                val pd = created.allResolvedProperty[PropertyName(name)]
                when {
                    null == pd -> issues.error(_location, "Type '${created.signature(contextNamespace, 0)}' has no property '$name'")
                    conformsToPropertyType(rhsType, pd).not() -> issues.error(
                        _location,
                        "Property '$name' of '${created.signature(contextNamespace, 0)}' has type '${pd.typeInstance.signature(contextNamespace, 0)}' but the value has type '${rhsType.signature(contextNamespace, 0)}', use 'as' to narrow"
                    )
                }
            }
        }
        return created
    }

    /**
     * the value type conforms to the property type; for a 'ref' property also a written name (String or List<String>, EP27)
     * or a reference ('&', the std Reference type)
     */
    private fun conformsToPropertyType(valueType: TypeInstance, pd: net.akehurst.language.types.api.PropertyDeclarationResolved): Boolean = when {
        valueType.conformsTo(pd.typeInstance) -> true
        pd.isReference.not() -> false
        valueType.conformsTo(StdLibDefault.String.nullable()) -> true
        valueType.resolvedDefinitionOrNull == StdLibDefault.List && valueType.typeArguments.singleOrNull()?.type?.conformsTo(StdLibDefault.String.nullable()) == true -> true
        valueType.resolvedDefinitionOrNull == StdLibDefault.Reference -> true
        else -> false
    }

    fun CreateTupleExpression.typeOfCreateTupleExpressionFor(self: TypeInstance): TypeInstance {
        val args = this.propertyAssignments.map {
            val t = typeFor(it.rhs, self)
            val n = PropertyName(it.variable.name)
            TypeArgumentNamedSimple(n, t)
        }
        return StdLibDefault.TupleType.typeTuple(args)
    }

    // the result of an OnExpression is the object its expression gives, with the properties set
    fun OnExpression.typeOfOnExpressionFor(self: TypeInstance): TypeInstance =
        this.expression.typeOfExpressionFor(self)

    // a lambda is typed where it is an argument of a method call (its parameter types come from the method), see typeOfMethodCallStrict
    fun LambdaExpression.typeOfLambdaExpressionFor(self: TypeInstance): TypeInstance = StdLibDefault.AnyType

    fun CastExpression.typeOfCastExpressionFor(self: TypeInstance): TypeInstance {
        if (strict) {
            this.expression.typeOfExpressionFor(self) // for its issues
            return resolvedOrIssue(this.targetType.typeOfTypeReference()) ?: StdLibDefault.NothingType
        }
        return this.targetType.typeOfTypeReference()
    }

    /**
     * As the interpreter: each assignment defines a variable of the block (EP42), typed by its declared type if given (EP41), else by its value.
     */
    fun StatementBlockExpression.typeOfStatementBlockExpressionFor(self: TypeInstance): TypeInstance {
        val vars = mutableMapOf<String, TypeInstance>()
        _variables.add(vars)
        try {
            for (ass in this.assignment) {
                val rhsType = ass.rhs.typeOfExpressionFor(self)
                val name = ass.variable.name
                // EP42 (David 2026-12-06): expressions do not modify anything, each assignment defines a variable of the block;
                // one with the name of a property of self shadows it in the block (WARNING), '\$self.p' is the property
                if (self.allResolvedProperty.containsKey(PropertyName(name))) {
                    issues.warn(_location, "Variable '$name' shadows property '$name' of '${self.signature(contextNamespace, 0)}' in the block, use '\$self.$name' for the property")
                }
                val declared = ass.variable.typeRef?.typeOfTypeReference()
                // EP41 (David 2026-12-06): no implied cast, the value must conform to the declared type ('e as T' narrows)
                if (null != declared && rhsType.conformsTo(declared).not()) {
                    issues.error(_location, "Variable '$name' is declared '${declared.signature(contextNamespace, 0)}' but its value has type '${rhsType.signature(contextNamespace, 0)}', use 'as' to narrow")
                }
                vars[name] = declared ?: rhsType
            }
            return this.expression.typeOfExpressionFor(self)
        } finally {
            _variables.removeAt(_variables.lastIndex)
        }
    }

    fun GroupExpression.typeOfGroupExpressionFor(self: TypeInstance): TypeInstance =
        this.expression.typeOfExpressionFor(self)

    /**
     * List(a, b, ...) and Set(a, b, ...) are a List/Set of the common supertype of the argument types (Any if there are no arguments),
     * Pair(a, b) is a Pair of the argument types, other functions have their declared return type.
     * A function that is not in the std function library is given by the user of the interpreter, so its type is Any.
     */
    fun FunctionCall.typeOfFunctionCallFor(self: TypeInstance): TypeInstance {
        val argTypes = this.arguments.map { it.typeOfExpressionFor(self) }
        fun elementType(): TypeInstance {
            // a '\$nothing' argument does not contribute to the element type, unless all arguments are '\$nothing'
            val notNothing = argTypes.filter { it != StdLibDefault.NothingType }
            return when {
                argTypes.isEmpty() -> StdLibDefault.AnyType
                else -> commonSuperTypeOf(notNothing.ifEmpty { argTypes })
            }
        }
        val funcName = this.possiblyQualifiedName.value
        return when (funcName) {
            "List" -> StdLibDefault.List.type(listOf(elementType().asTypeArgument))
            "Set" -> StdLibDefault.Set.type(listOf(elementType().asTypeArgument))
            "Pair" -> when (argTypes.size) {
                2 -> StdLibDefault.Pair.type(listOf(argTypes[0].asTypeArgument, argTypes[1].asTypeArgument))
                else -> StdLibDefault.Pair.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
            }
            else -> StdFunctionLib.findFirstFunctionNamed(funcName)?.returnTypeReference?.typeOfTypeReference()
                ?: StdLibDefault.AnyType
        }
    }

    fun TypeReference.typeOfTypeReference(): TypeInstance {
        val td = typeLookup?.invoke(this.possiblyQualifiedName)
        if (null != td) {
            return td.type(this.typeArguments.map { it.typeOfTypeReference().asTypeArgument }, this.isNullable)
        }
        // not found by typeLookup: an unresolved type instance (not checked further), the user of the resolver reports the name
        val targs = this.typeArguments.map {
            val argTArgs = it.typeArguments.map { it.typeOfTypeReference().asTypeArgument }
            contextNamespace.createTypeInstance(null, it.possiblyQualifiedName, argTArgs, it.isNullable)
                .asTypeArgument
        }
        return contextNamespace.createTypeInstance(null, this.possiblyQualifiedName, targs, this.isNullable)

    }

    fun commonSuperTypeOf(types: List<TypeInstance>): TypeInstance {
        return when {
            types.toSet().size == 1 -> types.first()
            else -> types.reduce { acc, it -> acc.commonSuperType(it) }
        }
    }
}