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

package net.akehurst.language.asmTransform.processor

import net.akehurst.language.base.api.ReferenceKeyExt.asPossiblyQualifiedName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.key
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asmTransform.api.AsmTransformationRule
import net.akehurst.language.asmTransform.api.ModifyClause
import net.akehurst.language.asmTransform.api.ModifyObjectRule
import net.akehurst.language.expressions.asm.IndexOperationDefault
import net.akehurst.language.expressions.asm.LiteralExpressionDefault
import net.akehurst.language.expressions.asm.NavigationExpressionDefault
import net.akehurst.language.expressions.asm.RootExpressionDefault
import net.akehurst.language.types.api.CollectionType
import net.akehurst.language.asmTransform.api.AsmTransformRuleSet
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.expressions.api.VariableAssignmentStatement
import net.akehurst.language.expressions.api.Expression
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.types.api.PropertyCharacteristic
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.StdLibDefault
import net.akehurst.language.types.builder.typesDomain

class AsmTransformInterpreter(
    val typesDomain: TypesDomain,
    val objectGraph: ObjectGraphAccessorMutator,
) {

    companion object {
        const val SELF = "\$self"
        const val RESULT = "\$result"
        private val CHILD_0 = NavigationExpressionDefault(
            RootExpressionDefault("child"),
            listOf(IndexOperationDefault(listOf(LiteralExpressionDefault(StdLibDefault.Integer.qualifiedTypeName, 0L))))
        )
        val PATH = PropertyName("\$path")
        val ALTERNATIVE = PropertyName("\$alternative")
        val CHILD = PropertyName("child")
        val CHILDREN = PropertyName("children")
        val MATCHED_TEXT = PropertyName("\$matchedText")
        /** DP49: in a rule for an '||' rule, the place of each written alternative: what 'child' is in that alternative, or \$nothing if it has no reading */
        val AMBIGUITY = PropertyName("\$ambiguity")
        val LIST_OF_ANY = StdLibDefault.List.type(listOf(StdLibDefault.AnyType.nullable().asTypeArgument))
        val SLIST_OF_ANY = StdLibDefault.ListSeparated.type(listOf(StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument, StdLibDefault.AnyType.asTypeArgument))
        val CMP_STR_MEM = setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE, PropertyCharacteristic.STORED)
        // a value (path, alternative, leaf text): neither 'cmp' nor 'ref'
        val STR_MEM = setOf(PropertyCharacteristic.READ_WRITE, PropertyCharacteristic.STORED)

        val parseNodeTypesDomain = typesDomain("ParseNodes", true) {
            namespace("parse") {
                data("Node") {
                    subtypes("BranchSeparated","Branch", "BranchAmbiguous", "Leaf")
                    property(PATH.value, StdLibDefault.AnyType)
                    property(ALTERNATIVE.value, StdLibDefault.Integer)
                    property(MATCHED_TEXT.value, StdLibDefault.String)
                }
                data("Leaf") {
                    supertypes("Node")
                    property("value", StdLibDefault.String)
                }
                data("Branch") {
                    supertypes("Node")
                    propertyListTypeOf(CHILDREN.value, StdLibDefault.AnyType.qualifiedTypeName.value, false) //TODO: typeArgument ?
                    propertyListTypeOf(CHILD.value, StdLibDefault.AnyType.qualifiedTypeName.value, false)
                }
                data("BranchAmbiguous") {
                    supertypes("Node")
                    propertyListTypeOf(AMBIGUITY.value, StdLibDefault.AnyType.qualifiedTypeName.value, true)
                }
                data("BranchSeparated") {
                    supertypes("Node")
                    propertyListSeparatedType(CHILDREN.value, false) {
                        ref(StdLibDefault.AnyType.qualifiedTypeName.value)
                        ref(StdLibDefault.AnyType.qualifiedTypeName.value)
                    }
                    propertyListSeparatedType(CHILD.value, false) {
                        ref(StdLibDefault.AnyType.qualifiedTypeName.value)
                        ref(StdLibDefault.AnyType.qualifiedTypeName.value)
                    }
                }
            }
        }
        val parseNodeNamespace = parseNodeTypesDomain.findNamespaceOrNull(QualifiedName("parse"))!!

        val PARSE_NODE_TYPE_LEAF = parseNodeNamespace.findOwnedTypeOrNull(SimpleName("Leaf"))!!

        // TODO: create properer parse Node, Leaf, Branch, etc types
        val PARSE_NODE_TYPE_BRANCH_SIMPLE = parseNodeNamespace.findOwnedTypeOrNull(SimpleName("Branch"))!!.type()
        /*= parseNodeNamespace.createTupleType().let {
            val args = mutableListOf(
                TypeArgumentNamedSimple(PATH, SimpleTypeModelStdLib.String),
                TypeArgumentNamedSimple(ALTERNATIVE, SimpleTypeModelStdLib.Integer),
                TypeArgumentNamedSimple(LEAF, SimpleTypeModelStdLib.String),
                TypeArgumentNamedSimple(CHILDREN, LIST_OF_ANY),
                TypeArgumentNamedSimple(CHILD, LIST_OF_ANY),
            )
            it.typeTuple(args)
        }*/
        /*.also {
            it.appendPropertyStored(PATH, SimpleTypeModelStdLib.String, STR_MEM)
            it.appendPropertyStored(ALTERNATIVE, SimpleTypeModelStdLib.Integer, STR_MEM)
            it.appendPropertyStored(LEAF, SimpleTypeModelStdLib.String, STR_MEM)
            it.appendPropertyStored(CHILDREN, LIST_OF_ANY, CMP_STR_MEM)
            it.appendPropertyStored(CHILD, LIST_OF_ANY, CMP_STR_MEM)
        }*/

        val PARSE_NODE_TYPE_BRANCH_SEPARATED = parseNodeNamespace.findOwnedTypeOrNull(SimpleName("BranchSeparated"))!!.type()
        /*parseNodeNamespace.createTupleType().let {
        val args = mutableListOf(
            TypeArgumentNamedSimple(PATH, SimpleTypeModelStdLib.String),
            TypeArgumentNamedSimple(ALTERNATIVE, SimpleTypeModelStdLib.Integer),
            TypeArgumentNamedSimple(LEAF, SimpleTypeModelStdLib.String),
            TypeArgumentNamedSimple(CHILDREN, SLIST_OF_ANY),
            TypeArgumentNamedSimple(CHILD, SLIST_OF_ANY),
        )
        it.typeTuple(args)
    }*/
        /*.also {
            it.appendPropertyStored(PATH, SimpleTypeModelStdLib.String, STR_MEM)
            it.appendPropertyStored(ALTERNATIVE, SimpleTypeModelStdLib.Integer, STR_MEM)
            it.appendPropertyStored(LEAF, SimpleTypeModelStdLib.String, STR_MEM)
            it.appendPropertyStored(CHILDREN, SLIST_OF_ANY, CMP_STR_MEM)
            it.appendPropertyStored(CHILD, SLIST_OF_ANY, CMP_STR_MEM)
        }*/
    }

    // the issues of evaluating the transformation rules (were a new, always empty holder on each access, so errors were lost)
    val issues get() = exprInterpreter.issues
    val exprInterpreter: ExpressionsInterpreterOverTypedObjectCombined = object : ExpressionsInterpreterOverTypedObjectCombined(objectGraph) {
        // Q4 (David 26 Dec 2026): the asm-transform runs before references are resolved, so an unresolved reference reads as \$nothing with no issue
        override val unresolvedReferenceReadFails: Boolean get() = false
    }

    fun clear() {
        this.issues.clear()
    }

    /**
     * [ruleSet] is the rule set that holds [trRule], its type names are looked up as when the rules were checked (EP49),
     * null to look them up in the types domain
     */
    fun evaluate(evc: EvaluationContext, trRule: AsmTransformationRule, ruleSet: AsmTransformRuleSet? = null): TypedObject {
        exprInterpreter.typeLookup = ruleSet?.let { rs -> { name -> typesDomain.findAsmTransformTypeOrNull(rs, name) } }
        val result = when {
            // `{ u: T -> ... }` names the object of child[0], so the statements are evaluated with it bound
            trRule is ModifyObjectRule && null != trRule.variableName -> {
                val obj = evaluateSelfStatement(evc, CHILD_0)
                modifyObject(evc, obj, trRule.variableName, trRule.modifyStatements)
                obj
            }

            else -> evaluateSelfStatement(evc, trRule.expression)
        }
        // one error per failure (Part IV, Def. Evaluation): the node's value is the error, which fails a parent that reads it, silently
        if (exprInterpreter.lastEvaluationFailed) return objectGraph.any(net.akehurst.language.expressions.processor.EvaluationFailure)
        trRule.modifyClauses.forEach { executeModifyClause(evc, result, it) }
        return result
    }

    /**
     * `modify (target) { u: T -> ... }`: the target is evaluated with `$result` = [result],
     * each object it gives that conforms to 'T' is modified, others and $nothing are skipped
     */
    private fun executeModifyClause(evc: EvaluationContext, result: TypedObject, clause: ModifyClause) {
        val evcR = evc.child(mapOf(RESULT to result))
        val target = evaluateSelfStatement(evcR, clause.target)
        val typeDef = exprInterpreter.typeLookup?.invoke(clause.typeDefinition.key.asPossiblyQualifiedName)
            ?: typesDomain.findFirstDefinitionByPossiblyQualifiedNameOrNull(clause.typeDefinition.key.asPossiblyQualifiedName)
        if (null == typeDef) {
            issues.error(null, AsmTransformIssues.ATR_016_MODIFY_TYPE_NOT_FOUND, "Type not found ${clause.typeDefinition.key.asString(".")}, in '$clause'")
            return
        }
        val t = typeDef.type()
        val modify = { obj: TypedObject ->
            if (objectGraph.isNothing(obj).not() && obj.type.conformsTo(t)) {
                modifyObject(evcR, obj, clause.variableName, clause.modifyStatements)
            }
        }
        when {
            objectGraph.isNothing(target) -> Unit
            target.type.resolvedDefinitionOrNull is CollectionType -> target.forEachIndexed { _, el -> modify(el) }
            else -> modify(target)
        }
    }

    private fun modifyObject(evc: EvaluationContext, obj: TypedObject, variableName: String?, statements: List<VariableAssignmentStatement>) {
        val evcU = variableName?.let { evc.child(mapOf(it to obj)) } ?: evc
        // the object was made by another rule of the run: its run-time type is checked (Part IV L2, P4)
        exprInterpreter.propertyAssignmentBlock(evcU, obj, statements, modifiesExisting = true)
    }

    private  fun evaluateSelfStatement(evc: EvaluationContext, expression: Expression): TypedObject {
        return exprInterpreter.evaluateExpression(evc, expression)
    }

    private  fun executeStatementOn(evc: EvaluationContext, st: VariableAssignmentStatement, asm: AsmStructure) {
        val propertyName = st.variable.name
        val propValue = evaluateExpressionOver(st.rhs, evc)
        val tObj = objectGraph.toTypedObject(asm , StdLibDefault.AnyType)
        val pv = objectGraph.toTypedObject(propValue, StdLibDefault.AnyType)
        tObj.setProperty( propertyName, pv)
        //asm.setProperty(PropertyValueName(st.lhsPropertyName), propValue, asm.property.size)
    }

    private  fun evaluateExpressionOver(expr: Expression, evc: EvaluationContext): Any {
        val res = exprInterpreter.evaluateExpression(evc, expr)
        return res.self
    }

}