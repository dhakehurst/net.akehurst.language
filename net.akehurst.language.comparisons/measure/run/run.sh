#!/bin/bash
# Runs the AGL measurements (see ../README.md). Usage, from any folder:
#   OUT=<output folder> bash net.akehurst.language.comparisons/measure/run/run.sh [step ...]
# Steps (default: all, in this order): sizes noshare time-dsl time-java50 count ablation gll antlr-java50 bison js
# GRADLE_ARGS: extra Gradle arguments (e.g. --init-script ...). Nothing else should run on the machine meanwhile:
# the load average is logged every minute. Only the count, ablation and noshare steps apply instrument/agl-instrument.patch
# to the agl sources of this checkout; it is reverted afterwards. All parsers run on the JDK that runs Gradle.
set -u
M=$(cd "$(dirname "$0")/.." && pwd); C=$(cd "$M/.." && pwd); A=$(cd "$C/../net.akehurst.language" && pwd); ROOT=$(cd "$C/.." && pwd)
O=${OUT:?set OUT to the output folder}; mkdir -p "$O"; O=$(cd "$O" && pwd)
STEPS=${*:-sizes noshare time-dsl time-java50 count ablation gll antlr-java50 bison js}
B=$C/.gradle-build/measure-baselines
log() { echo "$(date '+%Y-%m-%d %H:%M:%S') $*" | tee -a "$O/progress.log"; }
gr() { "$A/gradlew" -p "$C" --no-daemon -q ${GRADLE_ARGS:-} "$@"; }
unpatch() { git -C "$ROOT" checkout -q -- net.akehurst.language/agl-parser net.akehurst.language/agl-processor/src/commonMain
            rm -f "$A/agl-parser/src/commonMain/kotlin/parser/leftcorner/MeasureHooks.kt"; }

DIRTY=$(git -C "$ROOT" status --porcelain -- net.akehurst.language)
if [ -n "$DIRTY" ]; then log "ABORT: agl sources are not clean"; echo "$DIRTY" > "$O/dirty.txt"; exit 1; fi
( while true; do echo "$(date '+%H:%M:%S') $(uptime | sed 's/.*load average[s]*: //')"; sleep 60; done ) >> "$O/load.log" 2>&1 &
LOADPID=$!; trap 'kill $LOADPID 2>/dev/null; unpatch' EXIT
{ echo "date: $(date)"; echo "agl commit: $(git -C "$ROOT" rev-parse HEAD)"; uname -a; } > "$O/machine.txt"

agl() { # name patched(0|1) corpora modes [extra env ...]
  local name=$1 patched=$2 corp=$3 modes=$4; shift 4
  unpatch; [ "$patched" = 1 ] && git -C "$ROOT" apply "$M/instrument/agl-instrument.patch"
  mkdir -p "$O/$name"; log "start $name ($corp / $modes, patched=$patched)"
  ( export MEASURE_OUT="$O/$name" MEASURE_CORPORA="$corp" MEASURE_MODES="$modes" "$@"; gr :measure:jvmTest ) > "$O/$name.log" 2>&1
  log "end $name exit $?"; unpatch
}
baseline() { # task log args
  local t=$1 l=$2; shift 2; log "start $l"; gr ":measure-baselines:$t" -Pargs="$*" > "$O/$l.log" 2>&1; log "end $l exit $?"
}
DSL=agl-,sysml20,kerml10,dot,vistraq,sc-
JAVA=java8-aglOptm,java8-aglModular,java8-aglSpec,java8-antlrOptm,java8-antlrSpec

