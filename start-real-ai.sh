#!/bin/sh
set -eu
cd "$(dirname "$0")"
mkdir -p out
javac -encoding UTF-8 -d out backend/src/helix/*.java backend/test/helix/*.java
export HELIX_AI_ADAPTER=helix.LlmStudyAi
exec java -cp 'out:.:lib/*' helix.Main "${1:-8081}" data frontend
