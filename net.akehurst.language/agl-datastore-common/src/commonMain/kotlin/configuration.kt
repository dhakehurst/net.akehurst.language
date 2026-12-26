package net.akehurst.datastore.common

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.fold
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.emitAll
import net.akehurst.kotlinx.issues.api.IssueKind
import net.akehurst.kotlinx.issues.ram.IssueDefault
import net.akehurst.datastore.api.DatastoreIssueDefinition
import net.akehurst.datastore.api.DatastoreIssues
import net.akehurst.datastore.api.AccessCompositionConfiguration
import net.akehurst.datastore.api.DataItem
import net.akehurst.datastore.api.DataItemIdentity
import net.akehurst.datastore.api.DataItemProvenance
import net.akehurst.datastore.api.Datastore
import net.akehurst.datastore.api.DatastoreComposition
import net.akehurst.datastore.api.DatastoreCompositionConfiguration
import net.akehurst.datastore.api.DatastoreCompositionIdentity
import net.akehurst.datastore.api.DatastoreConfiguration
import net.akehurst.datastore.api.DatastoreConnection
import net.akehurst.datastore.api.DatastoreConnectionEnd
import net.akehurst.datastore.api.DatastoreIdentity
import net.akehurst.datastore.api.DatastoreProviderSchema
import net.akehurst.datastore.api.DatastoreProviderIdentity
import net.akehurst.datastore.api.DatastoreProviderRegistry
import net.akehurst.datastore.api.DatastoreTestResult
import net.akehurst.datastore.api.PartialCommitException
import net.akehurst.datastore.api.TransactionState
import net.akehurst.datastore.api.DsConfigParameterDefinition
import net.akehurst.datastore.api.DsConfigParameterInfo
import net.akehurst.datastore.api.DsParameterSet
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.asQualifiedName
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.agl.Agl
import net.akehurst.language.issues.api.LanguageIssue
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.expressions.processor.reflection
import net.akehurst.language.expressions.processor.ObjectGraphAccessorMutatorByReflection
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.datastore.api.DataItemIssueLocation
import net.akehurst.kotlinx.issues.api.IssueCollection
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.ObjectMappingPolicy
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.DataType
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.api.TypesNamespace
import net.akehurst.language.types.builder.AssociationBuilder
import net.akehurst.language.types.builder.typesDomain

class DatastoreProviderSchemaDefault(
    override val datastore: DsParameterSet,
    override val access: DsParameterSet
) : DatastoreProviderSchema {

}

class DsParameterSetDefault(
    override val parameterInfo: List<DsConfigParameterInfo>
) : DsParameterSet {
    override fun getParameterOrNull(parameterIdentity: String): DsConfigParameterDefinition? =
        parameterInfo.firstNotNullOfOrNull { pi ->
            pi.getParameterOrNull(parameterIdentity)
        }

}

