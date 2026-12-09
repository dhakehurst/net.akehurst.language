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

import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asmTransform.api.AsmTransformationRule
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
        val PATH = PropertyName("\$path")
        val ALTERNATIVE = PropertyName("\$alternative")
        val CHILD = PropertyName("child")
        val CHILDREN = PropertyName("children")
        val MATCHED_TEXT = PropertyName("\$matchedText")
        val LIST_OF_ANY = StdLibDefault.List.type(listOf(StdLibDefault.AnyType.nullable().asTypeArgument))
        val SLIST_OF_ANY = StdLibDefault.ListSeparated.type(listOf(StdLibDefault.AnyType.asTypeArgument))
        val CMP_STR_MEM = setOf(PropertyCharacteristic.COMPOSITE, PropertyCharacteristic.READ_WRITE, PropertyCharacteristic.STORED)

        val parseNodeTypesDomain = typesDomain("ParseNodes", true) {
            namespace("parse") {
                data("Node") {
                    subtypes("BranchSeparated","Branch", "Leaf")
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

        val PARSE_NODE_TYPE_LEAF = parseNodeNamespace.findOwnedTypeNamed(SimpleName("Leaf"))!!

        // TODO: create properer parse Node, Leaf, Branch, etc types
        val PARSE_NODE_TYPE_BRANCH_SIMPLE = parseNodeNamespace.findOwnedTypeNamed(SimpleName("Branch"))!!.type()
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
            it.appendPropertyStored(PATH, SimpleTypeModelStdLib.String, CMP_STR_MEM)
            it.appendPropertyStored(ALTERNATIVE, SimpleTypeModelStdLib.Integer, CMP_STR_MEM)
            it.appendPropertyStored(LEAF, SimpleTypeModelStdLib.String, CMP_STR_MEM)
            it.appendPropertyStored(CHILDREN, LIST_OF_ANY, CMP_STR_MEM)
            it.appendPropertyStored(CHILD, LIST_OF_ANY, CMP_STR_MEM)
        }*/

        val PARSE_NODE_TYPE_BRANCH_SEPARATED = parseNodeNamespace.findOwnedTypeNamed(SimpleName("BranchSeparated"))!!.type()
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
            it.appendPropertyStored(PATH, SimpleTypeModelStdLib.String, CMP_STR_MEM)
            it.appendPropertyStored(ALTERNATIVE, SimpleTypeModelStdLib.Integer, CMP_STR_MEM)
            it.appendPropertyStored(LEAF, SimpleTypeModelStdLib.String, CMP_STR_MEM)
            it.appendPropertyStored(CHILDREN, SLIST_OF_ANY, CMP_STR_MEM)
            it.appendPropertyStored(CHILD, SLIST_OF_ANY, CMP_STR_MEM)
        }*/
    }

    // the issues of evaluating the transformation rules (were a new, always empty holder on each access, so errors were lost)
    val issues get() = exprInterpreter.issues
    val exprInterpreter = ExpressionsInterpreterOverTypedObjectCombined(objectGraph)

    fun clear() {
        this.issues.clear()
    }

    /**
     * [ruleSet] is the rule set that holds [trRule], its type names are looked up as when the rules were checked (EP49),
     * null to look them up in the types domain
     */
    fun evaluate(evc: EvaluationContext, trRule: AsmTransformationRule, ruleSet: AsmTransformRuleSet? = null): TypedObject {
        exprInterpreter.typeLookup = ruleSet?.let { rs -> { name -> typesDomain.findAsmTransformTypeOrNull(rs, name) } }
        val tObj = evaluateSelfStatement(evc, trRule.expression)
        val asm = tObj
        return asm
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