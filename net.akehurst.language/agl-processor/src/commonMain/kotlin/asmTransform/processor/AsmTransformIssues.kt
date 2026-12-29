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
package net.akehurst.language.asmTransform.processor

import net.akehurst.language.issues.api.LanguageIssueDefinition

/**
 * The sorts of issue found in an asm-transform definition (codes ATR-nnn), each with its hint.
 * An issue found when an expression of a rule is typed keeps the code and hint of that expression issue.
 * Each code is explained in 5_Documentation/issues/asm-transform.md, in the section named after it;
 * when a hint changes, change its section there too. A number is never reused.
 */
object AsmTransformIssues {
    /** An option that the asm-transform does not know, e.g. a misspelt option. */
    val ATR_001_UNKNOWN_OPTION = LanguageIssueDefinition("ATR-001", "Check the spelling: the known options are listed in the message.")

    /** A grammar rule has more than one transformation rule. */
    val ATR_002_DUPLICATE_RULE = LanguageIssueDefinition("ATR-002", "Keep one transformation rule for each grammar rule.")

    /** The asm-transform is analysed with no sentence context, so the grammar is not known. */
    val ATR_003_NO_CONTEXT = LanguageIssueDefinition("ATR-003", "Give a sentence context in the semantic analysis options.")

    /** The asm-transform that an asm-transform extends is not found. */
    val ATR_004_EXTENDS_NOT_FOUND = LanguageIssueDefinition("ATR-004", "Check the spelling of the asm-transform it extends, or use its qualified name.")

    /** A rule 'r: T' gives its rule the name of the default type of another rule. */
    val ATR_005_TYPE_NAME_OF_OTHER_RULE = LanguageIssueDefinition("ATR-005", "Choose a type name that is not the default type of another rule.")

    /** No grammar has the qualified name of the asm-transform. */
    val ATR_006_NO_GRAMMAR = LanguageIssueDefinition("ATR-006", "Give the asm-transform the namespace and name of its grammar.")

    /** A transformation rule is for a rule that is not in the grammar. */
    val ATR_007_RULE_NOT_IN_GRAMMAR = LanguageIssueDefinition("ATR-007", "Check the spelling of the grammar rule name.")

    /** A grammar rule has no transformation rule, and the default rules are not used. */
    val ATR_008_MISSING_RULE = LanguageIssueDefinition("ATR-008", "Write a transformation rule for it, or use '#override-default-transform' so that the default rule is used.")

    /** A rule 'r: T' changes only the type, but the default type of the rule is not a type of its own. */
    val ATR_009_RETYPE_NOT_OWN_TYPE = LanguageIssueDefinition("ATR-009", "Use 'child[0] as T' or 'T() { ... }' instead.")

    /** Transformation rules change only the type of their rule, but '#override-default-transform' is not given. */
    val ATR_010_OVERRIDE_DEFAULT_MISSING = LanguageIssueDefinition("ATR-010", "Add the option '#override-default-transform'.")

    /** A rule 'r: T' names an existing type whose properties differ from those generated for the rule. */
    val ATR_011_RETYPE_PROPERTIES_DIFFER = LanguageIssueDefinition("ATR-011", "Use 'T() { ... }' to set the properties of T.")

    /** A type named in a transformation rule is not found. */
    val ATR_012_TYPE_NOT_FOUND = LanguageIssueDefinition("ATR-012", "Check the spelling or the imports, or use '#create-missing-types' to create the type.")

    /** A transformation rule sets a property that its type does not have. */
    val ATR_013_PROPERTY_NOT_FOUND = LanguageIssueDefinition("ATR-013", "Check the spelling, or add the property to the type ('#create-missing-types' adds it only to a type the transform creates).")

    /** The value assigned to a property does not conform to the type of the property. */
    val ATR_014_VALUE_TYPE = LanguageIssueDefinition("ATR-014", "Use a conversion (e.g. toOrderedSet(), toEnum<E>()) or 'as'.")

    /** '&p := e' and 'p := e' are mixed up for a 'ref' property, or the value of '&p := e' cannot be a reference. */
    val ATR_015_REFERENCE_ASSIGNMENT = LanguageIssueDefinition("ATR-015", "Use '&p := e' to set the reference of a 'ref' property from a name or reference, and 'p := e' to set a value.")

    /** The type of a modify clause is not found. */
    val ATR_016_MODIFY_TYPE_NOT_FOUND = LanguageIssueDefinition("ATR-016", "Check the spelling or the imports of the type.")

    /** A modify clause sets a property that its type does not have. */
    val ATR_017_MODIFY_PROPERTY_NOT_FOUND = LanguageIssueDefinition("ATR-017", "Check the spelling of the property.")

    /** The target of a modify clause can never be an object of its type. */
    val ATR_018_MODIFY_TARGET_TYPE = LanguageIssueDefinition("ATR-018", "Make the target give an object of the type, or of a supertype of it.")

    /** A transformation rule sets a derived property. */
    val ATR_019_DERIVED_PROPERTY_SET = LanguageIssueDefinition("ATR-019", "Set the properties it is derived from.")

