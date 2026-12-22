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

package net.akehurst.language.types.processor

import net.akehurst.language.completion.builder.completionDomain
import net.akehurst.language.completion.api.AglCompletionDomain
import net.akehurst.language.agl.format.builder.formatDomain
import net.akehurst.language.agl.processor.contextFromLanguageObject
import net.akehurst.language.api.semanticAnalyser.SentenceContext
import net.akehurst.language.api.processor.CompletionProvider
import net.akehurst.language.api.processor.LanguageIdentity
import net.akehurst.language.api.processor.LanguageObjectAbstract
import net.akehurst.language.api.semanticAnalyser.SemanticAnalyser
import net.akehurst.language.api.syntaxAnalyser.SyntaxAnalyser
import net.akehurst.language.asmTransform.builder.asmTransform
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.processor.AglBase
import net.akehurst.language.expressions.processor.AglExpressions
import net.akehurst.language.grammar.api.OverrideKind
import net.akehurst.language.grammar.builder.grammarDomain
import net.akehurst.language.grammar.processor.AglGrammar
import net.akehurst.language.grammar.processor.contextFromGrammar
import net.akehurst.language.reference.builder.crossReferenceDomain
import net.akehurst.language.regex.api.CommonRegexPatterns
import net.akehurst.language.style.builder.styleDomain
import net.akehurst.language.style.processor.AglStyle
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.builder.typesDomain

object AglTypes : LanguageObjectAbstract<TypesDomain, SentenceContext>() {
    const val NAMESPACE_NAME = AglBase.NAMESPACE_NAME
    const val NAME = "Types"
    const val goalRuleName = "unit"

    /**
     * A semantic analysis option (`option(OPTIONS_KEY_ALLOW_GENERATED_NAMES, true)`), default false.
     * Names that contain '$' (e.g. `$value`, `$list`, `Rule$1`) are generated, e.g. by the default transform created from a grammar;
     * a user can't define such a name, it is an error unless this option is true.
     * Set it to parse back the text that `TypesDomain.asString()` gives for generated types (TD-Q4).
     */
    const val OPTIONS_KEY_ALLOW_GENERATED_NAMES = "${NAMESPACE_NAME}.${NAME}.allow.generated.names"

    override val identity = LanguageIdentity("${NAMESPACE_NAME}.${NAME}")

    override val extends by lazy { listOf(AglBase) }

    override val grammarString = """
        namespace $NAMESPACE_NAME
          grammar $NAME : Base {
            override namespace = 'namespace' possiblyQualifiedName option* import* definition* association* ;
            override possiblyQualifiedName = [name / '.']+ ;
            override definition
              = singletonDefinition
              | primitiveDefinition
              | enumDefinition
              | valueDefinition
              | collectionDefinition
              | dataDefinition
              | interfaceDefinition
              | unionDefinition
              ;
            singletonDefinition = 'singleton' name ;
            primitiveDefinition = 'primitive' name ;
            enumDefinition = 'enum' name enumLiterals? ;
            enumLiterals = '{' [IDENTIFIER / ',']+ '}' ;
            valueDefinition = 'value' name supertypes? '(' constructorParameter ')' ;
            collectionDefinition = 'collection' name typeParameterList supertypes? interfaceBody? ;
            dataDefinition =
              'data' name typeParameterList? supertypes? '{'
                constructor*
                property*
                method*
              '}'
            ;
            interfaceDefinition = 'interface' name typeParameterList? supertypes? interfaceBody? ;
            interfaceBody = '{' property* method* '}' ;
            // TODO #71: type parameters on unions, e.g. 'union Name<T> { A<T> | B }'
            unionDefinition = 'union' name '{' alternatives '}' ;
            alternatives = [typeReference / '|']+ ;
            typeParameterList = '<' [IDENTIFIER / ',']+ '>' ;
            supertypes = ':' [typeReference / ',']+ ;
            constructor = 'constructor' '(' [constructorParameter / ',']* ')' ;
            // a default value is used when an object is created (e.g. by an expression or an m2m template) without that argument
            constructorParameter = characteristics name ':' typeReference defaultValue? ;
            defaultValue = '=' expression ;
            expression = Expressions::expression ;
            property = characteristics name ':' typeReference ;
            // a method declaration, its implementation is given by the (Kotlin) mapping of the type
            method = 'fun' name '(' [methodParameter / ',']* ')' ':' typeReference ;
            methodParameter = name ':' typeReference ;
            typeReference = possiblyQualifiedName typeArgumentList? '?'?;
            typeArgumentList = '<' [ typeArgument / ',']* '>' ;
            typeArgument = typeArgumentName? typeReference ;
            // a named type argument is a tuple field, which says whether it owns or refers to the objects it holds
            typeArgumentName = cmp_ref? name ':' ;
            characteristics = cmp_ref? val_var? str_drv? 'idn'? ;
            cmp_ref = 'cmp' | 'ref' ;
            val_var = 'val' | 'var' ;
            str_drv = 'str' | 'drv' ;
            // only binary associations, n-ary associations are not yet possible
            association = 'association' '{' associationEnd associationEnd '}' ;
            associationEnd = 'end' 'owned'? characteristics name ':' typeReference ;
            // a generated name, e.g. from a grammar's default transform: a property '${'$'}value' or a type 'Rule${'$'}1'
            // only allowed with option OPTIONS_KEY_ALLOW_GENERATED_NAMES
            name = IDENTIFIER | GENERATED_NAME ;
            leaf GENERATED_NAME = "\${'$'}[a-zA-Z_][a-zA-Z_0-9]*|[a-zA-Z_][a-zA-Z_0-9]*\${'$'}[0-9]+" ;
          }
      """.trimIndent()