class DatastoreCompositionDefault(
    override val configuration: DatastoreCompositionConfiguration
) : DatastoreComposition {

    val issues = IssueHolder()

    val datastore = mutableMapOf<DatastoreIdentity, Datastore>()

    override fun create(registry: DatastoreProviderRegistry) {
        configuration.part.forEach { (ids, cfg) ->
            val (provId, dsId) = ids
            datastore[dsId] = registry.provide(provId, dsId, cfg)
        }
    }

    private var _isOpen = false
    override val isOpen: Boolean get() = _isOpen

    override suspend fun open() {
        check(_isOpen.not()) { "Composition is already open" }
        val opened = mutableListOf<Datastore>()
        try {
            for (ds in datastore.values) {
                ds.open()
                opened.add(ds)
            }
        } catch (t: Throwable) {
            closeAll(opened.reversed())?.let { t.addSuppressed(it) }
            throw t
        }
        _isOpen = true
    }

    override suspend fun close() {
        if (_isOpen) {
            val rb = try {
                rollback(); null
            } catch (t: Throwable) {
                t
            }
            _isOpen = false
            val cl = closeAll(datastore.values.reversed())
            when {
                null != rb -> throw rb.also { e -> cl?.let { e.addSuppressed(it) } }
                null != cl -> throw cl
            }
        }
    }

    private var _transactionState = TransactionState.NONE
    override val transactionState: TransactionState get() = _transactionState

    override suspend fun beginTransaction() {
        check(_isOpen) { "Composition is not open" }
        check(_transactionState == TransactionState.NONE) { "Composition already has a transaction" }
        val begun = mutableListOf<Datastore>()
        try {
            for (ds in datastore.values) {
                ds.beginTransaction()
                begun.add(ds)
            }
        } catch (t: Throwable) {
            rollbackAll(begun.reversed())?.let { t.addSuppressed(it) }
            throw t
        }
        _transactionState = TransactionState.ACTIVE
    }

    /** prepares every part; if one fails, every part is rolled back and the failure is rethrown */
    override suspend fun prepare() {
        check(_transactionState == TransactionState.ACTIVE) { "Composition has no active transaction to prepare" }
        try {
            for (ds in datastore.values) {
                ds.prepare()
            }
        } catch (t: Throwable) {
            _transactionState = TransactionState.NONE
            rollbackAll(datastore.values.reversed())?.let { t.addSuppressed(it) }
            throw t
        }
        _transactionState = TransactionState.PREPARED
    }

    /**
     * prepares (if not yet prepared), then commits the parts in chain order.
     * If a part fails to commit, it and the parts after it are rolled back; if parts before it had committed,
     * a PartialCommitException names them, otherwise the failure is rethrown (nothing was committed).
     */
    override suspend fun commit() {
        check(_transactionState != TransactionState.NONE) { "Composition has no transaction to commit" }
        if (_transactionState == TransactionState.ACTIVE) prepare()
        val parts = datastore.values.toList()
        for ((i, ds) in parts.withIndex()) {
            try {
                ds.commit()
            } catch (t: Throwable) {
                _transactionState = TransactionState.NONE
                val notCommitted = parts.subList(i, parts.size)
                rollbackAll(notCommitted.reversed())?.let { t.addSuppressed(it) }
                when {
                    0 == i -> throw t
                    else -> throw PartialCommitException(parts.subList(0, i).map { it.identity }, notCommitted.map { it.identity }, t)
                }
            }
        }
        _transactionState = TransactionState.NONE
    }

    override suspend fun rollback() {
        if (_transactionState != TransactionState.NONE) {
            _transactionState = TransactionState.NONE
            rollbackAll(datastore.values.reversed())?.let { throw it }
        }
    }

    /** rolls back each datastore, in the given order, even if one fails; returns the first failure */
    private suspend fun rollbackAll(datastores: List<Datastore>): Throwable? = forAll(datastores) { it.rollback() }

    /** closes each datastore, in the given order, even if closing one fails; returns the first failure */
    private suspend fun closeAll(datastores: List<Datastore>): Throwable? = forAll(datastores) { it.close() }

    /** does 'action' for each datastore, in the given order, even if it fails for one; returns the first failure */
    private suspend fun forAll(datastores: List<Datastore>, action: suspend (Datastore) -> Unit): Throwable? {
        var first: Throwable? = null
        for (ds in datastores) {
            try {
                action(ds)
            } catch (t: Throwable) {
                val f = first
                if (null == f) first = t else f.addSuppressed(t)
            }
        }
        return first
    }

    companion object {
        /** the namespace that holds the associations generated from the connections */
        const val COMPOSITION_NAMESPACE = "composition"
        private const val SELF = "\$self"
        private val PATH_REGEX = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)*")
    }

    // cached, so the same types are used throughout
    private var _types: TypesDomain? = null
    private var _accessorMutator: ObjectGraphAccessorMutator? = null

    override suspend fun types(): TypesDomain = _types ?: createTypes().also { _types = it }

    /**
     * an accessor-mutator over the composed types, e.g. for building expressions.
     * It holds no links: each read has its own accessor-mutator (see read), and the items it emits are typed by that one.
     */
    override suspend fun accessorMutator(): ObjectGraphAccessorMutator = _accessorMutator ?: newAccessorMutator().also { _accessorMutator = it }

    /** a new accessor-mutator over the composed types, with its own (empty) store of association links */
    private suspend fun newAccessorMutator(): ObjectGraphAccessorMutator {
        val types = types()
        return ObjectGraphAccessorMutatorByReflection(
            typesDomain = types,
            issues = issues,
            locationMap = LocationMapDefault(),
            // the own mappings of each part (e.g. a typing), in part order, then reflection and AsmSimple over the composed types
            mappingPolicy = ObjectMappingPolicy(datastore.values.flatMap { it.mappingPolicy().mappings } + ObjectMappingPolicy.reflection(types).mappings),
        )
    }

    /**
     * Merges the types of all parts, then adds a namespace for the composition,
     * with an association for each connection end whose type is a DataType.
     */
    private suspend fun createTypes(): TypesDomain {
        val merged = datastore.values.fold(typesDomain("Composition", true) {}) { acc, it ->
            acc.merge(it.types())
        }
        if (configuration.connection.isNotEmpty()) {
            val imports = configuration.connection
                .flatMap { conn -> listOf(conn.targetType) + conn.end.map { it.typeName } }
                .mapNotNull { tn -> merged.findFirstDefinitionByPossiblyQualifiedNameOrNull(tn.asPossiblyQualifiedName)?.namespace?.qualifiedName?.value }
                .distinct()
                .map { Import(it) }
            val compNs = merged.findNamespaceOrCreate(COMPOSITION_NAMESPACE.asQualifiedName, imports)
            merged.resolveImports()
            configuration.connection.forEach { conn -> createAssociations(merged, compNs, conn) }
        }
        return merged
    }

    /**
     * For connection 'fs -> txt' with target type ParsableUnit and end 'owner: FileHandle', creates
     *   ParsableUnit.owner : FileHandle          (set when the ParsableUnit is created by read/write)
     *   FileHandle.parsableUnit : ParsableUnit?  (the opposite end of the same link)
     * The links are stored by the accessor-mutator's ExternalGetter (getLinkEnd/setLinkEnd), not in the objects.
     * Ends whose type is not a DataType (e.g. String) are constructor arguments, not association ends.
     * Both properties are owned by the association, so the parts' types are not changed.
     */
    private fun createAssociations(types: TypesDomain, ns: TypesNamespace, connection: DatastoreConnection) {
        val targetDef = types.findFirstDefinitionByPossiblyQualifiedNameOrNull(connection.targetType.asPossiblyQualifiedName) as? DataType
            ?: error("Connection '${connection.source}' -> '${connection.target}': target type '${connection.targetType}' is not a DataType")
        val targetEndName = connection.identity
        connection.end.forEach { connEnd ->
            val endDef = dataTypeOrNull(types, connEnd.typeName)
            if (null != endDef) {
                AssociationBuilder(ns, mutableListOf()).apply {
                    // end i becomes a property on the type of the other end
                    end(endDef.qualifiedName.value, setOf(REF, VAR, STR), connEnd.name, ownedByAssociation = true)
                    // both ends are owned by the association: the links are held by the accessor-mutator's ExternalGetter, not by the objects
                    end(targetDef.qualifiedName.value, setOf(REF, VAR, STR), targetEndName, isNullable = true, ownedByAssociation = true)
                }.build()
            }
        }
    }

    private fun dataTypeOrNull(types: TypesDomain, typeName: String): DataType? =
        types.findFirstDefinitionByPossiblyQualifiedNameOrNull(typeName.asPossiblyQualifiedName) as? DataType

    /**
     * Reads the parts in order, passing each part's output to the next part's input.
     * If connections are configured from the previous part to the next, each item is adapted through each of them (fan-out).
     */
    /**
     * Each read has its own accessor-mutator, which holds the links that the read creates.
     * Every item emitted (and its parents) is typed by it, so navigating from an item's data, e.g.
     * item.data.getProperty("parsableUnit"), follows that read's links. Two reads never share links,
     * and the links are freed with the items.
     */
    override suspend fun read(configuration: AccessCompositionConfiguration): Flow<DataItem> {
        check(_isOpen) { "Composition is not open" }
        val parts = datastore.values.toList()
        val partConfigs = parts.map { ds ->
            configuration.part[ds.identity] ?: error("Can't find access configuration for datastore '${ds.identity}'")
        }
        // items that an adapter cannot turn into the next part's input (see adapt) skip the later parts
        // and are sent straight to the output, where they arrive in the order the adapter saw them
        return channelFlow {
            val am = newAccessorMutator()
            val bypass: suspend (DataItem) -> Unit = { send(retype(it, am)) }
            var flow = emptyFlow<DataItem>()
            for ((i, ds) in parts.withIndex()) {
                val conns = when (i) {
                    0 -> emptyList()
                    else -> this@DatastoreCompositionDefault.configuration.connection.filter { it.source == parts[i - 1].identity && it.target == ds.identity }
                }
                val input = when {
                    conns.isNotEmpty() -> adapt(conns, flow, am, bypass)
                    else -> flow
                }
                flow = ds.read(partConfigs[i], input)
            }
            flow.collect { send(retype(it, am)) }
        }
    }

    /** the item, with its data and the data of its parents typed by 'am' */
    private fun retype(item: DataItem, am: ObjectGraphAccessorMutator): DataItem = DataItemDefault(
        parent = item.parent?.let { retype(it, am) },
        identity = item.identity,
        data = if (item.data.accessor === am) item.data else am.typedAs(item.data.self, item.data.type),
        provenance = item.provenance,
        issues = item.issues
    )

    /** what adapting one source item through one connection gives */
    private sealed class Adapted {
        class Item(val item: DataItem) : Adapted()

        /** the source item cannot be adapted; 'error' (if not null) is added to its issues, with the code and hint of 'definition' and with 'data' (e.g. the exception that caused it) */
        class NotAdapted(val error: String?, val definition: DatastoreIssueDefinition? = null, val data: Any? = null) : Adapted()
    }

    /**
     * For each source item, creates the target object of each connection.
     * Each end's expression is evaluated with $self = the source item's data.
     * Ends with a primitive type are constructor arguments, ends with a DataType are set through the association.
     * The created item's identity is the connection's identity, its parent is the source item,
     * and its issues are a copy of the source item's issues, so the next part (and the output) can show them.
     *
     * A source item is not adapted, and is given to 'bypass' instead (once, however many connections there are), when
     * - its data is nothing (e.g. an error item, such as a ZipDatastore gives for an input that is not a zip archive), or
     * - it has errors, and an end of a connection cannot be evaluated (the evaluation fails, or gives nothing), or
     * - it has no errors, and a constructor end gives nothing for a parameter that is not nullable;
     *   an error issue naming the connection, the end and its expression is then added to the item.
     *   (A parameter is nullable if the target type's constructor whose parameters are the constructor ends has it nullable.
     *   For a nullable parameter the constructor is called with null.), or
     * - it has no errors, and an association end (an end whose type is a DataType) gives nothing, so nothing can be linked;
     *   an error issue naming the connection, the end and its expression is then added to the item, or
     * - it has no errors, and an end fails to evaluate (throws); an error issue naming the connection, the end, its expression
     *   and the failure's message is then added to the item, and the read goes on.
     * Such an item is never given to the next part as an input of the target type; read() sends it to the composition's output.
     */
    private suspend fun adapt(
        connections: List<DatastoreConnection>,
        input: Flow<DataItem>,
        am: ObjectGraphAccessorMutator,
        bypass: suspend (DataItem) -> Unit
    ): Flow<DataItem> {
        val types = types()
        val interpreter = ExpressionsInterpreterOverTypedObjectCombined(am)
        val adapters = connections.map { connection ->
            val targetType = connection.targetType.asPossiblyQualifiedName
            val (assocEnds, ctorEnds) = connection.end.partition { null != dataTypeOrNull(types, it.typeName) }
            val ctorEndNames = ctorEnds.map { it.name }.toSet()
            val constructor = dataTypeOrNull(types, connection.targetType)?.constructors
                ?.firstOrNull { c -> c.parameters.map { it.name.value }.toSet() == ctorEndNames }
            val nullableParams = constructor?.parameters?.filter { it.typeInstance.isNullable }?.map { it.name.value }?.toSet() ?: emptySet()
            // each end's expression is parsed once, and evaluated on every item
            val parsedEnds = connection.end.associateWith { end -> runCatching { parseExpression(end.expression) } }
            val adapter: suspend (DataItem) -> Adapted = adapter@{ item ->
                // reads made by the evaluation report to the interpreter's per-call holder (see evaluate), so the self is typed by 'am'
                val self = if (item.data.accessor === am) item.data else am.typedAs(item.data.self, item.data.type)
                val evc = EvaluationContext.ofSelf(self)
                val hasErrors = item.issues.errors.isNotEmpty()
                // evaluate every end before creating anything, so nothing is created or linked for an item that is passed on
                // the error to add to an item without errors whose end fails to evaluate, and its data (e.g. the exception)
                var failure: String? = null
                var failureData: Any? = null
                // warnings raised by the evaluations, added to the adapted item
                val warnings = mutableListOf<LanguageIssue>()
                fun cannotBeEvaluated(end: DatastoreConnectionEnd, reason: String, data: Any?) {
                    if (hasErrors.not()) {
                        failure = "Connection '${connection.identity}': end '${end.name}' (${end.expression}) cannot be evaluated for this item: $reason"
                        failureData = data
                    }
                }
                // the end's value; null if the item is to be passed on: the evaluation fails, or raises an ERROR (C22),
                // or (an item with errors) gives nothing
                suspend fun evaluate(end: DatastoreConnectionEnd): TypedObject? = try {
                    val result = interpreter.evaluateExpressionWithIssuesSuspend(evc, parsedEnds[end]!!.getOrThrow())
                    val errors = result.issues.errors
                    warnings.addAll(result.issues.warnings)
                    when {
                        errors.isNotEmpty() -> {
                            cannotBeEvaluated(end, errors.joinToString("; ") { it.message }, errors.firstNotNullOfOrNull { it.data })
                            null
                        }

                        hasErrors && result.value.isNothing -> null
                        else -> result.value
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    cannotBeEvaluated(end, t.message ?: t::class.simpleName ?: "failed", t)
                    null
                }

                val ctorArgs = ctorEnds.associate { end ->
                    val value = evaluate(end) ?: return@adapter Adapted.NotAdapted(failure, DatastoreIssues.DSC_001_END_NOT_EVALUATED, failureData)
                    if (value.isNothing && end.name !in nullableParams) {
                        return@adapter Adapted.NotAdapted(
                            "Connection '${connection.identity}': end '${end.name}' (${end.expression}) gives nothing for this item, " +
                                "so '${connection.targetType}' cannot be created",
                            DatastoreIssues.DSC_002_CONSTRUCTOR_END_NOTHING
                        )
                    }
                    Pair(end.name, value)
                }
                val endObjs = assocEnds.map { end ->
                    val value = evaluate(end) ?: return@adapter Adapted.NotAdapted(failure, DatastoreIssues.DSC_001_END_NOT_EVALUATED, failureData)
                    if (value.isNothing) {
                        return@adapter Adapted.NotAdapted(
                            "Connection '${connection.identity}': end '${end.name}' (${end.expression}) gives nothing for this item, " +
                                "so it cannot be linked to the created '${connection.targetType}'",
                            DatastoreIssues.DSC_003_ASSOCIATION_END_NOTHING
                        )
                    }
                    value
                }
                val data = am.createStructureValueSuspend(targetType, ctorArgs)
                endObjs.forEach { endObj ->
                    // link from the end object's side: its end name (the connection identity) is unique for each connection,
                    // whereas the target's end name (e.g. 'owner') can be the same in several connections (fan-out)
                    am.setProperty(endObj, connection.identity, data)
                }
                Adapted.Item(
                    DataItemDefault(
                        parent = item,
                        identity = DataItemIdentity(connection.identity),
                        data = data,
                        provenance = ConnectionProvenance(connection.source, connection.target, connection.identity),
                        issues = net.akehurst.kotlinx.issues.ram.IssueHolder(
                            item.issues.all + warnings.distinct().map { IssueDefault(IssueKind.WARNING, CompositionIssueLocation(item.qualifiedIdentity), it.code, it.message, it.hint, it.data) }
                        )
                    )
                )
            }
            adapter
        }
        return input.transform { item ->
            when {
                item.data.isNothing -> bypass(item)
                else -> {
                    var notAdapted = false
                    val errors = mutableListOf<Adapted.NotAdapted>()
                    adapters.forEach { adapter ->
                        when (val adapted = adapter.invoke(item)) {
                            is Adapted.Item -> emit(adapted.item)
                            is Adapted.NotAdapted -> {
                                notAdapted = true
                                if (null != adapted.error) errors.add(adapted)
                            }
                        }
                    }
                    if (notAdapted) {
                        val loc = CompositionIssueLocation(item.qualifiedIdentity)
                        bypass(
                            when {
                                errors.isEmpty() -> item
                                else -> withIssues(item, net.akehurst.kotlinx.issues.ram.IssueHolder(errors.map { na -> IssueDefault(IssueKind.ERROR, loc, na.definition?.code, na.error!!, na.definition?.hint, na.data) }))
                            }
                        )
                    }
                }
            }
        }
    }

    /**
     * Writes the parts in reverse chain order. Between two parts, each item written by the later part is mapped back
     * to the source object of a connection (see reverseAdapt), which is then written by the earlier part.
     * Items that cannot be mapped back are emitted, with an error issue, after the items of the first part.
     */
    override suspend fun write(configuration: AccessCompositionConfiguration, input: Flow<DataItem>): Flow<DataItem> {
        check(_isOpen) { "Composition is not open" }
        checkInTransaction()
        val parts = datastore.values.toList()
        val notWritten = mutableListOf<DataItem>()
        var flow = input
        for (i in parts.indices.reversed()) {
            val ds = parts[i]
            val dsCfg = configuration.part[ds.identity]
                ?: error("Can't find access configuration for datastore '${ds.identity}'")
            flow = ds.write(dsCfg, flow)
            if (i > 0) {
                val prev = parts[i - 1]
                val conns = this.configuration.connection.filter { it.source == prev.identity && it.target == ds.identity }
                if (conns.isNotEmpty()) flow = reverseAdapt(conns, flow, notWritten)
            }
        }
        return flow
            .onStart { check(_isOpen) { "Composition is not open" }; checkInTransaction(); notWritten.clear() }
            .onCompletion { cause -> if (null == cause) emitAll(notWritten.asFlow()) }
    }

    private fun checkInTransaction() {
        check(_transactionState == TransactionState.ACTIVE) { "Composition has no active transaction; write inside a transaction" }
    }

    /** testConnection of every part, in chain order. Each part opens and closes itself unless it is open (as it is while the composition is open). */
    override suspend fun testConnection(): Map<DatastoreIdentity, DatastoreTestResult> {
        val results = linkedMapOf<DatastoreIdentity, DatastoreTestResult>()
        for (ds in datastore.values) {
            results[ds.identity] = try {
                ds.testConnection()
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                // a Datastore should never throw from testConnection, but one that does is reported as failed
                DatastoreTestResult(success = false, message = testFailureMessage(t))
            }
        }
        return results
    }

    /**
     * Builds the chain as read() does, but takes at most 'limit' items from the source part, counts the items each part gives,
     * and catches a failure at the part where it happens (in the part's read, or in adapting its input through the connections).
     * The parts after a failed part are reported as not tested.
     * Unless the composition is open, the parts are opened here in chain order and closed again in reverse order afterwards.
     * A part that fails to open is reported failed; the parts before it are still tested.
     */
    override suspend fun testAccess(configuration: AccessCompositionConfiguration, limit: Int): Map<DatastoreIdentity, DatastoreTestResult> {
        val parts = datastore.values.toList()
        val results = linkedMapOf<DatastoreIdentity, DatastoreTestResult>()
        if (limit < 1) {
            parts.forEach { results[it.identity] = DatastoreTestResult(false, "The limit must be at least 1, it is $limit") }
            return results
        }
        val counts = IntArray(parts.size)
        val withErrors = IntArray(parts.size)
        var failedAt = -1
        var failure: Throwable? = null
        // the earliest part that failed wins: the parts after it are not tested
        fun fail(i: Int, t: Throwable) {
            if (failedAt < 0 || i < failedAt) {
                failedAt = i; failure = t
            }
        }

        val opened = mutableListOf<Datastore>()
        val closeFailures = mutableMapOf<DatastoreIdentity, Throwable>()
        // the number of parts whose read was built into the chain
        var built = 0
        try {
            if (_isOpen.not()) {
                for ((i, ds) in parts.withIndex()) {
                    if (ds.isOpen) continue
                    try {
                        ds.open()
                        opened.add(ds)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        fail(i, t)
                        break
                    }
                }
            }
            if (0 != failedAt) {
                try {
                    val am = newAccessorMutator()
                    var flow = emptyFlow<DataItem>()
                    for ((i, ds) in parts.withIndex()) {
                        // the parts before one that failed (e.g. to open) are still tested
                        if (failedAt in 0..i) break
                        val dsCfg = configuration.part[ds.identity]
                        if (null == dsCfg) {
                            fail(i, IllegalStateException("No access configuration for datastore '${ds.identity.value}'"))
                            break
                        }
                        val conns = when (i) {
                            0 -> emptyList()
                            else -> this.configuration.connection.filter { it.source == parts[i - 1].identity && it.target == ds.identity }
                        }
                        // an item that cannot be adapted was already counted (with its errors) by the part that gave it
                        val input = if (conns.isNotEmpty()) adapt(conns, flow, am) { } else flow
                        val output = try {
                            ds.read(dsCfg, input)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            fail(i, t)
                            break
                        }
                        val limited = if (0 == i) output.take(limit) else output
                        // catch is upstream only: it gets failures of this part (and of adapting its input),
                        // the failures of earlier parts were caught by their own catch
                        flow = limited
                            .onEach { item ->
                                counts[i]++
                                if (item.issues.errors.isNotEmpty()) withErrors[i]++
                            }
                            .catch { t ->
                                if (t is CancellationException) throw t
                                fail(i, t)
                            }
                        built++
                    }
                    if (built > 0) flow.collect()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    // e.g. the composed types could not be created
                    fail(0, t)
                }
            }
        } finally {
            for (ds in opened.reversed()) {
                try {
                    ds.close()
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    closeFailures[ds.identity] = t
                }
            }
        }

        for ((i, ds) in parts.withIndex()) {
            results[ds.identity] = when {
                failedAt in 0 until i -> DatastoreTestResult(false, "Not tested: an earlier part failed")
                failedAt == i -> DatastoreTestResult(false, testFailureMessage(failure!!), itemCount = if (i < built) counts[i] else null)
                else -> {
                    val n = counts[i]
                    val warnings = buildList {
                        when {
                            0 == n && 0 == i -> add("No items were found")
                            0 == n -> add("No items: the part before gave none")
                        }
                        if (withErrors[i] > 0) add("${withErrors[i]} of the $n item(s) have errors")
                    }
                    val msg = if (0 == i) "Read $n item(s)" else "Gave $n item(s)"
                    DatastoreTestResult(true, msg, itemCount = n, warnings = warnings)
                }
            }
        }
        closeFailures.forEach { (id, t) ->
            val r = results[id]
            if (null != r && r.success) results[id] = r.copy(success = false, message = "Close failed: ${testFailureMessage(t)}")
        }
        return results
    }

    /**
     * The reverse of adapt. For each target item, and each connection whose source end ('$self') links it to a source object:
     * the value of each primitive end of the target is assigned to the source along that end's expression,
     * and the source item is emitted (the target item's parent, if that holds the source object).
     * A target item with errors is not assigned, and the source item, with its issues, is added to 'notWritten'.
     * If a read or an assignment fails (an ERROR), the assignments already made are undone (see assignAll), and the source item,
     * with the errors, is added to 'notWritten' too, instead of being written by the earlier parts.
     * A target item that no connection links to a source object is added to 'notWritten' with an error issue.
     */
    private suspend fun reverseAdapt(connections: List<DatastoreConnection>, input: Flow<DataItem>, notWritten: MutableList<DataItem>): Flow<DataItem> {
        val types = types()
        val reversers = connections.map { connection ->
            val (assocEnds, valueEnds) = connection.end.partition { null != dataTypeOrNull(types, it.typeName) }
            val sourceEnd = assocEnds.firstOrNull { it.expression.trim() == SELF }
                ?: error("Connection '${connection.identity}': cannot write, it has no end of a DataType with expression '$SELF' to link back to the source")
            val paths = valueEnds.associateWith { end ->
                assignablePathOrNull(end.expression)
                    ?: error("Connection '${connection.identity}': cannot write, the expression '${end.expression}' of end '${end.name}' is not an assignable property path")
            }
            Pair(connection, Pair(sourceEnd, paths))
        }
        return input.transform { item ->
            var linked = false
            for ((connection, rev) in reversers) {
                // the reads and assignments for this item and connection report to a holder of their own (a front over the item's accessor-mutator),
                // so that their errors are added to the item written, and to no other
                val writeIssues = IssueHolder(LanguageProcessorPhase.INTERPRET)
                val front = (item.data.accessor as? ObjectGraphAccessorMutator)?.withIssues(writeIssues)
                val data = front?.typedAs(item.data.self, item.data.type) ?: item.data
                val (sourceEnd, paths) = rev
                val source = data.getPropertySuspend(sourceEnd.name)
                if (source.isNothing) continue
                linked = true
                if (item.issues.errors.isEmpty()) assignAll(connection, source, paths, data, writeIssues)
                val parent = item.parent
                val sourceItem = when {
                    null != parent && parent.data.self == source.self -> parent
                    else -> DataItemDefault(null, item.identity, item.data.accessor.typedAs(source.self, source.type), ConnectionProvenance(connection.source, connection.target, connection.identity))
                }
                val written = withIssues(sourceItem, net.akehurst.kotlinx.issues.ram.IssueHolder(item.issues.all + readIssuesOf(item, writeIssues)))
                when {
                    // an item that came with errors, or whose reads or assignments failed, is not written by the earlier parts:
                    // it is one of the items not written (README C24)
                    item.issues.errors.isNotEmpty() || writeIssues.errors.isNotEmpty() -> notWritten.add(written)
                    else -> emit(written)
                }
            }
            if (!linked) {
                notWritten.add(
                    withIssues(
                        item, net.akehurst.kotlinx.issues.ram.IssueHolder<DataItemIssueLocation>(
                            listOf(
                                IssueDefault(
                                    IssueKind.ERROR, CompositionIssueLocation(item.qualifiedIdentity), DatastoreIssues.DSC_004_WRITE_NOT_LINKED.code,
                                    "the item is not linked to a source object by any connection, so it cannot be written", DatastoreIssues.DSC_004_WRITE_NOT_LINKED.hint
                                )
                            )
                        )
                    )
                )
            }
        }
    }

    /**
     * Assigns the value of each end of [data] to [source] along its path, reporting to [issues] (the holder of the fronts in use).
     * Every end's value, and the value each path holds now, is read first; if a read fails (an ERROR), nothing is assigned.
     * If an assignment fails, the paths already assigned are given back their old values, in reverse order;
     * if giving one back also fails, an ERROR says the source may be partly updated.
     */
    private suspend fun assignAll(connection: DatastoreConnection, source: TypedObject, paths: Map<DatastoreConnectionEnd, List<String>>, data: TypedObject, issues: IssueHolder) {
        val values = paths.map { (end, path) -> Triple(end, path, data.getPropertySuspend(end.name)) }
        if (issues.errors.isNotEmpty()) return
        val olds = values.map { (_, path, _) -> ownerOf(source, path).getPropertySuspend(path.last()) }
        if (issues.errors.isNotEmpty()) return
        val assigned = mutableListOf<Int>()
        for ((i, v) in values.withIndex()) {
            val (_, path, value) = v
            val before = issues.errors.size
            ownerOf(source, path).setPropertySuspend(path.last(), value)
            if (issues.errors.size > before) {
                for (j in assigned.reversed()) {
                    val (end, p, _) = values[j]
                    val b = issues.errors.size
                    ownerOf(source, p).setPropertySuspend(p.last(), olds[j])
                    if (issues.errors.size > b) {
                        issues.error(
                            null, DatastoreIssues.DSC_005_UNDO_FAILED.code, "Connection '${connection.identity}': the assignment of end '${end.name}' (${p.joinToString(".")}) could not be undone after a later assignment failed, so the source may be partly updated",
                            DatastoreIssues.DSC_005_UNDO_FAILED.hint
                        )
                    }
                }
                return
            }
            assigned.add(i)
        }
    }

    /** the object that holds the last property of 'path', navigating the path from 'obj' */
    private suspend fun ownerOf(obj: TypedObject, path: List<String>): TypedObject {
        var o = obj
        for (name in path.dropLast(1)) o = o.getPropertySuspend(name)
        return o
    }

    /** 'a.b.c' or '$self.a.b.c' as [a, b, c]; null if the expression is not such a path */
    private fun assignablePathOrNull(expression: String): List<String>? {
        val e = expression.trim().removePrefix("$SELF.")
        return when {
            PATH_REGEX.matches(e) -> e.split('.')
            else -> null
        }
    }

    /** the errors and warnings in [issues], raised while writing [item], as issues of the item */
    private fun readIssuesOf(item: DataItem, issues: IssueHolder): List<IssueDefault<DataItemIssueLocation>> {
        val loc: DataItemIssueLocation = CompositionIssueLocation(item.qualifiedIdentity)
        return issues.errors.map { IssueDefault(IssueKind.ERROR, loc, it.code, it.message, it.hint, it.data) } +
            issues.warnings.map { IssueDefault(IssueKind.WARNING, loc, it.code, it.message, it.hint, it.data) }
    }

    /** [expression] parsed by the AGL expressions processor; throws if it has errors */
    private fun parseExpression(expression: String): Expression {
        val result = Agl.registry.agl.expressions.processor!!.process(expression)
        check(result.allIssues.errors.isEmpty()) { result.allIssues.toString() }
        return result.asm!!
    }

    private fun withIssues(item: DataItem, issues: IssueCollection<DataItemIssueLocation>): DataItem = when {
        issues.isEmpty() -> item
        else -> DataItemDefault(item.parent, item.identity, item.data, item.provenance, net.akehurst.kotlinx.issues.ram.IssueHolder(item.issues.all + issues.all))
    }

}

