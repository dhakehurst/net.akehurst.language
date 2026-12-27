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

package net.akehurst.language.base.processor

import net.akehurst.language.agl.processor.AglIssues
import net.akehurst.language.agl.syntaxAnalyser.SyntaxAnalyserByMethodRegistrationAbstract
import net.akehurst.language.base.api.Import
import net.akehurst.language.base.api.PossiblyQualifiedName
import net.akehurst.language.base.api.SimpleName
import net.akehurst.language.base.api.asPossiblyQualifiedName
import net.akehurst.language.base.api.BaseDefinition
import net.akehurst.language.base.api.BaseNamespace
import net.akehurst.language.base.asm.BaseDefinitionDefault
import net.akehurst.language.base.asm.BaseDomainDefault
import net.akehurst.language.base.asm.BaseNamespaceDefault
import net.akehurst.language.base.asm.OptionHolderDefault
import net.akehurst.language.sentence.api.Sentence
import net.akehurst.language.sppt.api.SpptDataNodeInfo

class BaseSyntaxAnalyser : SyntaxAnalyserByMethodRegistrationAbstract<Any>() {

    override fun registerHandlers() {
        super.register(this::unit)
        super.register(this::namespace)
        super.register(this::import)
        super.register(this::definition)
        super.register(this::option)
        super.register(this::optionValue)
        super.register(this::possiblyQualifiedName)
        super.register(this::literal)
    }

    // unit = option* namespace* ;
    private fun unit(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): BaseDomainDefault {
        val options = children[0] as List<Pair<String, Any>>
        val namespace = children[1] as List<BaseNamespace>
        return domainFor(options.toMap(), namespace, locationForNode(sentence, nodeInfo.node)) { optHolder, nss ->
            BaseDomainDefault(SimpleName("Unit"), optHolder, nss)
        }
    }

    // namespace = 'namespace' possiblyQualifiedName option* import* definition*;
    private fun namespace(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): BaseNamespaceDefault {
        val pqn = children[1] as PossiblyQualifiedName
        val options = children[2] as List<Pair<String, Any>>
        val import = children[3] as List<Import>
        val definition = children[4] as List<(BaseNamespace) -> BaseDefinition>

        val ns = namespaceFor(pqn.asQualifiedName(null), options.toMap(), import, locationForNode(sentence, nodeInfo.node)) { optHolder, imps ->
            BaseNamespaceDefault(pqn.asQualifiedName(null), optHolder, imps)
        }
        definition.forEach {
            val def = it.invoke(ns)
            addDefinitionOrReport(ns, def, locationForNode(sentence, nodeInfo.node), AglIssues.AGL_042_DUPLICATE_DEFINITION)
        }
        return ns
    }

    // import = 'import' possiblyQualifiedName ;
    private fun import(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Import =
        Import((children[1] as PossiblyQualifiedName).value)

    //definition = 'definition' IDENTIFIER ;
    private fun definition(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): (BaseNamespace) -> BaseDefinition {
        val id = SimpleName(children[1] as String)
        return { ns -> BaseDefinitionDefault(ns, id).also { setLocationFor(it, nodeInfo, sentence) } }
    }

    // option = '#' OPTION_NAME (':' optionValue)? ;
    private fun option(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Pair<String, Any> {
        val name = children[1] as String
        val value = (children[2] as List<Any>?)?.let { it[1] } ?: true
        return Pair(name, value)
    }

    // optionValue = IDENTIFIER | literal ;
    private fun optionValue(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Any =
        children[0] as Any

    // possiblyQualifiedName = [IDENTIFIER / '.']+ ;
    private fun possiblyQualifiedName(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): PossiblyQualifiedName =
        (children as List<String>).joinToString(separator = "").asPossiblyQualifiedName

    // literal = BOOLEAN | INTEGER | REAL | STRING ;
    private fun literal(nodeInfo: SpptDataNodeInfo, children: List<Any?>, sentence: Sentence): Any = when (nodeInfo.alt.option.asIndex) {
        0 -> (children[0] as String).toBoolean()
        1 -> (children[0] as String).toLong()
        2 -> (children[0] as String).toDouble()
        3 -> unquoteAglString(children[0] as String)
        else -> error("Internal error: alternative ${nodeInfo.alt.option} not handled for 'literal'")
    }
}