    override val typesString: String = """
        namespace net.akehurst.language.types.api
          import std
          import net.akehurst.language.base.api
          enum PropertyCharacteristic { REFERENCE, COMPOSITE, READ_ONLY, READ_WRITE, STORED, DERIVED, PRIMITIVE, CONSTRUCTOR, IDENTITY }
          interface CollectionType : StructuredType {
            
          }
          interface ConstructorDefinition {
            cmp var str parameters:List<ParameterDeclaration>
          }
          interface DataType : StructuredType {
            cmp var str constructors:List<ConstructorDefinition>
          }
          interface EnumType : TypeDefinition {
            
          }
          interface InterfaceType : StructuredType {
            
          }
          interface MethodDefinition {
            cmp var str parameters:List<ParameterDeclaration>
          }
          interface MethodDefinitionDerived : MethodDefinition {
            
          }
          interface MethodDefinitionPrimitive : MethodDefinition {
            
          }
          interface MethodDefinitionResolved : MethodDefinition {
            
          }
          interface ParameterDeclaration {
            cmp val str typeInstance:TypeInstance
          }
          interface PrimitiveType : TypeDefinition {
            
          }
          interface PropertyDeclaration {
            cmp val str typeInstance:TypeInstance
          }
          interface PropertyDeclarationResolved : PropertyDeclaration {
            
          }
          interface SingletonType : TypeDefinition {
            
          }
          interface SpecialType : TypeDefinition {
            
          }
          interface StructuredType : TypeDefinition {
            
          }
          interface TupleType : TypeDefinition {
            
          }
          interface TupleTypeInstance : TypeInstance {
            cmp var str typeArguments:List<TypeArgumentNamed>
          }
          interface TypeArgument {
            
          }
          interface TypeArgumentNamed : TypeArgument {
            
          }
          interface TypeDefinition : Definition<TypeDefinition> {
            
          }
          interface TypeInstance {
            cmp var str typeArguments:List<TypeArgument>
          }
          interface TypeParameter {
            
          }
          interface TypesDomain : Domain<TypesNamespace, TypeDefinition> {
            
          }
          interface TypesNamespace : Namespace<TypeDefinition> {
            
          }
          interface UnionType : TypeDefinition {
            
          }
          interface ValueType : StructuredType {
            cmp var str constructors:List<ConstructorDefinition>
          }
          value MethodName : PublicValueType ( val str value:String )
          value PropertyName : PublicValueType ( val str value:String )
          value TmParameterName : PublicValueType ( val str value:String )
        namespace net.akehurst.language.types.asm
          import net.akehurst.language.types.api
          import net.akehurst.language.base.api
          import std
          import net.akehurst.language.base.asm
          data CollectionTypeSimple : CollectionType, StructuredTypeSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data ConstructorDefinitionSimple : ConstructorDefinition {
            constructor(owner: TypeDefinition, parameters: List<ParameterDeclaration>)
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
          }
          data DataTypeSimple : DataType, StructuredTypeSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            cmp var str constructors: List<ConstructorDefinition>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
            ref var str subtypes: List<TypeInstance>
          }
          data EnumTypeSimple : EnumType, TypeDefinitionSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName, literals: List<String>)
            var str literals: List<String>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data InterfaceTypeSimple : InterfaceType, StructuredTypeSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
            ref var str subtypes: List<TypeInstance>
          }
          data MethodDefinitionAbstract : MethodDefinition {
            constructor()
          }
          data MethodDefinitionDerivedSimple : MethodDefinitionAbstract, MethodDefinitionDerived {
            constructor(owner: TypeDefinition, name: MethodName, parameters: List<ParameterDeclaration>, returnType: TypeInstance, description: String, body: String)
            val str body: String
            val str description: String
            val str name: MethodName
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
            ref val str returnType: TypeInstance
          }
          data MethodDefinitionPrimitiveSimple : MethodDefinitionAbstract, MethodDefinitionPrimitive {
            constructor(owner: TypeDefinition, name: MethodName, parameters: List<ParameterDeclaration>, returnType: TypeInstance, description: String)
            val str description: String
            val str name: MethodName
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
            ref val str returnType: TypeInstance
          }
          data MethodDefinitionResolvedSimple : MethodDefinitionAbstract, MethodDefinitionResolved {
            constructor(original: MethodDefinition, owner: TypeDefinition, name: MethodName, parameters: List<ParameterDeclaration>, returnType: TypeInstance, description: String)
            val str description: String
            val str name: MethodName
            ref val str original: MethodDefinition
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
            ref val str returnType: TypeInstance
          }
          data ParameterDefinitionSimple : ParameterDeclaration {
            constructor(name: TmParameterName, typeInstance: TypeInstance, defaultValue: String, property: PropertyDeclaration)
            val str defaultValue: String
            val str name: TmParameterName
            ref val str property: PropertyDeclaration?
            cmp val str typeInstance: TypeInstance
          }
          data PrimitiveTypeSimple : PrimitiveType, TypeDefinitionSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data PropertyDeclarationAbstract : PropertyDeclaration {
            constructor()
            var str metaInfo: Map<String, String>
          }
          data PropertyDeclarationDerived : PropertyDeclarationAbstract {
            constructor(owner: TypeDefinition, name: PropertyName, typeInstance: TypeInstance, description: String, expression: String)
            val str description: String
            val str expression: String
            val str name: PropertyName
            ref val str owner: TypeDefinition
            cmp val str typeInstance: TypeInstance
          }
          data PropertyDeclarationPrimitive : PropertyDeclarationAbstract {
            constructor(owner: TypeDefinition, name: PropertyName, typeInstance: TypeInstance, description: String)
            val str description: String
            val str name: PropertyName
            ref val str owner: TypeDefinition
            cmp val str typeInstance: TypeInstance
          }
          data PropertyDeclarationResolvedSimple : PropertyDeclarationAbstract, PropertyDeclarationResolved {
            constructor(original: PropertyDeclaration, owner: TypeDefinition, name: PropertyName, typeInstance: TypeInstance, characteristics: Set<PropertyCharacteristic>, description: String)
            var str characteristics: Set<PropertyCharacteristic>
            val str description: String
            val str name: PropertyName
            ref val str original: PropertyDeclaration
            ref val str owner: TypeDefinition
            cmp val str typeInstance: TypeInstance
          }
          data PropertyDeclarationStored : PropertyDeclarationAbstract {
            constructor(owner: StructuredType, name: PropertyName, typeInstance: TypeInstance, characteristics: Set<PropertyCharacteristic>)
            var str characteristics: Set<PropertyCharacteristic>
            val str description: String
            val str name: PropertyName
            ref val str owner: StructuredType
            cmp val str typeInstance: TypeInstance
          }
          data SingletonTypeSimple : SingletonType, TypeDefinitionSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data SpecialTypeSimple : SpecialType, TypeDefinitionSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data StructuredTypeSimpleAbstract : StructuredType, TypeDefinitionSimpleAbstract {
            constructor()
          }
          data TupleTypeInstanceSimple : TupleTypeInstance, TypeInstanceAbstract {
            constructor(namespace: TypesNamespace, typeArguments: List<TypeArgumentNamed>, isNullable: Boolean)
            val str isNullable: Boolean
            ref val str namespace: TypesNamespace
            ref val str resolvedDefinition: TypeDefinition
            cmp var str typeArguments: List<TypeArgumentNamed>
          }
          data TupleTypeSimple : TupleType, TypeDefinitionSimpleAbstract {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
            var str typeParameters: List<TypeParameterMultiple>
          }
          data TypeArgumentNamedSimple : TypeArgumentNamed {
            constructor(name: PropertyName, type: TypeInstance)
            val str name: PropertyName
            ref val str type: TypeInstance
          }
          data TypeArgumentSimple : TypeArgument {
            constructor(type: TypeInstance)
            ref val str type: TypeInstance
          }
          data TypeDefinitionSimpleAbstract : TypeDefinition {
            constructor(options: OptionHolder)
            var str metaInfo: Map<String, String>
            ref var str method: List<MethodDefinition>
            cmp val str options: OptionHolder
            cmp var str property: List<PropertyDeclaration>
            ref var str subtypes: List<TypeInstance>
            cmp var str supertypes: List<TypeInstance>
            cmp var str typeParameters: List<TypeParameter>
          }
          data TypeInstanceAbstract : TypeInstance {
            constructor()
          }
          data TypeInstanceSimple : TypeInstanceAbstract {
            constructor(contextQualifiedTypeName: QualifiedName, namespace: TypesNamespace, qualifiedOrImportedTypeName: PossiblyQualifiedName, typeArguments: List<TypeArgument>, isNullable: Boolean)
            val str contextQualifiedTypeName: QualifiedName
            val str isNullable: Boolean
            ref val str namespace: TypesNamespace
            cmp val str qualifiedOrImportedTypeName: PossiblyQualifiedName
            cmp var str typeArguments: List<TypeArgument>
          }
          data TypeParameterReference : TypeInstance, TypeInstanceAbstract {
            constructor(context: TypeDefinition, typeParameterName: SimpleName, isNullable: Boolean)
            ref val str context: TypeDefinition
            val str isNullable: Boolean
            ref val str resolvedDefinitionOrNull: TypeDefinition
            cmp var str typeArguments: List<TypeArgument>
            val str typeParameterName: SimpleName
          }
          data TypeParameterSimple : TypeParameter {
            constructor(name: SimpleName)
            val str name: SimpleName
          }
          data TypesDomainSimple : TypesDomainSimpleAbstract {
            constructor(name: SimpleName, options: OptionHolder)
            val str name: SimpleName
            cmp val str options: OptionHolder
          }
          data TypesDomainSimpleAbstract : TypesDomain {
            constructor()
            cmp var str namespace: List<TypesNamespace>
          }
          data TypesNamespaceAbstract : NamespaceAbstract<TypeDefinition>, TypesNamespace {
            constructor(options: OptionHolder, import: List<Import>)
            var str import: List<Import>
            cmp var str ownedTupleTypes: List<TupleType>
            cmp var str ownedUnnamedSupertypeType: List<UnionType>
          }
          data TypesNamespaceSimple : TypesNamespaceAbstract {
            constructor(qualifiedName: QualifiedName, options: OptionHolder, import: List<Import>)
            val str qualifiedName: QualifiedName
          }
          data UnionTypeSimple : TypeDefinitionSimpleAbstract, UnionType {
            constructor(namespace: TypesNamespace, name: SimpleName)
            cmp var str alternatives: List<TypeInstance>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data ValueTypeSimple : StructuredTypeSimpleAbstract, ValueType {
            constructor(namespace: TypesNamespace, name: SimpleName)
            cmp var str constructors: List<ConstructorDefinition>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          singleton StdLibDefault
          singleton TypeParameterMultiple
        namespace net.akehurst.language.grammarTypemodel.api
          import net.akehurst.language.types.api
          import std
          import net.akehurst.language.grammar.api
          interface GrammarTypesNamespace : TypesNamespace {
            cmp var str allRuleNameToType:Map<GrammarRuleName, TypeInstance>
          }
        namespace net.akehurst.language.grammarTypemodel.asm
          import net.akehurst.language.base.api
          import std
          import net.akehurst.language.types.asm
          import net.akehurst.language.grammarTypemodel.api
          import net.akehurst.language.grammar.api
          import net.akehurst.language.types.api
          data GrammarTypesNamespaceAbstract : GrammarTypesNamespace, TypesNamespaceAbstract {
            constructor(options: OptionHolder, import: List<Import>)
            cmp var str allRuleNameToType: Map<GrammarRuleName, TypeInstance>
          }
          data GrammarTypesNamespaceSimple : GrammarTypesNamespaceAbstract {
            constructor(qualifiedName: QualifiedName, options: OptionHolder, import: List<Import>)
            val str qualifiedName: QualifiedName
          }
    """.trimIndent()

