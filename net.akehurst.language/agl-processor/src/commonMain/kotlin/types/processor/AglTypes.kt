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
import net.akehurst.language.types.api.PropertyName
import net.akehurst.language.types.api.TmParameterName
import net.akehurst.language.types.api.MethodName
import net.akehurst.language.types.builder.typesDomain
import net.akehurst.language.types.asm.*
import net.akehurst.language.grammarTypemodel.asm.GrammarTypesNamespaceSimple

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
            // TODO #71: type parameters on unions, e.g. 'union Name<T> = A<T> | B'
            // a name for the union type on the right (union types are structural)
            unionDefinition = 'union' name '=' typeReference ;
            typeParameterList = '<' [IDENTIFIER / ',']+ '>' ;
            supertypes = ':' [namedTypeReference / ',']+ ;
            constructor = 'constructor' '(' [constructorParameter / ',']* ')' ;
            // a default value is used when an object is created (e.g. by an expression or an m2m template) without that argument
            constructorParameter = characteristics name ':' typeReference defaultValue? ;
            defaultValue = '=' expression ;
            expression = Expressions::expression ;
            property = characteristics name ':' typeReference ;
            // a method declaration, its implementation is given by the (Kotlin) mapping of the type
            method = 'fun' name '(' [methodParameter / ',']* ')' ':' typeReference ;
            methodParameter = name ':' typeReference ;
            // a union of types when more than one, 'A | B?' is the same as '(A | B)?' (with a warning)
            typeReference = [typeReferenceItem / '|']+ ;
            typeReferenceItem = namedTypeReference | groupedTypeReference ;
            namedTypeReference = possiblyQualifiedName typeArgumentList? '?'? ;
            groupedTypeReference = '(' typeReference ')' '?'? ;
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
          data CollectionType : StructuredType {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data ConstructorDefinition {
            constructor(owner: TypeDefinition, parameters: List<ParameterDeclaration>)
            cmp var str parameters: List<ParameterDeclaration>
            ref val str owner: TypeDefinition
          }
          data DataType : StructuredType {
            constructor(namespace: TypesNamespace, name: SimpleName)
            cmp var str constructors: List<ConstructorDefinition>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
            ref var str subtypes: List<TypeInstance>
          }
          data EnumType : TypeDefinition {
            constructor(namespace: TypesNamespace, name: SimpleName, literals: List<String>)
            var str literals: List<String>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data InterfaceType : StructuredType {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
            ref var str subtypes: List<TypeInstance>
          }
          data MethodDefinitionDerived : MethodDefinition {
            constructor(owner: TypeDefinition, name: MethodName, parameters: List<ParameterDeclaration>, returnType: TypeInstance, description: String, body: String)
            val str body: String
            val str description: String
            val str name: MethodName
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
            cmp val str returnType: TypeInstance
          }
          data MethodDefinitionPrimitive : MethodDefinition {
            constructor(owner: TypeDefinition, name: MethodName, parameters: List<ParameterDeclaration>, returnType: TypeInstance, description: String)
            val str description: String
            val str name: MethodName
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
            cmp val str returnType: TypeInstance
          }
          data MethodDefinitionResolved : MethodDefinition {
            constructor(original: MethodDefinition, owner: TypeDefinition, name: MethodName, parameters: List<ParameterDeclaration>, returnType: TypeInstance, description: String)
            val str description: String
            val str name: MethodName
            ref val str original: MethodDefinition
            ref val str owner: TypeDefinition
            cmp var str parameters: List<ParameterDeclaration>
            cmp val str returnType: TypeInstance
          }
          data ParameterDeclaration {
            constructor(name: TmParameterName, typeInstance: TypeInstance, defaultValue: String?, property: PropertyDeclaration? = ${'$'}nothing)
            cmp val str typeInstance: TypeInstance
            val str defaultValue: String?
            val str name: TmParameterName
            ref val str property: PropertyDeclaration?
          }
          data PrimitiveType : TypeDefinition {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data PropertyDeclarationResolved : PropertyDeclaration {
            constructor(original: PropertyDeclaration, owner: TypeDefinition, name: PropertyName, typeInstance: TypeInstance, characteristics: Set<PropertyCharacteristic>, description: String)
            var str characteristics: Set<PropertyCharacteristic>
            val str description: String
            val str name: PropertyName
            ref val str original: PropertyDeclaration
            ref val str owner: TypeDefinition
            cmp val str typeInstance: TypeInstance
          }
          data SingletonType : TypeDefinition {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data SpecialType : TypeDefinition {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data TupleType : TypeDefinition {
            constructor(namespace: TypesNamespace, name: SimpleName)
            val str name: SimpleName
            ref val str namespace: TypesNamespace
            var str typeParameters: List<TypeParameterMultiple>
          }
          data TupleTypeInstance : TypeInstance {
            constructor(namespace: TypesNamespace, typeArguments: List<TypeArgumentNamed>, isNullable: Boolean)
            cmp var str typeArguments: List<TypeArgumentNamed>
            val str isNullable: Boolean
            ref val str namespace: TypesNamespace
            drv resolvedDefinition: TypeDefinition
          }
          data TypeArgument {
            constructor(type: TypeInstance)
            cmp val str type: TypeInstance
          }
          data TypeArgumentNamed : TypeArgument {
            constructor(name: PropertyName, type: TypeInstance, characteristics: Set<PropertyCharacteristic> = Set())
            val str name: PropertyName
            cmp val str type: TypeInstance
            val str characteristics: Set<PropertyCharacteristic>
          }
          data TypesDomain : Domain<TypesNamespace, TypeDefinition> {
            constructor(name: SimpleName, options: OptionHolder)
            cmp var str namespace: List<TypesNamespace>
            val str name: SimpleName
            cmp val str options: OptionHolder
          }
          data UnionType : TypeDefinition {
            constructor(namespace: TypesNamespace, name: SimpleName)
            cmp var str alternatives: List<TypeInstance>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          data ValueType : StructuredType {
            constructor(namespace: TypesNamespace, name: SimpleName)
            cmp var str constructors: List<ConstructorDefinition>
            val str name: SimpleName
            ref val str namespace: TypesNamespace
          }
          enum PropertyCharacteristic { REFERENCE, COMPOSITE, READ_ONLY, READ_WRITE, STORED, DERIVED, PRIMITIVE, CONSTRUCTOR, IDENTITY }
          interface MethodDefinition {
            cmp var str parameters:List<ParameterDeclaration>
          }
          interface PropertyDeclaration {
            cmp val str typeInstance:TypeInstance
            var str metaInfo:Map<String, String>
          }
          interface StructuredType : TypeDefinition {
            
          }
          interface TypeDefinition : Definition<TypeDefinition> {
            var str metaInfo:Map<String, String>
            ref var str method:List<MethodDefinition>
            drv options:OptionHolder
            cmp var str property:List<PropertyDeclaration>
            ref var str subtypes:List<TypeInstance>
            cmp var str supertypes:List<TypeInstance>
            cmp var str typeParameters:List<TypeParameter>
          }
          interface TypeInstance {
            cmp var str typeArguments:List<TypeArgument>
          }
          interface TypeParameter {
            
          }
          interface TypesNamespace : Namespace<TypeDefinition> {
            var str import:List<Import>
            cmp var str ownedTupleTypes:List<TupleType>
            cmp var str ownedUnnamedSupertypeType:List<UnionType>
          }
          value MethodName : PublicValueType ( val str value:String )
          value PropertyName : PublicValueType ( val str value:String )
          value TmParameterName : PublicValueType ( val str value:String )
        namespace net.akehurst.language.types.asm
          import net.akehurst.language.types.api
          import net.akehurst.language.base.api
          import std
          import net.akehurst.language.base.asm
          data PropertyDeclarationDerived : PropertyDeclaration {
            constructor(owner: TypeDefinition, name: PropertyName, typeInstance: TypeInstance, description: String, expression: String)
            val str description: String
            val str expression: String
            val str name: PropertyName
            ref val str owner: TypeDefinition
            cmp val str typeInstance: TypeInstance
          }
          data PropertyDeclarationPrimitive : PropertyDeclaration {
            constructor(owner: TypeDefinition, name: PropertyName, typeInstance: TypeInstance, description: String)
            val str description: String
            val str name: PropertyName
            ref val str owner: TypeDefinition
            cmp val str typeInstance: TypeInstance
          }
          data PropertyDeclarationStored : PropertyDeclaration {
            constructor(owner: StructuredType, name: PropertyName, typeInstance: TypeInstance, characteristics: Set<PropertyCharacteristic>)
            var str characteristics: Set<PropertyCharacteristic>
            drv description: String
            val str name: PropertyName
            ref val str owner: StructuredType
            cmp val str typeInstance: TypeInstance
          }
          data TypeInstanceSimple : TypeInstance {
            constructor(contextQualifiedTypeName: QualifiedName?, namespace: TypesNamespace, qualifiedOrImportedTypeName: PossiblyQualifiedName, typeArguments: List<TypeArgument>, isNullable: Boolean)
            val str contextQualifiedTypeName: QualifiedName?
            val str isNullable: Boolean
            ref val str namespace: TypesNamespace
            cmp val str qualifiedOrImportedTypeName: PossiblyQualifiedName
            cmp var str typeArguments: List<TypeArgument>
          }
          data TypeParameterReference : TypeInstance {
            constructor(context: TypeDefinition, typeParameterName: SimpleName, isNullable: Boolean)
            ref val str context: TypeDefinition
            val str isNullable: Boolean
            drv resolvedDefinitionOrNull: TypeDefinition?
            cmp var str typeArguments: List<TypeArgument>
            val str typeParameterName: SimpleName
          }
          data TypeParameterSimple : TypeParameter {
            constructor(name: SimpleName)
            val str name: SimpleName
          }
          data TypesNamespaceSimple : TypesNamespace {
            constructor(qualifiedName: QualifiedName, options: OptionHolder, import: List<Import>)
            val str qualifiedName: QualifiedName
          }
          data UnionTypeInstance : TypeInstance {
            constructor(namespace: TypesNamespace, writtenAlternatives: List<TypeInstance>, writtenNullable: Boolean)
            ref val str namespace: TypesNamespace
            cmp val str writtenAlternatives: List<TypeInstance>
            val str writtenNullable: Boolean
          }
          singleton StdLibDefault
          singleton TypeParameterMultiple
        namespace net.akehurst.language.grammarTypemodel.api
          import net.akehurst.language.types.api
          import std
          import net.akehurst.language.base.api
          import net.akehurst.language.grammar.api
          data GrammarTypesNamespace : TypesNamespace {
            constructor(qualifiedName: QualifiedName, options: OptionHolder = OptionHolder() { }, import: List<Import>)
            val str qualifiedName: QualifiedName
            cmp var str allRuleNameToType: Map<GrammarRuleName, TypeInstance>
            cmp var str allRuleNameToRootType: Map<GrammarRuleName, TypeInstance>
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
            class UnionTypeInstance {
                cmp writtenAlternatives
            }
        
        namespace net.akehurst.language.grammarTypemodel.api
            interface GrammarTypesNamespace {
                cmp allRuleNameToType
                cmp allRuleNameToRootType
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
                    concatenation("unionDefinition") { lit("union"); ref("name"); lit("="); ref("typeReference") }
                    concatenation("typeParameterList") { lit("<"); spLst(1, -1) { ref("IDENTIFIER"); lit(",") }; lit(">"); }
                    concatenation("supertypes") { lit(":"); spLst(1, -1) { ref("namedTypeReference"); lit(",") } }
                    concatenation("constructor") { lit("constructor"); lit("("); spLst(0, -1) { ref("constructorParameter"); lit(",") }; lit(")") }
                    concatenation("constructorParameter") { ref("characteristics"); ref("name"); lit(":"); ref("typeReference"); opt { ref("defaultValue") } }
                    concatenation("defaultValue") { lit("="); ref("expression") }
                    concatenation("expression") { ebd(AglExpressions.defaultTargetGrammar.selfReference, "expression") }
                    concatenation("property") { ref("characteristics"); ref("name"); lit(":"); ref("typeReference") }
                    concatenation("method") { lit("fun"); ref("name"); lit("("); spLst(0, -1) { ref("methodParameter"); lit(",") }; lit(")"); lit(":"); ref("typeReference") }
                    concatenation("methodParameter") { ref("name"); lit(":"); ref("typeReference") }
                    separatedList("typeReference", 1, -1) { ref("typeReferenceItem"); lit("|") }
                    choice("typeReferenceItem") {
                        ref("namedTypeReference")
                        ref("groupedTypeReference")
                    }
                    concatenation("namedTypeReference") { ref("possiblyQualifiedName"); opt { ref("typeArgumentList") }; opt { lit("?") } }
                    concatenation("groupedTypeReference") { lit("("); ref("typeReference"); lit(")"); opt { lit("?") } }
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
                value("PropertyName", PropertyName::class) {
                    supertype("PublicValueType")
                    constructor_ { parameter(setOf(VAL), "value", "String", false) }
                }
                value("TmParameterName", TmParameterName::class) {
                    supertype("PublicValueType")
                    constructor_ { parameter(setOf(VAL), "value", "String", false) }
                }
                value("MethodName", MethodName::class) {
                    supertype("PublicValueType")
                    constructor_ { parameter(setOf(VAL), "value", "String", false) }
                }
                data("ValueType", ValueTypeSimple::class) {
                    supertype("StructuredType")
                    propertyOf(setOf(VAR, CMP, STR), "constructors", "List", false) {
                        typeArgument("ConstructorDefinition")
                    }
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("UnionType", UnionTypeSimple::class) {
                    supertype("TypeDefinition")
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
                interface_("TypeParameter") {

                }
                interface_("TypesNamespace") {
                    supertype("Namespace") { ref("TypeDefinition") }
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
                data("TypesDomain", TypesDomainSimple::class) {
                    supertype("Domain") { ref("TypesNamespace"); ref("TypeDefinition") }
                    propertyOf(setOf(VAR, CMP, STR), "namespace", "List", false) {
                        typeArgument("TypesNamespace")
                    }
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                        parameter(setOf(), "options", "OptionHolder")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, CMP, STR), "options", "OptionHolder", false)
                }
                interface_("TypeInstance") {
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgument")
                    }
                }
                interface_("TypeDefinition") {
                    supertype("Definition") { ref("TypeDefinition") }
                    propertyOf(setOf(VAR, STR), "metaInfo", "Map", false) {
                        typeArgument("String")
                        typeArgument("String")
                    }
                    propertyOf(setOf(VAR, REF, STR), "method", "List", false) {
                        typeArgument("MethodDefinition")
                    }
                    propertyOf(setOf(VAL, DER), "options", "OptionHolder", false)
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
                data("TypeArgumentNamed", TypeArgumentNamedSimple::class) {
                    supertype("TypeArgument")
                    constructor_ {
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "type", "TypeInstance")
                        parameter(setOf(), "characteristics", "Set", defaultValue = "Set()") { typeArgument("PropertyCharacteristic") }
                    }
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, CMP, STR), "type", "TypeInstance", false)
                    propertyOf(setOf(VAL, STR), "characteristics", "Set", false) {
                        typeArgument("PropertyCharacteristic")
                    }
                }
                data("TypeArgument", TypeArgumentSimple::class) {
                    constructor_ {
                        parameter(setOf(), "type", "TypeInstance")
                    }
                    propertyOf(setOf(VAL, CMP, STR), "type", "TypeInstance", false)
                }
                data("TupleTypeInstance", TupleTypeInstanceSimple::class) {
                    supertype("TypeInstance")
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgumentNamed")
                    }
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeArgumentNamed") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAL, DER), "resolvedDefinition", "TypeDefinition", false)
                }
                data("TupleType", TupleTypeSimple::class) {
                    supertype("TypeDefinition")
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
                interface_("StructuredType") {
                    supertype("TypeDefinition")
                }
                data("SpecialType", SpecialTypeSimple::class) {
                    supertype("TypeDefinition")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("SingletonType", SingletonTypeSimple::class) {
                    supertype("TypeDefinition")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("PropertyDeclarationResolved", PropertyDeclarationResolvedSimple::class) {
                    supertype("PropertyDeclaration")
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
                interface_("PropertyDeclaration") {
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                    propertyOf(setOf(VAR, STR), "metaInfo", "Map", false) {
                        typeArgument("String")
                        typeArgument("String")
                    }
                }
                data("PrimitiveType", PrimitiveTypeSimple::class) {
                    supertype("TypeDefinition")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
                data("ParameterDeclaration", ParameterDefinitionSimple::class) {
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                    constructor_ {
                        parameter(setOf(), "name", "TmParameterName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "defaultValue", "String", true)
                        parameter(setOf(), "property", "PropertyDeclaration", true, defaultValue = "\$nothing")
                    }
                    propertyOf(setOf(VAL, STR), "defaultValue", "String", true)
                    propertyOf(setOf(VAL, STR), "name", "TmParameterName", false)
                    propertyOf(setOf(VAL, REF, STR), "property", "PropertyDeclaration", true)
                }
                data("MethodDefinitionResolved", MethodDefinitionResolvedSimple::class) {
                    supertype("MethodDefinition")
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
                    propertyOf(setOf(VAL, CMP, STR), "returnType", "TypeInstance", false)
                }
                data("MethodDefinitionPrimitive", MethodDefinitionPrimitiveSimple::class) {
                    supertype("MethodDefinition")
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
                    propertyOf(setOf(VAL, CMP, STR), "returnType", "TypeInstance", false)
                }
                data("MethodDefinitionDerived", MethodDefinitionDerivedSimple::class) {
                    supertype("MethodDefinition")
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
                    propertyOf(setOf(VAL, CMP, STR), "returnType", "TypeInstance", false)
                }
                interface_("MethodDefinition") {
                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                }
                data("InterfaceType", InterfaceTypeSimple::class) {
                    supertype("StructuredType")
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
                data("EnumType", EnumTypeSimple::class) {
                    supertype("TypeDefinition")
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
                data("DataType", DataTypeSimple::class) {
                    supertype("StructuredType")
                    propertyOf(setOf(VAR, CMP, STR), "constructors", "List", false) {
                        typeArgument("ConstructorDefinition")
                    }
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
                data("ConstructorDefinition", ConstructorDefinitionSimple::class) {
                    propertyOf(setOf(VAR, CMP, STR), "parameters", "List", false) {
                        typeArgument("ParameterDeclaration")
                    }
                    constructor_ {
                        parameter(setOf(), "owner", "TypeDefinition")
                        parameter(setOf(), "parameters", "List") { typeArgument("ParameterDeclaration") }
                    }
                    propertyOf(setOf(VAL, REF, STR), "owner", "TypeDefinition", false)
                }
                data("CollectionType", CollectionTypeSimple::class) {
                    supertype("StructuredType")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                }
            }
            namespace("net.akehurst.language.types.asm", listOf("net.akehurst.language.types.api", "net.akehurst.language.base.api", "std", "net.akehurst.language.base.asm")) {
                singleton("TypeParameterMultiple", TypeParameterMultiple::class)
                singleton("StdLibDefault", StdLibDefault::class)
                data("TypeParameterSimple", TypeParameterSimple::class) {
                    supertype("TypeParameter")
                    constructor_ {
                        parameter(setOf(), "name", "SimpleName")
                    }
                    propertyOf(setOf(VAL, STR), "name", "SimpleName", false)
                }
                data("TypeParameterReference", TypeParameterReference::class) {
                    supertype("TypeInstance")
                    constructor_ {
                        parameter(setOf(), "context", "TypeDefinition")
                        parameter(setOf(), "typeParameterName", "SimpleName")
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, REF, STR), "context", "TypeDefinition", false)
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, DER), "resolvedDefinitionOrNull", "TypeDefinition", true)
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgument")
                    }
                    propertyOf(setOf(VAL, STR), "typeParameterName", "SimpleName", false)
                }
                data("TypesNamespaceSimple", TypesNamespaceSimple::class) {
                    supertype("TypesNamespace")
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                }
                data("UnionTypeInstance", UnionTypeInstance::class) {
                    supertype("TypeInstance")
                    constructor_ {
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "writtenAlternatives", "List") { typeArgument("TypeInstance") }
                        parameter(setOf(), "writtenNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAL, CMP, STR), "writtenAlternatives", "List", false) {
                        typeArgument("TypeInstance")
                    }
                    propertyOf(setOf(VAL, STR), "writtenNullable", "Boolean", false)
                }
                data("TypeInstanceSimple", TypeInstanceSimple::class) {
                    supertype("TypeInstance")
                    constructor_ {
                        parameter(setOf(), "contextQualifiedTypeName", "QualifiedName", true)
                        parameter(setOf(), "namespace", "TypesNamespace")
                        parameter(setOf(), "qualifiedOrImportedTypeName", "PossiblyQualifiedName")
                        parameter(setOf(), "typeArguments", "List") { typeArgument("TypeArgument") }
                        parameter(setOf(), "isNullable", "Boolean")
                    }
                    propertyOf(setOf(VAL, STR), "contextQualifiedTypeName", "QualifiedName", true)
                    propertyOf(setOf(VAL, STR), "isNullable", "Boolean", false)
                    propertyOf(setOf(VAL, REF, STR), "namespace", "TypesNamespace", false)
                    propertyOf(setOf(VAL, CMP, STR), "qualifiedOrImportedTypeName", "PossiblyQualifiedName", false)
                    propertyOf(setOf(VAR, CMP, STR), "typeArguments", "List", false) {
                        typeArgument("TypeArgument")
                    }
                }
                data("PropertyDeclarationStored", PropertyDeclarationStored::class) {
                    supertype("PropertyDeclaration")
                    constructor_ {
                        parameter(setOf(), "owner", "StructuredType")
                        parameter(setOf(), "name", "PropertyName")
                        parameter(setOf(), "typeInstance", "TypeInstance")
                        parameter(setOf(), "characteristics", "Set") { typeArgument("PropertyCharacteristic") }
                    }
                    propertyOf(setOf(VAR, STR), "characteristics", "Set", false) {
                        typeArgument("PropertyCharacteristic")
                    }
                    propertyOf(setOf(VAL, DER), "description", "String", false)
                    propertyOf(setOf(VAL, STR), "name", "PropertyName", false)
                    propertyOf(setOf(VAL, REF, STR), "owner", "StructuredType", false)
                    propertyOf(setOf(VAL, CMP, STR), "typeInstance", "TypeInstance", false)
                }
                data("PropertyDeclarationPrimitive", PropertyDeclarationPrimitive::class) {
                    supertype("PropertyDeclaration")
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
                data("PropertyDeclarationDerived", PropertyDeclarationDerived::class) {
                    supertype("PropertyDeclaration")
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
            }
            namespace("net.akehurst.language.grammarTypemodel.api", listOf("net.akehurst.language.types.api", "std", "net.akehurst.language.base.api", "net.akehurst.language.grammar.api")) {
                data("GrammarTypesNamespace", GrammarTypesNamespaceSimple::class) {
                    supertype("TypesNamespace")
                    constructor_ {
                        parameter(setOf(), "qualifiedName", "QualifiedName")
                        parameter(setOf(), "options", "OptionHolder", defaultValue = "OptionHolder() { }")
                        parameter(setOf(), "import", "List") { typeArgument("Import") }
                    }
                    propertyOf(setOf(VAL, STR), "qualifiedName", "QualifiedName", false)
                    propertyOf(setOf(VAR, CMP, STR), "allRuleNameToType", "Map", false) {
                        typeArgument("GrammarRuleName")
                        typeArgument("TypeInstance")
                    }
                    propertyOf(setOf(VAR, CMP, STR), "allRuleNameToRootType", "Map", false) {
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