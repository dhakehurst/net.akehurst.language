package net.akehurst.language.expressions.processor

import net.akehurst.language.types.asm.UnionTypes
import net.akehurst.language.base.api.key
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.asm.InfixExpressionDefault
import net.akehurst.language.expressions.asm.typeReferenceFromStringOrNull
import net.akehurst.language.expressions.asm.PropertyCallDefault
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.expressions.asm.IndexOperationDefault
import net.akehurst.language.expressions.asm.LiteralExpressionDefault
import net.akehurst.language.agl.Agl
import net.akehurst.language.expressions.api.*
import net.akehurst.language.expressions.asm.groupedByPrecedence
import net.akehurst.language.expressions.asm.PrefixExpressionDefault
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.firstDeclarationsOfDefault
import net.akehurst.language.types.asm.parameterHasDefault
import net.akehurst.language.types.asm.TypeParameterReference
import net.akehurst.language.grammarTypemodel.api.META_INFO_DERIVED_FROM_GRAMMAR
import net.akehurst.language.objectgraph.api.FunctionLib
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

/** the special property of a parse node that says which alternative of a choice it holds (asm-transform, EP52 narrowing) */
private const val ALTERNATIVE_NAME = "\$alternative"
/** EP72: the most passes typing a foldRight body before its accumulator type is taken as Any */
private const val FOLD_TYPING_MAX_PASSES = 8