    // TODO: This is only used when generating the typesModel I think, do we need it here ? but not sure where else to put it!
    override val kompositeString = """
        namespace net.akehurst.language.types.api
            interface TypeInstance {
                cmp typeArguments
            }
            interface TypeDefinition {
                cmp supertypes
                cmp typeParameters
            }
            interface ValueType {
                cmp constructors
            }
            interface DataType {
                cmp constructors
            }
            interface UnionType {
                cmp alternatives
            }
            interface PropertyDeclaration {
                cmp typeInstance
            }
            interface ConstructorDefinition {
                cmp parameters
            }
            interface MethodDefinition {
                cmp parameters
            }
            interface ParameterDeclaration {
                cmp typeInstance
            }

        namespace net.akehurst.language.types.asm
            class TypesNamespaceAbstract {
                cmp ownedUnnamedSupertypeType
                cmp ownedTupleTypes
            }
            class TypeDefinitionSimpleAbstract {
                cmp property
            }
            class TypeInstanceSimple {
                // must be explicitly cmp because it is declared an interface
                cmp qualifiedOrImportedTypeName
            }
        
        namespace net.akehurst.language.grammarTypemodel.api
            interface GrammarTypesNamespace {
                cmp allRuleNameToType
            }
    """.trimIndent()

    override val asmTransformString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val crossReferenceString = """
        namespace ${NAMESPACE_NAME}
            // TODO
    """.trimIndent()

