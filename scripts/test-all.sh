#!/bin/sh
# Runs the in-game tests of every version at once (one Gradle build, one
# virtual display, a game per version) and prints each version's results.
#   JOBS=4 ./scripts/test-all.sh          versions in parallel (default 4)
#   BASELINE_FPS=15                       frame cap while testing (default 5)
#   VERSIONS="26.3"                       only these versions
#   GRADLE_ARGS="-Dorg.gradle.jvmargs=-Xmx2g"  extra Gradle options
# The tests wait in game ticks (real time), so running versions side by side
# is what saves time; fewer frames leave CPU for the others.
cd "$(dirname "$0")/.." || exit 1
JOBS=${JOBS:-4}
export BASELINE_FPS=${BASELINE_FPS:-5}
# 26.3 renders with Vulkan: use the software driver (lavapipe); the file
# name differs between distributions
if [ -z "$VK_ICD_FILENAMES" ]; then
  for f in /usr/share/vulkan/icd.d/lvp_icd*.json; do
    [ -f "$f" ] && export VK_ICD_FILENAMES="$f" && break
  done
fi
VERSIONS=${VERSIONS:-"1.21.11 26.1.2 26.2 26.3"}
TASKS=""
for v in $VERSIONS; do
  rm -f "versions/$v/build/run/clientGameTest/baseline-results.txt"
  TASKS="$TASKS :$v:runClientGameTest"
done
LOG=${LOG:-build/test-all.log}
mkdir -p build
start=$(date +%s)
# GRADLE_ARGS: extra Gradle options (e.g. a smaller daemon heap in CI);
# BASELINE_ONLY (a test group) passes through to the games as is
xvfb-run -a ./gradlew $TASKS --parallel --continue --max-workers="$JOBS" \
  --console=plain $GRADLE_ARGS > "$LOG" 2>&1
code=$?
echo "took $(( $(date +%s) - start ))s (gradle exit $code), log: $LOG"
fail=0
[ "$code" -ne 0 ] && fail=1
for v in $VERSIONS; do
  r="versions/$v/build/run/clientGameTest/baseline-results.txt"
  if [ ! -f "$r" ]; then
    echo "== $v: no results (crashed or didn't build)"; fail=1; continue
  fi
  p=$(grep -c '^PASS' "$r"); f=$(grep -c '^FAIL' "$r")
  echo "== $v: $p passed, $f failed"
  grep '^FAIL' "$r"
  [ "$f" -gt 0 ] && fail=1
done
exit $fail
