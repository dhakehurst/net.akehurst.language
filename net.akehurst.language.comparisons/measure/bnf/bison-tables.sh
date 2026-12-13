#!/bin/bash
# Bison LALR(1) and canonical LR(1) tables for the .y files written by the harness BNF mode.
# usage: bash bison-tables.sh <dir with *.y> <outCsv> [timeoutS]
# Columns: corpus, kind, states, s/r and r/r conflicts, core table entries and bytes (yypact yydefact yypgoto yydefgoto yytable yycheck),
# all table bytes (also yyr1 yyr2 yystos yytranslate), bison seconds. Element sizes: int8/uint8 = 1, int16/uint16 = 2, int = 4.
set -u
D=$1; OUT=$2; TO=${3:-1800}
echo "corpus,kind,states,srConflicts,rrConflicts,coreEntries,coreBytes,allBytes,bisonS,status" > $OUT
W=$(mktemp -d)
for y in $D/*.y; do
  c=$(basename $y .y)
  for kind in lalr ielr canonical-lr; do
    t0=$(date +%s.%N)
    timeout $TO bison -Wnone -Wconflicts-sr -Wconflicts-rr --report=state -Dlr.type=$kind -o $W/$c.$kind.c $y 2> $W/$c.$kind.err; st=$?
    t1=$(date +%s.%N)
    status=ok; [ $st -eq 124 ] && status=timeout; [ $st -ne 0 ] && [ $st -ne 124 ] && ! grep -q conflict $W/$c.$kind.err && status=error$st
    states=$(grep -c '^State ' $W/$c.$kind.output 2>/dev/null || echo -1)
    sr=$(grep -o '[0-9]* shift/reduce' $W/$c.$kind.err | head -1 | cut -d' ' -f1); rr=$(grep -o '[0-9]* reduce/reduce' $W/$c.$kind.err | head -1 | cut -d' ' -f1)
    read ce cb ab < <(awk '
      /^static const [a-z_0-9]+ yy[a-z0-9]+\[\] =/ { t=$3; n=$4; sub(/\[\]/,"",n); arr=n; cnt=0; inarr=1; next }
      inarr { s=$0; if (s ~ /};/) { inarr=0 } gsub(/[^-0-9,]/," ",s); m=split(s,a,/[ ,]+/); for(i=1;i<=m;i++) if (a[i] ~ /^-?[0-9]+$/) cnt++;
              if (!inarr) { sz=(t ~ /int8/)?1:((t ~ /int16/)?2:4); all+=cnt*sz; if (arr ~ /^yy(pact|defact|pgoto|defgoto|table|check)$/) { core+=cnt; coreb+=cnt*sz } } }
      END { printf "%d %d %d\n", core, coreb, all }' $W/$c.$kind.c 2>/dev/null || echo "-1 -1 -1")
    echo "$c,$kind,$states,${sr:-0},${rr:-0},$ce,$cb,$ab,$(echo "$t1 - $t0" | bc),$status" >> $OUT
  done
done
rm -rf $W
