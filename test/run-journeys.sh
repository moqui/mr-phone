#!/usr/bin/env bash
# Run the story journeys (test/journeys) and the contracts (test/contracts) on the host JVM.
# No Gradle build, no emulator and no phone. The released sources are compiled with the Kotlin compiler against small
# fakes of the Android and AndroidX classes they touch (test/journeys/support/fakes): the SIM dialer and SMS plugins
# of the pinned framework revision with its patches, and the native home (android/native). Code inside the home's
# activities is copied unchanged into test activities by test/journeys/support/Slice.java (the //@slice lines).
#
#   test/run-journeys.sh                 journeys and contracts
#   test/run-journeys.sh --existing      also the older host tests: the plugins' JUnit rule tests, the
#                                        android/checks Java checks, device_messages.py, the companion tests and the
#                                        report contract
#   test/run-journeys.sh --planted       also each planted break of test/journeys/planted-breaks.txt: the named
#                                        steps must fail on a copy of the sources with that change
#   test/run-journeys.sh --step <id>     one scenario step id (repeatable)
#
# Environment:
#   MR_MOQUI      a git clone of moqui/mr-moqui that has the revision of android-release/build.txt (default: the
#                 needed paths of that revision are fetched from GitHub)
#   ANDROID_JAR   android.jar of API 35 (default: $ANDROID_HOME/platforms/android-35/android.jar)
#   KOTLIN_JARS   a folder for the pinned Kotlin, JUnit and org.json jars (default: a cache folder; missing jars are
#                 downloaded from Maven Central and checked against their SHA-256)
# Exit 1 when any test fails.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
existing=0 planted=0
steps=()
while [ $# -gt 0 ]; do
    case "$1" in
        --existing) existing=1 ;;
        --planted) planted=1 ;;
        --step) steps+=(--step "$2"); shift ;;
        *) echo "Unknown option $1" >&2; exit 2 ;;
    esac
    shift
done
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
android_jar=${ANDROID_JAR:-${ANDROID_HOME:-/nonexistent}/platforms/android-35/android.jar}
[ -f "$android_jar" ] || { echo "No android.jar: set ANDROID_JAR" >&2; exit 2; }

