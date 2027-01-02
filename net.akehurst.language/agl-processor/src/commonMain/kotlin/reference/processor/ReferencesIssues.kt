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
package net.akehurst.language.reference.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in a references definition, and when references of a sentence are scoped and resolved
 * (codes REF-nnn), each with its hint.
 * Each code is explained in 5_Documentation/issues/references.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object ReferencesIssues {
    // --- the references definition ---

    /** A namespace has two references definitions with the same name; the second is ignored. */
    val REF_001_NAMESPACE_DEFINED_TWICE = LanguageIssueDefinition("REF-001", "Rename one of the definitions, or merge them into one.")

    /** More than one 'scope T { }' block for the same type in a namespace. */
    val REF_002_DUPLICATE_SCOPE = LanguageIssueDefinition("REF-002", "Merge the blocks into one.")

    /** More than one 'in T { }' block for the same type in a namespace. */
    val REF_003_DUPLICATE_IN = LanguageIssueDefinition("REF-003", "Merge the blocks into one.")

    /** More than one 'type-union' with the same name in a namespace. */
    val REF_004_DUPLICATE_TYPE_UNION = LanguageIssueDefinition("REF-004", "Rename one of them, or merge them.")

    /** More than one 'global-prefix' in a namespace. */
    val REF_005_DUPLICATE_GLOBAL_PREFIX = LanguageIssueDefinition("REF-005", "Keep one 'global-prefix'.")

    /** An empty 'global-prefix'. */
    val REF_006_EMPTY_GLOBAL_PREFIX = LanguageIssueDefinition("REF-006", "Give a non-empty prefix, or remove the 'global-prefix'.")

    /** More than one 'globally-identify' for the same type in a namespace. */
    val REF_007_DUPLICATE_GLOBALLY_IDENTIFY = LanguageIssueDefinition("REF-007", "Keep one 'globally-identify' for the type.")

    /** A property name or a navigation was expected, e.g. after 'property'. */
    val REF_008_NOT_A_NAVIGATION = LanguageIssueDefinition("REF-008", "Write a property name, or a navigation such as 'a.b'.")

    /** In 'property p when { }' the 'else' option is not the last. */
    val REF_009_ELSE_NOT_LAST = LanguageIssueDefinition("REF-009", "Move the 'else' option to the end.")

    /** A namespace to import is not found. */
    val REF_010_IMPORT_NOT_FOUND = LanguageIssueDefinition("REF-010", "Check the qualified name of the imported namespace.")

    /** A type named in the references definition is not found. */
    val REF_011_TYPE_NOT_FOUND = LanguageIssueDefinition("REF-011", "Check the type name, and that its namespace is imported.")

    /** A type after 'refers-to' is not a data type or an interface. */
    val REF_012_REFERRED_TYPE_NOT_REFERABLE = LanguageIssueDefinition("REF-012", "Refer to a data type or an interface.")

    /** An identifying or scope expression reads a property that the type does not have. */
    val REF_013_PROPERTY_NOT_FOUND = LanguageIssueDefinition("REF-013", "Use a property of the type, or of one of its supertypes.")

    /** An identifying expression does not give a name (String), a name path (List<String>) or a ReferenceKey. */
    val REF_014_IDENTITY_TYPE = LanguageIssueDefinition("REF-014", "Make the expression give a String, a List<String> or a ReferenceKey.")

    /** More than one 'property' line for the same property in a block. */
    val REF_015_DUPLICATE_PROPERTY_LINE = LanguageIssueDefinition("REF-015", "Use one line: 'property p when { <condition> -> refers-to ... else -> refers-to ... }'.")

    /** A 'forall' expression does not give a collection or a single value. */
    val REF_016_FORALL_TYPE = LanguageIssueDefinition("REF-016", null)

    /** The of-type of a 'forall' is not a subtype of the type of the loop variable. */
    val REF_017_OF_TYPE_NOT_SUBTYPE = LanguageIssueDefinition("REF-017", "Use a subtype of the elements of the collection.")

    /** 'refers-to entry' is used for a type that is looked up through the identity index ('globally-identify'). */
    val REF_018_ENTRY_WITH_GLOBAL_IDENTIFIER = LanguageIssueDefinition("REF-018", "Use one of them.")

    /** 'else' is used where there is no 'from $previous...'; it is ignored. */
    val REF_019_ELSE_WITHOUT_FROM_PREVIOUS = LanguageIssueDefinition("REF-019", "Remove the 'else'.")

    /** The referring property is not found. */
    val REF_020_REFERRING_PROPERTY_NOT_FOUND = LanguageIssueDefinition("REF-020", "Check the property name, or the navigation to it.")

    /** The referring property is not declared 'ref' in the types. */
    val REF_021_REFERRING_PROPERTY_NOT_REF = LanguageIssueDefinition("REF-021", "Declare the property 'ref' in the types definition.")

    /** 'from' is used for a type that is looked up through the identity index ('globally-identify'). */
    val REF_022_GLOBAL_IDENTIFIER_WITH_FROM = LanguageIssueDefinition("REF-022", "Remove the 'from': a global identity is not looked up in scopes.")

    /** No longer reported (identity design v5.1 rule 9): was 'by global-identifier' for a type without 'globally-identify'; see REF-072, REF-073. */
    val REF_023_NO_GLOBAL_IDENTITY = LanguageIssueDefinition("REF-023", "Add a 'globally-identify' for the type or one of its supertypes.")

    /** A global identity used to look up references reads a reference. */
    val REF_024_GLOBAL_IDENTITY_READS_REFERENCE = LanguageIssueDefinition("REF-024", "Read the written name of the reference with '&p.reference' instead.")

    /** A 'type-union' uses itself. */
    val REF_025_TYPE_UNION_CYCLE = LanguageIssueDefinition("REF-025", "Remove the cycle.")

    // --- scoping and resolving the references of a sentence ---

    /** No sentence context was given, so references are not built, checked or resolved. */
    val REF_026_NO_CONTEXT = LanguageIssueDefinition("REF-026", "Give a sentence context in the semantic analysis options, or switch semantic analysis off.")

    /** A semantic analysis option switches a step off (information). */
    val REF_027_STEP_SWITCHED_OFF = LanguageIssueDefinition("REF-027", null)

    /** The language has no references definition, so no references are checked or resolved (information). */
    val REF_028_NO_REFERENCES_DEFINITION = LanguageIssueDefinition("REF-028", null)

    /** The scope of a sentence is not found, so its references are not resolved (information). */
    val REF_029_SENTENCE_SCOPE_NOT_FOUND = LanguageIssueDefinition("REF-029", null)

    /** An identifying value is not a name (String) or a name path (List<String>). */
    val REF_030_IDENTIFYING_VALUE = LanguageIssueDefinition("REF-030", "Make the identifying expression give a String or a List<String> for this element.")

    /** A child scope or a local reference cannot be made for an element. */
    val REF_031_CANNOT_CREATE_SCOPE = LanguageIssueDefinition("REF-031", null)

    /** An element is identified with a name that already exists in the scope. */
    val REF_032_ALREADY_IN_SCOPE = LanguageIssueDefinition("REF-032", "Give the elements different names.")

    /** More than one identifying or global identifying expression applies to a type. */
    val REF_033_AMBIGUOUS_IDENTITY = LanguageIssueDefinition("REF-033", "Make one definition apply, e.g. by naming the type itself rather than two of its supertypes.")

    /** Two elements have the same global identity. */
    val REF_034_DUPLICATE_GLOBAL_IDENTITY = LanguageIssueDefinition("REF-034", "Give the elements different identities.")

    /** Evaluating an identifying expression failed. */
    val REF_035_IDENTITY_EVALUATION = LanguageIssueDefinition("REF-035", null)

    /** A referring value is not a name (String) or a name path (List<String>). */
    val REF_036_REFERRING_VALUE = LanguageIssueDefinition("REF-036", null)

    /** A reference is not resolved: no element of the referred-to type(s) has that name in the scope. */
    val REF_037_NOT_RESOLVED = LanguageIssueDefinition("REF-037", "Check the name, that the element is defined, and that it is visible from here (scopes, imports).")

    /** More than one element matches a reference. */
    val REF_038_AMBIGUOUS_REFERENCE = LanguageIssueDefinition("REF-038", "Qualify the name, or give the elements different names.")

    /** The referred-to element is not an element of the model. */
    val REF_039_TARGET_NOT_ELEMENT = LanguageIssueDefinition("REF-039", null)

    /** A required reference of an object is not set. */
    val REF_040_REQUIRED_REFERENCE_NOT_SET = LanguageIssueDefinition("REF-040", null)

    /** The target of a reference cannot be set in the object. */
    val REF_041_CANNOT_SET_TARGET = LanguageIssueDefinition("REF-041", null)

    /** An element named in 'inherit named' is not found; nothing is inherited from it. */
    val REF_042_INHERIT_NAMED_NOT_FOUND = LanguageIssueDefinition("REF-042", "Check the name of the element to inherit from.")

    /** In 'from <navigation>', the result is not an element, or has no scope. */
    val REF_043_FROM_NAVIGATION = LanguageIssueDefinition("REF-043", null)

    /** The type of a 'forall' expression cannot be determined, so its references are not type checked. */
    val REF_044_FORALL_TYPE_UNKNOWN = LanguageIssueDefinition("REF-044", null)

    /** A type named in an identifying expression ('as', 'as?', 'is') is not found. */
    val REF_045_TYPE_IN_EXPRESSION_NOT_FOUND = LanguageIssueDefinition("REF-045", "Check the type name, and that its namespace is imported.")

    /** In 'identify T by e as A | b', 'b' is read as a second alternative of the union type 'A | b', but is not a type. */
    val REF_046_UNION_ALTERNATIVE_NOT_A_TYPE = LanguageIssueDefinition("REF-046", "To separate identifying expressions, write (e as A) | b.")

    /** R7b: a 'refer-to' expression reads the object's own '$identity' (an identity line that reads '$identity' is REF-064). */
    val REF_047_OWN_IDENTITY_USED = LanguageIssueDefinition("REF-047", "Use the object's properties, or the '\$identity' of another object such as its owner (see 'Identity' in the references documentation).")

    /** identity design rule 3: identities that hold each other's objects in a circle (by type); those objects have no identity. */
    val REF_048_IDENTITY_CYCLE = LanguageIssueDefinition("REF-048", "Break the circle: let one of the identities read a value of the other object, such as its name (see 'Identity' in the references documentation).")

    /** DP15 C5: the element found for a reference is not of the type the reference was made for, e.g. '&{ 'a' : Item }' finds an 'Other'. */
    val REF_049_TARGET_NOT_OF_RECORDED_TYPE = LanguageIssueDefinition("REF-049", "Give the reference the type of the element it should find, or rename the elements so that the name finds one of that type (see 'References' in the expressions documentation).")

    /** DP44a: a 'property' navigation ends at a field of a tuple that is not marked 'ref', e.g. 'property link.n refers-to Item' with 'link: TupleType<ref dest: Item, n: Integer>'. */
    val REF_050_TUPLE_FIELD_NOT_REF = LanguageIssueDefinition("REF-050", "Mark the field 'ref' in the tuple type, e.g. 'TupleType<ref dest: Item>' (see 'Tuple fields' in the references documentation).")

    /** DP44a: an asm-transform gives a name to a field marked 'ref' of a tuple ('link := tuple { &dest := n }') but no references rule covers the field (warning). */
    val REF_051_TUPLE_FIELD_NO_RULE = LanguageIssueDefinition("REF-051", "Add a 'property' line whose navigation ends at the field, e.g. 'in Rule { property link.dest refers-to Item }' (see 'Tuple fields' in the references documentation).")

    /** DP44a: a reference in a field marked 'ref' of a tuple is not resolved, because no references rule covers the field. */
    val REF_052_TUPLE_FIELD_REFERENCE_NO_RULE = LanguageIssueDefinition("REF-052", "Add a 'property' line whose navigation ends at the field, e.g. 'in Rule { property link.dest refers-to Item }' (see 'Tuple fields' in the references documentation).")

    /** DP45b, D7d: the key of an object, set at resolution, cannot be set: a reference it holds is not resolved, or reading it fails. */
    val REF_053_KEY_NOT_SET = LanguageIssueDefinition("REF-053", "Resolve the object's references, or make its derived 'idn' readable once they are resolved (see 'Keys' in the types documentation).")

    /** DP75a: names resolved at association ends would give a single-valued end two different objects; nothing is linked for them */
    val REF_054_END_CONFLICT = LanguageIssueDefinition("REF-054", "Give the single-valued end one object: remove one of the names, or make the end a collection (see 'Associations' in the types documentation).")

    /** DP75a, W16 (c): a name resolved at an association end would change an end that the key of the other object reads */
    val REF_055_END_READ_BY_KEY = LanguageIssueDefinition("REF-055", "Set that end when the object is created, or let its key read something else (see 'Associations' in the types documentation).")

    /** DP75a, G1: a name resolved at an association end would give an object a second owner, or make an object own itself */
    /** DP85a, DP87a: at the end of a step, an object of the domain holds (by a reference made from an object, or a link) an object with no owner in the domain */
    val REF_057_HELD_OUTSIDE_DOMAIN = LanguageIssueDefinition("REF-057", "Give the object an owner in the sentence (a 'cmp' property), or refer to it by name (see 'Domains' in the references documentation).")

    /** A lookup property of a value held in the domain finds nothing at the end of a step (identity rule 10 (i), value lookups). Reported once per place. */
    val REF_058_LOOKUP_FINDS_NOTHING = LanguageIssueDefinition("REF-058", "Check the name and its context, or add the object it should find (see 'Lookup properties' in the types documentation).")

    /** A lookup property finds several objects, or its context names several objects (identity rule 9, value lookups). */
    val REF_059_LOOKUP_FINDS_SEVERAL = LanguageIssueDefinition("REF-059", "Make the names distinct, or use a 'scope' block so that only one can be seen (see 'Lookup properties' in the types documentation).")

    val REF_056_END_OWNERSHIP = LanguageIssueDefinition("REF-056", "An object has at most one owner and never owns itself: take it out of its other owner, or hold it by 'ref' at both ends (see 'Ownership' in the types documentation).")
    // --- identity design v5.1 (31 December 2026), Part C; REF-060 onwards ---

    /** rule 1: an identity ('identify', 'globally-identify') on a 'value' type or a singleton. */
    val REF_060_IDENTITY_ON_VALUE_TYPE = LanguageIssueDefinition("REF-060", "Use content equality: values of a 'value' type compare by their content (see 'Identity' in the references documentation).")

    /** rule 1: 'idn' properties and an identity line whose expression is not exactly those properties. */
    val REF_061_IDN_AND_LINE_DIFFER = LanguageIssueDefinition("REF-061", "Write one of them: the 'idn' properties, or the line (see 'Identity' in the references documentation).")

    /** rule 1: a type inherits different identity definitions from two supertypes and declares none. */
    val REF_062_TWO_SUPERTYPE_IDENTITIES = LanguageIssueDefinition("REF-062", "Declare an identity on the type itself (see 'Identity' in the references documentation).")

    /** rule 1: one type is identified by different expressions (in several 'scope' blocks, or by 'identify' and 'globally-identify'). */
    val REF_063_DIFFERENT_IDENTITY_EXPRESSIONS = LanguageIssueDefinition("REF-063", "Use one expression per type (see 'Identity' in the references documentation).")

    /** rule 3: an identity reads '$owner', '$container', '$identity', '$qualifiedIdentity', '$qualifiedPath' or a reference itself ('&p'). */
    val REF_064_IDENTITY_READS_FORBIDDEN = LanguageIssueDefinition("REF-064", "Read a 'val' set when the object is built, or 'target.name' instead of '&target' (see 'Identity' in the references documentation).")

    /** rule 3: an identity reads an association-owned end. */
    val REF_065_IDENTITY_READS_ASSOCIATION_END = LanguageIssueDefinition("REF-065", "Read a class-owned end set when the object is built (see 'Identity' in the references documentation).")

    /** rule 3: an identity of a supplied (not grammar-made) type reads a property that is not 'val'. */
    val REF_066_IDENTITY_READS_VAR = LanguageIssueDefinition("REF-066", "Make the property 'val': it is part of the identity and cannot change after the object is built (see 'Identity' in the references documentation).")

    /** rule 3, DP101a: an identity line in an extending language makes a grammar property 'val' that the replaced type has as 'var'. */
    val REF_067_IDENTITY_VAL_OVER_INHERITED_VAR = LanguageIssueDefinition("REF-067", "Put the 'identify' line in the base language's references file (see 'Identity' in the references documentation).")

    /** rule 3: an identity holds an object that its own object contains. */
    val REF_068_IDENTITY_HOLDS_CONTAINED = LanguageIssueDefinition("REF-068", "Read a value of the contained object instead, such as its name (see 'Identity' in the references documentation).")

    /** rule 2: a 'globally-identify' value that can be '$nothing'. */
    val REF_069_GLOBAL_IDENTITY_NULLABLE = LanguageIssueDefinition("REF-069", "Read non-null properties, or give a default (see 'Identity' in the references documentation).")

    /** rule 2 (WARNING): an identity holds an object that has an identity. */
    val REF_070_IDENTITY_HOLDS_IDENTIFIED = LanguageIssueDefinition("REF-070", "Read its name instead of the object (see 'Identity' in the references documentation).")

    /** rule 2 (WARNING): a part of an identity can be '$nothing'; the object then has no identity. */
    val REF_071_IDENTITY_NULLABLE_PART = LanguageIssueDefinition("REF-071", "Give the property a default, or read a non-null one (see 'Identity' in the references documentation).")

    /** rule 9: 'refers-to T' where neither T nor a subtype has an identity or a 'refer-to' line. */
    val REF_072_REFERS_TO_WITHOUT_NAME = LanguageIssueDefinition("REF-072", "Write 'identify T by ..' or 'refer-to T by ..' (see 'Lookup' in the references documentation).")

    /** rule 9: 'refers-to T' (no 'by') finds T by its identity, but that identity is not exactly one String, or reads a reference. */
    val REF_073_REFERS_TO_IDENTITY_NOT_A_NAME = LanguageIssueDefinition("REF-073", "Write 'refer-to T by name' (see 'Lookup' in the references documentation).")

    /** rule 9 (WARNING): a subtype's own identity, searched by 'refers-to T', is not exactly one String; its objects are not found by it. */
    val REF_074_REFERS_TO_SUBTYPE_IDENTITY_NOT_A_NAME = LanguageIssueDefinition("REF-074", "Write a 'refer-to' line for the subtype (see 'Lookup' in the references documentation).")

    /** rule 9: 'refers-to T by e' where 'e' does not give a String. */
    val REF_075_REFERS_TO_BY_NOT_STRING = LanguageIssueDefinition("REF-075", "Let 'e' give the name the reference is written with, a String (see 'Lookup' in the references documentation).")

    /** identity rule 5, rule 10 (iv) (DP98a, DP104a): at the end of a step a stored Set or OrderedSet holds two different objects that are '=='; it keeps both, reading it is an error. */
    val REF_076_STORED_SET_CLASH = LanguageIssueDefinition("REF-076", "Two different objects in the Set are '==' (equal identity): hold them in a List, give them a distinguishing identity, or use a 'value' type (see 'Identity' in the references documentation).")

    /** identity rule 7 (Part D): two different objects of one domain have equal qualified identities (only the outermost pair is reported), unless their type is shared (rule 8). */
    val REF_077_DUPLICATE_IDENTITY = LanguageIssueDefinition("REF-077", "Make the identity or its parent distinguish them (see 'Identity' in the references documentation).")

    /**
     * DP82a: a sentence parsed again or dropped released its old objects, and an object of another sentence held one of them, without a written
     * name, at a place that cannot be left empty (a non-nullable single property): the place now holds nothing. Reported with the holder.
     */
    val REF_078_RELEASED_REQUIRED_PLACE = LanguageIssueDefinition("REF-078", "Refer to the object by name, so that it is found again in the new sentence, or make the property nullable (see 'Domains' in the references documentation).")

    /** W9 (Q32, David 2 January 2027): an identity expression, or an agl method body it calls, creates an object of a type that is not a 'value' type. */
    val REF_079_IDENTITY_CREATES_DATA_OBJECT = LanguageIssueDefinition("REF-079", "An identity must equal itself when computed again; use a value type (see 'Identity' in the references documentation).")

    // --- references definitions that extend others (q29b) ---

    /** A references definition named after ':' is found neither in the same text nor among the registered languages. */
    val REF_080_EXTENDED_NOT_FOUND = LanguageIssueDefinition("REF-080", "Check the qualified name, and that the language defining it is registered (see 'Extending references definitions' in the references documentation).")

    /** A references definition named after ':' is found more than once (in the text and in the registry, or in two registered languages). */
    val REF_081_EXTENDED_AMBIGUOUS = LanguageIssueDefinition("REF-081", "Give the definitions different qualified names (see 'Extending references definitions' in the references documentation).")

    /** A references definition extends itself, directly or through others. */
    val REF_082_EXTENDS_ITSELF = LanguageIssueDefinition("REF-082", "Remove one of the extensions that make the cycle (see 'Extending references definitions' in the references documentation).")

    /** A line has the key of an inherited line but is not marked 'override'. */
    val REF_083_INHERITED_LINE_NOT_OVERRIDDEN = LanguageIssueDefinition("REF-083", "Mark the line 'override' to replace the inherited one (see 'Extending references definitions' in the references documentation).")

    /** A line marked 'override' replaces no inherited line. */
    val REF_084_OVERRIDE_NOTHING = LanguageIssueDefinition("REF-084", "Remove 'override' (see 'Extending references definitions' in the references documentation).")

    /** Two extended references definitions give different lines with the same key, and no own 'override' line replaces them. */
    val REF_085_INHERITED_CONFLICT = LanguageIssueDefinition("REF-085", "Write an 'override' line with that key (see 'Extending references definitions' in the references documentation).")

    /** 'override' is written on a whole 'scope' or 'in' block, or on a line that has no key. */
    val REF_086_OVERRIDE_NOT_ON_A_LINE = LanguageIssueDefinition("REF-086", "Put 'override' on the single lines that replace inherited ones (see 'Extending references definitions' in the references documentation).")

    /** (WARNING) DP120a: a new line takes over, for a type of an extended language, from an inherited line with another key. */
    val REF_087_TAKES_OVER_INHERITED = LanguageIssueDefinition("REF-087", "Mark the line 'override' if it is meant (see 'Extending references definitions' in the references documentation).")

    /** V1: a line gives a target to a property of a type of an extended language that is not a 'ref' property of a wide enough type. */
    val REF_088_SHARED_PROPERTY_TARGET = LanguageIssueDefinition("REF-088", "Make the property 'ref', of a type the targets conform to, in the base language (see 'Extending references definitions' in the references documentation).")

    /** The target references definition named in the configuration ('crossReference:' in language.agl-opt) is not found. */
    val REF_089_TARGET_NOT_FOUND = LanguageIssueDefinition("REF-089", "Name a references definition of the language's references text (see 'Extending references definitions' in the references documentation).")

    /** A references definition extends one that has errors, so it has no lines. */
    val REF_090_EXTENDS_DEFINITION_WITH_ERRORS = LanguageIssueDefinition("REF-090", "Correct the errors of the extended definition first (see 'Extending references definitions' in the references documentation).")

    /** A types namespace of an extended references definition (of another language) is also defined by this language, with other types. */
    val REF_091_SHARED_TYPES_NAMESPACE_CLASH = LanguageIssueDefinition("REF-091", "Remove this language's copy of the namespace: the extended language's types are shared (see 'Extending references definitions' in the references documentation).")

    /** Two lines of one references definition have the same key. */
    val REF_092_TWO_LINES_ONE_KEY = LanguageIssueDefinition("REF-092", "Remove one of them, or merge them (see 'Extending references definitions' in the references documentation).")
}
