"""Check the installed entry points and resources of a release APK with Android build-tools."""
import argparse
import subprocess
import zipfile
from pathlib import Path
import re

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("apk", type=Path)
parser.add_argument("--tools", required=True, type=Path)
parser.add_argument("--rcs", action=argparse.BooleanOptionalAction, default=None)
args = parser.parse_args()


def run(command, *opts):
    return subprocess.check_output([args.tools / command, *opts], text=True)


run("apksigner", "verify", args.apk)
run("zipalign", "-c", "-P", "16", "4", args.apk)
badging = run("aapt", "dump", "badging", args.apk)
if "launchable-activity: name='org.moqui.mobile.PhoneHomeActivity'" not in badging:
    raise SystemExit("Native launcher missing")
manifest = run("aapt", "dump", "xmltree", args.apk, "AndroidManifest.xml")
for item in ["org.moqui.simdialer.SimInCallService", "android.telecom.InCallService",
             "android.permission.BIND_INCALL_SERVICE", "android.intent.action.DIAL",
             "android.permission.READ_CONTACTS", "android.permission.CALL_PHONE",
             "org.moqui.mobile.DeviceMessageListener", "android.permission.BIND_NOTIFICATION_LISTENER_SERVICE",
             "android.service.notification.NotificationListenerService", "com.google.android.apps.messaging",
             "org.moqui.mobile.MainActivity"]:
    if f'"{item}"' not in manifest:
        raise SystemExit(f"Missing Android component or permission: {item}")
# Check the merged service itself. An unrelated VoIP service can declare the same type.
services = re.split(r"(?m)^      E: ", manifest)
carrier = next((entry for entry in services if entry.startswith("service ") and
                '"org.moqui.simdialer.SimInCallService"' in entry), "")
if not re.search(r'android:foregroundServiceType.*\)0x4$', carrier, re.M):
    raise SystemExit("Incoming service missing phoneCall foreground type")
for permission in ("FOREGROUND_SERVICE_PHONE_CALL", "USE_FULL_SCREEN_INTENT", "POST_NOTIFICATIONS"):
    if f'"android.permission.{permission}"' not in manifest:
        raise SystemExit(f"Missing call alert permission: {permission}")
resources = run("aapt2", "dump", "resources", args.apk)
with zipfile.ZipFile(args.apk) as apk:
    files = set(apk.namelist())
    library = "lib/arm64-v8a/libmr_phone_rcs.so"
    if args.rcs is not None:
        for item in ("org.moqui.mobile.RcsConnectionService", "android.permission.FOREGROUND_SERVICE_SPECIAL_USE"):
            if (f'"{item}"' in manifest) != args.rcs:
                raise SystemExit(f"Unexpected RCS service packaging: {item}")
        dex = [apk.read(name) for name in files if re.fullmatch(r"classes[0-9]*[.]dex", name)]
        for cls in (b"Lorg/moqui/mobile/RcsMessages;", b"Lorg/moqui/mobile/RcsNative;"):
            if any(cls in data for data in dex) != args.rcs:
                raise SystemExit(f"Unexpected RCS class packaging: {cls}")
        if (library in files) != args.rcs:
            raise SystemExit("Unexpected RCS JNI packaging")
        if args.rcs:
            for entry in ("org.moqui.mobile.RcsRestoreReceiver", "android.permission.RECEIVE_BOOT_COMPLETED",
                          "android.intent.action.BOOT_COMPLETED", "android.intent.action.MY_PACKAGE_REPLACED"):
                if f'"{entry}"' not in manifest:
                    raise SystemExit(f"Missing RCS recovery manifest entry {entry}")
            so = apk.read(library)
            source = (Path(__file__).resolve().parents[1] / "rcs/RcsNative.kt").read_text()
            for method in re.findall(r"external fun (\w+)", source):
                if b"Java_org_moqui_mobile_RcsNative_" + method.encode() + b"\0" not in so:
                    raise SystemExit(f"Missing JNI method: {method}")
            if b"messagesChanged" not in so or b"(Z)V" not in so:
                raise SystemExit("Missing native RCS notification callback")
            for stage in (b"DiscoveryHttp403", b"SetupHttps403", b"DisabledProfile", b"NoProfileDocument", b"NoRcsApplication", b"NoMatchingIms", b"ResetProfile", b"CodeExpired", b"SetupTimeout"):
                if stage not in so or not any(stage in data for data in dex):
                    raise SystemExit(f"Missing RCS setup stage: {stage}")
            for marker in (b"messagesChanged", b"carrier-history.db", b"carrier_rcs", b"carrier_connection"):
                if not any(marker in data for data in dex):
                    raise SystemExit(f"Missing RCS alert or storage code: {marker}")
            print("RCS classes, history, alert callback and JNI exports passed")
    for path in re.findall(r"\(file\) (res/\S+)", resources):
        if path not in files:
            raise SystemExit(f"Missing Android resource: {path}")
    if "lib/arm64-v8a/libmoqui_mobile.so" not in files:
        raise SystemExit("Missing ARM64 client")
if "mipmap/ic_launcher_foreground" not in resources or "drawable/phone_velvet" not in resources:
    raise SystemExit("Missing adaptive icon")
print(badging.splitlines()[0])
print("Signature, alignment, native launcher, phone service and resources passed")