# Pinned tools: Maven Central path and SHA-256.
jars="${KOTLIN_JARS:-${XDG_CACHE_HOME:-$HOME/.cache}/mr-phone-journeys}"
mkdir -p "$jars"
fetch() {
    local file="$jars/${1##*/}"
    if [ ! -f "$file" ]; then
        curl -fsSL "https://repo1.maven.org/maven2/$1" -o "$file.part"
        mv "$file.part" "$file"
    fi
    echo "$2  $file" | sha256sum --check --quiet
    printf '%s' "$file"
}
compiler=$(fetch org/jetbrains/kotlin/kotlin-compiler-embeddable/2.1.0/kotlin-compiler-embeddable-2.1.0.jar c1b139a6f251c3b99e92befa326cb75d93a001d74c3ac601155a8cdb0d253783)
stdlib=$(fetch org/jetbrains/kotlin/kotlin-stdlib/2.1.0/kotlin-stdlib-2.1.0.jar d6f91b7b0f306cca299fec74fb7c34e4874d6f5ec5b925a0b4de21901e119c3f)
coroutines=$(fetch org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.9.0/kotlinx-coroutines-core-jvm-1.9.0.jar ad89c2892235e670f222d819cb3d81188143cb19a05b59df9889ae4269f5c70a)
kotlin_cp="$compiler:$stdlib:$coroutines"
kotlin_cp="$kotlin_cp:$(fetch org/jetbrains/kotlin/kotlin-script-runtime/2.1.0/kotlin-script-runtime-2.1.0.jar 15a2b82119e9f145ea028029bd31166584648a419157c20948c124fa33d40e50)"
kotlin_cp="$kotlin_cp:$(fetch org/jetbrains/kotlin/kotlin-reflect/2.1.0/kotlin-reflect-2.1.0.jar b5f608edfa98a8cfa2372cc12d18ada974be1c56c1093eff06cc061f4fc088b2)"
kotlin_cp="$kotlin_cp:$(fetch org/jetbrains/kotlin/kotlin-daemon-embeddable/2.1.0/kotlin-daemon-embeddable-2.1.0.jar 6aa581bd53c3500e380e4bb6b2407f6d233910012f425349c2ed5a8ddbe29eac)"
kotlin_cp="$kotlin_cp:$(fetch org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar c5fd725bffab51846bf3c77db1383c60aaaebfe1b7fe2f00d23fe1b7df0a439d)"
kotlin_cp="$kotlin_cp:$(fetch org/jetbrains/annotations/13.0/annotations-13.0.jar ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478)"
json=$(fetch org/json/json/20240303/json-20240303.jar 3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed)
kotlinc() { java -cp "$kotlin_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 11 "$@"; }

# The released sources: the plugins of the pinned framework revision with the release's patches (android-release/build.txt),
# and this repository's native home. Paths under $src are those of planted-breaks.txt.
rev=$(grep -o 'revision [0-9a-f]\{40\}' "$root/android-release/build.txt" | cut -d' ' -f2)
paths=(crates/tauri-plugin-sim-dialer crates/tauri-plugin-sim-sms crates/moqui-mobile/gen/android/app/src)
src="$work/src"
mkdir -p "$src/android"
if [ -n "${MR_MOQUI:-}" ]; then
    git -C "$MR_MOQUI" archive "$rev" "${paths[@]}" | tar -x -C "$src"
else
    git init -q "$work/mr-moqui"
    git -C "$work/mr-moqui" fetch -q --depth 1 --filter=blob:none https://github.com/moqui/mr-moqui.git "$rev"
    git -C "$work/mr-moqui" checkout -q FETCH_HEAD -- "${paths[@]}"
    for p in "${paths[@]}"; do mkdir -p "$src/$(dirname "$p")"; cp -r "$work/mr-moqui/$p" "$src/$p"; done
fi
for patch in source/mr-moqui.patch source/native.patch android-release/framework.patch source/telemetry.patch; do
    (cd "$src" && git apply --include='crates/tauri-plugin-sim-dialer/*' --include='crates/tauri-plugin-sim-sms/*' \
        --include='crates/moqui-mobile/gen/android/app/src/*' "$root/$patch")
done
cp -r "$root/android/native" "$src/android/native"
echo "# sources: mr-moqui $rev with the release patches, and android/native"

support="$root/test/journeys/support"
dialer=crates/tauri-plugin-sim-dialer/android/src/main/java/org/moqui/simdialer
sms=crates/tauri-plugin-sim-sms/android/src/main/java/org/moqui/simsms
# The released Kotlin the journeys run: whole files, and the templates with their slices.
released=("$dialer"/SimCallRules.kt "$dialer"/SimCalls.kt "$dialer"/SimInCallService.kt "$dialer"/SimAudio.kt
    "$dialer"/SimCallActivity.kt "$dialer"/SimCallActionReceiver.kt "$dialer"/ObscuredTouches.kt "$dialer"/SimScreeningService.kt
    "$dialer"/SimRole.kt "$sms"/SimNotifyRules.kt "$sms"/SimNotifications.kt "$sms"/SmsDeliverReceiver.kt "$sms"/SimSentReceiver.kt
    crates/moqui-mobile/gen/android/app/src/main/java/org/moqui/mobile/ObscuredTouches.kt android/native/AttemptEmitter.kt
    android/native/MessageActions.kt android/native/ReactionText.kt android/native/RcsFeature.kt)
classpath="$stdlib:$coroutines:$json:$android_jar"

# The fakes and the released strings, once: no planted break changes them.
fakes="$work/fakes"
mkdir -p "$fakes" "$work/strings"
java "$support/Strings.java" "$work/strings" \
    org.moqui.simdialer="$src/crates/tauri-plugin-sim-dialer/android/src/main/res/values/strings.xml" \
    org.moqui.simsms="$src/crates/tauri-plugin-sim-sms/android/src/main/res/values/strings.xml"
javac -nowarn -encoding UTF-8 -d "$fakes" -cp "$json:$android_jar" $(find "$support/fakes" "$work/strings" -name '*.java') \
    "$support/Journey.java" 2> >(grep -v '^Note:' >&2)

# The released code from the sources in $1, into $2/classes.
build() {
    local from=$1 out=$2 t
    mkdir -p "$out/gen" "$out/classes"
    for t in "$support"/kotlin/*.kt.in; do java "$support/Slice.java" "$from" "$t" "$out/gen/$(basename "$t" .in)"; done
    # Java of the native home (a later branch adds some): compiled first, for the Kotlin that calls it
    if compgen -G "$from/android/native/*.java" > /dev/null; then
        javac -nowarn -encoding UTF-8 -d "$out/classes" -cp "$fakes:$classpath" "$from"/android/native/*.java
    fi
    kotlinc -module-name phone -cp "$out/classes:$fakes:$classpath" -d "$out/classes" "${released[@]/#/$from/}" \
        "$support"/kotlin/Sim*.kt "$support"/kotlin/androidx/*.kt "$out"/gen/*.kt
}
build "$src" "$work/release"
journeys="$work/journeys"
mkdir -p "$journeys"
kotlinc -module-name journeys -Xfriend-paths="$work/release/classes" -cp "$work/release/classes:$fakes:$classpath" -d "$journeys" \
    "$root"/test/journeys/*.kt "$root"/test/contracts/*.kt "$support/kotlin/Device.kt"
listings=()
for f in "$root"/test/journeys/*.kt; do listings+=("journeys.$(basename "$f" .kt)"); done
for f in "$root"/test/contracts/*.kt; do listings+=("contracts.$(basename "$f" .kt)"); done
run() { # <released classes> [--step id]...
    local classes=$1
    shift
    java -Djourney.root="$root" -cp "$journeys:$classes:$fakes:$classpath" journeys.Journey "${listings[@]}" "$@"
}

status=0
run "$work/release/classes" "${steps[@]}" || status=1

if [ "$planted" = 1 ]; then
    echo "# planted breaks"
    n=0 caught=0
    while IFS='|' read -r ids file change; do
        ids=$(echo "$ids" | tr -d ' ') file=$(echo "$file" | tr -d ' ') change=$(echo "$change" | sed 's/^ *//;s/ *$//')
        case "$ids" in ''|\#*) continue ;; esac
        n=$((n + 1))
        copy="$work/planted$n"
        mkdir -p "$copy"
        cp -r "$src" "$copy/src"
        CHANGE="$change" perl -0pi -e 'eval "\$_ =~ $ENV{CHANGE}" or die "no match\n"' "$copy/src/$file" 2>/dev/null || true
        if cmp -s "$src/$file" "$copy/src/$file"; then
            echo "not ok planted $n: the change does not apply to $file: $change"; status=1; continue
        fi
        args=()
        for id in ${ids//,/ }; do args+=(--step "$id"); done
        log="$copy/log"
        if ! build "$copy/src" "$copy/build" > "$log" 2>&1; then
            echo "not ok planted $n: the copy does not compile with $file: $change"; grep -m 5 error "$log" | sed 's/^/    /' || true
            status=1; rm -rf "$copy/src"; continue
        fi
        run "$copy/build/classes" "${args[@]}" >> "$log" 2>&1 || true
        missed=()
        for id in ${ids//,/ }; do grep -q "^not ok [A-Za-z]* $id " "$log" || missed+=("$id"); done
        if [ ${#missed[@]} -eq 0 ]; then
            caught=$((caught + 1))
            echo "ok planted $n ($ids): $(grep -c '^not ok' "$log") step(s) fail with $file: $change"
        else
            echo "not ok planted $n: still passing: ${missed[*]} with $file: $change"; status=1
        fi
        rm -rf "$copy/src"
    done < "$root/test/journeys/planted-breaks.txt"
    echo "# planted breaks: $caught of $n caught"
fi

if [ "$existing" = 1 ]; then
    junit=$(fetch junit/junit/4.13.2/junit-4.13.2.jar 8e495b634469d64fb8acfa3495a065cbacc8a0fff55ce1e31007be4c16dc57d3)
    junit="$junit:$(fetch org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar 66fdef91e9739348df7a096aa384a5685f4e875584cce89386a7a47251c4d8e9)"
    echo "# existing: the plugins' JUnit rule tests (SimCallRulesTest, HandoffRulesTest, SimNotifyRulesTest, SimShareRulesTest)"
    unit="$work/unit"
    mkdir -p "$unit"
    d=crates/tauri-plugin-sim-dialer/android/src s=crates/tauri-plugin-sim-sms/android/src
    (kotlinc -cp "$junit:$stdlib" -d "$unit" "$src/$d/main/java/org/moqui/simdialer/SimCallRules.kt" \
        "$src/$d/main/java/org/moqui/simdialer/HandoffRules.kt" "$src/$d/test/java/org/moqui/simdialer/SimCallRulesTest.kt" \
        "$src/$d/test/java/org/moqui/simdialer/HandoffRulesTest.kt" "$src/$s/main/java/org/moqui/simsms/SimNotifyRules.kt" \
        "$src/$s/main/java/org/moqui/simsms/SimShareRules.kt" "$src/$s/test/java/org/moqui/simsms/SimNotifyRulesTest.kt" \
        "$src/$s/test/java/org/moqui/simsms/SimShareRulesTest.kt" \
        && java -cp "$unit:$junit:$stdlib" org.junit.runner.JUnitCore org.moqui.simdialer.SimCallRulesTest \
            org.moqui.simdialer.HandoffRulesTest org.moqui.simsms.SimNotifyRulesTest org.moqui.simsms.SimShareRulesTest) || status=1
    echo "# existing: android/checks LongCallChecks, MessageChecks and RcsSetupChecks"
    checks="$work/checks"
    mkdir -p "$checks"
    (kotlinc -module-name phone -Xfriend-paths="$work/release/classes" -cp "$work/release/classes:$fakes:$classpath" -d "$checks" \
        "$src/android/native/MmsText.kt" "$src/android/native/PhoneHistory.kt" "$root/android/rcs/RcsSetup.kt" \
        && javac -nowarn -d "$checks" -cp "$checks:$work/release/classes:$fakes:$stdlib" "$root"/android/checks/{LongCallChecks,MessageChecks,RcsSetupChecks}.java \
        && for c in LongCallChecks MessageChecks RcsSetupChecks; do
            java -cp "$checks:$work/release/classes:$fakes:$classpath" "$c" || exit 1
        done) || status=1
    echo "# existing: device_messages.py and the companion tests"
    (cd "$root" && export PYTHONDONTWRITEBYTECODE=1 && python3 -I android/checks/device_messages.py && python3 -m unittest discover -s companion -p 'test_*.py') || status=1
    echo "# existing: the report contract (tests/report)"
    report="$work/report"
    mkdir -p "$report"
    awk -v f='+++ b/crates/moqui-mobile/gen/android/app/src/main/java/org/moqui/mobile/IssueReport.java' \
        '/^diff --git /{on=0} on&&/^\+/{print substr($0,2)} $0==f{getline;on=1}' "$root/android-release/framework.patch" > "$report/IssueReport.java"
    (javac --release 8 -nowarn -cp "$json:$android_jar" -d "$report" "$report/IssueReport.java" "$root/tests/report/ReportContract.java" 2>/dev/null \
        && java -cp "$json:$android_jar:$report" org.moqui.mobile.ReportContract && echo "report contract passed") || status=1
fi
exit $status
