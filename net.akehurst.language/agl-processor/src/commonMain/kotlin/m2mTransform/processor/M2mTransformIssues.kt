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
package net.akehurst.language.m2mTransform.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in an m2m transform definition (codes M2M-001..) and when a transform is run (M2M-101..), each with its hint.
 * An issue found in an expression of a rule keeps the code and hint of that expression issue (EXP-nnn).
 * Each code is explained in 5_Documentation/issues/m2m-transform.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object M2mTransformIssues {
    /** Semantic analysis without a sentence context. */
    val M2M_001_NO_CONTEXT = LanguageIssueDefinition("M2M-001", "Give a sentence context in the semantic analysis options, or switch semantic analysis off.")

    /** The types domain of a domain parameter is not in the sentence context. */
    val M2M_002_DOMAIN_NOT_FOUND = LanguageIssueDefinition("M2M-002", "Add the types domain to the sentence context, or correct the name.")

    /** The name given for a domain parameter is in the sentence context, but is not a types domain. */
    val M2M_003_DOMAIN_NOT_TYPES = LanguageIssueDefinition("M2M-003", null)

    /** A rule extends a rule that is not found. */
    val M2M_004_EXTENDED_RULE_NOT_FOUND = LanguageIssueDefinition("M2M-004", "Check the name of the extended rule.")

    /** A rule uses a domain that is not a domain parameter of its transform. */
    val M2M_005_DOMAIN_NOT_PARAMETER = LanguageIssueDefinition("M2M-005", "Use one of the domains listed in the message, or add a domain parameter to the transform.")

    /** A namespace defines two transforms of the same name. */
    val M2M_006_DUPLICATE_TRANSFORM = LanguageIssueDefinition("M2M-006", "Rename one of them, or merge them.")

    /** A property template names a property that the type does not have. */
    val M2M_007_TEMPLATE_NO_PROPERTY = LanguageIssueDefinition("M2M-007", "Use one of the properties listed in the message.")

    /** '&p == ...' for a property that is not declared 'ref'. */
    val M2M_008_REF_TEMPLATE_NOT_REF = LanguageIssueDefinition("M2M-008", "Write the template without '&'.")

    /** '&p == ...' with an object template. */
    val M2M_009_REF_TEMPLATE_OBJECT = LanguageIssueDefinition("M2M-009", "Write the template without '&' to match the referred object.")

    /** The type of an object to create is not in the domains of the transform. */
    val M2M_010_CREATE_TYPE_NOT_FOUND = LanguageIssueDefinition("M2M-010", null)

    /** A property assignment of a created object names a property that the type does not have. */
    val M2M_011_ASSIGN_NO_PROPERTY = LanguageIssueDefinition("M2M-011", "Use one of the properties listed in the message.")

    /** A variable is used but never bound. */
    val M2M_012_UNBOUND_VARIABLE = LanguageIssueDefinition("M2M-012", "Bind it in a template (e.g. 'name == v'), as a rule parameter, or with a 'when' or 'where' call.")

    /** A value for a target object is, or holds, an object of a source domain. */
    val M2M_013_SOURCE_OBJECT_IN_TARGET = LanguageIssueDefinition("M2M-013", "Create target objects instead, e.g. with 'map'.")

    /** A value whose type does not conform to the type it is given to. */
    val M2M_014_VALUE_TYPE = LanguageIssueDefinition("M2M-014", null)

    /** A relation cannot be enforced towards a domain. */
    val M2M_015_NOT_ENFORCEABLE = LanguageIssueDefinition("M2M-015", null)

    /** A 'when' or 'where' clause calls a rule that is not found. */
    val M2M_016_CALLED_RULE_NOT_FOUND = LanguageIssueDefinition("M2M-016", "Check the name of the called rule.")

    /** A rule call gives a domain that the called rule does not have. */
    val M2M_017_CALLED_RULE_NO_DOMAIN = LanguageIssueDefinition("M2M-017", null)

    /** A rule call gives a parameter that the called rule does not have. */
    val M2M_018_CALLED_RULE_NO_PARAMETER = LanguageIssueDefinition("M2M-018", null)

    /** A transform extends a transform that is not found. */
    val M2M_019_EXTENDED_TRANSFORM_NOT_FOUND = LanguageIssueDefinition("M2M-019", "Check the name, or add the extended transform to the sentence context.")

    /** A rule inherited from another transform uses a type that is not in the domains of the extending transform. */
    val M2M_020_LIBRARY_RULE_TYPE = LanguageIssueDefinition("M2M-020", null)

    /** A rule inherited from another transform uses a property that the type of the extending transform's domain does not have. */
    val M2M_021_LIBRARY_RULE_PROPERTY = LanguageIssueDefinition("M2M-021", null)

    /** A rule inherited from another transform uses a property whose type in the extending transform's domain does not conform. */
    val M2M_022_LIBRARY_RULE_PROPERTY_TYPE = LanguageIssueDefinition("M2M-022", null)

    /** An object template has more than one template for a property. */
    val M2M_023_DUPLICATE_PROPERTY_TEMPLATE = LanguageIssueDefinition("M2M-023", "Combine them into one template.")

    /** A rule call gives a parameter more than once. */
    val M2M_024_DUPLICATE_RULE_ARGUMENT = LanguageIssueDefinition("M2M-024", "Give each parameter once.")

    /** A rule call gives a domain more than once. */
    val M2M_025_DUPLICATE_DOMAIN_ARGUMENT = LanguageIssueDefinition("M2M-025", "Give each domain once.")

    /** A transform has a domain parameter more than once. */
    val M2M_026_DUPLICATE_DOMAIN_PARAMETER = LanguageIssueDefinition("M2M-026", "Rename or remove one of them.")

    /** A transform defines two rules of the same name. */
    val M2M_027_DUPLICATE_RULE = LanguageIssueDefinition("M2M-027", "Rename one of them, or merge them.")

    /** A rule declares a parameter more than once. */
    val M2M_028_DUPLICATE_RULE_PARAMETER = LanguageIssueDefinition("M2M-028", "Rename or remove one of them.")

    /** A rule gives a domain more than once. */
    val M2M_029_DUPLICATE_RULE_DOMAIN = LanguageIssueDefinition("M2M-029", "Give each domain once.")

    /** A rule declares a pivot more than once. */
    val M2M_030_DUPLICATE_PIVOT = LanguageIssueDefinition("M2M-030", "Rename or remove one of them.")

    /** A transform-test has a domain parameter more than once. */
    val M2M_031_DUPLICATE_TEST_DOMAIN = LanguageIssueDefinition("M2M-031", "Rename or remove one of them.")

    /** A transform-test has two test-cases of the same name. */
    val M2M_032_DUPLICATE_TEST_CASE = LanguageIssueDefinition("M2M-032", "Rename one of them.")

    /** A test-case gives a domain more than once. */
    val M2M_033_DUPLICATE_TEST_CASE_DOMAIN = LanguageIssueDefinition("M2M-033", "Give each domain once.")

    /** A transform extends itself, directly or through others. */
    val M2M_034_EXTENDS_ITSELF = LanguageIssueDefinition("M2M-034", "Remove one of the 'extends' that make the cycle.")

    /** A transform extends a transform with different domains. */
    val M2M_035_EXTENDS_DOMAINS_DIFFER = LanguageIssueDefinition("M2M-035", "Give the transform the same domain parameters as the one it extends.")

    /** A rule is marked 'override', but no rule of that name is inherited. */
    val M2M_036_OVERRIDE_NOTHING = LanguageIssueDefinition("M2M-036", "Remove 'override', or correct the rule name.")

    /** A rule replaces an inherited rule of the same name without 'override'. */
    val M2M_037_OVERRIDE_MISSING = LanguageIssueDefinition("M2M-037", "Mark the rule 'override', or rename it.")

    /** A property template '&p == ...' or 'p == ...' with a value of the wrong sort for a 'ref' property (see the message). */
    val M2M_038_TEMPLATE_REFERENCE_VALUE = LanguageIssueDefinition("M2M-038", null)

    /** 'when' or 'where' in a table rule. */
    val M2M_039_TABLE_WHEN_WHERE = LanguageIssueDefinition("M2M-039", "Write the rule as a relation or mapping to use 'when' or 'where'.")

    /** A namespace defines two transform-tests of the same name. */
    val M2M_040_DUPLICATE_TRANSFORM_TEST = LanguageIssueDefinition("M2M-040", "Rename one of them, or merge them.")

    /** A segment of a collection template with ',', '&' or '|' is given by more than one 'where' call. */
    val M2M_041_SEGMENT_SEVERAL_CALLS = LanguageIssueDefinition("M2M-041", "Give each call its own segment, e.g. '[ a:... & b:... ]', so the template says how the parts combine.")

    /** ',' (concatenation) between parts of a template on an unordered collection (Set, Bag, Collection). */
    val M2M_042_CONCATENATION_UNORDERED = LanguageIssueDefinition("M2M-042", "Use '&' (partition) or '|' (union): an unordered collection has no order to concatenate in.")

    /** Two parts side by side in a concatenation whose split cannot be determined (segments not given by a 'where' call). */
    val M2M_043_UNDETERMINED_SPLIT = LanguageIssueDefinition("M2M-043", "Give the segments to 'where' calls, or put a member template between them.")

    /** More than one part of an '&' or '|' group can hold the remaining elements (unguided segments). */
    val M2M_044_SEVERAL_REMAINDERS = LanguageIssueDefinition("M2M-044", "Keep one remainder segment ('...') in the group.")

    /** Two parts of a ',' or '&' combination are given by calls whose templates can match the same element. */
    val M2M_045_PARTS_MAY_OVERLAP = LanguageIssueDefinition("M2M-045", "Make the called rules' templates exclusive (e.g. different literal values of a property), or use '|' if an element may be in both parts.")

    /** The called rule's domain type does not conform to the element type of the collection the segment is in. */
    val M2M_046_SEGMENT_ELEMENT_TYPE = LanguageIssueDefinition("M2M-046", "Call a rule whose domain type is the collection's element type, or a subtype of it.")

    /** A segment of a collection template with ',', '&' or '|' is given by a 'relate' or 'map' call that is not 'all'. */
    val M2M_047_SEGMENT_CALL_NOT_ALL = LanguageIssueDefinition("M2M-047", "Use 'relate all' or 'map all': a segment holds a list of elements.")

    /** A simple type name is the name of types in more than one namespace (those named by 'import-types', else those of the types domain). */
    val M2M_048_AMBIGUOUS_TYPE_NAME = LanguageIssueDefinition("M2M-048", "Write the qualified name of the type, or name only one of its namespaces with 'import-types'.")

    /** No longer reported (DP60a, David 30 Dec 2026): a constructing side now accepts its type with its literal values. The number is not reused. */
    val M2M_049_SEGMENT_ONLY_CONSTRUCTED = LanguageIssueDefinition("M2M-049", "Add a rule the other way, with a template for this side, that extends the called rule; or accept that this direction cannot be checked.")

    /** R3d: the bounds of an 'all[min..max]' call are not valid (min below 0, max below min or 0). */
    val M2M_050_CALL_BOUNDS = LanguageIssueDefinition("M2M-050", "Write the bounds as [min..max] with 0 <= min <= max and max >= 1, or [min..*] (see 'Bounded collection calls' in the m2m documentation).")

    /** C18a: a table row is never used towards a domain, as an earlier row has the same (literal) values for the other domains. */
    val M2M_051_TABLE_ROW_NEVER_USED = LanguageIssueDefinition("M2M-051", "Remove the row, or change its values; the first row with the source values wins (see 'Tables' in the m2m documentation).")

    /** B23a: a rule that extends another omits a property template of the extended rule's template; that part is not checked or applied where the extending rule is chosen. */
    val M2M_052_SUBRULE_OMITS_BASE_TEMPLATE = LanguageIssueDefinition("M2M-052", "Repeat the property template in the extending rule, or extend an abstract rule (see 'Extending rules' in the m2m documentation).")

    /** C3a: two member templates of one '&' or '|' group can match the same element; every split is tried, each one that matches is a binding. */
    val M2M_053_MEMBERS_MAY_OVERLAP = LanguageIssueDefinition("M2M-053", "Make the member templates exclusive (e.g. different literal values of a property) if only one split is meant (see 'Members in & and |' in the m2m documentation).")

    /** A6 (Boolean 'when', David 28 Dec 2026): a 'related'/'mapped' call only as operand of 'and', 'or', 'not' or parentheses in a 'when' */
    val M2M_054_CALL_POSITION = LanguageIssueDefinition("M2M-054", "Combine the call with other conditions only by 'and', 'or', 'not' and parentheses, in a 'when' (see 'Boolean when' in the m2m documentation).")

    /** A3/B3/B4 (Boolean 'when', David 28 Dec 2026): 'when' clauses that depend on each other through 'not' or the choice of an extending rule */
    val M2M_055_WHEN_CYCLE_THROUGH_NOT = LanguageIssueDefinition("M2M-055", "Make sure no binding can wait on its own answer through 'not': e.g. the rules only ask about objects of other levels (see 'Boolean when' in the m2m documentation).")

    /** A 'when' reached through 'where' calls a rule that the same 'where' tree also calls, not on the way down to it (nested waits, 28 Dec 2026). */
    val M2M_056_WHEN_CALL_INSIDE_OWN_UNIT = LanguageIssueDefinition("M2M-056", "Ask only about bindings outside the unit, or about the rules on the way down that called it; move the condition to the 'when' of the calling rule otherwise (see 'Waiting' in the m2m documentation).")

    // ---- running a transform ----

    /** The type of a domain of a rule is not resolved; the rule is not run. */
    val M2M_101_DOMAIN_TYPE_NOT_RESOLVED = LanguageIssueDefinition("M2M-101", null)

    /** The direction asked for is not a domain of the transform. */
    val M2M_102_NOT_A_DIRECTION = LanguageIssueDefinition("M2M-102", "Give one of the transform's domain names as the direction.")

    /** The type of an object template is not resolved. */
    val M2M_103_TEMPLATE_TYPE_NOT_RESOLVED = LanguageIssueDefinition("M2M-103", null)

    /** An object template whose type is not a data type or value type. */
    val M2M_104_NOT_CREATABLE = LanguageIssueDefinition("M2M-104", null)

    /** A collection template matched against an existing collection (not supported yet). */
    val M2M_105_COLLECTION_MATCH_UNSUPPORTED = LanguageIssueDefinition("M2M-105", null)

    /** An unnamed element of a collection template with property templates (not supported yet). */
    val M2M_106_UNNAMED_ELEMENT_UNSUPPORTED = LanguageIssueDefinition("M2M-106", "Name the element.")

    /** An element of a collection is matched by more than one part of a ',' or '&' combination of the template. */
    val M2M_107_ELEMENT_IN_SEVERAL_PARTS = LanguageIssueDefinition("M2M-107", "Make the called rules' templates exclusive, or use '|' if an element may be in several parts.")

    /** MT-Q35: in a check, the 'when' of a relation uses a variable that has no value in the direction checked; the relation is skipped there. */
    val M2M_108_NOT_CHECKABLE = LanguageIssueDefinition("M2M-108", "In the 'when', use only values of the other domains, or check only the directions where it can be evaluated.")

    /** C2a: the source values of a call do not match the called rule's source templates; they are skipped (in check and enforce). */
    val M2M_109_SOURCE_NOT_MATCHED = LanguageIssueDefinition("M2M-109", "If these values should be related, change the called rule's source templates; otherwise filter them out before the call (see 'Calls whose source does not match' in the m2m documentation).")

    /** B2 point 4: under 'not', a call waits for bindings that wait only for each other; the binding is not applied. */
    val M2M_110_WHEN_WAITS_UNDER_NOT = LanguageIssueDefinition("M2M-110", "Break the circle: make the rules ask only about objects that do not depend on their own answer (see 'Waiting' in the m2m documentation).")

    /** Nested waits (1'): a 'when' asks about a binding that its own unit builds beside it or later. */
    val M2M_111_WHEN_CALL_INSIDE_OWN_UNIT = LanguageIssueDefinition("M2M-111", "Ask only about bindings outside the unit, or about the rules on the way down that called it; move the condition to the 'when' of the calling rule otherwise (see 'Waiting' in the m2m documentation).")

    /** B24, #93: the template of a relation without pivots does not set every 'idn' property of its target type, so its partner may not be found again. */
    val M2M_057_UPDATE_IDENTITY_NOT_SET = LanguageIssueDefinition("M2M-057", "Set the 'idn' properties in the template, or give the relation pivots (see 'Updating existing targets' in the m2m documentation).")

    /** DP61 (David 30 Dec 2026): a rule call must name every domain of the called rule. */
    val M2M_058_CALL_DOMAIN_MISSING = LanguageIssueDefinition("M2M-058", "Give every domain of the called rule; use a new variable to bind the partner, or '\$something' if any partner will do (see 'Calling rules' in the m2m documentation).")

    /** DP61: a variable given as a domain argument of a call is bound by the call and used nowhere else (it may be a typo). */
    val M2M_059_CALL_VARIABLE_NOT_USED = LanguageIssueDefinition("M2M-059", "Use the variable elsewhere, or write '\$something' if any partner will do (see 'Calling rules' in the m2m documentation).")

    /** DP61: '\$something' stands for 'some partner exists' only as a domain argument of a call. */
    val M2M_060_SOMETHING_NOT_A_DOMAIN_ARGUMENT = LanguageIssueDefinition("M2M-060", "Use '\$something' only as the value of a domain in a rule call (see 'Calling rules' in the m2m documentation).")

    /** DP61: a call in a mapping would have to find a value for a domain that is a source of the mapping. */
    val M2M_061_CALL_FINDS_SOURCE = LanguageIssueDefinition("M2M-061", "Give a value for each source domain of the call; only the mapping's target domain may be found by the call (see 'Calling rules' in the m2m documentation).")

    /** B5: at the end of enforce, a 'when' gives another answer, or binds another value, than when it was used. */
    val M2M_112_WHEN_CHANGED = LanguageIssueDefinition("M2M-112", "A later step changed what the 'when' asked about; make the rules that build those objects independent of this answer (see 'Waiting' in the m2m documentation).")

    /** #93 (Q9, R8a, D1a): more than one existing object corresponds to the object to enforce (by identity, 'idn' key or pivots). */
    val M2M_113_PARTNER_AMBIGUOUS = LanguageIssueDefinition("M2M-113", "Remove the duplicates from the target model, or make the identity of the type more specific (see 'Updating existing targets' in the m2m documentation).")

    /** #93 (choice (b), David 29 Dec 2026): the object with the identity of the object to enforce exists, but in another place. */
    val M2M_114_PARTNER_ELSEWHERE = LanguageIssueDefinition("M2M-114", "Move the object in the target model to the place the rule gives it, or change the rule (see 'Updating existing targets' in the m2m documentation).")

    /** #93 (A5): the identity of the object to enforce, or of an existing object it could correspond to, cannot be computed. */
    val M2M_115_PARTNER_IDENTITY_NOT_KNOWN = LanguageIssueDefinition("M2M-115", "Give the template the values the identity reads, as constructor arguments, and its place (see 'Updating existing targets' in the m2m documentation).")

    /** #93 (A6): an existing object with the identity or 'idn' key of the object to enforce does not fit the template. */
    val M2M_116_PARTNER_DOES_NOT_FIT = LanguageIssueDefinition("M2M-116", "Turn the deletion switch on, so that the object is replaced, or change the type of the object in the target model, or the rule (see 'Updating existing targets' in the m2m documentation).")

    /** #93 (Q11): the corresponding object differs in a 'val' property: it is left unchanged. */
    val M2M_117_VAL_DIFFERS = LanguageIssueDefinition("M2M-117", "Declare the property 'var', or remove the object from the target model so that it is built again (see 'Updating existing targets' in the m2m documentation).")

    /** #93 (F13): two bindings want different values for the same property of the same object. */
    val M2M_118_CONFLICTING_VALUES = LanguageIssueDefinition("M2M-118", "Make the rules give the same value, or give the objects different identities (see 'Updating existing targets' in the m2m documentation).")

    /** #93 (Q10): an object of the given target model is the partner of no binding; it is kept. */
    val M2M_119_UNMATCHED_TARGET = LanguageIssueDefinition("M2M-119", "Remove the object from the target model if it is not wanted (see 'Updating existing targets' in the m2m documentation).")

    /** R9: two different data objects equal by 'idn' are built into one Set or OrderedSet. */
    val M2M_120_EQUAL_DATA_IN_SET = LanguageIssueDefinition("M2M-120", "Build one object for the two, or use a List (see 'Updating existing targets' in the m2m documentation).")

    /** DP63a (David 30 Dec 2026): no input object of a source domain has a top rule's source type, but the inputs contain such objects. */
    val M2M_122_SOURCES_ONLY_CONTAINED = LanguageIssueDefinition("M2M-122", "Give these objects as inputs, or call the rule from a 'where' (see 'Running a transform' in the m2m documentation).")

    /** DP58e X6 (David 30 Dec 2026): the target of a called binding is contained in no object of the target model; it is added at the top level. */
    val M2M_123_CALLED_TARGET_NOT_OWNED = LanguageIssueDefinition("M2M-123", "Put the object in a composite property of its partner's owner in the calling rule's template, or ignore this if a top-level object is meant (see 'Calling rules' in the m2m documentation).")

    /** DP59a (David 30 Dec 2026): two members of a ',' or '&' group, or two elements a 'relate all'/'map all' call relates, would become one element of a Set or OrderedSet. */
    val M2M_124_MEMBERS_MERGE_IN_SET = LanguageIssueDefinition("M2M-124", "Use '|' where two members may be the same element; for a 'relate all'/'map all' call from a 'unique' source domain, use a List, make the related elements different or drop 'unique' (see 'Combining parts of a collection' in the m2m documentation).")

    /** DP62a (David 30 Dec 2026): a source binding applied as 'top' and by a call that gives an owned place: two objects. */
    val M2M_125_TOP_AND_OWNED_PLACE = LanguageIssueDefinition("M2M-125", "If one object is meant, give the type an identity or an 'idn' key, or do not apply the rule as 'top' (see 'Calling rules' in the m2m documentation).")

    /** DP56a (D7, D8): a rule comes back to the same source values with a target argument or place that comes out of its earlier application, and would build again. */
    val M2M_126_RULE_INSIDE_ITSELF = LanguageIssueDefinition("M2M-126", "Give the rule a parameter with a source value that changes on each call (e.g. a depth n + 1), so the calls end (see 'Calling rules' in the m2m documentation).")

    /** DP52a (David 30 Dec 2026): at the end of enforce, the target of an applied binding no longer matches its target template */
    val M2M_121_BINDING_NO_LONGER_MATCHES = LanguageIssueDefinition("M2M-121", "Make the rules agree on the object: use a membership template [ ... x ... ] where other rules add elements, or give the property one value (see 'Updating existing targets' in the m2m documentation).")

    /** DP60a (David 30 Dec 2026), recheck6 F2: one of two guided segments of a ',' or '&' group accepts every element the other accepts, so no split is possible */
    val M2M_127_SEGMENTS_NOT_SPLITTABLE = LanguageIssueDefinition("M2M-127", "Make the called rules accept different elements (a different type, or a different literal value of a property), or use '|' if an element may be in both parts (see 'Combining parts of a collection' in the m2m documentation).")

    /** J3 (a), deletion switch on (David 30 Dec 2026): an object with no source contains an object that is related, so it is not deleted */
    val M2M_128_EXTRA_CONTAINS_PARTNER = LanguageIssueDefinition("M2M-128", "Relate the containing object too, or move the related object out of it, if the container is not wanted (see 'Unmatched targets and the deletion switch' in the m2m documentation).")

    /** references (c), deletion switch on (David 30 Dec 2026): an object with no source is referred to by an object that is kept, so it is not deleted */
    val M2M_129_EXTRA_REFERRED_TO = LanguageIssueDefinition("M2M-129", "Remove the reference from the kept object if the referred object is not wanted (see 'Unmatched targets and the deletion switch' in the m2m documentation).")

    /** recheck4 A6, deletion switch on: an object with no source is held in a 'val' or non-nullable property of a kept object, so it is not deleted */
    val M2M_130_EXTRA_HELD_BY_VAL = LanguageIssueDefinition("M2M-130", "Make the property 'var' and nullable, or relate the object (see 'Unmatched targets and the deletion switch' in the m2m documentation).")

    /** DP68a, recheck6 H3, deletion switch on: an entry with no source in a related 'ref' collection that cannot be changed ('val', 'idn' or of a value type) stays */
    val M2M_131_ENTRY_NOT_REMOVABLE = LanguageIssueDefinition("M2M-131", "Make the collection property 'var', or relate the entry (see 'Unmatched targets and the deletion switch' in the m2m documentation).")

    /** 'unique domain' (David 30 Dec 2026, (3), (4)): a binding would relate an object of another domain to a second object of the marked domain */
    val M2M_132_NOT_UNIQUE = LanguageIssueDefinition("M2M-132", "Make the source objects relate to different objects, or drop 'unique' if sharing is meant (see 'Unique domains' in the m2m documentation).")

    /** DP66a, D1 (4) (David 30 Dec 2026): an expression in a 'when' reads target values that bindings waiting only for each other could still change, and is true now */
    val M2M_134_WHEN_READ_MAY_CHANGE = LanguageIssueDefinition("M2M-134", "Break the circle: make the rules read only target values that do not depend on their own answer (see 'Waiting' in the m2m documentation).")

    /**
     * J1 (a) with List order (c) (David 30 Dec 2026): source elements that share a partner, with another partner between them in source order, need the
     * object twice in the collection, which an owned List or an OrderedSet cannot hold
     */
    val M2M_135_SHARED_PARTNER_ORDER = LanguageIssueDefinition("M2M-135", "Order the source elements so that those sharing a partner are next to each other, make the property a 'ref' List, or mark the source domain 'unique' (see 'Unmatched targets and the deletion switch' in the m2m documentation).")

    /** recheck5 D: check tried the most choices of partners it tries for one direction, none held, and others were not tried */
    val M2M_136_CHECK_CHOICES_LIMIT = LanguageIssueDefinition("M2M-136", "The check result may be wrong: make the partners easier to tell apart (identities, 'idn' keys or more template values), so that fewer choices fit, or give a larger 'maxCheckChoices' (see 'Checking relations' in the m2m documentation).")

    /** Q22 (David 31 Dec 2026): 'unique' on the target domain of a mapping says nothing (each binding builds or finds its own target) */
    val M2M_137_UNIQUE_MAPPING_TARGET = LanguageIssueDefinition("M2M-137", "Remove 'unique' from the mapping's target domain, or put it on a source domain (see 'Unique domains' in the m2m documentation).")

    /** Q23 (David 31 Dec 2026): a rule that extends a rule whose domain is 'unique' drops the marker on that domain */
    val M2M_138_UNIQUE_DROPPED = LanguageIssueDefinition("M2M-138", "Mark the domain 'unique' in the extending rule too: it inherits the marker and may not drop it (see 'Unique domains' in the m2m documentation).")

    /** DP58e Z2 (2) (David 30 Dec 2026): several input objects would be the partner of a top binding by identity, each at its own place */
    /** DP89a (David 31 Dec 2026): an extra linked by a kept object at an end that unlinking would break ('val', read by its key, non-nullable single) */
    val M2M_139_LINK_NOT_REMOVABLE = LanguageIssueDefinition("M2M-139", "Make the kept object's association end 'var' (and nullable if single-valued) and not read by its key, or relate the object (see 'Unmatched targets and the deletion switch' in the m2m documentation).")

    /** DP99a (David 31 Dec 2026), deletion switch on: the partner of another type cannot be replaced where it stands (found at the search) */
    val M2M_140_PARTNER_NOT_REPLACEABLE = LanguageIssueDefinition("M2M-140", "Make the property or association end that holds the object 'var' and nullable (and not read by a key), or change the type of the object in the target model, or the rule (see 'Updating existing targets' in the m2m documentation).")

    /** DP99a, deletion switch on: the replaced partner of another type cannot be deleted at the end of the run (related by another binding, or referred to) */
    val M2M_141_REPLACED_PARTNER_KEPT = LanguageIssueDefinition("M2M-141", "Let the special rule extend the general one, or remove the reference to the replaced object (see 'Updating existing targets' in the m2m documentation).")

    /**
     * DP109a, DP110a (David 1 January 2027): a value read from a lookup of the target, in a target template, waits in a circle: the units that wait
     * can still change what the lookup searches, or each reads a property the other still has to set
     */
    val M2M_142_LOOKUP_WAIT_CIRCLE = LanguageIssueDefinition("M2M-142", "Copy the value, type == t, instead of reading the lookup in the template (see 'Waiting' in the m2m documentation).")

    val M2M_143_UNDO_INCOMPLETE = LanguageIssueDefinition("M2M-143", "While an object is replaced, do not give its place or its links to another object, or fix the error that undid the replacement (see 'Updating existing targets' in the m2m documentation).")

    val M2M_133_TOP_PARTNER_AMBIGUOUS = LanguageIssueDefinition("M2M-133", "Give the owner of the object in the rule's target template, so that only the objects in that owner are candidates (see 'Updating existing targets' in the m2m documentation).")
}
