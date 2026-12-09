// Using AGL directly from JavaScript (Node.js, ES modules).
//   npm install
//   node index.mjs
import {Agl, GrammarString} from 'net.akehurst.language-agl-processor';

const grammarStr = `
namespace test
grammar Test {
    skip leaf WS = "\\s+" ;

    greeting = hello world '!' ;
    hello = 'hello' ;
    world = NAME ;
    leaf NAME = "[a-z]+" ;
}
`;

// 'Agl' is a Kotlin object: getInstance() gives the singleton
const agl = Agl.getInstance();
console.log(`AGL version ${agl.version}`);

// grammar (and the other DSL) texts are passed wrapped, e.g. new GrammarString(...)
const procResult = agl.processorFromStringSimple(new GrammarString(grammarStr));
if (procResult.issues.errors.asJsReadonlyArrayView().length > 0) {
    throw new Error(procResult.issues.toString());
}
const processor = procResult.processor;

// parse: gives the parse tree (SPPT)
const sentence = 'hello world !';
const parseResult = processor.parse(sentence);
console.log(`Parse issues: ${parseResult.issues.toString()}`);
console.log('Parse tree:\n' + parseResult.sppt.toStringAll);

// process: parse, then syntax and semantic analysis, gives the abstract syntax model (ASM)
const processResult = processor.process(sentence);
console.log(`Process issues: ${processResult.allIssues.toString()}`);
console.log('ASM:\n' + processResult.asm.asString());
