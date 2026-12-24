#!/usr/bin/env bash
# Builds the engine with AddressSanitizer + UndefinedBehaviorSanitizer and runs the test suite and a fuzz test
# (79,000 random / mutated scenes, prefabs, property values, texts and scripts). Any memory error or undefined behaviour stops the run.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
CPP="$HERE/../../app/src/main/cpp"
OUT="${TMPDIR:-/tmp}/hind_sanitized"
rm -rf "$OUT"; mkdir -p "$OUT"
FL="-std=c++17 -O1 -g -fsanitize=address,undefined -fno-omit-frame-pointer -I$CPP/engine -I$CPP/third_party -I$CPP/third_party/lua -I$HERE -I$HERE/stubs"
for f in "$CPP"/third_party/lua/*.c; do gcc -O1 -g -fsanitize=address,undefined -I"$CPP/third_party/lua" -c "$f" -o "$OUT/lua_$(basename "$f" .c).o"; done
for f in Engine SceneIO Components Physics Nav Terrain Particles Ui UiFont TextShaping ScriptHost Render Model; do g++ $FL -c "$CPP/engine/$f.cpp" -o "$OUT/$f.o" & done; wait
g++ $FL -DWITH_GL "$HERE/test_main.cpp" "$HERE/test_logic.cpp" "$HERE/test_script.cpp" "$HERE/test_gl.cpp" "$OUT"/*.o -lGLESv2 -lEGL -o "$OUT/tests" &
g++ $FL "$HERE/fuzz.cpp" "$OUT"/*.o -lGLESv2 -lEGL -o "$OUT/fuzz" & wait
export HIND_FONT="$CPP/../assets/ui_font.ttf" ASAN_OPTIONS=detect_leaks=0 UBSAN_OPTIONS=halt_on_error=1:print_stacktrace=1
"$OUT/tests" | tail -1
"$OUT/fuzz"