/** std Collection aggregates, their result types follow the type of the lambda (see ExpressionTypeResolver.typeOfAggregate) */
const val METHOD_GROUP_BY = "groupBy"
const val METHOD_COUNT = "count"
const val METHOD_FILTER = "filter"
const val METHOD_RESOLVED = "resolved"
const val METHOD_SUM = "sum"
const val METHOD_AVERAGE = "average"
const val METHOD_MIN = "min"
const val METHOD_MAX = "max"
const val METHOD_SORTED_BY = "sortedBy"
const val METHOD_SORTED_BY_DESCENDING = "sortedByDescending"
const val METHOD_FOLD_RIGHT = "foldRight"
const val METHOD_PLUS = "plus"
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
    val enumLiteralIssues: IssueHolder? = null,
    /**
     * the type of an expression of a DSL that extends the expressions (e.g. a template of the format DSL), typed on 'self';
     * null if not such an expression. It may type the expressions it holds with [typeFor], the variables in scope are kept.
     */
    val otherExpressionType: ((resolver: ExpressionTypeResolver, expression: Expression, self: TypeInstance) -> TypeInstance?)? = null,
    /**
     * EP80 (David 24 Dec 2026): the functions, other than the std ones, that the expressions may call (e.g. given to the
     * interpreter's object graph); a call is typed by the declared return type and its arguments checked against the parameters.
     * Strict: a call of a function found neither in std nor here is an ERROR.
     */
    val functionLib: FunctionLib? = null,
    /**
     * EP80: strict, a call of a function found neither in std nor in [functionLib] is an ERROR; false where other functions
     * may be given at run time that the user of the resolver does not know (e.g. the format DSL, functions of the object graph)
     */
    val unknownFunctionIsError: Boolean = true,
    /**
     * DP16a (David 28 Dec 2026): true for the DSLs that evaluate before or during reference resolution (asm-transform, references, format, completion):
     * a read of a 'ref' property is typed nullable at each referred position ('ref target: Item' reads as 'Item?', 'ref items: List<Item>' as 'List<Item?>'),
     * because an unresolved reference reads as \$nothing there
     */
    val refReadsBeforeResolution: Boolean = false
) {

    /**
     * more precise static types of some root names than the property of 'self' gives, set by the user of the resolver
     * (EP45: in an asm-transform rule, 'children' typed from the grammar rule)
     */
    var rootTypes: Map<String, TypeInstance> = emptyMap()

    /**
     * called for each property of a value that the expression reads, with the static type of the value, the property name,
     * and true if it is read as a reference ('&p'); null for none
     * (I10: a 'globally-identify' expression used to look up references may not read a 'ref' property)
     */
    var onPropertyRead: ((owner: TypeInstance, name: String, asReference: Boolean) -> Unit)? = null

    /** DP28 U3: the type whose type parameters may be named as types (in the defaults of its constructors and methods), or null */
    var typeParameterContext: TypeDefinition? = null

    /**
     * DP32.9 (David 29 Dec 2026): called for each parameter with a default that a creation or call in the expression leaves out, with its owner and index:
     * a [ConstructorDefinition] (each constructor that takes the arguments given), the [MethodDefinition] as declared (not the resolved view), or a
     * [FunctionDefinitionFloating]; for the graph of cycles through defaults. Null for none.
     */
    var onLeftOut: ((owner: Any, index: Int) -> Unit)? = null

    /** issue #84 (W9 b): called for each method call whose method is found, with the receiver type and the method as resolved; null for none */
    var onMethodCall: ((owner: TypeInstance, method: MethodDefinition) -> Unit)? = null

    /** issue #84 (DP46c): called for each creation of an object ('T(...)', 'T(...) { ... }') whose type is found, with that type; null for none */
    var onCreateObject: ((created: TypeDefinition) -> Unit)? = null

    /**
     * the static type of 'name[i]' for an integer literal 'i', by root name, null if not known
     * (EP45: in an asm-transform rule, 'child[i]' has the type of item i of the grammar rule)
     */
    var indexedRootTypes: Map<String, (Int) -> TypeInstance?> = emptyMap()

    companion object {
        /** RQ5: the property of 'std.Type' that gives its type definition */
        const val STD_TYPE_DEFINITION = "definition"
        val TYPE_DEFINITION_QUALIFIED_NAME = net.akehurst.language.base.api.QualifiedName("net.akehurst.language.types.api.TypeDefinition")
        /** RQ4: the std function that looks a type up by a name given as data */
        const val FUNCTION_TYPE_NAMED = "typeNamed"

        private fun isWrittenNameType(t: TypeInstance): Boolean = t.conformsTo(StdLibDefault.String.nullable())
                || (t.resolvedDefinitionOrNull == StdLibDefault.List && t.typeArguments.singleOrNull()?.type?.conformsTo(StdLibDefault.String.nullable()) == true)

        // RQ10, RP6: a ReferenceKey (e.g. 'x.&p.reference') is a key, so it names the target too
        private fun isNameOrReferenceType(t: TypeInstance): Boolean = isWrittenNameType(t) || t.resolvedDefinitionOrNull == StdLibDefault.Reference
                || t.resolvedDefinitionOrNull == StdLibDefault.ReferenceKey

        /**
         * DP28 T4 (David 28 Dec 2026): names given to a 'ref' property of a union type are accepted only where exactly one alternative can take them:
         * a List of names for 'List<A> | List<B>' (two collection alternatives of that kind) or for 'Item | List<Item>' (a qualified name or a list of names)
         * is ambiguous. Why, or null.
         */
        private fun namesForUnionOfCollectionsIssueOrNull(vt: TypeInstance, pd: PropertyDeclaration): String? {
            if (pd.typeInstance.resolvedDefinitionOrNull !is UnionType) return null
            val alts = UnionTypes.normalise(listOf(pd.typeInstance)).first
            if (isCollectionType(vt).not()) return null
            val et = vt.typeArguments.singleOrNull()?.type ?: return null
            if (isWrittenNameType(et).not()) return null
            val vd = vt.resolvedDefinitionOrNull ?: return null
            val collAlts = alts.filter { isCollectionType(it) }
            val fitting = collAlts.filter { a -> a.resolvedDefinitionOrNull?.let { vd == it || vd.conformsTo(it) } == true }
            val hasObjectAlt = alts.any { isCollectionType(it).not() }
            return when {
                fitting.size > 1 -> "a collection of names fits more than one of its collection alternatives"
                hasObjectAlt && fitting.isNotEmpty() -> "a list of names could be one qualified name or a name for each element"
                else -> null
            }
        }

        /**
         * DP15 B5 (David 28 Dec 2026): a 'Reference<T>' (or a collection of them, for a collection property) given to '&p' must fit the stored type of 'p':
         * T below the referred type. The reference type and the referred type when it does not, else null. 'Reference<Any>' (type not known) fits.
         */
        private fun referenceNotOfStoredTypeOrNull(vt: TypeInstance, pd: PropertyDeclaration): Pair<TypeInstance, TypeInstance>? {
            val isColl = isCollectionType(pd.typeInstance) && isCollectionType(vt)
            val ref = (if (isColl) vt.typeArguments.singleOrNull()?.type else vt) ?: return null
            if (ref.resolvedDefinitionOrNull != StdLibDefault.Reference) return null
            val t = ref.typeArguments.firstOrNull()?.type ?: return null
            if (t.resolvedDefinitionOrNull == StdLibDefault.AnyType.resolvedDefinitionOrNull || null == t.resolvedDefinitionOrNull) return null
            val target = (if (isColl) pd.typeInstance.typeArguments.firstOrNull()?.type else pd.typeInstance) ?: return null
            if (null == target.resolvedDefinitionOrNull || isWrittenNameType(target)) return null
            return if (t.notNullable().conformsTo(target.notNullable())) null else Pair(t, target)
        }

        /**
         * a value of type [vt] may be stored in a property (or given to a parameter, field or variable) of declared type [declared]:
         * it conforms to it (DP33a, David 29 Dec 2026: a tuple value keeps its marks, so the marks count; names at a field marked 'ref'
         * are taken only by a tuple literal built against the marked type, see [typeOfCreateTupleExpressionFor])
         */
        fun fitsStore(vt: TypeInstance, declared: TypeInstance): Boolean = vt.conformsTo(declared)

        /**
         * D8a (David 29 Dec 2026): true if [vt] does not fit [declared] only because a tuple in it lacks the 'ref' marks of [declared]
         * (an unmarked tuple where a marked one is expected: there is no conversion)
         */
        fun isUnmarkedTupleOnly(vt: TypeInstance, declared: TypeInstance): Boolean =
            vt.conformsTo(declared).not() && net.akehurst.language.types.asm.TupleMarks.hasMarks(declared) && vt.conformsTo(net.akehurst.language.types.asm.TupleMarks.erase(declared))

        /** the message of the ERROR for an unmarked tuple of type [vt] given where [declared] is expected ([what], e.g. "Property 'p' of 'A'"), see [isUnmarkedTupleOnly] */
        fun unmarkedTupleMessage(what: String, declared: TypeInstance, vt: TypeInstance): String =
            "$what has type '${declared.signature(null, 0)}', whose tuple fields are marked 'ref', but the value has type '${vt.signature(null, 0)}', a tuple without those marks"

        /** DP41a: true if every referred position of [t] (itself, collection elements, Map values, union alternatives) is a singleton type */
        fun holdsOnlySingletons(t: TypeInstance, visited: MutableSet<TypeDefinition> = mutableSetOf()): Boolean {
            val def = t.resolvedDefinitionOrNull ?: return false
            return when (def) {
                StdLibDefault.Map -> t.typeArguments.getOrNull(1)?.let { holdsOnlySingletons(it.type, visited) } ?: false
                is CollectionType -> t.typeArguments.firstOrNull()?.let { holdsOnlySingletons(it.type, visited) } ?: false
                is UnionType -> visited.add(def).not() || UnionTypes.normalise(listOf(t)).first.let { alts -> alts.isNotEmpty() && alts.all { holdsOnlySingletons(it, visited) } }
                else -> def is net.akehurst.language.types.api.SingletonType
            }
        }

        private fun isCollectionType(t: TypeInstance): Boolean = t.resolvedDefinitionOrNull?.let { it == StdLibDefault.Collection || it.conformsTo(StdLibDefault.Collection) } == true

        /**
         * the ERROR for an assignment to property [pd] with a value of type [valueType] (David 2026-12-18, TP14 a), null if there is none here:
         * '&p := e' sets the reference of a 'ref' property p, e is a name (String or List<String>) or a reference
         * (for a collection property, a collection of names or references); 'p := e' sets its value, so for a 'ref' property e is a P object.
         * A property derived from a grammar or created by a transform (not yet changed into a 'ref' property by the references definition, EP36/EP43)
         * may be given either way. Null also when the value is to be checked against the property type as usual ('p := e', no 'ref' issue).
         * [op] is the operator written in the messages: ':=' for an assignment, '==' for an m2m property template (EP73, the same rule).
         */
        fun referenceAssignmentIssueOrNull(isReference: Boolean, valueType: TypeInstance, pd: PropertyDeclaration, ownerName: String, op: String = ":="): String? {
            val name = pd.name.value
            val derived = "true" == pd.metaInfo[META_INFO_DERIVED_FROM_GRAMMAR]
            val vt = valueType
            // DP18a: a union with a collection alternative also takes a collection of names or references (item 10)
            val takesCollection = isCollectionType(pd.typeInstance) || (pd.typeInstance.resolvedDefinitionOrNull is UnionType && UnionTypes.normalise(listOf(pd.typeInstance)).first.any { isCollectionType(it) })
            val isNameOrRef = isNameOrReferenceType(vt) || (takesCollection && isCollectionType(vt) && vt.typeArguments.singleOrNull()?.type?.let { isNameOrReferenceType(it) } == true)
            return when {
                isReference && pd.isReference.not() && derived.not() ->
                    "'&$name $op ...': property '$name' of '$ownerName' is not declared 'ref', '&' sets the reference of a 'ref' property, use '$name $op ...'"
                isReference && null != namesForUnionOfCollectionsIssueOrNull(vt, pd) ->
                    "'&$name $op ...': property '$name' of '$ownerName' has type '${pd.typeInstance.signature(null, 0)}', ${namesForUnionOfCollectionsIssueOrNull(vt, pd)}; give references or objects instead (DP28 T4)"
                isReference && null != referenceNotOfStoredTypeOrNull(vt, pd) -> {
                    val (rt, target) = referenceNotOfStoredTypeOrNull(vt, pd)!!
                    "'&$name $op ...': the reference is to '${rt.signature(null, 0)}', property '$name' of '$ownerName' refers to '${target.signature(null, 0)}', the reference must be to that type or a subtype (DP15 B5)"
                }
                // DP41a (David 29 Dec 2026): a name never resolves to a singleton, which is given as its value
                isReference && isWrittenNameType(vt) && holdsOnlySingletons(pd.typeInstance) ->
                    "'&$name $op ...': property '$name' of '$ownerName' refers only to singletons, and a name never resolves to a singleton: assign the singleton itself, '$name $op S'"
                isReference && (vt == StdLibDefault.NothingType || null == vt.resolvedDefinitionOrNull || isNameOrRef) -> null
                // DP32.7 (RQ3): an object is given with 'p := o', which makes a reference resolved to it
                isReference && vt.conformsTo(pd.typeInstance) ->
                    "'&$name $op ...' sets the reference of property '$name' of '$ownerName' from a name or a reference, but the value is an object of type '${vt.signature(null, 0)}': use '$name $op ...' to refer to the object"
                isReference ->
                    "'&$name $op ...' sets the reference of property '$name' of '$ownerName', so the value must be a name (String or List<String>), a ReferenceKey or a reference, but it has type '${vt.signature(null, 0)}'"
                pd.isReference && vt != StdLibDefault.NothingType && isNameOrRef && vt.conformsTo(pd.typeInstance).not() ->
                    "Property '$name' of '$ownerName' is a 'ref' property of type '${pd.typeInstance.signature(null, 0)}', '$name $op ...' needs a value of that type (an object), use '&$name $op ...' to set its reference from a name or a reference (the value has type '${vt.signature(null, 0)}')"
                else -> null
            }
        }
    }

    /**
     * the parse node of 'self' where it is typed from a grammar (EP52: in an asm-transform rule for a choice,
     * 'when (\$alternative) { k -> ... }' types the root names in option k from alternative k), null if not known
     */
    var selfNode: TypeInstanceWithIndexedProperties? = null

    /**
     * EP52: the narrowed types inside the options of 'when (X.\$alternative) { k -> ... }', innermost last:
     * the navigation path 'X' as written (its asString, "" for the root names of self) and the parse node of alternative k.
     * IS1 (David 24 Dec 2026): also 'X is T' in a 'when' option condition or the left operand of 'and' narrows X to T.
     */
    private val _narrowings = mutableListOf<Narrowing>()

    /**
     * the path [key] (asString of 'X') has type [type] here; it does not apply where the root name of X is
     * a variable declared after the narrowing, i.e. in a variable scope at index [variablesDepth] or deeper (e.g. a lambda parameter)
     */
    private class Narrowing(val key: String, val type: TypeInstance, val variablesDepth: Int)

    private fun narrowingOrNull(key: String, rootName: String?): Narrowing? = _narrowings.lastOrNull { n ->
        n.key == key && (null == rootName || _variables.drop(n.variablesDepth).none { it.containsKey(rootName) })
    }

    /** types of the variables of the enclosing statement blocks, innermost last */
    private val _variables = mutableListOf<Map<String, TypeInstance>>()

    private fun variableTypeOrNull(name: String): TypeInstance? = _variables.asReversed().firstNotNullOfOrNull { it[name] }

    /** the location given for issues found while typing the current expression (issue #20); expressions have no location of their own */
    private var _location: InputLocation? = null

    /**
     * DP19a (David 28 Dec 2026): set while typing the body of a file-level function or a parameter default, which have no '\$self':
     * what is being typed (e.g. "the body of function 'f'"); '\$self', or a bare name that would be a property of it, is then a static ERROR
     */
    private var _noSelf: String? = null

    /** DP19a: the ERROR for [root] if it is '\$self' or a property of it where there is no '\$self', else null */
    private fun noSelfErrorOrNull(root: RootExpression): TypeInstance? {
        val where = _noSelf ?: return null
        val isSelfOrProperty = root.isNothing.not() && (root.isSelf || (root.name.startsWith("$").not()
                && null == variableTypeOrNull(root.name) && specialValueTypes.containsKey(root.name).not()))
        if (isSelfOrProperty.not()) return null
        val what = if (root.isSelf) "'\$self'" else "'${root.name}' (not a parameter, so a property of '\$self')"
        issues.error(_location, ExpressionsIssues.EXP_036_NO_SELF, "$what is used in $where, which has no '\$self'")
        return StdLibDefault.NothingType
    }

    /** typed with no '\$self' (DP19a), see [_noSelf] */
    private fun <T> withNoSelf(where: String, block: () -> T): T {
        val prev = _noSelf
        val prevRoot = rootTypes
        val prevIndexed = indexedRootTypes
        val prevNarrowings = _narrowings.toList()
        _noSelf = where
        rootTypes = emptyMap()
        indexedRootTypes = emptyMap()
        _narrowings.clear()
        try {
            return block()
        } finally {
            _noSelf = prev
            rootTypes = prevRoot
            indexedRootTypes = prevIndexed
            _narrowings.clear()
            _narrowings.addAll(prevNarrowings)
        }
    }

    /**
     * DP19a (David 28 Dec 2026): a parameter default ([what] names the parameter) is typed with no variables and no '\$self'
     * (the object does not exist yet) and must conform to the parameter type [pt]
     */
    fun checkParameterDefault(d: Expression, what: String, pt: TypeInstance, location: InputLocation? = null) {
        val prevLoc = _location
        if (null != location) _location = location
        val saved = _variables.toList()
        _variables.clear()
        try {
            val errorsBefore = issues.errors.size
            val dt = withNoSelf("the default of $what") { d.typeOfExpressionFor(StdLibDefault.NothingType) }
            // a default that already has an error (e.g. EXP-036) is not also reported for its type
            if (issues.errors.size == errorsBefore && null != pt.resolvedDefinitionOrNull && null != dt.resolvedDefinitionOrNull && dt.conformsTo(pt).not()) {
                issues.error(_location, ExpressionsIssues.EXP_026_VALUE_TYPE, "The default of $what has type '${dt.signature(contextNamespace, 0)}', the parameter has type '${pt.signature(contextNamespace, 0)}'")
            }
        } finally {
            _variables.clear()
            _variables.addAll(saved)
            _location = prevLoc
        }
    }

    /**
     * Issue #84 (TE1, TE9, W15 (i)): a derivation ([parameters] empty) or a method body ([what] names it) is typed with '\$self' of type [self]
     * and the method's parameters as variables, and must conform to the declared type [declared] (a nullable declared type is a catch point).
     */
    fun checkMemberExpression(e: Expression, what: String, self: TypeInstance, parameters: Map<String, TypeInstance>, declared: TypeInstance, location: InputLocation? = null) {
        val prevLoc = _location
        if (null != location) _location = location
        val saved = _variables.toList()
        _variables.clear()
        try {
            if (parameters.isNotEmpty()) _variables.add(parameters)
            val errorsBefore = issues.errors.size
            val t = e.typeOfExpressionAgainst(self, declared)
            if (issues.errors.size == errorsBefore && null != declared.resolvedDefinitionOrNull && null != t.resolvedDefinitionOrNull && t.conformsTo(declared).not()) {
                issues.error(_location, ExpressionsIssues.EXP_026_VALUE_TYPE, "$what has type '${t.signature(contextNamespace, 0)}', its declared type is '${declared.signature(contextNamespace, 0)}'")
            }
        } finally {
            _variables.clear()
            _variables.addAll(saved)
            _location = prevLoc
        }
    }

    /**
     * Issue #84 (TE2-TE4, W15 (ii)): an initialiser ([what] names it) is typed with no '\$self' (the object does not exist yet) and [variables]
     * (the constructor's parameters and the properties initialised before it) and must conform to the property's type [declared].
     */
    fun checkInitialiser(e: Expression, what: String, variables: Map<String, TypeInstance>, declared: TypeInstance, location: InputLocation? = null) {
        val prevLoc = _location
        if (null != location) _location = location
        val saved = _variables.toList()
        _variables.clear()
        try {
            if (variables.isNotEmpty()) _variables.add(variables)
            val errorsBefore = issues.errors.size
            val t = withNoSelf(what) { e.typeOfExpressionAgainst(StdLibDefault.NothingType, declared) }
            if (issues.errors.size == errorsBefore && null != declared.resolvedDefinitionOrNull && null != t.resolvedDefinitionOrNull && t.conformsTo(declared).not()) {
                issues.error(_location, ExpressionsIssues.EXP_026_VALUE_TYPE, "$what has type '${t.signature(contextNamespace, 0)}', the property has type '${declared.signature(contextNamespace, 0)}'")
            }
        } finally {
            _variables.clear()
            _variables.addAll(saved)
            _location = prevLoc
        }
    }

    /**
     * DP19a: checks a file-level function definition where it is defined: each parameter default is typed with no variables and no '\$self'
     * and must conform to its parameter's type; the body is typed with only the parameters and no '\$self', and must conform to the declared result type
     */
    fun checkFunctionDefinition(fn: FunctionDefinitionFloating, location: InputLocation? = null) {
        val prevLoc = _location
        _location = location
        try {
            val saved = _variables.toList()
            _variables.clear()
            try {
                fn.parameters.forEach { p ->
                    val d = p.defaultValueExpression ?: return@forEach
                    checkParameterDefault(d, "parameter '${p.name}' of function '${fn.name.value}'", p.typeRef.typeOfTypeReference())
                }
                val body = fn.body ?: return
                _variables.add(fn.parameters.associate { it.name to it.typeRef.typeOfTypeReference() })
                val errorsBefore = issues.errors.size
                val rt = fn.returnTypeReference?.typeOfTypeReference()
                val bt = withNoSelf("the body of function '${fn.name.value}'") { body.typeOfExpressionAgainst(StdLibDefault.NothingType, rt) }
                if (issues.errors.size == errorsBefore && null != rt && null != rt.resolvedDefinitionOrNull && null != bt.resolvedDefinitionOrNull && bt.conformsTo(rt).not()) {
                    issues.error(_location, ExpressionsIssues.EXP_026_VALUE_TYPE, "The body of function '${fn.name.value}' has type '${bt.signature(contextNamespace, 0)}', its declared result type is '${rt.signature(contextNamespace, 0)}'")
                }
            } finally {
                _variables.clear()
                _variables.addAll(saved)
            }
        } finally {
            _location = prevLoc
        }
    }

    /**
     * The type of [expression] evaluated on [self].
     * Issues found get [location], the location (in the definition) of the item the expression is part of, if given.
     */
    fun typeFor(expression: Expression, self: TypeInstance, location: InputLocation? = null, expected: TypeInstance? = null): TypeInstance {
        val prev = _location
        _location = location
        try {
            return expression.typeOfExpressionAgainst(self, expected)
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
        is TypeLiteralExpression -> this.typeOfTypeLiteralFor(self)
        is TypeTestExpression -> {
            if (strict) {
                this.expression.typeOfExpressionFor(self) // for its issues
                resolvedOrIssue(this.targetType.typeOfTypeReference()) // A25 (David 28 Dec 2026): an unknown type is an ERROR, as for 'as'
            }
            StdLibDefault.Boolean
        }
        is StatementBlockExpression -> this.typeOfStatementBlockExpressionFor(self)
        is GroupExpression -> this.typeOfGroupExpressionFor(self)
        is FunctionCall -> this.typeOfFunctionCallFor(self)
        else -> otherExpressionType?.invoke(this@ExpressionTypeResolver, this, self)
            ?: error("Subtype of Expression not handled in 'typeOfExpressionFor' : '${this::class.simpleName}'")

    }

    fun LiteralExpression.typeOfLiteralExpressionFor(self: TypeInstance): TypeInstance =
        typesDomain.findTypeByQualifiedNameOrNull(this.qualifiedTypeName)?.type() ?: StdLibDefault.NothingType

    fun RootExpression.typeOfRootExpressionFor(self: TypeInstance): TypeInstance {
        val isPropertyOfSelf = this.isNothing.not() && this.isSelf.not() && this.name.startsWith("$").not()
                && null == variableTypeOrNull(this.name) && rootTypes.containsKey(this.name).not() && specialValueTypes.containsKey(this.name).not()
        if (isPropertyOfSelf) onPropertyRead?.invoke(self, this.name, this.asReference)
        return typeOfRootExpressionInnerFor(self)
    }

    private fun RootExpression.typeOfRootExpressionInnerFor(self: TypeInstance): TypeInstance = when {
        this.asReference -> asReferenceType(self, this.name, this.typeOfRootExpressionValueFor(self))
        else -> this.typeOfRootExpressionValueFor(self)
    }

    private fun RootExpression.typeOfRootExpressionValueFor(self: TypeInstance): TypeInstance = noSelfErrorOrNull(this) ?: when {
        // IS1: a root name narrowed by 'name is T'
        _narrowings.isNotEmpty() && this.asReference.not() && null != narrowingOrNull(this.asString(), this.name) -> narrowingOrNull(this.asString(), this.name)!!.type
        null == variableTypeOrNull(this.name) && rootTypes.containsKey(this.name) -> rootTypes[this.name]!!
        this.isNothing -> StdLibDefault.NothingType
        this.isSelf -> self
        null != variableTypeOrNull(this.name) -> variableTypeOrNull(this.name)!!
        specialValueTypes.containsKey(this.name) -> specialValueTypes[this.name]!!
        strict -> propertyTypeOrNull(self, this.name) ?: unknownProperty(self, this.name)
        else -> {
            when (self.resolvedDefinition) {
                is StructuredType -> {
                    self.findAllResolvedPropertyOrNull(PropertyName(this.name))?.let { readTypeOf(it) } ?: run {
                        issues.error(_location, ExpressionsIssues.EXP_001_NO_PROPERTY, "Type '${self.typeName.value}' has no property '${this.name}'")
                        StdLibDefault.NothingType
                    }
                }

                else -> {
                    issues.error(_location, ExpressionsIssues.EXP_002_NOT_STRUCTURED, "Type '${self.typeName.value}' is not a structured type (data or interface), so it has no property '${this.name}'")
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
        if (null != self && self.resolvedDefinitionOrNull is StructuredType && null != self.findAllResolvedPropertyOrNull(PropertyName(st.name))) return null
        val names = mutableListOf(st.name)
        for ((i, p) in nav.parts.withIndex()) {
            if (p !is PropertyCall || p.asReference || p.propertyName.startsWith("$")) return null
            val td = lookup(names.joinToString(".").asPossiblyQualifiedName)
            if (td is EnumType) {
                return when {
                    p.propertyName in td.literals -> Pair(td.type(), i + 1)
                    else -> {
                        (enumLiteralIssues ?: issues).error(_location, ExpressionsIssues.EXP_003_NO_ENUM_LITERAL, "Enum type '${td.qualifiedName.value}' has no literal '${p.propertyName}'")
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
        // the arguments of a method call (and the bodies of lambda arguments) are evaluated where the navigation is, on 'self', not on the receiver
        val prevSelf = _navigationSelf
        _navigationSelf = self
        try {
            if (_narrowings.isNotEmpty()) narrowedTypeOrNull(this)?.let { return it }
            // 'Kind.literal'
            enumLiteralStartOrNull(this, self, { n -> null != variableTypeOrNull(n) || rootTypes.containsKey(n) || indexedRootTypes.containsKey(n) }, ::lookupTypeDefinitionOrNull)?.let { (t, used) ->
                return typeOfPartsFor(t, this.parts.drop(used))
            }
            if (st is RootExpression && null == variableTypeOrNull(st.name)) {
                val first = this.parts.firstOrNull()
                val indexed = indexedRootTypes[st.name]
                val index = literalIndexOrNull(first)
                val t = if (null != indexed && null != index) indexed(index) else null
                if (null != t) return typeOfPartsFor(t, this.parts.drop(1))
                // a root name that is a property of a 'self' with typed (indexed) properties
                if (self is TypeInstanceWithIndexedProperties && st.isSelf.not() && st.isNothing.not() && rootTypes.containsKey(st.name).not()) {
                    val (pt, consumed) = indexedPropertyTypeOrNull(self, st.name, first)
                    if (null != pt) return typeOfPartsFor(pt, this.parts.drop(consumed))
                }
            }
            if (st is RootExpression) noSelfErrorOrNull(st)?.let { return it }
            val start = when (st) {
                is RootExpression -> when {
                    null == variableTypeOrNull(st.name) && rootTypes.containsKey(st.name) -> rootTypes[st.name]
                    st.isNothing -> StdLibDefault.NothingType
                    st.isSelf -> self
                    strict -> st.typeOfRootExpressionFor(self)
                    // not strict: a variable (e.g. a lambda parameter) before a property of self
                    null != variableTypeOrNull(st.name) -> variableTypeOrNull(st.name)
                    else -> {
                        self.findAllResolvedPropertyOrNull(PropertyName(st.name))?.let { readTypeOf(it) }
                    }
                }

                // e.g. a literal, '(when { ... }).p', 'List(...).size', 'T() { ... }.p'
                else -> st.typeOfExpressionFor(self)
            }
            return when (start) {
                null -> StdLibDefault.NothingType
                else -> typeOfPartsFor(start, this.parts)
            }
        } finally {
            _navigationSelf = prevSelf
        }
    }

    /** EP52: the type of [nav] where a prefix of it (or a root name of self) is narrowed by an enclosing 'when (X.\$alternative)' option */
    private fun narrowedTypeOrNull(nav: NavigationExpression): TypeInstance? {
        for (n in nav.parts.size downTo 0) {
            val prefix = if (0 == n) nav.start else NavigationExpressionDefault(nav.start, nav.parts.take(n))
            val key = prefix.asString()
            val narrowed = narrowingOrNull(key, (nav.start as? RootExpression)?.name)?.type ?: continue
            return typeOfPartsFor(narrowed, nav.parts.drop(n))
        }
        val st = nav.start
        val selfNarrowed = narrowingOrNull("", null)?.type as? TypeInstanceWithIndexedProperties
        if (null != selfNarrowed && st is RootExpression && null == variableTypeOrNull(st.name) && st.isSelf.not() && st.isNothing.not()) {
            val (pt, consumed) = indexedPropertyTypeOrNull(selfNarrowed, st.name, nav.parts.firstOrNull())
            if (null != pt) return typeOfPartsFor(pt, nav.parts.drop(consumed))
        }
        return null
    }

    /**
     * EP52: the choice whose alternative is the subject of 'when (X.\$alternative)' (or 'when (\$alternative)'):
     * the key of X (see [_narrowings]) and its parse node, null if the subject is not that or X is not a typed choice
     */
    private fun alternativeSubjectOrNull(subject: Expression, self: TypeInstance): Pair<String, TypeInstanceWithIndexedProperties>? = when {
        subject is RootExpression && subject.name == ALTERNATIVE_NAME -> (selfNode ?: self as? TypeInstanceWithIndexedProperties)
            ?.takeIf { null != it.alternativeCount }?.let { Pair("", it) }

        subject is NavigationExpression && (subject.parts.lastOrNull() as? PropertyCall)?.let { it.propertyName == ALTERNATIVE_NAME && it.asReference.not() } == true -> {
            val prefix = if (1 == subject.parts.size) subject.start else NavigationExpressionDefault(subject.start, subject.parts.dropLast(1))
            (prefix.typeOfExpressionFor(self) as? TypeInstanceWithIndexedProperties)
                ?.takeIf { null != it.alternativeCount }?.let { Pair(prefix.asString(), it) }
        }

        else -> null
    }

    private fun literalIndexOrNull(part: NavigationPart?): Int? =
        (((part as? IndexOperation)?.indices?.singleOrNull() as? LiteralExpression)?.value as? Long)?.toInt()

    /**
     * the type of property [name] of [receiver] (with typed properties), and how many of the parts it consumes:
     * 'name[i]' (with [next] an index with a literal integer) is typed by index, consuming the index too
     */
    private fun indexedPropertyTypeOrNull(receiver: TypeInstanceWithIndexedProperties, name: String, next: NavigationPart?): Pair<TypeInstance?, Int> {
        val index = literalIndexOrNull(next)
        val it = if (null != index) receiver.indexedPropertyTypeOrNull(name, index) else null
        return when {
            null != it -> Pair(it, 1)
            else -> Pair(receiver.propertyTypeOrNull(name), 0)
        }
    }

    /** this type made nullable; an unresolved type (already reported) or a type parameter stays as it is if it cannot be */
    private fun TypeInstance.nullableIfResolved(): TypeInstance = when {
        this.isNullable -> this
        this is TypeParameterReference || this is TupleTypeInstance || null != this.resolvedDefinitionOrNull -> this.nullable()
        else -> this
    }

    /** the type of navigating [parts] from [start] */
    private fun typeOfPartsFor(start: TypeInstance, parts: List<NavigationPart>): TypeInstance {
        var acc: TypeInstance = start
        var i = 0
        while (i < parts.size) {
            val part = parts[i]
            if (acc is TypeInstanceWithIndexedProperties && part is IndexOperation) {
                val it = literalIndexOrNull(part)?.let { acc.indexTypeOrNull(it) }
                if (null != it) {
                    acc = if (acc.isNullable) it.nullableIfResolved() else it
                    i++
                    continue
                }
            }
            if (acc is TypeInstanceWithIndexedProperties && part is PropertyCall && part.asReference.not()) {
                val (pt, consumed) = indexedPropertyTypeOrNull(acc, part.propertyName, parts.getOrNull(i + 1))
                if (null != pt) {
                    acc = pt
                    i += 1 + consumed
                    continue
                }
            }
            // Q4 (David 25 Dec 2026): navigation on a nullable receiver gives a nullable result
            val receiverNullable = acc.isNullable && acc != StdLibDefault.NothingType
            acc = part.typeOfNavigationPartFor(acc)
            if (receiverNullable && acc != StdLibDefault.NothingType) acc = acc.nullableIfResolved()
            i++
        }
        return acc
    }

    /** the 'self' of the navigation whose parts are being typed, see [typeOfNavigationExpressionFor] */
    private var _navigationSelf: TypeInstance? = null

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
                    self.findAllResolvedPropertyOrNull(PropertyName(st.name))
                }
            }

            // the start is not a property (e.g. '(when { ... }).p'): no declaration
            else -> null
        }
        var acc = pd?.typeInstance
        expr.parts.forEach {
            when (it) {
                is PropertyCall -> {
                    pd = acc?.let { ti -> resolvedOrIssue(ti) }?.findAllResolvedPropertyOrNull(PropertyName(it.propertyName))
                    acc = pd?.typeInstance
                }
                // an index into a collection (e.g. 'a.b[0].c'): the element type, the last property stays the collection property
                is IndexOperation -> acc = indexedTypeOrNull(acc)
                else -> {
                    //everything else must be property calls or index operations
                    pd = null
                    acc = null
                }
            }
        }
        return pd
    }

    /**
     * DP44a (David 29 Dec 2026): the tuple field this navigation ends at, when its last step reads a field of a tuple type
     * ('target.dest' where 'target' holds a tuple, or 'dest' on a tuple, as in 'forall leg { property dest ... }'), else null
     */
    fun lastTupleFieldFor(expr: NavigationExpression, self: TypeInstance): TypeArgumentNamed? {
        val (front, last) = when {
            expr.parts.isEmpty() -> when (val st = expr.start) {
                is RootExpression -> if (st.isNothing || st.isSelf) return null else Pair(self, st.name)
                else -> return null
            }

            else -> {
                val lastPart = expr.parts.last() as? PropertyCall ?: return null
                val frontExpr = NavigationExpressionDefault(expr.start, expr.parts.dropLast(1))
                val frontType = when {
                    frontExpr.parts.isEmpty() -> (frontExpr.start as? RootExpression)?.let { r -> self.findAllResolvedPropertyOrNull(PropertyName(r.name))?.typeInstance }
                    else -> navigatedTypeOrNull(frontExpr, self)
                } ?: return null
                Pair(frontType, lastPart.propertyName)
            }
        }
        return (front as? TupleTypeInstance)?.typeArguments?.firstOrNull { it.name.value == last }
    }

    /** the type this navigation of properties and indexes gives on [self], or null (as [lastPropertyDeclarationFor]) */
    private fun navigatedTypeOrNull(expr: NavigationExpression, self: TypeInstance): TypeInstance? {
        val st = expr.start as? RootExpression ?: return null
        if (st.isNothing || st.isSelf) return null
        var acc: TypeInstance? = self.findAllResolvedPropertyOrNull(PropertyName(st.name))?.typeInstance
        expr.parts.forEach {
            acc = when (it) {
                is PropertyCall -> acc?.let { ti -> resolvedOrIssue(ti) }?.findAllResolvedPropertyOrNull(PropertyName(it.propertyName))?.typeInstance
                is IndexOperation -> indexedTypeOrNull(acc)
                else -> null
            }
        }
        return acc
    }

    /** the type, or null with an error issue if it does not resolve (e.g. a missing import) */
    private fun resolvedOrIssue(ti: TypeInstance): TypeInstance? = when (ti.resolvedDefinitionOrNull) {
        null -> {
            issues.error(_location, ExpressionsIssues.EXP_004_TYPE_NOT_FOUND, "Cannot resolve type '${ti.typeName.value}' in namespace '${ti.namespace.qualifiedName.value}'")
            null
        }

        else -> ti
    }

    fun PropertyCall.typeOfPropertyCallFor(self: TypeInstance?): TypeInstance {
        if (null != self && this.propertyName.startsWith("$").not() && specialValueTypes.containsKey(this.propertyName).not()) {
            onPropertyRead?.invoke(self, this.propertyName, this.asReference)
        }
        return typeOfPropertyCallInnerFor(self)
    }

    private fun PropertyCall.typeOfPropertyCallInnerFor(self: TypeInstance?): TypeInstance = when {
        this.asReference && null != self -> asReferenceType(self, this.propertyName, this.typeOfPropertyCallValueFor(self))
        else -> this.typeOfPropertyCallValueFor(self)
    }

    /**
     * '&p' / 'a.&p' on a property declared 'ref': std Reference<T> (a List of them for a collection property), T the declared (element) type.
     * On a property not declared 'ref': an error, the type is Nothing (EP35, David 2026-12-05).
     * Otherwise (no such property, already reported) the type of the value of p.
     */
    private fun asReferenceType(self: TypeInstance, name: String, valueType: TypeInstance): TypeInstance {
        // T-RefT (DP33a): 't.&a' on a tuple is the reference held by field 'a', which must be marked 'ref' (in every alternative of a union)
        val tuples = tupleAlternativesWith(self, name)
        if (null != tuples && tuples.isNotEmpty()) {
            val fields = tuples.map { tt -> tt.typeArguments.first { it.name.value == name } }
            return when {
                fields.all { it.characteristics.contains(PropertyCharacteristic.REFERENCE) } -> joinOf(fields.map { storedReferenceType(it.type) })
                else -> {
                    issues.error(_location, ExpressionsIssues.EXP_005_REF_OF_NOT_REF, "'&$name': field '$name' of the tuple type '${self.signature(contextNamespace, 0)}' is not marked 'ref', '&' gives the reference held by a field marked 'ref'")
                    StdLibDefault.NothingType
                }
            }
        }
        val pd = self.findAllResolvedPropertyOrNull(PropertyName(name))
        return when {
            null == pd -> valueType
            pd.isReference.not() -> {
                issues.error(_location, ExpressionsIssues.EXP_005_REF_OF_NOT_REF, "'&$name': property '$name' of '${self.typeName.value}' is not declared 'ref', '&' gives the reference of a 'ref' property")
                StdLibDefault.NothingType
            }
            // the reference has the declared type, not the type of a read before resolution (DP16a)
            pd.typeInstance.resolvedDefinitionOrNull is CollectionType -> {
                val el = pd.typeInstance.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                StdLibDefault.List.type(listOf(StdLibDefault.Reference.type(listOf(el.asTypeArgument)).asTypeArgument))
            }

            else -> StdLibDefault.Reference.type(listOf(pd.typeInstance.asTypeArgument))
        }
    }

    private fun PropertyCall.typeOfPropertyCallValueFor(self: TypeInstance?): TypeInstance = when {
        // the special property '.\$type' of every value
        // (A31, David 28 Dec 2026: of \$nothing it is \$nothing, so 'Type?'; a nullable receiver is made nullable by the navigation)
        PropertyCallDefault.TYPE == this.propertyName && null != self -> if (self == StdLibDefault.NothingType) StdLibDefault.Type.type().nullable() else StdLibDefault.Type.type()
        // identity design v5.1 rules 2, 6: '.\$identity', '.\$qualifiedIdentity', '.\$qualifiedPath' of every value, \$nothing when it has no identity
        PropertyCallDefault.IDENTITY == this.propertyName && null != self -> StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument)).nullable()
        PropertyCallDefault.QUALIFIED_IDENTITY == this.propertyName && null != self -> StdLibDefault.AnyType.nullable()
        PropertyCallDefault.QUALIFIED_PATH == this.propertyName && null != self -> StdLibDefault.List.type(listOf(StdLibDefault.String.asTypeArgument)).nullable()
        // RQ7 (David 23 Dec 2026): '.\$self' follows a type name only ('T.\$self'); after a value it is an ERROR
        PropertyCallDefault.SELF == this.propertyName && null != self -> {
            issues.error(_location, ExpressionsIssues.EXP_006_SELF_NOT_AFTER_TYPE, "'.\$self' follows a type name, here it follows a value of type '${self.signature(contextNamespace, 0)}'")
            StdLibDefault.NothingType
        }
        // RQ5 (David 23 Dec 2026): 'std.Type.definition' is a TypeDefinition where that type is visible
        STD_TYPE_DEFINITION == this.propertyName && null != self && self.resolvedDefinitionOrNull == StdLibDefault.Type -> typeDefinitionTypeOrError(self.isNullable)
        strict && specialValueTypes.containsKey(this.propertyName) -> specialValueTypes[this.propertyName]!!
        strict && null != self -> propertyTypeOrNull(self, this.propertyName) ?: unknownProperty(self, this.propertyName)
        else -> self?.let { tuplePropertyTypeOrNull(it, this.propertyName) }
            ?: self?.findAllResolvedPropertyOrNull(PropertyName(this.propertyName))?.let { readTypeOf(it) } ?: StdLibDefault.NothingType
    }

    /**
     * RQ5: the type of 'std.Type.definition', net.akehurst.language.types.api.TypeDefinition where it is visible from the context, else an ERROR
     */
    private fun typeDefinitionTypeOrError(nullable: Boolean): TypeInstance {
        // a qualified name: found in the context, else directly in the types domain
        val td = lookupTypeDefinitionOrNull(TYPE_DEFINITION_QUALIFIED_NAME) ?: typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(TYPE_DEFINITION_QUALIFIED_NAME)
        return when (td) {
            null -> {
                issues.error(_location, ExpressionsIssues.EXP_007_TYPE_DEFINITION_NOT_VISIBLE, "'.$STD_TYPE_DEFINITION' needs the type '${TYPE_DEFINITION_QUALIFIED_NAME.value}', which is not visible here")
                StdLibDefault.NothingType
            }
            else -> td.type(emptyList(), nullable)
        }
    }

    /**
     * the type of the named type argument [name] of a tuple type, null if [type] is not a tuple type or has no such argument;
     * T-Field (DP33a): a field marked 'ref' gives the referred object, of its referred type, nullable at each referred position
     * before or during resolution (DP28 U1)
     */
    private fun tuplePropertyTypeOrNull(type: TypeInstance, name: String): TypeInstance? = when (type) {
        is TupleTypeInstance -> type.typeArguments.firstOrNull { it.name.value == name }?.let { f ->
            if (refReadsBeforeResolution && f.characteristics.contains(PropertyCharacteristic.REFERENCE)) nullableAtReferredPositions(f.type) else f.type
        }
        else -> null
    }

    /** T-RefT (DP33a): the stored type of a field marked 'ref' of referred type [t]: Reference<T>, or a List of them for a collection */
    private fun storedReferenceType(t: TypeInstance): TypeInstance = when {
        t.resolvedDefinitionOrNull is CollectionType -> {
            val el = (if (t.resolvedDefinitionOrNull == StdLibDefault.Map) t.typeArguments.getOrNull(1) else t.typeArguments.firstOrNull())?.type ?: StdLibDefault.AnyType
            StdLibDefault.List.type(listOf(StdLibDefault.Reference.type(listOf(el.asTypeArgument)).asTypeArgument))
        }

        else -> StdLibDefault.Reference.type(listOf(t.notNullable().asTypeArgument), t.isNullable)
    }

    /** the tuple alternatives of [t] (a tuple type, or a union of them) that have a field [name], null if [t] holds no tuple type */
    private fun tupleAlternativesWith(t: TypeInstance, name: String): List<TupleTypeInstance>? = when {
        t is TupleTypeInstance -> listOf(t).filter { tt -> tt.typeArguments.any { it.name.value == name } }
        t.resolvedDefinitionOrNull is UnionType -> UnionTypes.normalise(listOf(t)).first.filterIsInstance<TupleTypeInstance>()
            .takeIf { it.isNotEmpty() }?.filter { tt -> tt.typeArguments.any { it.name.value == name } }
        else -> null
    }

    fun MethodCall.typeOfMethodCallFor(self: TypeInstance?): TypeInstance = when {
        strict && null != self -> typeOfMethodCallStrict(self)
        METHOD_TO_ENUM == this.methodName && 1 == this.typeArguments.size -> {
            // strong typing, also when not strict: 'toEnum' is a method of String, so a receiver of a known other type (e.g. already the enum) is an ERROR
            if (null != self && self.resolvedDefinitionOrNull is EnumType) {
                issues.error(_location, ExpressionsIssues.EXP_008_TO_ENUM_NOT_ON_STRING, "'$METHOD_TO_ENUM' is a method of String, not of '${self.typeName.value}'")
            }
            this.typeArguments[0].typeOfTypeReference().takeIf { it.resolvedDefinitionOrNull is EnumType }?.nullable() ?: StdLibDefault.NothingType
        }
        // DP1a: a call on a union receiver is typed alternative by alternative
        null != self && self.resolvedDefinitionOrNull is UnionType -> typeOfMethodCallStrict(self)
        // a lambda argument is typed as in strict mode (its parameter, 'map'/'flatMap' results), without the strict issues
        null != self && self != StdLibDefault.NothingType && this.arguments.any { it is LambdaExpression }
                && null != self.findAllResolvedMethodOrNull(MethodName(this.methodName)) -> typeOfMethodCallStrict(self)
        else -> {
            val meth = self?.findAllResolvedMethodOrNull(MethodName(this.methodName))
            // strong typing (EP14, EP63), also when not strict: a receiver of a known type must have the method (e.g. 'm.get(k)' on a Map, use 'm[k]')
            val selfDef = self?.resolvedDefinitionOrNull
            if (null == meth && null != selfDef && StdLibDefault.NothingType.resolvedDefinitionOrNull != selfDef && StdLibDefault.AnyType.resolvedDefinitionOrNull != selfDef) {
                issues.error(_location, ExpressionsIssues.EXP_009_NO_METHOD, "Type '${self?.typeName?.value}' has no method '${this.methodName}'")
            }
            meth?.let { checkArgumentCount(it) }
            meth?.returnType ?: StdLibDefault.NothingType
        }
    }

    /** EP66 (David 2026-12-16): strong typing, the number of arguments must fit the method's parameters (a parameter with a default value may be left out) */
    private fun MethodCall.checkArgumentCount(meth: MethodDefinition) {
        val max = meth.parameters.size
        // DP32.10a: a redefinition inherits the default of the first declaration
        val required = meth.parameters.indices.count { meth.parameterHasDefault(it).not() }
        val given = this.arguments.size
        if (given < required || given > max) {
            val expected = if (required == max) "$max" else "$required to $max"
            issues.error(_location, ExpressionsIssues.EXP_010_METHOD_ARGUMENT_COUNT, "Method '${this.methodName}' takes $expected argument(s), $given given")
        }
        // DP32.9: the parameters with a default that this call leaves out, of the method as declared
        onLeftOut?.let { leftOut ->
            val declared = (meth as? net.akehurst.language.types.api.MethodDefinitionResolved)?.original ?: meth
            for (i in given until max) if (declared.parameterHasDefault(i)) leftOut(declared, i)
        }
    }

    /**
     * A20 (David 28 Dec 2026): each argument that is not a lambda must conform to its parameter's type (type parameters of the receiver substituted,
     * e.g. 'contains(element: E)' of a List<Integer> takes an Integer), as for a function call; an absent value (\$nothing) or a type that is not
     * found (already reported) is not checked
     */
    private fun MethodCall.checkArgumentTypes(meth: MethodDefinition, argTypes: List<TypeInstance>) {
        this.arguments.zip(argTypes).zip(meth.parameters) { (arg, at), p ->
            val pt = p.typeInstance
            when {
                arg is LambdaExpression || pt.resolvedDefinitionOrNull == StdLibDefault.Lambda -> Unit
                StdLibDefault.NothingType == at || null == at.resolvedDefinitionOrNull || null == pt.resolvedDefinitionOrNull -> Unit
                isUnmarkedTupleOnly(at, pt) -> issues.error(_location, ExpressionsIssues.EXP_038_TUPLE_UNMARKED, unmarkedTupleMessage("Argument '${p.name.value}' of method '${this.methodName}'", pt, at))
                fitsStore(at, pt).not() -> issues.error(
                    _location, ExpressionsIssues.EXP_026_VALUE_TYPE,
                    "Argument '${p.name.value}' of method '${this.methodName}' has type '${pt.signature(contextNamespace, 0)}' but the value has type '${at.signature(contextNamespace, 0)}'"
                )
            }
        }
    }

    /**
     * The return type of the method; a lambda argument is typed with its parameter of the element type of a collection [self] (else Any),
     * 'map' gives a List of the lambda's type, 'flatMap' a List of the element type of the lambda's type.
     */
    private fun MethodCall.typeOfMethodCallStrict(self: TypeInstance): TypeInstance {
        if (self == StdLibDefault.NothingType) return StdLibDefault.NothingType
        unionAlternativesOrNull(self)?.let { return typeOfMethodCallOnUnion(self, it) }
        val meth = self.findAllResolvedMethodOrNull(MethodName(this.methodName))
        if (null == meth) {
            issues.error(_location, ExpressionsIssues.EXP_009_NO_METHOD, "Type '${self.typeName.value}' has no method '${this.methodName}'")
            return StdLibDefault.NothingType
        }
        onMethodCall?.invoke(self, meth)
        if (METHOD_TO_ENUM == this.methodName) return typeOfToEnum()
        checkArgumentCount(meth)
        if (this.typeArguments.isNotEmpty()) {
            issues.error(_location, ExpressionsIssues.EXP_011_METHOD_TYPE_ARGUMENTS, "Method '${this.methodName}' takes no type arguments")
        }
        val elementType = elementTypeOfReceiver(self)
        // the arguments are evaluated on the 'self' of the navigation, not on the receiver [self]
        val argSelf = _navigationSelf ?: self
        if (METHOD_FOLD_RIGHT == this.methodName) typeOfFoldRightOrNull(elementType, argSelf)?.let { return it }
        val errorsBefore = issues.raisedCount(LanguageIssueKind.ERROR)
        val argTypes = this.arguments.mapIndexed { argIndex, arg ->
            when (arg) {
                is LambdaExpression -> {
                    // EP50: a lambda with no parameter has the implicit parameter 'it'
                    _variables.add(arg.variables.ifEmpty { listOf("it") }.associateWith { elementType })
                    try {
                        arg.expression.typeOfExpressionFor(argSelf)
                    } finally {
                        _variables.removeAt(_variables.lastIndex)
                    }
                }

                else -> arg.typeOfExpressionAgainst(argSelf, meth.parameters.getOrNull(argIndex)?.typeInstance)
            }
        }
        checkArgumentTypes(meth, argTypes)
        val lambdaType = lambdaTypeOf(argTypes)
        if (null != lambdaType && this.methodName == METHOD_FILTER && strict) checkCondition(lambdaType, "the lambda of 'filter'", errorsBefore)
        return methodResultType(self, meth, elementType, argTypes, lambdaType, errorsBefore)
    }

    /** the type of the (first) lambda argument, from the types of the arguments */
    private fun MethodCall.lambdaTypeOf(argTypes: List<TypeInstance>): TypeInstance? =
        this.arguments.indexOfFirst { it is LambdaExpression }.let { if (it < 0) null else argTypes[it] }
            // not strict: a body that cannot be typed (\$nothing) is not known, so Any
            ?.let { if (!strict && it == StdLibDefault.NothingType) StdLibDefault.AnyType else it }

    /** the element type seen by a lambda argument of a method of [self]: the element of a collection (a Pair for a Map), else Any */
    private fun elementTypeOfReceiver(self: TypeInstance): TypeInstance = when (self.resolvedDefinitionOrNull) {
        // a Map is a Collection of Pairs (AG1, David 2026-12-09)
        StdLibDefault.Map -> StdLibDefault.Pair.type(self.typeArguments.take(2).ifEmpty { listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument) })
        is CollectionType -> self.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
        else -> StdLibDefault.AnyType
    }

    /**
     * DP1a + DP15 B3 (David 28 Dec 2026): a method call on a union receiver. Every alternative must have the method; each argument is typed once
     * and checked against the parameter of every alternative; a lambda's parameter has the join of the alternatives' element types;
     * the result is the join of the alternatives' results.
     */
    private fun MethodCall.typeOfMethodCallOnUnion(self: TypeInstance, alternatives: List<TypeInstance>): TypeInstance {
        val alts = alternatives.map { it.notNullable() }
        val meths = alts.map { alt -> Pair(alt, alt.findAllResolvedMethodOrNull(MethodName(this.methodName))) }
        val missing = meths.firstOrNull { null == it.second }
        if (null != missing) {
            issues.error(
                _location, ExpressionsIssues.EXP_009_NO_METHOD,
                "Type '${self.signature(contextNamespace, 0)}' has no method '${this.methodName}': its alternative '${missing.first.signature(contextNamespace, 0)}' has none"
            )
            return StdLibDefault.NothingType
        }
        meths.forEach { checkArgumentCount(it.second!!) }
        // DP32.10a (David 29 Dec 2026): an argument may be left out only if every alternative takes its default from the same first declaration
        val given = this.arguments.size
        val fewest = meths.minOf { it.second!!.parameters.size }
        for (i in given until fewest) {
            val decls = meths.map { it.second!!.firstDeclarationsOfDefault(i) }
            if (decls.all { it.isEmpty() }) continue
            if (decls.any { it.size != 1 } || decls.map { it.single() }.distinct().size != 1) {
                val pn = meths.first().second!!.parameters[i].name.value
                issues.error(
                    _location, ExpressionsIssues.EXP_037_UNION_CALL_DEFAULT,
                    "Argument '$pn' of method '${this.methodName}' on '${self.signature(contextNamespace, 0)}' is left out, but the alternatives take its default from different declarations"
                )
            }
        }
        if (this.typeArguments.isNotEmpty()) {
            issues.error(_location, ExpressionsIssues.EXP_011_METHOD_TYPE_ARGUMENTS, "Method '${this.methodName}' takes no type arguments")
        }
        val elementType = joinOf(alts.map { elementTypeOfReceiver(it) })
        val argSelf = _navigationSelf ?: self
        val errorsBefore = issues.raisedCount(LanguageIssueKind.ERROR)
        val argTypes = this.arguments.map { arg ->
            when (arg) {
                is LambdaExpression -> {
                    _variables.add(arg.variables.ifEmpty { listOf("it") }.associateWith { elementType })
                    try {
                        arg.expression.typeOfExpressionFor(argSelf)
                    } finally {
                        _variables.removeAt(_variables.lastIndex)
                    }
                }

                else -> arg.typeOfExpressionFor(argSelf)
            }
        }
        meths.forEach { checkArgumentTypes(it.second!!, argTypes) }
        val lambdaType = lambdaTypeOf(argTypes)
        if (null != lambdaType && this.methodName == METHOD_FILTER && strict) checkCondition(lambdaType, "the lambda of 'filter'", errorsBefore)
        return joinOf(meths.map { (alt, meth) -> methodResultType(alt, meth!!, elementTypeOfReceiver(alt), argTypes, lambdaType, errorsBefore) })
    }

    /** the result type of [meth] called on [self] (not a union) with arguments of types [argTypes] */
    private fun MethodCall.methodResultType(
        self: TypeInstance, meth: MethodDefinition, elementType: TypeInstance, argTypes: List<TypeInstance>, lambdaType: TypeInstance?, errorsBefore: Int
    ): TypeInstance {
        return when {
            null != lambdaType && this.methodName == "map" -> StdLibDefault.List.type(listOf(lambdaType.asTypeArgument))
            null != lambdaType && this.methodName == "flatMap" -> {
                val et = when (lambdaType.resolvedDefinitionOrNull) {
                    is CollectionType -> lambdaType.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType
                    else -> lambdaType
                }
                StdLibDefault.List.type(listOf(et.asTypeArgument))
            }

            // Q7: a 'filter' predicate must give a Boolean (checked by the caller)
            null != lambdaType && this.methodName == METHOD_FILTER -> typeOfFilter(meth, elementType)
            // EP78: 'c.plus(d)' is the '+' operator, so typed as it is
            METHOD_PLUS == this.methodName && 1 == argTypes.size && self.resolvedDefinitionOrNull is CollectionType -> typeOfInfixOperator(self, "+", argTypes[0])
            this.methodName in AGGREGATE_METHODS && self.resolvedDefinitionOrNull is CollectionType -> typeOfAggregate(meth.returnType, elementType, lambdaType, errorsBefore)
            METHOD_RESOLVED == this.methodName && self.resolvedDefinitionOrNull is CollectionType -> typeOfResolved(self) ?: meth.returnType
            else -> meth.returnType
        }
    }

    /**
     * Filter narrowing (David 30 Dec 2026): 'c.filter({ x -> b })' is List<N> when b being true narrows x itself to N, by 'x is T',
     * 'x != \$nothing', '\$nothing != x' or an 'and' of these (DP49.3); otherwise the method's own result, List<E>.
     * [elementType] is E, the element type of the receiver (a Pair for a Map); on a union receiver the caller gives each alternative's E.
     */
    private fun MethodCall.typeOfFilter(meth: MethodDefinition, elementType: TypeInstance): TypeInstance {
        val lambda = this.arguments.firstOrNull { it is LambdaExpression } as LambdaExpression? ?: return meth.returnType
        val x = lambda.variables.firstOrNull() ?: "it"
        val narrowed = filterNarrowedType(lambda.expression, x, elementType)
        return if (narrowed == elementType) meth.returnType else StdLibDefault.List.type(listOf(narrowed.asTypeArgument))
    }

    /** the type of the lambda parameter [x], of type [current] before, where [condition] is true; only a narrowing of [x] itself counts */
    private fun filterNarrowedType(condition: Expression, x: String, current: TypeInstance): TypeInstance {
        fun isX(e: Expression) = e is RootExpression && e.name == x && e.asReference.not() && e.isNothing.not() && e.isSelf.not()
        fun isNothing(e: Expression) = e is RootExpression && e.isNothing
        val grouped = (condition as? InfixExpression)?.groupedByPrecedence ?: condition
        return when {
            grouped is TypeTestExpression && isX(grouped.expression) -> {
                val target = grouped.targetType.typeOfTypeReference()
                when {
                    null == target.resolvedDefinitionOrNull -> current
                    current != StdLibDefault.NothingType && current.conformsTo(target) -> current
                    else -> target
                }
            }

            grouped is InfixExpression && 1 == grouped.operators.size -> {
                val lhs = grouped.expressions[0]
                val rhs = grouped.expressions[1]
                when (grouped.operators[0]) {
                    "and" -> filterNarrowedType(rhs, x, filterNarrowedType(lhs, x, current))
                    "!=" -> when {
                        (isX(lhs) && isNothing(rhs)) || (isNothing(lhs) && isX(rhs)) -> if (current.isNullable) current.notNullable() else current
                        else -> current
                    }

                    else -> current
                }
            }

            else -> current
        }
    }

    /**
     * DP7a, DP21 (David 28 Dec 2026): 'c.resolved()' on C<Reference<T>> or C<Reference<T>?> is C<T>; on Map<K, Reference<T>> (or Reference<T>?) it is Map<K, T>.
     * An ERROR (null) for other element types.
     */
    private fun typeOfResolved(self: TypeInstance): TypeInstance? {
        val cd = self.resolvedDefinitionOrNull as CollectionType
        val isMap = cd.conformsTo(StdLibDefault.Map)
        val refArg = (if (isMap) self.typeArguments.getOrNull(1) else self.typeArguments.firstOrNull())?.type
        val target = refArg?.takeIf { it.resolvedDefinitionOrNull == StdLibDefault.Reference }?.typeArguments?.firstOrNull()?.type
        if (null == target) {
            issues.error(
                _location, ExpressionsIssues.EXP_009_NO_METHOD,
                "Method 'resolved' is for a Collection of References or a Map with Reference values, '${self.signature(contextNamespace, 0)}' is not one: read the references with '&', e.g. 'x.&items.resolved()'"
            )
            return null
        }
        return when {
            isMap -> cd.type(listOf(self.typeArguments[0], target.notNullable().asTypeArgument), self.isNullable)
            else -> cd.type(listOf(target.notNullable().asTypeArgument), self.isNullable)
        }
    }

    /**
     * EP72 (David 2026-12-18): 'foldRight(initial, { e, acc -> body })' on a collection of E has the type R, the least type with
     * R = join(type of initial, type of body with acc: R): starting from the type of initial, the body is typed again
     * until R no longer changes (Any if it has not settled after [FOLD_TYPING_MAX_PASSES]). Only the last pass reports issues.
     * Null if the arguments are not an initial value and a lambda with two parameters (the issues of that are reported elsewhere).
     */
    private fun MethodCall.typeOfFoldRightOrNull(elementType: TypeInstance, argSelf: TypeInstance): TypeInstance? {
        val lambda = this.arguments.getOrNull(1) as? LambdaExpression ?: return null
        if (2 != this.arguments.size || 2 != lambda.variables.size) return null
        val initial = this.arguments[0].typeOfExpressionFor(argSelf)
        fun bodyType(acc: TypeInstance): TypeInstance {
            _variables.add(mapOf(lambda.variables[0] to elementType, lambda.variables[1] to acc))
            return try {
                lambda.expression.typeOfExpressionFor(argSelf)
            } finally {
                _variables.removeAt(_variables.lastIndex)
            }
        }
        fun join(a: TypeInstance, b: TypeInstance) = if (a == b) a else a.join(b)
        // the passes before the last are typed without keeping their issues (acc may not yet have its final type)
        val kept = issues.all.toSet()
        val keptEnum = enumLiteralIssues?.all?.toSet()
        var r = initial
        var settled = false
        for (pass in 1..FOLD_TYPING_MAX_PASSES) {
            val next = join(r, bodyType(r))
            if (next == r) {
                settled = true
                break
            }
            r = next
        }
        issues.clear()
        issues.addAll(kept)
        if (null != keptEnum) {
            enumLiteralIssues?.clear()
            enumLiteralIssues?.addAll(keptEnum)
        }
        if (settled.not()) r = StdLibDefault.AnyType
        return join(r, bodyType(r))
    }

    /**
     * Collection aggregates: the result type follows the type of the lambda (an ERROR where the lambda's type does not fit):
     * groupBy -> Map<K, List<E>>; count -> Integer (lambda Boolean, or no argument); sum -> Integer or Real;
     * average -> Real?; min/max -> the lambda's type (Integer, Real, String or Timestamp), nullable; sortedBy(Descending) -> List<E>.
     */
    private fun MethodCall.typeOfAggregate(declaredReturnType: TypeInstance, elementType: TypeInstance, lambdaType: TypeInstance?, errorsBefore: Int): TypeInstance {
        val name = this.methodName
        val lambdaOptional = METHOD_COUNT == name
        when {
            this.arguments.size > 1 || (this.arguments.isEmpty() && lambdaOptional.not()) || (1 == this.arguments.size && null == lambdaType) -> {
                issues.error(_location, ExpressionsIssues.EXP_012_LAMBDA_ARGUMENT_COUNT, "Method '$name' takes ${if (lambdaOptional) "0 or 1" else "1"} lambda argument")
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
            issues.error(_location, ExpressionsIssues.EXP_013_LAMBDA_RESULT_TYPE, "Method '$name': the lambda must give $expected, it gives '${lambdaType.signature(contextNamespace, 0)}'")
            return StdLibDefault.NothingType
        }
        return when (name) {
            METHOD_GROUP_BY -> StdLibDefault.Map.type(listOf(lambdaType.asTypeArgument, StdLibDefault.List.type(listOf(elementType.asTypeArgument)).asTypeArgument))
            // Q7: the lambda is a predicate, it must give a Boolean (not a Boolean?)
            METHOD_COUNT -> if (isNothing || null != oneOf(StdLibDefault.Boolean)) declaredReturnType.also { if (strict) checkCondition(lambdaType, "the lambda of 'count'", errorsBefore) } else wrongLambda("a Boolean")
            METHOD_SUM -> when {
                // A18a (David 28 Dec 2026): nullable exactly when the lambda's type is, a lambda typed Nothing gives \$nothing
                isNothing -> StdLibDefault.Integer.nullable()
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
            issues.error(_location, ExpressionsIssues.EXP_014_TO_ENUM_TYPE_ARGUMENT, "Method '$METHOD_TO_ENUM' needs the enum type as its one type argument")
            return StdLibDefault.NothingType
        }
        this.arguments.forEach { it.typeOfExpressionFor(StdLibDefault.AnyType) } // for their issues
        if (this.arguments.isNotEmpty()) {
            issues.error(_location, ExpressionsIssues.EXP_015_TO_ENUM_ARGUMENTS, "Method '$METHOD_TO_ENUM' takes no arguments")
        }
        val t = resolvedOrIssue(this.typeArguments[0].typeOfTypeReference()) ?: return StdLibDefault.NothingType
        return when (t.resolvedDefinition) {
            is EnumType -> t.nullable()
            else -> {
                issues.error(_location, ExpressionsIssues.EXP_016_TO_ENUM_NOT_ENUM_TYPE, "The type argument of '$METHOD_TO_ENUM' must be an enum type, '${t.typeName.value}' is not")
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
        // the properties of a tuple are its named type arguments
        is TupleType -> tuplePropertyTypeOrNull(type, name)
        is UnionType -> {
            val alts = td.alternatives.map { propertyTypeOrNull(it, name) }
            when {
                alts.isEmpty() || alts.any { null == it } -> null
                alts.map { it!!.signature(null, 0).removeSuffix("?") }.toSet().size == 1 -> alts.firstOrNull { it!!.isNullable } ?: alts.first()
                else -> joinOf(alts.map { it!! })
            }
        }

        else -> type.findAllResolvedPropertyOrNull(PropertyName(name))?.let { readTypeOf(it) }
    }

    /** an error (strict), unless [self] is '\$nothing' (EP7: navigation on an absent value gives '\$nothing') */
    private fun unknownProperty(self: TypeInstance, name: String): TypeInstance {
        if (self != StdLibDefault.NothingType) {
            issues.error(_location, ExpressionsIssues.EXP_001_NO_PROPERTY, "Type '${self.typeName.value}' has no property '$name'")
        }
        return StdLibDefault.NothingType
    }

    /**
     * C11 (David 28 Dec 2026, replaces EP63's 'V?'): a Map is indexed by key, 'm[k]' is the value for the key, 'V'
     * (a missing key fails the evaluation, 'm.getOrNothing(k)' gives 'V?'); the key must conform to the Map's key type.
     * Other collections are indexed by position and give the element type.
     */
    fun IndexOperation.typeOfIndexOperationFor(self: TypeInstance?): TypeInstance = when {
        null == self -> StdLibDefault.NothingType
        // DP1a (David 28 Dec 2026): on a union receiver every alternative must be indexable with the index, the type is the join of the results
        self.resolvedDefinitionOrNull is UnionType -> {
            val alts = unionAlternativesOrNull(self)!!
            joinOf(alts.map { this.typeOfIndexOperationFor(it.notNullable()) })
        }
        StdLibDefault.Map == self.resolvedDefinitionOrNull -> {
            val keyType = self.typeArguments.getOrNull(0)?.type
            val valueType = self.typeArguments.getOrNull(1)?.type
            if (null != keyType && 1 == this.indices.size) {
                // the index is evaluated on the 'self' of the navigation, not on the Map
                val indexType = this.indices[0].typeOfExpressionFor(_navigationSelf ?: self)
                if (StdLibDefault.NothingType != indexType && indexType.conformsTo(keyType).not()) {
                    issues.error(_location, ExpressionsIssues.EXP_017_MAP_KEY_TYPE, "Index value of type '${indexType.signature(null, 0)}' does not conform to the Map key type '${keyType.signature(null, 0)}'")
                }
            }
            valueType ?: StdLibDefault.NothingType
        }

        // A20 (David 28 Dec 2026): a List is indexed by an Integer position; other values cannot be indexed (static ERRORs)
        self == StdLibDefault.NothingType || null == self.resolvedDefinitionOrNull -> StdLibDefault.NothingType
        self.resolvedDefinition.conformsTo(StdLibDefault.List) -> {
            if (1 == this.indices.size) {
                val indexType = this.indices[0].typeOfExpressionFor(_navigationSelf ?: self)
                if (StdLibDefault.NothingType != indexType && null != indexType.resolvedDefinitionOrNull && indexType.conformsTo(StdLibDefault.Integer).not()) {
                    issues.error(_location, ExpressionsIssues.EXP_033_LIST_INDEX_TYPE, "A List index must be an 'Integer', it has type '${indexType.signature(contextNamespace, 0)}'")
                }
            }
            self.typeArguments.firstOrNull()?.type ?: StdLibDefault.NothingType
        }

        self.resolvedDefinition == StdLibDefault.AnyType.resolvedDefinitionOrNull -> StdLibDefault.NothingType
        else -> {
            issues.error(_location, ExpressionsIssues.EXP_034_NOT_INDEXABLE, "A value of type '${self.signature(contextNamespace, 0)}' cannot be indexed, only a List (by position) or a Map (by key)")
            StdLibDefault.NothingType
        }
    }

    /** the type of the value given by an index into [self] (the Map value type, else the element type), null if unknown */
    private fun indexedTypeOrNull(self: TypeInstance?): TypeInstance? = when {
        null == self -> null
        StdLibDefault.Map == self.resolvedDefinitionOrNull -> self.typeArguments.getOrNull(1)?.type
        else -> self.typeArguments.firstOrNull()?.type
    }

    fun WithExpression.typeOfWithExpressionFor(self: TypeInstance): TypeInstance {
        val ctxType = this.withContext.typeOfExpressionFor(self)
        // inside 'with', 'self' is the context: the root types given for the outer 'self' (e.g. 'child[i]' of an asm-transform rule)
        // and its narrowings do not apply
        val prevRootTypes = rootTypes
        val prevIndexedRootTypes = indexedRootTypes
        val prevSelfNode = selfNode
        val prevNarrowings = _narrowings.toList()
        rootTypes = emptyMap()
        indexedRootTypes = emptyMap()
        selfNode = null
        _narrowings.clear()
        try {
            // A22 (David 28 Dec 2026): 'with(e1) e2' is \$nothing when e1 is, so its type is nullable when the type of e1 is;
            // e2 is typed with the non-nullable type of e1 as 'self'
            return when {
                ctxType == StdLibDefault.NothingType -> {
                    this.expression.typeOfExpressionFor(ctxType) // for its issues
                    StdLibDefault.NothingType
                }

                ctxType.isNullable && null != ctxType.resolvedDefinitionOrNull -> this.expression.typeOfExpressionFor(ctxType.notNullable()).nullableIfResolved()
                else -> this.expression.typeOfExpressionFor(ctxType)
            }
        } finally {
            rootTypes = prevRootTypes
            indexedRootTypes = prevIndexedRootTypes
            selfNode = prevSelfNode
            _narrowings.clear()
            _narrowings.addAll(prevNarrowings)
        }
    }

    fun WhenExpression.typeOfWhenExpressionFor(self: TypeInstance): TypeInstance {
        val subj = this.subject
        if (null != subj) subj.typeOfExpressionFor(self) // for its issues
        if (strict) this.options.forEach {
            val errorsBefore = issues.raisedCount(LanguageIssueKind.ERROR)
            val ct = it.condition.typeOfExpressionFor(self) // for its issues
            // Q7: without a subject each option's condition must be a Boolean (with a subject the options are values compared to it)
            if (null == subj) checkCondition(ct, "the condition of a 'when' option", errorsBefore)
        }
        // EP52 (David 2026-12-10): in 'when (X.\$alternative) { k -> e }', X is narrowed to alternative k of its choice inside e
        val alternativeSubject = subj?.let { alternativeSubjectOrNull(it, self) }
        val opts = this.options.map { opt ->
            val k = ((opt.condition as? LiteralExpression)?.value as? Long)?.toInt()
            val narrowed = when {
                null == alternativeSubject || null == k -> null
                else -> {
                    val count = alternativeSubject.second.alternativeCount!!
                    if (k < 0 || k >= count) {
                        issues.error(_location, ExpressionsIssues.EXP_018_NOT_AN_ALTERNATIVE, "'$k' is not an alternative of the choice '${alternativeSubject.first.ifEmpty { ALTERNATIVE_NAME }}', it has $count alternatives (0..${count - 1})")
                    }
                    alternativeSubject.second.alternativeOrNull(k)
                }
            }
            when {
                null != narrowed -> withNarrowings(listOf(Narrowing(alternativeSubject!!.first, narrowed, _variables.size))) { opt.expression.typeOfExpressionFor(self) }
                // EP69 (David 2026-12-18): in 'when { X.\$alternative == k -> e }' (also as an operand of 'and'), X is narrowed to alternative k inside e
                null == subj -> withNarrowings(conditionNarrowings(opt.condition, self, true)) { opt.expression.typeOfExpressionFor(self) }
                else -> opt.expression.typeOfExpressionFor(self)
            }
        } + when (subj) {
            null -> withNarrowings(placeElseNarrowings(this.options)) { this.elseOption.expression.typeOfExpressionFor(self) }
            else -> this.elseOption.expression.typeOfExpressionFor(self)
        }
        // Q4 (David 25 Dec 2026): a '\$nothing' option makes the type nullable (joinOf: Nothing and T give T?)
        return joinOf(opts)
    }

    /**
     * DP49 (Part IV, rule for an '||' rule): the 'else' of a 'when' whose options' conditions are exactly 'R[k] != \$nothing' (or '\$nothing != R[k]'),
     * R an indexed root name ('\$ambiguity', see [indexedRootTypes]), for all places k of R but one narrows that last place to non-nullable,
     * since at least one place holds a reading. Otherwise (an 'and', another condition, two places left) it narrows nothing.
     */
    private fun placeElseNarrowings(options: List<WhenOption>): List<Narrowing> {
        fun placeTestOrNull(condition: Expression): Pair<String, Int>? {
            val c = ((condition as? InfixExpression)?.groupedByPrecedence ?: condition) as? InfixExpression ?: return null
            if (1 != c.operators.size || "!=" != c.operators[0]) return null
            fun isNothing(e: Expression) = e is RootExpression && e.isNothing
            val place = when {
                isNothing(c.expressions[1]) -> c.expressions[0]
                isNothing(c.expressions[0]) -> c.expressions[1]
                else -> return null
            } as? NavigationExpression ?: return null
            val root = place.start as? RootExpression ?: return null
            if (root.asReference || indexedRootTypes.containsKey(root.name).not() || null != variableTypeOrNull(root.name)) return null
            val index = place.parts.singleOrNull() as? IndexOperation ?: return null
            val k = ((index.indices.singleOrNull() as? LiteralExpression)?.value as? Long)?.toInt() ?: return null
            return Pair(root.name, k)
        }
        if (options.isEmpty()) return emptyList()
        val tests = options.map { placeTestOrNull(it.condition) ?: return emptyList() }
        val name = tests.map { it.first }.distinct().singleOrNull() ?: return emptyList()
        val places = indexedRootTypes[name]!!
        val count = generateSequence(0) { it + 1 }.takeWhile { null != places(it) }.count()
        val tested = tests.map { it.second }.toSet()
        if (tested.any { it !in 0 until count }) return emptyList()
        val last = (0 until count).filterNot { it in tested }.singleOrNull() ?: return emptyList()
        val placeType = places(last)!!
        if (placeType.isNullable.not()) return emptyList()
        val key = NavigationExpressionDefault(
            RootExpressionDefault(name),
            listOf(IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, last.toLong()))))
        ).asString()
        return listOf(Narrowing(key, placeType.notNullable(), _variables.size))
    }

    /**
     * Q7 (David 25 Dec 2026): a condition ('when' options, '? :', 'filter'/'count' predicates) must be a Boolean;
     * a Boolean? (three-valued) is an ERROR whose hint is 'c == true' (\$nothing is then false).
     * A24 (David 28 Dec 2026): a condition typed Nothing (always \$nothing) is the same ERROR, unless its typing reported an ERROR
     * (an ERROR raised since [errorsBefore], e.g. an unknown property, which gives Nothing).
     */
    private fun checkCondition(t: TypeInstance, what: String, errorsBefore: Int) {
        when {
            // not known (e.g. an unknown property, already reported)
            t == StdLibDefault.NothingType && issues.raisedCount(LanguageIssueKind.ERROR) > errorsBefore -> Unit
            t == StdLibDefault.NothingType -> issues.error(
                _location,
                ExpressionsIssues.EXP_019_CONDITION_NULLABLE_BOOLEAN,
                "The type of $what is 'Nothing' (it is always \$nothing), a condition must be a 'Boolean'"
            )
            null == t.resolvedDefinitionOrNull -> Unit
            t.conformsTo(StdLibDefault.Boolean) -> Unit
            t.conformsTo(StdLibDefault.Boolean.nullable()) -> issues.error(
                _location,
                ExpressionsIssues.EXP_019_CONDITION_NULLABLE_BOOLEAN,
                "The type of $what is '${t.signature(contextNamespace, 0)}', a condition must be a 'Boolean'"
            )
            else -> issues.error(
                _location, ExpressionsIssues.EXP_020_CONDITION_NOT_BOOLEAN,
                "The type of $what is '${t.signature(contextNamespace, 0)}', a condition must be a 'Boolean'"
            )
        }
    }

    /** the type given by [typing] with [narrowings] added to the enclosing narrowings (EP52, EP69) */
    private fun <T> withNarrowings(narrowings: List<Narrowing>, typing: () -> T): T {
        _narrowings.addAll(narrowings)
        try {
            return typing()
        } finally {
            repeat(narrowings.size) { _narrowings.removeAt(_narrowings.lastIndex) }
        }
    }

    /**
     * EP69: the narrowings that [condition] being true gives: 'X.\$alternative == k' (or 'k == X.\$alternative')
     * narrows X to alternative k of its choice; 'a and b' gives those of a and of b (b typed with those of a).
     * An out of range k is an ERROR when [report] is true.
     * IS1: 'X is T' narrows X to T (X a root name or a navigation), unless X already has a type that conforms to T.
     * DP49.3 (David 29 Dec 2026): 'X != \$nothing' (or '\$nothing != X') narrows X to its non-nullable type, see [nothingTestNarrowings].
     */
    private fun conditionNarrowings(condition: Expression, self: TypeInstance, report: Boolean): List<Narrowing> {
        val grouped = (condition as? InfixExpression)?.groupedByPrecedence ?: condition
        if (grouped is TypeTestExpression) return typeTestNarrowings(grouped, self)
        val c = grouped as? InfixExpression ?: return emptyList()
        if (1 != c.operators.size) return emptyList()
        val lhs = c.expressions[0]
        val rhs = c.expressions[1]
        return when (c.operators[0]) {
            "and" -> {
                val l = conditionNarrowings(lhs, self, report)
                l + withNarrowings(l) { conditionNarrowings(rhs, self, report) }
            }

            "!=" -> nothingTestNarrowings(lhs, rhs, self)

            "==" -> {
                fun literalInt(e: Expression) = ((e as? LiteralExpression)?.value as? Long)?.toInt()
                val (subjectExpr, k) = when {
                    null != literalInt(rhs) -> Pair(lhs, literalInt(rhs)!!)
                    null != literalInt(lhs) -> Pair(rhs, literalInt(lhs)!!)
                    else -> return emptyList()
                }
                val alternativeSubject = alternativeSubjectOrNull(subjectExpr, self) ?: return emptyList()
                val count = alternativeSubject.second.alternativeCount!!
                if (report && (k < 0 || k >= count)) {
                    issues.error(_location, ExpressionsIssues.EXP_018_NOT_AN_ALTERNATIVE, "'$k' is not an alternative of the choice '${alternativeSubject.first.ifEmpty { ALTERNATIVE_NAME }}', it has $count alternatives (0..${count - 1})")
                }
                alternativeSubject.second.alternativeOrNull(k)?.let { listOf(Narrowing(alternativeSubject.first, it, _variables.size)) } ?: emptyList()
            }

            else -> emptyList()
        }
    }

    /** IS1 (David 24 Dec 2026): the narrowing that 'X is T' being true gives, see [conditionNarrowings] */
    private fun typeTestNarrowings(test: TypeTestExpression, self: TypeInstance): List<Narrowing> {
        val subject = test.expression
        when (subject) { // X must start with a name
            is RootExpression -> subject.name.takeIf { subject.asReference.not() && subject.isNothing.not() }
            is NavigationExpression -> (subject.start as? RootExpression)?.name
            else -> null
        } ?: return emptyList()
        if (subject is NavigationExpression && subject.parts.any { it !is PropertyCall }) return emptyList()
        val target = test.targetType.typeOfTypeReference()
        if (null == target.resolvedDefinitionOrNull) return emptyList()
        val current = subject.typeOfExpressionFor(self)
        // a type that is already as specific is kept
        if (current != StdLibDefault.NothingType && current.conformsTo(target)) return emptyList()
        return listOf(Narrowing(subject.asString(), target, _variables.size))
    }

    /**
     * DP49.3 (David 29 Dec 2026): the narrowing that 'X != \$nothing' or '\$nothing != X' ([lhs] != [rhs]) being true gives: X gets its non-nullable type.
     * X as for 'is' (a root name or a navigation of properties), and also a navigation with literal indexes, e.g. 'child[2].name' or a place of an
     * '||' rule ('\$ambiguity[k]', Part IV); none when X is not nullable.
     */
    private fun nothingTestNarrowings(lhs: Expression, rhs: Expression, self: TypeInstance): List<Narrowing> {
        fun isNothing(e: Expression) = e is RootExpression && e.isNothing
        val subject = when {
            isNothing(rhs) && isNothing(lhs).not() -> lhs
            isNothing(lhs) && isNothing(rhs).not() -> rhs
            else -> return emptyList()
        }
        when (subject) { // X must start with a name
            is RootExpression -> subject.name.takeIf { subject.asReference.not() && subject.isSelf.not() }
            is NavigationExpression -> (subject.start as? RootExpression)?.name
            else -> null
        } ?: return emptyList()
        if (subject is NavigationExpression && subject.parts.any { it !is PropertyCall && (it !is IndexOperation || it.indices.any { i -> i !is LiteralExpression }) }) return emptyList()
        val current = subject.typeOfExpressionFor(self)
        if (current == StdLibDefault.NothingType || current.isNullable.not()) return emptyList()
        return listOf(Narrowing(subject.asString(), current.notNullable(), _variables.size))
    }

    fun TernaryConditionExpression.typeOfTernaryConditionFor(self: TypeInstance): TypeInstance {
        if (strict) {
            val errorsBefore = issues.raisedCount(LanguageIssueKind.ERROR)
            checkCondition(condition.typeOfExpressionFor(self), "the condition of '? :'", errorsBefore)
        }
        val opts = listOf(
            trueExpression.typeOfExpressionFor(self),
            falseExpression.typeOfExpressionFor(self),
        )
        return joinOf(opts)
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
            // EP69: in 'X.\$alternative == k and e', X is narrowed to alternative k inside e (one operator here, see groupedByPrecedence)
            val rhs = when (op) {
                "and" -> withNarrowings(conditionNarrowings(this.expressions[i], self, false)) { rhsExpr.typeOfExpressionFor(self) }
                else -> rhsExpr.typeOfExpressionFor(self)
            }
            // A30 (David 28 Dec 2026): the interpreter reads the operand types where a result for \$nothing depends on them
            (this as? InfixExpressionDefault)?.recordStaticOperandTypes(i, result, rhs)
            if ("==" == op || "!=" == op) {
                if (0 == i) warnIfNewObjectWithoutIdn(this.expressions[i], result, op)
                warnIfNewObjectWithoutIdn(rhsExpr, rhs, op)
            }
            result = typeOfInfixOperator(result, op, rhs)
        }
        return result
    }

    /**
     * B25-E (David 28 Dec 2026): 'x == T(..) {}' where T is a data type without 'idn' properties compares with a new object,
     * which equals only itself, so the comparison is always false ('!=' always true): a WARNING
     */
    private fun warnIfNewObjectWithoutIdn(expr: Expression, type: TypeInstance, op: String) {
        if (expr !is CreateObjectExpression) return
        val def = type.resolvedDefinitionOrNull as? DataType ?: return
        if (type.allResolvedProperty.any { it.isIdentity }) return
        issues.warn(
            _location, ExpressionsIssues.EXP_035_COMPARE_WITH_NEW_OBJECT,
            "'$op' with a new object of data type '${def.name.value}', which has no 'idn' properties: it equals only itself, so the result is always ${"!=" == op}"
        )
    }

    /**
     * EP46: 'not' needs a Boolean and gives a Boolean, '-' needs an Integer or Real and gives the same type.
     * An absent operand ($nothing) is allowed (EP4/EP7), any other operand type is an ERROR.
     */
    fun PrefixExpression.typeOfPrefixExpressionFor(self: TypeInstance): TypeInstance {
        val t = this.expression.typeOfExpressionFor(self)
        fun isA(st: TypeInstance) = t.conformsTo(st.nullable())
        return when {
            // Q7 (David 25 Dec 2026): 'not \$nothing' is unknown, a Boolean?
            t == StdLibDefault.NothingType -> if (PrefixExpressionDefault.NOT == this.operator) StdLibDefault.Boolean.nullable() else StdLibDefault.NothingType
            PrefixExpressionDefault.NOT == this.operator && isA(StdLibDefault.Boolean) -> if (t.isNullable) StdLibDefault.Boolean.nullable() else StdLibDefault.Boolean
            PrefixExpressionDefault.MINUS == this.operator && (isA(StdLibDefault.Integer) || isA(StdLibDefault.Real)) -> t
            else -> {
                issues.error(_location, ExpressionsIssues.EXP_021_PREFIX_OPERAND_TYPE, "'${this.operator}' not supported for type '${t.signature(contextNamespace, 0)}'")
                StdLibDefault.NothingType
            }
        }
    }

    /**
     * F9/F10 (formal typing, David 25 Dec 2026): each infix operator has a signature, an operand of another type is a static ERROR;
     * the result is nullable if an operand is (\$nothing is an absent value, EP7), except for '==' and '!=' which always give a Boolean;
     * 'and'/'or'/'xor' on Boolean? are three-valued (Q7). EP6: an Integer is promoted to Real.
     *  - '==', '!=': any operands, Boolean
     *  - 'and', 'or', 'xor': Boolean, Boolean
     *  - '<', '<=', '>', '>=': Integer/Real, Integer/Real or String, String; Boolean
     *  - '+': Integer/Real (numeric), String + any value (its text), Collection + Collection (element type: the join)
     *  - '-': Integer/Real, or String - String (EP10: String?, \$nothing if not a suffix)
     *  - '*', '/', '%': Integer/Real
     */
    private fun typeOfInfixOperator(lhs: TypeInstance, op: String, rhs: TypeInstance): TypeInstance {
        if ("==" == op || "!=" == op) return StdLibDefault.Boolean
        // DP1a (David 28 Dec 2026): with a union operand every pair of alternatives must have a signature, the result is the join of their results
        val lAlts = unionAlternativesOrNull(lhs)
        val rAlts = unionAlternativesOrNull(rhs)
        if (null != lAlts || null != rAlts) {
            val pairs = (lAlts ?: listOf(lhs)).flatMap { l -> (rAlts ?: listOf(rhs)).map { r -> Pair(l, r) } }
            val results = pairs.map { (l, r) -> Pair(Pair(l, r), typeOfInfixOperatorOrNull(l, op, r)) }
            val failed = results.firstOrNull { null == it.second }
            return when (failed) {
                null -> joinOf(results.map { it.second!! })
                else -> {
                    val l = lhs.signature(contextNamespace, 0)
                    val r = rhs.signature(contextNamespace, 0)
                    val fl = failed.first.first.signature(contextNamespace, 0)
                    val fr = failed.first.second.signature(contextNamespace, 0)
                    issues.error(
                        _location, ExpressionsIssues.EXP_022_INFIX_OPERAND_TYPES.code,
                        "'$op' is not defined for operands of type '$l' and '$r': not for the alternatives '$fl' and '$fr'",
                        infixOperatorHint(op)
                    )
                    StdLibDefault.NothingType
                }
            }
        }
        return typeOfInfixOperatorOrNull(lhs, op, rhs) ?: run {
            val l = lhs.signature(contextNamespace, 0)
            val r = rhs.signature(contextNamespace, 0)
            issues.error(_location, ExpressionsIssues.EXP_022_INFIX_OPERAND_TYPES.code, "'$op' is not defined for operands of type '$l' and '$r'", infixOperatorHint(op))
            StdLibDefault.NothingType
        }
    }

    /** the result type of [op] for operands that are not unions, null if the operator has no signature for them (the caller reports it) */
    private fun typeOfInfixOperatorOrNull(lhs: TypeInstance, op: String, rhs: TypeInstance): TypeInstance? {
        if ("==" == op || "!=" == op) return StdLibDefault.Boolean
        val lhsNothing = lhs == StdLibDefault.NothingType
        val rhsNothing = rhs == StdLibDefault.NothingType
        // an operand whose type is not known (already reported) is not checked
        val unknown = (lhsNothing.not() && null == lhs.resolvedDefinitionOrNull) || (rhsNothing.not() && null == rhs.resolvedDefinitionOrNull)
        // B18, Q29 (David 2 January 2027, Part II T-Op): an operand typed Nothing counts as nullable of any type: the other operand selects the
        // signatures, and the result is the join of their results, made nullable. A signature whose type at the Nothing operand's place is a
        // variable that the result depends on is left out: the collection row (C<t>, C'<s>, C<t | s>), so 'List<X> + $nothing' is an ERROR
        // and '$nothing + List<X>' is String?; the String row (String, t, String) does not depend on t, so 'a' + $nothing is String?
        if (lhsNothing != rhsNothing && unknown.not()) {
            val fixedOperandTypes = listOf(StdLibDefault.String, StdLibDefault.Integer, StdLibDefault.Real, StdLibDefault.Boolean, StdLibDefault.Timestamp)
            val results = fixedOperandTypes.mapNotNull { c -> if (lhsNothing) typeOfInfixOperatorOrNull(c, op, rhs) else typeOfInfixOperatorOrNull(lhs, op, c) }
            return if (results.isEmpty()) null else joinOf(results.map { it.notNullable() }.distinct()).nullable()
        }
        // Q25 (David 1 Jan 2027, Part II T-Op): an operand typed by a type parameter counts as nullable, since the parameter may be
        // instantiated with a nullable type and the body is typed once for every instantiation ('x: T', '"v=" + x' is String?);
        // a union with a type-parameter alternative at the top level is split into its alternatives before this (see typeOfInfixOperator)
        val nullable = lhsNothing || rhsNothing || lhs.isNullable || rhs.isNullable || lhs is TypeParameterReference || rhs is TypeParameterReference
        fun result(t: TypeInstance) = if (nullable) t.nullable() else t
        // an operand is a T: of type T or T?, or \$nothing
        fun isA(t: TypeInstance, st: TypeInstance) = t == StdLibDefault.NothingType || (null != t.resolvedDefinitionOrNull && t.notNullable().conformsTo(st))
        fun isNumber(t: TypeInstance) = isA(t, StdLibDefault.Integer) || isA(t, StdLibDefault.Real)
        fun numeric(): TypeInstance = when {
            lhsNothing && rhsNothing -> StdLibDefault.NothingType
            (lhsNothing || isA(lhs, StdLibDefault.Integer)) && (rhsNothing || isA(rhs, StdLibDefault.Integer)) -> result(StdLibDefault.Integer)
            else -> result(StdLibDefault.Real)
        }
        val ok: TypeInstance? = when (op) {
            "and", "or", "xor" -> if (isA(lhs, StdLibDefault.Boolean) && isA(rhs, StdLibDefault.Boolean)) result(StdLibDefault.Boolean) else null
            "<", "<=", ">", ">=" -> when {
                isNumber(lhs) && isNumber(rhs) -> result(StdLibDefault.Boolean)
                isA(lhs, StdLibDefault.String) && isA(rhs, StdLibDefault.String) -> result(StdLibDefault.Boolean)
                isA(lhs, StdLibDefault.Timestamp) && isA(rhs, StdLibDefault.Timestamp) -> result(StdLibDefault.Boolean)
                else -> null
            }
            "+" -> when {
                lhsNothing && rhsNothing -> StdLibDefault.NothingType
                // collections concatenated: the collection kind of lhs, of the join of the element types
                lhs.resolvedDefinitionOrNull is CollectionType && rhs.resolvedDefinitionOrNull is CollectionType && 1 == lhs.typeArguments.size && 1 == rhs.typeArguments.size -> {
                    val el = joinOf(listOf(lhs.typeArguments[0].type, rhs.typeArguments[0].type))
                    lhs.resolvedDefinition.type(listOf(el.asTypeArgument), nullable)
                }
                lhsNothing && rhs.resolvedDefinitionOrNull is CollectionType -> rhs.nullable()
                rhsNothing && lhs.resolvedDefinitionOrNull is CollectionType -> lhs.nullable()
                // a String followed by the text of any value
                isA(lhs, StdLibDefault.String) && lhsNothing.not() -> result(StdLibDefault.String)
                isNumber(lhs) && isNumber(rhs) -> numeric()
                lhsNothing && isA(rhs, StdLibDefault.String) -> StdLibDefault.String.nullable()
                else -> null
            }
            "-" -> when {
                // EP10: \$nothing when rhs is not a suffix of lhs
                isA(lhs, StdLibDefault.String) && isA(rhs, StdLibDefault.String) && (lhsNothing && rhsNothing).not() -> StdLibDefault.String.nullable()
                isNumber(lhs) && isNumber(rhs) -> numeric()
                else -> null
            }
            "*", "/", "%" -> if (isNumber(lhs) && isNumber(rhs)) numeric() else null
            else -> error("Unsupported Operator '$op'")
        }
        return when {
            null != ok -> ok
            unknown -> result(if (op in setOf("and", "or", "xor", "<", "<=", ">", ">=")) StdLibDefault.Boolean else if (lhsNothing) rhs else lhs)
            else -> null
        }
    }

    /** the hint given with an operand type ERROR (standing rule, David 25 Dec 2026), see docs 'Operand types of infix operators' */
    private fun infixOperatorHint(op: String): String = when (op) {
        "and", "or", "xor" -> "It needs two Boolean operands, compare a value to get a Boolean (e.g. 'x == 1')"
        "<", "<=", ">", ">=" -> "It compares two numbers (Integer, Real), two Strings or two Timestamps, convert an operand (e.g. 'toInteger')"
        "+" -> "It adds two numbers (Integer, Real), appends a value to a String, or concatenates two collections"
        "-" -> "It subtracts two numbers (Integer, Real) or removes a String suffix"
        else -> "It needs two numbers (Integer, Real), convert an operand (e.g. 'toInteger')"
    } + " (see 'Operand types of infix operators' in the expressions documentation)."

    /**
     * Q26 (David 2 January 2027, Part II 'Which constructor'): the one declared constructor whose parameter names include every argument name written
     * and whose parameters without a default are all written; none or several is an ERROR naming the declared constructors (null then, and for a type
     * that declares no constructor). The choice does not depend on the argument types or values, nor on the order of declaration.
     */
    private fun CreateObjectExpression.chosenConstructorOrNull(constructors: List<ConstructorDefinition>): ConstructorDefinition? {
        if (constructors.isEmpty()) return null
        val given = this.constructorArguments.map { it.variable.name }.toSet()
        val fitting = constructors.filter { c ->
            val names = c.parameters.map { it.name.value }.toSet()
            names.containsAll(given) && c.parameters.all { null != it.defaultValue || it.name.value in given }
        }
        if (1 == fitting.size) return fitting.first()
        if (checkCreatedObjectProperties) {
            val typeName = this.possiblyQualifiedTypeName.value
            val declared = constructors.joinToString { c -> "(${c.parameters.joinToString { p -> p.name.value + if (null != p.defaultValue) " = .." else "" }})" }
            val written = given.joinToString()
            when {
                fitting.isEmpty() -> issues.error(
                    _location, ExpressionsIssues.EXP_123_CONSTRUCTOR_NOT_FOUND,
                    "No constructor of '$typeName' takes the arguments ($written): it needs a constructor with every argument name written and every parameter without a default given; declared constructors are: $declared"
                )
                else -> issues.error(
                    _location, ExpressionsIssues.EXP_123_CONSTRUCTOR_NOT_FOUND.code,
                    "${fitting.size} constructors of '$typeName' take the arguments ($written): ${fitting.joinToString { c -> "(${c.parameters.joinToString { it.name.value }})" }}; declared constructors are: $declared",
                    "Give an argument that tells them apart (see 'Which constructor' in the types documentation)."
                )
            }
        }
        return null
    }

    fun CreateObjectExpression.typeOfCreateObjectExpressionFor(self: TypeInstance): TypeInstance {
        val createdDef = when (typeLookup) {
            null -> typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(this.possiblyQualifiedTypeName)
            else -> typeLookup.invoke(this.possiblyQualifiedTypeName)
        }
        if (null != createdDef) onCreateObject?.invoke(createdDef)
        // DP32.9: each parameter with a default that this creation leaves out, in each constructor that takes the arguments given
        onLeftOut?.let { leftOut ->
            val given = this.constructorArguments.map { it.variable.name }.toSet()
            val constructors = when (createdDef) {
                is DataType -> createdDef.constructors
                is ValueType -> createdDef.constructors
                else -> emptyList()
            }
            constructors.filter { c -> given.all { n -> c.parameters.any { it.name.value == n } } }.forEach { c ->
                c.parameters.forEachIndexed { i, p -> if (p.name.value !in given && null != p.defaultValue) leftOut(c, i) }
            }
        }
        // VN9: the type arguments written, e.g. Reference<T>() { ... }
        val created = createdDef?.type(this.typeArguments.map { it.typeOfTypeReference().asTypeArgument }) ?: StdLibDefault.NothingType
        // the constructor arguments 'T(a := e)': each e is typed (for its issues), and checked as the property assignments are (below)
        val declaredConstructors = when (createdDef) {
            is DataType -> createdDef.constructors
            is ValueType -> createdDef.constructors
            else -> emptyList()
        }
        val chosen = chosenConstructorOrNull(declaredConstructors)
        val constructorParameters = chosen?.parameters ?: declaredConstructors.flatMap { it.parameters }
        for (arg in this.constructorArguments) {
            val name = arg.variable.name
            val before = issues.mark()
            val param = constructorParameters.firstOrNull { it.name.value == name }
            // RQ2 (David 23 Dec 2026): a parameter with val/var/cmp/ref defines its property; a plain parameter is only an argument,
            // it is not linked to a property of the same name
            val pd = when (param) {
                null -> created.findAllResolvedPropertyOrNull(PropertyName(name))
                else -> param.property
            }
            val expected = param?.typeInstance ?: pd?.typeInstance
            val argType = arg.rhs.typeOfExpressionAgainst(self, if (arg.isReference) null else expected)
            if (checkCreatedObjectProperties.not() || created == StdLibDefault.NothingType || issues.hasIssuesRaisedSince(LanguageIssueKind.ERROR, before)) continue
            val owner = created.signature(contextNamespace, 0)
            when {
                // with declared constructors an unknown name means no constructor fits: that is reported once, as EXP-123 (Q26)
                null == expected -> if (declaredConstructors.isEmpty()) issues.error(_location, ExpressionsIssues.EXP_023_NO_CONSTRUCTOR_PARAMETER, "Type '$owner' has no constructor parameter or property '$name'")
                null == expected.resolvedDefinitionOrNull -> Unit
                null != param && null == pd && arg.isReference ->
                    issues.error(_location, ExpressionsIssues.EXP_024_REF_ARGUMENT_NOT_REF, "'&$name := ...': constructor parameter '$name' of '$owner' does not define a 'ref' property, '&' sets the reference of a 'ref' property")
                null != pd && null != referenceAssignmentIssueOrNull(arg.isReference, argType, pd, owner) ->
                    issues.error(_location, ExpressionsIssues.EXP_025_REFERENCE_ASSIGNMENT, referenceAssignmentIssueOrNull(arg.isReference, argType, pd, owner)!!)
                arg.isReference -> Unit
                isUnmarkedTupleOnly(argType, expected) -> issues.error(_location, ExpressionsIssues.EXP_038_TUPLE_UNMARKED, unmarkedTupleMessage("Constructor argument '$name' of '$owner'", expected, argType))
                fitsStore(argType, expected).not() -> issues.error(
                    _location, ExpressionsIssues.EXP_026_VALUE_TYPE,
                    "Constructor argument '$name' of '$owner' has type '${expected.signature(contextNamespace, 0)}' but the value has type '${argType.signature(contextNamespace, 0)}'"
                )
            }
        }
        if (checkCreatedObjectProperties && created != StdLibDefault.NothingType) {
            // EP44 (David 2026-12-07): each 'p := e' must set a property of the created type, and e must conform to its type (no implied cast, as EP41);
            // the value is evaluated where the object is created, so 'e' is typed on 'self'
            for (ass in this.propertyAssignments) {
                val name = ass.variable.name
                val before = issues.mark()
                val pd = created.findAllResolvedPropertyOrNull(PropertyName(name))
                val rhsType = ass.rhs.typeOfExpressionAgainst(self, if (ass.isReference) null else pd?.typeInstance)
                when {
                    null == pd -> issues.error(_location, ExpressionsIssues.EXP_001_NO_PROPERTY, "Type '${created.signature(contextNamespace, 0)}' has no property '$name'")
                    // issue #84 (TE5, W15 iv): an initialised 'val' is set by its initialiser only
                    pd.isReadOnly && null != net.akehurst.language.types.processor.TypesDefiningExpressions.initialiserOf(pd) -> issues.error(
                        _location, ExpressionsIssues.EXP_154_INITIALISED_VAL_SET,
                        "Property '$name' of '${created.signature(contextNamespace, 0)}' is a 'val' with an initialiser, so it cannot be set here"
                    )
                    // B25-E check A1 (F6): an 'idn' property and every property of a value type are set by the constructor only
                    pd.isIdentity || created.resolvedDefinitionOrNull is ValueType -> issues.error(
                        _location, ExpressionsIssues.EXP_043_CONSTRUCTOR_ONLY_PROPERTY,
                        "Property '$name' of '${created.signature(contextNamespace, 0)}' is ${if (pd.isIdentity) "'idn'" else "a property of a value type"}, only the constructor sets it"
                    )
                    // the value could not be typed, already reported
                    issues.hasIssuesRaisedSince(LanguageIssueKind.ERROR, before) -> Unit
                    // an unresolved property type is a problem of the types definition, the value cannot be checked against it (as EP45)
                    null == pd.typeInstance.resolvedDefinitionOrNull -> Unit
                    null != referenceAssignmentIssueOrNull(ass.isReference, rhsType, pd, created.signature(contextNamespace, 0)) ->
                        issues.error(_location, ExpressionsIssues.EXP_025_REFERENCE_ASSIGNMENT, referenceAssignmentIssueOrNull(ass.isReference, rhsType, pd, created.signature(contextNamespace, 0))!!)
                    // '&p := e', its value checked above
                    ass.isReference -> Unit
                    isUnmarkedTupleOnly(rhsType, pd.typeInstance) -> issues.error(
                        _location, ExpressionsIssues.EXP_038_TUPLE_UNMARKED, unmarkedTupleMessage("Property '$name' of '${created.signature(contextNamespace, 0)}'", pd.typeInstance, rhsType)
                    )
                    conformsToPropertyType(rhsType, pd).not() -> issues.error(
                        _location, ExpressionsIssues.EXP_026_VALUE_TYPE,
                        "Property '$name' of '${created.signature(contextNamespace, 0)}' has type '${pd.typeInstance.signature(contextNamespace, 0)}' but the value has type '${rhsType.signature(contextNamespace, 0)}'"
                    )
                }
            }
        }
        return created
    }

    /** the value type of 'p := e' conforms to the property type (a name or reference for a 'ref' property is set by '&p := e', see [referenceAssignmentIssueOrNull]) */
    private fun conformsToPropertyType(valueType: TypeInstance, pd: net.akehurst.language.types.api.PropertyDeclarationResolved): Boolean =
        fitsStore(valueType, pd.typeInstance)

    /**
     * a tuple type with a field for each assignment; C8b (David 28 Dec 2026): a field whose type is declared ('tuple { x: T? := e }') has that type,
     * and the value must conform to it, as for a block variable (no implied cast); a field of nullable type is a catch point
     */
    fun CreateTupleExpression.typeOfCreateTupleExpressionFor(self: TypeInstance): TypeInstance {
        // T-TupleChk, T-TupleM (DP33a): built where a tuple type is expected, the literal takes the 'ref' marks of that type
        val expected = _expectedTuple.lastOrNull()?.takeIf { it.first === this }?.second
        val args = this.propertyAssignments.map {
            val n = PropertyName(it.variable.name)
            val declared = it.variable.typeRef?.typeOfTypeReference()
            val ef = expected?.typeArguments?.firstOrNull { f -> f.name == n }
            val marked = true == ef?.characteristics?.contains(PropertyCharacteristic.REFERENCE)
            val t = when {
                it.isReference -> it.rhs.typeOfExpressionFor(self)
                else -> it.rhs.typeOfExpressionAgainst(self, declared ?: ef?.type)
            }
            if (null != declared && it.isReference.not() && t.conformsTo(declared).not()) {
                issues.error(_location, ExpressionsIssues.EXP_026_VALUE_TYPE, "Tuple field '${n.value}' is declared '${declared.signature(contextNamespace, 0)}' but its value has type '${t.signature(contextNamespace, 0)}'")
            }
            when {
                marked -> {
                    val tau = declared ?: ef!!.type
                    markedTupleFieldIssueOrNull(n.value, it.isReference, t, tau)?.let { m -> issues.error(_location, ExpressionsIssues.EXP_039_TUPLE_FIELD_REFERENCE, m) }
                    TypeArgumentNamedSimple(n, tau, setOf(PropertyCharacteristic.REFERENCE))
                }

                it.isReference -> {
                    val unknown = t == StdLibDefault.NothingType || null == t.resolvedDefinitionOrNull
                    when {
                        unknown -> Unit
                        null != ef -> issues.error(
                            _location, ExpressionsIssues.EXP_039_TUPLE_FIELD_REFERENCE,
                            "'&${n.value} := ...': field '${n.value}' of the tuple type '${expected.signature(contextNamespace, 0)}' it is built against is not marked 'ref', use '${n.value} := ...'"
                        )
                        t.resolvedDefinitionOrNull == StdLibDefault.Reference -> Unit
                        isNameOrReferenceType(t) -> issues.error(
                            _location, ExpressionsIssues.EXP_039_TUPLE_FIELD_REFERENCE,
                            "'&${n.value} := ...' with a name: the tuple is not built where a tuple type with field '${n.value}' marked 'ref' is expected, so the referred type is not known; give a reference such as '&{ 'x' : T }'"
                        )
                        else -> issues.error(
                            _location, ExpressionsIssues.EXP_039_TUPLE_FIELD_REFERENCE,
                            "'&${n.value} := ...' takes a name, a ReferenceKey or a reference, but the value has type '${t.signature(contextNamespace, 0)}'; to refer to an object build the tuple where a marked tuple type is expected and use '${n.value} := ...'"
                        )
                    }
                    // a reference gives a marked field, its recorded type is the referred type (T-TupleM with no expected type)
                    when {
                        t.resolvedDefinitionOrNull == StdLibDefault.Reference && null == ef ->
                            TypeArgumentNamedSimple(n, t.typeArguments.firstOrNull()?.type ?: StdLibDefault.AnyType, setOf(PropertyCharacteristic.REFERENCE))
                        else -> TypeArgumentNamedSimple(n, declared ?: t)
                    }
                }

                else -> TypeArgumentNamedSimple(n, declared ?: t)
            }
        }
        return StdLibDefault.TupleType.typeTuple(args)
    }

    /** DP33a, RQ3: the ERROR message for the value of type [t] given to field [name] marked 'ref' of referred type [tau] ('&name := e' if [isReference]), or null */
    private fun markedTupleFieldIssueOrNull(name: String, isReference: Boolean, t: TypeInstance, tau: TypeInstance): String? {
        if (t == StdLibDefault.NothingType || null == t.resolvedDefinitionOrNull) return null
        val tauSig = tau.signature(contextNamespace, 0)
        val tSig = t.signature(contextNamespace, 0)
        val isColl = isCollectionType(tau)
        val elementOfTau = if (isColl) tau.typeArguments.lastOrNull()?.type else tau
        fun refFits(r: TypeInstance): Boolean {
            val rt = r.typeArguments.firstOrNull()?.type ?: return true
            val target = elementOfTau ?: return true
            return rt.resolvedDefinitionOrNull == StdLibDefault.AnyType.resolvedDefinitionOrNull || rt.notNullable().conformsTo(target.notNullable())
        }
        val namesOrRefs = isColl && isCollectionType(t) && t.typeArguments.singleOrNull()?.type?.let { isNameOrReferenceType(it) } == true
        return when {
            isReference -> when {
                // DP41a: a name never resolves to a singleton
                isWrittenNameType(t) && holdsOnlySingletons(tau) ->
                    "'&$name := ...': field '$name' refers only to singletons, and a name never resolves to a singleton: give the singleton itself, '$name := S'"
                t.resolvedDefinitionOrNull == StdLibDefault.Reference && refFits(t).not() ->
                    "'&$name := ...': the reference is to '${t.typeArguments.first().type.signature(contextNamespace, 0)}', field '$name' refers to '$tauSig'"
                isNameOrReferenceType(t) || namesOrRefs -> null
                t.conformsTo(tau) -> "'&$name := ...' sets the reference of field '$name' from a name or a reference, but the value is an object of type '$tSig': use '$name := ...' to refer to the object"
                else -> "'&$name := ...' sets the reference of field '$name', so the value must be a name (String or List<String>), a ReferenceKey or a reference, but it has type '$tSig'"
            }

            isWrittenNameType(t) && t.conformsTo(tau).not() ->
                "Field '$name' is marked 'ref' and refers to '$tauSig', '$name := ...' needs an object of that type, use '&$name := ...' to give a name (the value has type '$tSig')"
            t.conformsTo(tau).not() -> "Tuple field '$name' refers to '$tauSig' but the value has type '$tSig'"
            else -> null
        }
    }

    /** DP33a: the tuple literals being typed against an expected tuple type, and that type (T-TupleChk, T-TupleM), see [typeOfExpressionAgainst] */
    private val _expectedTuple = ArrayDeque<Pair<CreateTupleExpression, TupleTypeInstance>>()

    /** a tuple literal, possibly in parentheses, or null */
    private fun tupleLiteralOrNull(e: Expression): CreateTupleExpression? = when (e) {
        is CreateTupleExpression -> e
        is GroupExpression -> tupleLiteralOrNull(e.expression)
        else -> null
    }

    /**
     * the type of [this] on [self], where a value of type [expected] is given (a checking position: an argument, a property, a declared variable
     * or tuple field, a function body): a tuple literal is built against the tuple type of [expected] and takes its 'ref' marks (T-TupleChk, T-TupleM)
     */
    fun Expression.typeOfExpressionAgainst(self: TypeInstance, expected: TypeInstance?): TypeInstance {
        val lit = tupleLiteralOrNull(this) ?: return this.typeOfExpressionFor(self)
        val tt = expected?.let { expectedTupleTypeFor(lit, it, self) }
        (lit as? net.akehurst.language.expressions.asm.CreateTupleExpressionDefault)?.recordExpectedTupleType(tt)
        if (null == tt) return this.typeOfExpressionFor(self)
        _expectedTuple.addLast(Pair(lit, tt))
        try {
            return this.typeOfExpressionFor(self)
        } finally {
            _expectedTuple.removeLast()
        }
    }

    /**
     * the tuple type of [expected] that the tuple literal [lit] is built against, null if none: [expected] itself if it is a tuple type with the
     * same field names; of a union, the one alternative with those field names that accepts the tuple (DP33a: exactly one, otherwise an ERROR,
     * since the marks would not be known)
     */
    private fun expectedTupleTypeFor(lit: CreateTupleExpression, expected: TypeInstance, self: TypeInstance): TupleTypeInstance? {
        val labels = lit.propertyAssignments.map { it.variable.name }.toSet()
        fun sameLabels(t: TupleTypeInstance) = t.typeArguments.map { it.name.value }.toSet() == labels
        return when {
            expected is TupleTypeInstance -> expected.takeIf { sameLabels(it) }
            expected.resolvedDefinitionOrNull is UnionType -> {
                val (alts, nullable) = UnionTypes.normalise(listOf(expected))
                val candidates = alts.filterIsInstance<TupleTypeInstance>().filter { sameLabels(it) }
                val accepting = if (candidates.size <= 1) candidates else candidates.filter { acceptsTuple(lit, it, self) }
                when (accepting.size) {
                    0 -> null
                    1 -> accepting[0].let { tt -> if (nullable && tt.isNullable.not()) StdLibDefault.TupleType.typeTuple(tt.typeArguments, true) else tt }
                    else -> {
                        issues.error(
                            _location, ExpressionsIssues.EXP_040_TUPLE_FITS_SEVERAL,
                            "The tuple fits more than one alternative of '${expected.signature(contextNamespace, 0)}' (${accepting.joinToString { "'${it.signature(contextNamespace, 0)}'" }}), so its 'ref' marks are not known"
                        )
                        null
                    }
                }
            }

            else -> null
        }
    }

    /** true if the tuple literal [lit] can be built against the tuple type [tt] (with the same field names), its fields typed with no issues kept */
    private fun acceptsTuple(lit: CreateTupleExpression, tt: TupleTypeInstance, self: TypeInstance): Boolean =
        issues.dropIssuesRaisedIf(LanguageIssueKind.ERROR, {
            lit.propertyAssignments.all { a ->
                val f = tt.typeArguments.first { it.name.value == a.variable.name }
                val marked = f.characteristics.contains(PropertyCharacteristic.REFERENCE)
                val declared = a.variable.typeRef?.typeOfTypeReference()
                val t = declared ?: if (a.isReference) a.rhs.typeOfExpressionFor(self) else a.rhs.typeOfExpressionAgainst(self, f.type)
                when {
                    marked -> markedTupleFieldIssueOrNull(a.variable.name, a.isReference, t, f.type) == null
                    a.isReference -> false
                    else -> t == StdLibDefault.NothingType && f.type.isNullable || t.conformsTo(f.type)
                }
            }
        }) { true }

    // the result of an OnExpression is the object its expression gives, with the properties set
    fun OnExpression.typeOfOnExpressionFor(self: TypeInstance): TypeInstance =
        this.expression.typeOfExpressionFor(self)

    // a lambda is typed where it is an argument of a method call (its parameter types come from the method), see typeOfMethodCallStrict
    fun LambdaExpression.typeOfLambdaExpressionFor(self: TypeInstance): TypeInstance = StdLibDefault.AnyType

    /**
     * RQ4 (David 23 Dec 2026): 'T.\$self' is the type T, a 'std.Type', T looked up as for 'as T' (RP3);
     * RQ7/RP4: a root name that is a variable or a property of self is an ERROR (it is not a type name), as is an unknown type.
     */
    fun TypeLiteralExpression.typeOfTypeLiteralFor(self: TypeInstance): TypeInstance {
        val first = this.targetType.typeName.value.substringBefore('.')
        val shadowedBy = when {
            null != variableTypeOrNull(first) || rootTypes.containsKey(first) -> "a variable"
            self.resolvedDefinitionOrNull is StructuredType && null != self.findAllResolvedPropertyOrNull(PropertyName(first)) -> "a property of '${self.signature(contextNamespace, 0)}'"
            else -> null
        }
        if (null != shadowedBy) {
            issues.error(_location, ExpressionsIssues.EXP_006_SELF_NOT_AFTER_TYPE, "'$this': '$first' is $shadowedBy, not a type name, '.\$self' follows a type name")
            return StdLibDefault.NothingType
        }
        resolvedOrIssue(this.targetType.typeOfTypeReference()) ?: return StdLibDefault.NothingType
        return StdLibDefault.Type.type()
    }

    /**
     * RQ4 (David 23 Dec 2026): 'typeNamed(name)' looks a type up by a name given as data, it gives a 'std.Type?' ('\$nothing' if not found).
     * A STRING literal argument is checked statically: it must be a type reference that is found, the type is then 'std.Type'.
     */
    private fun FunctionCall.typeOfTypeNamed(argTypes: List<TypeInstance>): TypeInstance {
        if (1 != argTypes.size || argTypes[0].conformsTo(StdLibDefault.String).not()) {
            issues.error(_location, ExpressionsIssues.EXP_028_TYPE_NAMED_ARGUMENT, "'$FUNCTION_TYPE_NAMED' takes one argument of type 'String'")
            return StdLibDefault.Type.type().nullable()
        }
        val lit = this.arguments[0] as? LiteralExpression
        val text = lit?.value as? String ?: return StdLibDefault.Type.type().nullable()
        val tr = typeReferenceFromStringOrNull(text) ?: run {
            issues.error(_location, ExpressionsIssues.EXP_029_TYPE_NAMED_NOT_A_TYPE, "'$FUNCTION_TYPE_NAMED(\'$text\')': '$text' is not a type reference")
            return StdLibDefault.NothingType
        }
        resolvedOrIssue(tr.typeOfTypeReference()) ?: return StdLibDefault.NothingType
        return StdLibDefault.Type.type()
    }

    /** Q4 (David 25 Dec 2026): 'e as T' is typed T (a failed cast is an ERROR that propagates), 'e as? T' is typed T? (a failed cast gives \$nothing) */
    fun CastExpression.typeOfCastExpressionFor(self: TypeInstance): TypeInstance {
        val target = if (strict) {
            this.expression.typeOfExpressionFor(self) // for its issues
            resolvedOrIssue(this.targetType.typeOfTypeReference()) ?: return StdLibDefault.NothingType
        } else {
            this.targetType.typeOfTypeReference()
        }
        return if (this.isSafe) target.nullableIfResolved() else target
    }

    /**
     * As the interpreter: each assignment defines a variable of the block (EP42), typed by its declared type if given (EP41), else by its value.
     */
    fun StatementBlockExpression.typeOfStatementBlockExpressionFor(self: TypeInstance): TypeInstance {
        val vars = mutableMapOf<String, TypeInstance>()
        _variables.add(vars)
        try {
            for (ass in this.assignment) {
                val declared = ass.variable.typeRef?.typeOfTypeReference()
                val rhsType = ass.rhs.typeOfExpressionAgainst(self, declared)
                val name = ass.variable.name
                // EP42 (David 2026-12-06): expressions do not modify anything, each assignment defines a variable of the block;
                // one with the name of a property of self shadows it in the block (WARNING), '\$self.p' is the property
                if (null != self.findAllResolvedPropertyOrNull(PropertyName(name))) {
                    issues.warn(_location, ExpressionsIssues.EXP_027_SHADOWS_PROPERTY, "Variable '$name' shadows property '$name' of '${self.signature(contextNamespace, 0)}' in the block")
                }
                // EP41 (David 2026-12-06): no implied cast, the value must conform to the declared type ('e as T' narrows)
                if (null != declared && isUnmarkedTupleOnly(rhsType, declared)) {
                    issues.error(_location, ExpressionsIssues.EXP_038_TUPLE_UNMARKED, unmarkedTupleMessage("Variable '$name'", declared, rhsType))
                } else if (null != declared && rhsType.conformsTo(declared).not()) {
                    issues.error(_location, ExpressionsIssues.EXP_026_VALUE_TYPE, "Variable '$name' is declared '${declared.signature(contextNamespace, 0)}' but its value has type '${rhsType.signature(contextNamespace, 0)}'")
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
     * List(a, b, ...), Set(a, b, ...), OrderedSet(a, b, ...) and Bag(a, b, ...) are a collection of the join of the argument types
     * (Bottom if there are no arguments: List() : List<Bottom>, which conforms to every List<T>, C7e),
     * ListSeparated(a, s, b, ...) has items and separators alternating,
     * Pair(a, b) is a Pair of the argument types, Map(Pair(k, v), ...) a Map of the common supertypes of keys and values,
     * other functions have their declared return type.
     * A function that is not in the std function library is given by the user of the interpreter, so its type is Any.
     */
    fun FunctionCall.typeOfFunctionCallFor(self: TypeInstance): TypeInstance {
        // a function given in [functionLib]: its parameter types are the expected types of the arguments
        val customParams = this.possiblyQualifiedName.value.let { fnName ->
            if (null == StdFunctionLib.findOwnedDeclarationOrNull(fnName)) functionLib?.findOwnedDeclarationOrNull(fnName)?.parameters else null
        }
        val argTypes = this.arguments.mapIndexed { i, a -> a.typeOfExpressionAgainst(self, customParams?.getOrNull(i)?.typeRef?.typeOfTypeReference()) }
        // A21 (David 28 Dec 2026): the element type is the join of the argument types, so a '\$nothing' argument makes it nullable
        // (List(1, \$nothing) : List<Integer?>); no arguments: Bottom (C7e)
        fun elementType(): TypeInstance = joinOf(argTypes)
        val funcName = this.possiblyQualifiedName.value
        return when (funcName) {
            "List" -> StdLibDefault.List.type(listOf(elementType().asTypeArgument))
            "Set" -> StdLibDefault.Set.type(listOf(elementType().asTypeArgument))
            // VN7: the other std collection construction functions
            "OrderedSet" -> StdLibDefault.OrderedSet.type(listOf(elementType().asTypeArgument))
            "Bag" -> StdLibDefault.Bag.type(listOf(elementType().asTypeArgument))
            "ListSeparated" -> {
                // items and separators alternate: ListSeparated<E, I, S>, E the common supertype of all, I of the items, S of the separators
                fun common(ts: List<TypeInstance>): TypeInstance = joinOf(ts) // A21
                val items = argTypes.filterIndexed { i, _ -> 0 == i % 2 }
                val seps = argTypes.filterIndexed { i, _ -> 1 == i % 2 }
                StdLibDefault.ListSeparated.type(listOf(elementType().asTypeArgument, common(items).asTypeArgument, common(seps).asTypeArgument))
            }
            // Map(Pair(k, v), ...) is a Map of the joins of the keys and of the values (Any if not known); Map() : Map<Bottom, Bottom> (C7e)
            "Map" -> if (argTypes.isEmpty()) StdLibDefault.Map.type(listOf(StdLibDefault.BottomType.asTypeArgument, StdLibDefault.BottomType.asTypeArgument)) else {
                val pairs = argTypes.filter { it != StdLibDefault.NothingType }
                val known = pairs.isNotEmpty() && pairs.all { it.resolvedDefinitionOrNull == StdLibDefault.Pair && 2 == it.typeArguments.size }
                when {
                    known -> StdLibDefault.Map.type(listOf(
                        joinOf(pairs.map { it.typeArguments[0].type }).asTypeArgument,
                        joinOf(pairs.map { it.typeArguments[1].type }).asTypeArgument
                    ))
                    else -> StdLibDefault.Map.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
                }
            }
            FUNCTION_TYPE_NAMED -> this.typeOfTypeNamed(argTypes)
            "Pair" -> when (argTypes.size) {
                2 -> StdLibDefault.Pair.type(listOf(argTypes[0].asTypeArgument, argTypes[1].asTypeArgument))
                else -> StdLibDefault.Pair.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
            }
            else -> {
                val std = StdFunctionLib.findOwnedDeclarationOrNull(funcName)
                val custom = if (null == std) functionLib?.findOwnedDeclarationOrNull(funcName) else null
                when {
                    null != std -> std.returnTypeReference?.typeOfTypeReference() ?: StdLibDefault.AnyType
                    null != custom -> typeOfCustomFunctionCall(custom, argTypes, self)
                    strict && unknownFunctionIsError -> {
                        issues.error(_location, ExpressionsIssues.EXP_030_FUNCTION_NOT_FOUND, "Function '$funcName' not found, neither in std nor in the functions given")
                        StdLibDefault.NothingType
                    }
                    else -> StdLibDefault.AnyType
                }
            }
        }
    }

    /**
     * EP80: a call of a function given in [functionLib]: the arguments must fit the parameters in number and type (as EP66 for methods),
     * the type is the declared return type ('Nothing' if none is declared)
     */
    private fun FunctionCall.typeOfCustomFunctionCall(fn: FunctionDefinitionFloating, argTypes: List<TypeInstance>, self: TypeInstance): TypeInstance {
        val max = fn.parameters.size
        val required = fn.parameters.count { null == it.defaultValueExpression }
        val given = argTypes.size
        // DP32.9: the parameters with a default that this call leaves out
        onLeftOut?.let { leftOut -> for (i in given until max) if (null != fn.parameters[i].defaultValueExpression) leftOut(fn, i) }
        when {
            given < required || given > max -> {
                val expected = if (required == max) "$max" else "$required to $max"
                issues.error(_location, ExpressionsIssues.EXP_031_FUNCTION_ARGUMENT_COUNT, "Function '${fn.name.value}' takes $expected argument(s), $given given")
            }
            else -> argTypes.zip(fn.parameters).forEach { (at, p) ->
                val pt = p.typeRef.typeOfTypeReference()
                when {
                    // an absent value, or a parameter type that is not found (a problem of the function's declaration)
                    StdLibDefault.NothingType == at || null == pt.resolvedDefinitionOrNull -> Unit
                    isUnmarkedTupleOnly(at, pt) -> issues.error(_location, ExpressionsIssues.EXP_038_TUPLE_UNMARKED, unmarkedTupleMessage("Argument '${p.name}' of function '${fn.name.value}'", pt, at))
                    at.conformsTo(pt).not() -> issues.error(
                        _location, ExpressionsIssues.EXP_026_VALUE_TYPE,
                        "Argument '${p.name}' of function '${fn.name.value}' has type '${pt.signature(contextNamespace, 0)}' but the value has type '${at.signature(contextNamespace, 0)}'"
                    )
                }
            }
        }
        val rt = fn.returnTypeReference?.typeOfTypeReference() ?: return typeOfFunctionBody(fn, self)
        // 'Nothing' (no return type declared) is the one Nothing type instance, as elsewhere compared by identity
        return if (rt.resolvedDefinitionOrNull == StdLibDefault.NothingType.resolvedDefinitionOrNull) StdLibDefault.NothingType else rt
    }

    /** the functions whose body is being typed, a recursive call is not typed again (it is Any) */
    private val _functionBodiesTyping = mutableSetOf<FunctionDefinitionFloating>()

    /**
     * EP80 as changed by DP19a (David 28 Dec 2026): a function with no declared return type and a body ('fun f(s: String) = s + s'): the type of the body,
     * typed with only its parameters (as declared) and no '\$self' (a file-level function has no receiver); 'Nothing' if it has no body, Any if it calls itself.
     * A function given with its definition (e.g. in a format) is also checked where it is defined, see [checkFunctionDefinition].
     */
    private fun typeOfFunctionBody(fn: FunctionDefinitionFloating, @Suppress("UNUSED_PARAMETER") self: TypeInstance): TypeInstance {
        val body = fn.body ?: return StdLibDefault.NothingType
        if (!_functionBodiesTyping.add(fn)) return StdLibDefault.AnyType
        val saved = _variables.toList()
        _variables.clear()
        _variables.add(fn.parameters.associate { it.name to it.typeRef.typeOfTypeReference() })
        return try {
            withNoSelf("the body of function '${fn.name.value}'") { body.typeOfExpressionFor(StdLibDefault.NothingType) }
        } finally {
            _variables.clear()
            _variables.addAll(saved)
            _functionBodiesTyping.remove(fn)
        }
    }

    fun TypeReference.typeOfTypeReference(): TypeInstance = when (this) {
        // union types design (David 26 Dec 2026): the normalised union of the alternatives
        is UnionTypeReference -> UnionTypes.unionOf(contextNamespace, alternatives.map { it.typeOfTypeReference() }).let { if (isNullable) it.nullable() else it }
        is NamedTypeReference -> {
            // DP28 U3: in a default, the type parameters of the declaring type are types ('data B<T>(x: Box<T> = Box<T>())')
            val tpCtx = typeParameterContext
            val td = if (null != tpCtx && this.typeArguments.isEmpty() && tpCtx.typeParameters.any { it.name.value == this.typeName.value }) null else typeLookup?.invoke(this.typeName)
            when {
                null != tpCtx && null == td && this.typeArguments.isEmpty() && tpCtx.typeParameters.any { it.name.value == this.typeName.value } ->
                    net.akehurst.language.types.asm.TypeParameterReference(tpCtx, SimpleName(this.typeName.value), this.isNullable)
                null != td -> td.type(this.typeArguments.map { it.typeOfTypeReference().asTypeArgument }, this.isNullable)
                else -> {
                    // not found by typeLookup: an unresolved type instance (not checked further), the user of the resolver reports the name
                    val targs = this.typeArguments.map {
                        when (it) {
                            is NamedTypeReference -> {
                                val argTArgs = it.typeArguments.map { it.typeOfTypeReference().asTypeArgument }
                                contextNamespace.createTypeInstance(null, it.typeName, argTArgs, it.isNullable).asTypeArgument
                            }

                            else -> it.typeOfTypeReference().asTypeArgument
                        }
                    }
                    contextNamespace.createTypeInstance(null, this.typeName, targs, this.isNullable)
                }
            }
        }

        // DP43a (David 29 Dec 2026): a tuple type written with its fields; D5a: a field marked 'ref' follows the referent rules
        is TupleTypeReference -> {
            val targs = this.field.map { f ->
                val ft = f.typeRef.typeOfTypeReference()
                if (f.characteristics.contains(PropertyCharacteristic.REFERENCE)) {
                    net.akehurst.language.types.processor.TypesSemanticAnalyser.referenceFieldTypeIssueOrNull(ft, ft.signature(contextNamespace, 0))?.let { why ->
                        issues.error(_location, ExpressionsIssues.EXP_042_TUPLE_FIELD_REF_TYPE, "Field '${f.name}' of tuple type '${this.asString(net.akehurst.kotlinx.utils.Indent(), emptyList())}' is marked 'ref', but $why")
                    }
                }
                TypeArgumentNamedSimple(PropertyName(f.name), ft, f.characteristics)
            }
            StdLibDefault.TupleType.typeTuple(targs, this.isNullable)
        }

        else -> error("Unsupported TypeReference ${this::class.simpleName}")
    }

    /** the n-ary, order free join of the set [types] (C4a); Bottom if there are none (C7e) */
    fun joinOf(types: List<TypeInstance>): TypeInstance = when {
        types.isEmpty() -> StdLibDefault.BottomType
        types.toSet().size == 1 -> types.first()
        else -> net.akehurst.language.types.asm.UnionTypes.joinOf(types.first().namespace, types)
    }

    /**
     * the type a read of property [pd] gives: its declared type, made nullable at each referred position before resolution (DP16a);
     * a tuple read from a property keeps its marks (DP33a), a field marked 'ref' is followed where it is accessed (see [tuplePropertyTypeOrNull])
     */
    private fun readTypeOf(pd: PropertyDeclaration): TypeInstance = when {
        refReadsBeforeResolution && pd.isReference -> nullableAtReferredPositions(pd.typeInstance)
        else -> pd.typeInstance
    }

    /** DP16a: [t] (the type of a 'ref' property) with each referred (object) position nullable: A -> A?, C<E> -> C<E'>, Map<K,V> -> Map<K,V'>, unions alternative by alternative */
    private fun nullableAtReferredPositions(t: TypeInstance): TypeInstance {
        val def = t.resolvedDefinitionOrNull ?: return t
        return when {
            def is UnionType -> {
                val (alts, nullable) = UnionTypes.normalise(listOf(t))
                UnionTypes.unionOf(contextNamespace, alts.map { nullableAtReferredPositions(it) }).let { if (nullable) it.nullable() else it }
            }
            def == StdLibDefault.Map && 2 == t.typeArguments.size ->
                def.type(listOf(t.typeArguments[0], nullableAtReferredPositions(t.typeArguments[1].type).asTypeArgument), t.isNullable)
            def is CollectionType && t.typeArguments.isNotEmpty() ->
                def.type(listOf(nullableAtReferredPositions(t.typeArguments[0].type).asTypeArgument) + t.typeArguments.drop(1), t.isNullable)
            else -> t.nullableIfResolved()
        }
    }

    /** DP1a: the alternatives of a union type (normalised, each with the nullability of the whole union), null if [t] is not a union type */
    private fun unionAlternativesOrNull(t: TypeInstance): List<TypeInstance>? {
        if (t.resolvedDefinitionOrNull !is UnionType) return null
        val (alts, nullable) = UnionTypes.normalise(listOf(t))
        return alts.map { UnionTypes.withNullability(it, nullable) }
    }
}

/**
 * A type whose properties have more precise static types than its type definition gives, also per index:
 * 'p' has [propertyTypeOrNull] and 'p[i]' (i an integer literal) has [indexedPropertyTypeOrNull], null where not known
 * (then the type definition gives the type).
 * EP51: the parse node of an asm-transform rule (and of a group, optional, list or choice inside it) is such a type, typed from the grammar.
 */
interface TypeInstanceWithIndexedProperties : TypeInstance {
    fun propertyTypeOrNull(name: String): TypeInstance?
    fun indexedPropertyTypeOrNull(name: String, index: Int): TypeInstance?

    /** EP52: the number of alternatives where this is the parse node of a choice, else null */
    val alternativeCount: Int? get() = null

    /** EP52: this parse node where it holds alternative [k] of its choice, null if not known */
    fun alternativeOrNull(k: Int): TypeInstanceWithIndexedProperties? = null

    /** DP49: the type of 'x[i]' (i an integer literal) for a value 'x' of this type, e.g. a place '\$ambiguity[k]'; null if not typed by index */
    fun indexTypeOrNull(index: Int): TypeInstance? = null
}
