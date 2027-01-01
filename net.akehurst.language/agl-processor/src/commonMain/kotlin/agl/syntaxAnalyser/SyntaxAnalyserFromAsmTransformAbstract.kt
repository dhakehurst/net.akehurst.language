/**
 * Copyright (C) 2020 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

package net.akehurst.language.agl.syntaxAnalyser

// TODO(PI-Q1): PropertyDeclaration.index was removed; lookups of the property for a child now use the position of the property in its owner
// (owner.property.getOrNull(i) / owner.property.indexOf(p)), which is not the same: not every child gives a property.

//import net.akehurst.language.asm.simple.*
import net.akehurst.language.asmTransform.processor.AsmTransformIssues
import net.akehurst.language.objectgraph.api.withTypeCache
import net.akehurst.language.issues.api.LanguageIssueKind
import net.akehurst.kotlinx.collections.mutableStackOf
import net.akehurst.language.agl.runtime.structure.RuntimeRule
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsEmbedded
import net.akehurst.language.agl.runtime.structure.RuntimeRuleRhsChoice
import net.akehurst.language.agl.runtime.structure.RuntimeRuleChoiceKind
import net.akehurst.language.agl.simple.Grammar2TransformRuleSet.Companion.toLeafAsStringTrRule
import net.akehurst.language.agl.simple.Grammar2TransformRuleSet.Companion.toSubtypeTrRule
import net.akehurst.language.agl.util.Debug
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asm.api.*
import net.akehurst.language.asm.simple.AsmPathSimple
import net.akehurst.language.asm.simple.AsmStructureSimple
import net.akehurst.language.asm.simple.AsmStructureParseIdentity
import net.akehurst.language.asm.simple.asValueName
import net.akehurst.language.asmTransform.api.AsmTransformDomain
import net.akehurst.language.asmTransform.api.AsmTransformationRule
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.asmTransform.asm.*
import net.akehurst.language.asmTransform.processor.AsmTransformInterpreter
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.asm.*
import net.akehurst.language.expressions.processor.*
import net.akehurst.language.grammar.api.GrammarRuleName
import net.akehurst.language.objectgraph.api.*
import net.akehurst.language.parser.api.Rule
import net.akehurst.language.sentence.api.InputLocation
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sentence.common.SentenceAbstract
import net.akehurst.language.sppt.api.*
import net.akehurst.language.sppt.treedata.matchedTextNoSkip
import net.akehurst.language.sppt.treedata.locationForNode
import net.akehurst.language.types.api.*
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.asm.TypeArgumentNamedSimple
import net.akehurst.language.types.asm.TypesDomainSimple

data class NodeTrRules(
    val forNode: AsmTransformationRule,
    val forChildren: AsmTransformationRule
) {
    constructor(t: AsmTransformationRule) : this(t, t)
}

data class DownData2(
    val path: ParsePath,
    val trRule: NodeTrRules
)

data class ChildData(
    val nodeInfo: SpptDataNodeInfo,
    val value: TypedObject?
)

/**
 * TypeName <=> RuleName
 *
 * @param scopeDefinition TypeNameDefiningScope -> Map<TypeNameDefiningSomethingReferencable, referencableProperty>
 * @param references ReferencingTypeName, referencingPropertyName  -> ??
 */
