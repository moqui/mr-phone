#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")/../.." && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
android_jar=${ANDROID_JAR:-${ANDROID_HOME:-/nonexistent}/platforms/android-35/android.jar}
jars="${KOTLIN_JARS:-${XDG_CACHE_HOME:-$HOME/.cache}/mr-phone-journeys}"
compiler="$jars/kotlin-compiler-embeddable-2.1.0.jar"
stdlib="$jars/kotlin-stdlib-2.1.0.jar"
coroutines="$jars/kotlinx-coroutines-core-jvm-1.9.0.jar"
kotlin_cp="$compiler:$stdlib:$coroutines:$jars/kotlin-script-runtime-2.1.0.jar:$jars/kotlin-reflect-2.1.0.jar:$jars/kotlin-daemon-embeddable-2.1.0.jar:$jars/trove4j-1.0.20200330.jar:$jars/annotations-13.0.jar"
json="$jars/json-20240303.jar"
kotlinc() { java -cp "$kotlin_cp" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 11 "$@"; }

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

support="$root/test/journeys/support"
dialer=crates/tauri-plugin-sim-dialer/android/src/main/java/org/moqui/simdialer
sms=crates/tauri-plugin-sim-sms/android/src/main/java/org/moqui/simsms
released=("$dialer"/SimCallRules.kt "$dialer"/SimCalls.kt "$dialer"/SimInCallService.kt "$dialer"/SimAudio.kt
    "$dialer"/SimCallActivity.kt "$dialer"/SimCallActionReceiver.kt "$dialer"/ObscuredTouches.kt "$dialer"/SimScreeningService.kt
    "$dialer"/SimRole.kt "$sms"/SimNotifyRules.kt "$sms"/SimNotifications.kt "$sms"/SmsDeliverReceiver.kt "$sms"/SimSentReceiver.kt
    crates/moqui-mobile/gen/android/app/src/main/java/org/moqui/mobile/ObscuredTouches.kt android/native/AttemptEmitter.kt
    android/native/MessageActions.kt android/native/ReactionText.kt android/native/RcsFeature.kt)
classpath="$stdlib:$coroutines:$json:$android_jar"

mkdir -p "$work/fakes" "$work/strings" "$work/gen" "$work/classes" "$work/fixes"
java "$support/Strings.java" "$work/strings" \
    org.moqui.simdialer="$src/crates/tauri-plugin-sim-dialer/android/src/main/res/values/strings.xml" \
    org.moqui.simsms="$src/crates/tauri-plugin-sim-sms/android/src/main/res/values/strings.xml"
javac -nowarn -encoding UTF-8 -d "$work/fakes" -cp "$json:$android_jar" $(find "$support/fakes" "$work/strings" -name '*.java') "$support/Journey.java" 2>/dev/null
for t in "$support"/kotlin/*.kt.in; do java "$support/Slice.java" "$src" "$t" "$work/gen/$(basename "$t" .in)"; done
if compgen -G "$src/android/native/*.java" > /dev/null; then
    javac -nowarn -encoding UTF-8 -d "$work/classes" -cp "$work/fakes:$classpath" "$src"/android/native/*.java
fi
kotlinc -module-name phone -cp "$work/classes:$work/fakes:$classpath" -d "$work/classes" "${released[@]/#/$src/}" "$support"/kotlin/Sim*.kt "$support"/kotlin/androidx/*.kt "$work"/gen/*.kt
kotlinc -module-name fixes -Xfriend-paths="$work/classes" -cp "$work/classes:$work/fakes:$classpath" -d "$work/fixes" "$support/kotlin/Device.kt" "$root/test/fixes/P3ReleaseBugsTest.kt"
java -cp "$work/fixes:$work/classes:$work/fakes:$classpath" fixes.P3ReleaseBugsTest
