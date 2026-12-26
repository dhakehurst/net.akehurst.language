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

import kotlinx.coroutines.test.runTest
import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.simple.SentenceContextAny
import net.akehurst.language.agl.syntaxAnalyser.LocationMapDefault
import net.akehurst.language.api.processor.TypesString
import net.akehurst.language.asm.api.AsmStructure
import net.akehurst.language.asm.api.PropertyValueName
import net.akehurst.language.asm.simple.AnyExt.asString
import net.akehurst.language.base.api.QualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.objectgraph.api.EvaluationContext
import net.akehurst.language.expressions.processor.ExpressionsInterpreterOverTypedObjectCombined
import net.akehurst.language.objectgraph.api.ObjectGraphAccessorMutator
import net.akehurst.language.objectgraph.api.TypedObject
import net.akehurst.language.expressions.processor.objectGraphSimpleAsm
import net.akehurst.language.issues.api.LanguageProcessorPhase
import net.akehurst.language.issues.ram.IssueHolder
import net.akehurst.language.m2mTransform.api.DomainReference
import net.akehurst.language.m2mTransform.api.M2mTransformDomain
import net.akehurst.language.m2mTransform.api.M2mTransformRuleSet
import net.akehurst.language.types.api.TypesDomain
import net.akehurst.language.types.asm.TypesDomainSimple
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * MT20 (David 19 Dec 2026, MTX1-MTX5): a transform extends a library transform that is not in its text but in its sentence context.
 * The library is analysed once against its own (API) types; the user's text has its own types domains (other objects, same names,
 * more types). Types link by qualified name; the rules of the library that are used with the user's types are checked (types, properties).
 */
class test_m2mTransform_libraryExtends {

    private companion object {
        val S = DomainReference("s")
        val D = DomainReference("d")

        // the types the library is written against: only the common interface type
        val LIB_SRC_TYPES = """
            namespace src
              import std
              interface Item { val name: String  val kind: String }
              data Circle : Item { constructor(val name: String, val kind: String) }
        """.trimIndent()

        // the types of a project: the interface type and more specific types
        val USER_SRC_TYPES = """
            namespace src
              import std
              interface Item { val name: String  val kind: String }
              data Circle : Item { constructor(val name: String, val kind: String)  val radius: Integer? }
              data Square : Item { constructor(val name: String, val kind: String) }
              data Group { constructor(val name: String)  cmp val member: List<Circle> }
        """.trimIndent()

        // the types of another kind of project: Item has no 'kind'
        val OTHER_SRC_TYPES = """
            namespace src
              import std
              interface Item { val name: String }
              data Circle : Item { constructor(val name: String) }
        """.trimIndent()

        // the target types, one object shared by the library and every project
        val DRAWING_TYPES = """
            namespace drawing
              import std
              data Disc { constructor(val label: String)  val size: String? }
        """.trimIndent()

        fun types(name: String, text: String): TypesDomain = TypesDomainSimple.fromString(SimpleName(name), SentenceContextAny(), TypesString(text)).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }

        val libSrc by lazy { types("Src", LIB_SRC_TYPES) }
        val userSrc by lazy { types("Src", USER_SRC_TYPES) }
        val otherSrc by lazy { types("Src", OTHER_SRC_TYPES) }
        val drawing by lazy { types("Drawing", DRAWING_TYPES) }

        const val LIBRARY = """
            namespace lib
            transform Base(s:Src, d:Drawing) {
                import-types src
                import-types drawing
                top mapping ItemToDisc {
                    domain s o:Item {}
                    domain d t:Disc := Disc(label := l) {}
                    where { map Label { s := o  d := l } }
                }
                mapping Label {
                    domain s o:Item { name == n }
                    domain d l:String := 'item ' + n
                }
            }
            transform RBase(s:Src, d:Drawing) {
                import-types src
                import-types drawing
                top relation ItemDisc {
                    domain s o:Circle { name == n }
                    domain d t:Disc { label == n }
                }
            }
        """

        // a library whose rules use 'kind' (template and navigation)
        const val LIBRARY_KIND = """
            namespace lib
            transform Kinds(s:Src, d:Drawing) {
                import-types src
                import-types drawing
                top mapping ItemToDisc {
                    domain s o:Item { kind == k }
                    domain d t:Disc := Disc(label := k) { size := o.kind }
                }
            }
        """