    override val styleString: String = """
        namespace ${NAMESPACE_NAME}
            styles ${NAME} : ${AglBase.NAME} {
          }
      """

    override val formatString: String = """
        namespace ${NAMESPACE_NAME}
          // TODO
    """.trimIndent()

    override val completionString: String = """
        namespace $NAMESPACE_NAME
          // TODO
    """.trimIndent()

    override val grammarDomain by lazy {
        grammarDomain(NAME) {
            namespace(NAMESPACE_NAME) {
                grammar(NAME) {
                    extendsGrammar(AglBase.defaultTargetGrammar.selfReference)
                    concatenation("namespace", overrideKind = OverrideKind.REPLACE) {
                        lit("namespace"); ref("possiblyQualifiedName"); lst(0, -1) { ref("option") }; lst(0, -1) { ref("import") }; lst(0, -1) { ref("definition") }; lst(0, -1) { ref("association") }
                    }
                    separatedList("possiblyQualifiedName", 1, -1, overrideKind = OverrideKind.REPLACE) { ref("name"); lit(".") }
                    choice("definition", overrideKind = OverrideKind.REPLACE) {
                        ref("singletonDefinition")
                        ref("primitiveDefinition")
                        ref("enumDefinition")
                        ref("valueDefinition")
                        ref("collectionDefinition")
                        ref("dataDefinition")
                        ref("interfaceDefinition")
                        ref("unionDefinition")
                    }
                    concatenation("singletonDefinition") { lit("singleton"); ref("name") }
                    concatenation("primitiveDefinition") { lit("primitive"); ref("name") }
                    concatenation("enumDefinition") { lit("enum"); ref("name"); opt { ref("enumLiterals") } }
                    concatenation("enumLiterals") { lit("{"); spLst(1, -1) { ref("IDENTIFIER"); lit(",") }; lit("}") }
                    concatenation("valueDefinition") { lit("value"); ref("name"); opt { ref("supertypes") }; lit("("); ref("constructorParameter"); lit(")") }
                    concatenation("collectionDefinition") { lit("collection"); ref("name"); ref("typeParameterList"); opt { ref("supertypes") }; opt { ref("interfaceBody") } }
                    concatenation("dataDefinition") {
                        lit("data"); ref("name"); opt { ref("typeParameterList") }; opt { ref("supertypes") }; lit("{");
                        lst(0, -1) { ref("constructor") };
                        lst(0, -1) { ref("property") };
                        lst(0, -1) { ref("method") };
                        lit("}")
                    }
                    concatenation("interfaceDefinition") { lit("interface"); ref("name"); opt { ref("typeParameterList") }; opt { ref("supertypes") }; opt { ref("interfaceBody") } }
                    concatenation("interfaceBody") { lit("{"); lst(0, -1) { ref("property") }; lst(0, -1) { ref("method") }; lit("}") }
                    concatenation("unionDefinition") { lit("union"); ref("name"); lit("{"); ref("alternatives"); lit("}") }
                    separatedList("alternatives", 1, -1) { ref("typeReference"); lit("|") }
                    concatenation("typeParameterList") { lit("<"); spLst(1, -1) { ref("IDENTIFIER"); lit(",") }; lit(">"); }
                    concatenation("supertypes") { lit(":"); spLst(1, -1) { ref("typeReference"); lit(",") } }
                    concatenation("constructor") { lit("constructor"); lit("("); spLst(0, -1) { ref("constructorParameter"); lit(",") }; lit(")") }
                    concatenation("constructorParameter") { ref("characteristics"); ref("name"); lit(":"); ref("typeReference"); opt { ref("defaultValue") } }
                    concatenation("defaultValue") { lit("="); ref("expression") }
                    concatenation("expression") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "expression") }
                    concatenation("property") { ref("characteristics"); ref("name"); lit(":"); ref("typeReference") }
                    concatenation("method") { lit("fun"); ref("name"); lit("("); spLst(0, -1) { ref("methodParameter"); lit(",") }; lit(")"); lit(":"); ref("typeReference") }
                    concatenation("methodParameter") { ref("name"); lit(":"); ref("typeReference") }
                    concatenation("typeReference") { ref("possiblyQualifiedName"); opt { ref("typeArgumentList") }; opt { lit("?") } }
                    concatenation("typeArgumentList") { lit("<"); spLst(0, -1) { ref("typeArgument"); lit(",") }; lit(">") }
                    concatenation("typeArgument") { opt { ref("typeArgumentName") }; ref("typeReference") }
                    concatenation("typeArgumentName") { opt { ref("cmp_ref") }; ref("name"); lit(":") }
                    concatenation("characteristics") { opt { ref("cmp_ref") }; opt { ref("val_var") }; opt { ref("str_drv") }; opt { lit("idn") } }
                    choice("cmp_ref") {
                        lit("cmp")
                        lit("ref")
                    }
                    choice("val_var") {
                        lit("val")
                        lit("var")
                    }
                    choice("str_drv") {
                        lit("str")
                        lit("drv")
                    }
                    concatenation("association") { lit("association"); lit("{"); ref("associationEnd"); ref("associationEnd"); lit("}") }
                    concatenation("associationEnd") { lit("end"); opt { lit("owned") }; ref("characteristics"); ref("name"); lit(":"); ref("typeReference") }
                    choice("name") {
                        ref("IDENTIFIER")
                        ref("GENERATED_NAME")
                    }
                    concatenation("GENERATED_NAME", isLeaf = true) { pat("\\\$[a-zA-Z_][a-zA-Z_0-9]*|[a-zA-Z_][a-zA-Z_0-9]*\\\$[0-9]+") }
                }
            }
        }
    }

    override val typesDomain by lazy {
        typesDomain(NAME, true, AglGrammar.typesDomain.namespace) {
            namespace("net.akehurst.language.types.api", listOf("std", "net.akehurst.language.base.api")) {
                enum("PropertyCharacteristic", listOf("REFERENCE", "COMPOSITE", "READ_ONLY", "READ_WRITE", "STORED", "DERIVED", "PRIMITIVE", "CONSTRUCTOR", "IDENTITY"))
                value("PropertyName") {
                    supertype("PublicValueType")
                    constructor_ { parameter(setOf(VAL), "value", "String", false) }
                }
                value("TmParameterName") {
                    supertype("PublicValueType")
                    constructor_ { parameter(setOf(VAL), "value", "String", false) }
                }
                value("MethodName") {
                    supertype("PublicValueType")
                    constructor_ { parameter(setOf(VAL), "value", "String", false) }
                }
                interface_("ValueType") {
                    supertype("StructuredType")
                    propertyOf(setOf(VAR, CMP, STR), "constructors", "List", false) {
                        typeArgument("ConstructorDefinition")
                    }
                }
                interface_("UnionType") {
                    supertype("TypeDefinition")
                }
                interface_("TypeParameter") {

                }
                interface_("TypesNamespace") {
                    supertype("Namespace") { ref("TypeDefinition") }
                }
                interface_("TypesDomain") {
                    supertype("Domain") { ref("TypesNamespace"); ref("TypeDefinition") }
                }
                interface_("TypeInstance") {

                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgument")
                    }
                }
                interface_("TypeDefinition") {
                    supertype("Definition") { ref("TypeDefinition") }
                }
                interface_("TypeArgumentNamed") {
                    supertype("TypeArgument")
                }
                interface_("TypeArgument") {

                }
                interface_("TupleTypeInstance") {
                    supertype("TypeInstance")
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgumentNamed")
                    }
                }
                interface_("TupleType") {
                    supertype("TypeDefinition")
                }
                interface_("StructuredType") {
                    supertype("TypeDefinition")
                }
                interface_("SpecialType") {
                    supertype("TypeDefinition")
                }
                interface_("SingletonType") {
                    supertype("TypeDefinition")
                }
                interface_("PropertyDeclarationResolved") {
                    supertype("PropertyDeclaration")
                }
                interface_("PropertyDeclaration") {

                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                interface_("PrimitiveType") {
                    supertype("TypeDefinition")
                }
                interface_("ParameterDeclaration") {

                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                interface_("MethodDefinitionResolved") {
                    supertype("MethodDefinition")
                }
                interface_("MethodDefinitionPrimitive") {
                    supertype("MethodDefinition")
                }
                interface_("MethodDefinitionDerived") {
                    supertype("MethodDefinition")
                }
                interface_("MethodDefinition") {

                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                }
                interface_("InterfaceType") {
                    supertype("StructuredType")
                }
                interface_("EnumType") {
                    supertype("TypeDefinition")
                }
                interface_("DataType") {
                    supertype("StructuredType")
                    propertyOf(setOf(VAR, CMP, STR), "constructors", "List", false) {
                        typeArgument("ConstructorDefinition")
                    }
                }
                interface_("ConstructorDefinition") {

                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                }
                interface_("CollectionType") {
                    supertype("StructuredType")
                }
            }
            namespace("net.akehurst.language.types.asm", listOf("net.akehurst.language.types.api", "net.akehurst.language.base.api", "std", "net.akehurst.language.base.asm")) {
                singleton("TypeParameterMultiple")
                singleton("StdLibDefault")
                data("ValueTypeSimple") {
                    supertype("StructuredTypeSimpleAbstract")
                    supertype("ValueType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "constructors", "List", false) {
                        typeArgument("ConstructorDefinition")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("UnionTypeSimple") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("UnionType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "alternatives", "List", false) {
                        typeArgument("TypeInstance")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("TypeParameterSimple") {
                    supertype("TypeParameter")
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                }
                data("TypeParameterReference") {
                    supertype("TypeInstanceAbstract")
                    supertype("TypeInstance")
                    constructor_ {
                        parameter(setOf(), "context", "TypeDefinition")
                        parameter(setOf(), "typeParameterName", "SimpleName")
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, REF, STR), "context", "TypeDefinition", false)
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "resolvedDefinitionOrNull", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgument")
                    }
                    propertyOf(setOf(VAL, STR), "typeParameterName", "SimpleName", false)
                }
                data("TypesNamespaceSimple") {
                    supertype("TypesNamespaceAbstract")
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                }
                data("TypesNamespaceAbstract") {
                    supertype("TypesNamespace")
                    supertype("NamespaceAbstract") { ref("net.akehurst.language.types.api.TypeDefinition") }
                    constructor_ {
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAR, STR), "import", "List", false) {
                        typeArgument("Import")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "ownedTupleTypes", "List", false) {
                        typeArgument("TupleType")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "ownedUnnamedSupertypeType", "List", false) {
                        typeArgument("UnionType")
                    }
                }
                data("TypesDomainSimpleAbstract") {
                    supertype("TypesDomain")
                    constructor_ {}
                    propertyOf(setOf(VAR, CMP, STR), "namespace", "List", false) {
                        typeArgument("TypesNamespace")
                    }
                }
                data("TypesDomainSimple") {
                    supertype("TypesDomainSimpleAbstract")
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                data("TypeInstanceSimple") {
                    supertype("TypeInstanceAbstract")
                    constructor_ {
                        parameter(setOf(), "contextQualifiedTypeName", "QualifiedName")
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "qualifiedOrImportedTypeName", "PossiblyQualifiedName")
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeArgument") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "contextQualifiedTypeName", "QualifiedName", false)
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAL, CMP, STR), "qualifiedOrImportedTypeName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgument")
                    }
                }
                data("TypeInstanceAbstract") {
                    supertype("TypeInstance")
                    constructor_ {}
                }
                data("TypeDefinitionSimpleAbstract") {
                    supertype("TypeDefinition")
                    constructor_ {
                        parameter(setOf(), "options", "OptionHolder")
                    }
                    propertyOf(setOf(VAR, STR), "metaInfo", "Map", false) {
                        typeArgument("String")
                        typeArgument("String")
                    }
                    propertyOf(setOf(VAR, REF, STR), "method", "List", false) {
                        typeArgument("MethodDefinition")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                    propertyOf(setOf(VAR, CMP, STR), "property", "List", false) {
                        typeArgument("PropertyDeclaration")
                    }
                    propertyOf(setOf(VAR, REF, STR), "subtypes", "List", false) {
                        typeArgument("TypeInstance")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "supertypes", "List", false) {
                        typeArgument("TypeInstance")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "typeParameters", "List", false) {
                        typeArgument("TypeParameter")
                    }
                }
                data("TypeArgumentSimple") {
                    supertype("TypeArgument")
                    constructor_ {
                        parameter(setOf(), "type", "TypeInstance")
                    }
                    propertyOf(setOf(VAL, REF, STR), "type", "TypeInstance", false)
                }
                data("TypeArgumentNamedSimple") {
                    supertype("TypeArgumentNamed")
                    constructor_ {
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "type", "TypeInstance")
                    }
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, REF, STR), "type", "TypeInstance", false)
                }
                data("TupleTypeSimple") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("TupleType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAR, STR), "typeParameters", "List", false) {
                        typeArgument("TypeParameterMultiple")
                    }
                }
                data("TupleTypeInstanceSimple") {
                    supertype("TypeInstanceAbstract")
                    supertype("TupleTypeInstance")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeArgumentNamed") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAL, REF, STR), "resolvedDefinition", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgumentNamed")
                    }
                }
                data("StructuredTypeSimpleAbstract") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("StructuredType")
                    constructor_ {}
                }
                data("SpecialTypeSimple") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("SpecialType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("SingletonTypeSimple") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("SingletonType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("PropertyDeclarationStored") {
                    supertype("PropertyDeclarationAbstract")
                    constructor_ {
                        parameter(setOf(), "owner", "StructuredType")
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "characteristics", "Set") { typeArgument("PropertyCharacteristic") }
                    }
                    propertyOf(setOf(VAR, STR), "characteristics", "Set", false) {
                        typeArgument("PropertyCharacteristic")
                    }
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "StructuredType", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                data("PropertyDeclarationResolvedSimple") {
                    supertype("PropertyDeclarationAbstract")
                    supertype("PropertyDeclarationResolved")
                    constructor_ {
                        parameter(setOf(), "original", "PropertyDeclaration")
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "characteristics", "Set") { typeArgument("PropertyCharacteristic") }
                        parameter(setOf(), "description", "String")
                    }
                    propertyOf(setOf(VAR, STR), "characteristics", "Set", false) {
                        typeArgument("PropertyCharacteristic")
                    }
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, REF, STR), "original", "PropertyDeclaration", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                data("PropertyDeclarationPrimitive") {
                    supertype("PropertyDeclarationAbstract")
                    constructor_ {
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "description", "String")
                    }
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                data("PropertyDeclarationDerived") {
                    supertype("PropertyDeclarationAbstract")
                    constructor_ {
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "description", "String")
                        parameter(setOf(), "expression", "String")
                    }
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "expression", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                data("PropertyDeclarationAbstract") {
                    supertype("PropertyDeclaration")
                    constructor_ {}
                    propertyOf(setOf(VAR, STR), "metaInfo", "Map", false) {
                        typeArgument("String")
                        typeArgument("String")
                    }
                }
                data("PrimitiveTypeSimple") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("PrimitiveType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("ParameterDefinitionSimple") {
                    supertype("ParameterDeclaration")
                    constructor_ {
                        parameter(setOf(), "name", "TmParameterName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "defaultValue", "String")
                        parameter(setOf(), "property", "PropertyDeclaration")
                    }
                    propertyOf(setOf(VAL, STR), "defaultValue", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "TmParameterName", false)
                    propertyOf(setOf(VAL, REF, STR), "property", "PropertyDeclaration", true)
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                data("MethodDefinitionResolvedSimple") {
                    supertype("MethodDefinitionAbstract")
                    supertype("MethodDefinitionResolved")
                    constructor_ {
                        parameter(setOf(), "original", "MethodDefinition")
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "name", "MethodName")
                        parameter(setOf(), "parameters", "List") { typeArgument("ParameterDeclaration") }
                        parameter(setOf(), "returnType", "TypeInstance")
                        parameter(setOf(), "description", "String")
                    }
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "MethodName", false)
                    propertyOf(setOf(VAL, REF, STR), "original", "MethodDefinition", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                    propertyOf(setOf(VAL, REF, STR), "returnType", "TypeInstance", false)
                }
                data("MethodDefinitionPrimitiveSimple") {
                    supertype("MethodDefinitionAbstract")
                    supertype("MethodDefinitionPrimitive")
                    constructor_ {
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "name", "MethodName")
                        parameter(setOf(), "parameters", "List") { typeArgument("ParameterDeclaration") }
                        parameter(setOf(), "returnType", "TypeInstance")
                        parameter(setOf(), "description", "String")
                    }
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "MethodName", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                    propertyOf(setOf(VAL, REF, STR), "returnType", "TypeInstance", false)
                }
                data("MethodDefinitionDerivedSimple") {
                    supertype("MethodDefinitionAbstract")
                    supertype("MethodDefinitionDerived")
                    constructor_ {
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "name", "MethodName")
                        parameter(setOf(), "parameters", "List") { typeArgument("ParameterDeclaration") }
                        parameter(setOf(), "returnType", "TypeInstance")
                        parameter(setOf(), "description", "String")
                        parameter(setOf(), "body", "String")
                    }
                    propertyOf(setOf(VAL, STR), "body", "String", false)
                    propertyOf(setOf(VAL, STR), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "MethodName", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                    propertyOf(setOf(VAL, REF, STR), "returnType", "TypeInstance", false)
                }
                data("MethodDefinitionAbstract") {
                    supertype("MethodDefinition")
                    constructor_ {}
                }
                data("InterfaceTypeSimple") {
                    supertype("StructuredTypeSimpleAbstract")
                    supertype("InterfaceType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAR, REF, STR), "subtypes", "List", false) {
                        typeArgument("TypeInstance")
                    }
                }
                data("EnumTypeSimple") {
                    supertype("TypeDefinitionSimpleAbstract")
                    supertype("EnumType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "literals", "List") { typeArgument("String") }
                    }
                    propertyOf(setOf(VAR, STR), "literals", "List", false) {
                        typeArgument("String")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("DataTypeSimple") {
                    supertype("StructuredTypeSimpleAbstract")
                    supertype("DataType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "constructors", "List", false) {
                        typeArgument("ConstructorDefinition")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAR, REF, STR), "subtypes", "List", false) {
                        typeArgument("TypeInstance")
                    }
                }
                data("ConstructorDefinitionSimple") {
                    supertype("ConstructorDefinition")
                    constructor_ {
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "parameters", "List") { typeArgument("ParameterDeclaration") }
                    }
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                }
                data("CollectionTypeSimple") {
                    supertype("StructuredTypeSimpleAbstract")
                    supertype("CollectionType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
            }
            namespace("net.akehurst.language.grammarTypemodel.api", listOf("net.akehurst.language.types.api", "std", "net.akehurst.language.grammar.api")) {
                interface_("GrammarTypesNamespace") {
                    supertype("TypesNamespace")
                    propertyOf(setOf(VAR, CMP, STR), "allRuleNameToType", "Map", false) {
                        typeArgument("GrammarRuleName")
                        typeArgument("TypeInstance")
                    }
                }
            }
            namespace(
                "net.akehurst.language.grammarTypemodel.asm",
                listOf(
                    "net.akehurst.language.base.api",
                    "std",
                    "net.akehurst.language.types.asm",
                    "net.akehurst.language.grammarTypemodel.api",
                    "net.akehurst.language.grammar.api",
                    "net.akehurst.language.types.api"
                )
            ) {
                data("GrammarTypesNamespaceSimple") {
                    supertype("GrammarTypesNamespaceAbstract")
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                }
                data("GrammarTypesNamespaceAbstract") {
                    supertype("TypesNamespaceAbstract")
                    supertype("GrammarTypesNamespace")
                    constructor_ {
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAR, CMP, STR), "allRuleNameToType", "Map", false) {
                        typeArgument("GrammarRuleName")
                        typeArgument("TypeInstance")
                    }
                }
            }
        }
    }

    override val asmTransformDomain by lazy {
        asmTransform(
            name = NAME,
            typesDomain = typesDomain,
            createTypes = false
        ) {
            namespace(qualifiedName = NAMESPACE_NAME) {
                ruleSet(NAME) {
                    //TODO
                }
            }
        }
    }

    override val crossReferenceDomain by lazy {
        crossReferenceDomain(NAME) {

        }
    }

    override val styleDomain by lazy {
        styleDomain(NAME,  sentenceContext = contextFromGrammar(AglStyle.grammarDomain).union(contextFromLanguageObject(listOf(AglBase)))) {
            namespace(NAMESPACE_NAME) {
                styles(NAME) {
                    extends(AglBase.NAME)
                }
            }
        }
    }

    override val formatDomain by lazy {
        formatDomain(NAME) {
//            TODO("not implemented")
        }
    }

    override val completionDomain: AglCompletionDomain by lazy {
        completionDomain(NAME) {
        }
    }

    override val defaultTargetGrammar by lazy { grammarDomain.findDefinitionByQualifiedNameOrNull(QualifiedName("${NAMESPACE_NAME}.${NAME}"))!! }
    override val defaultTargetGoalRule = "unit"

    override val syntaxAnalyser: SyntaxAnalyser<TypesDomain> by lazy { TypesSyntaxAnalyser() }
    override val semanticAnalyser: SemanticAnalyser<TypesDomain, SentenceContext>? by lazy { TypesSemanticAnalyser() }
    override val completionProvider: CompletionProvider<TypesDomain, SentenceContext>? by lazy { TypesCompletionProvider() }

}