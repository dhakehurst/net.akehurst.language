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
package net.akehurst.language.expressions.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in an expression (codes EXP-nnn), each with its hint:
 * EXP-001.. when the expression is typed (before it is evaluated), EXP-101.. when it is evaluated,
 * EXP-130.. when a value is read from or given to a Kotlin object (by reflection or by a mapping).
 * Where a hint depends on the issue (e.g. the operator of an infix expression) the definition's hint is null
 * and the issue's own hint is given.
 * Each code is explained in 5_Documentation/issues/expressions.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object ExpressionsIssues {
    // ---- typing ----

    /** The type has no property of that name. */
    val EXP_001_NO_PROPERTY = LanguageIssueDefinition("EXP-001", "Check the name against the properties of the type.")

    /** A property is read from a value whose type is not a data or interface type. */
    val EXP_002_NOT_STRUCTURED = LanguageIssueDefinition("EXP-002", null)

    /** The enum type has no literal of that name. */
    val EXP_003_NO_ENUM_LITERAL = LanguageIssueDefinition("EXP-003", "Check the name against the literals of the enum type.")

    /** A type name does not resolve. */
    val EXP_004_TYPE_NOT_FOUND = LanguageIssueDefinition("EXP-004", "Check the type name; a type of another namespace needs an import.")

    /** '&p' on a property that is not declared 'ref'. */
    val EXP_005_REF_OF_NOT_REF = LanguageIssueDefinition("EXP-005", "Read the property without '&', or declare it 'ref'.")

    /** '.$self' follows a value, not a type name. */
    val EXP_006_SELF_NOT_AFTER_TYPE = LanguageIssueDefinition("EXP-006", null)

    /** '.definition' is used where the std type 'TypeDefinition' is not visible. */
    val EXP_007_TYPE_DEFINITION_NOT_VISIBLE = LanguageIssueDefinition("EXP-007", "Import the namespace named in the message.")

    /** 'toEnum' called on a value that is not a String. */
    val EXP_008_TO_ENUM_NOT_ON_STRING = LanguageIssueDefinition("EXP-008", "Call 'toEnum' on a String; a value that is already an enum needs no conversion.")

    /** The type has no method of that name. */
    val EXP_009_NO_METHOD = LanguageIssueDefinition("EXP-009", "Check the name against the methods of the type.")

    /** A method is called with the wrong number of arguments. */
    val EXP_010_METHOD_ARGUMENT_COUNT = LanguageIssueDefinition("EXP-010", null)

    /** Type arguments are given to a method that takes none. */
    val EXP_011_METHOD_TYPE_ARGUMENTS = LanguageIssueDefinition("EXP-011", "Remove the type arguments.")

    /** A collection aggregate (e.g. sortedBy, groupBy, count) is not given one lambda argument. */
    val EXP_012_LAMBDA_ARGUMENT_COUNT = LanguageIssueDefinition("EXP-012", null)

    /** The lambda given to a method gives a value of the wrong type. */
    val EXP_013_LAMBDA_RESULT_TYPE = LanguageIssueDefinition("EXP-013", null)

    /** 'toEnum' without its enum type argument. */
    val EXP_014_TO_ENUM_TYPE_ARGUMENT = LanguageIssueDefinition("EXP-014", "Give the enum type, e.g. 'toEnum<Kind>()'.")

    /** 'toEnum' with arguments. */
    val EXP_015_TO_ENUM_ARGUMENTS = LanguageIssueDefinition("EXP-015", "Remove the arguments, e.g. 'name.toEnum<Kind>()'.")

    /** The type argument of 'toEnum' is not an enum type. */
    val EXP_016_TO_ENUM_NOT_ENUM_TYPE = LanguageIssueDefinition("EXP-016", "Give an enum type as the type argument.")

    /** A Map is indexed by a value that is not of its key type. */
    val EXP_017_MAP_KEY_TYPE = LanguageIssueDefinition("EXP-017", null)

    /** A 'when' option on '$alternative' that is not an alternative of the choice. */
    val EXP_018_NOT_AN_ALTERNATIVE = LanguageIssueDefinition("EXP-018", null)

    /** A condition of type 'Boolean?'. */
    val EXP_019_CONDITION_NULLABLE_BOOLEAN = LanguageIssueDefinition("EXP-019", "Write 'c == true' to treat \$nothing as false (see 'Conditions' in the expressions documentation).")

    /** A condition that is not a Boolean. */
    val EXP_020_CONDITION_NOT_BOOLEAN = LanguageIssueDefinition("EXP-020", "Compare the value to get a Boolean, e.g. 'x == 1' (see 'Conditions' in the expressions documentation).")

    /** A prefix operator on an operand of a type it is not defined for. */
    val EXP_021_PREFIX_OPERAND_TYPE = LanguageIssueDefinition("EXP-021", null)

    /** An infix operator on operands of types it is not defined for. The hint depends on the operator. */
    val EXP_022_INFIX_OPERAND_TYPES = LanguageIssueDefinition("EXP-022", null)

    /** A created object is given an argument that is neither a constructor parameter nor a property. */
    val EXP_023_NO_CONSTRUCTOR_PARAMETER = LanguageIssueDefinition("EXP-023", "Check the name against the constructor parameters and properties of the type.")

    /** '&p := ...' for a constructor parameter that does not define a 'ref' property. */
    val EXP_024_REF_ARGUMENT_NOT_REF = LanguageIssueDefinition("EXP-024", "Write the argument without '&'.")

    /** '&p := ...' or 'p := ...' with a value of the wrong sort for a 'ref' property (see the message). */
    val EXP_025_REFERENCE_ASSIGNMENT = LanguageIssueDefinition("EXP-025", null)

    /** A value whose type does not conform to the declared type (of an argument, property or variable). */
    val EXP_026_VALUE_TYPE = LanguageIssueDefinition("EXP-026", "If the value is always of the declared type, narrow it with 'as'; otherwise change the value or the declared type.")

    /** A variable has the name of a property of '$self'. */
    val EXP_027_SHADOWS_PROPERTY = LanguageIssueDefinition("EXP-027", "Write '\$self.<name>' for the property, or rename the variable.")

    /** 'typeNamed' not given one String argument. */
    val EXP_028_TYPE_NAMED_ARGUMENT = LanguageIssueDefinition("EXP-028", "Give one String, e.g. typeNamed('ns.T').")

    /** The text given to 'typeNamed' is not a type reference. */
    val EXP_029_TYPE_NAMED_NOT_A_TYPE = LanguageIssueDefinition("EXP-029", null)

    /** No function of that name. */
    val EXP_030_FUNCTION_NOT_FOUND = LanguageIssueDefinition("EXP-030", "Check the name against the std functions and the functions given to the processor.")

    /** A function is called with the wrong number of arguments. */
    val EXP_031_FUNCTION_ARGUMENT_COUNT = LanguageIssueDefinition("EXP-031", null)

    /** A namespace of an expressions definition defines two functions of the same name. */
    val EXP_032_DUPLICATE_DEFINITION = LanguageIssueDefinition("EXP-032", "Rename one of them, or remove one.")

    /** A20: a List index whose type is not Integer. */
    val EXP_033_LIST_INDEX_TYPE = LanguageIssueDefinition("EXP-033", "Index a List by an Integer position, e.g. 'l[0]'; a Map is indexed by its key (see 'Indexes' in the expressions documentation).")

    /** A20: an index on a value that is neither a List nor a Map (e.g. a Set). */
    val EXP_034_NOT_INDEXABLE = LanguageIssueDefinition("EXP-034", "Convert the value first, e.g. 's.toList()[0]', or use a method such as 'first' (see 'Indexes' in the expressions documentation).")

    /** B25-E: '==' or '!=' with a new object of a data type without 'idn' properties, which equals only itself. */
    val EXP_035_COMPARE_WITH_NEW_OBJECT = LanguageIssueDefinition("EXP-035", "A data object without 'idn' properties equals only itself: compare a property, give the type 'idn' properties, or give the type an identity ('identify T by ..') (see 'Equality' in the expressions documentation).")

    /** '\$self' (or a property of it, by a bare name) in the body of a file-level function or in a parameter default (DP19a). */
    val EXP_036_NO_SELF = LanguageIssueDefinition("EXP-036", "Pass the object as a parameter, e.g. 'fun f(o: T) = o.p' (see 'Functions' in the expressions documentation).")

    /** DP32.10a: a call on a union receiver leaves out an argument whose default comes from different declarations in the alternatives. */
    val EXP_037_UNION_CALL_DEFAULT = LanguageIssueDefinition("EXP-037", "Give the argument: the alternatives of the receiver take its default from different declarations (see 'Method defaults' in the types documentation).")

    /** D8a: a tuple whose type has no 'ref' marks is given where a tuple type with 'ref' fields is expected (marks count, there is no conversion). */
    val EXP_038_TUPLE_UNMARKED = LanguageIssueDefinition("EXP-038", "Declare the variable's type, e.g. 'x: TupleType<ref a: Item> := tuple { a := o }', or build the tuple where it is used, so that it takes the marks of the type it is given to (see 'Tuples' in the expressions documentation).")

    /** DP33a: a field of a tuple literal given in the wrong form for its mark: 'a := name' at a 'ref' field, '&a := o' with an object, '&a := ...' at a field that is not marked. */
    val EXP_039_TUPLE_FIELD_REFERENCE = LanguageIssueDefinition("EXP-039", "At a field marked 'ref', 'a := o' gives the object and '&a := e' a name, ReferenceKey or reference; a field that is not marked takes only 'a := e' (see 'Tuples' in the expressions documentation).")

    /** DP33a: a tuple literal built against a union type fits more than one alternative, so its marks are not known. */
    val EXP_040_TUPLE_FITS_SEVERAL = LanguageIssueDefinition("EXP-040", "Give the tuple types of the union different field names, or use a named data type for one of them (see 'Tuples' in the expressions documentation).")

    /** DP43a: a named type argument (a tuple field) on a type other than TupleType, or a TupleType with unnamed type arguments. */
    val EXP_041_TYPE_ARGUMENT_NAMED = LanguageIssueDefinition("EXP-041", "Name every type argument of 'TupleType' (its fields, 'TupleType<a: String>'), and no type argument of any other type (see 'Tuples' in the expressions documentation).")

    /** DP43a, D5a: a field marked 'ref' of a tuple type written in an expression whose type cannot be referred to. */
    val EXP_042_TUPLE_FIELD_REF_TYPE = LanguageIssueDefinition("EXP-042", "Mark 'ref' only a field whose type holds only objects to refer to: data, interface, value or singleton types, or collections or unions of them (see 'Tuples' in the expressions documentation).")

    /** B25-E check A1, F6: an 'idn' property, or a property of a value type, set in a creation block 'T() { p := e }': only the constructor sets it. */
    val EXP_043_CONSTRUCTOR_ONLY_PROPERTY = LanguageIssueDefinition("EXP-043", "Give it as a constructor argument, 'T(p := e)': only the constructor sets an 'idn' property or a property of a value type (see 'Setting properties' in the expressions documentation).")

    // ---- evaluation ----

    /** 'as' on a value that is not of the target type. */
    val EXP_101_CAST_FAILED = LanguageIssueDefinition("EXP-101", "Use 'as?' where the value may be of another type, it gives \$nothing, and keep the result nullable or filter out \$nothing (see 'Failed casts' in the expressions documentation).")

    /** '/' or '%' by zero. */
    val EXP_102_DIVISION_BY_ZERO = LanguageIssueDefinition("EXP-102", "Check the divisor first, e.g. 'd == 0 ? \$nothing : x / d' for a nullable result (see 'Partial operations' in the expressions documentation).")

    /** A List index that is out of range. */
    val EXP_103_INDEX_OUT_OF_RANGE = LanguageIssueDefinition("EXP-103", "Check the index against 'size' first (see 'Partial operations' in the expressions documentation).")

    /** 'first' or 'last' of an empty collection. The hint names the property. */
    val EXP_104_EMPTY_COLLECTION = LanguageIssueDefinition("EXP-104", null)

    /** A read of a 'ref' property whose reference is not resolved, and whose type is not nullable. The hint names the property. */
    val EXP_105_UNRESOLVED_REFERENCE = LanguageIssueDefinition("EXP-105", null)

    /** A read of a property that has no value, and whose type is not nullable. */
    val EXP_106_NO_VALUE = LanguageIssueDefinition("EXP-106", "Declare it nullable if it may have no value (see 'Nullable types' in the expressions documentation).")

    /** The type of an element of a created List or Map is not found. */
    val EXP_107_ELEMENT_TYPE_NOT_FOUND = LanguageIssueDefinition("EXP-107", null)

    /** An element of a created List does not conform to the List's element type. */
    val EXP_108_LIST_ELEMENT_TYPE = LanguageIssueDefinition("EXP-108", null)

    /** A value of a created Map does not conform to the Map's value type. */
    val EXP_109_MAP_VALUE_TYPE = LanguageIssueDefinition("EXP-109", null)

    /** An operator applied to values of types it is not defined for. */
    val EXP_110_OPERATOR_VALUE_TYPES = LanguageIssueDefinition("EXP-110", null)

    /** 'a - b' on Strings where 'b' is not a suffix of 'a'; the value is \$nothing. */
    val EXP_111_NOT_A_SUFFIX = LanguageIssueDefinition("EXP-111", null)

    /** '$self' where no '$self' value is given. */
    val EXP_112_NO_SELF = LanguageIssueDefinition("EXP-112", null)

    /** A special value ('$name') that is not given, and no property of '$self' has that name. */
    val EXP_113_NO_SPECIAL_VALUE = LanguageIssueDefinition("EXP-113", null)

    /** A name that is neither a value given to the evaluation nor a property of '$self'; the value is \$nothing. */
    val EXP_114_NO_ROOT_VALUE = LanguageIssueDefinition("EXP-114", null)

    /** 'toEnum' on a String that is not a literal of the enum type; the value is \$nothing. */
    val EXP_115_TO_ENUM_NO_LITERAL = LanguageIssueDefinition("EXP-115", null)

    /** More than one index value for a List or a Map. */
    val EXP_116_INDEX_COUNT = LanguageIssueDefinition("EXP-116", "Give one index value, e.g. 'l[0]'.")

    /** An index operation on a value that is not a List or a Map. */
    val EXP_117_NOT_INDEXABLE = LanguageIssueDefinition("EXP-117", null)

    /** A List index that is not an Integer. */
    val EXP_118_INDEX_NOT_INTEGER = LanguageIssueDefinition("EXP-118", null)

    /** The key or value type of a Map value is not found. */
    val EXP_119_MAP_TYPE_NOT_FOUND = LanguageIssueDefinition("EXP-119", null)

    /** A condition whose value is not a Boolean. */
    val EXP_120_CONDITION_VALUE_NOT_BOOLEAN = LanguageIssueDefinition("EXP-120", null)

    /** 'typeNamed' with the name of no type; the value is \$nothing. */
    val EXP_121_TYPE_NAMED_NOT_FOUND = LanguageIssueDefinition("EXP-121", null)

    /** An object is created of a type that is not a data type or value type. */
    val EXP_122_NOT_CREATABLE = LanguageIssueDefinition("EXP-122", null)

    /** No constructor of the type takes the arguments given (Q26: chosen by the argument names), or several do. */
    val EXP_123_CONSTRUCTOR_NOT_FOUND = LanguageIssueDefinition("EXP-123", "Give the arguments of one of the constructors listed in the message (see 'Which constructor' in the types documentation).")

    /** An arithmetic operation on Reals whose result is not finite (overflow, or an operand that is not finite). */
    val EXP_124_REAL_NOT_FINITE = LanguageIssueDefinition("EXP-124", "A Real is always finite: keep the values in range, or check them first (see 'Partial operations' in the expressions documentation).")

    /** C9a: an arithmetic operation on Integers whose result is outside the range of an Integer (64 bits). */
    val EXP_125_INTEGER_OVERFLOW = LanguageIssueDefinition("EXP-125", "An Integer has 64 bits: keep the values in range, or use Reals (see 'Partial operations' in the expressions documentation).")

    /** C11: 'm[k]' where the Map has no key equal to k. */
    val EXP_126_MAP_KEY_MISSING = LanguageIssueDefinition("EXP-126", "Use 'm.getOrNothing(k)' where the key may be missing, it gives \$nothing (see 'Partial operations' in the expressions documentation).")

    // ---- Kotlin objects ----

    /** R1: a Kotlin Set or Map read from a Kotlin object holds two elements (keys) that agl's '==' finds equal. */
    val EXP_127_KOTLIN_COLLECTION_MERGED_ON_READ = LanguageIssueDefinition("EXP-127", "agl compares objects by their 'idn' properties, or as the same object, not by Kotlin equals: make the Kotlin equals of the element class agree (see 'Equality' in the expressions documentation).")

    /** R1: storing an agl Set or Map into a Kotlin Set or Map property would merge elements (keys) that agl keeps apart. */
    val EXP_128_KOTLIN_COLLECTION_MERGED_ON_STORE = LanguageIssueDefinition("EXP-128", "agl compares objects by their 'idn' properties, or as the same object, not by Kotlin equals: make the Kotlin equals of the element class agree (see 'Equality' in the expressions documentation).")

    /** A mapping between a Kotlin object and its value failed. */
    val EXP_130_MAPPING_FAILED = LanguageIssueDefinition("EXP-130", null)

    /** A function with only a suspend binding is called by a non-suspending evaluation. */
    val EXP_131_SUSPEND_BINDING = LanguageIssueDefinition("EXP-131", null)

    /** Creating a Kotlin object gave null. */
    val EXP_132_CREATED_NULL = LanguageIssueDefinition("EXP-132", null)

    /** The object has no property of that name. */
    val EXP_133_PROPERTY_NOT_FOUND = LanguageIssueDefinition("EXP-133", null)

    /** A Tuple value that is not held as a Map. */
    val EXP_134_TUPLE_NOT_A_MAP = LanguageIssueDefinition("EXP-134", null)

    /** Reading a property of a Kotlin object gave null. */
    val EXP_135_PROPERTY_NULL = LanguageIssueDefinition("EXP-135", null)

    /** The value of a 'ref' property of a Kotlin object is neither the declared type nor a kotlinx Reference to it. */
    val EXP_136_REF_PROPERTY_VALUE = LanguageIssueDefinition("EXP-136", null)

    /** Reading a property of a Kotlin object threw an exception (the issue's data). */
    val EXP_137_PROPERTY_READ_FAILED = LanguageIssueDefinition("EXP-137", null)

    /** The type declares the property, but the Kotlin class of the object has no property of that name. */
    val EXP_138_PROPERTY_NOT_ON_CLASS = LanguageIssueDefinition("EXP-138", null)

    /** The arguments given to a method of a Kotlin object do not fit it. */
    val EXP_139_METHOD_ARGUMENTS = LanguageIssueDefinition("EXP-139", null)

    /** Calling a method of a Kotlin object threw an exception (the issue's data). */
    val EXP_140_METHOD_CALL_FAILED = LanguageIssueDefinition("EXP-140", null)

    /** The Kotlin object has no method of that name. */
    val EXP_141_METHOD_NOT_FOUND = LanguageIssueDefinition("EXP-141", null)

    /** Calling a method of a Kotlin object gave null. */
    val EXP_142_METHOD_NULL = LanguageIssueDefinition("EXP-142", null)

    /** A declared method has no execution (binding). */
    val EXP_143_NO_METHOD_EXECUTION = LanguageIssueDefinition("EXP-143", null)

    /** Calling a function threw an exception (the issue's data). */
    val EXP_144_FUNCTION_CALL_FAILED = LanguageIssueDefinition("EXP-144", null)

    /** Calling a function gave null. */
    val EXP_145_FUNCTION_NULL = LanguageIssueDefinition("EXP-145", null)

    /** A collection operation on a value that is not a collection of the expected kind. */
    val EXP_146_COLLECTION_OPERATION = LanguageIssueDefinition("EXP-146", null)

    /** A List index out of range when a List is read through its Kotlin object; the value is \$nothing. */
    val EXP_147_LIST_INDEX_OUT_OF_DOMAIN = LanguageIssueDefinition("EXP-147", null)

    /** D9a: a tuple value whose type marks a field 'ref' but which does not hold it as a marked field (e.g. a tuple from Kotlin in another form). */
    val EXP_148_TUPLE_WITHOUT_MARKS = LanguageIssueDefinition("EXP-148", "Give the tuple its marks: a tuple from Kotlin holds a kotlinx Reference at each field marked 'ref' and records the marks (see 'Tuples' in the expressions documentation).")

    /** Issue #84 (TE9, round-4 B6): a method without a body called on an object created by agl (not a Kotlin object). */
    val EXP_151_METHOD_WITHOUT_BODY = LanguageIssueDefinition("EXP-151", "Give the method a body ('fun m(x: T): R = e'), or create the object from a Kotlin class that implements it (see 'Defining expressions' in the types documentation).")

    /** Issue #84 (TE8): a derived property without a derivation read on an object created by agl (not a Kotlin object). */
    val EXP_152_DERIVED_WITHOUT_DERIVATION = LanguageIssueDefinition("EXP-152", "Give the property a derivation ('drv p: T = e'), or create the object from a Kotlin class that implements it (see 'Defining expressions' in the types documentation).")

    /** Issue #84 (TE6, TE10a): reading a derived property (or calling a method without parameters) of an object again while it is being read. */
    val EXP_153_MEMBER_REENTERED = LanguageIssueDefinition("EXP-153", "The derivation leads back to itself on the same object, so it would never end: compute it from other properties (see 'Defining expressions' in the types documentation).")

    /** Issue #84 (TE5, W15 iv): a 'val' that has an initialiser is assigned in a creation block, an asm-transform or an m2m rule. */
    val EXP_154_INITIALISED_VAL_SET = LanguageIssueDefinition("EXP-154", "Remove the assignment: the initialiser sets the property. To set it from outside, make it a 'var', or a constructor parameter without an initialiser (see 'Defining expressions' in the types documentation).")

    /** L2, F7: a modify clause or rule sets a property that the run-time type of the object declares derived, 'idn', an initialised 'val' (issue #84, TE5), or as a property of a value type. */
    val EXP_149_PROPERTY_NOT_SETTABLE = LanguageIssueDefinition("EXP-149", "Modify only objects whose type lets the property be set, e.g. name a narrower type in the clause ('u: T -> ...') (see 'Setting properties' in the expressions documentation).")

    /** Q5, F7: the store check, a value that does not fit the property's type in the run-time type of the object (a subtype may narrow a 'val'). */
    val EXP_150_STORE_CHECK = LanguageIssueDefinition("EXP-150", "Give a value of the property's type in the object's own type: a subtype may redefine a 'val' with a narrower type (see 'Setting properties' in the expressions documentation).")

    /** A write would change an association end that a key reads, after the object's constructor has ended (W16 c). */
    val EXP_155_END_READ_BY_KEY = LanguageIssueDefinition("EXP-155", "Set the end when the object is created, or let the key read something else (see 'Associations' in the types documentation).")
    /** identity design v5.1 rule 3: a property that the object's identity reads is written after the object was built (modify clause, m2m update, API). */
    val EXP_160_IDENTITY_PROPERTY_WRITTEN = LanguageIssueDefinition("EXP-160", "The property is part of the object's identity, which is fixed when the object is built: set it when creating the object, or make a new object (see 'Identity' in the references documentation).")
    /** identity design v5.1 rule 5: a Set, OrderedSet, Map key, groupBy or distinct meets two different objects that are '==' (a clash). */
    val EXP_162_PLACED_WHILE_REPLACED = LanguageIssueDefinition("EXP-162", "The object is being replaced; it is given back if the replacement is undone: build a new object for this place, or hold it by a 'ref' property (see 'Updating existing targets' in the m2m documentation).")

    val EXP_161_EQUAL_OBJECTS_MERGED = LanguageIssueDefinition("EXP-161", "Two different objects are '==' (equal identity), so agl would have to drop one: collect them in a List, give them a distinguishing identity, or use a 'value' type (see 'Identity' in the references documentation).")
    val EXP_156_OWNS_ITSELF = LanguageIssueDefinition("EXP-156", "An object cannot own itself: take it out of its owner first, or hold it by a 'ref' property (see 'Ownership' in the types documentation).")

    /** DP78a: a non-nullable single-valued association end that the step emptied, or on an object the step built, is empty at the end of the step. */
    val EXP_157_REQUIRED_END_EMPTY = LanguageIssueDefinition("EXP-157", "Give the end an object before the step ends, or make the end nullable (see 'Associations' in the types documentation).")

    /** Owned at most once (Part I, Def. Domains): an object would stand at two owned places ('cmp' properties or 'cmp' ends), or twice at one. */
    val EXP_158_OWNED_TWICE = LanguageIssueDefinition("EXP-158", "An object has one owner: take it out of its other owner first, create a new object for this place, or hold it by a 'ref' property (see 'Ownership' in the types documentation).")

    /** DP113a: at the end of a step, an object that stays in the result lost a part to an implicit move out of a temporary. */
    val EXP_159_PART_MOVED_AWAY = LanguageIssueDefinition("EXP-159", "A part was taken out of an object that is kept: build a new object for the second place, or hold the part there by a 'ref' property (see 'Moving out of a temporary' in the types documentation).")

    /** DP80a, Q27: while an expression only asks (a derivation, key, condition, predicate, m2m source template or check), an association-end write would change an object that existed before. */
    val EXP_163_CHANGED_WHILE_ASKING = LanguageIssueDefinition("EXP-163", "An expression that only asks (a derivation, a key, a condition, a predicate) must not change the model: build new objects that link only to each other, or move the change into a construction or an enforce step (see 'Asking does not change the model' in the expressions documentation).")
}