        fun context(src: TypesDomain, vararg library: M2mTransformDomain) = SentenceContextAny().also { ctx ->
            ctx.addToScope(null, listOf(src.name.value), QualifiedName("TypesDomain"), null, src)
            ctx.addToScope(null, listOf(drawing.name.value), QualifiedName("TypesDomain"), null, drawing)
            library.forEach { lib ->
                lib.allTransformRuleSet.forEach { rs -> ctx.addToScope(null, rs.qualifiedName.parts.map { it.value }, M2mTransform.transformRuleSetItemTypeName, null, rs) }
            }
        }

        fun process(text: String, src: TypesDomain, vararg library: M2mTransformDomain) =
            Agl.registry.agl.m2mTransform.processor!!.process(text, options = Agl.options { semanticAnalysis { sentenceContext(context(src, *library)) } })

        /** the library, analysed once against its own types */
        fun library(text: String = LIBRARY): M2mTransformDomain = process(text, libSrc).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }

        class Run(val m2m: M2mTransformDomain, src: TypesDomain = userSrc) {
            val ogS: ObjectGraphAccessorMutator = objectGraphSimpleAsm(src, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val ogD: ObjectGraphAccessorMutator = objectGraphSimpleAsm(drawing, null, IssueHolder(LanguageProcessorPhase.INTERPRET), LocationMapDefault())
            val interpreter = M2mTransformInterpreterCombined(m2m, mapOf(userSrc.name to ogS, drawing.name to ogD))
            fun objS(expression: String): TypedObject = ExpressionsInterpreterOverTypedObjectCombined(ogS).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            fun objD(expression: String): TypedObject = ExpressionsInterpreterOverTypedObjectCombined(ogD).evaluateStr(EvaluationContext.of(emptyMap()), expression)
            fun ruleSet(name: String): M2mTransformRuleSet = m2m.allTransformRuleSet.first { it.name.value == name }
            val items get() = listOf(objS("Circle(name := 'c', kind := 'round') {}"), objS("Square(name := 's', kind := 'flat') {}"))

            fun labels(transform: String): List<String> {
                val res = interpreter.transform(ruleSet(transform), D, emptyMap(), mapOf(S to items))
                assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
                return res.targets.map { (it.self as AsmStructure).getProperty(PropertyValueName("label")).asString().trim() }
            }

            suspend fun labelsSuspend(transform: String): List<String> {
                val res = interpreter.transformSuspend(ruleSet(transform), D, emptyMap(), mapOf(S to items))
                assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
                return res.targets.map { (it.self as AsmStructure).getProperty(PropertyValueName("label")).asString().trim() }
            }
        }

        const val USER_EXTENDS = """
            namespace example
              import lib
            transform Mine(s:Src, d:Drawing) : Base {
                import-types src
                mapping CircleLabel : Label {
                    domain s o:Circle { name == n }
                    domain d l:String := 'circle ' + n
                }
            }
        """

        const val USER_OVERRIDE = """
            namespace example
              import lib
            transform Mine(s:Src, d:Drawing) : Base {
                import-types src
                override mapping Label {
                    domain s o:Item { name == n }
                    domain d l:String := 'mine ' + n
                }
            }
        """

        /** a user text extending the library, analysed in the user's context */
        fun user(text: String, lib: M2mTransformDomain, src: TypesDomain = userSrc): M2mTransformDomain = process(text, src, lib).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }

        /** the same library and user transforms written in one text, as a reference */
        fun oneText(userText: String, libText: String = LIBRARY): M2mTransformDomain = process(libText + "\n" + userText, userSrc).let {
            assertTrue(it.allIssues.errors.isEmpty(), it.allIssues.toString())
            it.asm!!
        }
    }

    @Test
    fun user_text_extending_library_from_context_has_no_issues() {
        val lib = library()
        val res = process(USER_EXTENDS, userSrc, lib)
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        assertTrue(res.allIssues.warnings.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun qualified_name_finds_library_without_import() {
        val lib = library()
        val res = process(
            """
            namespace example
            transform Mine(s:Src, d:Drawing) : lib.Base { }
        """, userSrc, lib
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
    }

    @Test
    fun simple_name_without_import_is_not_found() {
        val lib = library()
        val res = process(
            """
            namespace example
            transform Mine(s:Src, d:Drawing) : Base { }
        """, userSrc, lib
        )
        assertTrue(res.allIssues.errors.any { it.message == "Transform 'Base' extended by transform 'Mine' not found, neither in the text nor in the sentence context." }, res.allIssues.toString())
    }

    @Test
    fun transform_in_text_wins_over_context() {
        val lib = library()
        val text = """
            namespace example
              import lib
            transform Base(s:Src, d:Drawing) {
                import-types src
                import-types drawing
                top mapping ItemToDisc {
                    domain s o:Item {}
                    domain d t:Disc := Disc(label := 'local') {}
                }
            }
            transform Mine(s:Src, d:Drawing) : Base { }
        """
        assertEquals(listOf("'local'", "'local'"), Run(user(text, lib)).labels("Mine"))
    }

    @Test
    fun inherited_rules_and_extending_user_rule_give_same_result_as_one_text() {
        val lib = library()
        val expected = Run(oneText(USER_EXTENDS)).labels("Mine")
        assertEquals(listOf("'circle c'", "'item s'"), expected)
        assertEquals(expected, Run(user(USER_EXTENDS, lib)).labels("Mine"))
    }

    @Test
    fun transformSuspend_gives_same_result() = runTest {
        val lib = library()
        assertEquals(listOf("'circle c'", "'item s'"), Run(user(USER_EXTENDS, lib)).labelsSuspend("Mine"))
    }

    @Test
    fun override_of_library_rule_changes_calls_of_library_rules() {
        val lib = library()
        val expected = Run(oneText(USER_OVERRIDE)).labels("Mine")
        assertEquals(listOf("'mine c'", "'mine s'"), expected)
        assertEquals(expected, Run(user(USER_OVERRIDE, lib)).labels("Mine"))
    }

    @Test
    fun library_is_not_changed_by_user_analysis_or_run() {
        val lib = library()
        // what the library's analysis resolved: the types domains and the type definitions of the rules' variables (by identity)
        fun snapshot() = lib.allTransformRuleSet.map { rs ->
            Pair(
                rs.domainParameterResolved.values.map { it },
                rs.allRule.flatMap { r -> r.domainSignature.map { it.variable.type?.resolvedDefinitionOrNull } }
            )
        }
        val before = snapshot()
        val base = lib.allTransformRuleSet.first { it.name.value == "Base" }
        val baseRules = base.allRule
        Run(user(USER_OVERRIDE, lib)).labels("Mine")
        Run(user(USER_EXTENDS, lib)).labels("Mine")
        // a second project, with other types (Item has no 'kind'), uses the same library object
        user(USER_EXTENDS, lib, otherSrc)
        val after = snapshot()
        assertEquals(before.size, after.size)
        before.zip(after).forEach { (b, a) ->
            assertTrue(b.first.zip(a.first).all { (x, y) -> x === y } && b.first.size == a.first.size, "types domains of the library changed")
            assertTrue(b.second.zip(a.second).all { (x, y) -> x === y } && b.second.size == a.second.size, "types of the library rules changed")
        }
        assertTrue(lib.allTransformRuleSet.all { rs -> rs.domainParameterResolved.values.none { it === userSrc || it === otherSrc } })
        assertEquals(baseRules, base.allRule)
        // the library still runs as it is
        val items = Run(lib)
        assertEquals(listOf("'item c'", "'item s'"), items.labels("Base"))
    }

    @Test
    fun relation_both_directions_and_check_same_as_one_text() = runTest {
        val lib = library()
        val text = """
            namespace example
              import lib
            transform RMine(s:Src, d:Drawing) : RBase { }
        """
        for (m2m in listOf(user(text, lib), oneText(text))) {
            val r = Run(m2m)
            val rs = r.ruleSet("RMine")
            // towards d
            val toD = r.interpreter.transform(rs, D, emptyMap(), mapOf(S to listOf(r.objS("Circle(name := 'c', kind := 'round') {}"))))
            assertTrue(toD.issues.errors.isEmpty(), toD.issues.toString())
            assertEquals(listOf("'c'"), toD.targets.map { (it.self as AsmStructure).getProperty(PropertyValueName("label")).asString().trim() })
            // towards s
            val toS = r.interpreter.transform(rs, S, emptyMap(), mapOf(D to listOf(r.objD("Disc(label := 'c') {}"))))
            assertTrue(toS.issues.errors.isEmpty(), toS.issues.toString())
            assertEquals(1, toS.targets.size)
            // check
            val circles = listOf(r.objS("Circle(name := 'c', kind := 'round') {}"))
            val held = r.interpreter.check(rs, mapOf(S to circles, D to listOf(r.objD("Disc(label := 'c') {}"))))
            assertTrue(held.holds, held.asString())
            val notHeld = r.interpreter.checkSuspend(rs, mapOf(S to circles, D to listOf(r.objD("Disc(label := 'x') {}"))))
            assertTrue(notHeld.holds.not(), notHeld.asString())
        }
    }

    @Test
    fun user_collection_of_subtypes_given_to_library_rule() {
        val lib = library()
        val text = """
            namespace example
              import lib
            transform Mine(s:Src, d:Drawing) : Base {
                import-types src
                import-types drawing
                top mapping GroupToDisc {
                    domain s g:Group { member == cs }
                    domain d t:Disc := Disc(label := ls.join) {}
                    where { map all Label { s := cs  d := ls } }
                }
            }
        """
        val m2m = user(text, lib)
        val r = Run(m2m)
        val group = r.objS("Group(name := 'g') { member := List(Circle(name := 'a', kind := 'round') {}, Circle(name := 'b', kind := 'round') {}) }")
        val res = r.interpreter.transform(r.ruleSet("Mine"), D, emptyMap(), mapOf(S to listOf(group)))
        assertTrue(res.issues.errors.isEmpty(), res.issues.toString())
        assertEquals(listOf("'item aitem b'"), res.targets.map { (it.self as AsmStructure).getProperty(PropertyValueName("label")).asString().trim() })
    }

    @Test
    fun missing_extended_transform_is_error() {
        val res = process(
            """
            namespace example
              import lib
            transform Mine(s:Src, d:Drawing) : Nope { }
        """, userSrc, library()
        )
        assertTrue(res.allIssues.errors.any { it.message == "Transform 'Nope' extended by transform 'Mine' not found, neither in the text nor in the sentence context." }, res.allIssues.toString())
    }

    @Test
    fun different_domains_is_error() {
        val res = process(
            """
            namespace example
              import lib
            transform Mine(a:Src, d:Drawing) : Base { }
        """, userSrc, library()
        )
        assertTrue(res.allIssues.errors.any { it.message.startsWith("Transform 'Mine' extends 'Base', but their domains differ") }, res.allIssues.toString())
    }

    @Test
    fun type_used_by_library_missing_in_user_types_is_error() {
        val res = process(
            """
            namespace example
              import lib
            transform RMine(s:Src, d:Drawing) : RBase { }
        """, types("Src", "namespace src\n  import std\n  interface Item { val name: String  val kind: String }"), library()
        )
        assertTrue(res.allIssues.errors.any { it.message == "Rule 'ItemDisc' of transform 'RBase' (extended by transform 'RMine'): type 'src.Circle' is not in the types domain 'Src' of domain 's'." }, res.allIssues.toString())
    }

    @Test
    fun property_used_by_library_missing_in_user_types_is_error() {
        val lib = library(LIBRARY_KIND)
        // fine with a project whose Item has 'kind'
        val ok = process("namespace example\n  import lib\ntransform Mine(s:Src, d:Drawing) : Kinds { }", userSrc, lib)
        assertTrue(ok.allIssues.errors.isEmpty(), ok.allIssues.toString())
        // error with a project whose Item has no 'kind': in the template and in the navigation
        val res = process("namespace example\n  import lib\ntransform Mine(s:Src, d:Drawing) : Kinds { }", otherSrc, lib)
        val prefix = "Rule 'ItemToDisc' of transform 'Kinds' (extended by transform 'Mine'): "
        assertTrue(res.allIssues.errors.any { it.message == prefix + "type 'src.Item' in the types domain 'Src' of domain 's' has no property 'kind'." }, res.allIssues.toString())
        assertTrue(res.allIssues.errors.any { it.message == prefix + "Type 'Item' has no property 'kind'" }, res.allIssues.toString())
    }

    @Test
    fun property_type_not_conforming_is_error() {
        val lib = library(LIBRARY_KIND)
        val src = types("Src", "namespace src\n  import std\n  interface Item { val name: String  val kind: Integer }")
        val res = process("namespace example\n  import lib\ntransform Mine(s:Src, d:Drawing) : Kinds { }", src, lib)
        assertTrue(
            res.allIssues.errors.any { it.message == "Rule 'ItemToDisc' of transform 'Kinds' (extended by transform 'Mine'): property 'kind' of type 'src.Item' in the types domain 'Src' of domain 's' has type 'std.Integer', which does not conform to 'std.String'." },
            res.allIssues.toString()
        )
    }
}
