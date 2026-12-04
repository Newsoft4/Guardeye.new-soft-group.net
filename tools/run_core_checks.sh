#!/bin/sh
# Compiles the core module and runs its checks with the Kotlin command-line compiler only.
# Usage: KOTLINC=/path/to/kotlinc/bin/kotlinc tools/run_core_checks.sh   (run from the repository root)
set -e
KOTLINC="${KOTLINC:-kotlinc}"
KOTLIN_HOME="$(dirname "$(dirname "$(command -v "$KOTLINC")")")"
OUT="${TMPDIR:-/tmp}/guardfraud247-core-checks.jar"
"$KOTLINC" -nowarn -cp "$KOTLIN_HOME/lib/kotlin-test.jar" \
  android/core/src/main/kotlin android/core/src/test/kotlin/com/newsoftplc/guardfraud247/core/Checks.kt tools/RunChecks.kt \
  -include-runtime -d "$OUT"
java -cp "$OUT:$KOTLIN_HOME/lib/kotlin-test.jar" RunChecksKt android/app/src/main/assets
