#!/bin/bash
set -euo pipefail
BASE="$(cd "$(dirname "$0")" && pwd)"
ORIG="${1:-/Users/opsec/Downloads/SlinkyX(1).jar}"
OUT="${2:-$BASE/SlinkyX-StreamProof.jar}"
JAVA8="${JAVA8_HOME:-/Users/opsec/Downloads/untitled folder/steve-others-1.8.9/.build/zulu8.98.0.201-ca-jdk8.0.514-macosx_aarch64/Contents/Home}"
LWJGL="${LWJGL_JAR:-/Users/opsec/Library/Application Support/PrismLauncher/libraries/org/lwjgl/lwjgl/lwjgl/2.9.4-nightly-20150209/lwjgl-2.9.4-nightly-20150209.jar}"
JAVA_PATCH="${JAVA_PATCH:-/opt/homebrew/opt/openjdk@21/bin/java}"
ASM="$BASE/lib/asm-9.10.1.jar"
ASMTREE="$BASE/lib/asm-tree-9.10.1.jar"
JNA="$BASE/lib/jna-5.15.0.jar"
JNAPLAT="$BASE/lib/jna-platform-5.15.0.jar"
rm -rf "$BASE/classes" "$BASE/patch/classes"
mkdir -p "$BASE/classes" "$BASE/patch/classes"
"$JAVA8/bin/javac" -source 8 -target 8 -Xlint:none -cp "$LWJGL:$JNA:$JNAPLAT" -d "$BASE/classes" $(find "$BASE/src" -name '*.java')
"$JAVA_PATCH" -version >/dev/null 2>&1
"$JAVA8/bin/javac" -cp "$ASM:$ASMTREE" -d "$BASE/patch/classes" "$BASE/patch/PatchJar.java"
"$JAVA_PATCH" -cp "$BASE/patch/classes:$ASM:$ASMTREE" PatchJar "$ORIG" "$BASE/classes" "$OUT" "$JNA" "$JNAPLAT"
ls -l "$OUT"
