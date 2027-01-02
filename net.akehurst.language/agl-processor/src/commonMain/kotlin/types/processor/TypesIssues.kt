/*
 * Copyright (C) 2026 Dr. David H. Akehurst (http://dr.david.h.akehurst.net)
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

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in a types definition (codes TYP-nnn), each with its hint.
 * Each code is explained in 5_Documentation/issues/types.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object TypesIssues {
    /** A name in the types definition contains '$', which only generated names may contain. */
    val TYP_001_GENERATED_NAME = LanguageIssueDefinition("TYP-001", "Rename it without '$': names with '$' are reserved for types generated from a grammar.")

    /** A property or parameter marked 'cmp' or 'ref' has a type that cannot hold an object with identity. */
    val TYP_002_CHARACTERISTIC_ON_VALUE_TYPE = LanguageIssueDefinition("TYP-002", "Remove the 'cmp' or 'ref': 'cmp' is only for data and interface types, 'ref' also for value and singleton types, and collections or unions of them.")

    /** A property or parameter marked 'cmp' or 'ref' has a type that can hold any value or object (such as Any). */
    val TYP_003_CHARACTERISTIC_ON_ANY = LanguageIssueDefinition("TYP-003", "Leave it unmarked: it is then treated as 'cmp'.")

    /** A property or parameter marked 'ref' has a type that holds values as well as objects with identity. */
    val TYP_004_REF_ON_MIXED_TYPE = LanguageIssueDefinition("TYP-004", "Mark it 'cmp', or change the type so that it holds only objects with identity.")

    /** A property or parameter whose type holds objects with identity is not marked 'cmp' or 'ref'. */
    val TYP_005_CHARACTERISTIC_MISSING = LanguageIssueDefinition("TYP-005", "Mark it 'cmp' if it owns the object, or 'ref' if it refers to an object owned elsewhere.")

    /** An imported namespace is in neither the types definition, the grammar nor the transform. */
    val TYP_006_IMPORT_NOT_FOUND = LanguageIssueDefinition("TYP-006", "Check the spelling of the namespace, or define the namespace.")

    /** A type name used in the types definition is not found. */
    val TYP_007_TYPE_NOT_FOUND = LanguageIssueDefinition("TYP-007", "Check the spelling, or import the namespace that defines the type.")

    /** A type is given more or fewer type arguments than it has type parameters. */
    val TYP_008_TYPE_ARGUMENT_COUNT = LanguageIssueDefinition("TYP-008", "Give one type argument for each type parameter of the type.")

    /** Two constructors set the same property but disagree about it, or a constructor parameter has the name of a property no constructor sets. */
    val TYP_009_CONSTRUCTOR_PROPERTY_CONFLICT = LanguageIssueDefinition("TYP-009", "Constructors that set the same property must give it the same type and the same 'cmp', 'ref', 'val' or 'var'.")

    /** A property name is declared twice in a type (as property or constructor parameter); the first is kept. */
    val TYP_010_DUPLICATE_PROPERTY = LanguageIssueDefinition("TYP-010", "Rename one of them, or remove the duplicate.")

    /** A type parameter name is declared twice in a type. */
    val TYP_011_DUPLICATE_TYPE_PARAMETER = LanguageIssueDefinition("TYP-011", "Give each type parameter a different name.")

    /** A method name is declared twice in a type; the first is kept. */
    val TYP_012_DUPLICATE_METHOD = LanguageIssueDefinition("TYP-012", "Rename one of them, or remove the duplicate.")

    /** An association end has a type that is not found or is not a data type. */
    val TYP_013_ASSOCIATION_END_TYPE = LanguageIssueDefinition("TYP-013", "Give each end a data type without type parameters, or a List, Set, OrderedSet, Bag or Collection of one (see 'Associations' in the types documentation).")

    /** A namespace defines two types of the same name. */
    val TYP_014_DUPLICATE_TYPE = LanguageIssueDefinition("TYP-014", "Rename one of them, or remove the duplicate.")

    /** A union type has a '?' on one alternative ('A | B?'), which makes the whole union nullable ('(A | B)?'). */
    val TYP_015_NULLABLE_UNION_ALTERNATIVE = LanguageIssueDefinition("TYP-015", "Write (A | B)? to show that the whole union is nullable.")

    /** A type is its own supertype, directly or through other types (W1). */
    val TYP_016_SUPERTYPE_CYCLE = LanguageIssueDefinition("TYP-016", "Remove one of the supertypes on the cycle: a type can't be its own supertype.")

    /** A union is one of its own alternatives, directly or through other named unions, not inside a type argument or tuple field (W3). */
    val TYP_017_UNGUARDED_UNION_CYCLE = LanguageIssueDefinition("TYP-017", "Remove the union from its own alternatives, or put the recursion inside a type argument or tuple field, e.g. union Json = String | List<Json>.")

    /** A property inherited from several supertypes has types of which none conforms to all the others (W8). */
    val TYP_018_INHERITED_PROPERTY_CONFLICT = LanguageIssueDefinition("TYP-018", "Redefine the property in the type, with a type that conforms to each inherited type (and is the same as each 'var' one).")

    /** A redefined property has a type that does not conform to the inherited one, or is not the same as an inherited 'var' (W6). */
    val TYP_019_REDEFINED_PROPERTY_TYPE = LanguageIssueDefinition("TYP-019", "Give it the inherited type or a subtype of it, the same type if the inherited property is 'var'.")

    /** A 'val' property redefines an inherited 'var' (W6, DP4a). */
    val TYP_020_VAL_REDEFINES_VAR = LanguageIssueDefinition("TYP-020", "Make it 'var', with the same type: the inherited 'var' can be written through the supertype.")

    /** A redefined or multiply inherited property mixes 'cmp' and 'ref' (W6/W8, DP4a, DP8a). */
    val TYP_021_CMP_REF_CHANGED = LanguageIssueDefinition("TYP-021", "Keep the 'cmp' or 'ref' of the inherited property: what is read through the supertype must be what the object holds.")

    /** A type parameter is passed, inside a larger type, round a cycle of supertypes back to itself (W11, DP3a). */
    val TYP_022_EXPANSIVE_SUPERTYPE = LanguageIssueDefinition("TYP-022", "Use a property instead of the supertype, e.g. 'val box: Box<C<C<T>>>' instead of ': Box<C<C<T>>>'.")

    /** A user type has a std supertype its kind can't have (W13, DP17a). */
    val TYP_023_STD_SUPERTYPE = LanguageIssueDefinition("TYP-023", "Use a property instead, e.g. 'val child: List<Tree<T>>' instead of the supertype 'List<Tree<T>>'.")

    /** A redefined method does not fit an inherited one: parameter count, parameter types or result type (W12, DP6b). */
    val TYP_024_REDEFINED_METHOD = LanguageIssueDefinition("TYP-024", "Give it the same number of parameters, parameter types the inherited ones conform to, and a result type that conforms to the inherited one.")

    /** A method inherited from several supertypes has no declaration that fits all the others (W12, DP6b). */
    val TYP_025_INHERITED_METHOD_CONFLICT = LanguageIssueDefinition("TYP-025", "Redefine the method in the type, with a signature that fits each inherited one.")

    /** A default of a constructor or method parameter is not an agl expression (DP19a). */
    val TYP_026_DEFAULT_NOT_AN_EXPRESSION = LanguageIssueDefinition("TYP-026", "Write the default as an agl expression with no variables and no '\$self', e.g. a literal or 'List()'.")

    /** A 'ref' property or tuple field is (or holds) a ListSeparated (DP13a). */
    val TYP_028_REF_ON_LIST_SEPARATED = LanguageIssueDefinition("TYP-028", "Use a List of the referred type: the separators of a ListSeparated are tokens, not references.")

    /** An 'idn' property is not one that may be part of the identity (R4c): data types only, a constructor-set 'val' or a Kotlin-implemented derived property. */
    val TYP_030_IDN_PROPERTY = LanguageIssueDefinition("TYP-030", "Make it a 'val' set by the constructor (a constructor parameter 'val idn p: T') or by an initialiser ('val idn p: T = e'), or remove 'idn' (see 'Equality' in the expressions documentation).")

    /** Parameter defaults create objects in a cycle, e.g. 'data A(x: A = A())' (DP23a). */
    val TYP_032_DEFAULT_CYCLE = LanguageIssueDefinition("TYP-032", "Remove the creation from one default in the cycle, give the argument in it, e.g. make the parameter nullable and give '\$nothing', or require the argument.")

    /** A constructor parameter without characteristics of a type with no Kotlin class: it is not used, as agl has no initialisers yet (DP12). */
    val TYP_034_UNUSED_CONSTRUCTOR_PARAMETER = LanguageIssueDefinition("TYP-034", "Mark it 'val' or 'var' to set the property of that name, read it in an initialiser, or remove it: a plain parameter is used only by initialisers and Kotlin constructors.")

    /** The Kotlin class of a type has no function for a declared method, with the declared parameters (W12). */
    val TYP_035_METHOD_NOT_IMPLEMENTED = LanguageIssueDefinition("TYP-035", "Give the Kotlin class a function of that name whose parameters are exactly the declared ones (Integer is Long, Real is Double), or change the declaration.")

    /** A property or tuple field marked 'cmp' has a type that holds singletons and no other objects with identity: a singleton is never owned (DP36a). */
    val TYP_036_CMP_ON_SINGLETON = LanguageIssueDefinition("TYP-036", "Remove the 'cmp' (or mark it 'ref'): a singleton exists once and is never owned.")

    /** A property of a value type has a type that can hold something other than values (W14, DP32.5c). */
    val TYP_037_VALUE_TYPE_HOLDS_OBJECT = LanguageIssueDefinition("TYP-037", "Give the property a type built only from values (primitives, enums, value types, and collections, tuples or Pairs of them), or make the owning type a data type.")

    /** A parameter of a method that redefines an inherited method has a default; only a first declaration gives a default (DP32.10a). */
    val TYP_038_DEFAULT_IN_REDEFINITION = LanguageIssueDefinition("TYP-038", "Remove the default: the redefinition inherits the default of the method it redefines, and the parameter stays optional.")

    /** A type inherits defaults for one method parameter from different first declarations, or with different type arguments (DP32.10a). */
    val TYP_039_INHERITED_DEFAULTS_DIFFER = LanguageIssueDefinition("TYP-039", "Give the default in only one first declaration, e.g. in a common supertype: redefining the method does not help, a redefinition cannot give a default.")

    /** A Pair whose type can hold an object with identity: it can't say whether it owns or refers to it (DP40a). */
    val TYP_040_PAIR_HOLDS_OBJECT = LanguageIssueDefinition("TYP-040", "Use a tuple type with marked fields instead, e.g. 'TupleType<cmp first: Item, ref second: Other>', or a data type.")

    /** A property marked 'cmp' as a whole whose tuple type also marks fields (DP40a). */
    val TYP_041_PROPERTY_AND_FIELD_MARKED = LanguageIssueDefinition("TYP-041", "Mark either the property or the fields of its tuple type, not both.")

    /** A Map key type holds a tuple field marked 'ref' (D6b): a key would change when the reference is resolved. */
    val TYP_042_REFERENCE_IN_MAP_KEY = LanguageIssueDefinition("TYP-042", "A Map key cannot hold a reference; key by the object.")

    /** The type of an 'idn' property holds a tuple field marked 'ref' (D7d): a key holds no reference. */
    val TYP_043_REFERENCE_IN_KEY = LanguageIssueDefinition("TYP-043", "A key cannot hold a reference; read the referred object's identifying values through the 'ref' property instead.")

    /** DP45b: a Map key type holds an object type whose key is set at resolution (a derived 'idn' implemented in Kotlin on a type that holds references). */
    val TYP_044_MAP_KEY_SET_AT_RESOLUTION = LanguageIssueDefinition("TYP-044", "Key the Map by the object's identifying values, e.g. a String, or use a List of Pairs (see 'Keys' in the types documentation).")

    /** Derived properties (or methods without parameters) that read each other on the same object: reading one never ends (#84, TE6, TE10). */
    val TYP_045_DERIVED_CYCLE = LanguageIssueDefinition("TYP-045", "Compute one of them from stored properties, so that reading it does not lead back to itself on the same object.")

    /** An initialiser reads a property that is not initialised before it (#84, TE3, W15 ii). */
    val TYP_046_INITIALISER_ORDER = LanguageIssueDefinition("TYP-046", "An initialiser sees only the constructor parameters and the properties initialised before it: move it below the property it reads, or read a constructor parameter.")

    /** An initialiser reads a constructor parameter that a constructor of the type being created does not have (#84, TE4, W15 iii). */
    val TYP_047_INITIALISER_PARAMETER_MISSING = LanguageIssueDefinition("TYP-047", "Add the parameter to that constructor, or redefine the property in this type with its own initialiser.")

    /** Initialisers (and defaults) that create objects whose initialisers lead back to them, with none depending on a constructor parameter (#84, DP46c). */
    val TYP_048_INITIALISER_CYCLE = LanguageIssueDefinition("TYP-048", "Creating the object would never end: make one of the initialisers depend on a constructor parameter (so the recursion can stop), or remove the creation.")

    /** A type inherits different defining expressions (derivations, initialisers or method bodies) for one member (#84, DP47a, K1). */
    val TYP_049_INHERITED_EXPRESSIONS_DIFFER = LanguageIssueDefinition("TYP-049", "Redefine the member in this type, with its own expression.")

    /** Keys that depend on each other in a cycle through single, non-nullable 'ref' properties: no object of these types could get a key (#84, D7d). */
    val TYP_051_KEY_CYCLE = LanguageIssueDefinition("TYP-051", "Make one of the 'ref' properties on the cycle nullable (so a chain can end), or compute the key without the referred object's key (see 'Keys' in the types documentation).")

    /** A derived 'idn' property whose derivation reads something a key may not depend on (#84, W9 b). */
    val TYP_050_DERIVED_IDN_READS = LanguageIssueDefinition("TYP-050", "A key may read only 'val' properties set when the object is created (by a constructor parameter or an initialiser), derived properties and methods with an agl body that pass the same check, std functions and methods written in Kotlin; it may create objects of 'value' types only; not 'var' properties or '\$identity'.")

    /** Both ends of an association are 'cmp' (W16 a). */
    val TYP_052_TWO_CMP_ENDS = LanguageIssueDefinition("TYP-052", "Make one of the ends 'ref' (see 'Associations' in the types documentation).")

    /** The opposite of a 'cmp' association end holds several objects (DP79a). */
    val TYP_053_CMP_OPPOSITE_NOT_SINGLE = LanguageIssueDefinition("TYP-053", "Give the opposite end a single type, such as 'Whole?' instead of 'List<Whole>' (see 'Associations' in the types documentation).")

    /** The name of an association end clashes with a property or end of the type that gets it, its supertypes or subtypes (W16 a). */
    val TYP_054_END_NAME_CLASH = LanguageIssueDefinition("TYP-054", "Give the end a name that the type, its supertypes and its subtypes do not use (see 'Associations' in the types documentation).")

    /** A redefinition of an association end changes its type, is derived, or changes val/var or cmp/ref (N7, G3). */
    val TYP_055_END_REDEFINITION = LanguageIssueDefinition("TYP-055", "Redefine the end with the same type and the same characteristics, as a stored property (see 'Associations' in the types documentation).")

    /** A value type's body declares something other than a lookup property, or a lookup is written where it is not allowed or not as 'lookup(c, n)' (W14). */
    val TYP_056_LOOKUP_FORM = LanguageIssueDefinition("TYP-056", "A value type's body declares only lookup properties, 'drv q: T? = lookup(c, n)', where c and n are stored properties of the value type, and a value interface only 'val' properties and lookup properties; 'lookup' is not allowed anywhere else (see 'Lookup properties' in the types documentation).")

    /** The declared type of a lookup property is not a nullable data or interface type (W14). */
    val TYP_057_LOOKUP_TYPE = LanguageIssueDefinition("TYP-057", "Declare the lookup property as 'T?', where T is a data or interface type, not a value interface (see 'Lookup properties' in the types documentation).")

    /** W17: a type that is not a value type or value interface has a value interface as a supertype, or a value interface has a supertype that is not one. */
    val TYP_058_VALUE_INTERFACE_SUPERTYPE = LanguageIssueDefinition("TYP-058", "Only value types and value interfaces may extend a value interface, and a value interface extends only value interfaces: make the type a value type or value interface, or use a plain interface (see 'Value interfaces' in the types documentation).")

    /** DP111a: a value type is a supertype of another type. */
    val TYP_059_VALUE_TYPE_AS_SUPERTYPE = LanguageIssueDefinition("TYP-059", "A value type is never a supertype: put the shared properties in a value interface and extend that (see 'Value interfaces' in the types documentation).")

    /** Q26: two constructors of a type have the same set of parameter names, so a creation (which chooses by the argument names) cannot tell them apart. */
    val TYP_060_SAME_CONSTRUCTOR_NAMES = LanguageIssueDefinition("TYP-060", "Rename a parameter of one of the constructors, or remove one of them: a creation chooses its constructor by the names of its arguments (see 'Which constructor' in the types documentation).")
}