    /** The type of a transformation rule cannot be determined from its expression. */
    val ATR_020_RULE_TYPE_UNKNOWN = LanguageIssueDefinition("ATR-020", "Use 'Type() { ... }', 'tuple { ... }' or '<expression> as Type'.")

    /** In 'child[0] as U' for a choice rule, an option has a type that is not a member of the union U. */
    val ATR_021_NOT_UNION_MEMBER = LanguageIssueDefinition("ATR-021", "Add the type to the union, or transform that option to a member of the union.")

    /** An overriding namespace has the name of no namespace of the default transform. */
    val ATR_022_NO_DEFAULT_NAMESPACE = LanguageIssueDefinition("ATR-022", "Use the name of a namespace of the grammar.")

    /** An overriding asm-transform has the name of no rule set of the default transform. */
    val ATR_023_NO_DEFAULT_RULESET = LanguageIssueDefinition("ATR-023", "Use the qualified name of a grammar.")

    /** A transformation rule creates an object of a type that is not a data type, e.g. an interface. */
    val ATR_024_CANNOT_CREATE = LanguageIssueDefinition("ATR-024", "Create an object of a data type.")

    /** '#create-missing-types' would add a property that the type already has with an incompatible type. */
    val ATR_025_INCOMPATIBLE_CREATED_PROPERTY = LanguageIssueDefinition("ATR-025", "Give the property a value of its existing type, or use another property name.")

    /** A namespace defines two asm-transforms of the same name. */
    val ATR_026_DUPLICATE_TRANSFORM = LanguageIssueDefinition("ATR-026", "Rename one of them, or merge them.")

    /**
     * DP49: in a rule for an '||' rule the node has no single alternative: 'child', 'children' and '\$alternative' are not there,
     * nor is 'X.\$alternative' for a child X that is an '||' choice.
     */
    val ATR_029_NO_SINGLE_ALTERNATIVE = LanguageIssueDefinition("ATR-029", "Use '\$ambiguity[k]' for the items of alternative k; a place is \$nothing if that alternative has no reading.")

    /** DP49: '\$ambiguity' outside a rule for an '||' rule, or not followed by an index that is a number of an alternative. */
    val ATR_030_AMBIGUITY_PLACE = LanguageIssueDefinition("ATR-030", "Write '\$ambiguity[k]', k a number from 0 for the first alternative, only in a rule for a grammar rule whose right-hand side is an '||' choice.")

    // --- running the asm-transform (syntax analysis) ---

    /** There is no asm-transform for the target grammar: its namespace and name must be those of the grammar. */
    val ATR_101_NO_RULE_SET_FOR_GRAMMAR = LanguageIssueDefinition("ATR-101", "Give the asm-transform the namespace and name of the grammar.")

    /** There is no asm-transform for an embedded grammar, so the embedded part of the sentence is '\$nothing'. */
    val ATR_102_NO_RULE_SET_FOR_EMBEDDED = LanguageIssueDefinition("ATR-102", "Add an asm-transform with the namespace and name of the embedded grammar.")

    /** A grammar rule has no transformation rule, so its node gives '\$nothing'; reported once per grammar rule and sentence. */
    val ATR_103_NO_RULE_FOR_GRAMMAR_RULE = LanguageIssueDefinition("ATR-103", "Fix the errors of the asm-transform definition, or add a rule for the grammar rule.")

    /** The parse tree could not be walked. */
    val ATR_104_TREE_ERROR = LanguageIssueDefinition("ATR-104", null)

    /** '$nothing' (a value of type Nothing) is assigned to a property that is not nullable (A26). */
    val ATR_027_NOTHING_TO_NON_NULLABLE = LanguageIssueDefinition("ATR-027", "Make the property nullable ('T?'), or give it a value in every case.")

    /**
     * ATR-024 for a generated (default) transformation rule: the type with the rule's type name is not a data type,
     * e.g. an interface of the same name in a types definition (Part IV section F, David 29 Dec 2026)
     */
    /**
     * for a generated (default) rule checked against a supplied data type with the rule's type name (Part IV M6, David 29 Dec 2026):
     * a property it lacks or whose type does not conform, or a constructor parameter the rule does not give
     */
    fun generatedRuleSuppliedTypeHint(grammarRuleName: String) =
        "Add the property to the type, or write a transform rule for '$grammarRuleName'."

    fun generatedRuleCannotCreateHint(grammarRuleName: String, typeName: String) =
        "Write a transform rule for '$grammarRuleName', or make '$typeName' a data type."

    /** B25-E check A1, F6: a creation block, modify rule or modify clause sets an 'idn' property or a property of a value type, which only the constructor sets. */
    val ATR_031_CONSTRUCTOR_ONLY_PROPERTY = LanguageIssueDefinition("ATR-031", "Give it as a constructor argument when the object is created, 'T(p := e)'; a modify rule or clause cannot set it (see 'Setting properties' in the expressions documentation).")
}