abstract class SyntaxAnalyserFromAsmTransformAbstract<AsmType : Any, AsmValueType : Any>(
    _typesDomain: TypesDomain,
    val asmTransform: AsmTransformDomain,
    val relevantTrRuleSet: QualifiedName,
    val objectGraph: ObjectGraphAccessorMutator
) : SyntaxAnalyserFromTreeDataAbstract<AsmType>() {

    companion object {
        private const val ns = "net.akehurst.language.agl.syntaxAnalyser"
        const val CONFIGURATION_KEY_AGL_SCOPE_MODEL = "$ns.scope.model"

        val PropertyDeclaration.isTheSingleProperty get() = this.owner.property.size == 1

        val Rule.hasOnyOneRhsItem get() = this.rhsItems.size == 1 && this.rhsItems[0].size == 1

    }

    abstract fun constructAsm(): AsmType

    /**
     * the syntax analyser for the embedded grammar [embGrmName], or null with an error issue when the asm-transform has no rule set
     * for it (EC6: an issue of the sentence, not an exception); the embedded part of the sentence is then '$nothing'
     */
    @Suppress("UNCHECKED_CAST")
    internal fun embeddedSyntaxAnalyserOrIssue(embGrmName: QualifiedName, location: InputLocation?): SyntaxAnalyserFromAsmTransformAbstract<AsmType, AsmValueType>? {
        val hasRuleSet = null != asmTransform.findNamespaceOrNull(embGrmName.front)?.findVisibleDefinitionOrNull(embGrmName.last)
        return when {
            hasRuleSet -> embeddedSyntaxAnalyser[embGrmName] as SyntaxAnalyserFromAsmTransformAbstract<AsmType, AsmValueType>?
                ?: error("Embedded SyntaxAnalyser not found for '${embGrmName.value}' in SyntaxAnalyser using TrRuleSet '${relevantTrRuleSet}'")

            else -> null.also { issues.error(location, AsmTransformIssues.ATR_102_NO_RULE_SET_FOR_EMBEDDED, "No asm-transform rule set for the embedded grammar '${embGrmName.value}', the embedded part is '\$nothing'") }
        }
    }
    abstract fun rootList(asm: AsmType): List<AsmValueType>
    abstract fun addAsmRoot(asm: AsmType, rootValue: AsmValueType): Boolean
    abstract fun removeAsmRoot(asm: AsmType, rootValue: AsmValueType): Boolean

    val typesDomain: TypesDomain get() = objectGraph.typesDomain

    private var _asm: AsmType? = null
    internal val asmOrNull: AsmType? get() = _asm

    /**
     * When true (set by [SyntaxAnalysisStream] while streaming), the parse identity of a structure is not set when it is created,
     * because its parse path is not known yet; [SyntaxAnalysisStream] sets it when the parse finishes.
     */
    internal var deferParseIdentity = false
    override val asm: AsmType get() = _asm as AsmType  //TODO: return ObjectGraph (AsmFactory should be removable!)

    val relevantRuleSet = asmTransform.findNamespaceOrNull(relevantTrRuleSet.front)?.findVisibleDefinitionOrNull(relevantTrRuleSet.last)
        ?: error("Relevant TransformRuleSet not Found for '$relevantTrRuleSet'")
    val _trf = AsmTransformInterpreter(typesDomain, objectGraph)

    init {
        objectGraph.typesDomain = TypesDomainSimple(SimpleName(_typesDomain.name.value + "+ParseNodeNamespace")).also {
            it.addAllNamespaceAndResolveImports(_typesDomain.namespace + AsmTransformInterpreter.parseNodeNamespace)
        }
    }

    private val _ruleSetHolding = mutableMapOf<AsmTransformationRule, AsmTransformRuleSet?>()

    /** the rule set (the relevant one or one it extends) that holds [rule], whose type names the rule uses (EP49) */
    private fun ruleSetHolding(rule: AsmTransformationRule): AsmTransformRuleSet? = _ruleSetHolding.getOrPut(rule) {
        val visited = mutableSetOf<AsmTransformRuleSet>()
        fun find(rs: AsmTransformRuleSet): AsmTransformRuleSet? = when {
            visited.add(rs).not() -> null
            rs.rule.any { it === rule } -> rs
            else -> rs.extends.firstNotNullOfOrNull { ref -> ref.resolved?.let { find(it) } }
        }
        find(relevantRuleSet)
    }

    internal fun findTrRuleForGrammarRuleNamedOrNull(grmRuleName: String): AsmTransformationRule? {
        return relevantRuleSet.findAllRuleForGrammarRuleOrNull(GrammarRuleName(grmRuleName))
    }

    override fun <T : Any> clear(done: Set<SyntaxAnalyser<T>>) {
        super.clear(done)
        this._trf.clear()
        // the object graph lives as long as the processor, the structures of the previous sentence must not be kept
        this.objectGraph.clearCreatedStructures()
        this._asm = null
    }

    override fun walkTree(sentence: Sentence, treeData: TreeData, skipDataAsTree: Boolean) {
        val syntaxAnalyserStack = mutableStackOf<SyntaxAnalyserFromAsmTransformAbstract<AsmType, AsmValueType>>(this)
        val downStack = mutableStackOf<DownData2>() //when null don't use branch
        val stack = mutableStackOf<ChildData>()
        val walker = object : SpptWalker {
            var isRoot = true

            /** > 0 inside an embedded tree that has no syntax analyser (EC6): its nodes are not used, the embedded part is '$nothing' */
            var skipDepth = 0
            override fun beginTree() {
                if (skipDepth > 0) return // the embedded tree of a skipped embedded node (EC6)
                // use same asm for all embedded trees
                // otherwise need to combine and adjust indexes
                // faster to use same asm in first place
                syntaxAnalyserStack.peek().setAsm(_asm ?: constructAsm())
                isRoot = true
            }

            override fun endTree() {
                if (skipDepth > 0) return // the embedded tree of a skipped embedded node (EC6)
                val root = stack.pop()
                // a root value that is a list (e.g. goal rule 'unit = decl*', A33) is held as a plain list of its (untyped) elements
                val og = syntaxAnalyserStack.peek().objectGraph
                // a root whose rule failed with no catch point is \$nothing (one error per failure, Part IV)
                val rootValue = root.value!!.let { if (it.self === net.akehurst.language.expressions.processor.EvaluationFailure) og.nothing() else it }
                syntaxAnalyserStack.peek().addAsmRoot(asm, og.untyped(rootValue) as AsmValueType)
                //do not pop the asm, leave it here, so it can be retrieved when wanted.
                // embedded ASMs are popped in endEmbedded
            }

            override fun leaf(nodeInfo: SpptDataNodeInfo) {
                if (skipDepth > 0) return
                // leaf transforms to either String or null if leaf is EmptyLeaf
                val value = syntaxAnalyserStack.peek().createValueFromLeaf(sentence, nodeInfo)
                stack.push(ChildData(nodeInfo, value))
            }

            override fun beginBranch(nodeInfo: SpptDataNodeInfo) {
                if (skipDepth > 0) return
                val parentDownData = downStack.peekOrNull()
//                val p = when {
//                    downStack.isEmpty -> AsmPathSimple.ROOT + (asmFactory.rootList(asm).size).toString()
//                    null == parentDownData -> AsmPathSimple.ROOT.plus("<error>")  // property unused
//                    isRoot -> parentDownData.path
//                    else -> syntaxAnalyserStack.peek().pathFor(parentDownData.path, parentDownData.trRule.forChildren.resolvedType.resolvedDeclaration, nodeInfo)
//                }
                val p = withReadingMarks(nodeInfo.path)
                // DP50a: below a reading of an '||' node with several readings, the paths (and so the identities) of a reading are its own
                if (nodeInfo.alt.totalMatched > 1 && isAmbiguousNode(nodeInfo)) readingMarks.add(Pair(nodeInfo.path.segments.size, "||${nodeInfo.alt.index}"))
                val tr = when {
                    isRoot -> {
                        isRoot = false
                        val trRule = syntaxAnalyserStack.peek().trRuleOrIssue(nodeInfo.node.rule.tag, sentence, sentence.locationForNode(nodeInfo.node))
                        trRule
                    }

                    else -> syntaxAnalyserStack.peek().trRuleForNode(parentDownData?.trRule?.forChildren, nodeInfo, sentence)
                }
                val ddcomp = resolveCompressed(p, tr, nodeInfo)
                downStack.push(ddcomp)
            }

            /** DP50a: (number of path segments of an '||' node, mark of the reading being walked) for each enclosing reading of an '||' node with several readings */
            val readingMarks = mutableListOf<Pair<Int, String>>()

            fun isAmbiguousNode(nodeInfo: SpptDataNodeInfo) =
                ((nodeInfo.node.rule as? RuntimeRule)?.rhs as? RuntimeRuleRhsChoice)?.choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS

            fun withReadingMarks(path: ParsePath): ParsePath = when {
                readingMarks.isEmpty() -> path
                else -> {
                    val segs = path.segments.toMutableList()
                    readingMarks.asReversed().forEach { (at, mark) -> if (at <= segs.size) segs.add(at, mark) }
                    ParsePath(segs)
                }
            }

            /** DP49: the readings of the '||' node being walked so far, by alternative index (the walker visits the readings of a node one after another) */
            val ambiguousReadings = mutableMapOf<SpptDataNode, MutableMap<Int, List<ChildData>>>()

            override fun endBranch(nodeInfo: SpptDataNodeInfo) {
                if (skipDepth > 0) return
                val opt = nodeInfo.alt.option
                val numChildren = nodeInfo.numChildrenAlternatives[opt]!!
                val adjChildren = stack.popN(numChildren)
                val downData = downStack.pop()
                val ambiguousRhs = ((nodeInfo.node.rule as? RuntimeRule)?.rhs as? RuntimeRuleRhsChoice)?.takeIf { it.choiceKind == RuntimeRuleChoiceKind.AMBIGUOUS }
                if (null != ambiguousRhs) {
                    if (nodeInfo.alt.totalMatched > 1) readingMarks.removeAt(readingMarks.lastIndex)
                    // Q13, DP49: an '||' node has one value made from all its readings, once the last one is walked
                    val readings = ambiguousReadings.getOrPut(nodeInfo.node) { mutableMapOf() }
                    readings[opt.asIndex] = adjChildren
                    if (nodeInfo.alt.index < nodeInfo.alt.totalMatched - 1) return
                    ambiguousReadings.remove(nodeInfo.node)
                    val value = syntaxAnalyserStack.peek().createValueFromAmbiguousBranch(sentence, downData, nodeInfo, readings, ambiguousRhs.options.size)
                    value?.let { setLocationFor(it.self, nodeInfo, sentence) }
                    stack.push(ChildData(nodeInfo, value))
                    return
                }
                val value = when {
                    //NothingType -> branch not used for element property value, push null for correct num children on stack
                    typesDomain.NothingType == downData.trRule.forNode.resolvedType.resolvedDefinition -> objectGraph.nothing()
                    else -> syntaxAnalyserStack.peek().createValueFromBranch(sentence, downData, nodeInfo, adjChildren)
                }
                value?.let { setLocationFor(it.self, nodeInfo, sentence) }
                (value?.self as? AsmStructure)?.let { setPropertyLocationsFor(it, adjChildren, sentence) }
                stack.push(ChildData(nodeInfo, value))
                // path = path.parent!!
            }

            override fun beginEmbedded(nodeInfo: SpptDataNodeInfo) {
                val embeddedRhs = (nodeInfo.node.rule as RuntimeRule).rhs as RuntimeRuleRhsEmbedded
                val embRuleName = embeddedRhs.embeddedStartRule.tag
                val embGrmName = embeddedRhs.embeddedRuntimeRuleSet.qualifiedName
                if (skipDepth > 0) {
                    skipDepth++
                    return
                }
                val embSyntaxAnalyser = embeddedSyntaxAnalyserOrIssue(QualifiedName(embGrmName), sentence.locationForNode(nodeInfo.node))
                if (null == embSyntaxAnalyser) {
                    skipDepth = 1
                    return
                }
                syntaxAnalyserStack.push(embSyntaxAnalyser)
                val parentPath = when {
                    isRoot -> AsmPathSimple.ROOT + (rootList(asm).size).toString()
                    else -> downStack.peek().path
                }
                val parentTr = when {
                    isRoot -> syntaxAnalyserStack.peek().trRuleOrIssue(nodeInfo.node.rule.tag, sentence, sentence.locationForNode(nodeInfo.node))
                    else -> downStack.peek().trRule.forChildren
                }
                val p = nodeInfo.path //TODO: (for AsmPath) syntaxAnalyserStack.peek().pathFor(parentPath, parentTr.resolvedType.resolvedDeclaration, nodeInfo)
                val tu = syntaxAnalyserStack.peek().trRuleOrIssue(embRuleName, sentence, sentence.locationForNode(nodeInfo.node))
                val dd = resolveCompressed(p, tu, nodeInfo)
                downStack.push(dd)
            }

            override fun endEmbedded(nodeInfo: SpptDataNodeInfo) {
                if (skipDepth > 0) {
                    skipDepth--
                    if (0 == skipDepth) stack.push(ChildData(nodeInfo, objectGraph.nothing()))
                    return
                }
                val embSyntaxAnalyser = syntaxAnalyserStack.pop()
                val embeddedAsm = embSyntaxAnalyser._asm!!
                downStack.pop()
                val value = rootList(embeddedAsm).last()
                removeAsmRoot(asm, value)
                value?.let { setLocationFor(value, nodeInfo, sentence) }
                val innerValue = objectGraph.toTypedObject(value, StdLibDefault.AnyType)
                // a grammar rule whose right-hand side is one embedded item ('query = Queries::query') has no node of its own (the runtime rule is the
                // embedded rule): its transform rule is evaluated here, with child[0] the embedded root's value (Part IV: a non-terminal gives the value of
                // the transform's rule for it, everywhere)
                val outer = syntaxAnalyserStack.peek()
                val rr = nodeInfo.node.rule as RuntimeRule
                val outerTr = if (rr.isPseudo) null else outer.findTrRuleForGrammarRuleNamedOrNull(rr.tag)
                val nodeValue = when (outerTr) {
                    null -> innerValue
                    else -> outer.createValueFromBranch(sentence, DownData2(nodeInfo.path, NodeTrRules(outerTr)), nodeInfo, listOf(ChildData(nodeInfo, innerValue)))
                        ?.also { v -> if (v.self !== value) setLocationFor(v.self, nodeInfo, sentence) }
                }
                stack.push(ChildData(nodeInfo, nodeValue))
            }

            override fun skip(skipData: TreeData) {
                // do nothing
            }

            override fun treeError(msg: String, path: PathFunction) {
                issues.error(null, AsmTransformIssues.ATR_104_TREE_ERROR, "Error '$msg' at '${path.invoke().joinToString(separator = "/")}'")
            }

        }
        // lookups on types are cached while the tree is walked: the transform rules evaluate expressions for every node
        objectGraph.withTypeCache { treeData.traverseTreeDepthFirst(walker, false) }
    }

    internal fun setAsm(value: AsmType) {
        this._asm = value
    }

    private fun asmPathFor(parentPath: AsmPath, parentType: TypeDefinition, nodeInfo: SpptDataNodeInfo): AsmPath {
        return when (parentType) {
            is PrimitiveType -> parentPath
            is UnionType -> parentPath
            is CollectionType -> parentPath.plus(nodeInfo.child.index.toString())
            is TupleType -> {
                val prop = parentType.property.getOrNull(nodeInfo.child.propertyIndex)
                prop?.let { parentPath.plus(prop.name.value) } ?: parentPath.plus("<error>")
            }

            is DataType -> {
                when {
                    parentType.subtypes.isNotEmpty() -> parentPath
                    else -> {
                        val prop = parentType.property.getOrNull(nodeInfo.child.propertyIndex)
                        val elem = prop?.let { prop.name.value } ?: "<error>"
                        parentPath.plus(elem)
                    }
                }
            }

            else -> when (parentType) {
                typesDomain.NothingType -> parentPath.plus("<error>")
                typesDomain.AnyType -> parentPath.plus("<any>") // FIXME:
                else -> error("Should not happen")
            }
        }
    }

    /**
     * the transformation rule for the grammar rule, or (with an error issue) a rule that gives nothing,
     * e.g. when the transform definition has errors (a missing rule), so that analysis ends gracefully instead of throwing
     */
    // the sentence, and the grammar rules already reported as missing in it (AT-Q16)
    private var _missingRulesSentence: Sentence? = null
    private val _missingRulesReported = mutableSetOf<String>()

    private fun trRuleOrIssue(grammarRuleName: String, sentence: Sentence, location: InputLocation?): AsmTransformationRule =
        findTrRuleForGrammarRuleNamedOrNull(grammarRuleName) ?: run {
            if (_missingRulesSentence !== sentence) {
                _missingRulesSentence = sentence
                _missingRulesReported.clear()
            }
            // once per grammar rule per sentence (AT-Q16), located on the sentence text of the first node (AT-Q7)
            if (_missingRulesReported.add(grammarRuleName)) {
                issues.error(location, AsmTransformIssues.ATR_103_NO_RULE_FOR_GRAMMAR_RULE, "No transformation rule found for grammar rule '$grammarRuleName' (the transform definition may have errors)")
            }
            asmTransformationRule(StdLibDefault.NothingType, RootExpressionDefault.NOTHING)
        }

    private fun trRuleForNode(parentTrRule: AsmTransformationRule?, nodeInfo: SpptDataNodeInfo, sentence: Sentence): AsmTransformationRule {
        //val parentType = parentTrRule?.resolvedType
        val parentTypeDecl = parentTrRule?.resolvedType?.resolvedDefinition
        val nodeRule = nodeInfo.node.rule
        return when {
            null == parentTypeDecl -> asmTransformationRule(StdLibDefault.NothingType, RootExpressionDefault.NOTHING)
            /*
            nodeRule.isOptional -> when {
                nodeRule.isPseudo -> transformationRule(SimpleTypeModelStdLib.AnyType.nullable(), RootExpressionSimple.SELF)
                else -> {
                    // special case compressed rule
                    this.findTrRuleForGrammarRuleNamedOrNull(nodeInfo.node.rule.tag) ?: error("Should not happen")
                }
            }

            nodeRule.isListSimple -> when {
                nodeRule.isPseudo -> transformationRule(
                    SimpleTypeModelStdLib.List.type(listOf(SimpleTypeModelStdLib.AnyType.asTypeArgument)),
                    EXPRESSION_CHILDREN
                )

                else -> {
                    // special case compressed rule - no pseudo node for list
                    this.findTrRuleForGrammarRuleNamedOrNull(nodeInfo.node.rule.tag) ?: error("Should not happen")
                }
            }

            nodeRule.isListSeparated -> when {
                nodeRule.isPseudo -> transformationRule(
                    SimpleTypeModelStdLib.List.type(listOf(SimpleTypeModelStdLib.AnyType.asTypeArgument)),
                    EXPRESSION_CHILDREN
                )

                else -> {
                    // special case compressed rule - no pseudo node for list
                    this.findTrRuleForGrammarRuleNamedOrNull(nodeInfo.node.rule.tag) ?: error("Should not happen")
                }
            }
*/
            else -> when {
                nodeRule.isPseudo -> asmTransformationRule(StdLibDefault.AnyType, RootExpressionDefault.SELF)
                /*
                nodeRule.isPseudo -> { //TODO: check if isPseudo maybe just need to return self..higher TR-rule handles pars-tree-nodes?
                    //must be group or choice
                    when (parentTypeDecl) {
                        is StructuredType -> {
                            val propType = parentTypeDecl.property.getOrNull(nodeInfo.child.propertyIndex)?.typeInstance
                            when (propType) {
                                null -> transformationRule(StdLibDefault.NothingType, RootExpressionSimple.NOTHING) // no property when non-term is a literal
                                else -> transformationRule(propType, RootExpressionSimple.SELF)
                            }
                        }

                        is TupleType -> {
                            val pt = (parentType as TupleTypeInstance).typeArguments.getOrNull(nodeInfo.child.propertyIndex)
                            when (pt) {
                                null -> transformationRule(StdLibDefault.NothingType, RootExpressionSimple.NOTHING) // no arg when non-term is a literal
                                else -> transformationRule(pt.type, RootExpressionSimple.SELF)
                            }
                        }

                        is UnionType -> {
                            val idx = when { //FIXME: why do we need this difference here ?
                                nodeRule.isList -> nodeInfo.parentAlt.option.asIndex
                                else -> nodeInfo.alt.option.asIndex
                            }
                            val subtype =parentTypeDecl.alternatives[idx]
                            transformationRule(subtype, RootExpressionSimple.SELF)
                        }

                        is SpecialTypeSimple -> {
                            transformationRule(StdLibDefault.AnyType, RootExpressionSimple.SELF)
                        }

                        is PrimitiveType -> {
                            transformationRule(StdLibDefault.AnyType, RootExpressionSimple.SELF)
                        }

                        else -> error("Unsupported type '${parentTypeDecl::class.simpleName}'")
                    }

                }
*/
                else -> this.trRuleOrIssue(nodeInfo.node.rule.tag, sentence, sentence.locationForNode(nodeInfo.node))
            }
        }
    }

    /*
        private fun trRuleForNode(parentTrRule: TransformationRule?, nodeInfo: SpptDataNodeInfo): TransformationRule {
            return when {
            null == parentTrRule -> typeModel.NothingType.type().toNoActionTrRule() // property unused
            parentTrRule.resolvedType.isNullable -> trRuleForParentOptional(parentTrRule, nodeInfo)
            nodeInfo.node.rule.isEmbedded -> trRuleForEmbedded(parentTrRule, nodeInfo)
            else -> {
                val parentType = parentTrRule.resolvedType.declaration
                when (parentType) {
                    is PrimitiveType -> parentTrRule
                    is UnnamedSupertypeType -> trRuleForParentUnnamedSuperType(parentTypeUsage, nodeInfo)
                    is CollectionType -> when (parentType) {
                        SimpleTypeModelStdLib.List -> trRuleForParentListSimple(parentTypeUsage, nodeInfo)
                        SimpleTypeModelStdLib.ListSeparated -> trRuleForParentListSeparated(parentTypeUsage, nodeInfo)
                        else -> error("Should not happen")
                    }

                    is TupleType -> trRuleForParentTuple(parentType, nodeInfo)
                    is DataType -> trRuleForParentElement(parentType, nodeInfo)
                    else -> when (parentType) {
                        typeModel.NothingType -> typeModel.NothingType.type().toNoActionTrRule()
                        typeModel.AnyType -> TODO()
                        else -> error("Should not happen")
                    }
                }
            }
        }
    }
*/
    private fun typeForParentOptional(parentTypeUsage: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        // nodes map to runtime-rules, not user-rules
        // if user-rule only had one optional item, then runtime-rule is 'compressed, i.e. no pseudo rule for the option
        if (Debug.CHECK) check(parentTypeUsage.isNullable)
        return parentTypeUsage.notNullable()
    }

    private fun typeForEmbedded(parentTypeUsage: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        // need to skip over the embedded node and use type of its child
        if (Debug.CHECK) check(nodeInfo.node.rule.isEmbedded)
        val type = parentTypeUsage.resolvedDefinition
        return when (type) {
            is DataType -> {
                val prop = type.property.getOrNull(nodeInfo.child.propertyIndex)
                prop?.typeInstance ?: typesDomain.NothingType.type()
            }

            else -> parentTypeUsage
        }
    }

    private fun typeForParentListSimple(parentTypeUsage: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        // nodes map to runtime-rules, not user-rules
        // if user-rule only had one list item, then runtime-rule is 'compressed, i.e. no pseudo rule for the list
        if (Debug.CHECK) check(parentTypeUsage.resolvedDefinition == StdLibDefault.List)
        val itemTypeUse = parentTypeUsage.typeArguments[0]
        return itemTypeUse as TypeInstance
    }

    private fun typeForParentListSeparated(parentTypeUsage: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        // nodes map to runtime-rules, not user-rules
        // if user-rule only had one slist item, then runtime-rule is 'compressed, i.e. no pseudo rule for the slist
        if (Debug.CHECK) check(parentTypeUsage.resolvedDefinition == StdLibDefault.ListSeparated)
        // ListSeparated<E, I, S>: items (even child index) are I, separators (odd) are S
        val index = 1 + nodeInfo.child.index % 2
        val childTypeUse = parentTypeUsage.typeArguments[index]
        return childTypeUse as TypeInstance
    }

    private fun typeForParentUnnamedSuperType(parentTypeUsage: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        if (Debug.CHECK) check(parentTypeUsage.isNullable)
        val tu = (parentTypeUsage.resolvedDefinition as UnionType).alternatives[nodeInfo.alt.option.asIndex]
        return tu
    }

    private fun typeForParentTuple(parentType: TupleType, nodeInfo: SpptDataNodeInfo): TypeInstance {
        val prop = parentType.property.getOrNull(nodeInfo.child.propertyIndex)
        return typeForProperty(prop, nodeInfo)
    }

    private fun typeForParentElement(parentType: DataType, nodeInfo: SpptDataNodeInfo): TypeInstance {
        return when {
            parentType.subtypes.isNotEmpty() -> {
                val t = parentType.subtypes[nodeInfo.parentAlt.option.asIndex]
                return t
            }

            else -> {
                val prop = parentType.property.getOrNull(nodeInfo.child.propertyIndex)
                typeForProperty(prop, nodeInfo)
            }
        }
    }

    private fun resolveElementSubtype(typeUse: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        val type = typeUse.resolvedDefinition
        return when {
            type is DataType && type.subtypes.isNotEmpty() -> {
                val t = type.subtypes[nodeInfo.alt.option.asIndex]
                t
            }

            else -> typeUse
        }
    }

    private fun typeForProperty(prop: PropertyDeclaration?, nodeInfo: SpptDataNodeInfo): TypeInstance {
        return when {
            null == prop -> typesDomain.NothingType.type() // property unused
            prop.typeInstance.isNullable -> prop.typeInstance//typeForOptional(propTypeUse, nodeInfo)
            else -> {
                val propType = prop.typeInstance.resolvedDefinition
                when (propType) {
                    is PrimitiveType -> (prop.typeInstance)
                    is UnionType -> {
                        val tu = resolveUnnamedSuperTypeSubtype(prop.typeInstance, nodeInfo)
                        when (tu.resolvedDefinition) {
                            is TupleType -> (tu)
                            else -> (prop.typeInstance)
                        }
                        //NodeTypes(tu)
                        //NodeTypes(prop.typeUse)//typeForUnnamedSuperType(propTypeUse, nodeInfo)
                    }

                    is CollectionType -> (prop.typeInstance)
                    is TupleType -> (prop.typeInstance)
                    is DataType -> (prop.typeInstance)
                    else -> when (propType) {
                        typesDomain.NothingType -> typesDomain.NothingType.type()
                        typesDomain.AnyType -> TODO()
                        else -> error("Should not happen")
                    }
                }
            }
        }
    }

    internal fun resolveCompressed(p: ParsePath, trRule: AsmTransformationRule, nodeInfo: SpptDataNodeInfo): DownData2 {
        val typeDecl = trRule.resolvedType.resolvedDefinition
        return when {
            typeDecl is StructuredType && nodeInfo.node.rule.isOptional && nodeInfo.node.rule.hasOnyOneRhsItem && nodeInfo.node.rule.rhsItems[0][0].isTerminal -> {
                DownData2(p, NodeTrRules(trRule, StdLibDefault.String.toLeafAsStringTrRule()))
            }

            typeDecl is DataType && typeDecl.property.size == 1 -> {
                // special cases where PT is compressed for lists (and optionals)
                when {
                    typeDecl.property.first().typeInstance.isNullable -> {
                        val fProp = typeDecl.property.first()
                        val pp = p.plus(fProp.name.value)
                        //DownData2(pp, NodeTrRules(trRule, fProp.typeInstance.toSelfAssignChild0TrRule()))
                        DownData2(p, NodeTrRules(trRule))
                    }

                    nodeInfo.node.rule.isOptional -> DownData2(p, NodeTrRules(trRule))
                    nodeInfo.node.rule.isList -> {
                        val fProp = typeDecl.property.first()
                        val pp = p.plus(fProp.name.value)
                        //DownData2(pp, NodeTrRules(trRule, fProp.typeInstance.toSelfAssignChild0TrRule()))
                        DownData2(p, NodeTrRules(trRule))//, fProp.typeInstance))
                    }

                    else -> DownData2(p, NodeTrRules(trRule))
                }
            }

            typeDecl is UnionType -> {
                when {
                    // special cases where PT is compressed for choice of concats
                    nodeInfo.node.rule.isChoice -> {
                        // the union member of the option, mapped statically (the members are distinct, not one per option)
                        val member = trRule.unionMemberIndexByOption.getOrNull(nodeInfo.alt.option.asIndex)?.let { typeDecl.alternatives.getOrNull(it) }
                        when {
                            member?.resolvedDefinitionOrNull is TupleType -> DownData2(p, NodeTrRules(trRule, member.toSubtypeTrRule()))
                            else -> DownData2(p, NodeTrRules(trRule))
                        }
                    }

                    else -> DownData2(p, NodeTrRules(trRule))
                }
            }

            else -> DownData2(p, NodeTrRules(trRule))
        }
    }

    private fun resolveUnnamedSuperTypeSubtype(typeUse: TypeInstance, nodeInfo: SpptDataNodeInfo): TypeInstance {
        val type = typeUse.resolvedDefinition
        return when {
            type is UnionType -> when {
                nodeInfo.node.rule.isChoice && type.alternatives.isNotEmpty() -> {
                    val t = type.alternatives[nodeInfo.alt.option.asIndex]
                    t
                }

                else -> typeUse
            }

            else -> typeUse
        }
    }

    /**
     * Records where the value of each String (or List of String) property of 'structure' is in the sentence:
     * the location of the direct child parse node whose value equals the property value.
     * Children are taken in order, each at most once, so two properties with the same text get different locations.
     * A property whose value does not come from a direct child (e.g. computed by the transform) gets no location.
     */
    private fun setPropertyLocationsFor(structure: AsmStructure, children: List<ChildData>, sentence: Sentence) {
        val used = mutableSetOf<Int>()
        structure.propertyOrdered.forEach { prop ->
            // a name in a 'ref' property is held as an (unresolved) reference (EP36), its location is that of the name as written
            val pv = when (val v = prop.value) {
                is AsmReference -> v.written
                else -> v
            }
            val isText = pv is String || (pv is List<*> && pv.isNotEmpty() && pv.all { it is String })
            if (isText) {
                val idx = children.indices.firstOrNull { i -> i !in used && children[i].value?.self == pv }
                if (null != idx) {
                    used.add(idx)
                    locationMap.addPropertyLocation(structure, prop.name.value, sentence.locationForNode(children[idx].nodeInfo.node))
                }
            }
        }
    }

    internal fun createValueFromLeaf(sentence: Sentence, target: SpptDataNodeInfo): TypedObject? = when {
        target.node.rule.isEmptyTerminal -> objectGraph.nothing() // for empty or optional rules
        target.node.rule.isEmptyListTerminal -> null  // return null for empty lists

        else -> {
            val v = sentence.matchedTextNoSkip(target.node)
            objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, v)
        }
    }

    internal fun createValueFromBranch(sentence: Sentence, downData: DownData2, target: SpptDataNodeInfo, children: List<ChildData>): TypedObject? =
        createValueFromBranch2(sentence, downData, target, children)

    /**
     * DP49: the value of an '||' node: its rule evaluated with '\$ambiguity[k]' the children of reading k (what 'child' is in that
     * alternative), or \$nothing for an alternative with no reading. Each reading's children were made from their own walk of the
     * subtree, so a subtree shared by two readings has its own values in each (DP50a).
     */
    internal fun createValueFromAmbiguousBranch(sentence: Sentence, downData: DownData2, target: SpptDataNodeInfo, readings: Map<Int, List<ChildData>>, numAlternatives: Int): TypedObject? {
        if (typesDomain.NothingType == downData.trRule.forNode.resolvedType.resolvedDefinition) return objectGraph.nothing()
        val places = (0 until numAlternatives).map { k ->
            readings[k]?.let { children -> objectGraph.createCollectionFromQualifiedName(StdLibDefault.List.qualifiedName, children.mapNotNull { it.value }) }
                ?: objectGraph.nothing()
        }
        val ambiguity = objectGraph.createCollectionFromQualifiedName(StdLibDefault.List.qualifiedName, places)
        val extra = mapOf(AsmTransformInterpreter.AMBIGUITY.value to ambiguity)
        // 'child', 'children' and '\$alternative' are static errors in such a rule; at run time they are those of the first reading
        val first = readings.entries.minBy { it.key }
        return createValueFromBranch2(sentence, downData, target, first.value, extra)
    }

    private fun createValueFromBranch2(sentence: Sentence, downData: DownData2, target: SpptDataNodeInfo, children: List<ChildData>, extra: Map<String, TypedObject> = emptyMap()): TypedObject {
        // optional children should have value Nothing, if it is an empty list then it will contain null
        val asmChildren = children.mapNotNull { it.value }
        val childrenAsmList = when {
            target.node.rule.isListSeparated -> objectGraph.createCollectionFromQualifiedName(StdLibDefault.ListSeparated.qualifiedName, asmChildren)
            else -> objectGraph.createCollectionFromQualifiedName(StdLibDefault.List.qualifiedName, asmChildren)
        }
        val asmMatchedText = objectGraph.createPrimitiveValue(StdLibDefault.String.qualifiedTypeName, sentence.matchedTextNoSkip(target.node))

        val parsePath = objectGraph.any(downData.path)
        val alternative = objectGraph.createPrimitiveValue(StdLibDefault.Integer.qualifiedTypeName, target.alt.option.value.toLong())
//        val selfType = when {
//            // target.node.rule.isTerminal -> AsmTransformInterpreter.PARSE_NODE_TYPE_LEAF
//            target.node.rule.isListSeparated -> AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SEPARATED
//            else -> AsmTransformInterpreter.PARSE_NODE_TYPE_BRANCH_SIMPLE
//        }

        val props = mapOf(
            Pair(AsmTransformInterpreter.PATH.value, parsePath),
            Pair(AsmTransformInterpreter.ALTERNATIVE.value, alternative),
            Pair(AsmTransformInterpreter.CHILDREN.value, childrenAsmList),
            Pair(AsmTransformInterpreter.CHILD.value, childrenAsmList),
            Pair(AsmTransformInterpreter.MATCHED_TEXT.value, asmMatchedText),
        ) + extra
        val typeArgs = mapOf(
            Pair(AsmTransformInterpreter.PATH.value, parsePath.type),
            Pair(AsmTransformInterpreter.ALTERNATIVE.value, alternative.type),
            Pair(AsmTransformInterpreter.CHILDREN.value, childrenAsmList.type), //StdLibDefault.List.type(listOf(StdLibDefault.AnyType.asTypeArgument))),
            Pair(AsmTransformInterpreter.CHILD.value, childrenAsmList.type),
            Pair(AsmTransformInterpreter.MATCHED_TEXT.value, asmMatchedText.type)
        ) + extra.mapValues { it.value.type }
        // the children keep their types: a rule's value whose type is not in the value itself (e.g. an enum literal over AsmSimple) stays typed
        val self = objectGraph.createTupleValueWithTypes(typeArgs, props, keepTypedValues = true)


        //TODO: use factory, requires TransformInterpreter to be generic on SelfType
        val typedSelf = self //TypedObjectAsmValue(selfType, self as AsmValue) //asmFactory.toTypedObject(self, selfType)
        val evc = EvaluationContext.of(mapOf(AsmTransformInterpreter.SELF to typedSelf))

//        val evcValues = mapOf(
//            AsmTransformInterpreter.PATH.value to parsePath,
//            AsmTransformInterpreter.ALTERNATIVE.value to alternative,
//            AsmTransformInterpreter.CHILDREN.value to childrenAsmList,
//            AsmTransformInterpreter.CHILD.value to childrenAsmList,
//            AsmTransformInterpreter.MATCHED_TEXT.value to asmMatchedText
//        )
//        val evc = EvaluationContext.of(evcValues)

        val tr = downData.trRule.forNode
        _trf.clear()
        val asm = _trf.evaluate(evc, tr, ruleSetHolding(tr))
        if (asm.self is AsmStructureSimple) { //FIXME: don't like this here...hacky!
            val self = asm.self as AsmStructureSimple
            self.parsePath = downData.path.toString()
            // the same structure can be the value of several nested parse nodes (e.g. a choice); its identity is from the innermost one
            if (self.hasIdentity.not() && deferParseIdentity.not()) self.setIdentity(AsmStructureParseIdentity((sentence as? SentenceAbstract)?.identity, self.qualifiedTypeName, self.parsePath))
            //self.setProperty(AsmTransformInterpreter.MATCHED_TEXT.asValueName, asmMatchedText, self.property.size)
        }
        // keep the kind of each issue (e.g. a warning for navigating \$nothing stays a warning).
        // An issue found while evaluating points at the part of the sentence being transformed, the message names the rule (issue #20, ER7)
        if (_trf.issues.isNotEmpty()) {
            val nodeLocation = sentence.locationForNode(target.node)
            _trf.issues.forEach {
                val loc = it.location ?: nodeLocation
                // the expression interpreter quotes the expression
                val msg = "${it.message}, of the transform rule for grammar rule '${target.node.rule.tag}'"
                when (it.kind) {
                    LanguageIssueKind.ERROR -> super.issues.error(loc, it.code, msg, it.hint, data = it.data)
                    LanguageIssueKind.WARNING -> super.issues.warn(loc, it.code, msg, it.hint, data = it.data)
                    else -> super.issues.info(loc, it.code, msg, it.hint, data = it.data)
                }
            }
        }
        return asm
    }

    /*
        private fun createValueFromBranch1(sentence: Sentence, downData: DownData2, target: SpptDataNodeInfo, children: List<ChildData>): Any? {
            val targetType = findTrRuleForGrammarRuleNamedOrNull(target.node.rule.tag)

            return when {
                downData.trRule.forNode.resolvedType.isNullable && target.node.rule.isOptional -> {
                    val child = children[0]
                    when {
                        null == child.value -> null
                        else -> {
                            val nonOptChildren = listOf(ChildData(child.nodeInfo, child.value))
                            child.value as AsmValue
                        }
                    }
                }

                target.node.rule.isEmbedded -> children[0].value as AsmValue
                else -> {
                    val type = downData.trRule.forNode.resolvedType.resolvedDeclaration
                    when (type) {
                        is PrimitiveType -> {
                            createStringValueFromBranch(sentence, target)
                        }

                        is UnionType -> {
                            val actualType = type.alternatives[target.alt.option.asIndex].resolvedDeclaration
                            when (actualType) {
                                is TupleType -> createTupleFrom(sentence, actualType, downData.path, children)
                                else -> children[0].value as AsmValue
                            }
                        }

                        is CollectionType -> when (type) {

                            StdLibDefault.List -> {
                                when {
                                    null != targetType && targetType.resolvedType.resolvedDeclaration != StdLibDefault.List && targetType.resolvedType.resolvedDeclaration is DataType -> {
                                        val propValue = when {
                                            target.node.rule.isListSeparated -> {
                                                /*
                                                val alist = createListSimpleValueFromBranch(
                                                    target,
                                                    downData.path,
                                                    children.map { it.value as AsmValue? },
                                                    type
                                                )
                                                val els = alist.elements.toSeparatedList<AsmValue, AsmValue, AsmValue>().items
                                                 */
                                                val sepList = createListSeparatedItemsValueFromBranch(target, downData.path, children, type)
                                                sepList
                                            }

                                            else -> createListSimpleValueFromBranch(target, downData.path, children.map { it.value as AsmValue? }, type)
                                        }
                                        val propDecl = (targetType.resolvedType.resolvedDeclaration as DataType).property.first()
                                        val el = createAsmStructure(downData.path, targetType.resolvedType.resolvedDeclaration.qualifiedName)
                                        setPropertyFromDeclaration(el, propDecl, propValue)
                                        el
                                    }

                                    else -> createListSimpleValueFromBranch(target, downData.path, children.map { it.value as AsmValue? }, type)
                                }
                            }

                            StdLibDefault.ListSeparated -> {
                                when {
                                    null != targetType && targetType.resolvedType.resolvedDeclaration != StdLibDefault.ListSeparated && targetType.resolvedType.resolvedDeclaration is DataType -> {
                                        val propValue = createListSeparatedValueFromBranch(target, downData.path, children.map { it.value }, type)
                                        val propDecl = (targetType.resolvedType.resolvedDeclaration as DataType).property.first()
                                        val el = createAsmStructure(downData.path, targetType.resolvedType.resolvedDeclaration.qualifiedName)
                                        setPropertyFromDeclaration(el, propDecl, propValue)
                                        el
                                    }

                                    else -> createListSeparatedValueFromBranch(target, downData.path, children.map { it.value }, type)
                                }
                            }

                            else -> error("Should not happen")
                        }

                        is TupleType -> {
                            createTupleFrom(sentence, type, downData.path, children)
                        }

                        is DataType -> {
                            if (type.subtypes.isNotEmpty()) {
                                if (Debug.CHECK) check(1 == children.size)
                                children[0].value as AsmValue
                            } else {
                                val el = createAsmStructure(downData.path, type.qualifiedName)
                                for (propDecl in type.property) {
                                    val propType = propDecl.typeInstance.resolvedDeclaration
                                    val propValue: Any? = when (propType) {
                                        is PrimitiveType -> {
                                            val childData = children[propDecl.owner.property.indexOf(propDecl)]
                                            createStringValueFromBranch(sentence, childData.nodeInfo)
                                        }

                                        is CollectionType -> when (propType) {
                                            StdLibDefault.List -> {
                                                when {
                                                    target.node.rule.isListSimple && target.node.option == RulePosition.OPTION_MULTI_EMPTY -> asmFactory.listOfValues(emptyList())
                                                    target.node.rule.isList -> createList(target, children.map { it.value as AsmValue })
                                                    else -> {
                                                        val childData = children[propDecl.owner.property.indexOf(propDecl)]
                                                        when {
                                                            childData.nodeInfo.node.rule.isList -> when {
                                                                null == childData.value -> asmFactory.listOfValues(emptyList())
                                                                childData.value is AsmList -> createList(childData.nodeInfo, childData.value.elements)
                                                                childData.value is AsmStructure -> childData.value.property.values.first().value as AsmList
                                                                else -> asmFactory.listOfValues(listOf(childData.value as AsmValue))
                                                            }

                                                            else -> error("Internal Error: cannot create a ListSimple from '$childData'")
                                                        }
                                                    }
                                                }
                                            }

                                            StdLibDefault.ListSeparated -> {
                                                when {
                                                    //childData.nodeInfo.node.rule.isEmptyTerminal -> AsmListSeparatedSimple(emptyList())
                                                    target.node.rule.isListSeparated && target.node.option == RulePosition.OPTION_MULTI_EMPTY -> asmFactory.listOfSeparatedValues(
                                                        emptyListSeparated()
                                                    )

                                                    target.node.rule.isList -> asmFactory.listOfSeparatedValues(
                                                        children.map { it.value!! }.toSeparatedList()
                                                    )

                                                    else -> {
                                                        val childData = children[propDecl.owner.property.indexOf(propDecl)]
                                                        when {
                                                            childData.nodeInfo.node.rule.isList -> when {
                                                                null == childData.value -> asmFactory.listOfSeparatedValues(emptyListSeparated())
                                                                childData.value is AsmListSeparated -> childData.value
                                                                childData.value is AsmList -> asmFactory.listOfSeparatedValues(childData.value.elements.toSeparatedList())
                                                                childData.value is AsmStructure -> childData.value.property.values.first().value as AsmListSeparated
                                                                else -> asmFactory.listOfSeparatedValues(listOf(childData.value as AsmValue).toSeparatedList())
                                                            }

                                                            else -> error("Internal Error: cannot create a ListSeparated from '$childData'")
                                                        }
                                                    }
                                                }
                                            }

                                            else -> error("Should not happen")
                                        }

                                        else -> {
                                            val childData = children[propDecl.owner.property.indexOf(propDecl)]
                                            childData.value as AsmValue?
                                        }
                                    }
                                    setPropertyFromDeclaration(el, propDecl, propValue)
                                }
                                el
                            }
                        }

                        else -> when (type) {
                            typeModel.NothingType -> error("Internal Error: items should not have type 'NothingType'")
                            typeModel.AnyType -> {
                                TODO()
                                /*
                        val actualType = this.findVisibleTypeForGrammarRuleOrNull(target.name) ?: error("Internal Error: cannot find actual type for ${target.name}")
                        when (actualType.type) {
                            is AnyType -> {// when {
                                //must be a choice in a group
                                val choice = _mapToGrammar(target.runtimeRuleSetNumber, target.runtimeRuleNumber) as Choice
                                when (choice.alternative.size) {
                                    1 -> {
                                        val ch = target.children[0]
                                        val childType = this.findVisibleTypeForGrammarRuleOrNull(ch.name) ?: error("Internal Error: cannot find type for ${ch.name}")
                                        val chPath = path
                                        //val childsScope = scope
                                        createValue(ch, chPath, childType)//, childsScope)
                                    }

                                    else -> {
                                        TODO()
                                    }
                                }
                                //else -> error("Internal Error: cannot find actual type for ${target.name}")
                            }

                            else -> createValue(target, path, actualType)//, scope)
                        }
                         */
                            }

                            else -> error("Should not happen")
                        }
                    }
                }
            }
        }

        private fun createValueFor(sentence: Sentence, type: TypeDefinition, path: AsmPath, childData: ChildData): Any = when (type) {
            is PrimitiveType -> createStringValueFromBranch(sentence, childData.nodeInfo)
            is UnionType -> TODO()
            is CollectionType -> TODO()
            is TupleType -> createTupleFrom(sentence, type, path, childData.value as List<ChildData>)
            is DataType -> createElementFrom(sentence, type, path, childData.value as List<ChildData>)
            else -> when (type) {
                typeModel.NothingType -> TODO()
                typeModel.AnyType -> TODO()
                else -> error("Shold not happen")
            }
        }

        private fun createStringValueFromBranch(sentence: Sentence, target: SpptDataNodeInfo): Any = when {
            target.node.startPosition == target.node.nextInputNoSkip -> asmFactory.nothingValue()
            else -> {
                val str = sentence.matchedTextNoSkip(target.node)
                asmFactory.primitiveValue(StdLibDefault.String.qualifiedTypeName, str)
            }
        }

        private fun createList(nodeData: SpptDataNodeInfo, list: List<AsmValue>): Any {
            return when {
                nodeData.node.rule.isListSimple -> asmFactory.listOfValues(list)
                nodeData.node.rule.isListSeparated -> {
                    val rhs = (nodeData.node.rule as RuntimeRule).rhs as RuntimeRuleRhsListSeparated
                    when {
                        rhs.separatorRhsItem.isTerminal -> asmFactory.listOfValues(list.toSeparatedList<AsmValue, AsmValue, AsmValue>().items)
                        else -> asmFactory.listOfValues(list.toSeparatedList<AsmValue, AsmValue, AsmValue>().separators)
                    }
                }

                else -> error("Internal error: List kind not handled")
            }
        }

        private fun createListSimpleValueFromBranch(target: SpptDataNodeInfo, path: AsmPath, children: List<AsmValue?>, type: TypeDefinition): Any {
            if (Debug.CHECK) check(type == StdLibDefault.List)
            return when {
                target.node.rule.isEmptyTerminal -> asmFactory.listOfValues(emptyList())
                target.node.rule.isEmptyListTerminal -> asmFactory.listOfValues(emptyList())
                target.node.rule.isListSimple -> asmFactory.listOfValues(children.filterNotNull())
                else -> error("Internal Error: cannot create a List from '$target'")
            }
        }

        private fun createListSeparatedValueFromBranch(target: SpptDataNodeInfo, path: AsmPath, children: List<Any?>, type: TypeDefinition): Any {
            if (Debug.CHECK) check(type == StdLibDefault.ListSeparated)
            return when {
                target.node.rule.isEmptyTerminal -> asmFactory.listOfSeparatedValues(emptyListSeparated())
                target.node.rule.isEmptyListTerminal -> asmFactory.listOfSeparatedValues(emptyListSeparated())
                target.node.rule.isListSeparated -> {
                    val sList = (children as List<Any>).toSeparatedList<Any, Any, Any>()
                    asmFactory.listOfSeparatedValues(sList)
                }

                else -> error("Internal Error: cannot create a List(Separated) from '$target'")
            }
        }

        private fun createListSeparatedItemsValueFromBranch(target: SpptDataNodeInfo, path: AsmPath, children: List<Any?>, type: TypeDefinition): Any {
            if (Debug.CHECK) check(type == StdLibDefault.ListSeparated)
            return when {
                target.node.rule.isEmptyTerminal -> asmFactory.listOfValues(emptyList())
                target.node.rule.isEmptyListTerminal -> asmFactory.listOfValues(emptyList())
                target.node.rule.isListSeparated -> {
                    val sList = (children as List<Any>).toSeparatedList<Any, Any, Any>()
                    asmFactory.listOfValues(sList.items)
                }

                else -> error("Internal Error: cannot create a List(Separated) from '$target'")
            }
        }

        private fun createTupleFrom(sentence: Sentence, type: TupleType, path: AsmPath, children: List<ChildData>): Any {
            val el = createAsmStructure(path, type.qualifiedName) // TODO: should have a createTuple method

            for (propDecl in type.property) {
                val propChildData = children[propDecl.owner.property.indexOf(propDecl)]
                val propValue = propChildData.value //createValueFor(sentence, propType.type, path, propChildData)
                setPropertyFromDeclaration(el, propDecl, propValue as AsmValue?)
            }
            return el
        }

        private fun createElementFrom(sentence: Sentence, type: DataType, path: AsmPath, children: List<ChildData>): Any {
            return if (type.subtypes.isNotEmpty()) {
                if (Debug.CHECK) check(1 == children.size)
                children[0].value as AsmStructure
            } else {
                val el = createAsmStructure(path, type.qualifiedName)
                for (propDecl in type.property) {
                    val propPath = path + propDecl.name.value
                    val propType = propDecl.typeInstance.resolvedDeclaration
                    val childData = children[propDecl.owner.property.indexOf(propDecl)]
                    val propValue = when (propType) {
                        is PrimitiveType -> {
                            createStringValueFromBranch(sentence, childData.nodeInfo)
                        }

                        is CollectionType -> when (propType) {
                            StdLibDefault.List -> {
                                when {
                                    childData.nodeInfo.node.rule.isEmptyTerminal -> asmFactory.listOfValues(emptyList())
                                    childData.nodeInfo.node.rule.isEmptyListTerminal -> asmFactory.listOfValues(emptyList())
                                    childData.nodeInfo.node.rule.isList -> when {
                                        childData.value is AsmList -> childData.value
                                        childData.value is AsmStructure -> childData.value.property.values.first().value as AsmList

                                        else -> TODO()
                                    }

                                    else -> error("Internal Error: cannot create a List from '$childData'")
                                }
                            }

                            StdLibDefault.ListSeparated -> {
                                TODO()
                            }

                            else -> error("Should not happen")
                        }

                        is TupleType -> createTupleFrom(sentence, propType, path, childData.value as List<ChildData>)

                        is UnionType -> {
                            val opt = childData.nodeInfo.parentAlt.option
                            if (RulePosition.OPTION_NONE == opt) error("Should not happen")
                            val actualType = propType.alternatives[opt.asIndex].resolvedDeclaration
                            when (actualType) {
                                is TupleType -> createTupleFrom(sentence, actualType as TupleType, path, childData.value as List<ChildData>)
                                else -> {
                                    TODO()
                                }
                            }

                        }

                        else -> children[propDecl.owner.property.indexOf(propDecl)].value as AsmValue
                    }
                    setPropertyFromDeclaration(el, propDecl, propValue)
                }
                el
            }
        }
    */
    private fun setPropertyFromDeclaration(el: AsmValueType, declaration: PropertyDeclaration, value: AsmValueType?) {
        // whether it is a reference or not is handled later in Semantic Analysis
        val v = objectGraph.toTypedObject(value, StdLibDefault.AnyType)
        objectGraph.toTypedObject(el, StdLibDefault.AnyType).setProperty(declaration.name.value, v)
    }

}
