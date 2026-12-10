#!/bin/bash
# file-size-gate-band.test.sh — proves the NEAR-LIMIT BAND warning in file-size-gate.gradle
# actually fires, actually stays silent outside the band, and has not swallowed the violation path.
#
# Why a fixture test and not a unit test: a threshold warning that reports zero is indistinguishable
# from one that is wired wrong (traps 4 and 13 — a probe that never touched the subject cannot be
# rescued by a positive control, because the control measures the same untouched subject). So this
# drives the REAL gradle task against REAL files on disk.
#
# 🔴 CLEANUP IS IN AN EXIT TRAP, ARMED BEFORE THE FIRST WRITE, AND THAT IS THE POINT (O's condition,
# 2026-10-04). Sequential `rm` at the end of each leg does not deliver the property: if this script
# dies between write and remove — an assertion aborts, gradle hangs and is killed, someone ctrl-Cs,
# the daemon OOMs — an 801-line fixture is LEFT ON DISK, and the next build by ANY of the ~20
# worktrees fails `checkFileSizes` naming a file nobody authored. That is measurement DEBRIS: not a
# precondition that measuring destroys, but wreckage that measuring leaves for a party who never
# ran it. The trap is idempotent and fires on every exit path, including the ones not foreseen here.

set -u

cd "$(dirname "$0")/.." || exit 1
export JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21}"

SRC=app/src/main/java
FIXDIR="$SRC/com/dashieapp/Dashie/__fsgatefixture"
VENDIR="$SRC/com/k2fsa/__fsgatefixture"
LOG=$(mktemp -t fsband)

F_WARN="$FIXDIR/BandWarn.kt"
F_SILENT="$FIXDIR/BandSilent.kt"
F_OVER="$FIXDIR/BandOver.kt"
F_VENDOR="$VENDIR/BandVendored.kt"
F_TRACKED="$FIXDIR/BandTracked.kt"

cleanup() {
  # Unstage before unlink: leg 5 stages its fixture to exercise the TRACKED git path, and a staged
  # phantom left in the shared index is debris of exactly the kind this trap exists for — a later
  # bare `git commit` in another thread would carry it. Explicit path, --ignore-unmatch so this is
  # idempotent on every exit path including the ones where nothing was ever staged.
  git rm --cached -q --ignore-unmatch -- "$F_TRACKED" 2>/dev/null
  rm -f "$F_WARN" "$F_SILENT" "$F_OVER" "$F_VENDOR" "$F_TRACKED" "$LOG"
  rmdir "$FIXDIR" "$VENDIR" 2>/dev/null
}
# Armed BEFORE the first write. Paths printed so that if the trap itself fails, the log names the
# debris to delete by hand.
trap cleanup EXIT INT TERM
echo "fixtures (removed on every exit path): $F_WARN $F_SILENT $F_OVER $F_VENDOR $F_TRACKED"
mkdir -p "$FIXDIR" "$VENDIR" || exit 1

PASS=0; FAIL=0

# Write a syntactically valid Kotlin file of EXACTLY $2 lines.
make_fixture() {
  local path=$1 want=$2 pkg=$3 obj=$4
  { echo "package $pkg"
    echo ""
    echo "internal object $obj {"
    local i=4
    while [ "$i" -lt "$want" ]; do echo "    // filler $i"; i=$((i+1)); done
    echo "}"
  } > "$path"
  local got; got=$(awk 'END{print NR}' "$path")
  [ "$got" = "$want" ] || { echo "❌ fixture $path is $got lines, wanted $want"; exit 1; }
}

run_gate() {
  set +e
  # NOT -q: Gradle's QUIET level suppresses WARN, which is the entire signal under test. Caught by
  # leg 1 going red on the first run — the harness was hiding the output, not the gate failing to
  # emit it. An instrument that filters out the thing it is measuring reads exactly like absence.
  ./gradlew --console=plain :app:checkFileSizes > "$LOG" 2>&1
  RC=$?
  set -e
}