for s in $STEPS; do case $s in
  sizes)       agl sizes 0 $DSL,$JAVA FULLSIZE,BNF,TREES ;;
  noshare)     agl noshare 1 vistraq FULLSIZE,TREES MEASURE_NOSHARE=1 ;;
  time-dsl)    agl time-dsl 0 $DSL TIME,FIRST,TYPING ;;
  time-java50) agl time-java50 0 $JAVA TIME,FIRST MEASURE_JAVA_LIST="$M/corpus/java50.txt" ;;
  count)       agl count 1 $DSL,$JAVA COUNT ;;
  ablation)    agl ablation 1 $DSL ABLATION MEASURE_EVERY=5 ;;
  gll)         # AGL, ART and ANTLR on the same files: the 20 GLL files as ART token text, and ART's Life.java (token text too)
               gr :measure-baselines:gll20Tok :measure-baselines:fetchArt > "$O/gll-fetch.log" 2>&1
               for i in $(seq 0 19); do echo "$B/gll20/tok/$i.art.txt"; done > "$O/gll-files.txt"; echo "$B/downloads/art/Life.java" >> "$O/gll-files.txt"
               agl gll 0 $JAVA TIME,FIRST MEASURE_JAVA_LIST="$O/gll-files.txt" MEASURE_TIMEOUT_S=900
               for m in gllhp gllBaseLine; do baseline art gll-art-$m jls2_right.art $m "$O/gll-files.txt" "$O/gll-art-$m.csv" 10 3; done
               baseline antlr gll-antlr-java8 java8.Java8Lexer java8.Java8Parser compilationUnit "$O/gll-files.txt" "$O/gll-antlr-java8.csv" 10 3 300
               baseline antlr gll-antlr-java javamod.JavaLexer javamod.JavaParser compilationunit "$O/gll-files.txt" "$O/gll-antlr-java.csv" 10 3 300
               baseline antlr gll-antlr-spec antlr4.spec.Java8LexerSpec antlr4.spec.Java8ParserSpec compilationUnit "$O/gll-files.txt" "$O/gll-antlr-spec.csv" 10 3 300
               baseline antlr gll-antlr-optm antlr4.optm.Java8LexerOpt antlr4.optm.Java8ParserOpt compilationUnit "$O/gll-files.txt" "$O/gll-antlr-optm.csv" 10 3 300 ;;
  antlr-java50) sed "s#^#$B/downloads/javaTestFiles/#" "$M/corpus/java50.txt" > "$O/java50-files.txt"
               baseline antlr java50-antlr-java8 java8.Java8Lexer java8.Java8Parser compilationUnit "$O/java50-files.txt" "$O/java50-antlr-java8.csv" 10 3 300
               baseline antlr java50-antlr-java javamod.JavaLexer javamod.JavaParser compilationunit "$O/java50-files.txt" "$O/java50-antlr-java.csv" 10 3 300
               baseline antlr java50-antlr-spec antlr4.spec.Java8LexerSpec antlr4.spec.Java8ParserSpec compilationUnit "$O/java50-files.txt" "$O/java50-antlr-spec.csv" 10 3 300
               baseline antlr java50-antlr-optm antlr4.optm.Java8LexerOpt antlr4.optm.Java8ParserOpt compilationUnit "$O/java50-files.txt" "$O/java50-antlr-optm.csv" 10 3 300 ;;
  bison)       if ! command -v bison > /dev/null; then log "SKIP bison: not installed (brew install bison / apt-get install bison)"
               elif [ ! -d "$O/sizes" ]; then log "SKIP bison: run the sizes step first (it writes the .y files)"
               else log "start bison"; bash "$M/bnf/bison-tables.sh" "$O/sizes" "$O/bison-tables.csv" > "$O/bison.log" 2>&1; log "end bison exit $?"; fi ;;
  js)          # one corpus group per browser launch (a single launch with all corpora runs out of memory)
               for g in ${DSL//,/ }; do n=js-${g%-}
                 agl $n-export 0 $g EXPORT
                 for t in jsNodeTest jsBrowserTest wasmJsNodeTest wasmJsBrowserTest; do log "start $n $t"
                   MEASURE_JS_CORPUS="$O/$n-export/js-corpus" gr :measure:$t -i > "$O/$n-$t.log" 2>&1; log "end $n $t exit $?"
                   grep -o 'MEASUREJS[^'"'"']*' "$O/$n-$t.log" | sed 's/\\n.*//' > "$O/$n-$t.csv"; done; done ;;
  *)           log "unknown step $s" ;;
esac; done
log ALLDONE