/** Location of an issue raised by a composition: the qualified identity of the item. */
data class CompositionIssueLocation(
    val itemIdentity: List<DataItemIdentity>
) : DataItemIssueLocation

/** Provenance of a DataItem created by adapting a source item through a DatastoreConnection. */
data class ConnectionProvenance(
    val source: DatastoreIdentity,
    val target: DatastoreIdentity,
    val connection: String
) : DataItemProvenance

data class DatastoreConnectionEndDefault(
    override val name: String,
    override val typeName: String,
    override val expression: String
) : DatastoreConnectionEnd

data class DatastoreConnectionDefault(
    override val source: DatastoreIdentity,
    override val target: DatastoreIdentity,
    override val targetType: String,
    override val end: List<DatastoreConnectionEnd>,
    override val name: String? = null
) : DatastoreConnection

data class DataItemDefault(
    override val parent: DataItem?,
    override val identity: DataItemIdentity,
    override val data: TypedObject,
    override val provenance: DataItemProvenance,
    override val issues: IssueCollection<DataItemIssueLocation> = net.akehurst.kotlinx.issues.ram.IssueHolder()
) : DataItem

class DatastoreCompositionConfigurationDefault(
    override val identity: DatastoreCompositionIdentity,
    override val part: Map<Pair<DatastoreProviderIdentity, DatastoreIdentity>, DatastoreConfiguration>,
    override val connection: List<DatastoreConnection> = emptyList(),
    override val name: String = "",
    override val description: String = "",
) : DatastoreCompositionConfiguration {

    override fun toString(): String = "DatastoreCompositionConfiguration(${identity.value}${if (name.isBlank()) "" else " '$name'"})"
}

class AccessCompositionConfigurationDefault(
    override val datastoreConfiguration: DatastoreCompositionConfiguration,
    override val part: Map<DatastoreIdentity, DatastoreConfiguration>
) : AccessCompositionConfiguration {

}