check() {  # check <description> <expected: pass|fail> <must-contain|-> <must-NOT-contain|->
  local desc=$1 expect=$2 want=$3 nowant=$4 ok=1
  if [ "$expect" = "pass" ] && [ "$RC" -ne 0 ]; then ok=0; echo "   rc=$RC (wanted 0)"; fi
  if [ "$expect" = "fail" ] && [ "$RC" -eq 0 ]; then ok=0; echo "   rc=0 (wanted non-zero)"; fi
  if [ "$want" != "-" ] && ! /usr/bin/grep -q -- "$want" "$LOG"; then ok=0; echo "   missing: $want"; fi
  if [ "$nowant" != "-" ] && /usr/bin/grep -q -- "$nowant" "$LOG"; then ok=0; echo "   present but must not be: $nowant"; fi
  if [ "$ok" = 1 ]; then PASS=$((PASS+1)); echo "✅ $desc"
  else FAIL=$((FAIL+1)); echo "❌ $desc"; sed -n '1,40p' "$LOG" | sed 's/^/     | /'; fi
}

echo "── leg 1: a file INSIDE the band warns, by name"
make_fixture "$F_WARN" 790 com.dashieapp.Dashie.__fsgatefixture BandWarn
run_gate
check "790/800 (10 left) is named in a NEAR LIMIT notice" pass "__fsgatefixture/BandWarn.kt" -
rm -f "$F_WARN"

echo "── leg 2: 🔴 CONTROL — a file OUTSIDE the band is silent"
# This is the leg that can fail, and the one that catches a band computed with the wrong comparison.
make_fixture "$F_SILENT" 760 com.dashieapp.Dashie.__fsgatefixture BandSilent
run_gate
check "760/800 (40 left) is NOT mentioned anywhere" pass - "BandSilent.kt"
rm -f "$F_SILENT"

echo "── leg 3: 🔴 CONTROL — a file genuinely OVER its limit still FAILS the build"
# Proves the new notice did not swallow the existing failure path. A warning placed in front of a
# failure is exactly where a failure goes quiet.
make_fixture "$F_OVER" 801 com.dashieapp.Dashie.__fsgatefixture BandOver
run_gate
check "801/800 still throws, with the violation text" fail "File size budget exceeded" -
check "  …and the failure names the file" fail "__fsgatefixture/BandOver.kt" -
rm -f "$F_OVER"

echo "── leg 4: a VENDORED file in the band is silent (unactionable by construction)"
make_fixture "$F_VENDOR" 795 com.k2fsa.__fsgatefixture BandVendored
run_gate
check "795/800 under com/k2fsa/ is NOT mentioned" pass - "BandVendored.kt"
rm -f "$F_VENDOR"

echo "── leg 5: a TRACKED, modified file in the band gets the loud notice"
# Leg 1's fixture is UNTRACKED, so it reaches `changedFiles` via `git ls-files --others`. A real
# edit arrives via `git diff --name-only HEAD` instead — a different collect() call, and therefore
# untested by leg 1. Staging the fixture exercises that path without touching a real source file
# (and never a file another thread is holding). The unstage is in the trap, not here.
make_fixture "$F_TRACKED" 785 com.dashieapp.Dashie.__fsgatefixture BandTracked
git add -- "$F_TRACKED" || { echo "could not stage fixture"; exit 1; }
run_gate
check "785/800 (15 left), reached via git diff --name-only, is named" pass "__fsgatefixture/BandTracked.kt" -
git rm --cached -q --ignore-unmatch -- "$F_TRACKED"
rm -f "$F_TRACKED"

echo ""
echo "legs passed: $PASS   failed: $FAIL"
if [ "$FAIL" -eq 0 ]; then echo "ALL PASS"; exit 0; else echo "SUITE FAILED"; exit 1; fi
