package net.akehurst.language.grammar.processor

import net.akehurst.language.agl.Agl
import net.akehurst.language.agl.processor.contextFromRegistryGrammars
import net.akehurst.language.grammar.api.GrammarDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * asString of a grammar must round-trip: parse(asString(g)) gives the same grammar as g.
 * Each test gives the grammar text in the form asString prints it, so the text, the printed text
 * and the printed text of the re-parsed grammar must all be equal.
 */
class test_AglGrammar_asString {

    private fun process(text: String): GrammarDomain {
        val res = Agl.registry.agl.grammar.processor!!.process(
            text,
            Agl.options {
                semanticAnalysis {
                    sentenceContext(contextFromRegistryGrammars(Agl.registry))
                }
            }
        )
        assertTrue(res.allIssues.errors.isEmpty(), res.allIssues.toString())
        return res.asm!!
    }

    private fun test(text: String) {
        val expected = text.trimIndent()
        val g1 = process(expected)
        val actual1 = g1.asString()
        assertEquals(expected, actual1)
        val g2 = process(actual1)
        assertEquals(actual1, g2.asString())
    }

    @Test
    fun groupedChoice_inConcatenation() = test(
        """
        namespace test
          grammar Test {
            S = 'g' ( 'a' 'b' | 'c' ) 'd' ;
          }
        """
    )

    @Test
    fun groupedChoice_asChoiceAlternative() = test(
        """
        namespace test
          grammar Test {
            S = 'a' | ( 'b' | 'c' ) ;
          }
        """
    )

    @Test
    fun groupedConcatenation() = test(
        """
        namespace test
          grammar Test {
            S = 'g' ( 'a' 'b' ) ( 'c' 'd' | 'e' ) ;
          }
        """
    )

    @Test
    fun groupedChoice_inLists() = test(
        """
        namespace test
          grammar Test {
            S = ( 'a' | 'b' )* ( 'c' 'd' | 'e' )+ ( 'f' | 'g' ) 2+ [( 'h' | 'i' ) / ( ',' | ';' )]+ [( 'j' 'k' ) / ',']* ;
          }
        """
    )

    @Test
    fun groupedChoice_optional() = test(
        """
        namespace test
          grammar Test {
            S = 'a' ('b' | 'c')? ;
          }
        """
    )

    @Test
    fun ambiguousChoice() = test(
        """
        namespace test
          grammar Test {
            S = 'm' 'n' || 'm' ID ;
            leaf ID = "[a-z]+" ;
          }
        """
    )

    @Test
    fun ambiguousChoice_nested() = test(
        """
        namespace test
          grammar Test {
            S = 'a' ( 'b' || 'c' ) | 'd' ;
          }
        """
    )

    @Test
    fun qualifiedNonTerminal() = test(
        """
        namespace test
          grammar Base {
            item = 'i' ;
          }
          grammar Test : Base {
            S = 'q' Base.item ;
          }
        """
    )

    @Test
    fun embedded() = test(
        """
        namespace test
          grammar Inner {
            emb = '<' 'x' '>' ;
          }
          grammar Test {
            S = 'e' Inner::emb ;
          }
        """
    )

    @Test
    fun overrideRules() = test(
        """
        namespace test
          grammar Base {
            other = 'other' ;
            alts = 'x' | 'y' ;
            item = 'i' ;
          }
          grammar Test : Base {
            override other = 'other2' ;
            override alts +=| 'z' ;
            override item == Base.item ;
          }
        """
    )

    @Test
    fun preferenceRules() = test(
        """
        namespace test
          grammar Test {
            skip leaf WS = "\s+" ;
            expression = ID | infix | prefix | list | neg ;
            infix = expression OP expression ;
            prefix = '-' expression ;
            neg = '~' expression ;
            list = [expression / OP] 2+ ;
            leaf OP = '+' | '*' ;
            leaf ID = "[a-z]+" ;
            preference expression {
              infix on OP left
              prefix on '-' right
              expression 1 on OP, '-' left
              list ITEM on OP right
              infix <- neg on '~' right
            }
          }
        """
    )

    @Test
    fun preferenceRule_none() = test(
        """
        namespace test
          grammar Test {
            skip leaf WS = "\s+" ;
            expression = ID | less ;
            less = expression '<' expression ;
            leaf ID = "[a-z]+" ;
            preference expression {
              less on '<' none
            }
          }
        """
    )

}
